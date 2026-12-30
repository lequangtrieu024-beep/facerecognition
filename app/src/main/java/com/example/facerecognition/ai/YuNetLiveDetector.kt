package com.example.facerecognition.ai

import android.content.Context
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 5 điểm mốc khuôn mặt từ YuNet (hệ tọa độ ảnh gốc).
 */
data class FaceLandmarks(
    val rightEyeX: Float,
    val rightEyeY: Float,
    val leftEyeX: Float,
    val leftEyeY: Float,
    val noseX: Float,
    val noseY: Float,
    val rightMouthX: Float,
    val rightMouthY: Float,
    val leftMouthX: Float,
    val leftMouthY: Float,
)

data class FaceBox(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val score: Float,
    val landmarks: FaceLandmarks? = null,
)

data class DetectResult(
    val faces: List<FaceBox>,
    val frameWidth: Int,
    val frameHeight: Int,
    val detectMs: Double,
    val bgrMat: Mat? = null,
    val firstFaceRow: Mat? = null,
    val faceRows: List<Mat> = emptyList(),
) {
    /**
     * Giải phóng an toàn tất cả Mat hàng khuôn mặt (tránh giải phóng trùng firstFaceRow).
     */
    fun releaseRows() {
        val released = HashSet<Mat>(faceRows.size + 1)
        for (row in faceRows) {
            if (released.add(row)) row.release()
        }
        val first = firstFaceRow
        if (first != null && released.add(first)) {
            first.release()
        }
    }
}

class YuNetLiveDetector(
    context: Context,
    modelAssetName: String = "face_detection_yunet_2023mar.onnx",
    scoreThreshold: Float = 0.65f,
    nmsThreshold: Float = 0.3f,
    topK: Int = 5000,
    maxInputSide: Int = 416,
    private val maxTrackedRows: Int = 3,
) {
    private val lock = Any()
    private var isReleased = false
    private var maxInputSide: Int = maxInputSide.coerceIn(240, 640)
    private val detector: FaceDetectorYN
    private val bgrMat = Mat()
    private val resizedBgrMat = Mat()
    private val facesMat = Mat()
    private var lastW = -1
    private var lastH = -1

    init {
        val modelFile = copyAssetIfNeeded(context, modelAssetName)
        detector = FaceDetectorYN.create(
            modelFile.absolutePath,
            "",
            Size(maxInputSide.toDouble(), maxInputSide.toDouble()),
            scoreThreshold,
            nmsThreshold,
            topK
        )
    }

    fun setMaxInputSide(newMaxInputSide: Int) = synchronized(lock) {
        maxInputSide = newMaxInputSide.coerceIn(240, 640)
    }

    fun detect(rgbaMat: Mat): DetectResult = synchronized(lock) {
        if (isReleased) return DetectResult(emptyList(), rgbaMat.cols(), rgbaMat.rows(), 0.0)
        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
        return detectBgrLocked(bgrMat)
    }

    /**
     * Phát hiện khuôn mặt trực tiếp trên ảnh BGR.
     * Tự động thu nhỏ đầu vào theo [maxInputSide], sắp xếp khuôn mặt theo diện tích giảm dần
     * (gần/lớn nhất lên đầu) và quy đổi ngược bbox + 5 landmarks cho tối đa [maxTrackedRows] mặt.
     */
    fun detectBgr(inputBgr: Mat): DetectResult = synchronized(lock) {
        if (isReleased) return DetectResult(emptyList(), inputBgr.cols(), inputBgr.rows(), 0.0)
        return detectBgrLocked(inputBgr)
    }

    private fun detectBgrLocked(inputBgr: Mat): DetectResult {
        val startNs = System.nanoTime()

        val origW = inputBgr.cols()
        val origH = inputBgr.rows()
        val maxSide = max(origW, origH)
        val scale = if (maxSide > maxInputSide && maxSide > 0) {
            min(1.0f, maxInputSide.toFloat() / maxSide.toFloat())
        } else {
            1.0f
        }

        val detectInput: Mat
        val detW: Int
        val detH: Int
        if (scale < 1.0f) {
            detW = (origW * scale).roundToInt().coerceAtLeast(1)
            detH = (origH * scale).roundToInt().coerceAtLeast(1)
            Imgproc.resize(
                inputBgr,
                resizedBgrMat,
                Size(detW.toDouble(), detH.toDouble()),
                0.0,
                0.0,
                Imgproc.INTER_LINEAR
            )
            detectInput = resizedBgrMat
        } else {
            detW = origW
            detH = origH
            detectInput = inputBgr
        }

        if (detW != lastW || detH != lastH) {
            detector.inputSize = Size(detW.toDouble(), detH.toDouble())
            lastW = detW
            lastH = detH
        }

        detector.detect(detectInput, facesMat)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        val invScaleX = origW.toFloat() / detW.toFloat()
        val invScaleY = origH.toFloat() / detH.toFloat()

        val rowCount = facesMat.rows()
        val parsed = ArrayList<Pair<FaceBox, Int>>(rowCount)
        val faceRows = ArrayList<Mat>(min(rowCount, maxTrackedRows))

        if (rowCount > 0) {
            val cols = facesMat.cols() // 15 cột: [x, y, w, h, 5*(lx, ly), score]
            val allData = FloatArray(rowCount * cols)
            facesMat.get(0, 0, allData)

            for (i in 0 until rowCount) {
                val base = i * cols
                val x = allData[base] * invScaleX
                val y = allData[base + 1] * invScaleY
                val bw = allData[base + 2] * invScaleX
                val bh = allData[base + 3] * invScaleY
                val score = allData[base + 14]
                val landmarks = if (cols >= 15) {
                    FaceLandmarks(
                        rightEyeX = allData[base + 4] * invScaleX,
                        rightEyeY = allData[base + 5] * invScaleY,
                        leftEyeX = allData[base + 6] * invScaleX,
                        leftEyeY = allData[base + 7] * invScaleY,
                        noseX = allData[base + 8] * invScaleX,
                        noseY = allData[base + 9] * invScaleY,
                        rightMouthX = allData[base + 10] * invScaleX,
                        rightMouthY = allData[base + 11] * invScaleY,
                        leftMouthX = allData[base + 12] * invScaleX,
                        leftMouthY = allData[base + 13] * invScaleY,
                    )
                } else {
                    null
                }
                parsed.add(FaceBox(x, y, bw, bh, score, landmarks) to i)
            }

            // Sắp xếp mặt lớn nhất (gần camera nhất) lên đầu
            parsed.sortByDescending { (box, _) -> box.width * box.height }

            if (cols >= 15) {
                val limit = min(parsed.size, maxTrackedRows)
                for (rank in 0 until limit) {
                    val srcIdx = parsed[rank].second
                    val base = srcIdx * cols
                    val scaledRow = FloatArray(cols)
                    for (c in 0 until 14) {
                        val factor = if (c % 2 == 0) invScaleX else invScaleY
                        scaledRow[c] = allData[base + c] * factor
                    }
                    scaledRow[14] = allData[base + 14]
                    for (c in 15 until cols) {
                        scaledRow[c] = allData[base + c]
                    }
                    faceRows.add(
                        Mat(1, cols, CvType.CV_32FC1).apply {
                            put(0, 0, scaledRow)
                        }
                    )
                }
            }
        }

        val sortedFaces = parsed.map { it.first }
        return DetectResult(
            faces = sortedFaces,
            frameWidth = origW,
            frameHeight = origH,
            detectMs = elapsedMs,
            bgrMat = inputBgr,
            firstFaceRow = faceRows.firstOrNull(),
            faceRows = faceRows,
        )
    }

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        bgrMat.release()
        resizedBgrMat.release()
        facesMat.release()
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
