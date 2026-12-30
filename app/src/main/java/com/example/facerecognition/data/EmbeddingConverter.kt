package com.example.facerecognition.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import com.example.facerecognition.ai.FaceMatcher

object EmbeddingConverter {
    const val EMBEDDING_DIM = 128

    fun toByteArray(embedding: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(embedding.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in embedding) buffer.putFloat(v)
        return buffer.array()
    }

    fun toFloatArray(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val result = FloatArray(bytes.size / 4)
        for (i in result.indices) result[i] = buffer.getFloat()
        return result
    }

    /**
     * Đóng gói nhiều vector mẫu (đã chuẩn hóa L2) liên tiếp vào một ByteArray để lưu Room DB
     * mà không cần thay đổi schema bảng persons.
     */
    fun toByteArrayList(samples: List<FloatArray>): ByteArray {
        require(samples.isNotEmpty()) { "samples must not be empty" }
        val totalFloats = samples.sumOf { it.size }
        val buffer = ByteBuffer.allocate(totalFloats * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in samples) {
            val normalized = FaceMatcher.l2Normalize(sample)
            for (v in normalized) buffer.putFloat(v)
        }
        return buffer.array()
    }

    /**
     * Giải nén danh sách template từ ByteArray trong Room DB.
     * Tương thích ngược với dữ liệu cũ chỉ có 1 vector (512 bytes) và dữ liệu mới có nhiều mẫu (vd 5 × 512 bytes).
     */
    fun toTemplates(bytes: ByteArray, embeddingDim: Int = EMBEDDING_DIM): List<FloatArray> {
        val allFloats = toFloatArray(bytes)
        if (allFloats.isEmpty()) return emptyList()
        if (allFloats.size <= embeddingDim || allFloats.size % embeddingDim != 0) {
            return listOf(FaceMatcher.l2Normalize(allFloats))
        }
        val count = allFloats.size / embeddingDim
        return List(count) { idx ->
            val start = idx * embeddingDim
            FaceMatcher.l2Normalize(allFloats.copyOfRange(start, start + embeddingDim))
        }
    }

    /**
     * Tính trung bình cộng các vector embedding đã chuẩn hóa L2,
     * sau đó chuẩn hóa L2 lại để làm template đơn.
     */
    fun averageAndNormalize(samples: List<FloatArray>): FloatArray {
        require(samples.isNotEmpty()) { "samples must not be empty" }
        val dim = samples[0].size
        val avg = FloatArray(dim)
        for (s in samples) {
            val normS = FaceMatcher.l2Normalize(s)
            for (i in 0 until dim) {
                avg[i] += normS[i]
            }
        }
        val count = samples.size.toFloat()
        for (i in 0 until dim) avg[i] /= count
        return FaceMatcher.l2Normalize(avg)
    }
}
