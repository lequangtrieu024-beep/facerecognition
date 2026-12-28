package com.example.facerecognition

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

private const val FACE_IOU_RESET_THRESHOLD = 0.4f
private const val NO_FACE_IDLE_FRAMES = 15
private const val IDLE_NO_FACE_INTERVAL_MS = 100L

private fun computeFaceIoU(a: FaceBox, b: FaceBox): Float {
    val x1 = max(a.x, b.x)
    val y1 = max(a.y, b.y)
    val x2 = min(a.x + a.width, b.x + b.width)
    val y2 = min(a.y + a.height, b.y + b.height)
    val interW = (x2 - x1).coerceAtLeast(0f)
    val interH = (y2 - y1).coerceAtLeast(0f)
    val interArea = interW * interH
    val unionArea = (a.width * a.height) + (b.width * b.height) - interArea
    return if (unionArea > 0f) interArea / unionArea else 0f
}

@Composable
fun CameraPreviewScreen(useFrontCamera: Boolean = true) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasCameraPermission) {
        CameraPermissionPrompt(
            onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) }
        )
        return
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val preprocessor = remember { FramePreprocessor() }
    val thermalGovernor = remember { ThermalGovernor(context) }
    val detector = remember { YuNetLiveDetector(context) }
    val embedder = remember { SFaceEmbedder(context) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    var batteryTempC by remember { mutableFloatStateOf(0f) }
    var thermalMode by remember { mutableStateOf("COOL") }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var showDebug by remember { mutableStateOf(true) }
    val matchConfig = remember { MatchConfig(thresholdT = 0.6f, marginM = 0.05f, useMargin = true) }
    val evalLogger = remember { EvalLogger(context) }
    var evalSession by remember { mutableStateOf(EvalSession()) }
    var showEvalDialog by remember { mutableStateOf(false) }
    val latestEvalSession by rememberUpdatedState(evalSession)

    val db = remember { AppDatabase.getInstance(context) }
    val personDao = remember { db.personDao() }
    val scope = rememberCoroutineScope()
    val persons by personDao.getAllFlow().collectAsState(initial = emptyList())
    val gallery = remember(persons) {
        persons.mapNotNull { p ->
            val templates = EmbeddingConverter.toTemplates(p.embedding)
            if (templates.isEmpty()) return@mapNotNull null
            GalleryTemplate(
                id = p.id,
                name = p.name,
                embedding = templates.first(),
                templates = templates
            )
        }
    }
    // Luôn giữ tham chiếu danh bạ mới nhất cho lambda của ImageAnalysis
    val latestGallery by rememberUpdatedState(gallery)

    var pendingSamples by remember { mutableStateOf(listOf<FloatArray>()) }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var showListDialog by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }

    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }

    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdown()
            evalLogger.close()
            preprocessor.release()
            detector.release()
            embedder.release()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }

                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    val cameraProvider = cameraProviderFuture.get()

                    val preferredSelector = if (useFrontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }

                    val cameraSelector = when {
                        cameraProvider.hasCamera(preferredSelector) -> preferredSelector
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> {
                            Log.e("CamX", "Device/Emulator has NO available camera at all")
                            return@addListener
                        }
                    }

                    val actualIsFront = (cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA)

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    var framesSinceLastEmbed = Int.MAX_VALUE
                    var consecutiveNoFaceFrames = 0
                    var lastProcessedElapsedMs = 0L
                    var lastPrimaryFace: FaceBox? = null
                    var cachedMatchResult: MatchResult? = null
                    var cachedEmbedding: FloatArray? = null
                    var lastMatchedGallery: List<GalleryTemplate>? = null
                    val frameTimestampsMs = ArrayDeque<Long>()

                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        val frameStartElapsed = SystemClock.elapsedRealtime()
                        val thermal = thermalGovernor.current(frameStartElapsed)
                        batteryTempC = thermal.batteryTempC
                        thermalMode = thermal.label

                        // Tạo khoảng nghỉ CPU theo mức nhiệt độ (và khi không có mặt) để tránh quá nhiệt MT6765G
                        val effectiveIntervalMs = if (consecutiveNoFaceFrames >= NO_FACE_IDLE_FRAMES) {
                            max(thermal.minFrameIntervalMs, IDLE_NO_FACE_INTERVAL_MS)
                        } else {
                            thermal.minFrameIntervalMs
                        }
                        if (lastProcessedElapsedMs != 0L && (frameStartElapsed - lastProcessedElapsedMs) < effectiveIntervalMs) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        lastProcessedElapsedMs = frameStartElapsed

                        var resultToRelease: DetectResult? = null
                        try {
                            val bgrMat = preprocessor.processToBgr(imageProxy, isFrontCamera = actualIsFront)
                            val result = detector.detectBgr(bgrMat)
                            resultToRelease = result

                            var embedMs = 0.0
                            val primaryFace = result.faces.firstOrNull()
                            val currentGallery = latestGallery

                            if (primaryFace != null && result.bgrMat != null && result.firstFaceRow != null) {
                                consecutiveNoFaceFrames = 0
                                val faceShifted = lastPrimaryFace == null ||
                                    computeFaceIoU(lastPrimaryFace!!, primaryFace) < FACE_IOU_RESET_THRESHOLD
                                val shouldRunEmbed = cachedMatchResult == null ||
                                    cachedEmbedding == null ||
                                    faceShifted ||
                                    framesSinceLastEmbed >= thermal.embedIntervalFrames

                                if (shouldRunEmbed) {
                                    val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                    cachedEmbedding = emb.embedding
                                    lastEmbedding = emb.embedding
                                    cachedMatchResult = FaceMatcher.match(emb.embedding, currentGallery, matchConfig)
                                    lastMatchedGallery = currentGallery
                                    embedMs = emb.embedMs
                                    lastEmbedMs = emb.embedMs
                                    framesSinceLastEmbed = 1
                                } else {
                                    framesSinceLastEmbed++
                                    // Nếu danh bạ vừa thay đổi (thêm/sửa/xóa), match lại ngay bằng embedding hiện có (~0.3ms)
                                    if (currentGallery !== lastMatchedGallery && cachedEmbedding != null) {
                                        cachedMatchResult = FaceMatcher.match(cachedEmbedding!!, currentGallery, matchConfig)
                                        lastMatchedGallery = currentGallery
                                    }
                                }
                                lastPrimaryFace = primaryFace
                                matchResult = cachedMatchResult
                            } else {
                                consecutiveNoFaceFrames++
                                lastPrimaryFace = null
                                cachedMatchResult = null
                                cachedEmbedding = null
                                lastEmbedding = null
                                matchResult = null
                                lastEmbedMs = 0.0
                                framesSinceLastEmbed = Int.MAX_VALUE
                            }

                            // Không giữ tham chiếu Mat native trong state UI
                            val uiDetectResult = result.copy(bgrMat = null, firstFaceRow = null)
                            detectResult = uiDetectResult

                            evalLogger.logFrame(
                                session = latestEvalSession,
                                detectResult = uiDetectResult,
                                embedMs = embedMs,
                                matchResult = cachedMatchResult
                            )

                            // Tính FPS thực tế theo cửa sổ trượt 1 giây
                            val nowElapsed = SystemClock.elapsedRealtime()
                            frameTimestampsMs.addLast(nowElapsed)
                            while (frameTimestampsMs.size > 2 && nowElapsed - frameTimestampsMs.first() > 1000L) {
                                frameTimestampsMs.removeFirst()
                            }
                            if (frameTimestampsMs.size >= 2) {
                                val spanMs = frameTimestampsMs.last() - frameTimestampsMs.first()
                                if (spanMs > 0L) {
                                    liveFps = (frameTimestampsMs.size - 1) * 1000.0 / spanMs.toDouble()
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("GateG3", "G3 detect+embed failed", e)
                        } finally {
                            resultToRelease?.firstFaceRow?.release()
                            imageProxy.close()
                        }
                    }

                    try {
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            cameraSelector,
                            preview,
                            imageAnalysis
                        )
                        Log.i("CamX", "CameraX bound OK | front=$actualIsFront")
                    } catch (e: Exception) {
                        Log.e("CamX", "Use case binding failed", e)
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            }
        )

        FaceOverlay(
            faces = detectResult.faces,
            frameWidth = detectResult.frameWidth,
            frameHeight = detectResult.frameHeight,
            isMatch = matchResult?.isMatch
        )

        // Lớp gradient nhẹ ở mép trên & dưới giúp HUD luôn nổi bật trên mọi nền camera
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                    )
                )
        )

        RecognitionInfoPanel(
            matchResult = matchResult,
            detectMs = detectResult.detectMs,
            embedMs = lastEmbedMs,
            fps = liveFps,
            batteryTempC = batteryTempC,
            thermalMode = thermalMode,
            showDebug = showDebug,
            onToggleDebug = { showDebug = !showDebug },
            onEnrollSample = {
                val emb = lastEmbedding
                if (emb != null && pendingSamples.size < ENROLL_POSE_STEPS.size) {
                    val updated = pendingSamples + emb
                    pendingSamples = updated
                    if (updated.size >= ENROLL_POSE_STEPS.size) {
                        showEnrollDialog = true
                    }
                }
            },
            onResetSamples = {
                pendingSamples = emptyList()
            },
            galleryCount = pendingSamples.size,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Thanh điều khiển nổi phía dưới
        CameraBottomDock(
            personCount = persons.size,
            evalSession = evalSession,
            onOpenList = { showListDialog = true },
            onOpenEval = { showEvalDialog = true },
            onOpenLicense = { showLicenseDialog = true },
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        if (showLicenseDialog) {
            LicenseDialog(onDismiss = { showLicenseDialog = false })
        }

        if (showEvalDialog) {
            EvalControlDialog(
                currentSession = evalSession,
                logPath = evalLogger.file.name,
                onUpdateAndClose = { updated ->
                    evalSession = updated
                    showEvalDialog = false
                },
                onDismiss = { showEvalDialog = false }
            )
        }

        if (showEnrollDialog) {
            EnrollNameDialog(
                sampleCount = pendingSamples.size,
                onDismiss = {
                    showEnrollDialog = false
                    pendingSamples = emptyList()
                },
                onConfirm = { name ->
                    val packedTemplates = EmbeddingConverter.toByteArrayList(pendingSamples)
                    val count = pendingSamples.size
                    scope.launch {
                        personDao.insert(
                            PersonEntity(
                                name = name,
                                embedding = packedTemplates,
                                sampleCount = count
                            )
                        )
                    }
                    pendingSamples = emptyList()
                    showEnrollDialog = false
                }
            )
        }

        if (showListDialog) {
            PersonListDialog(
                persons = persons,
                onRename = { id, newName ->
                    scope.launch { personDao.updateName(id, newName) }
                    matchResult = matchResult?.let { current ->
                        if (current.top1Id == id) {
                            current.copy(
                                top1Name = newName,
                                displayName = if (current.isMatch) newName else current.displayName
                            )
                        } else {
                            current
                        }
                    }
                },
                onDelete = { id ->
                    scope.launch { personDao.deleteById(id) }
                },
                onDismiss = { showListDialog = false }
            )
        }
    }
}

@Composable
private fun CameraPermissionPrompt(
    onRequestPermission: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF090D16), Color(0xFF111827))
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF131B2E),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2563EB).copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(34.dp)) {
                        val w = size.width
                        val h = size.height
                        val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                        val color = Color(0xFF38BDF8)

                        drawRoundRect(
                            color = color,
                            topLeft = Offset(w * 0.08f, h * 0.24f),
                            size = androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.62f),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                            style = stroke
                        )
                        drawCircle(
                            color = color,
                            radius = w * 0.17f,
                            center = Offset(w * 0.5f, h * 0.55f),
                            style = stroke
                        )
                        drawLine(
                            color = color,
                            start = Offset(w * 0.34f, h * 0.24f),
                            end = Offset(w * 0.41f, h * 0.13f),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = color,
                            start = Offset(w * 0.41f, h * 0.13f),
                            end = Offset(w * 0.59f, h * 0.13f),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = color,
                            start = Offset(w * 0.59f, h * 0.13f),
                            end = Offset(w * 0.66f, h * 0.24f),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = "Quyền truy cập Camera",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = "Ứng dụng cần quyền camera để phát hiện và nhận diện khuôn mặt theo thời gian thực.",
                    color = Color(0xFF94A3B8),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(22.dp))

                Button(
                    onClick = onRequestPermission,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Text(
                        text = "Cấp quyền Camera",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraBottomDock(
    personCount: Int,
    evalSession: EvalSession,
    onOpenList: () -> Unit,
    onOpenEval: () -> Unit,
    onOpenLicense: () -> Unit,
    modifier: Modifier = Modifier
) {
    val recTransition = rememberInfiniteTransition(label = "recPulse")
    val recAlpha by recTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "recAlpha"
    )

    Surface(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        shape = RoundedCornerShape(28.dp),
        color = Color(0xFF0B111E).copy(alpha = 0.82f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier.padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenList)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val w = size.width
                        val h = size.height
                        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round)
                        val c = Color(0xFFE2E8F0)
                        drawCircle(
                            color = c,
                            radius = w * 0.2f,
                            center = Offset(w * 0.5f, h * 0.32f),
                            style = stroke
                        )
                        drawArc(
                            color = c,
                            startAngle = 195f,
                            sweepAngle = 150f,
                            useCenter = false,
                            topLeft = Offset(w * 0.14f, h * 0.56f),
                            size = androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.52f),
                            style = stroke
                        )
                    }
                    Text(
                        text = "Danh bạ",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xFF38BDF8).copy(alpha = 0.20f)
                    ) {
                        Text(
                            text = "$personCount",
                            color = Color(0xFF7DD3FC),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = if (evalSession.isRecording) {
                    Color(0xFFEF4444).copy(alpha = 0.22f)
                } else {
                    Color.White.copy(alpha = 0.10f)
                },
                border = if (evalSession.isRecording) {
                    BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.65f))
                } else {
                    null
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenEval)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (evalSession.isRecording) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF44EFA5).copy(alpha = recAlpha))
                        )
                    } else {
                        Canvas(modifier = Modifier.size(16.dp)) {
                            val w = size.width
                            val h = size.height
                            val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round)
                            val c = Color(0xFFCBD5E1)
                            val path = Path().apply {
                                moveTo(w * 0.15f, h * 0.85f)
                                lineTo(w * 0.85f, h * 0.85f)
                                moveTo(w * 0.25f, h * 0.65f)
                                lineTo(w * 0.25f, h * 0.45f)
                                moveTo(w * 0.50f, h * 0.65f)
                                lineTo(w * 0.50f, h * 0.22f)
                                moveTo(w * 0.75f, h * 0.65f)
                                lineTo(w * 0.75f, h * 0.36f)
                            }
                            drawPath(path, color = c, style = stroke)
                        }
                    }

                    Text(
                        text = if (evalSession.isRecording) "REC: ${evalSession.condition}" else "Eval CSV",
                        color = if (evalSession.isRecording) Color(0xFFFCA5A5) else Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onOpenLicense)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Canvas(modifier = Modifier.size(15.dp)) {
                        val w = size.width
                        val h = size.height
                        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        val c = Color(0xFFCBD5E1)
                        drawRoundRect(
                            color = c,
                            topLeft = Offset(w * 0.16f, h * 0.10f),
                            size = androidx.compose.ui.geometry.Size(w * 0.68f, h * 0.80f),
                            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                            style = stroke
                        )
                        drawLine(
                            color = c,
                            start = Offset(w * 0.32f, h * 0.38f),
                            end = Offset(w * 0.68f, h * 0.38f),
                            strokeWidth = 1.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = c,
                            start = Offset(w * 0.32f, h * 0.60f),
                            end = Offset(w * 0.62f, h * 0.60f),
                            strokeWidth = 1.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                    Text(
                        text = "License",
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}