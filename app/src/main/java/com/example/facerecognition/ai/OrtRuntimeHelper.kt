package com.example.facerecognition.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import org.opencv.core.Mat
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet

enum class OrtBackend(val label: String) {
    NNAPI_FP16("ORT-NNAPI-FP16"),
    XNNPACK("ORT-XNNPACK"),
    CPU("ORT-CPU"),
    OPENCV_CPU("OpenCV-CPU"),
}

object GpuCapabilityProbe {
    fun logDeviceInfo(context: Context): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val configInfo = am?.deviceConfigurationInfo
        val glEsVersion = configInfo?.glEsVersion ?: "unknown"
        val reqGlEs = configInfo?.reqGlEsVersion ?: 0
        val hasGles3 = reqGlEs >= 0x30000
        val abis = Build.SUPPORTED_ABIS.joinToString(",")
        val nnapiAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
        val summary = "Model=${Build.MODEL} | SoC=${Build.HARDWARE}/${Build.BOARD} | " +
            "SDK=${Build.VERSION.SDK_INT} | ABIs=[$abis] | GLES=$glEsVersion (3.x=$hasGles3) | " +
            "NNAPI_API=$nnapiAvailable"
        Log.i("GpuProbe", summary)
        return summary
    }
}

/**
 * Wrapper ONNX Runtime Android tách biệt khỏi OpenCV, tái sử dụng ByteBuffer/FloatBuffer trực tiếp
 * và tự động fallback NNAPI (FP16) -> XNNPACK -> CPU nếu phần cứng/driver không hỗ trợ.
 */
class OrtModelSession private constructor(
    val env: OrtEnvironment,
    val session: OrtSession,
    val inputName: String,
    val backend: OrtBackend,
    private val inputShape: LongArray,
    private val floatBuffer: FloatBuffer,
) {
    fun run(fillBuffer: (FloatBuffer) -> Unit): FloatArray {
        floatBuffer.clear()
        fillBuffer(floatBuffer)
        floatBuffer.rewind()

        OnnxTensor.createTensor(env, floatBuffer, inputShape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { results ->
                val outValue = results[0].value
                return flattenToFloatArray(outValue)
            }
        }
    }

    fun close() {
        try {
            session.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "OrtRuntime"
        private val assetCopyLock = Any()

        /**
         * Sao chép asset ONNX sang `filesDir` theo cách nguyên tử (ghi file tạm rồi renameTo)
         * và khóa đồng bộ để không bao giờ để lại file hỏng dở dang nếu app bị tắt đột ngột
         * hoặc có 2 luồng khởi tạo song song (vd GateG1SmokeTest + CameraPreviewScreen).
         */
        fun copyAssetIfNeeded(context: Context, assetName: String): File {
            val outFile = File(context.filesDir, assetName)
            if (outFile.exists() && outFile.length() > 0L) return outFile
            synchronized(assetCopyLock) {
                if (outFile.exists() && outFile.length() > 0L) return outFile
                val tmpFile = File(context.filesDir, "$assetName.tmp")
                try {
                    context.assets.open(assetName).use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                    if (!tmpFile.renameTo(outFile)) {
                        tmpFile.copyTo(outFile, overwrite = true)
                        tmpFile.delete()
                    }
                } catch (e: Throwable) {
                    tmpFile.delete()
                    throw e
                }
                return outFile
            }
        }

        /**
         * Chuyển ảnh BGR uint8 (Mat) trực tiếp sang NCHW float32 [0, 255] trong FloatBuffer tái sử dụng.
         * Không cấp phát FloatArray trung gian mỗi frame.
         */
        fun writeMatToNchwFloatBuffer(
            srcMat: Mat,
            byteScratch: ByteArray,
            dst: FloatBuffer,
            swapRB: Boolean,
        ) {
            val rows = srcMat.rows()
            val cols = srcMat.cols()
            val hw = rows * cols
            srcMat.get(0, 0, byteScratch)
            dst.clear()

            if (swapRB) {
                // BGR -> RGB (CHW) cho SFace (cosine = 1.000000 khớp FaceRecognizerSF)
                for (i in 0 until hw) {
                    dst.put(i, (byteScratch[i * 3 + 2].toInt() and 0xFF).toFloat())
                    dst.put(hw + i, (byteScratch[i * 3 + 1].toInt() and 0xFF).toFloat())
                    dst.put(hw * 2 + i, (byteScratch[i * 3].toInt() and 0xFF).toFloat())
                }
            } else {
                // Giữ nguyên BGR (CHW) cho MiniFASNet
                for (i in 0 until hw) {
                    dst.put(i, (byteScratch[i * 3].toInt() and 0xFF).toFloat())
                    dst.put(hw + i, (byteScratch[i * 3 + 1].toInt() and 0xFF).toFloat())
                    dst.put(hw * 2 + i, (byteScratch[i * 3 + 2].toInt() and 0xFF).toFloat())
                }
            }
            dst.position(0)
            dst.limit(hw * 3)
        }

        fun create(
            context: Context,
            assetName: String,
            inputShape: LongArray,
            preferredOrder: List<OrtBackend> = listOf(OrtBackend.XNNPACK, OrtBackend.CPU),
            numThreads: Int = 4,
        ): OrtModelSession {
            val env = OrtEnvironment.getEnvironment()
            val modelFile = copyAssetIfNeeded(context, assetName)
            val totalElements = inputShape.fold(1L) { acc, v -> acc * v }.toInt()
            val directBuffer = ByteBuffer.allocateDirect(totalElements * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()

            var lastError: Throwable? = null
            for (backend in preferredOrder) {
                val opts = OrtSession.SessionOptions()
                try {
                    opts.setIntraOpNumThreads(numThreads.coerceAtLeast(1))
                    opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)

                    when (backend) {
                        OrtBackend.NNAPI_FP16 -> {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
                                throw UnsupportedOperationException("NNAPI requires API 27+")
                            }
                            opts.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                        }
                        OrtBackend.XNNPACK -> {
                            opts.addXnnpack(mapOf("intra_op_num_threads" to numThreads.coerceAtLeast(1).toString()))
                        }
                        OrtBackend.CPU -> Unit
                        OrtBackend.OPENCV_CPU -> continue
                    }

                    val session = env.createSession(modelFile.absolutePath, opts)
                    val inputName = session.inputNames.first()
                    opts.close()
                    Log.i(TAG, "Loaded $assetName with ${backend.label} (threads=$numThreads)")
                    return OrtModelSession(
                        env = env,
                        session = session,
                        inputName = inputName,
                        backend = backend,
                        inputShape = inputShape,
                        floatBuffer = directBuffer,
                    )
                } catch (e: Throwable) {
                    lastError = e
                    Log.w(TAG, "Backend ${backend.label} unavailable for $assetName -> falling back (${e.javaClass.simpleName}: ${e.message})")
                    try {
                        opts.close()
                    } catch (_: Exception) {
                    }
                }
            }

            throw IllegalStateException("All ONNX Runtime backends failed for $assetName", lastError)
        }

        private fun flattenToFloatArray(value: Any?): FloatArray {
            return when (value) {
                is Array<*> -> {
                    val first = value.firstOrNull()
                    if (first is FloatArray) first.copyOf() else flattenToFloatArray(first)
                }
                is FloatArray -> value.copyOf()
                else -> FloatArray(0)
            }
        }
    }
}
