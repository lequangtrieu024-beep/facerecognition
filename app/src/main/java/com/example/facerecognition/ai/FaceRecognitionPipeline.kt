package com.example.facerecognition.ai

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.opencv.core.Mat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import com.example.facerecognition.data.AppSettings
import com.example.facerecognition.data.RecognitionLogEntity
import com.example.facerecognition.enrollment.EnrollFrameOutcome
import com.example.facerecognition.enrollment.EnrollPoseSlot
import com.example.facerecognition.enrollment.EnrollStatusLevel
import com.example.facerecognition.enrollment.EnrollmentQualityEvaluator
import com.example.facerecognition.enrollment.EnrollmentSessionController
import com.example.facerecognition.enrollment.EnrollmentUiState
import com.example.facerecognition.enrollment.cropFaceThumbnailJpeg
import com.example.facerecognition.media.CameraOpticsCalculator
import com.example.facerecognition.telemetry.EvalLogger
import com.example.facerecognition.telemetry.EvalSession
import com.example.facerecognition.telemetry.FeedbackManager
import com.example.facerecognition.telemetry.MetricsConsoleLogger
import com.example.facerecognition.telemetry.RecognitionLogThrottle
import com.example.facerecognition.telemetry.RuntimeMetricsCsvLogger
import com.example.facerecognition.telemetry.ThermalGovernor
import com.example.facerecognition.telemetry.ThermalProfile
import com.example.facerecognition.ui.overlay.FaceOverlayItem

/**
 * Ảnh chụp kết quả sau mỗi frame xử lý bởi [FaceRecognitionPipeline],
 * dùng chung cho cả 3 nguồn ảnh: CameraX, Video và Cam PC.
 */
data class PipelineFrameOutput(
    val detectResult: DetectResult,
    val labeledFaces: List<FaceOverlayItem>,
    val primaryMatch: MatchResult?,
    val primarySpoof: SpoofResult?,
    val primaryQualityBadge: String?,
    val primaryQualityHint: String?,
    val lastEmbedding: FloatArray?,
    val lastEmbedMs: Double,
    val fps: Double,
    val batteryTempC: Float,
    val thermalDisplayLabel: String,
    val activeBackendLabel: String,
    val minFrameIntervalMs: Long,
    val isEnrollActive: Boolean,
    val enrollUiState: EnrollmentUiState?,
    val completedEnrollSamples: List<FloatArray>? = null,
    val completedEnrollAvatar: ByteArray? = null,
    val newHistoryLogs: List<RecognitionLogEntity> = emptyList(),
)

/**
 * Pipeline nhận diện khuôn mặt hợp nhất dùng chung cho CameraPreviewScreen, VideoTestScreen và PcWebcamScreen:
 * YuNet (320-480px thích ứng nhiệt + High-Res ROI mặt nhỏ, tối đa 5 mặt) ->
 * IoU TrackId + Round-Robin Scheduler (tối đa 1 mặt suy luận nặng/frame để giữ FPS) ->
 * MatchQualityGate + FacePoseGuard (tạm dừng Spoof khi |yaw|>30° hoặc |pitch|>25°) ->
 * MiniFASNetV2+V1SE -> SFace (ORT-XNNPACK / ORT-NNAPI-FP16) -> FaceMatcher + MatchTemporalSmoother ->
 * Guided 5-Pose Enrollment + Avatar thumbnail + Eval CSV + MetricsConsoleLogger + History Log.
 */
class FaceRecognitionPipeline(
    context: Context,
    private val mode: String,
    initialUseGpu: Boolean = false,
    initialUseInt8: Boolean = false,
    initialMaxInputSide: Int = AppSettings.FAR_DETECT_SIDE,
    initialHighResRoi: Boolean = true,
) {
    private class FaceTrackSlot(
        val trackId: Int,
        var lastBox: FaceBox,
        val spoofSmoother: SpoofTemporalSmoother = SpoofTemporalSmoother(windowSize = 3, spoofVotesRequired = 2),
        val matchSmoother: MatchTemporalSmoother = MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2),
        var cachedSpoof: SpoofResult? = null,
        var cachedMatch: MatchResult? = null,
        var cachedEmbedding: FloatArray? = null,
        val recentFarEmbeddings: ArrayDeque<FloatArray> = ArrayDeque(FAR_EMBED_FUSION_WINDOW),
        var lastMatchedGallery: List<GalleryTemplate>? = null,
        var lastAppliedConfig: MatchConfig? = null,
        var framesSinceLastEmbed: Int = Int.MAX_VALUE,
        var framesSinceLastSpoof: Int = Int.MAX_VALUE,
        var spoofRefreshCount: Int = 0,
        var consecutiveLowQuality: Int = 0,
        var missedFrames: Int = 0,
        var qualityBadge: String? = null,
        var qualityHint: String? = null,
    )

    private val detector = YuNetLiveDetector(
        context = context,
        maxInputSide = initialMaxInputSide,
        maxTrackedRows = AppSettings.MAX_RECOGNIZED_FACES_LIMIT,
        initialHighResRoi = initialHighResRoi,
    )
    private val spoofDetector = MiniFASNetSpoofDetector(context, useDualModel = true)
    private val embedder = SFaceEmbedder(
        context = context,
        initialUseGpu = initialUseGpu,
        initialUseInt8 = initialUseInt8,
    )
    private val qualityEvaluator = EnrollmentQualityEvaluator()
    private val enrollController = EnrollmentSessionController()
    private val enrollSpoofSmoother = SpoofTemporalSmoother(windowSize = 3, spoofVotesRequired = 2)
    private val activeLiveness = ActiveLivenessController()
    private val roundRobinScheduler = RoundRobinFaceScheduler()
    private val feedbackManager = FeedbackManager(context)
    private val thermalGovernor = ThermalGovernor(context)
    private val evalLogger = EvalLogger(context)
    private val runtimeCsvLogger = RuntimeMetricsCsvLogger(context = context, mode = mode)
    private val metricsLogger = MetricsConsoleLogger(mode = mode)
    private val historyThrottle = RecognitionLogThrottle(cooldownMs = 3_000L)

    private val tracks = ArrayList<FaceTrackSlot>(AppSettings.MAX_RECOGNIZED_FACES_LIMIT + 1)
    private var nextTrackId = 1
    private val frameTimestampsMs = ArrayDeque<Long>()
    private val manualCaptureRequested = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)

    @Volatile
    private var appliedUseGpu = initialUseGpu

    @Volatile
    private var appliedUseInt8 = initialUseInt8

    @Volatile
    private var appliedMaxInputSide = initialMaxInputSide

    @Volatile
    private var appliedHighResRoi = initialHighResRoi

    @Volatile
    private var currentZoomRatio = 1.0f

    @Volatile
    private var isDigitalCropZoom = false

    private val zoomSettleFramesRemaining = AtomicInteger(0)

    private var consecutiveNoFaceFrames = 0
    private var lastProcessedElapsedMs = 0L
    private var liveFps = 0.0
    private var lastEmbedMs = 0.0
    private var lastPrimaryEmbedding: FloatArray? = null
    private var pendingEnrollAvatar: ByteArray? = null
    private var lastEnrollUiState = EnrollmentUiState()

    val evalLogFileName: String
        get() = evalLogger.file.name

    val runtimeMetricsCsvPath: String
        get() = runtimeCsvLogger.relativeDisplayPath

    val activeBackendLabel: String
        get() = embedder.activeBackendDisplay

    fun currentThermal(): ThermalProfile = thermalGovernor.current()

    fun isEnrollActive(): Boolean = enrollController.isSessionActive()

    fun startGuidedEnroll(nowMs: Long = SystemClock.elapsedRealtime()): EnrollmentUiState {
        pendingEnrollAvatar = null
        enrollSpoofSmoother.reset()
        manualCaptureRequested.set(false)
        val state = enrollController.start(nowMs)
        lastEnrollUiState = state
        return state
    }

    fun requestManualCapture() {
        manualCaptureRequested.set(true)
    }

    fun skipCurrentEnrollSlot(nowMs: Long = SystemClock.elapsedRealtime()): Triple<EnrollmentUiState, List<FloatArray>?, ByteArray?> {
        return when (val outcome = enrollController.skipCurrentSlot(nowMs)) {
            is EnrollFrameOutcome.Completed -> {
                lastEnrollUiState = outcome.uiState
                val avatar = pendingEnrollAvatar
                pendingEnrollAvatar = null
                Triple(outcome.uiState, outcome.samples, avatar)
            }
            is EnrollFrameOutcome.InProgress -> {
                lastEnrollUiState = outcome.uiState
                Triple(outcome.uiState, null, null)
            }
            is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> {
                lastEnrollUiState = outcome.uiState
                Triple(outcome.uiState, null, null)
            }
        }
    }

    fun cancelEnroll(): EnrollmentUiState {
        manualCaptureRequested.set(false)
        pendingEnrollAvatar = null
        enrollSpoofSmoother.reset()
        val state = enrollController.cancel()
        lastEnrollUiState = state
        return state
    }

    /**
     * Thông báo mức zoom hiện tại (khóa an toàn 1.0x..1.8x):
     * - Khi zoom thay đổi: bỏ qua cảnh báo nhiễu MiniFASNet trong 2 frame đầu để cảm biến ổn định.
     * - Khi zoom > 1.5x: tự động nới ngưỡng MiniFASNet từ 0.65 xuống 0.55 để tránh báo nhầm Screen do nhiễu hạt.
     * - Khi [isDigitalCrop] = true (XVN Cam PC / Video dùng Digital ROI Crop): nới tương ứng ngưỡng
     *   [MatchQualityGate] theo tỷ lệ zoom để không bị báo nhầm "QUÁ XA" khi zoom vào mặt ở xa.
     */
    fun onZoomRatioChanged(newZoomRatio: Float, isDigitalCrop: Boolean = false) {
        val clamped = newZoomRatio.coerceIn(1.0f, MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM)
        val modeChanged = (isDigitalCrop != isDigitalCropZoom)
        isDigitalCropZoom = isDigitalCrop
        if (!modeChanged && abs(clamped - currentZoomRatio) < 0.04f) return
        currentZoomRatio = clamped
        zoomSettleFramesRemaining.set(ZOOM_SETTLE_FRAMES)
        synchronized(tracks) {
            for (t in tracks) {
                t.spoofSmoother.reset()
                t.cachedSpoof = null
                t.recentFarEmbeddings.clear()
                t.framesSinceLastSpoof = Int.MAX_VALUE
                t.framesSinceLastEmbed = Int.MAX_VALUE
                t.consecutiveLowQuality = 0
                t.qualityBadge = null
                t.qualityHint = null
            }
        }
        enrollSpoofSmoother.reset()
    }

    fun resetTracking() {
        synchronized(tracks) {
            tracks.clear()
            roundRobinScheduler.reset()
        }
        enrollSpoofSmoother.reset()
        activeLiveness.onNoFace()
        historyThrottle.reset()
        zoomSettleFramesRemaining.set(0)
        consecutiveNoFaceFrames = 0
        lastEmbedMs = 0.0
        lastPrimaryEmbedding = null
        frameTimestampsMs.clear()
    }

    /**
     * Trả về true nếu frame nên bị bỏ qua theo nhịp nghỉ CPU của ThermalGovernor (dành cho CameraX).
     */
    fun shouldSkipCameraFrame(nowElapsedMs: Long): Boolean {
        val thermal = thermalGovernor.current(nowElapsedMs)
        val effectiveIntervalMs = if (consecutiveNoFaceFrames >= NO_FACE_IDLE_FRAMES) {
            max(thermal.minFrameIntervalMs, IDLE_NO_FACE_INTERVAL_MS)
        } else {
            thermal.minFrameIntervalMs
        }
        if (lastProcessedElapsedMs != 0L && (nowElapsedMs - lastProcessedElapsedMs) < effectiveIntervalMs) {
            return true
        }
        lastProcessedElapsedMs = nowElapsedMs
        return false
    }

    /**
     * Xử lý hoàn chỉnh 1 khung hình BGR: phát hiện đa mặt -> lọc chất lượng -> anti-spoofing ->
     * SFace embedding -> so khớp 1:N -> ghi Eval CSV, terminal FaceMetrics & lịch sử điểm danh.
     */
    fun processBgrFrame(
        bgrMat: Mat,
        gallery: List<GalleryTemplate>,
        settings: AppSettings,
        effectiveLivenessEnabled: Boolean,
        evalSession: EvalSession,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        baseHorizontalFovDeg: Float = CameraOpticsCalculator.DEFAULT_PC_WEBCAM_FOV_DEG,
        distanceZoneLabel: String = "",
    ): PipelineFrameOutput? {
        if (isReleased.get()) return null

        val thermal = thermalGovernor.current(nowElapsedMs)

        // Tự động chọn độ phân giải YuNet tối ưu FPS:
        // - Khi đang theo dõi khuôn mặt rõ (>= 60px) -> tự hạ YuNet xuống 320px (tăng ~2x tốc độ detect).
        // - Khi chưa có mặt hoặc đang theo dõi mặt nhỏ (< 60px) -> tự nâng lên 480px (COOL) / 384px (WARM).
        val baseThermalSide = settings.effectiveYunetInputSide(thermal.label)
        val hasOnlyLargeTrackedFaces = synchronized(tracks) {
            tracks.isNotEmpty() && tracks.all { it.lastBox.width >= LARGE_TRACK_FAST_YUNET_WIDTH_PX }
        }
        val wantInputSide = if (!enrollController.isSessionActive() && hasOnlyLargeTrackedFaces) {
            AppSettings.FAST_DETECT_SIDE
        } else {
            baseThermalSide
        }
        if (wantInputSide != appliedMaxInputSide) {
            appliedMaxInputSide = wantInputSide
            detector.setMaxInputSide(wantInputSide)
        }
        if (settings.highResRoiEnabled != appliedHighResRoi) {
            appliedHighResRoi = settings.highResRoiEnabled
            detector.setHighResRoiEnabled(settings.highResRoiEnabled)
        }

        // Chuyển CPU <-> GPU/NNAPI hoặc FP32 <-> INT8 trực tiếp trên luồng nền
        if (settings.useGpuBackend != appliedUseGpu || settings.useInt8SFace != appliedUseInt8) {
            appliedUseGpu = settings.useGpuBackend
            appliedUseInt8 = settings.useInt8SFace
            embedder.switchMode(settings.useGpuBackend, settings.useInt8SFace)
            synchronized(tracks) {
                for (t in tracks) t.framesSinceLastEmbed = Int.MAX_VALUE
            }
        }

        val baseMatchConfig = settings.toMatchConfig()
        val matchConfig = baseMatchConfig.copy(
            thresholdT = FaceMatcher.effectiveThresholdForZoom(baseMatchConfig.thresholdT, currentZoomRatio)
        )
        var detectResult: DetectResult? = null

        try {
            val result = detector.detectBgr(bgrMat)
            detectResult = result

            // 1. Nhánh Đăng ký 5 góc có hướng dẫn (ưu tiên tuyệt đối, không ghi lịch sử điểm danh)
            if (enrollController.isSessionActive()) {
                return handleEnrollmentFrame(
                    bgrMat = bgrMat,
                    result = result,
                    effectiveLivenessEnabled = effectiveLivenessEnabled,
                    thermal = thermal,
                    nowElapsedMs = nowElapsedMs,
                )
            }

            // 2. Nhánh Nhận diện đa khuôn mặt (IoU TrackId + Round-Robin 1 mặt nặng/frame, tối đa 5 mặt)
            val maxFaces = settings.maxRecognizedFaces.coerceIn(1, AppSettings.MAX_RECOGNIZED_FACES_LIMIT)
            val inZoomSettle = zoomSettleFramesRemaining.getAndUpdate { if (it > 0) it - 1 else 0 } > 0
            val effectiveSpoofRealThreshold = MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(currentZoomRatio)
            val faces = result.faces
            val newLogs = ArrayList<RecognitionLogEntity>()
            var frameEmbedMs = 0.0
            val labeledFaces = ArrayList<FaceOverlayItem>(faces.size)

            var primaryMatch: MatchResult? = null
            var primarySpoof: SpoofResult? = null
            var primaryQualityBadge: String? = null
            var primaryQualityHint: String? = null

            synchronized(tracks) {
                val nowWallMs = System.currentTimeMillis()
                if (faces.isEmpty()) {
                    consecutiveNoFaceFrames++
                    if (consecutiveNoFaceFrames >= 3) {
                        tracks.clear()
                        roundRobinScheduler.reset()
                        activeLiveness.onNoFace()
                        historyThrottle.onNoFace()
                        lastPrimaryEmbedding = null
                        lastEmbedMs = 0.0
                    }
                } else {
                    consecutiveNoFaceFrames = 0
                    val activeStatus = if (settings.activeLivenessEnabled) {
                        activeLiveness.evaluate(faces[0].landmarks)
                    } else {
                        ActiveLivenessStatus(isPassed = true)
                    }
                    val activeBlocked = settings.activeLivenessEnabled && !activeStatus.isPassed
                    val trackedCount = min(faces.size, min(maxFaces, result.faceRows.size))
                    val activeSlots = assignTracksByIoU(faces.take(trackedCount))
                    val candidateLogByKey = LinkedHashMap<String, RecognitionLogEntity>()

                    // Pha A: Đánh giá chất lượng & góc mặt siêu nhẹ cho từng track + gom ứng viên Round-Robin
                    val qualityAcceptable = BooleanArray(trackedCount)
                    val poseBlockedSpoof = BooleanArray(trackedCount)
                    val needSpoofRun = BooleanArray(trackedCount)
                    val needEmbedRun = BooleanArray(trackedCount)
                    val steadyTrackFlag = BooleanArray(trackedCount)
                    val scheduleCandidates = ArrayList<ScheduledTrackCandidate>(trackedCount)
                    val steadySpoofInterval = if (thermal.label == "COOL") 8 else 10
                    val movingSpoofInterval = if (thermal.label == "COOL") 3 else 4

                    for (idx in 0 until trackedCount) {
                        val face = faces[idx]
                        val slot = activeSlots[idx]
                        val qVerdict = MatchQualityGate.evaluate(
                            faceWidth = face.width,
                            faceScore = face.score,
                            frameWidth = result.frameWidth,
                            frameHeight = result.frameHeight,
                            minFaceWidthPx = settings.minFaceWidthPx,
                            digitalZoomRatio = if (isDigitalCropZoom) currentZoomRatio else 1.0f,
                        )
                        if (!qVerdict.isAcceptable) {
                            slot.consecutiveLowQuality++
                            if (slot.consecutiveLowQuality >= 3) {
                                slot.spoofSmoother.reset()
                                slot.matchSmoother.reset()
                                slot.cachedSpoof = null
                                slot.cachedMatch = null
                                slot.cachedEmbedding = null
                                slot.recentFarEmbeddings.clear()
                                slot.qualityBadge = qVerdict.badge
                                slot.qualityHint = qVerdict.hint
                                slot.framesSinceLastEmbed = Int.MAX_VALUE
                                slot.framesSinceLastSpoof = Int.MAX_VALUE
                                if (idx == 0) {
                                    lastPrimaryEmbedding = null
                                    lastEmbedMs = 0.0
                                }
                            }
                            continue
                        }

                        qualityAcceptable[idx] = true
                        slot.consecutiveLowQuality = 0

                        val boxIoU = computeFaceIoU(slot.lastBox, face)
                        val faceShifted = boxIoU < FACE_IOU_RESET_THRESHOLD
                        // Chỉ xóa buffer gộp tầm xa khi khung mặt nhảy quá xa (< 0.25), tránh rung tay lúc zoom 1.5x-1.8x làm mất ổn định
                        if (boxIoU < 0.25f) {
                            slot.recentFarEmbeddings.clear()
                        }
                        slot.lastBox = face

                        // Khi mặt quá sát hoặc zoom 1.5x-1.8x ở gần lấp kín khung hình:
                        // MiniFASNet mất bối cảnh nên dễ báo nhầm Giả mạo -> tạm dừng Spoof và nhắc lùi ra / về 1.0x
                        val tooCloseForSpoof = effectiveLivenessEnabled &&
                            MiniFASNetSpoofDetector.isTooCloseForSpoof(
                                srcW = result.frameWidth,
                                srcH = result.frameHeight,
                                boxW = face.width,
                                boxH = face.height,
                                zoomRatio = currentZoomRatio,
                            )
                        if (tooCloseForSpoof) {
                            poseBlockedSpoof[idx] = true
                            slot.qualityBadge = "QUÁ GẦN"
                            slot.qualityHint = if (currentZoomRatio > 1.05f) {
                                "Mặt quá gần khi zoom — về 1.0x hoặc lùi ra"
                            } else {
                                "Quá gần — lùi ra xa một chút"
                            }
                            if (slot.cachedSpoof?.isReal == false) {
                                slot.cachedSpoof = null
                                slot.spoofSmoother.reset()
                            }
                            continue
                        }

                        // Khắc phục giới hạn góc nghiêng (|yaw| > 30° hoặc |pitch| > 25° hoặc |roll| > 25°):
                        // tạm dừng kết luận Spoof từ MiniFASNet và nhắc nhìn thẳng / giữ thẳng đầu
                        val poseVerdict = FacePoseGuard.evaluate(face.landmarks)
                        if (poseVerdict.isExtremeAngle) {
                            poseBlockedSpoof[idx] = true
                            slot.qualityBadge = poseVerdict.badge
                            slot.qualityHint = poseVerdict.hint
                            if (slot.cachedSpoof?.isReal == false) {
                                slot.cachedSpoof = null
                                slot.spoofSmoother.reset()
                            }
                            continue
                        }

                        slot.qualityBadge = null
                        slot.qualityHint = null

                        val isSteadyTrack = boxIoU >= STEADY_FACE_IOU_THRESHOLD
                        steadyTrackFlag[idx] = isSteadyTrack
                        val prevSpoof = slot.cachedSpoof
                        val spoofInterval = if (prevSpoof?.isReal == true && isSteadyTrack) {
                            steadySpoofInterval
                        } else {
                            movingSpoofInterval
                        }
                        val spoofUrgent = effectiveLivenessEnabled && !inZoomSettle &&
                            (prevSpoof == null || !prevSpoof.isReal || faceShifted)
                        val spoofDue = effectiveLivenessEnabled && !inZoomSettle &&
                            slot.framesSinceLastSpoof >= spoofInterval

                        val prevEmbedding = slot.cachedEmbedding
                        val needConfirm = slot.matchSmoother.needsConfirmation(slot.cachedMatch)
                        // Tính bề rộng mặt thực trên cảm biến (trừ hệ số phóng số của CameraX khi zoom 1.5x-1.8x)
                        val effectiveNativeFaceWidth = if (!isDigitalCropZoom && currentZoomRatio > 1.01f) {
                            face.width / currentZoomRatio
                        } else {
                            face.width
                        }
                        val useFarFusion = effectiveNativeFaceWidth < FAR_FACE_FUSION_WIDTH_PX || currentZoomRatio > 1.2f
                        val needFarFusionSamples = useFarFusion &&
                            slot.cachedMatch?.isMatch != true &&
                            slot.recentFarEmbeddings.size < FAR_EMBED_FUSION_WINDOW
                        val isConfirmedSteady = slot.cachedMatch?.isMatch == true && isSteadyTrack
                        val embedInterval = when {
                            idx == 0 && isConfirmedSteady -> max(thermal.embedIntervalFrames, 8)
                            idx == 0 -> max(thermal.embedIntervalFrames - 2, 5)
                            isConfirmedSteady -> max(thermal.embedIntervalFrames + 6, 14)
                            else -> max(thermal.embedIntervalFrames + 2, 8)
                        }
                        val embedUrgent = slot.cachedMatch == null ||
                            prevEmbedding == null ||
                            faceShifted ||
                            needConfirm ||
                            needFarFusionSamples
                        val embedDue = slot.framesSinceLastEmbed >= embedInterval

                        needSpoofRun[idx] = spoofUrgent || spoofDue
                        needEmbedRun[idx] = embedUrgent || embedDue

                        if (needSpoofRun[idx] || needEmbedRun[idx]) {
                            val waitScore = max(
                                if (needEmbedRun[idx]) slot.framesSinceLastEmbed else 0,
                                if (needSpoofRun[idx]) slot.framesSinceLastSpoof else 0,
                            )
                            scheduleCandidates.add(
                                ScheduledTrackCandidate(
                                    trackId = slot.trackId,
                                    needsUrgentInference = spoofUrgent || embedUrgent,
                                    needsPeriodicRefresh = spoofDue || embedDue,
                                    framesSinceLastHeavy = waitScore,
                                    faceArea = face.width * face.height,
                                )
                            )
                        }
                    }

                    // Pha B: Lập lịch Round-Robin — mỗi frame chỉ chạy nặng (MiniFASNet + SFace) cho tối đa 1 khuôn mặt
                    val chosenTrackId = roundRobinScheduler.selectTrackForFrame(scheduleCandidates)

                    for (idx in faces.indices) {
                        val face = faces[idx]
                        if (idx >= trackedCount) {
                            labeledFaces.add(FaceOverlayItem(face = face, label = null, isMatch = null, isSpoof = false))
                            continue
                        }

                        val slot = activeSlots[idx]
                        val faceRow = result.faceRows[idx]

                        if (qualityAcceptable[idx] && !poseBlockedSpoof[idx]) {
                            val isChosenForHeavy = (slot.trackId == chosenTrackId)
                            val configChanged = slot.lastAppliedConfig != matchConfig

                            val smoothedSpoof = if (effectiveLivenessEnabled) {
                                if (inZoomSettle) {
                                    // 1-2 frame đầu ngay sau khi đổi Zoom: tạm bỏ qua cảnh báo nhiễu MiniFASNet
                                    slot.cachedSpoof
                                } else if (isChosenForHeavy && needSpoofRun[idx]) {
                                    slot.framesSinceLastSpoof = 1
                                    val useFastV2Only = slot.cachedSpoof?.isReal == true &&
                                        steadyTrackFlag[idx] &&
                                        (slot.spoofRefreshCount % 2 == 1)
                                    slot.spoofRefreshCount++
                                    slot.spoofSmoother.push(
                                        spoofDetector.predict(
                                            bgrMat = bgrMat,
                                            face = face,
                                            realThresholdOverride = effectiveSpoofRealThreshold,
                                            fastSingleModel = useFastV2Only,
                                        )
                                    ).also { slot.cachedSpoof = it }
                                } else {
                                    if (slot.framesSinceLastSpoof < Int.MAX_VALUE) {
                                        slot.framesSinceLastSpoof++
                                    }
                                    slot.cachedSpoof
                                }
                            } else {
                                slot.cachedSpoof = null
                                slot.framesSinceLastSpoof = Int.MAX_VALUE
                                null
                            }

                            if (smoothedSpoof != null && !smoothedSpoof.isReal) {
                                slot.matchSmoother.reset()
                                slot.cachedMatch = null
                                slot.cachedEmbedding = null
                                slot.recentFarEmbeddings.clear()
                                slot.framesSinceLastEmbed = Int.MAX_VALUE
                                if (idx == 0) {
                                    lastPrimaryEmbedding = null
                                    lastEmbedMs = 0.0
                                }
                                val logKey = "SPOOF:${smoothedSpoof.label.debugName}"
                                candidateLogByKey[logKey] = RecognitionLogEntity(
                                    timestampMs = nowWallMs,
                                    personName = "Giả mạo",
                                    cosineScore = smoothedSpoof.realScore,
                                    isMatch = false,
                                    isSpoof = true,
                                    spoofLabel = smoothedSpoof.label.displayName,
                                    sourceMode = mode,
                                )
                            } else {
                                val prevEmbedding = slot.cachedEmbedding
                                if (isChosenForHeavy && needEmbedRun[idx]) {
                                    val effectiveNativeFaceWidth = if (!isDigitalCropZoom && currentZoomRatio > 1.01f) {
                                        face.width / currentZoomRatio
                                    } else {
                                        face.width
                                    }
                                    val useFarFusion = effectiveNativeFaceWidth < FAR_FACE_FUSION_WIDTH_PX ||
                                        currentZoomRatio > 1.2f
                                    val emb = embedder.extract(bgrMat, faceRow, faceWidthPx = effectiveNativeFaceWidth)
                                    if (emb.embedding.isNotEmpty()) {
                                        val effectiveEmbedding = if (useFarFusion) {
                                            if (slot.recentFarEmbeddings.size >= FAR_EMBED_FUSION_WINDOW) {
                                                slot.recentFarEmbeddings.removeFirst()
                                            }
                                            slot.recentFarEmbeddings.addLast(emb.embedding)
                                            if (slot.recentFarEmbeddings.size >= 2) {
                                                FaceMatcher.fuseEmbeddings(slot.recentFarEmbeddings)
                                            } else {
                                                emb.embedding
                                            }
                                        } else {
                                            slot.recentFarEmbeddings.clear()
                                            emb.embedding
                                        }
                                        slot.cachedEmbedding = effectiveEmbedding
                                        if (idx == 0) {
                                            lastPrimaryEmbedding = effectiveEmbedding
                                            lastEmbedMs = emb.embedMs
                                        }
                                        val rawMatch = FaceMatcher.match(effectiveEmbedding, gallery, matchConfig)
                                        if (configChanged) slot.matchSmoother.reset()
                                        slot.cachedMatch = slot.matchSmoother.push(rawMatch)
                                        slot.lastMatchedGallery = gallery
                                        slot.lastAppliedConfig = matchConfig
                                        frameEmbedMs += emb.embedMs
                                        slot.framesSinceLastEmbed = 1
                                    }
                                } else {
                                    if (slot.framesSinceLastEmbed < Int.MAX_VALUE) {
                                        slot.framesSinceLastEmbed++
                                    }
                                    if (prevEmbedding != null &&
                                        (gallery !== slot.lastMatchedGallery || configChanged)
                                    ) {
                                        slot.matchSmoother.reset()
                                        slot.cachedMatch = slot.matchSmoother.push(
                                            FaceMatcher.match(prevEmbedding, gallery, matchConfig)
                                        )
                                        slot.lastMatchedGallery = gallery
                                        slot.lastAppliedConfig = matchConfig
                                    }
                                }

                                val confirmedMatch = slot.cachedMatch
                                if (confirmedMatch != null && confirmedMatch.isMatch && confirmedMatch.top1Id != null) {
                                    val logKey = "MATCH:${confirmedMatch.top1Id}"
                                    candidateLogByKey[logKey] = RecognitionLogEntity(
                                        timestampMs = nowWallMs,
                                        personName = confirmedMatch.displayName,
                                        cosineScore = confirmedMatch.top1Score,
                                        isMatch = true,
                                        isSpoof = false,
                                        spoofLabel = "",
                                        sourceMode = mode,
                                    )
                                }
                            }
                        }

                        // Xây dựng nhãn vẽ trên từng khung mặt (TC4: không dùng "%")
                        val slotSpoof = slot.cachedSpoof
                        val isSlotSpoof = slotSpoof != null && !slotSpoof.isReal && !poseBlockedSpoof[idx]
                        val slotMatch = slot.cachedMatch
                        // Giữ key đang active theo đúng trạng thái slot (tránh 1-2 frame nhiễu nhẹ xóa nhầm activeKeys)
                        if (isSlotSpoof) {
                            val logKey = "SPOOF:${slotSpoof.label.debugName}"
                            candidateLogByKey.putIfAbsent(
                                logKey,
                                RecognitionLogEntity(
                                    timestampMs = nowWallMs,
                                    personName = "Giả mạo",
                                    cosineScore = slotSpoof.realScore,
                                    isMatch = false,
                                    isSpoof = true,
                                    spoofLabel = slotSpoof.label.displayName,
                                    sourceMode = mode,
                                )
                            )
                        } else if (!poseBlockedSpoof[idx] &&
                            slotMatch != null &&
                            slotMatch.isMatch &&
                            slotMatch.top1Id != null
                        ) {
                            val logKey = "MATCH:${slotMatch.top1Id}"
                            candidateLogByKey.putIfAbsent(
                                logKey,
                                RecognitionLogEntity(
                                    timestampMs = nowWallMs,
                                    personName = slotMatch.displayName,
                                    cosineScore = slotMatch.top1Score,
                                    isMatch = true,
                                    isSpoof = false,
                                    spoofLabel = "",
                                    sourceMode = mode,
                                )
                            )
                        }
                        val boxLabel = when {
                            isSlotSpoof -> "Giả mạo (${slotSpoof.label.displayName})"
                            slot.qualityBadge != null -> slot.qualityBadge
                            slotMatch != null && slotMatch.isMatch -> String.format(
                                Locale.US,
                                "%s · %.2f",
                                slotMatch.displayName,
                                slotMatch.top1Score,
                            )
                            slotMatch != null -> String.format(Locale.US, "Unknown · %.2f", slotMatch.top1Score)
                            else -> null
                        }
                        labeledFaces.add(
                            FaceOverlayItem(
                                face = face,
                                label = boxLabel,
                                isMatch = if (isSlotSpoof || slot.qualityBadge != null) null else slotMatch?.isMatch,
                                isSpoof = isSlotSpoof,
                            )
                        )

                        if (idx == 0) {
                            if (activeBlocked && !isSlotSpoof && !poseBlockedSpoof[idx]) {
                                primaryMatch = null
                                primarySpoof = slotSpoof
                                primaryQualityBadge = activeStatus.badge
                                primaryQualityHint = activeStatus.hint
                            } else if (poseBlockedSpoof[idx]) {
                                primaryMatch = null
                                primarySpoof = null
                                primaryQualityBadge = slot.qualityBadge
                                primaryQualityHint = slot.qualityHint
                            } else {
                                primaryMatch = slotMatch
                                primarySpoof = slotSpoof
                                primaryQualityBadge = slot.qualityBadge
                                primaryQualityHint = slot.qualityHint
                            }
                        }
                    }

                    // Nếu đang chờ Xác thực chủ động (Active Liveness), chỉ cho phép ghi cảnh báo Giả mạo, chưa ghi ĐÃ KHỚP
                    val eligibleKeys = if (activeBlocked) {
                        candidateLogByKey.keys.filter { it.startsWith("SPOOF:") }.toSet()
                    } else {
                        candidateLogByKey.keys
                    }
                    val newlyTriggeredKeys = historyThrottle.onMatchedKeys(eligibleKeys, nowWallMs)
                    for (key in newlyTriggeredKeys) {
                        candidateLogByKey[key]?.let { newLogs.add(it) }
                    }

                    if (settings.feedbackEnabled && newLogs.isNotEmpty()) {
                        if (newLogs.any { it.isSpoof }) {
                            feedbackManager.playSpoofAlert()
                        } else if (newLogs.any { it.isMatch }) {
                            feedbackManager.playMatchSuccess()
                        }
                    }

                    // Loại bỏ các track cũ không còn xuất hiện sau 3 frame
                    tracks.removeAll { it.missedFrames >= 3 }
                }
            }

            val uiDetectResult = result.copy(bgrMat = null, firstFaceRow = null, faceRows = emptyList())
            evalLogger.logFrame(
                session = evalSession,
                detectResult = uiDetectResult,
                embedMs = frameEmbedMs,
                matchResult = primaryMatch,
            )

            updateFps(nowElapsedMs)
            val opticsSummary = if (uiDetectResult.frameWidth > 0 && uiDetectResult.frameHeight > 0) {
                CameraOpticsCalculator.computeSummary(
                    baseHorizontalFovDeg = baseHorizontalFovDeg,
                    frameWidth = uiDetectResult.frameWidth,
                    frameHeight = uiDetectResult.frameHeight,
                    zoomRatio = currentZoomRatio,
                    minFaceWidthPx = settings.minFaceWidthPx,
                    yunetMaxInputSide = appliedMaxInputSide,
                    primaryFaceWidthPx = uiDetectResult.faces.firstOrNull()?.width,
                    isDigitalCrop = isDigitalCropZoom,
                )
            } else {
                null
            }
            val effectiveZoneLabel = if (settings.autoAdaptiveDistance) {
                distanceZoneLabel.ifBlank { "AUTO" }
            } else {
                "MANUAL"
            }

            runtimeCsvLogger.maybeLog(
                nowElapsedMs = nowElapsedMs,
                fps = liveFps,
                detectResult = uiDetectResult,
                yunetInputSide = appliedMaxInputSide,
                spoofResult = primarySpoof,
                livenessEnabled = effectiveLivenessEnabled,
                livenessThreshold = effectiveSpoofRealThreshold,
                embedMs = lastEmbedMs,
                backendLabel = embedder.activeBackendDisplay,
                matchResult = primaryMatch,
                qualityBadge = primaryQualityBadge,
                tempC = thermal.batteryTempC,
                thermalDisplayLabel = thermal.displayLabel,
                gallerySize = gallery.size,
                thresholdT = matchConfig.thresholdT,
                marginM = matchConfig.marginM,
                zoomRatio = currentZoomRatio,
                autoDistanceEnabled = settings.autoAdaptiveDistance,
                distanceZone = effectiveZoneLabel,
                optics = opticsSummary,
            )

            metricsLogger.maybeLog(
                nowElapsedMs = nowElapsedMs,
                fps = liveFps,
                detectResult = uiDetectResult,
                spoofResult = primarySpoof,
                livenessEnabled = effectiveLivenessEnabled,
                embedMs = lastEmbedMs,
                backendLabel = embedder.activeBackendDisplay,
                matchResult = primaryMatch,
                qualityBadge = primaryQualityBadge,
                tempC = thermal.batteryTempC,
                thermalDisplayLabel = thermal.displayLabel,
                gallerySize = gallery.size,
                thresholdT = matchConfig.thresholdT,
                zoomRatio = currentZoomRatio,
                distanceZone = effectiveZoneLabel,
                optics = opticsSummary,
            )

            return PipelineFrameOutput(
                detectResult = uiDetectResult,
                labeledFaces = labeledFaces,
                primaryMatch = primaryMatch,
                primarySpoof = primarySpoof,
                primaryQualityBadge = primaryQualityBadge,
                primaryQualityHint = primaryQualityHint,
                lastEmbedding = lastPrimaryEmbedding,
                lastEmbedMs = lastEmbedMs,
                fps = liveFps,
                batteryTempC = thermal.batteryTempC,
                thermalDisplayLabel = thermal.displayLabel,
                activeBackendLabel = embedder.activeBackendDisplay,
                minFrameIntervalMs = thermal.minFrameIntervalMs,
                isEnrollActive = false,
                enrollUiState = null,
                newHistoryLogs = newLogs,
            )
        } catch (e: Exception) {
            Log.e("FacePipeline", "[$mode] processBgrFrame failed", e)
            return null
        } finally {
            detectResult?.releaseRows()
        }
    }

    private fun handleEnrollmentFrame(
        bgrMat: Mat,
        result: DetectResult,
        effectiveLivenessEnabled: Boolean,
        thermal: ThermalProfile,
        nowElapsedMs: Long,
    ): PipelineFrameOutput {
        val targetSlot = enrollController.currentSlot()
        val manualNow = manualCaptureRequested.getAndSet(false)
        val hasSingleFace = result.faces.size == 1 && result.bgrMat != null && result.firstFaceRow != null
        var latestSpoof: SpoofResult? = null
        var completedSamples: List<FloatArray>? = null
        var completedAvatar: ByteArray? = null

        if (manualNow && hasSingleFace) {
            val livenessOk = if (effectiveLivenessEnabled) {
                val liveSpoof = enrollSpoofSmoother.push(spoofDetector.predict(bgrMat, result.faces[0]))
                latestSpoof = liveSpoof
                if (!liveSpoof.isReal) {
                    lastEnrollUiState = lastEnrollUiState.copy(
                        statusMessage = "${liveSpoof.warningText} — không thể lưu mẫu",
                        statusLevel = EnrollStatusLevel.WARNING,
                    )
                }
                liveSpoof.isReal
            } else {
                true
            }
            if (livenessOk) {
                val emb = embedder.extract(bgrMat, result.firstFaceRow)
                if (emb.embedding.isNotEmpty()) {
                    lastPrimaryEmbedding = emb.embedding
                    lastEmbedMs = emb.embedMs
                    captureAvatarIfNeeded(bgrMat, result.faces[0], targetSlot)
                    when (val committed = enrollController.tryCommitSample(emb.embedding, nowElapsedMs, enforceDiversity = false)) {
                        is EnrollFrameOutcome.Completed -> {
                            lastEnrollUiState = committed.uiState
                            completedSamples = committed.samples
                            completedAvatar = pendingEnrollAvatar
                            pendingEnrollAvatar = null
                        }
                        is EnrollFrameOutcome.InProgress -> lastEnrollUiState = committed.uiState
                        is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> lastEnrollUiState = committed.uiState
                    }
                }
            }
        } else {
            val qResult = qualityEvaluator.evaluate(
                bgrMat = bgrMat,
                detectResult = result,
                targetSlot = targetSlot,
                baselinePose = enrollController.baselinePose(),
                isRealCheck = if (effectiveLivenessEnabled) { mat, face ->
                    val liveSpoof = enrollSpoofSmoother.push(spoofDetector.predict(mat, face))
                    latestSpoof = liveSpoof
                    liveSpoof.isReal
                } else {
                    null
                },
            )
            when (val outcome = enrollController.onQualityEvaluated(qResult, nowElapsedMs)) {
                is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> {
                    if (hasSingleFace) {
                        val emb = embedder.extract(bgrMat, result.firstFaceRow)
                        if (emb.embedding.isNotEmpty()) {
                            lastPrimaryEmbedding = emb.embedding
                            lastEmbedMs = emb.embedMs
                            captureAvatarIfNeeded(bgrMat, result.faces[0], targetSlot)
                            when (val committed = enrollController.tryCommitSample(emb.embedding, nowElapsedMs)) {
                                is EnrollFrameOutcome.Completed -> {
                                    lastEnrollUiState = committed.uiState
                                    completedSamples = committed.samples
                                    completedAvatar = pendingEnrollAvatar
                                    pendingEnrollAvatar = null
                                }
                                is EnrollFrameOutcome.InProgress -> lastEnrollUiState = committed.uiState
                                is EnrollFrameOutcome.NeedEmbeddingForAutoCapture -> lastEnrollUiState = committed.uiState
                            }
                        }
                    } else {
                        lastEnrollUiState = outcome.uiState
                    }
                }
                is EnrollFrameOutcome.InProgress -> lastEnrollUiState = outcome.uiState
                is EnrollFrameOutcome.Completed -> {
                    lastEnrollUiState = outcome.uiState
                    completedSamples = outcome.samples
                    completedAvatar = pendingEnrollAvatar
                    pendingEnrollAvatar = null
                }
            }
        }

        val uiDetectResult = result.copy(bgrMat = null, firstFaceRow = null, faceRows = emptyList())
        return PipelineFrameOutput(
            detectResult = uiDetectResult,
            labeledFaces = emptyList(),
            primaryMatch = null,
            primarySpoof = latestSpoof,
            primaryQualityBadge = null,
            primaryQualityHint = null,
            lastEmbedding = lastPrimaryEmbedding,
            lastEmbedMs = lastEmbedMs,
            fps = liveFps,
            batteryTempC = thermal.batteryTempC,
            thermalDisplayLabel = thermal.displayLabel,
            activeBackendLabel = embedder.activeBackendDisplay,
            minFrameIntervalMs = thermal.minFrameIntervalMs,
            isEnrollActive = lastEnrollUiState.isActive,
            enrollUiState = lastEnrollUiState,
            completedEnrollSamples = completedSamples,
            completedEnrollAvatar = completedAvatar,
        )
    }

    private fun captureAvatarIfNeeded(bgrMat: Mat, face: FaceBox, slot: EnrollPoseSlot) {
        if (pendingEnrollAvatar == null || slot == EnrollPoseSlot.FRONTAL) {
            cropFaceThumbnailJpeg(bgrMat, face)?.let { pendingEnrollAvatar = it }
        }
    }

    /**
     * Ghép các khuôn mặt mới phát hiện vào các track hiện có theo cặp IoU cao nhất toàn cục
     * (greedy global best-IoU) để gán `trackId` ổn định và tránh tráo track khi 2 người đi ngang nhau.
     */
    private fun assignTracksByIoU(activeFaces: List<FaceBox>): List<FaceTrackSlot> {
        for (t in tracks) t.missedFrames++
        val assigned = arrayOfNulls<FaceTrackSlot>(activeFaces.size)
        val usedTracks = BooleanArray(tracks.size)

        // Tính tất cả cặp (faceIdx, trackIdx, iou) vượt ngưỡng 0.25 và ghép ưu tiên IoU cao nhất trước
        data class IoUPair(val faceIdx: Int, val trackIdx: Int, val iou: Float)
        val pairs = ArrayList<IoUPair>(activeFaces.size * max(1, tracks.size))
        for (fi in activeFaces.indices) {
            for (ti in tracks.indices) {
                val iou = computeFaceIoU(tracks[ti].lastBox, activeFaces[fi])
                if (iou > 0.25f) {
                    pairs.add(IoUPair(fi, ti, iou))
                }
            }
        }
        pairs.sortByDescending { it.iou }

        for (pair in pairs) {
            if (assigned[pair.faceIdx] != null || usedTracks[pair.trackIdx]) continue
            usedTracks[pair.trackIdx] = true
            val slot = tracks[pair.trackIdx]
            slot.missedFrames = 0
            assigned[pair.faceIdx] = slot
        }

        val result = ArrayList<FaceTrackSlot>(activeFaces.size)
        for (fi in activeFaces.indices) {
            val existing = assigned[fi]
            if (existing != null) {
                result.add(existing)
            } else {
                val created = FaceTrackSlot(trackId = nextTrackId++, lastBox = activeFaces[fi])
                tracks.add(created)
                result.add(created)
            }
        }
        return result
    }

    private fun updateFps(nowElapsedMs: Long) {
        frameTimestampsMs.addLast(nowElapsedMs)
        while (frameTimestampsMs.size > 2 && nowElapsedMs - frameTimestampsMs.first() > 1000L) {
            frameTimestampsMs.removeFirst()
        }
        if (frameTimestampsMs.size >= 2) {
            val spanMs = frameTimestampsMs.last() - frameTimestampsMs.first()
            if (spanMs > 0L) {
                liveFps = (frameTimestampsMs.size - 1) * 1000.0 / spanMs.toDouble()
            }
        }
    }

    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        feedbackManager.release()
        runtimeCsvLogger.close()
        evalLogger.close()
        qualityEvaluator.release()
        spoofDetector.release()
        detector.release()
        embedder.release()
    }

    companion object {
        private const val NO_FACE_IDLE_FRAMES = 5
        private const val IDLE_NO_FACE_INTERVAL_MS = 140L
        private const val ZOOM_SETTLE_FRAMES = 2
        private const val FAR_FACE_FUSION_WIDTH_PX = 72f
        private const val FAR_EMBED_FUSION_WINDOW = 4
        private const val LARGE_TRACK_FAST_YUNET_WIDTH_PX = 60f
        private const val STEADY_FACE_IOU_THRESHOLD = 0.65f
    }
}

internal const val FACE_IOU_RESET_THRESHOLD = 0.4f

internal fun computeFaceIoU(a: FaceBox, b: FaceBox): Float {
    val interLeft = max(a.x, b.x)
    val interTop = max(a.y, b.y)
    val interRight = min(a.x + a.width, b.x + b.width)
    val interBottom = min(a.y + a.height, b.y + b.height)
    val interW = (interRight - interLeft).coerceAtLeast(0f)
    val interH = (interBottom - interTop).coerceAtLeast(0f)
    val interArea = interW * interH
    val unionArea = (a.width * a.height) + (b.width * b.height) - interArea
    return if (unionArea > 0f) interArea / unionArea else 0f
}
