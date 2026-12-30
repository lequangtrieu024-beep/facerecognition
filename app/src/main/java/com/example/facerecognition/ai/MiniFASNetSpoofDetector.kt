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
 * Suy luận chống giả mạo thụ động (Passive Anti-Spoofing) bằng OpenCV DNN.
 * Kết hợp 2 mô hình ONNX từ Silent-Face-Anti-Spoofing (Apache-2.0):
 * - 2.7_80x80_MiniFASNetV2.onnx (scale = 2.7): tập trung khuôn mặt + viền gần
 * - 4_0_0_80x80_MiniFASNetV1SE.onnx (scale = 4.0): mở rộng bối cảnh tay cầm / viền màn hình
 *
 * Tiền xử lý xác minh từ repo QingHeYang/Silent-Face-Anti-Spoofing-onnx (test.py):
 * - Kích thước 80x80, giữ nguyên BGR (swapRB = false)
 * - Thang đo [0, 255] (scalefactor = 1.0, mean = 0)
 * - 3 lớp đầu ra: 0 = Paper/Print, 1 = Real Face, 2 = Screen/Replay
 */
class MiniFASNetSpoofDetector(
    context: Context,
    useDualModel: Boolean = true,
    private val realThreshold: Float = DEFAULT_REAL_THRESHOLD,
) {
    private data class ModelEntry(
        val net: Net,
        val scale: Float,
        val name: String,
    )

    private val lock = Any()
    private var isReleased = false
    private val models: List<ModelEntry>
    private val resizedMat = Mat()
    private val inputSize = Size(INPUT_SIZE.toDouble(), INPUT_SIZE.toDouble())
    private val zeroMean = Scalar(0.0, 0.0, 0.0)

    init {
        val loaded = ArrayList<ModelEntry>(2)
        val v2File = copyAssetIfNeeded(context, MODEL_V2_ASSET)
        val v2Net = Dnn.readNetFromONNX(v2File.absolutePath)
        loaded.add(ModelEntry(net = v2Net, scale = SCALE_V2, name = "V2"))

        if (useDualModel) {
            val v1seFile = copyAssetIfNeeded(context, MODEL_V1SE_ASSET)
            val v1seNet = Dnn.readNetFromONNX(v1seFile.absolutePath)
            loaded.add(ModelEntry(net = v1seNet, scale = SCALE_V1SE, name = "V1SE"))
        }
        models = loaded
        Log.i("SpoofDet", "Loaded ${models.size} MiniFASNet ONNX model(s): ${models.joinToString { "${it.name}(x${it.scale})" }}")
    }

    fun predict(bgrMat: Mat, face: FaceBox): SpoofResult = synchronized(lock) {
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

        for (entry in models) {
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
            var blob: Mat? = null
            var output: Mat? = null
            try {
                Imgproc.resize(crop, resizedMat, inputSize, 0.0, 0.0, Imgproc.INTER_LINEAR)
                blob = Dnn.blobFromImage(
                    resizedMat,
                    1.0, // thang [0, 255] theo Silent-Face-Anti-Spoofing
                    inputSize,
                    zeroMean,
                    false, // giữ nguyên BGR
                    false,
                )
                entry.net.setInput(blob)
                output = entry.net.forward()
                val logits = FloatArray(3)
                output.get(0, 0, logits)
                val probs = softmax3(logits[0], logits[1], logits[2])
                sumPaper += probs[0]
                sumReal += probs[1]
                sumScreen += probs[2]
                validModels++
            } catch (e: Exception) {
                Log.e("SpoofDet", "Inference failed for ${entry.name}", e)
            } finally {
                output?.release()
                blob?.release()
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
        val label = classifyProbabilities(avgPaper, avgReal, avgScreen, realThreshold)

        Log.d(
            "SpoofDet",
            "AVG -> label=${label.debugName} | real=%.3f paper=%.3f screen=%.3f (th=%.2f, %.1f ms)".format(
                avgReal, avgPaper, avgScreen, realThreshold, elapsedMs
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

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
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

            val iLeft = left.toInt().coerceIn(0, max(0, srcW - 2))
            val iTop = top.toInt().coerceIn(0, max(0, srcH - 2))
            val iRight = right.toInt().coerceIn(iLeft + 1, srcW - 1)
            val iBottom = bottom.toInt().coerceIn(iTop + 1, srcH - 1)
            return CropBounds(left = iLeft, top = iTop, right = iRight, bottom = iBottom)
        }

        fun softmax3(l0: Float, l1: Float, l2: Float): FloatArray {
            val maxVal = max(l0, max(l1, l2))
            val e0 = exp((l0 - maxVal).toDouble())
            val e1 = exp((l1 - maxVal).toDouble())
            val e2 = exp((l2 - maxVal).toDouble())
            val sum = (e0 + e1 + e2).coerceAtLeast(1e-12)
            return floatArrayOf((e0 / sum).toFloat(), (e1 / sum).toFloat(), (e2 / sum).toFloat())
        }

        fun classifyProbabilities(
            paperScore: Float,
            realScore: Float,
            screenScore: Float,
            realThreshold: Float = DEFAULT_REAL_THRESHOLD,
        ): LivenessLabel {
            return when {
                realScore >= realThreshold && realScore >= paperScore && realScore >= screenScore -> LivenessLabel.REAL
                screenScore >= paperScore -> LivenessLabel.SCREEN
                else -> LivenessLabel.PAPER
            }
        }
    }
}

/**
 * Làm mượt kết quả liveness qua cửa sổ trượt 3 frame (Temporal Smoothing):
 * chỉ cảnh báo Giả mạo khi >= 2/3 frame gần nhất báo spoof, tránh nhấp nháy do rung tay nhẹ.
 */
class SpoofTemporalSmoother(
    private val windowSize: Int = 3,
    private val spoofVotesRequired: Int = 2,
) {
    private val history = ArrayDeque<SpoofResult>(windowSize)

    fun push(result: SpoofResult): SpoofResult {
        if (history.size >= windowSize) {
            history.removeFirst()
        }
        history.addLast(result)

        val count = history.size
        val avgReal = history.sumOf { it.realScore.toDouble() }.toFloat() / count
        val avgPaper = history.sumOf { it.paperScore.toDouble() }.toFloat() / count
        val avgScreen = history.sumOf { it.screenScore.toDouble() }.toFloat() / count
        val spoofVotes = history.count { !it.isReal }

        val isSpoof = (count >= spoofVotesRequired && spoofVotes >= spoofVotesRequired) ||
            (count == 1 && !result.isReal)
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
            spoofMs = result.spoofMs,
        )
    }

    fun reset() {
        history.clear()
    }
}
