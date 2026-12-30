package com.example.facerecognition.enrollment

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import com.example.facerecognition.ai.DetectResult
import com.example.facerecognition.ai.FaceBox
import com.example.facerecognition.ai.FaceLandmarks
import com.example.facerecognition.ai.FaceMatcher

enum class EnrollPoseSlot(
    val label: String,
    val shortLabel: String,
    val instruction: String,
) {
    FRONTAL("Chính diện", "Thẳng", "Nhìn thẳng vào khung"),
    LEFT("Hơi nghiêng trái", "Trái", "Quay nhẹ sang trái"),
    RIGHT("Hơi nghiêng phải", "Phải", "Quay nhẹ sang phải"),
    UP("Hơi ngẩng lên", "Trên", "Ngẩng mặt nhẹ lên"),
    DOWN("Hơi cúi xuống", "Dưới", "Cúi mặt nhẹ xuống"),
}

enum class EnrollStatusLevel {
    IDLE,
    WARNING,
    GUIDING,
    READY,
    CAPTURED,
}

data class HeadPose(
    val yawRatio: Float,   // < 0: mũi lệch trái màn hình, > 0: mũi lệch phải màn hình
    val pitchRatio: Float, // giảm so với chính diện: ngẩng lên; tăng so với chính diện: cúi xuống
)

data class QualityConfig(
    val minScore: Float = 0.80f,
    val minFaceWidthPx: Float = 100f,
    val maxFaceWidthRatio: Float = 0.78f,
    val minBlurVariance: Double = 40.0,
    val minBrightness: Double = 40.0,
    val maxBrightness: Double = 220.0,
    val maxDuplicateCosine: Float = 0.97f,
    val requiredStableFrames: Int = 5,
    val postCaptureCooldownMs: Long = 500L,
    val poseTimeoutMs: Long = 10_000L,
)

data class QualityCheckResult(
    val isReadyForPose: Boolean,
    val message: String,
    val level: EnrollStatusLevel,
    val pose: HeadPose? = null,
    val blurVariance: Double = 0.0,
    val brightness: Double = 0.0,
    val score: Float = 0f,
)

data class EnrollmentUiState(
    val isActive: Boolean = false,
    val currentSlotIndex: Int = 0,
    val capturedSlots: Set<EnrollPoseSlot> = emptySet(),
    val capturedCount: Int = 0,
    val holdFrames: Int = 0,
    val requiredHoldFrames: Int = 5,
    val statusMessage: String = "Đưa khuôn mặt vào khung oval",
    val statusLevel: EnrollStatusLevel = EnrollStatusLevel.IDLE,
    val metricsText: String = "",
    val timedOut: Boolean = false,
    val captureFlashCount: Int = 0,
) {
    val totalSlots: Int get() = EnrollPoseSlot.entries.size
    val currentSlot: EnrollPoseSlot
        get() = EnrollPoseSlot.entries[currentSlotIndex.coerceIn(0, totalSlots - 1)]
}

/**
 * Ước lượng góc quay ngang (yaw) và cúi/ngẩng (pitch) tương đối từ 5 landmarks YuNet.
 * Không cần thêm mô hình AI.
 */
object HeadPoseEstimator {
    fun estimate(lm: FaceLandmarks): HeadPose {
        val eyeDist = max(1f, hypot(lm.leftEyeX - lm.rightEyeX, lm.leftEyeY - lm.rightEyeY))
        val eyeMidX = (lm.rightEyeX + lm.leftEyeX) * 0.5f
        val eyeMidY = (lm.rightEyeY + lm.leftEyeY) * 0.5f
        val mouthMidY = (lm.rightMouthY + lm.leftMouthY) * 0.5f
        val eyeToMouth = max(1f, mouthMidY - eyeMidY)

        val yawRatio = (lm.noseX - eyeMidX) / eyeDist
        val pitchRatio = (lm.noseY - eyeMidY) / eyeToMouth
        return HeadPose(yawRatio = yawRatio, pitchRatio = pitchRatio)
    }

    fun matchesSlot(
        pose: HeadPose,
        slot: EnrollPoseSlot,
        baselinePose: HeadPose? = null,
    ): Boolean = when (slot) {
        EnrollPoseSlot.FRONTAL -> abs(pose.yawRatio) <= 0.16f && pose.pitchRatio in 0.34f..0.72f
        EnrollPoseSlot.LEFT -> if (baselinePose != null) {
            (pose.yawRatio - baselinePose.yawRatio) <= -0.13f
        } else {
            pose.yawRatio <= -0.14f
        }
        EnrollPoseSlot.RIGHT -> if (baselinePose != null) {
            (pose.yawRatio - baselinePose.yawRatio) >= 0.13f
        } else {
            pose.yawRatio >= 0.14f
        }
        EnrollPoseSlot.UP -> if (baselinePose != null) {
            (pose.pitchRatio - baselinePose.pitchRatio) <= -0.05f
        } else {
            pose.pitchRatio <= 0.49f
        }
        EnrollPoseSlot.DOWN -> if (baselinePose != null) {
            (pose.pitchRatio - baselinePose.pitchRatio) >= 0.06f
        } else {
            pose.pitchRatio >= 0.62f
        }
    }

    fun isDiverseSample(
        candidateEmbedding: FloatArray,
        existingSamples: List<FloatArray>,
        maxCosine: Float = 0.96f,
    ): Boolean {
        if (existingSamples.isEmpty()) return true
        val normCandidate = FaceMatcher.l2Normalize(candidateEmbedding)
        for (prev in existingSamples) {
            val sim = FaceMatcher.cosineSimilarity(normCandidate, prev)
            if (sim > maxCosine) return false
        }
        return true
    }
}

/**
 * Bộ lọc chất lượng đầu vào (Quality Gate) cho luồng đăng ký khuôn mặt.
 * Tái sử dụng Mat xám và Laplacian để tránh cấp phát rác trên mỗi frame.
 */
class EnrollmentQualityEvaluator(
    private val config: QualityConfig = QualityConfig(),
) {
    private val lock = Any()
    private var isReleased = false
    private val grayMat = Mat()
    private val laplacianMat = Mat()
    private val meanMat = MatOfDouble()
    private val stdDevMat = MatOfDouble()

    /**
     * @param isRealCheck hook tùy chọn để lồng ghép Anti-Spoofing (ví dụ MiniFASNetV2 sau này).
     * Trả về false nếu phát hiện giả mạo.
     */
    fun evaluate(
        bgrMat: Mat,
        detectResult: DetectResult,
        targetSlot: EnrollPoseSlot,
        baselinePose: HeadPose? = null,
        isRealCheck: ((Mat, FaceBox) -> Boolean)? = null,
    ): QualityCheckResult = synchronized(lock) {
        if (isReleased) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Đưa khuôn mặt vào khung oval",
                level = EnrollStatusLevel.IDLE,
            )
        }
        val faces = detectResult.faces
        if (faces.isEmpty()) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Đưa khuôn mặt vào khung oval",
                level = EnrollStatusLevel.IDLE,
            )
        }
        if (faces.size != 1) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Chỉ để 1 người trong khung hình",
                level = EnrollStatusLevel.WARNING,
            )
        }

        val face = faces[0]
        if (face.score < config.minScore) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Giữ rõ mặt trước khung hình",
                level = EnrollStatusLevel.WARNING,
                score = face.score,
            )
        }

        val minFrameDim = min(detectResult.frameWidth, detectResult.frameHeight).toFloat()
        val effectiveMinWidth = if (minFrameDim >= 400f) {
            config.minFaceWidthPx
        } else {
            min(config.minFaceWidthPx, minFrameDim * 0.22f)
        }
        val effectiveMaxWidth = minFrameDim * config.maxFaceWidthRatio

        if (face.width < effectiveMinWidth) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Lại gần hơn một chút",
                level = EnrollStatusLevel.WARNING,
                score = face.score,
            )
        }
        if (face.width > effectiveMaxWidth) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Lùi ra xa một chút",
                level = EnrollStatusLevel.WARNING,
                score = face.score,
            )
        }

        // Tính độ sáng (mean intensity) và độ nét (Laplacian variance) trên vùng crop mặt
        val x0 = face.x.toInt().coerceIn(0, (bgrMat.cols() - 1).coerceAtLeast(0))
        val y0 = face.y.toInt().coerceIn(0, (bgrMat.rows() - 1).coerceAtLeast(0))
        val x1 = (face.x + face.width).toInt().coerceIn(x0 + 1, bgrMat.cols())
        val y1 = (face.y + face.height).toInt().coerceIn(y0 + 1, bgrMat.rows())
        val roiW = x1 - x0
        val roiH = y1 - y0

        var brightness = 128.0
        var blurVar = 100.0
        if (roiW >= 16 && roiH >= 16) {
            val crop = bgrMat.submat(Rect(x0, y0, roiW, roiH))
            try {
                Imgproc.cvtColor(crop, grayMat, Imgproc.COLOR_BGR2GRAY)
                brightness = Core.mean(grayMat).`val`[0]

                Imgproc.Laplacian(grayMat, laplacianMat, CvType.CV_64F)
                Core.meanStdDev(laplacianMat, meanMat, stdDevMat)
                val std = stdDevMat.toArray().firstOrNull() ?: 0.0
                blurVar = std * std
            } finally {
                crop.release()
            }
        }

        if (brightness < config.minBrightness) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Thiếu sáng — tìm nơi sáng hơn",
                level = EnrollStatusLevel.WARNING,
                blurVariance = blurVar,
                brightness = brightness,
                score = face.score,
            )
        }
        if (brightness > config.maxBrightness) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Quá sáng / ngược đèn",
                level = EnrollStatusLevel.WARNING,
                blurVariance = blurVar,
                brightness = brightness,
                score = face.score,
            )
        }
        if (blurVar < config.minBlurVariance) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Ảnh bị mờ — giữ yên",
                level = EnrollStatusLevel.WARNING,
                blurVariance = blurVar,
                brightness = brightness,
                score = face.score,
            )
        }

        // Hook Anti-Spoofing tùy chọn (nếu tích hợp MiniFASNetV2 sau này)
        if (isRealCheck != null && !isRealCheck(bgrMat, face)) {
            return QualityCheckResult(
                isReadyForPose = false,
                message = "Không hợp lệ — vui lòng dùng mặt thật",
                level = EnrollStatusLevel.WARNING,
                blurVariance = blurVar,
                brightness = brightness,
                score = face.score,
            )
        }

        val lm = face.landmarks
        val pose = lm?.let { HeadPoseEstimator.estimate(it) }
        val poseMatches = pose == null || HeadPoseEstimator.matchesSlot(pose, targetSlot, baselinePose)

        return if (poseMatches) {
            QualityCheckResult(
                isReadyForPose = true,
                message = "Giữ yên...",
                level = EnrollStatusLevel.READY,
                pose = pose,
                blurVariance = blurVar,
                brightness = brightness,
                score = face.score,
            )
        } else {
            QualityCheckResult(
                isReadyForPose = false,
                message = targetSlot.instruction,
                level = EnrollStatusLevel.GUIDING,
                pose = pose,
                blurVariance = blurVar,
                brightness = brightness,
                score = face.score,
            )
        }
    }

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        grayMat.release()
        laplacianMat.release()
        meanMat.release()
        stdDevMat.release()
    }
}

sealed interface EnrollFrameOutcome {
    data class InProgress(val uiState: EnrollmentUiState) : EnrollFrameOutcome
    data class NeedEmbeddingForAutoCapture(val uiState: EnrollmentUiState) : EnrollFrameOutcome
    data class Completed(val samples: List<FloatArray>, val uiState: EnrollmentUiState) : EnrollFrameOutcome
}

/**
 * Máy trạng thái điều phối phiên đăng ký 5 góc tự động bắt khung + chống trùng lặp + timeout dự phòng.
 * Toàn bộ hàm được gọi tuần tự từ vòng phân tích (hoặc khóa synchronized khi bấm nút UI).
 */
class EnrollmentSessionController(
    val config: QualityConfig = QualityConfig(),
) {
    private val lock = Any()
    private val capturedSamples = ArrayList<FloatArray>(EnrollPoseSlot.entries.size)
    private val capturedSlots = LinkedHashSet<EnrollPoseSlot>()

    private var isActive = false
    private var currentSlotIndex = 0
    private var holdFrames = 0
    private var slotStartElapsedMs = 0L
    private var lastCaptureElapsedMs = 0L
    private var captureFlashCount = 0
    private var baselinePose: HeadPose? = null
    private var lastSeenPose: HeadPose? = null
    private var lastStatusMessage = "Đưa khuôn mặt vào khung oval"
    private var lastStatusLevel = EnrollStatusLevel.IDLE
    private var lastMetricsText = ""

    fun isSessionActive(): Boolean = synchronized(lock) { isActive }

    fun baselinePose(): HeadPose? = synchronized(lock) { baselinePose }

    fun start(nowElapsedMs: Long): EnrollmentUiState = synchronized(lock) {
        capturedSamples.clear()
        capturedSlots.clear()
        isActive = true
        currentSlotIndex = 0
        holdFrames = 0
        slotStartElapsedMs = nowElapsedMs
        lastCaptureElapsedMs = 0L
        baselinePose = null
        lastSeenPose = null
        lastStatusMessage = EnrollPoseSlot.entries[0].instruction
        lastStatusLevel = EnrollStatusLevel.GUIDING
        lastMetricsText = ""
        buildUiState(nowElapsedMs)
    }

    fun cancel(): EnrollmentUiState = synchronized(lock) {
        capturedSamples.clear()
        capturedSlots.clear()
        isActive = false
        currentSlotIndex = 0
        holdFrames = 0
        slotStartElapsedMs = 0L
        baselinePose = null
        lastSeenPose = null
        lastStatusMessage = ""
        lastStatusLevel = EnrollStatusLevel.IDLE
        lastMetricsText = ""
        buildUiState(0L)
    }

    fun currentSlot(): EnrollPoseSlot = synchronized(lock) {
        EnrollPoseSlot.entries[currentSlotIndex.coerceIn(0, EnrollPoseSlot.entries.size - 1)]
    }

    fun onQualityEvaluated(check: QualityCheckResult, nowElapsedMs: Long): EnrollFrameOutcome =
        synchronized(lock) {
            if (!isActive) return EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))

            if (check.pose != null) {
                lastSeenPose = check.pose
            }
            lastMetricsText = buildMetricsText(check)

            // Nghỉ ngắn sau khi vừa chụp xong 1 góc để tránh chụp đúp cùng 1 khung hình
            if (lastCaptureElapsedMs != 0L && (nowElapsedMs - lastCaptureElapsedMs) < config.postCaptureCooldownMs) {
                holdFrames = 0
                return EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))
            }

            if (check.isReadyForPose) {
                holdFrames = (holdFrames + 1).coerceAtMost(config.requiredStableFrames)
                lastStatusMessage = if (holdFrames >= config.requiredStableFrames) {
                    "Đang chụp..."
                } else {
                    "Giữ yên... ($holdFrames/${config.requiredStableFrames})"
                }
                lastStatusLevel = EnrollStatusLevel.READY

                if (holdFrames >= config.requiredStableFrames) {
                    return EnrollFrameOutcome.NeedEmbeddingForAutoCapture(buildUiState(nowElapsedMs))
                }
            } else {
                holdFrames = 0
                lastStatusMessage = check.message
                lastStatusLevel = check.level
            }

            return EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))
        }

    fun tryCommitSample(
        embedding: FloatArray,
        nowElapsedMs: Long,
        enforceDiversity: Boolean = true,
    ): EnrollFrameOutcome = synchronized(lock) {
        if (!isActive) return EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))

        val normalized = FaceMatcher.l2Normalize(embedding)
        if (enforceDiversity && !HeadPoseEstimator.isDiverseSample(normalized, capturedSamples, config.maxDuplicateCosine)) {
            holdFrames = 0
            lastStatusMessage = "Mẫu quá giống trước đó — đổi nhẹ góc mặt"
            lastStatusLevel = EnrollStatusLevel.WARNING
            return EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))
        }

        val slot = EnrollPoseSlot.entries[currentSlotIndex.coerceIn(0, EnrollPoseSlot.entries.size - 1)]
        if (slot == EnrollPoseSlot.FRONTAL && lastSeenPose != null) {
            // Lưu tư thế chính diện thực tế của người dùng làm mốc chuẩn cho trái/phải/trên/dưới
            baselinePose = lastSeenPose
        }
        capturedSamples.add(normalized)
        capturedSlots.add(slot)
        captureFlashCount++
        holdFrames = 0
        lastCaptureElapsedMs = nowElapsedMs
        lastStatusMessage = "Đã lưu: ${slot.shortLabel}!"
        lastStatusLevel = EnrollStatusLevel.CAPTURED

        return advanceOrFinish(nowElapsedMs)
    }

    fun skipCurrentSlot(nowElapsedMs: Long): EnrollFrameOutcome = synchronized(lock) {
        if (!isActive) return EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))
        holdFrames = 0
        lastCaptureElapsedMs = nowElapsedMs
        val skipped = EnrollPoseSlot.entries[currentSlotIndex]
        lastStatusMessage = "Đã bỏ qua: ${skipped.shortLabel}"
        lastStatusLevel = EnrollStatusLevel.GUIDING
        return advanceOrFinish(nowElapsedMs)
    }

    private fun advanceOrFinish(nowElapsedMs: Long): EnrollFrameOutcome {
        val nextIndex = currentSlotIndex + 1
        return if (nextIndex >= EnrollPoseSlot.entries.size) {
            if (capturedSamples.isNotEmpty()) {
                val samplesCopy = capturedSamples.map { it.copyOf() }
                isActive = false
                EnrollFrameOutcome.Completed(samplesCopy, buildUiState(nowElapsedMs))
            } else {
                // Nếu bỏ qua cả 5 slot mà chưa có mẫu nào thì quay lại slot đầu
                currentSlotIndex = 0
                slotStartElapsedMs = nowElapsedMs
                lastStatusMessage = "Cần ít nhất 1 mẫu — ${EnrollPoseSlot.entries[0].instruction}"
                lastStatusLevel = EnrollStatusLevel.WARNING
                EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))
            }
        } else {
            currentSlotIndex = nextIndex
            slotStartElapsedMs = nowElapsedMs
            EnrollFrameOutcome.InProgress(buildUiState(nowElapsedMs))
        }
    }

    private fun buildMetricsText(check: QualityCheckResult): String {
        val poseStr = check.pose?.let { p ->
            val base = baselinePose
            if (base != null) {
                val dy = p.yawRatio - base.yawRatio
                val dp = p.pitchRatio - base.pitchRatio
                String.format(Locale.US, "Δyaw=%+.2f Δpitch=%+.2f", dy, dp)
            } else {
                String.format(Locale.US, "yaw=%+.2f pitch=%.2f", p.yawRatio, p.pitchRatio)
            }
        } ?: "yaw=N/A"
        return String.format(
            Locale.US,
            "%s | nét=%.0f | sáng=%.0f | score=%.2f",
            poseStr,
            check.blurVariance,
            check.brightness,
            check.score,
        )
    }

    private fun buildUiState(nowElapsedMs: Long): EnrollmentUiState {
        val timedOut = isActive &&
            slotStartElapsedMs > 0L &&
            (nowElapsedMs - slotStartElapsedMs) >= config.poseTimeoutMs
        return EnrollmentUiState(
            isActive = isActive,
            currentSlotIndex = currentSlotIndex,
            capturedSlots = capturedSlots.toSet(),
            capturedCount = capturedSamples.size,
            holdFrames = holdFrames,
            requiredHoldFrames = config.requiredStableFrames,
            statusMessage = lastStatusMessage,
            statusLevel = lastStatusLevel,
            metricsText = lastMetricsText,
            timedOut = timedOut,
            captureFlashCount = captureFlashCount,
        )
    }
}
