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

    fun evaluate(
        faceWidth: Float,
        faceScore: Float,
        frameWidth: Int,
        frameHeight: Int,
        minFaceWidthPx: Float = DEFAULT_MIN_FACE_WIDTH_PX,
        minDetectScore: Float = DEFAULT_MIN_DETECT_SCORE,
    ): MatchQualityVerdict {
        val minFrameDim = minOf(frameWidth, frameHeight).toFloat()
        val effectiveMinWidth = if (minFrameDim >= 400f) {
            minFaceWidthPx
        } else {
            minOf(minFaceWidthPx, (minFrameDim * 0.12f).coerceAtLeast(30f))
        }

        if (faceWidth < effectiveMinWidth) {
            return MatchQualityVerdict(
                isAcceptable = false,
                badge = "QUÁ XA",
                hint = "Quá xa — lại gần hơn",
            )
        }
        if (faceScore < minDetectScore) {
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
 * kèm hysteresis giữ trạng thái và xác nhận nhanh khi điểm rất cao:
 * - Điểm sát ngưỡng [T, T + instantConfirmMargin): bắt buộc đủ 2/3 frame để chặn nhiễu người lạ.
 * - Điểm vượt xa ngưỡng (>= T + instantConfirmMargin, vd >= 0.75 khi T=0.65): xác nhận ngay,
 *   tránh hiển thị vô lý "Unknown" khi tương đồng cosine đã ~0.83.
 * - Khi ĐÃ xác nhận đúng người: không nhấp nháy về Unknown chỉ vì 1 frame rớt nhẹ.
 */
class MatchTemporalSmoother(
    private val windowSize: Int = 3,
    private val confirmVotesRequired: Int = 2,
    private val instantConfirmMargin: Float = 0.10f,
) {
    private val history = ArrayDeque<MatchResult>(windowSize)
    private var confirmedId: Long? = null
    private var confirmedName: String? = null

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
                return raw
            }
            val votesForTop1 = history.count { it.isMatch && it.top1Id == raw.top1Id }
            return if (votesForTop1 >= confirmVotesRequired) {
                confirmedId = raw.top1Id
                confirmedName = raw.top1Name
                raw
            } else {
                raw.copy(isMatch = false, displayName = "Unknown")
            }
        }

        // Frame hiện tại không vượt T: nếu vẫn còn >= 2/3 phiếu cho người đã xác nhận thì giữ nguyên để khỏi nháy
        val holdId = confirmedId
        val holdName = confirmedName
        if (holdId != null && holdName != null) {
            val votesForHeld = history.count { it.isMatch && it.top1Id == holdId }
            if (votesForHeld >= confirmVotesRequired) {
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
    }
}