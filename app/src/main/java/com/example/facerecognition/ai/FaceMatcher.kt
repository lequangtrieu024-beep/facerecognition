package com.example.facerecognition.ai

import kotlin.math.sqrt

data class GalleryTemplate(
    val id: Long,
    val name: String,
    val embedding: FloatArray, // vector đại diện (tương thích ngược)
    val templates: List<FloatArray> = listOf(embedding) // danh sách các vector góc mặt đã chuẩn hóa L2
)

data class MatchConfig(
    val thresholdT: Float = 0.363f, // Điểm khởi đầu tham khảo của OpenCV FaceRecognizerSF (sẽ hiệu chỉnh ở Ngày 10–11)
    val marginM: Float = 0.05f,     // Chỉ áp dụng khi gallery.size >= 2
    val useMargin: Boolean = true
)

data class MatchResult(
    val isMatch: Boolean,
    val displayName: String,     // Tên người khớp hoặc "Unknown"
    val top1Id: Long?,
    val top1Name: String?,
    val top1Score: Float,        // cosine similarity trong [-1, 1]
    val top2Score: Float?,       // null nếu gallery < 2 người
    val margin: Float?,          // top1 - top2 (null nếu gallery < 2 người)
    val matchMs: Double,
    val thresholdT: Float,
    val marginM: Float
)

object FaceMatcher {

    /**
     * Tự động điều chỉnh ngưỡng khớp đầu vào T theo mức Zoom (Gần / Trung / Xa):
     * - 1.0x (Gần < 1m): giữ chuẩn `baseT` (0.600)
     * - 1.5x (Trung 1-2m): nới nhẹ `baseT - 0.02` (0.580)
     * - >= 1.75x (Xa >= 2m, 2.0x-3.0x): nới nhẹ `baseT - 0.05` (0.550)
     * (Ở vùng nới < 0.60, MatchTemporalSmoother tự siết lên 3/3 frame liên tiếp để chặn người lạ.)
     */
    fun effectiveThresholdForZoom(
        baseThresholdT: Float,
        zoomRatio: Float,
    ): Float = when {
        zoomRatio >= 1.75f -> (baseThresholdT - 0.05f).coerceAtLeast(0.52f)
        zoomRatio >= 1.25f -> (baseThresholdT - 0.02f).coerceAtLeast(0.54f)
        else -> baseThresholdT
    }

    /**
     * Chuẩn hóa L2: e = v / ||v||_2
     */
    fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return vec.copyOf()
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }

    /**
     * Tổng hợp nhiều vector embedding liên tiếp của cùng 1 khuôn mặt ở xa (Temporal Embedding Fusion):
     * cộng trung bình các vector đã chuẩn hóa L2 rồi chuẩn hóa L2 lại để khử nhiễu từng frame (~1/sqrt(N)),
     * giúp tăng điểm cosine cho người thật ở xa mà vẫn giữ người lạ ở mức thấp an toàn.
     */
    fun fuseEmbeddings(embeddings: Collection<FloatArray>): FloatArray {
        val valid = embeddings.filter { it.isNotEmpty() }
        if (valid.isEmpty()) return FloatArray(0)
        if (valid.size == 1) return l2Normalize(valid[0])
        val dim = valid[0].size
        val sum = FloatArray(dim)
        for (vec in valid) {
            if (vec.size != dim) continue
            val norm = l2Normalize(vec)
            for (i in 0 until dim) {
                sum[i] += norm[i]
            }
        }
        return l2Normalize(sum)
    }

    /**
     * Cosine similarity giữa 2 vector.
     * Nếu đã chuẩn hóa L2, giá trị nằm trong [-1, 1].
     */
    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "Vector size mismatch: ${a.size} vs ${b.size}" }
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-12) (dot / denom).toFloat() else 0f
    }

    /**
     * So khớp embedding truy vấn với toàn bộ danh bạ gallery.
     * Quy tắc: Khớp khi top1 >= T VÀ (nếu gallery >= 2 và useMargin thì margin >= M).
     */
    fun match(
        queryEmbedding: FloatArray,
        gallery: List<GalleryTemplate>,
        config: MatchConfig = MatchConfig()
    ): MatchResult {
        val startNs = System.nanoTime()

        if (gallery.isEmpty()) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            return MatchResult(
                isMatch = false,
                displayName = "Unknown",
                top1Id = null,
                top1Name = null,
                top1Score = 0f,
                top2Score = null,
                margin = null,
                matchMs = elapsedMs,
                thresholdT = config.thresholdT,
                marginM = config.marginM
            )
        }

        val q = l2Normalize(queryEmbedding)
        val scored = gallery
            .map { person ->
                val vectors = person.templates.ifEmpty { listOf(person.embedding) }
                val bestScore = vectors.maxOf { template -> cosineSimilarity(q, template) }
                person to bestScore
            }
            .sortedByDescending { it.second }

        val (top1Person, top1Score) = scored[0]
        val top2Score = if (scored.size >= 2) scored[1].second else null
        val margin = if (top2Score != null) top1Score - top2Score else null

        val passThreshold = top1Score >= config.thresholdT
        val passMargin = if (config.useMargin && margin != null) {
            margin >= config.marginM
        } else {
            true
        }

        val isMatch = passThreshold && passMargin
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        return MatchResult(
            isMatch = isMatch,
            displayName = if (isMatch) top1Person.name else "Unknown",
            top1Id = top1Person.id,
            top1Name = top1Person.name,
            top1Score = top1Score,
            top2Score = top2Score,
            margin = margin,
            matchMs = elapsedMs,
            thresholdT = config.thresholdT,
            marginM = config.marginM
        )
    }
}

data class MatchQualityVerdict(
    val isAcceptable: Boolean,
    val badge: String? = null,
    val hint: String? = null,
)

/**
 * Lọc khuôn mặt quá xa / quá nhỏ / độ tin cậy YuNet thấp trước khi đưa vào SFace.
 * Tránh hiện tượng mặt mờ ở xa bị phóng lên 112x112 làm mất chi tiết định danh
 * và khiến điểm cosine của người lạ nhảy ngẫu nhiên vượt ngưỡng T.
 */
object MatchQualityGate {
    const val DEFAULT_MIN_FACE_WIDTH_PX = 52f
    const val DEFAULT_MIN_DETECT_SCORE = 0.72f
    const val DIGITAL_ZOOM_MIN_DETECT_SCORE = 0.66f
    const val ABSOLUTE_MIN_FACE_WIDTH_PX = 20f

    fun evaluate(
        faceWidth: Float,
        faceScore: Float,
        frameWidth: Int,
        frameHeight: Int,
        minFaceWidthPx: Float = DEFAULT_MIN_FACE_WIDTH_PX,
        minDetectScore: Float = DEFAULT_MIN_DETECT_SCORE,
        digitalZoomRatio: Float = 1.0f,
    ): MatchQualityVerdict {
        val safeZoom = digitalZoomRatio.coerceAtLeast(1.0f)
        val minFrameDim = minOf(frameWidth, frameHeight).toFloat()
        val baseMinWidth = if (minFrameDim >= 400f) {
            minFaceWidthPx
        } else {
            minOf(minFaceWidthPx, (minFrameDim * 0.12f).coerceAtLeast(ABSOLUTE_MIN_FACE_WIDTH_PX))
        }
        // Khi dùng Digital ROI Crop Zoom (XVN Cam PC / Video), ảnh được cắt nhỏ theo 1/zoom
        // thay vì phóng giãn pixel, nên cần chia ngưỡng bề rộng mặt theo digitalZoomRatio (sàn 20px)
        // để mặt ở xa lúc zoom 1.5x-1.8x không bị chặn nhầm "QUÁ XA".
        val effectiveMinWidth = if (safeZoom > 1.01f) {
            (baseMinWidth / safeZoom).coerceAtLeast(ABSOLUTE_MIN_FACE_WIDTH_PX)
        } else {
            baseMinWidth
        }
        val effectiveMinScore = if (safeZoom > 1.25f) {
            minOf(minDetectScore, DIGITAL_ZOOM_MIN_DETECT_SCORE)
        } else {
            minDetectScore
        }

        if (faceWidth < effectiveMinWidth) {
            return MatchQualityVerdict(
                isAcceptable = false,
                badge = "QUÁ XA",
                hint = "Quá xa — lại gần hơn",
            )
        }
        if (faceScore < effectiveMinScore) {
            return MatchQualityVerdict(
                isAcceptable = false,
                badge = "CHƯA RÕ",
                hint = "Khuôn mặt chưa rõ",
            )
        }
        return MatchQualityVerdict(isAcceptable = true)
    }
}

/**
 * Chốt kết quả so khớp qua cửa sổ trượt (mặc định 2/3 frame gần nhất cùng khớp 1 ID)
 * kèm hysteresis 2 ngưỡng (Schmitt Trigger) chống nhấp nháy Unknown <-> Tên khi đứng xa / zoom 1.5x-1.8x:
 * - Đầu vào (Entry): bắt buộc vượt ngưỡng T đủ 2/3 frame (hoặc >= T + 0.10 chốt ngay) -> chặn chặt người lạ.
 * - Giữ ổn định (Hold): khi ĐÃ xác nhận đúng `confirmedId` trên cùng track, nếu người đó vẫn đứng Top-1
 *   và điểm chỉ tụt nhẹ trong dải `[T - holdDropMargin, T)` (vd 0.55..0.60 khi T=0.60) thì giữ nguyên tên
 *   không nhảy nháy về Unknown. Chỉ trả về Unknown khi rớt sâu dưới `T - holdDropMargin` (hoặc đổi người)
 *   trong 2 frame liên tiếp.
 */
class MatchTemporalSmoother(
    private val windowSize: Int = 3,
    private val confirmVotesRequired: Int = 2,
    private val instantConfirmMargin: Float = 0.10f,
    private val holdDropMargin: Float = 0.05f,
    private val releaseMissesRequired: Int = 2,
) {
    private val history = ArrayDeque<MatchResult>(windowSize)
    private var confirmedId: Long? = null
    private var confirmedName: String? = null
    private var consecutiveReleaseMisses: Int = 0

    fun push(raw: MatchResult): MatchResult {
        if (history.size >= windowSize) {
            history.removeFirst()
        }
        history.addLast(raw)

        if (raw.isMatch && raw.top1Id != null) {
            val isVeryHighConfidence = raw.top1Score >= (raw.thresholdT + instantConfirmMargin)
            // Đã xác nhận đúng người này hoặc điểm vượt rất xa ngưỡng T -> hiện tên ngay
            if (confirmedId == raw.top1Id || isVeryHighConfidence) {
                confirmedId = raw.top1Id
                confirmedName = raw.top1Name
                consecutiveReleaseMisses = 0
                return raw
            }
            // Nếu khớp trong dải nới tầm xa (< 0.60), siết lên đủ 3/3 frame liên tiếp để chặn nhiễu người lạ
            val requiredVotes = if (raw.top1Score < 0.60f && raw.thresholdT < 0.60f) {
                windowSize
            } else {
                confirmVotesRequired
            }
            val votesForTop1 = history.count { it.isMatch && it.top1Id == raw.top1Id }
            return if (votesForTop1 >= requiredVotes) {
                confirmedId = raw.top1Id
                confirmedName = raw.top1Name
                consecutiveReleaseMisses = 0
                raw
            } else {
                raw.copy(isMatch = false, displayName = "Unknown")
            }
        }

        // Frame hiện tại không vượt T: áp dụng hysteresis giữ ổn định cho người ĐÃ được xác nhận trước đó
        val holdId = confirmedId
        val holdName = confirmedName
        if (holdId != null && holdName != null) {
            val holdThreshold = (raw.thresholdT - holdDropMargin).coerceAtLeast(0.40f)
            val stillSameTop1InHoldBand = raw.top1Id == holdId &&
                raw.top1Score >= holdThreshold &&
                (raw.margin == null || raw.margin >= (raw.marginM * 0.5f))

            if (stillSameTop1InHoldBand) {
                consecutiveReleaseMisses = 0
                return raw.copy(
                    isMatch = true,
                    displayName = holdName,
                    top1Id = holdId,
                    top1Name = holdName,
                )
            }

            // Rớt sâu hơn dải giữ hoặc đổi người: cần 2 frame rớt liên tiếp mới thả về Unknown
            consecutiveReleaseMisses++
            val votesForHeld = history.count { it.isMatch && it.top1Id == holdId }
            if (consecutiveReleaseMisses < releaseMissesRequired || votesForHeld >= confirmVotesRequired) {
                return raw.copy(
                    isMatch = true,
                    displayName = holdName,
                    top1Id = holdId,
                    top1Name = holdName,
                )
            }
        }

        confirmedId = null
        confirmedName = null
        consecutiveReleaseMisses = 0
        return raw
    }

    /**
     * Trả về true nếu frame mới nhất vừa vượt ngưỡng T nhưng chưa đủ số phiếu xác nhận:
     * luồng phân tích nên chạy SFace ở frame kế tiếp thay vì giữ cache lâu.
     */
    fun needsConfirmation(smoothed: MatchResult?): Boolean {
        return history.isNotEmpty() && history.last().isMatch && smoothed?.isMatch != true
    }

    fun reset() {
        history.clear()
        confirmedId = null
        confirmedName = null
        consecutiveReleaseMisses = 0
    }
}