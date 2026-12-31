package com.example.facerecognition.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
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

const val DEFAULT_PC_WEBCAM_URL = "http://127.0.0.1:8080/stream"

private fun streamMjpegLoop(
    streamUrl: String,
    shouldContinue: () -> Boolean,
    onConnected: () -> Unit,
    onJpegFrame: (ByteArray) -> Unit,
) {
    val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
        connectTimeout = 2_500
        readTimeout = 4_000
        useCaches = false
        requestMethod = "GET"
    }
    try {
        conn.connect()
        if (conn.responseCode != HttpURLConnection.HTTP_OK) {
            throw IllegalStateException("HTTP ${conn.responseCode}")
        }
        onConnected()

        BufferedInputStream(conn.inputStream, 32 * 1024).use { input ->
            val lineBuf = ByteArrayOutputStream(128)
            while (shouldContinue()) {
                var contentLength = -1
                var gotHeader = false
                while (shouldContinue()) {
                    val line = readAsciiLine(input, lineBuf) ?: return
                    if (line.isEmpty()) {
                        if (gotHeader) break
                        continue
                    }
                    gotHeader = true
                    if (line.startsWith("content-length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: -1
                    }
                }

                if (contentLength in 1..(8 * 1024 * 1024)) {
                    val jpeg = ByteArray(contentLength)
                    readFully(input, jpeg)
                    onJpegFrame(jpeg)
                } else {
                    val jpeg = readJpegByMarkers(input) ?: return
                    onJpegFrame(jpeg)
                }
            }
        }
    } finally {
        conn.disconnect()
    }
}

private fun readAsciiLine(input: BufferedInputStream, buf: ByteArrayOutputStream): String? {
    buf.reset()
    while (true) {
        val b = input.read()
        if (b == -1) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
        if (b == '\n'.code) {
            val bytes = buf.toByteArray()
            val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return String(bytes, 0, len, Charsets.ISO_8859_1)
        }
        if (buf.size() < 2048) {
            buf.write(b)
        }
    }
}

private fun readFully(input: BufferedInputStream, dst: ByteArray) {
    var offset = 0
    while (offset < dst.size) {
        val read = input.read(dst, offset, dst.size - offset)
        if (read < 0) throw EOFException("Unexpected EOF while reading JPEG frame")
        offset += read
    }
}

private fun readJpegByMarkers(input: BufferedInputStream): ByteArray? {
    var prev = -1
    var started = false
    val out = ByteArrayOutputStream(64 * 1024)
    while (true) {
        val cur = input.read()
        if (cur == -1) return null
        if (!started) {
            if (prev == 0xFF && cur == 0xD8) {
                started = true
                out.write(0xFF)
                out.write(0xD8)
            }
        } else {
            out.write(cur)
            if (prev == 0xFF && cur == 0xD9) {
                return out.toByteArray()
            }
            if (out.size() > 8 * 1024 * 1024) return null
        }
        prev = cur
    }
}

@Composable
fun PcWebcamScreen(
    streamUrl: String = DEFAULT_PC_WEBCAM_URL,
    onEnrollmentActiveChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by AppSettingsStore.observe(context).collectAsState()
    val latestSettings by rememberUpdatedState(settings)

    val pipeline = remember {
        FaceRecognitionPipeline(
            context = context,
            mode = "PC_WEBCAM",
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

    var previewImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var frameWidth by remember { mutableIntStateOf(0) }
    var frameHeight by remember { mutableIntStateOf(0) }
    var connectionStatus by remember { mutableStateOf("Đang kết nối Webcam PC ($streamUrl)...") }
    var isConnected by remember { mutableStateOf(false) }
    var reconnectNonce by remember { mutableIntStateOf(0) }

    val initialThermal = remember { pipeline.currentThermal() }
    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }
    var labeledFaces by remember { mutableStateOf<List<FaceOverlayItem>>(emptyList()) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var spoofResult by remember { mutableStateOf<SpoofResult?>(null) }
    var qualityBadge by remember { mutableStateOf<String?>(null) }
    var qualityHint by remember { mutableStateOf<String?>(null) }
    // Mặc định tắt Liveness trên webcam PC để tránh nhiễu cảm biến laptop báo nhầm Màn hình
    var pcLivenessEnabled by remember { mutableStateOf(false) }
    val latestPcLiveness by rememberUpdatedState(pcLivenessEnabled)
    var activeBackendLabel by remember { mutableStateOf(pipeline.activeBackendLabel) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    var batteryTempC by remember { mutableFloatStateOf(initialThermal.batteryTempC) }
    var thermalMode by remember { mutableStateOf(initialThermal.displayLabel) }
    var showDebug by remember { mutableStateOf(true) }
    var zoomRatio by remember { mutableFloatStateOf(1.0f) }
    val latestZoomRatio by rememberUpdatedState(zoomRatio)
    var showZoomSlider by remember { mutableStateOf(false) }
    var rawSourceWidth by remember { mutableIntStateOf(0) }
    val adaptiveDistance = remember { AdaptiveDistanceController() }
    var activeDistanceZone by remember { mutableStateOf(DistanceZone.NEAR) }
    val latestDistanceZoneLabel by rememberUpdatedState(activeDistanceZone.label)

    val applyPcZoom: (Float, Boolean) -> Unit = { requested, fromAuto ->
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

    var evalSession by remember { mutableStateOf(EvalSession(condition = "C9_pc_webcam")) }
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

    val latestDecodedBitmapRef = remember { AtomicReference<Bitmap?>(null) }
    val isDisposed = remember { AtomicBoolean(false) }
    val pauseAnalysis = showEnrollDialog || showListDialog || showHistoryDialog ||
        showEvalDialog || showLicenseDialog
    val latestPauseAnalysis by rememberUpdatedState(pauseAnalysis)

    LaunchedEffect(enrollUiState.isActive) {
        onEnrollmentActiveChanged(enrollUiState.isActive)
    }

    // Tự động thích ứng Digital ROI Zoom theo đúng khoảng cách thực trên XVN (Gần <1m -> 1x, Trung 1-2m -> 1.5x, Xa >=2m -> 2x)
    LaunchedEffect(
        detectResult,
        qualityBadge,
        settings.autoAdaptiveDistance,
        isConnected,
        enrollUiState.isActive,
    ) {
        if (!isConnected || enrollUiState.isActive || !settings.autoAdaptiveDistance) return@LaunchedEffect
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
            applyPcZoom(decision.recommendedZoom, true)
        }
    }

    // Đồng bộ độ phân giải Full HD 1080p / HD 720p / 480p trực tiếp sang pc_webcam_bridge.py trên XVN
    LaunchedEffect(isConnected, settings.captureResolution, streamUrl) {
        if (!isConnected) return@LaunchedEffect
        val mode = settings.captureResolution
        withContext(Dispatchers.IO) {
            try {
                val base = streamUrl.substringBefore("/stream").trimEnd('/')
                val configUrl = "$base/config?w=${mode.targetWidth}&h=${mode.targetHeight}"
                val conn = (URL(configUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1_500
                    readTimeout = 2_000
                    requestMethod = "GET"
                }
                try {
                    val code = conn.responseCode
                    Log.i("PcWebcam", "Requested PC bridge ${mode.targetWidth}x${mode.targetHeight} -> HTTP $code")
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                Log.w("PcWebcam", "PC bridge /config skipped: ${e.message}")
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            Thread({ pipeline.release() }, "pc-cam-cleanup").start()
        }
    }

    LaunchedEffect(streamUrl, reconnectNonce) {
        withContext(Dispatchers.IO) {
            while (isActive && !isDisposed.get()) {
                try {
                    withContext(Dispatchers.Main.immediate) {
                        connectionStatus = "Đang kết nối Webcam PC ($streamUrl)..."
                    }
                    streamMjpegLoop(
                        streamUrl = streamUrl,
                        shouldContinue = { isActive && !isDisposed.get() },
                        onConnected = {
                            scope.launch(Dispatchers.Main.immediate) {
                                isConnected = true
                                connectionStatus = "Đã kết nối Webcam PC"
                            }
                        },
                        onJpegFrame = { jpeg ->
                            // Giải mã JPEG đúng 1 lần duy nhất và chia sẻ cho cả Preview UI lẫn luồng phân tích AI (giảm 50% CPU decode trên XVN)
                            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                            if (bmp != null) {
                                val srcW = bmp.width
                                val displayBmp = DigitalZoomHelper.cropBitmapIfNeeded(bmp, latestZoomRatio)
                                if (displayBmp !== bmp) {
                                    bmp.recycle()
                                }
                                latestDecodedBitmapRef.set(displayBmp)
                                val imgBmp = displayBmp.asImageBitmap()
                                scope.launch(Dispatchers.Main.immediate) {
                                    if (rawSourceWidth != srcW) rawSourceWidth = srcW
                                    if (frameWidth != displayBmp.width || frameHeight != displayBmp.height) {
                                        frameWidth = displayBmp.width
                                        frameHeight = displayBmp.height
                                    }
                                    previewImage = imgBmp
                                }
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.Main.immediate) {
                        isConnected = false
                        connectionStatus = "Chưa kết nối được Webcam PC (${e.message ?: "Connection refused"})"
                    }
                    Log.w("PcWebcam", "Stream disconnected: ${e.message}")
                }
                if (isActive && !isDisposed.get()) {
                    delay(1500.milliseconds)
                }
            }
        }
    }

    LaunchedEffect(streamUrl) {
        val rgbaMat = Mat()
        val bgrMat = Mat()
        try {
            withContext(Dispatchers.Default) {
                while (isActive && !isDisposed.get()) {
                    if (latestPauseAnalysis) {
                        delay(80.milliseconds)
                        continue
                    }

                    val bitmap = latestDecodedBitmapRef.getAndSet(null)
                    if (bitmap == null || bitmap.isRecycled) {
                        delay(10.milliseconds)
                        continue
                    }

                    val frameStartElapsed = SystemClock.elapsedRealtime()
                    var minIntervalMs = 28L
                    try {
                        Utils.bitmapToMat(bitmap, rgbaMat)
                        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
                        val out = pipeline.processBgrFrame(
                            bgrMat = bgrMat,
                            gallery = latestGallery,
                            settings = latestSettings,
                            effectiveLivenessEnabled = latestPcLiveness,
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
                        Log.e("PcWebcam", "Analyze frame failed", e)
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
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF090D16)),
        contentAlignment = Alignment.Center,
    ) {
        val currentImage = previewImage
        if (currentImage != null && frameWidth > 0 && frameHeight > 0) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val scale = min(
                    maxWidth.value / frameWidth.toFloat(),
                    maxHeight.value / frameHeight.toFloat(),
                )
                Box(
                    modifier = Modifier.size(
                        width = (frameWidth * scale).dp,
                        height = (frameHeight * scale).dp,
                    )
                ) {
                    Image(
                        bitmap = currentImage,
                        contentDescription = "PC Webcam Preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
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
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF111827).copy(alpha = 0.94f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .padding(horizontal = 20.dp),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Chế độ Webcam PC (ADB Reverse)",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = connectionStatus,
                        color = if (isConnected) Color(0xFF86EFAC) else Color(0xFFFDE68A),
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Trên máy tính Windows, mở Terminal và chạy:",
                        color = Color(0xFFCBD5E1),
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF020617),
                        border = BorderStroke(1.dp, Color(0xFF334155)),
                    ) {
                        Text(
                            text = "python scripts/pc_webcam_bridge.py",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Button(
                        onClick = { reconnectNonce++ },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("Thử kết nối lại", fontSize = 13.sp)
                    }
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
                livenessEnabled = pcLivenessEnabled,
                onToggleLiveness = {
                    pcLivenessEnabled = !pcLivenessEnabled
                    if (!pcLivenessEnabled) spoofResult = null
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

            if (isConnected) {
                SmartZoomControlBar(
                    zoomRatio = zoomRatio,
                    maxSafeZoom = MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM,
                    hdRoiLabel = when {
                        rawSourceWidth >= 1800 -> "1080p"
                        rawSourceWidth >= 1000 -> "720p"
                        else -> settings.captureResolution.shortLabel
                    },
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
                    onSelectZoom = { target -> applyPcZoom(target, false) },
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
