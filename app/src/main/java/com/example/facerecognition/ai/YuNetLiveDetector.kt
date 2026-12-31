package com.example.facerecognition.ai

import android.content.Context
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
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
    maxInputSide: Int = 480,
    private val maxTrackedRows: Int = 5,
    initialHighResRoi: Boolean = true,
) {
    private val lock = Any()
    private var isReleased = false
    private var maxInputSide: Int = maxInputSide.coerceIn(240, 640)
    private var highResRoiEnabled: Boolean = initialHighResRoi
    private val detector: FaceDetectorYN
    private val roiDetector: FaceDetectorYN
    private val bgrMat = Mat()
    private val resizedBgrMat = Mat()
    private val roiCropMat = Mat()
    private val facesMat = Mat()
    private val roiFacesMat = Mat()
    private var lastW = -1
    private var lastH = -1
    private var lastRoiW = -1
    private var lastRoiH = -1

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
        // Bộ detect phụ chuyên tinh chỉnh 5 landmarks ở độ phân giải gốc (High-Res ROI) cho mặt nhỏ 20-88px
        roiDetector = FaceDetectorYN.create(
            modelFile.absolutePath,
            "",
            Size(160.0, 160.0),
            scoreThreshold,
            nmsThreshold,
            200
        )
    }

    fun setMaxInputSide(newMaxInputSide: Int) = synchronized(lock) {
        maxInputSide = newMaxInputSide.coerceIn(240, 640)
    }

    fun setHighResRoiEnabled(enabled: Boolean) = synchronized(lock) {
        highResRoiEnabled = enabled
    }

    fun detect(rgbaMat: Mat): DetectResult = synchronized(lock) {
        if (isReleased) return DetectResult(emptyList(), rgbaMat.cols(), rgbaMat.rows(), 0.0)
        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)
        return detectBgrLocked(bgrMat)
    }

    /**
     * Phát hiện khuôn mặt trực tiếp trên ảnh BGR.
     * - Tự động thu nhỏ đầu vào theo [maxInputSide] (320 / 384 / 480 px thích ứng nhiệt).
     * - Khi [highResRoiEnabled] bật và ảnh gốc lớn hơn ảnh detect: tự crop ROI độ phân giải gốc
     *   quanh tối đa 2 khuôn mặt nhỏ (< 88 px) để tinh chỉnh bbox + 5 landmarks cho SFace chính xác hơn.
     * - Sắp xếp khuôn mặt theo diện tích giảm dần và xuất tối đa [maxTrackedRows] faceRow.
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

        val invScaleX = origW.toFloat() / detW.toFloat()
        val invScaleY = origH.toFloat() / detH.toFloat()

        val rowCount = facesMat.rows()
        val parsed = ArrayList<Pair<FaceBox, FloatArray>>(rowCount)
        val faceRows = ArrayList<Mat>(min(rowCount, maxTrackedRows))

        if (rowCount > 0) {
            val cols = facesMat.cols() // 15 cột: [x, y, w, h, 5*(lx, ly), score]
            val allData = FloatArray(rowCount * cols)
            facesMat.get(0, 0, allData)

            for (i in 0 until rowCount) {
                val base = i * cols
                val scaledRow = FloatArray(cols)
                val limitCoord = min(14, cols)
                for (c in 0 until limitCoord) {
                    val factor = if (c % 2 == 0) invScaleX else invScaleY
                    scaledRow[c] = allData[base + c] * factor
                }
                for (c in limitCoord until cols) {
                    scaledRow[c] = allData[base + c]
                }
                val box = rowArrayToFaceBox(scaledRow)
                parsed.add(box to scaledRow)
            }

            // Sắp xếp mặt lớn nhất (gần camera nhất) lên đầu
            parsed.sortByDescending { (box, _) -> box.width * box.height }

            // High-Res ROI Pass 2: tinh chỉnh 5 landmarks ở độ phân giải gốc cho mặt nhỏ (< 88px)
            if (highResRoiEnabled && scale < 0.99f && cols >= 15) {
                var refinedCount = 0
                val limit = min(parsed.size, maxTrackedRows)
                for (rank in 0 until limit) {
                    if (refinedCount >= MAX_ROI_REFINEMENTS_PER_FRAME) break
                    val (coarseBox, _) = parsed[rank]
                    if (coarseBox.width >= HIGH_RES_ROI_MIN_FACE_WIDTH_PX &&
                        coarseBox.width < HIGH_RES_ROI_MAX_FACE_WIDTH_PX
                    ) {
                        val refined = refineSmallFaceInFullRes(inputBgr, coarseBox, cols)
                        if (refined != null) {
                            parsed[rank] = refined
                        }
                        refinedCount++
                    }
                }
            }

            if (cols >= 15) {
                val limit = min(parsed.size, maxTrackedRows)
                for (rank in 0 until limit) {
                    val rowData = parsed[rank].second
                    faceRows.add(
                        Mat(1, cols, CvType.CV_32FC1).apply {
                            put(0, 0, rowData)
                        }
                    )
                }
            }
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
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

    /**
     * Cắt vùng ROI có lề mở rộng quanh khuôn mặt nhỏ trực tiếp từ [inputBgr] full-res
     * và chạy YuNet cục bộ (~4-8 ms) để tinh chỉnh bbox + 5 landmarks cho SFace.
     */
    private fun refineSmallFaceInFullRes(
        inputBgr: Mat,
        coarseBox: FaceBox,
        expectedCols: Int,
    ): Pair<FaceBox, FloatArray>? {
        val origW = inputBgr.cols()
        val origH = inputBgr.rows()
        val bounds = computeHighResRoiBounds(coarseBox, origW, origH)
        if (bounds.width < 32 || bounds.height < 32) return null

        val roiRect = Rect(bounds.left, bounds.top, bounds.width, bounds.height)
        val roiSubMat = inputBgr.submat(roiRect)
        try {
            // Sao chép sang buffer liên tục (contiguous) để FaceDetectorYN đọc đúng stride trên mọi bản OpenCV
            roiSubMat.copyTo(roiCropMat)
            if (bounds.width != lastRoiW || bounds.height != lastRoiH) {
                roiDetector.inputSize = Size(bounds.width.toDouble(), bounds.height.toDouble())
                lastRoiW = bounds.width
                lastRoiH = bounds.height
            }
            roiDetector.detect(roiCropMat, roiFacesMat)
            val n = roiFacesMat.rows()
            val cols = roiFacesMat.cols()
            if (n <= 0 || cols < 15) return null

            val roiData = FloatArray(n * cols)
            roiFacesMat.get(0, 0, roiData)

            var bestPair: Pair<FaceBox, FloatArray>? = null
            var bestIoU = 0.30f
            for (i in 0 until n) {
                val base = i * cols
                val mappedRow = FloatArray(expectedCols)
                val copyCols = min(cols, expectedCols)
                for (c in 0 until min(14, copyCols)) {
                    val v = roiData[base + c]
                    mappedRow[c] = when {
                        c == 0 -> v + bounds.left
                        c == 1 -> v + bounds.top
                        c == 2 || c == 3 -> v
                        c % 2 == 0 -> v + bounds.left
                        else -> v + bounds.top
                    }
                }
                for (c in 14 until copyCols) {
                    mappedRow[c] = roiData[base + c]
                }
                val candidateBox = rowArrayToFaceBox(mappedRow)
                val iou = computeFaceIoU(coarseBox, candidateBox)
                if (iou > bestIoU) {
                    bestIoU = iou
                    bestPair = candidateBox to mappedRow
                }
            }
            return bestPair
        } finally {
            roiSubMat.release()
        }
    }

    private fun rowArrayToFaceBox(row: FloatArray): FaceBox {
        val landmarks = if (row.size >= 15) {
            FaceLandmarks(
                rightEyeX = row[4],
                rightEyeY = row[5],
                leftEyeX = row[6],
                leftEyeY = row[7],
                noseX = row[8],
                noseY = row[9],
                rightMouthX = row[10],
                rightMouthY = row[11],
                leftMouthX = row[12],
                leftMouthY = row[13],
            )
        } else {
            null
        }
        val score = if (row.size >= 15) row[14] else 0f
        return FaceBox(
            x = row[0],
            y = row[1],
            width = row[2],
            height = row[3],
            score = score,
            landmarks = landmarks,
        )
    }

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        bgrMat.release()
        resizedBgrMat.release()
        roiCropMat.release()
        facesMat.release()
        roiFacesMat.release()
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
        private const val HIGH_RES_ROI_MIN_FACE_WIDTH_PX = 16f
        private const val HIGH_RES_ROI_MAX_FACE_WIDTH_PX = 68f
        private const val MAX_ROI_REFINEMENTS_PER_FRAME = 1

        /**
         * Tính khung crop ROI quanh khuôn mặt nhỏ trên ảnh full-res (mở rộng [expandScale] lần,
         * giữ kích thước trong [minSide]..[maxSide] để chạy YuNet cục bộ chỉ tốn ~4-8 ms).
         */
        fun computeHighResRoiBounds(
            face: FaceBox,
            imgW: Int,
            imgH: Int,
            expandScale: Float = 2.6f,
            minSide: Int = 96,
            maxSide: Int = 256,
        ): CropBounds {
            val safeW = imgW.coerceAtLeast(1)
            val safeH = imgH.coerceAtLeast(1)
            val cx = face.x + face.width * 0.5f
            val cy = face.y + face.height * 0.5f
            val side = (max(face.width, face.height) * expandScale)
                .roundToInt()
                .coerceIn(minSide, maxSide)
                .coerceAtMost(min(safeW, safeH))
            val half = side / 2
            val left = (cx.roundToInt() - half).coerceIn(0, (safeW - side).coerceAtLeast(0))
            val top = (cy.roundToInt() - half).coerceIn(0, (safeH - side).coerceAtLeast(0))
            val right = (left + side - 1).coerceIn(left, safeW - 1)
            val bottom = (top + side - 1).coerceIn(top, safeH - 1)
            return CropBounds(left = left, top = top, right = right, bottom = bottom)
        }
    }
}
