package com.example.facerecognition.ai

import android.content.Context
import android.util.Log
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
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
 * - Hỗ trợ chuyển đổi trực tiếp giữa:
 *   + CPU (ORT-XNNPACK -> ORT-CPU -> OpenCV-CPU) và GPU/NNAPI (ORT-NNAPI-FP16 -> fallback CPU)
 *   + Độ chính xác FP32 (38.7 MB) và INT8 lượng tử hóa (9.9 MB, OpenCV Zoo Apache-2.0)
 * - Khóa synchronized đảm bảo an toàn khi chuyển backend/precision giữa lúc đang suy luận.
 */
class SFaceEmbedder(
    context: Context,
    private val fp32AssetName: String = MODEL_FP32_ASSET,
    private val int8AssetName: String = MODEL_INT8_ASSET,
    initialUseGpu: Boolean = false,
    initialUseInt8: Boolean = false,
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val recognizer: FaceRecognizerSF
    private val alignedFace = Mat()
    private val blurredFace = Mat()
    private val sharpenedFace = Mat()
    private val featureMat = Mat()
    private val byteScratch = ByteArray(112 * 112 * 3)
    private var ortSession: OrtModelSession? = null
    private var isReleased = false

    @Volatile
    var activeBackend: OrtBackend = OrtBackend.OPENCV_CPU
        private set

    @Volatile
    var activeUseInt8: Boolean = initialUseInt8
        private set

    val activeBackendDisplay: String
        get() = "${activeBackend.label} (${if (activeUseInt8) "INT8" else "FP32"})"

    init {
        val modelFile = copyAssetIfNeeded(appContext, fp32AssetName)
        recognizer = FaceRecognizerSF.create(modelFile.absolutePath, "")
        switchMode(useGpu = initialUseGpu, useInt8 = initialUseInt8)
    }

    /**
     * Chuyển đổi runtime (CPU/GPU) và precision (FP32/INT8) cho SFace ngay trong lúc app đang chạy.
     * Nên gọi trên background worker thread để không làm khựng UI (~150-350ms tạo session).
     */
    fun switchMode(useGpu: Boolean, useInt8: Boolean = activeUseInt8): OrtBackend = synchronized(lock) {
        if (isReleased) return activeBackend
        val preferredOrder = if (useGpu) {
            listOf(OrtBackend.NNAPI_FP16, OrtBackend.XNNPACK, OrtBackend.CPU)
        } else {
            listOf(OrtBackend.XNNPACK, OrtBackend.CPU)
        }
        val numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        val targetAsset = if (useInt8) int8AssetName else fp32AssetName

        val oldSession = ortSession
        ortSession = null
        oldSession?.close()

        try {
            val newSession = OrtModelSession.create(
                context = appContext,
                assetName = targetAsset,
                inputShape = longArrayOf(1L, 3L, 112L, 112L),
                preferredOrder = preferredOrder,
                numThreads = numThreads,
            )
            ortSession = newSession
            activeBackend = newSession.backend
            activeUseInt8 = useInt8
            Log.i("SFaceEmbed", "Switched mode (useGpu=$useGpu, int8=$useInt8) -> $activeBackendDisplay")
        } catch (e: Throwable) {
            Log.w("SFaceEmbed", "ONNX Runtime switch failed (useGpu=$useGpu, int8=$useInt8) -> fallback OpenCV FP32", e)
            ortSession = null
            activeBackend = OrtBackend.OPENCV_CPU
            activeUseInt8 = false
        }
        return activeBackend
    }

    /**
     * Căn chỉnh khuôn mặt bằng 5 landmarks (alignCrop), lấy embedding 128 chiều và chuẩn hóa L2.
     * Với khuôn mặt nhỏ ở xa ([faceWidthPx] trong 1..68 px), áp dụng Unsharp Mask nhẹ (1.35 / -0.35)
     * sau alignCrop để khôi phục độ nét vùng mắt-mũi-miệng bị mờ khi phóng lên 112x112.
     */
    fun extract(bgrMat: Mat, faceRow: Mat, faceWidthPx: Float = 0f): EmbeddingResult = synchronized(lock) {
        if (isReleased) {
            return EmbeddingResult(embedding = FloatArray(0), embedMs = 0.0, norm = 0.0)
        }
        val startNs = System.nanoTime()

        recognizer.alignCrop(bgrMat, faceRow, alignedFace)
        val inferenceInput = if (faceWidthPx > 0f && faceWidthPx < SMALL_FACE_SHARPEN_THRESHOLD_PX) {
            Imgproc.GaussianBlur(alignedFace, blurredFace, Size(0.0, 0.0), 1.0)
            Core.addWeighted(alignedFace, 1.35, blurredFace, -0.35, 0.0, sharpenedFace)
            sharpenedFace
        } else {
            alignedFace
        }
        val raw = runInferenceWithFallback(inferenceInput)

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
                Log.w("SFaceEmbed", "ORT inference failed -> falling back to OpenCV CPU FP32", e)
                session.close()
                ortSession = null
                activeBackend = OrtBackend.OPENCV_CPU
                activeUseInt8 = false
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
        blurredFace.release()
        sharpenedFace.release()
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

    companion object {
        const val MODEL_FP32_ASSET = "face_recognition_sface_2021dec.onnx"
        const val MODEL_INT8_ASSET = "face_recognition_sface_2021dec_int8.onnx"
        private const val SMALL_FACE_SHARPEN_THRESHOLD_PX = 68f
    }
}
