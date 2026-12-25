package com.example.facerecognition

import androidx.camera.core.ImageProxy
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * Tiền xử lý khung hình tái sử dụng bộ đệm để tránh cấp phát ByteArray/Mat mỗi frame
 * và chuyển trực tiếp YUV_420_888 -> BGR (bỏ bước RGBA trung gian).
 * Dùng tuần tự trên 1 luồng phân tích (single-thread executor).
 */
class FramePreprocessor {
    private var nv21Buffer = ByteArray(0)
    private var yuvMat = Mat()
    private val bgrMat = Mat()
    private val rotatedMat = Mat()

    fun processToBgr(imageProxy: ImageProxy, isFrontCamera: Boolean): Mat {
        val yBuffer = imageProxy.planes[0].buffer
        val uBuffer = imageProxy.planes[1].buffer
        val vBuffer = imageProxy.planes[2].buffer

        val ySize = yBuffer.remaining()
        val uSize = uBuffer.remaining()
        val vSize = vBuffer.remaining()
        val totalSize = ySize + uSize + vSize

        if (nv21Buffer.size != totalSize) {
            nv21Buffer = ByteArray(totalSize)
        }
        yBuffer.get(nv21Buffer, 0, ySize)
        vBuffer.get(nv21Buffer, ySize, vSize)
        uBuffer.get(nv21Buffer, ySize + vSize, uSize)

        val yuvRows = imageProxy.height + imageProxy.height / 2
        val yuvCols = imageProxy.width
        if (yuvMat.rows() != yuvRows || yuvMat.cols() != yuvCols || yuvMat.type() != CvType.CV_8UC1) {
            yuvMat.release()
            yuvMat = Mat(yuvRows, yuvCols, CvType.CV_8UC1)
        }
        yuvMat.put(0, 0, nv21Buffer)

        // Chuyển trực tiếp sang BGR (3 kênh thay vì RGBA 4 kênh)
        Imgproc.cvtColor(yuvMat, bgrMat, Imgproc.COLOR_YUV2BGR_NV21)

        when (imageProxy.imageInfo.rotationDegrees) {
            90 -> Core.rotate(bgrMat, rotatedMat, Core.ROTATE_90_CLOCKWISE)
            180 -> Core.rotate(bgrMat, rotatedMat, Core.ROTATE_180)
            270 -> Core.rotate(bgrMat, rotatedMat, Core.ROTATE_90_COUNTERCLOCKWISE)
            else -> bgrMat.copyTo(rotatedMat)
        }

        if (isFrontCamera) {
            Core.flip(rotatedMat, rotatedMat, 1) // Lật ngang (mirror) cho camera trước
        }
        return rotatedMat
    }

    fun release() {
        yuvMat.release()
        bgrMat.release()
        rotatedMat.release()
    }
}

fun ImageProxy.toRotatedRgbaMat(isFrontCamera: Boolean): Mat {
    val yBuffer = planes[0].buffer
    val uBuffer = planes[1].buffer
    val vBuffer = planes[2].buffer

    val ySize = yBuffer.remaining()
    val uSize = uBuffer.remaining()
    val vSize = vBuffer.remaining()

    val nv21 = ByteArray(ySize + uSize + vSize)
    yBuffer.get(nv21, 0, ySize)
    vBuffer.get(nv21, ySize, vSize)
    uBuffer.get(nv21, ySize + vSize, uSize)

    val yuvMat = Mat(height + height / 2, width, CvType.CV_8UC1)
    yuvMat.put(0, 0, nv21)

    val rgbaMat = Mat()
    Imgproc.cvtColor(yuvMat, rgbaMat, Imgproc.COLOR_YUV2RGBA_NV21)
    yuvMat.release()

    val rotated = Mat()
    when (imageInfo.rotationDegrees) {
        90 -> Core.rotate(rgbaMat, rotated, Core.ROTATE_90_CLOCKWISE)
        180 -> Core.rotate(rgbaMat, rotated, Core.ROTATE_180)
        270 -> Core.rotate(rgbaMat, rotated, Core.ROTATE_90_COUNTERCLOCKWISE)
        else -> rgbaMat.copyTo(rotated)
    }
    rgbaMat.release()

    if (isFrontCamera) {
        Core.flip(rotated, rotated, 1) // Lật ngang (mirror) cho camera trước
    }
    return rotated
}