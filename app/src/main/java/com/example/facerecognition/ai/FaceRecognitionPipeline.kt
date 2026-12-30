package com.example.facerecognition.ai

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.opencv.core.Mat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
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
import com.example.facerecognition.telemetry.EvalLogger
import com.example.facerecognition.telemetry.EvalSession
import com.example.facerecognition.telemetry.FeedbackManager
import com.example.facerecognition.telemetry.MetricsConsoleLogger
import com.example.facerecognition.telemetry.RecognitionLogThrottle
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
 * YuNet (tối đa 3 mặt) -> MatchQualityGate -> MiniFASNetV2+V1SE (cache 2-3 frame) ->
 * SFace (ORT-XNNPACK / ORT-NNAPI-FP16) -> FaceMatcher + MatchTemporalSmoother ->
 * Guided 5-Pose Enrollment + Avatar thumbnail + Eval CSV + MetricsConsoleLogger + History Log.
 */
class FaceRecognitionPipeline(
    context: Context,
    private val mode: String,
    initialUseGpu: Boolean = false,
    initialUseInt8: Boolean = false,
    initialMaxInputSide: Int = AppSettings.FAR_DETECT_SIDE,
) {
    private class FaceTrackSlot(
        var lastBox: FaceBox,
        val spoofSmoother: SpoofTemporalSmoother = SpoofTemporalSmoother(windowSize = 3, spoofVotesRequired = 2),
        val matchSmoother: MatchTemporalSmoother = MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2),
        var cachedSpoof: SpoofResult? = null,
        var cachedMatch: MatchResult? = null,
        var cachedEmbedding: FloatArray? = null,
        var lastMatchedGallery: List<GalleryTemplate>? = null,
        var lastAppliedConfig: MatchConfig? = null,
        var framesSinceLastEmbed: Int = Int.MAX_VALUE,
        var framesSinceLastSpoof: Int = Int.MAX_VALUE,
        var consecutiveLowQuality: Int = 0,
        var missedFrames: Int = 0,
        var qualityBadge: String? = null,
        var qualityHint: String? = null,
    )

    private val detector = YuNetLiveDetector(context, maxInputSide = initialMaxInputSide)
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
    private val feedbackManager = FeedbackManager(context)
    private val thermalGovernor = ThermalGovernor(context)
    private val evalLogger = EvalLogger(context)
    private val metricsLogger = MetricsConsoleLogger(mode = mode)
    private val historyThrottle = RecognitionLogThrottle(cooldownMs = 3_000L)

    private val tracks = ArrayList<FaceTrackSlot>(4)
    private val frameTimestampsMs = ArrayDeque<Long>()
    private val manualCaptureRequested = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)

    @Volatile
    private var appliedUseGpu = initialUseGpu

    @Volatile
    private var appliedUseInt8 = initialUseInt8

    @Volatile
    private var appliedMaxInputSide = initialMaxInputSide

    private var consecutiveNoFaceFrames = 0
    private var lastProcessedElapsedMs = 0L
    private var liveFps = 0.0
    private var lastEmbedMs = 0.0
    private var lastPrimaryEmbedding: FloatArray? = null
    private var pendingEnrollAvatar: ByteArray? = null
    private var lastEnrollUiState = EnrollmentUiState()

    val evalLogFileName: String
        get() = evalLogger.file.name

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

    fun resetTracking() {
        synchronized(tracks) {
            tracks.clear()
        }
        enrollSpoofSmoother.reset()
        activeLiveness.onNoFace()
        historyThrottle.reset()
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
    ): PipelineFrameOutput? {
        if (isReleased.get()) return null

        // Cập nhật độ phân giải YuNet (320px Mượt <-> 416px Tầm xa) tức thì
        val wantInputSide = settings.yunetMaxInputSide
        if (wantInputSide != appliedMaxInputSide) {
            appliedMaxInputSide = wantInputSide
            detector.setMaxInputSide(wantInputSide)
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

        val thermal = thermalGovernor.current(nowElapsedMs)
        val matchConfig = settings.toMatchConfig()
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

            // 2. Nhánh Nhận diện đa khuôn mặt (tối đa settings.maxRecognizedFaces = 1..3 mặt)
            val maxFaces = settings.maxRecognizedFaces.coerceIn(1, 3)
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
                    val activeSlots = assignTracksByIoU(faces.take(maxFaces))
                    val candidateLogByKey = LinkedHashMap<String, RecognitionLogEntity>()

                    for (idx in faces.indices) {
                        val face = faces[idx]
                        if (idx >= maxFaces || idx >= result.faceRows.size) {
                            labeledFaces.add(FaceOverlayItem(face = face, label = null, isMatch = null, isSpoof = false))
                            continue
                        }

                        val slot = activeSlots[idx]
                        val faceRow = result.faceRows[idx]
                        val qVerdict = MatchQualityGate.evaluate(
                            faceWidth = face.width,
                            faceScore = face.score,
                            frameWidth = result.frameWidth,
                            frameHeight = result.frameHeight,
                            minFaceWidthPx = settings.minFaceWidthPx,
                        )

                        if (!qVerdict.isAcceptable) {
                            slot.consecutiveLowQuality++
                            if (slot.consecutiveLowQuality >= 3) {
                                slot.spoofSmoother.reset()
                                slot.matchSmoother.reset()
                                slot.cachedSpoof = null
                                slot.cachedMatch = null
                                slot.cachedEmbedding = null
                                slot.qualityBadge = qVerdict.badge
                                slot.qualityHint = qVerdict.hint
                                slot.framesSinceLastEmbed = Int.MAX_VALUE
                                slot.framesSinceLastSpoof = Int.MAX_VALUE
                                if (idx == 0) {
                                    lastPrimaryEmbedding = null
                                    lastEmbedMs = 0.0
                                }
                            }
                        } else {
                            slot.consecutiveLowQuality = 0
                            slot.qualityBadge = null
                            slot.qualityHint = null

                            val faceShifted = computeFaceIoU(slot.lastBox, face) < FACE_IOU_RESET_THRESHOLD
                            slot.lastBox = face

                            val smoothedSpoof = if (effectiveLivenessEnabled) {
                                val prevSpoof = slot.cachedSpoof
                                val spoofInterval = if (thermal.label == "COOL") 2 else 3
                                val shouldRunSpoof = prevSpoof == null ||
                                    !prevSpoof.isReal ||
                                    faceShifted ||
                                    slot.framesSinceLastSpoof >= spoofInterval
                                if (shouldRunSpoof) {
                                    slot.framesSinceLastSpoof = 1
                                    slot.spoofSmoother.push(spoofDetector.predict(bgrMat, face))
                                        .also { slot.cachedSpoof = it }
                                } else {
                                    slot.framesSinceLastSpoof++
                                    prevSpoof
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
                                val configChanged = slot.lastAppliedConfig != matchConfig
                                val needConfirm = slot.matchSmoother.needsConfirmation(slot.cachedMatch)
                                // Với khuôn mặt phụ (idx > 0), giãn nhẹ nhịp SFace để giữ FPS mượt
                                val embedInterval = if (idx == 0) thermal.embedIntervalFrames else max(thermal.embedIntervalFrames, 8)
                                val shouldRunEmbed = slot.cachedMatch == null ||
                                    prevEmbedding == null ||
                                    faceShifted ||
                                    needConfirm ||
                                    slot.framesSinceLastEmbed >= embedInterval

                                if (shouldRunEmbed) {
                                    val emb = embedder.extract(bgrMat, faceRow)
                                    if (emb.embedding.isNotEmpty()) {
                                        slot.cachedEmbedding = emb.embedding
                                        if (idx == 0) {
                                            lastPrimaryEmbedding = emb.embedding
                                            lastEmbedMs = emb.embedMs
                                        }
                                        val rawMatch = FaceMatcher.match(emb.embedding, gallery, matchConfig)
                                        if (configChanged) slot.matchSmoother.reset()
                                        slot.cachedMatch = slot.matchSmoother.push(rawMatch)
                                        slot.lastMatchedGallery = gallery
                                        slot.lastAppliedConfig = matchConfig
                                        frameEmbedMs += emb.embedMs
                                        slot.framesSinceLastEmbed = 1
                                    }
                                } else {
                                    slot.framesSinceLastEmbed++
                                    if (gallery !== slot.lastMatchedGallery || configChanged) {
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
                        val isSlotSpoof = slotSpoof != null && !slotSpoof.isReal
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
                        } else if (slotMatch != null && slotMatch.isMatch && slotMatch.top1Id != null) {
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
                            if (activeBlocked && !isSlotSpoof) {
                                primaryMatch = null
                                primarySpoof = slotSpoof
                                primaryQualityBadge = activeStatus.badge
                                primaryQualityHint = activeStatus.hint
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
     * Ghép các khuôn mặt mới phát hiện vào các track hiện có theo IoU cao nhất
     * để mỗi người trong khung hình có bộ lọc temporal riêng (tối đa 3 người cùng lúc).
     */
    private fun assignTracksByIoU(activeFaces: List<FaceBox>): List<FaceTrackSlot> {
        for (t in tracks) t.missedFrames++
        val usedTracks = BooleanArray(tracks.size)
        val assigned = ArrayList<FaceTrackSlot>(activeFaces.size)

        for (face in activeFaces) {
            var bestIdx = -1
            var bestIoU = 0.25f
            for (ti in tracks.indices) {
                if (usedTracks[ti]) continue
                val iou = computeFaceIoU(tracks[ti].lastBox, face)
                if (iou > bestIoU) {
                    bestIoU = iou
                    bestIdx = ti
                }
            }
            if (bestIdx >= 0) {
                usedTracks[bestIdx] = true
                val slot = tracks[bestIdx]
                slot.missedFrames = 0
                assigned.add(slot)
            } else {
                val created = FaceTrackSlot(lastBox = face)
                tracks.add(created)
                assigned.add(created)
            }
        }
        return assigned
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
        evalLogger.close()
        qualityEvaluator.release()
        spoofDetector.release()
        detector.release()
        embedder.release()
    }

    companion object {
        private const val NO_FACE_IDLE_FRAMES = 5
        private const val IDLE_NO_FACE_INTERVAL_MS = 140L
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
