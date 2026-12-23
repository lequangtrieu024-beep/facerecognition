package com.example.facerecognition

import androidx.camera.core.ImageProxy
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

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