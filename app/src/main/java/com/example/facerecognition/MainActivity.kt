package com.example.facerecognition

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.createBitmap
import com.example.facerecognition.ui.theme.FacerecognitionTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds

private enum class AppSourceMode {
    CAMERA,
    VIDEO,
    PC_WEBCAM,
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val runOrtBench = intent?.getBooleanExtra("run_ort_bench", false) == true

        if (OpenCVLoader.initLocal()) {
            // Giới hạn số luồng OpenCV (tối đa 4) để tránh tranh chấp cụm nhân và quá nhiệt (thermal throttling)
            val optimalThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
            Core.setNumThreads(optimalThreads)
            Log.i("CamX", "OpenCV initLocal OK | threads=$optimalThreads")
            val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            if (runOrtBench) {
                OrtDeviceBenchmark.runAsync(this)
            } else if (isDebuggable) {
                // Chạy smoke test Gate G1 ở luồng nền chỉ trên bản debug để không chậm khởi động
                val appCtx = applicationContext
                Thread({ runGateG1SmokeTest(appCtx) }, "gate-g1-smoke").start()
            }
        }

        setContent {
            FacerecognitionTheme {
                if (runOrtBench) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF090D16)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Running ORT vs OpenCV benchmark (check Logcat: OrtBench)...", color = Color.White)
                    }
                    return@FacerecognitionTheme
                }
                val context = LocalContext.current
                val rootScope = rememberCoroutineScope()
                val rootPersonDao = remember { AppDatabase.getInstance(context).personDao() }

                var sourceMode by remember { mutableStateOf(AppSourceMode.CAMERA) }
                var useFrontCamera by remember { mutableStateOf(true) }
                var selectedVideoUri by remember { mutableStateOf<Uri?>(null) }
                var isVideoPaused by remember { mutableStateOf(false) }

                var isExtractingPhotos by remember { mutableStateOf(false) }
                var photoEnrollResult by remember { mutableStateOf<ImageEnrollResult?>(null) }
                var statusBanner by remember { mutableStateOf<String?>(null) }
                var isGuidedEnrollActive by remember { mutableStateOf(false) }

                LaunchedEffect(statusBanner) {
                    if (statusBanner != null) {
                        delay(3500.milliseconds)
                        statusBanner = null
                    }
                }

                val videoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetContent()
                ) { uri ->
                    if (uri != null) {
                        selectedVideoUri = uri
                        isVideoPaused = false
                        sourceMode = AppSourceMode.VIDEO
                    }
                }

                // Lấy 1 hoặc nhiều ảnh từ máy để trích xuất mẫu khuôn mặt ngay mà không cần camera/video
                val imagePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetMultipleContents()
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        isExtractingPhotos = true
                        statusBanner = null
                        rootScope.launch {
                            val result = ImageSampleEnroller.extractFromUris(context, uris)
                            isExtractingPhotos = false
                            if (result.embeddings.isNotEmpty()) {
                                photoEnrollResult = result
                            } else {
                                statusBanner = "Không tìm thấy khuôn mặt trong ${result.totalSelected} ảnh đã chọn."
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    when {
                        sourceMode == AppSourceMode.VIDEO && selectedVideoUri != null -> {
                            VideoTestScreen(
                                videoUri = selectedVideoUri!!,
                                isPaused = isVideoPaused || isExtractingPhotos || photoEnrollResult != null,
                                onEnrollmentActiveChanged = { isGuidedEnrollActive = it },
                            )
                        }
                        sourceMode == AppSourceMode.PC_WEBCAM -> {
                            PcWebcamScreen(
                                onEnrollmentActiveChanged = { isGuidedEnrollActive = it },
                            )
                        }
                        else -> {
                            CameraPreviewScreen(
                                useFrontCamera = useFrontCamera,
                                onEnrollmentActiveChanged = { isGuidedEnrollActive = it },
                            )
                        }
                    }

                    // Thông báo trạng thái khi đang trích xuất hoặc lưu mẫu từ ảnh
                    val bannerText = when {
                        isExtractingPhotos -> "Đang trích xuất khuôn mặt từ ảnh..."
                        statusBanner != null -> statusBanner
                        else -> null
                    }
                    if (bannerText != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(start = 20.dp, end = 20.dp, bottom = 122.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF0F172A).copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                            shadowElevation = 10.dp,
                        ) {
                            Text(
                                text = bannerText,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }

                    if (!isGuidedEnrollActive) {
                        val compactPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(start = 12.dp, end = 12.dp, bottom = 72.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { imagePicker.launch("image/*") },
                                enabled = !isExtractingPhotos,
                                contentPadding = compactPadding,
                                modifier = Modifier.height(38.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF16A34A),
                                    contentColor = Color.White,
                                )
                            ) {
                                Text("Mẫu từ ảnh", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = { videoPicker.launch("video/*") },
                                contentPadding = compactPadding,
                                modifier = Modifier.height(38.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2563EB),
                                    contentColor = Color.White,
                                )
                            ) {
                                Text("Chọn Video", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                            }
                            if (sourceMode != AppSourceMode.PC_WEBCAM) {
                                Button(
                                    onClick = { sourceMode = AppSourceMode.PC_WEBCAM },
                                    contentPadding = compactPadding,
                                    modifier = Modifier.height(38.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF7C3AED),
                                        contentColor = Color.White,
                                    )
                                ) {
                                    Text("Cam PC", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                }
                            }
                            when (sourceMode) {
                                AppSourceMode.CAMERA -> {
                                    Button(
                                        onClick = { useFrontCamera = !useFrontCamera },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF0F766E),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text(
                                            if (useFrontCamera) "Cam sau" else "Cam trước",
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                                AppSourceMode.VIDEO -> {
                                    Button(
                                        onClick = { isVideoPaused = !isVideoPaused },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF334155),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text(
                                            if (isVideoPaused) "Tiếp tục" else "Tạm dừng",
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                    Button(
                                        onClick = { sourceMode = AppSourceMode.CAMERA },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF0F766E),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text("Camera", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                    }
                                }
                                AppSourceMode.PC_WEBCAM -> {
                                    Button(
                                        onClick = { sourceMode = AppSourceMode.CAMERA },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF0F766E),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text("Camera", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }

                    val pendingPhotoResult = photoEnrollResult
                    if (pendingPhotoResult != null) {
                        EnrollNameDialog(
                            sampleCount = pendingPhotoResult.embeddings.size,
                            subtitleOverride = "Đã trích xuất ${pendingPhotoResult.embeddings.size}/${pendingPhotoResult.totalSelected} ảnh có khuôn mặt",
                            onDismiss = { photoEnrollResult = null },
                            onConfirm = { name ->
                                val packed = EmbeddingConverter.toByteArrayList(pendingPhotoResult.embeddings)
                                val count = pendingPhotoResult.embeddings.size
                                rootScope.launch {
                                    rootPersonDao.insert(
                                        PersonEntity(
                                            name = name,
                                            embedding = packed,
                                            sampleCount = count,
                                        )
                                    )
                                }
                                photoEnrollResult = null
                                statusBanner = "Đã lưu \"$name\" ($count mẫu từ ảnh) vào Danh bạ."
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VideoTestScreen(
    videoUri: Uri,
    isPaused: Boolean = false,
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
    val metricsLogger = remember { MetricsConsoleLogger(mode = "VIDEO") }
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

    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }
    var matchResult by remember { mutableStateOf<MatchResult?>(null) }
    var lastEmbedding by remember { mutableStateOf<FloatArray?>(null) }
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
    var showDebug by remember { mutableStateOf(true) }

    var evalSession by remember { mutableStateOf(EvalSession(condition = "C8_video")) }
    val latestEvalSession by rememberUpdatedState(evalSession)
    var pendingSamples by remember { mutableStateOf(listOf<FloatArray>()) }
    var showEnrollDialog by remember { mutableStateOf(false) }
    var showListDialog by remember { mutableStateOf(false) }
    var showEvalDialog by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }
    var enrollUiState by remember { mutableStateOf(EnrollmentUiState()) }

    LaunchedEffect(enrollUiState.isActive) {
        onEnrollmentActiveChanged(enrollUiState.isActive)
    }

    // Tự động tạm dừng video khi đang mở hộp thoại để mọi thao tác UI mượt 100%
    val effectivePaused = isPaused || showEnrollDialog || showListDialog || showEvalDialog || showLicenseDialog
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
        spoofSmoother.reset()
        matchSmoother.reset()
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

    // Cập nhật ngay kết quả so khớp khi danh bạ thay đổi (thêm/sửa/xóa), kể cả khi video đang tạm dừng
    LaunchedEffect(gallery, lastEmbedding) {
        val emb = lastEmbedding
        if (emb != null) {
            matchResult = FaceMatcher.match(emb, gallery, matchConfig)
        }
    }

    val isDisposed = remember { AtomicBoolean(false) }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            playerController.release()
            // Giải phóng native trên luồng nền (đã khóa synchronized) để tránh chặn main thread hoặc race
            Thread({
                evalLogger.close()
                qualityEvaluator.release()
                spoofDetector.release()
                detector.release()
                embedder.release()
            }, "video-cleanup").start()
        }
    }

    // Vòng phân tích chạy nền: tái sử dụng Bitmap/Mat + bỏ qua SFace khi khuôn mặt ít dịch chuyển (IoU)
    LaunchedEffect(videoUri) {
        var reusableBitmap: Bitmap? = null
        val rgbaMat = Mat()
        val bgrMat = Mat()
        val frameTimestampsMs = ArrayDeque<Long>()

        var lastAnalyzedSeq = -1L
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
                    val thermal = thermalGovernor.current(frameStartElapsed)
                    batteryTempC = thermal.batteryTempC
                    thermalMode = thermal.displayLabel

                    val (sampleW, sampleH) = computeScaledVideoSize(latestVideoWidth, latestVideoHeight, maxSide = 480)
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
                                        val spoofInterval = if (thermal.label == "COOL") 2 else 3
                                        val shouldRunSpoof = cachedSpoofResult == null ||
                                            !cachedSpoofResult.isReal ||
                                            faceShifted ||
                                            framesSinceLastSpoof >= spoofInterval
                                        if (shouldRunSpoof) {
                                            framesSinceLastSpoof = 1
                                            spoofSmoother.push(spoofDetector.predict(result.bgrMat, primaryFace))
                                                .also { cachedSpoofResult = it }
                                        } else {
                                            framesSinceLastSpoof++
                                            cachedSpoofResult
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
                                        // Không reset matchSmoother khi mặt dịch nhẹ — chỉ re-embed để giữ mượt tên người đã khớp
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
                        Log.e("VideoMode", "Analyze frame failed", e)
                    } finally {
                        resultToRelease?.firstFaceRow?.release()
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

                Box(modifier = containerModifier) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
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
                    )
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

@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(
        text = " $name",
        modifier = modifier
    )
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    FacerecognitionTheme {
        Greeting("Android")
    }
}
