package com.example.facerecognition.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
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
import com.example.facerecognition.media.DigitalZoomHelper
import com.example.facerecognition.media.VideoPlayerController
import com.example.facerecognition.media.computeScaledVideoSize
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
fun VideoTestScreen(
    videoUri: Uri,
    isPaused: Boolean = false,
    onEnrollmentActiveChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by AppSettingsStore.observe(context).collectAsState()
    val latestSettings by rememberUpdatedState(settings)

    val pipeline = remember {
        FaceRecognitionPipeline(
            context = context,
            mode = "VIDEO",
            initialUseGpu = settings.useGpuBackend,
            initialUseInt8 = settings.useInt8SFace,
            initialMaxInputSide = settings.yunetMaxInputSide,
        )
    }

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

    val initialThermal = remember { pipeline.currentThermal() }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }
    var labeledFaces by remember { mutableStateOf<List<FaceOverlayItem>>(emptyList()) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var spoofResult by remember { mutableStateOf<SpoofResult?>(null) }
    var qualityBadge by remember { mutableStateOf<String?>(null) }
    var qualityHint by remember { mutableStateOf<String?>(null) }
    var activeBackendLabel by remember { mutableStateOf(pipeline.activeBackendLabel) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    var batteryTempC by remember { mutableFloatStateOf(initialThermal.batteryTempC) }
    var thermalMode by remember { mutableStateOf(initialThermal.displayLabel) }
    var showDebug by remember { mutableStateOf(true) }
    var zoomRatio by remember { mutableFloatStateOf(1.0f) }
    val latestZoomRatio by rememberUpdatedState(zoomRatio)
    var showZoomSlider by remember { mutableStateOf(false) }
    val adaptiveDistance = remember { AdaptiveDistanceController() }
    var activeDistanceZone by remember { mutableStateOf(DistanceZone.NEAR) }
    val latestDistanceZoneLabel by rememberUpdatedState(activeDistanceZone.label)

    val applyVideoZoom: (Float, Boolean) -> Unit = { requested, fromAuto ->
        val clamped = requested.coerceIn(1.0f, MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM)
        zoomRatio = clamped
        pipeline.onZoomRatioChanged(clamped, isDigitalCrop = true)
        if (!fromAuto) {
            adaptiveDistance.syncManualZoom(clamped, SystemClock.elapsedRealtime())
            if (settings.autoAdaptiveDistance) {
                AppSettingsStore.update(context) { it.copy(autoAdaptiveDistance = false) }
            }
        }
    }

    var evalSession by remember { mutableStateOf(EvalSession(condition = "C8_video")) }
    val latestEvalSession by rememberUpdatedState(evalSession)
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

    LaunchedEffect(
        detectResult,
        qualityBadge,
        settings.autoAdaptiveDistance,
        isPaused,
        enrollUiState.isActive,
    ) {
        if (isPaused || enrollUiState.isActive || !settings.autoAdaptiveDistance) return@LaunchedEffect
        if (detectResult.frameWidth <= 0 || detectResult.frameHeight <= 0) return@LaunchedEffect
        val estDistM = CameraOpticsCalculator.computeSummary(
            baseHorizontalFovDeg = CameraOpticsCalculator.DEFAULT_PC_WEBCAM_FOV_DEG,
            frameWidth = detectResult.frameWidth,
            frameHeight = detectResult.frameHeight,
            zoomRatio = zoomRatio,
            minFaceWidthPx = settings.minFaceWidthPx,
            yunetMaxInputSide = settings.yunetMaxInputSide,
            primaryFaceWidthPx = detectResult.faces.firstOrNull()?.width,
            isDigitalCrop = true,
        ).estimatedFaceDistanceM
        val decision = adaptiveDistance.update(
            estimatedDistanceM = estDistM,
            currentZoomRatio = zoomRatio,
            maxSafeZoom = MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            tooCloseTriggered = (qualityBadge == "QUÁ GẦN"),
        )
        activeDistanceZone = decision.zone
        if (decision.zoomChanged) {
            applyVideoZoom(decision.recommendedZoom, true)
        }
    }

    val effectivePaused = isPaused || showEnrollDialog || showListDialog ||
        showHistoryDialog || showEvalDialog || showLicenseDialog
    val latestPaused by rememberUpdatedState(effectivePaused)
    val latestVideoWidth by rememberUpdatedState(videoWidth)
    val latestVideoHeight by rememberUpdatedState(videoHeight)

    val playerController = remember {
        VideoPlayerController(
            context = context,
            onVideoSizeChanged = { w, h ->
                videoWidth = w
                videoHeight = h
            },
            onError = { msg -> errorMessage = msg },
        )
    }

    LaunchedEffect(videoUri) {
        errorMessage = null
        videoWidth = 0
        videoHeight = 0
        detectResult = DetectResult(emptyList(), 0, 0, 0.0)
        labeledFaces = emptyList()
        pipeline.resetTracking()
        spoofResult = null
        qualityBadge = null
        qualityHint = null
        matchResult = null
        lastEmbedding = null
        lastEmbedMs = 0.0
        liveFps = 0.0
        playerController.updateUri(videoUri)
    }

    LaunchedEffect(effectivePaused) {
        playerController.setPaused(effectivePaused)
    }

    val isDisposed = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            playerController.release()
            Thread({ pipeline.release() }, "video-cleanup").start()
        }
    }

    LaunchedEffect(videoUri) {
        var reusableBitmap: Bitmap? = null
        val rgbaMat = Mat()
        val bgrMat = Mat()
        val zoomedBgrMat = Mat()
        var lastAnalyzedSeq = -1L

        try {
            withContext(Dispatchers.Default) {
                while (isActive && !isDisposed.get()) {
                    if (latestPaused) {
                        delay(80.milliseconds)
                        continue
                    }

                    val currentSeq = playerController.frameSequence.get()
                    if (currentSeq == lastAnalyzedSeq) {
                        delay(16.milliseconds)
                        continue
                    }

                    val frameStartElapsed = SystemClock.elapsedRealtime()
                    val sampleMaxSide = latestSettings.captureResolution.videoMaxSide
                    val (sampleW, sampleH) = computeScaledVideoSize(latestVideoWidth, latestVideoHeight, maxSide = sampleMaxSide)
                    val targetBitmap = reusableBitmap
                    val bitmap = if (targetBitmap == null || targetBitmap.width != sampleW || targetBitmap.height != sampleH) {
                        targetBitmap?.recycle()
                        createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
                    } else {
                        targetBitmap
                    }

                    val captured = withContext(Dispatchers.Main.immediate) {
                        playerController.captureFrameInto(bitmap)
                    }
                    if (!captured) {
                        delay(33.milliseconds)
                        continue
                    }
                    lastAnalyzedSeq = currentSeq

                    var minIntervalMs = 28L
                    try {
                        Utils.bitmapToMat(bitmap, rgbaMat)
                        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
                        val curSettings = latestSettings
                        val workingBgr = DigitalZoomHelper.cropBgrMat(bgrMat, zoomedBgrMat, latestZoomRatio)
                        val out = pipeline.processBgrFrame(
                            bgrMat = workingBgr,
                            gallery = latestGallery,
                            settings = curSettings,
                            effectiveLivenessEnabled = curSettings.livenessEnabled,
                            evalSession = latestEvalSession,
                            nowElapsedMs = frameStartElapsed,
                            baseHorizontalFovDeg = CameraOpticsCalculator.DEFAULT_PC_WEBCAM_FOV_DEG,
                            distanceZoneLabel = latestDistanceZoneLabel,
                        )
                        if (out != null) {
                            minIntervalMs = out.minFrameIntervalMs
                            withContext(Dispatchers.Main.immediate) {
                                detectResult = out.detectResult
                                labeledFaces = out.labeledFaces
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
                                            personDao.updateTemplates(merged.id, merged.embedding, merged.sampleCount, merged.avatarJpeg)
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
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("VideoMode", "Analyze frame failed", e)
                    }

                    val elapsed = SystemClock.elapsedRealtime() - frameStartElapsed
                    val sleepMs = max(0L, minIntervalMs - elapsed)
                    if (sleepMs > 0L) {
                        delay(sleepMs.milliseconds)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            rgbaMat.release()
            bgrMat.release()
            zoomedBgrMat.release()
            reusableBitmap?.recycle()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090D16)),
        contentAlignment = Alignment.Center,
    ) {
        if (errorMessage != null) {
            Text(
                text = "Lỗi: $errorMessage",
                color = Color(0xFFFCA5A5),
            )
        } else {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val hasSize = videoWidth > 0 && videoHeight > 0
                val containerModifier = if (hasSize) {
                    val scale = min(
                        maxWidth.value / videoWidth.toFloat(),
                        maxHeight.value / videoHeight.toFloat(),
                    )
                    Modifier.size(
                        width = (videoWidth * scale).dp,
                        height = (videoHeight * scale).dp,
                    )
                } else {
                    Modifier.fillMaxSize()
                }

                Box(modifier = containerModifier.clipToBounds()) {
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomRatio,
                                scaleY = zoomRatio,
                            ),
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                playerController.attachTextureView(this, videoUri)
                            }
                        },
                    )
                    FaceOverlay(
                        faces = detectResult.faces,
                        frameWidth = detectResult.frameWidth,
                        frameHeight = detectResult.frameHeight,
                        isMatch = matchResult?.isMatch,
                        isSpoof = spoofResult?.isReal == false,
                        fitInside = true,
                        labeledFaces = labeledFaces,
                    )
                }
            }
        }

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
                    if (!next) spoofResult = null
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
                    detectResult.frameWidth,
                    detectResult.frameHeight,
                    detectResult.faces.firstOrNull()?.width,
                    zoomRatio,
                    settings.minFaceWidthPx,
                    settings.fastDetectMode,
                    thermalMode,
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
                            baseHorizontalFovDeg = CameraOpticsCalculator.DEFAULT_PC_WEBCAM_FOV_DEG,
                            frameWidth = detectResult.frameWidth,
                            frameHeight = detectResult.frameHeight,
                            zoomRatio = zoomRatio,
                            minFaceWidthPx = settings.minFaceWidthPx,
                            yunetMaxInputSide = settings.effectiveYunetInputSide(thermalKey),
                            primaryFaceWidthPx = detectResult.faces.firstOrNull()?.width,
                            isDigitalCrop = true,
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
                        val updated = pendingSamples + emb.copyOf()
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
                modifier = Modifier.align(Alignment.TopStart),
            )

            if (errorMessage == null) {
                SmartZoomControlBar(
                    zoomRatio = zoomRatio,
                    maxSafeZoom = MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM,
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
                    onSelectZoom = { target -> applyVideoZoom(target, false) },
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
                modifier = Modifier.align(Alignment.BottomCenter),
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
                onDismiss = { showEvalDialog = false },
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
                },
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
                                displayName = if (current.isMatch) newName else current.displayName,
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
                onDismiss = { showListDialog = false },
            )
        }
    }
}
