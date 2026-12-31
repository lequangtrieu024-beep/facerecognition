package com.example.facerecognition.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import com.example.facerecognition.ai.AdaptiveDistanceController
import com.example.facerecognition.ai.DetectResult
import com.example.facerecognition.ai.DistanceZone
import com.example.facerecognition.ai.FaceRecognitionPipeline
import com.example.facerecognition.ai.GalleryTemplate
import com.example.facerecognition.ai.MatchResult
import com.example.facerecognition.ai.MiniFASNetSpoofDetector
import com.example.facerecognition.ai.SpoofResult
import com.example.facerecognition.data.AppDatabase
import com.example.facerecognition.data.AppSettingsStore
import com.example.facerecognition.data.CaptureResolutionMode
import com.example.facerecognition.data.EmbeddingConverter
import com.example.facerecognition.data.GalleryBackupManager
import com.example.facerecognition.data.PersonEntity
import com.example.facerecognition.enrollment.EnrollmentUiState
import com.example.facerecognition.media.CameraOpticsCalculator
import com.example.facerecognition.media.FramePreprocessor
import com.example.facerecognition.media.OrientationRotationHelper
import com.example.facerecognition.telemetry.EvalSession
import com.example.facerecognition.ui.dialogs.EnrollNameDialog
import com.example.facerecognition.ui.dialogs.EvalControlDialog
import com.example.facerecognition.ui.dialogs.HistoryDialog
import com.example.facerecognition.ui.dialogs.LicenseDialog
import com.example.facerecognition.ui.dialogs.PersonListDialog
import com.example.facerecognition.ui.overlay.ENROLL_POSE_STEPS
import com.example.facerecognition.ui.overlay.EnrollmentGuideOverlay
import com.example.facerecognition.ui.overlay.FaceOverlay
import com.example.facerecognition.ui.overlay.FaceOverlayItem
import com.example.facerecognition.ui.overlay.RecognitionInfoPanel
import com.example.facerecognition.ui.overlay.SmartZoomControlBar


@Composable
fun CameraPreviewScreen(
    useFrontCamera: Boolean = true,
    onEnrollmentActiveChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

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

    val settings by AppSettingsStore.observe(context).collectAsState()
    val latestSettings by rememberUpdatedState(settings)

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val preprocessor = remember { FramePreprocessor() }
    val pipeline = remember {
        FaceRecognitionPipeline(
            context = context,
            mode = "CAMERA",
            initialUseGpu = settings.useGpuBackend,
            initialUseInt8 = settings.useInt8SFace,
            initialMaxInputSide = settings.yunetMaxInputSide,
        )
    }

    val initialThermal = remember { pipeline.currentThermal() }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var spoofResult by remember { mutableStateOf<SpoofResult?>(null) }
    var qualityBadge by remember { mutableStateOf<String?>(null) }
    var qualityHint by remember { mutableStateOf<String?>(null) }
    var activeBackendLabel by remember { mutableStateOf(pipeline.activeBackendLabel) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    var batteryTempC by remember { mutableFloatStateOf(initialThermal.batteryTempC) }
    var thermalMode by remember { mutableStateOf(initialThermal.displayLabel) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var labeledFaces by remember { mutableStateOf<List<FaceOverlayItem>>(emptyList()) }
    var showDebug by remember { mutableStateOf(true) }

    var evalSession by remember { mutableStateOf(EvalSession()) }
    val latestEvalSession by rememberUpdatedState(evalSession)

    val db = remember { AppDatabase.getInstance(context) }
    val personDao = remember { db.personDao() }
    val logDao = remember { db.recognitionLogDao() }
    val persons by personDao.getAllFlow().collectAsState(initial = emptyList())
    val historyLogs by logDao.getRecentFlow(200).collectAsState(initial = emptyList())
    val gallery = remember(persons) {
        persons.mapNotNull { p ->
            val templates = EmbeddingConverter.toTemplates(p.embedding)
            if (templates.isEmpty()) return@mapNotNull null
            GalleryTemplate(
                id = p.id,
                name = p.name,
                embedding = templates.first(),
                templates = templates,
            )
        }
    }
    val latestGallery by rememberUpdatedState(gallery)

    var pendingSamples by remember { mutableStateOf(listOf<FloatArray>()) }
    var pendingAvatarJpeg by remember { mutableStateOf<ByteArray?>(null) }
    var updatingPersonTarget by remember { mutableStateOf<PersonEntity?>(null) }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var showListDialog by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var showEvalDialog by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }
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
    var boundPreviewView by remember { mutableStateOf<PreviewView?>(null) }
    var boundImageAnalysis by remember { mutableStateOf<ImageAnalysis?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var boundAnalyzer by remember { mutableStateOf<ImageAnalysis.Analyzer?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1.0f) }
    var maxSafeZoom by remember { mutableFloatStateOf(1.0f) }
    var showZoomSlider by remember { mutableStateOf(false) }
    val adaptiveDistance = remember { AdaptiveDistanceController() }
    var activeDistanceZone by remember { mutableStateOf(DistanceZone.NEAR) }
    var actualIsFrontState by remember { mutableStateOf(useFrontCamera) }
    val latestActualIsFront by rememberUpdatedState(actualIsFrontState)
    val latestUseFrontCamera by rememberUpdatedState(useFrontCamera)
    val cameraResetToken = remember { AtomicInteger(0) }
    val deviceRotationRef = remember { AtomicInteger(Surface.ROTATION_0) }
    val isDisposed = remember { AtomicBoolean(false) }

    val applyCameraZoom: (Float, Boolean) -> Unit = { requested, fromAuto ->
        val safeMax = maxSafeZoom.coerceAtLeast(1.0f)
        val clamped = requested.coerceIn(1.0f, safeMax)
        zoomRatio = clamped
        runCatching { boundCamera?.cameraControl?.setZoomRatio(clamped) }
        pipeline.onZoomRatioChanged(clamped)
        if (!fromAuto) {
            adaptiveDistance.syncManualZoom(clamped, SystemClock.elapsedRealtime())
            if (settings.autoAdaptiveDistance) {
                AppSettingsStore.update(context) { it.copy(autoAdaptiveDistance = false) }
            }
        }
    }

    // Cache góc FOV phần cứng (chỉ gọi CameraManager 1 lần khi đổi cam / đổi độ phân giải, KHÔNG gọi IPC mỗi frame!)
    val cachedBaseFov = remember(actualIsFrontState, detectResult.frameWidth, detectResult.frameHeight) {
        if (detectResult.frameWidth <= 0 || detectResult.frameHeight <= 0) {
            CameraOpticsCalculator.defaultFovDeg(actualIsFrontState, 480, 640)
        } else {
            CameraOpticsCalculator.queryHardwareHorizontalFovDeg(
                context = context,
                isFrontCamera = actualIsFrontState,
                frameWidth = detectResult.frameWidth,
                frameHeight = detectResult.frameHeight,
            )
        }
    }
    val latestBaseFov by rememberUpdatedState(cachedBaseFov)
    val latestDistanceZoneLabel by rememberUpdatedState(activeDistanceZone.label)

    // Tự động thích ứng Zoom & chế độ xử lý theo đúng khoảng cách thực (Gần <1m, Trung 1-2m, Xa >=2m)
    LaunchedEffect(
        detectResult,
        qualityBadge,
        settings.autoAdaptiveDistance,
        maxSafeZoom,
        cachedBaseFov,
        enrollUiState.isActive,
    ) {
        if (enrollUiState.isActive || !settings.autoAdaptiveDistance || maxSafeZoom <= 1.05f) return@LaunchedEffect
        if (detectResult.frameWidth <= 0 || detectResult.frameHeight <= 0) return@LaunchedEffect
        val estDistM = CameraOpticsCalculator.computeSummary(
            baseHorizontalFovDeg = cachedBaseFov,
            frameWidth = detectResult.frameWidth,
            frameHeight = detectResult.frameHeight,
            zoomRatio = zoomRatio,
            minFaceWidthPx = settings.minFaceWidthPx,
            yunetMaxInputSide = settings.yunetMaxInputSide,
            primaryFaceWidthPx = detectResult.faces.firstOrNull()?.width,
            isDigitalCrop = false,
        ).estimatedFaceDistanceM
        val decision = adaptiveDistance.update(
            estimatedDistanceM = estDistM,
            currentZoomRatio = zoomRatio,
            maxSafeZoom = maxSafeZoom,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            tooCloseTriggered = (qualityBadge == "QUÁ GẦN"),
        )
        activeDistanceZone = decision.zone
        if (decision.zoomChanged) {
            applyCameraZoom(decision.recommendedZoom, true)
        }
    }

    // Theo dõi góc xoay vật lý của điện thoại (kể cả khi khóa xoay màn hình Auto-Rotate OFF)
    // để luôn dựng thẳng khuôn mặt cho YuNet / MiniFASNet / SFace khi người dùng quay ngang máy
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                val prev = deviceRotationRef.get()
                val next = OrientationRotationHelper.orientationToSurfaceRotation(orientation, prev)
                if (next != prev) {
                    deviceRotationRef.set(next)
                }
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose {
            listener.disable()
        }
    }

    LaunchedEffect(
        useFrontCamera,
        settings.captureResolution,
        boundCameraProvider,
        boundPreviewView,
        boundAnalyzer,
    ) {
        val provider = boundCameraProvider ?: return@LaunchedEffect
        val previewView = boundPreviewView ?: return@LaunchedEffect
        val analyzer = boundAnalyzer ?: return@LaunchedEffect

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
        pipeline.resetTracking()
        spoofResult = null
        qualityBadge = null
        qualityHint = null
        matchResult = null
        labeledFaces = emptyList()
        lastEmbedding = null
        lastEmbedMs = 0.0
        detectResult = DetectResult(emptyList(), 0, 0, 0.0)
        cameraResetToken.incrementAndGet()

        val resMode = settings.captureResolution
        val targetSize = Size(resMode.targetWidth, resMode.targetHeight)
        val aspectStrategy = if (resMode == CaptureResolutionMode.SD_480P) {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        } else {
            // HD 720p (1280x720) & Full HD 1080p (1920x1080) dùng chuẩn 16:9 để CameraX không tự ép về 4:3 (1080x1440)
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        }
        val fallbackRule = if (resMode == CaptureResolutionMode.FHD_1080P) {
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
        } else {
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
        }
        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .build()
        val newPreview = Preview.Builder()
            .setResolutionSelector(previewSelector)
            .build()
            .also { it.surfaceProvider = previewView.surfaceProvider }
        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .setResolutionStrategy(ResolutionStrategy(targetSize, fallbackRule))
            .build()
        val newAnalysis = ImageAnalysis.Builder()
            .setResolutionSelector(resolutionSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        newAnalysis.setAnalyzer(analysisExecutor, analyzer)

        runCatching { boundImageAnalysis?.clearAnalyzer() }
        boundImageAnalysis = newAnalysis

        try {
            provider.unbindAll()
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, newPreview, newAnalysis)
            boundCamera = camera
            val hwMaxZoom = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 1.0f
            // Khóa trần zoom số an toàn <= 3.0x theo trần phần cứng camera
            maxSafeZoom = min(hwMaxZoom, MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM).coerceAtLeast(1.0f)
            zoomRatio = 1.0f
            showZoomSlider = false
            adaptiveDistance.reset()
            activeDistanceZone = DistanceZone.NEAR
            runCatching { camera.cameraControl.setZoomRatio(1.0f) }
            pipeline.onZoomRatioChanged(1.0f)
            Log.i(
                "CamX",
                "CameraX bound OK | front=$nextIsFront | target=${targetSize.width}x${targetSize.height} | hwMaxZoom=${"%.2f".format(hwMaxZoom)} -> safeMax=${"%.2f".format(maxSafeZoom)}"
            )
        } catch (e: Exception) {
            Log.e("CamX", "CameraX rebind failed", e)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            runCatching { boundImageAnalysis?.clearAnalyzer() }
            runCatching { boundCameraProvider?.unbindAll() }
            runCatching {
                analysisExecutor.execute {
                    preprocessor.release()
                    pipeline.release()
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
                            cameraErrorMessage = "Không thể khởi tạo Camera trên thiết bị này.\nHãy bấm \"Cam PC\" hoặc \"Chọn Video\" bên dưới."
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
                            cameraErrorMessage = "Thiết bị không có camera khả dụng.\nHãy bấm \"Cam PC\" hoặc \"Chọn Video\" bên dưới."
                            return@addListener
                        }

                        actualIsFrontState = (cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA)

                        var lastResetToken = cameraResetToken.get()
                        var lastCwSteps = 0

                        val analyzer = ImageAnalysis.Analyzer { imageProxy ->
                            if (isDisposed.get()) {
                                imageProxy.close()
                                return@Analyzer
                            }
                            val curToken = cameraResetToken.get()
                            if (curToken != lastResetToken) {
                                lastResetToken = curToken
                                pipeline.resetTracking()
                            }

                            val displayRotation = when (runCatching { previewView.display?.rotation }.getOrNull()) {
                                Surface.ROTATION_90 -> Surface.ROTATION_90
                                Surface.ROTATION_180 -> Surface.ROTATION_180
                                Surface.ROTATION_270 -> Surface.ROTATION_270
                                else -> Surface.ROTATION_0
                            }
                            boundImageAnalysis?.let { activeAnalysis ->
                                if (activeAnalysis.targetRotation != displayRotation) {
                                    activeAnalysis.targetRotation = displayRotation
                                }
                            }

                            val nowElapsed = SystemClock.elapsedRealtime()
                            if (pipeline.shouldSkipCameraFrame(nowElapsed)) {
                                imageProxy.close()
                                return@Analyzer
                            }

                            try {
                                val displayBgr = preprocessor.processToBgr(
                                    imageProxy = imageProxy,
                                    isFrontCamera = latestActualIsFront,
                                ) ?: return@Analyzer

                                val displayW = displayBgr.cols()
                                val displayH = displayBgr.rows()
                                val cwSteps = OrientationRotationHelper.computeUprightCwSteps(
                                    displayRotation = displayRotation,
                                    deviceRotation = deviceRotationRef.get(),
                                )
                                if (cwSteps != lastCwSteps) {
                                    lastCwSteps = cwSteps
                                    pipeline.resetTracking()
                                }
                                val uprightBgr = preprocessor.rotateForUpright(displayBgr, cwSteps)

                                val curSettings = latestSettings
                                val out = pipeline.processBgrFrame(
                                    bgrMat = uprightBgr,
                                    gallery = latestGallery,
                                    settings = curSettings,
                                    effectiveLivenessEnabled = curSettings.livenessEnabled,
                                    evalSession = latestEvalSession,
                                    nowElapsedMs = nowElapsed,
                                    baseHorizontalFovDeg = latestBaseFov,
                                    distanceZoneLabel = latestDistanceZoneLabel,
                                ) ?: return@Analyzer

                                // Quy đổi ngược tọa độ bbox về hệ tọa độ hiển thị PreviewView nếu đã xoay dựng thẳng
                                val uiDetect = if (cwSteps == 0) {
                                    out.detectResult
                                } else {
                                    out.detectResult.copy(
                                        faces = out.detectResult.faces.map {
                                            OrientationRotationHelper.mapBoxFromUprightToDisplay(it, cwSteps, displayW, displayH)
                                        },
                                        frameWidth = displayW,
                                        frameHeight = displayH,
                                    )
                                }
                                val uiLabeledFaces = if (cwSteps == 0) {
                                    out.labeledFaces
                                } else {
                                    out.labeledFaces.map { item ->
                                        item.copy(
                                            face = OrientationRotationHelper.mapBoxFromUprightToDisplay(
                                                item.face, cwSteps, displayW, displayH
                                            )
                                        )
                                    }
                                }

                                ContextCompat.getMainExecutor(ctx).execute {
                                    if (isDisposed.get()) return@execute
                                    detectResult = uiDetect
                                    labeledFaces = uiLabeledFaces
                                    matchResult = out.primaryMatch
                                    spoofResult = out.primarySpoof
                                    qualityBadge = out.primaryQualityBadge
                                    qualityHint = out.primaryQualityHint
                                    lastEmbedding = out.lastEmbedding
                                    lastEmbedMs = out.lastEmbedMs
                                    liveFps = out.fps
                                    if (batteryTempC != out.batteryTempC) batteryTempC = out.batteryTempC
                                    if (thermalMode != out.thermalDisplayLabel) thermalMode = out.thermalDisplayLabel
                                    if (activeBackendLabel != out.activeBackendLabel) activeBackendLabel = out.activeBackendLabel
                                    if (out.enrollUiState != null) {
                                        enrollUiState = out.enrollUiState
                                    }
                                    if (out.completedEnrollSamples != null) {
                                        val target = updatingPersonTarget
                                        if (target != null) {
                                            val merged = GalleryBackupManager.mergeNewSamples(
                                                existing = target,
                                                newSamples = out.completedEnrollSamples,
                                                newAvatarJpeg = out.completedEnrollAvatar,
                                            )
                                            scope.launch {
                                                personDao.updateTemplates(
                                                    id = merged.id,
                                                    embedding = merged.embedding,
                                                    sampleCount = merged.sampleCount,
                                                    avatarJpeg = merged.avatarJpeg,
                                                )
                                            }
                                            updatingPersonTarget = null
                                        } else {
                                            pendingSamples = out.completedEnrollSamples
                                            pendingAvatarJpeg = out.completedEnrollAvatar
                                            showEnrollDialog = true
                                        }
                                    }
                                }
                                if (out.newHistoryLogs.isNotEmpty()) {
                                    scope.launch {
                                        for (log in out.newHistoryLogs) {
                                            logDao.insert(log)
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                Log.e("GateG3", "Camera frame analysis failed", e)
                            } finally {
                                imageProxy.close()
                            }
                        }

                        boundPreviewView = previewView
                        boundAnalyzer = analyzer
                        boundCameraProvider = cameraProvider
                    }, ContextCompat.getMainExecutor(ctx))

                    previewView
                }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF673AB7))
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
            labeledFaces = labeledFaces,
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
                onManualCapture = { pipeline.requestManualCapture() },
                onSkipSlot = {
                    val (state, completed, avatar) = pipeline.skipCurrentEnrollSlot()
                    enrollUiState = state
                    if (completed != null) {
                        val target = updatingPersonTarget
                        if (target != null) {
                            val merged = GalleryBackupManager.mergeNewSamples(target, completed, avatar)
                            scope.launch {
                                personDao.updateTemplates(merged.id, merged.embedding, merged.sampleCount, merged.avatarJpeg)
                            }
                            updatingPersonTarget = null
                        } else {
                            pendingSamples = completed
                            pendingAvatarJpeg = avatar
                            showEnrollDialog = true
                        }
                    }
                },
                onCancel = {
                    enrollUiState = pipeline.cancelEnroll()
                    pendingSamples = emptyList()
                    pendingAvatarJpeg = null
                    updatingPersonTarget = null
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
                livenessEnabled = settings.livenessEnabled,
                onToggleLiveness = {
                    val next = !settings.livenessEnabled
                    AppSettingsStore.update(context) { it.copy(livenessEnabled = next) }
                    if (!next) {
                        spoofResult = null
                    }
                },
                useGpuBackend = settings.useGpuBackend,
                useInt8SFace = settings.useInt8SFace,
                activeBackendLabel = activeBackendLabel,
                onToggleComputeMode = {
                    val next = !settings.useGpuBackend
                    AppSettingsStore.update(context) { it.copy(useGpuBackend = next) }
                    activeBackendLabel = if (next) "Đang chuyển GPU..." else "Đang chuyển CPU..."
                },
                onTogglePrecision = {
                    val next = !settings.useInt8SFace
                    AppSettingsStore.update(context) { it.copy(useInt8SFace = next) }
                    activeBackendLabel = if (next) "Đang chuyển INT8..." else "Đang chuyển FP32..."
                },
                fps = liveFps,
                batteryTempC = batteryTempC,
                thermalMode = thermalMode,
                opticsSummaryLine = remember(
                    cachedBaseFov,
                    detectResult.frameWidth,
                    detectResult.frameHeight,
                    detectResult.faces.firstOrNull()?.width,
                    zoomRatio,
                    settings.minFaceWidthPx,
                    settings.fastDetectMode,
                    thermalMode,
                    activeDistanceZone,
                    settings.autoAdaptiveDistance,
                ) {
                    if (detectResult.frameWidth <= 0 || detectResult.frameHeight <= 0) {
                        null
                    } else {
                        val thermalKey = when {
                            thermalMode.contains("HOT") -> "HOT"
                            thermalMode.contains("WARM") -> "WARM"
                            else -> "COOL"
                        }
                        CameraOpticsCalculator.computeSummary(
                            baseHorizontalFovDeg = cachedBaseFov,
                            frameWidth = detectResult.frameWidth,
                            frameHeight = detectResult.frameHeight,
                            zoomRatio = zoomRatio,
                            minFaceWidthPx = settings.minFaceWidthPx,
                            yunetMaxInputSide = settings.effectiveYunetInputSide(thermalKey),
                            primaryFaceWidthPx = detectResult.faces.firstOrNull()?.width,
                            isDigitalCrop = false,
                        ).toHudLine(
                            zoneTag = if (settings.autoAdaptiveDistance) "AUTO:${activeDistanceZone.label}" else null
                        )
                    }
                },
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
                    pendingAvatarJpeg = null
                },
                onStartGuidedEnroll = {
                    pendingSamples = emptyList()
                    pendingAvatarJpeg = null
                    enrollUiState = pipeline.startGuidedEnroll()
                },
                galleryCount = pendingSamples.size,
                modifier = Modifier.align(Alignment.TopCenter)
            )

            if (hasHardwareCamera && cameraErrorMessage == null) {
                SmartZoomControlBar(
                    zoomRatio = zoomRatio,
                    maxSafeZoom = maxSafeZoom,
                    hdRoiLabel = settings.captureResolution.shortLabel,
                    onCycleResolution = {
                        val nextRes = when (settings.captureResolution) {
                            CaptureResolutionMode.FHD_1080P -> CaptureResolutionMode.HD_720P
                            CaptureResolutionMode.HD_720P -> CaptureResolutionMode.SD_480P
                            CaptureResolutionMode.SD_480P -> CaptureResolutionMode.FHD_1080P
                        }
                        AppSettingsStore.update(context) { it.copy(captureResolution = nextRes) }
                    },
                    autoEnabled = settings.autoAdaptiveDistance,
                    autoZoneLabel = activeDistanceZone.label,
                    onToggleAuto = {
                        val nextAuto = !settings.autoAdaptiveDistance
                        AppSettingsStore.update(context) { it.copy(autoAdaptiveDistance = nextAuto) }
                        if (nextAuto) {
                            adaptiveDistance.syncManualZoom(zoomRatio, SystemClock.elapsedRealtime() - 1_000L)
                        }
                    },
                    showSlider = showZoomSlider,
                    onToggleSlider = { showZoomSlider = !showZoomSlider },
                    onSelectZoom = { target -> applyCameraZoom(target, false) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 112.dp),
                )
            }

            CameraBottomDock(
                personCount = persons.size,
                historyCount = historyLogs.size,
                evalSession = evalSession,
                onOpenList = { showListDialog = true },
                onOpenHistory = { showHistoryDialog = true },
                onOpenEval = { showEvalDialog = true },
                onOpenLicense = { showLicenseDialog = true },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        if (showLicenseDialog) {
            LicenseDialog(onDismiss = { showLicenseDialog = false })
        }

        if (showHistoryDialog) {
            HistoryDialog(
                logs = historyLogs,
                onClearAll = { scope.launch { logDao.clearAll() } },
                onDismiss = { showHistoryDialog = false },
            )
        }

        if (showEvalDialog) {
            EvalControlDialog(
                currentSession = evalSession,
                logPath = pipeline.evalLogFileName,
                autoMetricsCsvPath = pipeline.runtimeMetricsCsvPath,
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
                    pendingAvatarJpeg = null
                },
                onConfirm = { name ->
                    val packedTemplates = EmbeddingConverter.toByteArrayList(pendingSamples)
                    val count = pendingSamples.size
                    val avatar = pendingAvatarJpeg
                    scope.launch {
                        personDao.insert(
                            PersonEntity(
                                name = name,
                                embedding = packedTemplates,
                                sampleCount = count,
                                avatarJpeg = avatar,
                            )
                        )
                    }
                    pendingSamples = emptyList()
                    pendingAvatarJpeg = null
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
                onAddSamples = { person ->
                    showListDialog = false
                    updatingPersonTarget = person
                    pendingSamples = emptyList()
                    pendingAvatarJpeg = null
                    enrollUiState = pipeline.startGuidedEnroll()
                },
                onImportPersons = { imported ->
                    scope.launch {
                        for (p in imported) {
                            personDao.insert(p)
                        }
                    }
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
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF131B2E),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF2563EB), Color(0xFF06B6D4))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(34.dp)) {
                        val w = size.width
                        val h = size.height
                        val stroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                        val color = Color.White
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(w * 0.10f, h * 0.24f),
                            size = androidx.compose.ui.geometry.Size(w * 0.80f, h * 0.62f),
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
    modifier: Modifier = Modifier,
    historyCount: Int = 0,
    onOpenHistory: (() -> Unit)? = null,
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
            .padding(horizontal = 6.dp, vertical = 10.dp),
        shape = RoundedCornerShape(28.dp),
        color = Color(0xFF0B111E).copy(alpha = 0.86f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. Danh bạ
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.10f),
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenList)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "Danh bạ",
                        color = Color.White,
                        fontSize = 11.2.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xFF38BDF8).copy(alpha = 0.22f)
                    ) {
                        Text(
                            text = personCount.toString(),
                            color = Color(0xFF7DD3FC),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            // 2. Lịch sử điểm danh
            if (onOpenHistory != null) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onOpenHistory)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Lịch sử",
                            color = Color.White,
                            fontSize = 11.2.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                        if (historyCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0xFF10B981).copy(alpha = 0.24f)
                            ) {
                                Text(
                                    text = historyCount.toString(),
                                    color = Color(0xFF6EE7B7),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 3. Eval CSV
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (evalSession.isRecording) {
                    Color(0xFFEF4444).copy(alpha = 0.22f)
                } else {
                    Color.White.copy(alpha = 0.08f)
                },
                border = if (evalSession.isRecording) {
                    BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.55f))
                } else {
                    null
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenEval)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (evalSession.isRecording) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFEF4444).copy(alpha = recAlpha))
                        )
                    }
                    Text(
                        text = if (evalSession.isRecording) "REC ${evalSession.condition}" else "Eval",
                        color = if (evalSession.isRecording) Color(0xFFFCA5A5) else Color.White,
                        fontSize = 11.2.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // 5. License
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.White.copy(alpha = 0.08f),
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenLicense)
            ) {
                Text(
                    text = "License",
                    color = Color(0xFFE2E8F0),
                    fontSize = 11.2.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 7.dp),
                )
            }
        }
    }
}
