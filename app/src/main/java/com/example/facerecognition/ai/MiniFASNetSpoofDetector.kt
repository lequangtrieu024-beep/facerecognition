package com.example.facerecognition.ai

import android.content.Context
import android.util.Log
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileOutputStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

enum class LivenessLabel(val displayName: String, val debugName: String) {
    REAL("Người thật", "Real"),
    PAPER("Ảnh in", "Paper"),
    SCREEN("Màn hình", "Screen"),
}

data class SpoofResult(
    val isReal: Boolean,
    val label: LivenessLabel,
    val realScore: Float,
    val paperScore: Float,
    val screenScore: Float,
    val spoofMs: Double,
) {
    val warningText: String
        get() = "Giả mạo: ${label.displayName}"
}

data class CropBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left + 1).coerceAtLeast(1)
    val height: Int get() = (bottom - top + 1).coerceAtLeast(1)
}

/**
 * Suy luận chống giả mạo thụ động (Passive Anti-Spoofing) ưu tiên ONNX Runtime XNNPACK
 * (nhanh gấp 3–4× OpenCV DNN CPU trên ARM) và tự động fallback sang OpenCV DNN nếu cần.
 *
 * Kết hợp 2 mô hình ONNX từ Silent-Face-Anti-Spoofing (Apache-2.0):
 * - 2.7_80x80_MiniFASNetV2.onnx (scale = 2.7): tập trung khuôn mặt + viền gần
 * - 4_0_0_80x80_MiniFASNetV1SE.onnx (scale = 4.0): mở rộng bối cảnh tay cầm / viền màn hình
 *
 * Tiền xử lý: 80x80, giữ nguyên BGR (swapRB = false), thang đo [0, 255].
 * 3 lớp đầu ra: 0 = Paper/Print, 1 = Real Face, 2 = Screen/Replay.
 */
class MiniFASNetSpoofDetector(
    context: Context,
    useDualModel: Boolean = true,
    private val realThreshold: Float = DEFAULT_REAL_THRESHOLD,
) {
    private class ModelEntry(
        val assetName: String,
        val scale: Float,
        val name: String,
        var ortSession: OrtModelSession?,
        var fallbackNet: Net?,
    )

    private val appContext = context.applicationContext
    private val lock = Any()
    private var isReleased = false
    private val models: List<ModelEntry>
    private val resizedMat = Mat()
    private val byteScratch = ByteArray(INPUT_SIZE * INPUT_SIZE * 3)
    private val inputSize = Size(INPUT_SIZE.toDouble(), INPUT_SIZE.toDouble())
    private val zeroMean = Scalar(0.0, 0.0, 0.0)

    init {
        val loaded = ArrayList<ModelEntry>(2)
        val numThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        loaded.add(loadModelEntry(MODEL_V2_ASSET, SCALE_V2, "V2", numThreads))
        if (useDualModel) {
            loaded.add(loadModelEntry(MODEL_V1SE_ASSET, SCALE_V1SE, "V1SE", numThreads))
        }
        models = loaded
        Log.i(
            "SpoofDet",
            "Loaded ${models.size} MiniFASNet model(s): " +
                models.joinToString { "${it.name}(x${it.scale}, ${it.ortSession?.backend?.label ?: "OpenCV-CPU"})" }
        )
    }

    private fun loadModelEntry(
        assetName: String,
        scale: Float,
        name: String,
        numThreads: Int,
    ): ModelEntry {
        val ort = try {
            OrtModelSession.create(
                context = appContext,
                assetName = assetName,
                inputShape = longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
                preferredOrder = listOf(OrtBackend.XNNPACK, OrtBackend.CPU),
                numThreads = numThreads,
            )
        } catch (e: Throwable) {
            Log.w("SpoofDet", "ORT unavailable for $name -> fallback OpenCV DNN", e)
            null
        }
        val net = if (ort == null) {
            val file = copyAssetIfNeeded(appContext, assetName)
            Dnn.readNetFromONNX(file.absolutePath)
        } else {
            null
        }
        return ModelEntry(
            assetName = assetName,
            scale = scale,
            name = name,
            ortSession = ort,
            fallbackNet = net,
        )
    }

    fun predict(
        bgrMat: Mat,
        face: FaceBox,
        realThresholdOverride: Float = realThreshold,
        fastSingleModel: Boolean = false,
    ): SpoofResult = synchronized(lock) {
        if (isReleased) {
            return SpoofResult(
                isReal = true,
                label = LivenessLabel.REAL,
                realScore = 0f,
                paperScore = 0f,
                screenScore = 0f,
                spoofMs = 0.0,
            )
        }
        val startNs = System.nanoTime()
        val srcW = bgrMat.cols()
        val srcH = bgrMat.rows()
        if (srcW < 4 || srcH < 4 || face.width < 2f || face.height < 2f) {
            return SpoofResult(
                isReal = true,
                label = LivenessLabel.REAL,
                realScore = 0f,
                paperScore = 0f,
                screenScore = 0f,
                spoofMs = 0.0,
            )
        }

        var sumPaper = 0f
        var sumReal = 0f
        var sumScreen = 0f
        var validModels = 0
        val availableScale = computeAvailableContextScale(srcW, srcH, face.width, face.height)

        for (entry in models) {
            // Bỏ qua V1SE (scale=4.0) nếu mặt quá sát thiếu bối cảnh (< 2.3x) hoặc đang kiểm tra nhẹ định kỳ trên mặt đã xác nhận
            if (entry.scale >= SCALE_V1SE && validModels > 0 &&
                (availableScale < MIN_CONTEXT_SCALE_FOR_V1SE || fastSingleModel)
            ) {
                continue
            }

            val bounds = computeExpandedCropBounds(
                srcW = srcW,
                srcH = srcH,
                x = face.x,
                y = face.y,
                boxW = face.width,
                boxH = face.height,
                scale = entry.scale,
            )
            val roi = Rect(bounds.left, bounds.top, bounds.width, bounds.height)
            val crop = bgrMat.submat(roi)
            try {
                Imgproc.resize(crop, resizedMat, inputSize, 0.0, 0.0, Imgproc.INTER_LINEAR)
                val logits = runEntryInference(entry, resizedMat)
                if (logits.size >= 3) {
                    val probs = softmax3(logits[0], logits[1], logits[2])
                    sumPaper += probs[0]
                    sumReal += probs[1]
                    sumScreen += probs[2]
                    validModels++
                    // Short-circuit: nếu V2 đã kết luận rõ ràng là giả mạo (real < 0.25) -> dừng sớm ngay
                    if (entry.scale < SCALE_V1SE && probs[1] < 0.25f) {
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e("SpoofDet", "Inference failed for ${entry.name}", e)
            } finally {
                crop.release()
            }
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        if (validModels == 0) {
            return SpoofResult(
                isReal = true,
                label = LivenessLabel.REAL,
                realScore = 0f,
                paperScore = 0f,
                screenScore = 0f,
                spoofMs = elapsedMs,
            )
        }

        val avgPaper = sumPaper / validModels
        val avgReal = sumReal / validModels
        val avgScreen = sumScreen / validModels
        val label = classifyProbabilities(avgPaper, avgReal, avgScreen, realThresholdOverride)

        Log.d(
            "SpoofDet",
            "AVG -> label=${label.debugName} | real=%.3f paper=%.3f screen=%.3f (th=%.2f, %.1f ms)".format(
                avgReal, avgPaper, avgScreen, realThresholdOverride, elapsedMs
            )
        )

        return SpoofResult(
            isReal = (label == LivenessLabel.REAL),
            label = label,
            realScore = avgReal,
            paperScore = avgPaper,
            screenScore = avgScreen,
            spoofMs = elapsedMs,
        )
    }

    private fun runEntryInference(entry: ModelEntry, resizedBgr80: Mat): FloatArray {
        val session = entry.ortSession
        if (session != null) {
            try {
                return session.run { dst ->
                    OrtModelSession.writeMatToNchwFloatBuffer(
                        srcMat = resizedBgr80,
                        byteScratch = byteScratch,
                        dst = dst,
                        swapRB = false, // giữ nguyên BGR [0, 255] đúng chuẩn Silent-Face-Anti-Spoofing
                    )
                }
            } catch (e: Throwable) {
                Log.w("SpoofDet", "ORT failed for ${entry.name} -> fallback OpenCV DNN", e)
                session.close()
                entry.ortSession = null
            }
        }

        val net = entry.fallbackNet ?: Dnn.readNetFromONNX(
            copyAssetIfNeeded(appContext, entry.assetName).absolutePath
        ).also { entry.fallbackNet = it }

        var blob: Mat? = null
        var output: Mat? = null
        return try {
            blob = Dnn.blobFromImage(
                resizedBgr80,
                1.0,
                inputSize,
                zeroMean,
                false,
                false,
            )
            net.setInput(blob)
            output = net.forward()
            val logits = FloatArray(3)
            output.get(0, 0, logits)
            logits
        } finally {
            output?.release()
            blob?.release()
        }
    }

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        for (entry in models) {
            entry.ortSession?.close()
            entry.ortSession = null
            entry.fallbackNet = null
        }
        resizedMat.release()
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
        const val MODEL_V2_ASSET = "2.7_80x80_MiniFASNetV2.onnx"
        const val MODEL_V1SE_ASSET = "4_0_0_80x80_MiniFASNetV1SE.onnx"
        const val INPUT_SIZE = 80
        const val SCALE_V2 = 2.7f
        const val SCALE_V1SE = 4.0f
        // Yêu cầu điểm Real trung bình >= 0.65 để tránh 1 model (vd V1SE bắt rõ viền màn hình)
        // bị trung bình kéo xuống sát 0.50 rồi bỏ lọt giả mạo.
        const val DEFAULT_REAL_THRESHOLD = 0.65f
        // Tự động nới ngưỡng MiniFASNet theo mức zoom (hỗ trợ tối đa 3.0x):
        // - 1.5x .. <2.2x: hạ xuống 0.55
        // - 2.2x .. 3.0x: hạ xuống 0.48 để bù nhiễu hạt khi zoom số cao
        const val ZOOM_RELAX_TRIGGER_RATIO = 1.48f
        const val ZOOM_RELAXED_REAL_THRESHOLD = 0.55f
        const val ZOOM_HIGH_TRIGGER_RATIO = 2.2f
        const val ZOOM_HIGH_REAL_THRESHOLD = 0.48f
        const val MAX_SAFE_DIGITAL_ZOOM = 3.0f
        // Tỷ lệ bối cảnh tối thiểu để V1SE (scale 4.0) đủ nền xung quanh mặt; nhỏ hơn sẽ chỉ dùng V2
        const val MIN_CONTEXT_SCALE_FOR_V1SE = 2.3f
        // Khi mặt quá sát/zoom lấp > ~65% khung hình (availableScale < 1.50), tạm dừng kết luận Spoof
        const val MIN_CONTEXT_SCALE_FOR_SPOOF = 1.50f

        fun computeAvailableContextScale(srcW: Int, srcH: Int, boxW: Float, boxH: Float): Float {
            if (srcW <= 1 || srcH <= 1) return 1f
            val safeW = max(1f, boxW)
            val safeH = max(1f, boxH)
            return min((srcW - 1).toFloat() / safeW, (srcH - 1).toFloat() / safeH)
        }

        fun isTooCloseForSpoof(
            srcW: Int,
            srcH: Int,
            boxW: Float,
            boxH: Float,
            zoomRatio: Float = 1.0f,
        ): Boolean {
            val ctxScale = computeAvailableContextScale(srcW, srcH, boxW, boxH)
            // Khi đang zoom (1.5x-3.0x) mà mặt gần lấp > 60-62% khung -> thiếu bối cảnh cho MiniFASNet
            val minRequired = when {
                zoomRatio >= ZOOM_HIGH_TRIGGER_RATIO -> 1.68f
                zoomRatio >= 1.25f -> 1.62f
                else -> MIN_CONTEXT_SCALE_FOR_SPOOF
            }
            return ctxScale < minRequired
        }

        fun effectiveRealThresholdForZoom(
            zoomRatio: Float,
            baseThreshold: Float = DEFAULT_REAL_THRESHOLD,
        ): Float {
            return when {
                zoomRatio >= ZOOM_HIGH_TRIGGER_RATIO -> min(baseThreshold, ZOOM_HIGH_REAL_THRESHOLD)
                zoomRatio >= ZOOM_RELAX_TRIGGER_RATIO -> min(baseThreshold, ZOOM_RELAXED_REAL_THRESHOLD)
                else -> baseThreshold
            }
        }

        /**
         * Tính khung cắt mở rộng đúng chuẩn Silent-Face-Anti-Spoofing (_get_new_box).
         */
        fun computeExpandedCropBounds(
            srcW: Int,
            srcH: Int,
            x: Float,
            y: Float,
            boxW: Float,
            boxH: Float,
            scale: Float,
        ): CropBounds {
            val safeBoxW = max(1f, boxW)
            val safeBoxH = max(1f, boxH)
            val maxScale = min((srcH - 1).toFloat() / safeBoxH, (srcW - 1).toFloat() / safeBoxW)
            val effectiveScale = min(maxScale, scale).coerceAtLeast(1f)

            val newW = safeBoxW * effectiveScale
            val newH = safeBoxH * effectiveScale
            val centerX = x + safeBoxW / 2f
            val centerY = y + safeBoxH / 2f

            var left = centerX - newW / 2f
            var top = centerY - newH / 2f
            var right = centerX + newW / 2f
            var bottom = centerY + newH / 2f

            if (left < 0f) {
                right -= left
                left = 0f
            }
            if (top < 0f) {
                bottom -= top
                top = 0f
            }
            if (right > srcW - 1) {
                left -= (right - (srcW - 1))
                right = (srcW - 1).toFloat()
            }
            if (bottom > srcH - 1) {
                top -= (bottom - (srcH - 1))
                bottom = (srcH - 1).toFloat()
            }

            val l = left.toInt().coerceIn(0, srcW - 1)
            val t = top.toInt().coerceIn(0, srcH - 1)
            val r = right.toInt().coerceIn(l, srcW - 1)
            val b = bottom.toInt().coerceIn(t, srcH - 1)
            return CropBounds(left = l, top = t, right = r, bottom = b)
        }

        fun softmax3(l0: Float, l1: Float, l2: Float): FloatArray {
            val maxVal = max(l0, max(l1, l2))
            val e0 = exp((l0 - maxVal).toDouble())
            val e1 = exp((l1 - maxVal).toDouble())
            val e2 = exp((l2 - maxVal).toDouble())
            val sum = e0 + e1 + e2
            if (sum <= 0.0) return floatArrayOf(0f, 1f, 0f)
            return floatArrayOf(
                (e0 / sum).toFloat(),
                (e1 / sum).toFloat(),
                (e2 / sum).toFloat(),
            )
        }

        fun classifyProbabilities(
            paperScore: Float,
            realScore: Float,
            screenScore: Float,
            realThreshold: Float = DEFAULT_REAL_THRESHOLD,
        ): LivenessLabel {
            return if (realScore >= realThreshold && realScore >= paperScore && realScore >= screenScore) {
                LivenessLabel.REAL
            } else if (screenScore >= paperScore) {
                LivenessLabel.SCREEN
            } else {
                LivenessLabel.PAPER
            }
        }
    }
}

/**
 * Chốt kết quả chống giả mạo qua cửa sổ trượt (mặc định 3 frame gần nhất):
 * - Chỉ cảnh báo Giả mạo khi có ít nhất [spoofVotesRequired] (mặc định 2/3) frame báo Spoof
 *   để chống nhấp nháy do rung tay nhẹ.
 */
class SpoofTemporalSmoother(
    private val windowSize: Int = 3,
    private val spoofVotesRequired: Int = 2,
) {
    private val history = ArrayDeque<SpoofResult>(windowSize)

    fun push(raw: SpoofResult): SpoofResult {
        if (history.size >= windowSize) {
            history.removeFirst()
        }
        history.addLast(raw)

        val count = history.size
        val spoofVotes = history.count { !it.isReal }
        val avgReal = history.sumOf { it.realScore.toDouble() }.toFloat() / count
        val avgPaper = history.sumOf { it.paperScore.toDouble() }.toFloat() / count
        val avgScreen = history.sumOf { it.screenScore.toDouble() }.toFloat() / count

        val isSpoof = spoofVotes >= spoofVotesRequired
        val label = if (!isSpoof) {
            LivenessLabel.REAL
        } else if (avgScreen >= avgPaper) {
            LivenessLabel.SCREEN
        } else {
            LivenessLabel.PAPER
        }
        return SpoofResult(
            isReal = !isSpoof,
            label = label,
            realScore = avgReal,
            paperScore = avgPaper,
            screenScore = avgScreen,
            spoofMs = raw.spoofMs,
        )
    }

    fun reset() {
        history.clear()
    }
}
