package com.example.facerecognition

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