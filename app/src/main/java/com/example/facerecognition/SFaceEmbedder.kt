package com.example.facerecognition

import android.content.Context
import org.opencv.core.Mat
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

data class EmbedResult(
    val embedding: FloatArray,
    val embedMs: Double,
    val norm: Float
)

class SFaceEmbedder(
    context: Context,
    modelAssetName: String = "face_recognition_sface_2021dec.onnx"
) {
    private val recognizer: FaceRecognizerSF
    private val alignedFace = Mat()
    private val featureMat = Mat()

    init {
        val modelFile = copyAssetIfNeeded(context, modelAssetName)
        recognizer = FaceRecognizerSF.create(modelFile.absolutePath, "")
    }

    /**
     * Căn chỉnh khuôn mặt bằng 5 landmarks (alignCrop) và trích xuất embedding L2-normalized.
     * @param bgrMat Ảnh gốc định dạng BGR (cùng hệ tọa độ với YuNet).
     * @param faceRow Mat 1x15 do FaceDetectorYN.detect() trả về cho khuôn mặt đó.
     */
    fun extract(bgrMat: Mat, faceRow: Mat): EmbedResult {
        val startNs = System.nanoTime()

        recognizer.alignCrop(bgrMat, faceRow, alignedFace)
        recognizer.feature(alignedFace, featureMat)

        val dim = featureMat.cols()
        val raw = FloatArray(dim)
        featureMat.get(0, 0, raw)

        // Chuẩn hóa L2: e = v / ||v||_2
        var sumSq = 0.0
        for (v in raw) sumSq += v * v
        val l2 = sqrt(sumSq).toFloat()
        val normalized = if (l2 > 1e-6f) {
            FloatArray(dim) { i -> raw[i] / l2 }
        } else {
            raw
        }

        // Kiểm tra lại norm sau chuẩn hóa (kỳ vọng ~1.0)
        var checkSq = 0.0
        for (v in normalized) checkSq += v * v
        val finalNorm = sqrt(checkSq).toFloat()

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        return EmbedResult(
            embedding = normalized,
            embedMs = elapsedMs,
            norm = finalNorm
        )
    }

    fun release() {
        alignedFace.release()
        featureMat.release()
    }

    private fun copyAssetIfNeeded(context: Context, assetName: String): File {
        val outFile = File(context.filesDir, assetName)
        if (outFile.exists() && outFile.length() > 0L) return outFile
        context.assets.open(assetName).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }
}