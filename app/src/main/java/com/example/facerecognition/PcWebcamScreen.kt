package com.example.facerecognition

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

const val DEFAULT_PC_WEBCAM_URL = "http://127.0.0.1:8080/stream"

/**
 * Đọc luồng MJPEG (multipart/x-mixed-replace) từ PC Webcam Bridge qua adb reverse (127.0.0.1:8080).
 * Mỗi frame JPEG mới nhất được gọi qua [onJpegFrame].
 */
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

    val detector = remember { YuNetLiveDetector(context) }
    val spoofDetector = remember { MiniFASNetSpoofDetector(context, useDualModel = true) }
    val spoofSmoother = remember { SpoofTemporalSmoother(windowSize = 3, spoofVotesRequired = 2) }
    val matchSmoother = remember { MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2) }
    val embedder = remember { SFaceEmbedder(context) }
    val qualityEvaluator = remember { EnrollmentQualityEvaluator() }
    val enrollController = remember { EnrollmentSessionController() }
    val manualCaptureRequested = remember { AtomicBoolean(false) }
    val thermalGovernor = remember { ThermalGovernor(context) }
    val evalLogger = remember { EvalLogger(context) }
    val metricsLogger = remember { MetricsConsoleLogger(mode = "PC_WEBCAM") }
    val matchConfig = remember { MatchConfig(thresholdT = 0.6f, marginM = 0.05f, useMargin = true) }

    val db = remember { AppDatabase.getInstance(context) }
    val personDao = remember { db.personDao() }
    val persons by personDao.getAllFlow().collectAsState(initial = emptyList())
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

    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var spoofResult by remember { mutableStateOf<SpoofResult?>(null) }
    var qualityBadge by remember { mutableStateOf<String?>(null) }
    var qualityHint by remember { mutableStateOf<String?>(null) }
    // Mặc định tắt Liveness trên webcam PC để tránh nhiễu cảm biến laptop báo nhầm Màn hình (có thể bấm Bật trên HUD)
    var livenessEnabled by remember { mutableStateOf(false) }
    val latestLivenessEnabled by rememberUpdatedState(livenessEnabled)
    var useGpuBackend by remember { mutableStateOf(false) }
    val latestUseGpuBackend by rememberUpdatedState(useGpuBackend)
    var activeBackendLabel by remember { mutableStateOf(embedder.activeBackend.label) }
    var liveFps by remember { mutableDoubleStateOf(0.0) }
    val initialThermal = remember { thermalGovernor.current() }
    var batteryTempC by remember { mutableFloatStateOf(initialThermal.batteryTempC) }
    var thermalMode by remember { mutableStateOf(initialThermal.displayLabel) }
    var showDebug by remember { mutableStateOf(true) }

    var evalSession by remember { mutableStateOf(EvalSession(condition = "C9_pc_webcam")) }
    val latestEvalSession by rememberUpdatedState(evalSession)
    var pendingSamples by remember { mutableStateOf(listOf<FloatArray>()) }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var showListDialog by remember { mutableStateOf(false) }
    var showEvalDialog by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }
    var enrollUiState by remember { mutableStateOf(EnrollmentUiState()) }

    val latestJpegRef = remember { AtomicReference<ByteArray?>(null) }
    val isDisposed = remember { AtomicBoolean(false) }
    val pauseAnalysis = showEnrollDialog || showListDialog || showEvalDialog || showLicenseDialog
    val latestPauseAnalysis by rememberUpdatedState(pauseAnalysis)

    LaunchedEffect(enrollUiState.isActive) {
        onEnrollmentActiveChanged(enrollUiState.isActive)
    }

    LaunchedEffect(gallery, lastEmbedding) {
        val emb = lastEmbedding
        if (emb != null) {
            matchResult = FaceMatcher.match(emb, gallery, matchConfig)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            Thread({
                evalLogger.close()
                qualityEvaluator.release()
                spoofDetector.release()
                detector.release()
                embedder.release()
            }, "pc-cam-cleanup").start()
        }
    }

    // Luồng nhận MJPEG từ PC Webcam Bridge (tự động thử kết nối lại nếu bridge chưa bật)
    LaunchedEffect(streamUrl, reconnectNonce) {
        withContext(Dispatchers.IO) {
            while (isActive && !isDisposed.get()) {
                try {
                    connectionStatus = "Đang kết nối Webcam PC ($streamUrl)..."
                    streamMjpegLoop(
                        streamUrl = streamUrl,
                        shouldContinue = { isActive && !isDisposed.get() },
                        onConnected = {
                            isConnected = true
                            connectionStatus = "Đã kết nối Webcam PC"
                        },
                        onJpegFrame = { jpeg ->
                            latestJpegRef.set(jpeg)
                            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                            if (bmp != null) {
                                if (frameWidth != bmp.width || frameHeight != bmp.height) {
                                    frameWidth = bmp.width
                                    frameHeight = bmp.height
                                }
                                previewImage = bmp.asImageBitmap()
                            }
                        },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    isConnected = false
                    connectionStatus = "Chưa kết nối được Webcam PC (${e.message ?: "Connection refused"})"
                    Log.w("PcWebcam", "Stream disconnected: ${e.message}")
                }
                if (isActive && !isDisposed.get()) {
                    delay(1500.milliseconds)
                }
            }
        }
    }

    // Luồng phân tích AI (chỉ lấy frame mới nhất từ AtomicReference để không bao giờ dồn trễ)
    LaunchedEffect(streamUrl) {
        val rgbaMat = Mat()
        val bgrMat = Mat()
        val frameTimestampsMs = ArrayDeque<Long>()

        var framesSinceLastEmbed = Int.MAX_VALUE
        var framesSinceLastSpoof = Int.MAX_VALUE
        var consecutiveNoFaceFrames = 0
        var consecutiveLowQualityFrames = 0
        var lastPrimaryFace: FaceBox? = null
        var cachedSpoofResult: SpoofResult? = null
        var cachedMatchResult: MatchResult? = null
        var cachedEmbedding: FloatArray? = null
        var lastMatchedGallery: List<GalleryTemplate>? = null
        var appliedUseGpu = false

        try {
            withContext(Dispatchers.Default) {
                while (isActive && !isDisposed.get()) {
                    val wantGpu = latestUseGpuBackend
                    if (wantGpu != appliedUseGpu) {
                        appliedUseGpu = wantGpu
                        activeBackendLabel = embedder.switchMode(wantGpu).label
                        framesSinceLastEmbed = Int.MAX_VALUE
                    }
                    if (latestPauseAnalysis) {
                        delay(80.milliseconds)
                        continue
                    }

                    val jpeg = latestJpegRef.getAndSet(null)
                    if (jpeg == null) {
                        delay(15.milliseconds)
                        continue
                    }

                    val frameStartElapsed = SystemClock.elapsedRealtime()
                    val thermal = thermalGovernor.current(frameStartElapsed)
                    batteryTempC = thermal.batteryTempC
                    thermalMode = thermal.displayLabel

                    val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    if (bitmap == null) {
                        delay(15.milliseconds)
                        continue
                    }

                    var resultToRelease: DetectResult? = null
                    try {
                        Utils.bitmapToMat(bitmap, rgbaMat)
                        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
                        val result = detector.detectBgr(bgrMat)
                        resultToRelease = result

                        if (enrollController.isSessionActive()) {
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
                                    targetSlot = enrollController.currentSlot(),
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
                            detectResult = result.copy(bgrMat = null, firstFaceRow = null)
                        } else {
                            var embedMs = 0.0
                            val primaryFace = result.faces.firstOrNull()
                            val currentGallery = latestGallery

                            if (primaryFace != null && result.bgrMat != null && result.firstFaceRow != null) {
                                val qVerdict = MatchQualityGate.evaluate(
                                    faceWidth = primaryFace.width,
                                    faceScore = primaryFace.score,
                                    frameWidth = result.frameWidth,
                                    frameHeight = result.frameHeight,
                                )
                                if (!qVerdict.isAcceptable) {
                                    consecutiveLowQualityFrames++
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
                                        lastEmbedMs = 0.0
                                        framesSinceLastEmbed = Int.MAX_VALUE
                                        framesSinceLastSpoof = Int.MAX_VALUE
                                    }
                                } else {
                                    consecutiveNoFaceFrames = 0
                                    consecutiveLowQualityFrames = 0
                                    qualityBadge = null
                                    qualityHint = null

                                    val prevFace = lastPrimaryFace
                                    val faceShifted = prevFace == null ||
                                        computeFaceIoU(prevFace, primaryFace) < FACE_IOU_RESET_THRESHOLD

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
                                        matchSmoother.reset()
                                        lastPrimaryFace = primaryFace
                                        cachedMatchResult = null
                                        cachedEmbedding = null
                                        lastEmbedding = null
                                        lastEmbedMs = 0.0
                                        framesSinceLastEmbed = Int.MAX_VALUE
                                    } else {
                                        val prevEmbedding = cachedEmbedding
                                        val needConfirm = matchSmoother.needsConfirmation(cachedMatchResult)
                                        val shouldRunEmbed = cachedMatchResult == null ||
                                            prevEmbedding == null ||
                                            faceShifted ||
                                            needConfirm ||
                                            framesSinceLastEmbed >= thermal.embedIntervalFrames

                                        if (shouldRunEmbed) {
                                            val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                            if (emb.embedding.isNotEmpty()) {
                                                cachedEmbedding = emb.embedding
                                                lastEmbedding = emb.embedding
                                                cachedMatchResult = matchSmoother.push(
                                                    FaceMatcher.match(emb.embedding, currentGallery, matchConfig)
                                                )
                                                lastMatchedGallery = currentGallery
                                                embedMs = emb.embedMs
                                                lastEmbedMs = emb.embedMs
                                                framesSinceLastEmbed = 1
                                            }
                                        } else {
                                            framesSinceLastEmbed++
                                            if (currentGallery !== lastMatchedGallery) {
                                                matchSmoother.reset()
                                                cachedMatchResult = matchSmoother.push(
                                                    FaceMatcher.match(prevEmbedding, currentGallery, matchConfig)
                                                )
                                                lastMatchedGallery = currentGallery
                                            }
                                        }
                                        lastPrimaryFace = primaryFace
                                    }
                                }
                            } else {
                                consecutiveNoFaceFrames++
                                consecutiveLowQualityFrames = 0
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
                                    lastEmbedMs = 0.0
                                    framesSinceLastEmbed = Int.MAX_VALUE
                                    framesSinceLastSpoof = Int.MAX_VALUE
                                }
                            }

                            val uiDetectResult = result.copy(bgrMat = null, firstFaceRow = null)
                            detectResult = uiDetectResult
                            matchResult = cachedMatchResult

                            evalLogger.logFrame(
                                session = latestEvalSession,
                                detectResult = uiDetectResult,
                                embedMs = embedMs,
                                matchResult = cachedMatchResult,
                            )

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
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("PcWebcam", "Analyze frame failed", e)
                    } finally {
                        resultToRelease?.firstFaceRow?.release()
                        bitmap.recycle()
                    }

                    val elapsed = SystemClock.elapsedRealtime() - frameStartElapsed
                    val sleepMs = max(0L, thermal.minFrameIntervalMs - elapsed)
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

        // Gradient nhẹ mép trên & dưới giúp HUD rõ ràng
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
                onManualCapture = { manualCaptureRequested.set(true) },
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
                        val updated = pendingSamples + emb.copyOf()
                        pendingSamples = updated
                        if (updated.size >= ENROLL_POSE_STEPS.size) {
                            showEnrollDialog = true
                        }
                    }
                },
                onResetSamples = { pendingSamples = emptyList() },
                onStartGuidedEnroll = {
                    pendingSamples = emptyList()
                    enrollUiState = enrollController.start(SystemClock.elapsedRealtime())
                },
                galleryCount = pendingSamples.size,
                modifier = Modifier.align(Alignment.TopStart),
            )

            CameraBottomDock(
                personCount = persons.size,
                evalSession = evalSession,
                onOpenList = { showListDialog = true },
                onOpenEval = { showEvalDialog = true },
                onOpenLicense = { showLicenseDialog = true },
                modifier = Modifier.align(Alignment.BottomCenter),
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
                onDismiss = { showEvalDialog = false },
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
                                sampleCount = count,
                            )
                        )
                    }
                    pendingSamples = emptyList()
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
                onDismiss = { showListDialog = false },
            )
        }
    }
}
