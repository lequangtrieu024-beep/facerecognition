package com.example.facerecognition

import java.nio.ByteBuffer
import java.nio.ByteOrder

object EmbeddingConverter {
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
     * Tính trung bình cộng các vector embedding đã chuẩn hóa L2,
     * sau đó chuẩn hóa L2 lại để làm template lưu DB.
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