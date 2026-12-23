package com.example.facerecognition

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row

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
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Cấp quyền Camera")
            }
        }
        return
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val detector = remember { YuNetLiveDetector(context) }
    val embedder = remember { SFaceEmbedder(context) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var showDebug by remember { mutableStateOf(true) }
    val matchConfig = remember { MatchConfig(thresholdT = 0.363f, marginM = 0.05f, useMargin = true) }
    val evalLogger = remember { EvalLogger(context) }
    var evalSession by remember { mutableStateOf(EvalSession()) }
    var showEvalDialog by remember { mutableStateOf(false) }
    val latestEvalSession by rememberUpdatedState(evalSession)

    val db = remember { AppDatabase.getInstance(context) }
    val personDao = remember { db.personDao() }
    val scope = rememberCoroutineScope()
    val persons by personDao.getAllFlow().collectAsState(initial = emptyList())
    val gallery = remember(persons) {
        persons.map { p ->
            GalleryTemplate(
                id = p.id,
                name = p.name,
                embedding = EmbeddingConverter.toFloatArray(p.embedding)
            )
        }
    }
    // Luôn giữ tham chiếu danh bạ mới nhất cho lambda của ImageAnalysis
    val latestGallery by rememberUpdatedState(gallery)

    var pendingSamples by remember { mutableStateOf(listOf<FloatArray>()) }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var showListDialog by remember { mutableStateOf(false) }

    val csvFile = remember {
        File(context.getExternalFilesDir(null), "g3_timing.csv").apply {
            if (!exists()) {
                writeText("timestamp_ms,frame_w,frame_h,faces,detect_ms,embed_ms,total_ms,dim,norm\n")
            }
        }
    }
    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }

    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdown()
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

                    var lastFrameTimeMs = 0L
                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        val now = System.currentTimeMillis()
                        if (now - lastFrameTimeMs >= 80L) {
                            lastFrameTimeMs = now
                            try {
                                val mat = imageProxy.toRotatedRgbaMat(isFrontCamera = actualIsFront)
                                val result = detector.detect(mat)
                                var embedMs = 0.0
                                var dim = 0
                                var norm = 0f

                                if (result.bgrMat != null && result.firstFaceRow != null) {
                                    val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                    lastEmbedding = emb.embedding
                                    matchResult = FaceMatcher.match(emb.embedding, latestGallery, matchConfig)
                                    embedMs = emb.embedMs
                                    dim = emb.embedding.size
                                    norm = emb.norm
                                    result.firstFaceRow.release()
                                } else {
                                    matchResult = null
                                }

                                detectResult = result
                                lastEmbedMs = embedMs
                                evalLogger.logFrame(
                                    session = latestEvalSession,
                                    detectResult = result,
                                    embedMs = embedMs,
                                    matchResult = matchResult
                                )

                                val totalMs = result.detectMs + embedMs
                                val line = String.format(
                                    Locale.US,
                                    "%d,%d,%d,%d,%.2f,%.2f,%.2f,%d,%.4f\n",
                                    System.currentTimeMillis(),
                                    result.frameWidth,
                                    result.frameHeight,
                                    result.faces.size,
                                    result.detectMs,
                                    embedMs,
                                    totalMs,
                                    dim,
                                    norm
                                )
                                csvFile.appendText(line)

                                Log.i(
                                    "GateG3",
                                    String.format(
                                        Locale.US,
                                        "Frame %dx%d | Faces: %d | detect: %.2f ms | embed: %.2f ms | total: %.2f ms | dim=%d | norm=%.3f",
                                        result.frameWidth,
                                        result.frameHeight,
                                        result.faces.size,
                                        result.detectMs,
                                        embedMs,
                                        totalMs,
                                        dim,
                                        norm
                                    )
                                )
                                mat.release()
                            } catch (e: Exception) {
                                Log.e("GateG3", "G3 detect+embed failed", e)
                            }
                        }
                        imageProxy.close()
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
            frameHeight = detectResult.frameHeight
        )

        RecognitionInfoPanel(
            matchResult = matchResult,
            detectMs = detectResult.detectMs,
            embedMs = lastEmbedMs,
            showDebug = showDebug,
            onToggleDebug = { showDebug = !showDebug },
            onEnrollSample = {
                val emb = lastEmbedding
                if (emb != null) {
                    val updated = pendingSamples + emb
                    pendingSamples = updated
                    if (updated.size >= 3) {
                        showEnrollDialog = true
                    }
                }
            },
            galleryCount = pendingSamples.size,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Nút mở danh sách người đã đăng ký trong Room DB
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(onClick = { showListDialog = true }) {
                Text("Danh bạ (${persons.size})")
            }
            Button(onClick = { showEvalDialog = true }) {
                Text(if (evalSession.isRecording) "REC: ${evalSession.condition}" else "Eval CSV")
            }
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
                    val template = EmbeddingConverter.averageAndNormalize(pendingSamples)
                    val count = pendingSamples.size
                    scope.launch {
                        personDao.insert(
                            PersonEntity(
                                name = name,
                                embedding = EmbeddingConverter.toByteArray(template),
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
                onDelete = { id ->
                    scope.launch { personDao.deleteById(id) }
                },
                onDismiss = { showListDialog = false }
            )
        }
    }
}