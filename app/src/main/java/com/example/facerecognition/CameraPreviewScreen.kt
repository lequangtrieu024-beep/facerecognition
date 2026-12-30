package com.example.facerecognition

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

internal const val FACE_IOU_RESET_THRESHOLD = 0.4f
private const val NO_FACE_IDLE_FRAMES = 15
private const val IDLE_NO_FACE_INTERVAL_MS = 100L

internal fun computeFaceIoU(a: FaceBox, b: FaceBox): Float {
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
fun CameraPreviewScreen(
    useFrontCamera: Boolean = true,
    onEnrollmentActiveChanged: (Boolean) -> Unit = {},
) {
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
    val spoofDetector = remember { MiniFASNetSpoofDetector(context, useDualModel = true) }
    val spoofSmoother = remember { SpoofTemporalSmoother(windowSize = 3, spoofVotesRequired = 2) }
    val matchSmoother = remember { MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2) }
    val embedder = remember { SFaceEmbedder(context) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var spoofResult by remember { mutableStateOf<SpoofResult?>(null) }
    var qualityBadge by remember { mutableStateOf<String?>(null) }
    var qualityHint by remember { mutableStateOf<String?>(null) }
    var livenessEnabled by remember { mutableStateOf(true) }
    val latestLivenessEnabled by rememberUpdatedState(livenessEnabled)
    var useGpuBackend by remember { mutableStateOf(false) }
    val latestUseGpuBackend by rememberUpdatedState(useGpuBackend)
    var activeBackendLabel by remember { mutableStateOf(embedder.activeBackend.label) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    val initialThermal = remember { thermalGovernor.current() }
    var batteryTempC by remember { mutableFloatStateOf(initialThermal.batteryTempC) }
    var thermalMode by remember { mutableStateOf(initialThermal.displayLabel) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var showDebug by remember { mutableStateOf(true) }
    val matchConfig = remember { MatchConfig(thresholdT = 0.6f, marginM = 0.05f, useMargin = true) }
    val evalLogger = remember { EvalLogger(context) }
    val metricsLogger = remember { MetricsConsoleLogger(mode = "CAMERA") }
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

    val qualityEvaluator = remember { EnrollmentQualityEvaluator() }
    val enrollController = remember { EnrollmentSessionController() }
    val manualCaptureRequested = remember { AtomicBoolean(false) }
    var enrollUiState by remember { mutableStateOf(EnrollmentUiState()) }

    LaunchedEffect(enrollUiState.isActive) {
        onEnrollmentActiveChanged(enrollUiState.isActive)
    }

    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }
    val hasHardwareCamera = remember(context) {
        runCatching {
            val cm = context.getSystemService(CameraManager::class.java)
            cm != null && cm.cameraIdList.isNotEmpty()
        }.getOrDefault(false)
    }
    var cameraErrorMessage by remember(hasHardwareCamera) {
        mutableStateOf(
            if (hasHardwareCamera) {
                null
            } else {
                "Thiết bị không có camera khả dụng (0 camera).\nHãy bấm \"Cam PC\" (dùng webcam máy tính), \"Mẫu từ ảnh\" hoặc \"Chọn Video\" bên dưới."
            }
        )
    }
    var boundCameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var boundPreview by remember { mutableStateOf<Preview?>(null) }
    var boundImageAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }
    var actualIsFrontState by remember { mutableStateOf(useFrontCamera) }
    val latestActualIsFront by rememberUpdatedState(actualIsFrontState)
    val latestUseFrontCamera by rememberUpdatedState(useFrontCamera)
    val cameraResetToken = remember { java.util.concurrent.atomic.AtomicInteger(0) }

    LaunchedEffect(useFrontCamera, boundCameraProvider, boundPreview, boundImageAnalysis) {
        val provider = boundCameraProvider ?: return@LaunchedEffect
        val preview = boundPreview ?: return@LaunchedEffect
        val analysis = boundImageAnalysis ?: return@LaunchedEffect

        val preferredSelector = if (useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val selector = try {
            when {
                provider.hasCamera(preferredSelector) -> preferredSelector
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                else -> null
            }
        } catch (e: Exception) {
            Log.e("CamX", "Error checking available cameras", e)
            null
        }
        if (selector == null) return@LaunchedEffect

        val nextIsFront = (selector == CameraSelector.DEFAULT_FRONT_CAMERA)
        actualIsFrontState = nextIsFront
        spoofSmoother.reset()
        matchSmoother.reset()
        spoofResult = null
        qualityBadge = null
        qualityHint = null
        matchResult = null
        lastEmbedding = null
        lastEmbedMs = 0.0
        detectResult = DetectResult(emptyList(), 0, 0, 0.0)
        cameraResetToken.incrementAndGet()

        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            Log.i("CamX", "CameraX rebound OK | front=$nextIsFront")
        } catch (e: Exception) {
            Log.e("CamX", "CameraX rebind failed", e)
        }
    }

    val isDisposed = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            runCatching { boundImageAnalysis?.clearAnalyzer() }
            runCatching { boundCameraProvider?.unbindAll() }
            // Đợi frame hiện tại hoàn tất trên chính single-thread executor trước khi giải phóng tài nguyên native
            runCatching {
                analysisExecutor.execute {
                    evalLogger.close()
                    preprocessor.release()
                    qualityEvaluator.release()
                    spoofDetector.release()
                    detector.release()
                    embedder.release()
                }
            }
            analysisExecutor.shutdown()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (hasHardwareCamera && cameraErrorMessage == null) {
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
                        val cameraProvider = try {
                            cameraProviderFuture.get()
                        } catch (e: Exception) {
                            Log.e("CamX", "CameraX initialization failed (0 cameras or unavailable)", e)
                            cameraErrorMessage = "Không thể khởi tạo Camera trên thiết bị này.\nHãy bấm \"Chọn Video\" bên dưới để kiểm thử."
                            return@addListener
                        }

                        val preferredSelector = if (latestUseFrontCamera) {
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        } else {
                            CameraSelector.DEFAULT_BACK_CAMERA
                        }

                        val cameraSelector = try {
                            when {
                                cameraProvider.hasCamera(preferredSelector) -> preferredSelector
                                cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                                cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                                else -> null
                            }
                        } catch (e: Exception) {
                            Log.e("CamX", "Error checking available cameras", e)
                            null
                        }

                        if (cameraSelector == null) {
                            Log.e("CamX", "Device/Emulator has NO available camera at all")
                            cameraErrorMessage = "Thiết bị không có camera khả dụng.\nHãy bấm \"Chọn Video\" bên dưới để kiểm thử."
                            return@addListener
                        }

                    val actualIsFront = (cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA)
                    actualIsFrontState = actualIsFront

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

                    boundCameraProvider = cameraProvider
                    boundPreview = preview
                    boundImageAnalysis = imageAnalysis

                    var framesSinceLastEmbed = Int.MAX_VALUE
                    var framesSinceLastSpoof = Int.MAX_VALUE
                    var consecutiveNoFaceFrames = 0
                    var consecutiveLowQualityFrames = 0
                    var lastProcessedElapsedMs = 0L
                    var lastPrimaryFace: FaceBox? = null
                    var cachedSpoofResult: SpoofResult? = null
                    var cachedMatchResult: MatchResult? = null
                    var cachedEmbedding: FloatArray? = null
                    var lastMatchedGallery: List<GalleryTemplate>? = null
                    var appliedUseGpu = false
                    var lastResetToken = cameraResetToken.get()
                    val frameTimestampsMs = ArrayDeque<Long>()

                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        if (isDisposed.get()) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        val curToken = cameraResetToken.get()
                        if (curToken != lastResetToken) {
                            lastResetToken = curToken
                            framesSinceLastEmbed = Int.MAX_VALUE
                            framesSinceLastSpoof = Int.MAX_VALUE
                            consecutiveNoFaceFrames = 0
                            consecutiveLowQualityFrames = 0
                            lastPrimaryFace = null
                            cachedSpoofResult = null
                            cachedMatchResult = null
                            cachedEmbedding = null
                            lastMatchedGallery = null
                            frameTimestampsMs.clear()
                        }
                        // Chuyển CPU <-> GPU/NNAPI ngay trên luồng nền (không làm đơ UI)
                        val wantGpu = latestUseGpuBackend
                        if (wantGpu != appliedUseGpu) {
                            appliedUseGpu = wantGpu
                            val nextBackend = embedder.switchMode(wantGpu)
                            activeBackendLabel = nextBackend.label
                            framesSinceLastEmbed = Int.MAX_VALUE
                        }
                        val frameStartElapsed = SystemClock.elapsedRealtime()
                        val thermal = thermalGovernor.current(frameStartElapsed)
                        batteryTempC = thermal.batteryTempC
                        thermalMode = thermal.displayLabel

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
                            val bgrMat = preprocessor.processToBgr(imageProxy, isFrontCamera = latestActualIsFront)
                                ?: return@setAnalyzer
                            val result = detector.detectBgr(bgrMat)
                            resultToRelease = result

                            if (enrollController.isSessionActive()) {
                                val targetSlot = enrollController.currentSlot()
                                val manualNow = manualCaptureRequested.getAndSet(false)
                                val hasSingleFace = result.faces.size == 1 && result.bgrMat != null && result.firstFaceRow != null

                                if (manualNow && hasSingleFace) {
                                    val livenessOk = if (latestLivenessEnabled) {
                                        val liveSpoof = spoofSmoother.push(spoofDetector.predict(bgrMat, result.faces[0]))
                                        spoofResult = liveSpoof
                                        if (!liveSpoof.isReal) {
                                            enrollUiState = enrollUiState.copy(
                                                statusMessage = "${liveSpoof.warningText} — không thể lưu mẫu",
                                                statusLevel = EnrollStatusLevel.WARNING,
                                            )
                                        }
                                        liveSpoof.isReal
                                    } else {
                                        true
                                    }
                                    if (livenessOk) {
                                        val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                        if (emb.embedding.isNotEmpty()) {
                                            lastEmbedding = emb.embedding
                                            lastEmbedMs = emb.embedMs
                                            when (val committed = enrollController.tryCommitSample(emb.embedding, frameStartElapsed, enforceDiversity = false)) {
                                                is EnrollFrameOutcome.Completed -> {
                                                    pendingSamples = committed.samples
                                                    enrollUiState = committed.uiState
                                                    showEnrollDialog = true
                                                }
                                                is EnrollFrameOutcome.InProgress -> enrollUiState = committed.uiState
                                                is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> enrollUiState = committed.uiState
                                            }
                                        }
                                    }
                                } else {
                                    val qResult = qualityEvaluator.evaluate(
                                        bgrMat = bgrMat,
                                        detectResult = result,
                                        targetSlot = targetSlot,
                                        baselinePose = enrollController.baselinePose(),
                                        isRealCheck = if (latestLivenessEnabled) { mat, face ->
                                            val liveSpoof = spoofSmoother.push(spoofDetector.predict(mat, face))
                                            spoofResult = liveSpoof
                                            liveSpoof.isReal
                                        } else null,
                                    )
                                    when (val outcome = enrollController.onQualityEvaluated(qResult, frameStartElapsed)) {
                                        is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> {
                                            if (hasSingleFace) {
                                                val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                                if (emb.embedding.isNotEmpty()) {
                                                    lastEmbedding = emb.embedding
                                                    lastEmbedMs = emb.embedMs
                                                    when (val committed = enrollController.tryCommitSample(emb.embedding, frameStartElapsed)) {
                                                        is EnrollFrameOutcome.Completed -> {
                                                            pendingSamples = committed.samples
                                                            enrollUiState = committed.uiState
                                                            showEnrollDialog = true
                                                        }
                                                        is EnrollFrameOutcome.InProgress -> enrollUiState = committed.uiState
                                                        is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> enrollUiState = committed.uiState
                                                    }
                                                }
                                            } else {
                                                enrollUiState = outcome.uiState
                                            }
                                        }
                                        is EnrollFrameOutcome.InProgress -> enrollUiState = outcome.uiState
                                        is EnrollFrameOutcome.Completed -> {
                                            pendingSamples = outcome.samples
                                            enrollUiState = outcome.uiState
                                            showEnrollDialog = true
                                        }
                                    }
                                }
                                val uiDetectResult = result.copy(bgrMat = null, firstFaceRow = null)
                                detectResult = uiDetectResult
                                return@setAnalyzer
                            }

                            var embedMs = 0.0
                            val primaryFace = result.faces.firstOrNull()
                            val currentGallery = latestGallery

                            if (primaryFace != null && result.bgrMat != null && result.firstFaceRow != null) {
                                consecutiveNoFaceFrames = 0

                                // Lọc mặt quá xa / quá nhỏ / score thấp trước khi chạy MiniFASNet và SFace
                                val qVerdict = MatchQualityGate.evaluate(
                                    faceWidth = primaryFace.width,
                                    faceScore = primaryFace.score,
                                    frameWidth = result.frameWidth,
                                    frameHeight = result.frameHeight,
                                )
                                if (!qVerdict.isAcceptable) {
                                    consecutiveLowQualityFrames++
                                    // Chỉ reset lịch sử khi chất lượng thấp kéo dài >= 3 frame để tránh 1 frame rung nhẹ làm nháy Unknown
                                    if (consecutiveLowQualityFrames >= 3) {
                                        spoofSmoother.reset()
                                        matchSmoother.reset()
                                        cachedSpoofResult = null
                                        spoofResult = null
                                        qualityBadge = qVerdict.badge
                                        qualityHint = qVerdict.hint
                                        lastPrimaryFace = null
                                        cachedMatchResult = null
                                        cachedEmbedding = null
                                        lastEmbedding = null
                                        matchResult = null
                                        lastEmbedMs = 0.0
                                        framesSinceLastEmbed = Int.MAX_VALUE
                                        framesSinceLastSpoof = Int.MAX_VALUE
                                    }
                                } else {
                                    consecutiveLowQualityFrames = 0
                                    qualityBadge = null
                                    qualityHint = null

                                    val faceShifted = lastPrimaryFace == null ||
                                        computeFaceIoU(lastPrimaryFace!!, primaryFace) < FACE_IOU_RESET_THRESHOLD

                                    // Chạy Anti-Spoofing (MiniFASNetV2 + V1SE) với chu kỳ 2-3 frame khi mặt đứng yên & đã Real
                                    // để tăng FPS và giảm tải CPU, nhưng chạy ngay lập tức nếu mặt dịch hoặc đang báo Giả mạo
                                    val smoothedSpoof = if (latestLivenessEnabled) {
                                        val prevSpoof = cachedSpoofResult
                                        val spoofInterval = if (thermal.label == "COOL") 2 else 3
                                        val shouldRunSpoof = prevSpoof == null ||
                                            !prevSpoof.isReal ||
                                            faceShifted ||
                                            framesSinceLastSpoof >= spoofInterval
                                        if (shouldRunSpoof) {
                                            framesSinceLastSpoof = 1
                                            spoofSmoother.push(spoofDetector.predict(result.bgrMat, primaryFace))
                                                .also { cachedSpoofResult = it }
                                        } else {
                                            framesSinceLastSpoof++
                                            prevSpoof
                                        }
                                    } else {
                                        cachedSpoofResult = null
                                        framesSinceLastSpoof = Int.MAX_VALUE
                                        null
                                    }
                                    spoofResult = smoothedSpoof

                                    if (smoothedSpoof != null && !smoothedSpoof.isReal) {
                                        // Bỏ qua SFace (~235 ms) khi phát hiện giả mạo để tiết kiệm CPU và giảm nóng máy
                                        matchSmoother.reset()
                                        lastPrimaryFace = primaryFace
                                        cachedMatchResult = null
                                        cachedEmbedding = null
                                        lastEmbedding = null
                                        matchResult = null
                                        lastEmbedMs = 0.0
                                        framesSinceLastEmbed = Int.MAX_VALUE
                                    } else {
                                        // Không reset matchSmoother chỉ vì mặt dịch nhẹ (IoU < 0.4) — nếu vẫn là cùng 1 người
                                        // thì tránh bị nháy về Unknown dù điểm vẫn vượt T; người khác bước vào sẽ tự tách bằng top1Id.
                                        val needConfirm = matchSmoother.needsConfirmation(cachedMatchResult)
                                        val shouldRunEmbed = cachedMatchResult == null ||
                                            cachedEmbedding == null ||
                                            faceShifted ||
                                            needConfirm ||
                                            framesSinceLastEmbed >= thermal.embedIntervalFrames

                                        if (shouldRunEmbed) {
                                            val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                            if (emb.embedding.isNotEmpty()) {
                                                cachedEmbedding = emb.embedding
                                                lastEmbedding = emb.embedding
                                                val rawMatch = FaceMatcher.match(emb.embedding, currentGallery, matchConfig)
                                                cachedMatchResult = matchSmoother.push(rawMatch)
                                                lastMatchedGallery = currentGallery
                                                embedMs = emb.embedMs
                                                lastEmbedMs = emb.embedMs
                                                framesSinceLastEmbed = 1
                                            }
                                        } else {
                                            framesSinceLastEmbed++
                                            // Nếu danh bạ vừa thay đổi (thêm/sửa/xóa), match lại ngay bằng embedding hiện có (~0.3ms)
                                            if (currentGallery !== lastMatchedGallery && cachedEmbedding != null) {
                                                matchSmoother.reset()
                                                cachedMatchResult = matchSmoother.push(
                                                    FaceMatcher.match(cachedEmbedding!!, currentGallery, matchConfig)
                                                )
                                                lastMatchedGallery = currentGallery
                                            }
                                        }
                                        lastPrimaryFace = primaryFace
                                        matchResult = cachedMatchResult
                                    }
                                }
                            } else {
                                consecutiveNoFaceFrames++
                                consecutiveLowQualityFrames = 0
                                // Chịu được 1-2 frame hụt mặt thoáng qua để khỏi xóa lịch sử và gây nháy Unknown
                                if (consecutiveNoFaceFrames >= 3) {
                                    spoofSmoother.reset()
                                    matchSmoother.reset()
                                    cachedSpoofResult = null
                                    spoofResult = null
                                    qualityBadge = null
                                    qualityHint = null
                                    lastPrimaryFace = null
                                    cachedMatchResult = null
                                    cachedEmbedding = null
                                    lastEmbedding = null
                                    matchResult = null
                                    lastEmbedMs = 0.0
                                    framesSinceLastEmbed = Int.MAX_VALUE
                                    framesSinceLastSpoof = Int.MAX_VALUE
                                }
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

                            metricsLogger.maybeLog(
                                nowElapsedMs = nowElapsed,
                                fps = liveFps,
                                detectResult = uiDetectResult,
                                spoofResult = cachedSpoofResult,
                                livenessEnabled = latestLivenessEnabled,
                                embedMs = lastEmbedMs,
                                backendLabel = embedder.activeBackend.label,
                                matchResult = cachedMatchResult,
                                qualityBadge = qualityBadge,
                                tempC = thermal.batteryTempC,
                                thermalDisplayLabel = thermal.displayLabel,
                                gallerySize = currentGallery.size,
                                thresholdT = matchConfig.thresholdT,
                            )
                        } catch (e: Exception) {
                            Log.e("GateG3", "G3 detect+embed failed", e)
                        } finally {
                            resultToRelease?.firstFaceRow?.release()
                            imageProxy.close()
                        }
                    }

                    // Bind lần đầu và khi đổi cam trước/sau được thực hiện tập trung tại LaunchedEffect(useFrontCamera, ...)
                }, ContextCompat.getMainExecutor(ctx))

                    previewView
                }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF090D16))
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = cameraErrorMessage ?: "Không có camera khả dụng.",
                    color = Color(0xFFCBD5E1),
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        FaceOverlay(
            faces = detectResult.faces,
            frameWidth = detectResult.frameWidth,
            frameHeight = detectResult.frameHeight,
            isMatch = matchResult?.isMatch,
            isSpoof = spoofResult?.isReal == false,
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

        if (enrollUiState.isActive) {
            EnrollmentGuideOverlay(
                state = enrollUiState,
                showMetrics = showDebug,
                onManualCapture = {
                    manualCaptureRequested.set(true)
                },
                onSkipSlot = {
                    when (val outcome = enrollController.skipCurrentSlot(SystemClock.elapsedRealtime())) {
                        is EnrollFrameOutcome.Completed -> {
                            pendingSamples = outcome.samples
                            enrollUiState = outcome.uiState
                            showEnrollDialog = true
                        }
                        is EnrollFrameOutcome.InProgress -> enrollUiState = outcome.uiState
                        is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> enrollUiState = outcome.uiState
                    }
                },
                onCancel = {
                    manualCaptureRequested.set(false)
                    enrollUiState = enrollController.cancel()
                    pendingSamples = emptyList()
                },
            )
        } else {
            RecognitionInfoPanel(
                matchResult = matchResult,
                detectMs = detectResult.detectMs,
                embedMs = lastEmbedMs,
                spoofResult = spoofResult,
                qualityBadge = qualityBadge,
                qualityHint = qualityHint,
                livenessEnabled = livenessEnabled,
                onToggleLiveness = {
                    val next = !livenessEnabled
                    livenessEnabled = next
                    if (!next) {
                        spoofSmoother.reset()
                        spoofResult = null
                    }
                },
                useGpuBackend = useGpuBackend,
                activeBackendLabel = activeBackendLabel,
                onToggleComputeMode = {
                    useGpuBackend = !useGpuBackend
                    activeBackendLabel = if (useGpuBackend) "Đang chuyển GPU..." else "Đang chuyển CPU..."
                },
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
                onStartGuidedEnroll = {
                    pendingSamples = emptyList()
                    enrollUiState = enrollController.start(SystemClock.elapsedRealtime())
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
        }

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
                    colors = listOf(Color(0xFF090A16), Color(0xFF111827))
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
internal fun CameraBottomDock(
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
            .padding(horizontal = 10.dp, vertical = 10.dp),
        shape = RoundedCornerShape(28.dp),
        color = Color(0xFF0B111E).copy(alpha = 0.85f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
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
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Canvas(modifier = Modifier.size(14.dp)) {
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
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xFF38BDF8).copy(alpha = 0.20f)
                    ) {
                        Text(
                            text = "$personCount",
                            color = Color(0xFF7DD3FC),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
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
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (evalSession.isRecording) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF44EFA5).copy(alpha = recAlpha))
                        )
                    } else {
                        Canvas(modifier = Modifier.size(14.dp)) {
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
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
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
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Canvas(modifier = Modifier.size(13.dp)) {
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
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}