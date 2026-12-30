package com.example.facerecognition

import android.content.Context
import android.util.Log
import org.opencv.core.Mat
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

data class EmbeddingResult(
    val embedding: FloatArray, // đã chuẩn hóa L2, 128 chiều
    val embedMs: Double,
    val norm: Double
)

/**
 * Trích xuất embedding 128 chiều bằng SFace:
 * - Tái sử dụng OpenCV FaceRecognizerSF.alignCrop() để căn chỉnh 5 landmarks chính xác.
 * - Hỗ trợ chuyển đổi trực tiếp giữa CPU (ORT-XNNPACK -> ORT-CPU -> OpenCV-CPU)
 *   và GPU/NNAPI (ORT-NNAPI-FP16 -> fallback XNNPACK -> CPU -> OpenCV-CPU).
 * - Khóa synchronized đảm bảo an toàn khi chuyển backend giữa lúc đang suy luận.
 */
class SFaceEmbedder(
    context: Context,
    private val modelAssetName: String = "face_recognition_sface_2021dec.onnx",
    initialUseGpu: Boolean = false,
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val recognizer: FaceRecognizerSF
    private val alignedFace = Mat()
    private val featureMat = Mat()
    private val byteScratch = ByteArray(112 * 112 * 3)
    private var ortSession: OrtModelSession? = null
    private var isReleased = false

    @Volatile
    var activeBackend: OrtBackend = OrtBackend.OPENCV_CPU
        private set

    init {
        val modelFile = copyAssetIfNeeded(appContext, modelAssetName)
        recognizer = FaceRecognizerSF.create(modelFile.absolutePath, "")
        switchMode(initialUseGpu)
    }

    /**
     * Chuyển đổi runtime cho SFace ngay trong lúc app đang chạy.
     * Nên gọi trên background worker thread để không làm khựng UI (~200-400ms tạo session).
     */
    fun switchMode(useGpu: Boolean): OrtBackend = synchronized(lock) {
        if (isReleased) return activeBackend
        val preferredOrder = if (useGpu) {
            listOf(OrtBackend.NNAPI_FP16, OrtBackend.XNNPACK, OrtBackend.CPU)
        } else {
            listOf(OrtBackend.XNNPACK, OrtBackend.CPU)
        }
        val numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))

        val oldSession = ortSession
        ortSession = null
        oldSession?.close()

        try {
            val newSession = OrtModelSession.create(
                context = appContext,
                assetName = modelAssetName,
                inputShape = longArrayOf(1L, 3L, 112L, 112L),
                preferredOrder = preferredOrder,
                numThreads = numThreads,
            )
            ortSession = newSession
            activeBackend = newSession.backend
            Log.i("SFaceEmbed", "Switched mode (useGpu=$useGpu) -> ${activeBackend.label}")
        } catch (e: Throwable) {
            Log.w("SFaceEmbed", "ONNX Runtime switch failed (useGpu=$useGpu) -> fallback to OpenCV CPU", e)
            ortSession = null
            activeBackend = OrtBackend.OPENCV_CPU
        }
        return activeBackend
    }

    /**
     * Căn chỉnh khuôn mặt bằng 5 landmarks (alignCrop), lấy embedding 128 chiều và chuẩn hóa L2.
     */
    fun extract(bgrMat: Mat, faceRow: Mat): EmbeddingResult = synchronized(lock) {
        if (isReleased) {
            return EmbeddingResult(embedding = FloatArray(0), embedMs = 0.0, norm = 0.0)
        }
        val startNs = System.nanoTime()

        // 1. Căn chỉnh khuôn mặt bằng 5 landmarks của YuNet (112x112 BGR)
        recognizer.alignCrop(bgrMat, faceRow, alignedFace)

        // 2. Chạy suy luận qua ONNX Runtime (hoặc fallback OpenCV CPU nếu có lỗi)
        val raw = runInferenceWithFallback(alignedFace)

        // 3. Chuẩn hóa L2
        var sumSq = 0.0
        for (v in raw) sumSq += v * v
        val rawNorm = sqrt(sumSq)
        if (rawNorm > 1e-12) {
            val invNorm = (1.0 / rawNorm).toFloat()
            for (i in raw.indices) raw[i] *= invNorm
        }

        var checkSq = 0.0
        for (v in raw) checkSq += v * v
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        return EmbeddingResult(
            embedding = raw,
            embedMs = elapsedMs,
            norm = sqrt(checkSq),
        )
    }

    private fun runInferenceWithFallback(alignedBgr: Mat): FloatArray {
        val session = ortSession
        if (session != null) {
            try {
                return session.run { dst ->
                    OrtModelSession.writeMatToNchwFloatBuffer(
                        srcMat = alignedBgr,
                        byteScratch = byteScratch,
                        dst = dst,
                        swapRB = true, // RGB [0, 255] khớp cosine 1.000000 với FaceRecognizerSF
                    )
                }
            } catch (e: Throwable) {
                Log.w("SFaceEmbed", "ORT inference failed -> falling back to OpenCV CPU", e)
                session.close()
                ortSession = null
                activeBackend = OrtBackend.OPENCV_CPU
            }
        }

        recognizer.feature(alignedBgr, featureMat)
        val raw = FloatArray(featureMat.cols())
        featureMat.get(0, 0, raw)
        return raw
    }

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        ortSession?.close()
        ortSession = null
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
