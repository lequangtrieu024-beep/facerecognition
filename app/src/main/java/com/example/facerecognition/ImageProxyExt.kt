package com.example.facerecognition

import androidx.camera.core.ImageProxy
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * Tiền xử lý khung hình tái sử dụng bộ đệm để tránh cấp phát ByteArray/Mat mỗi frame
 * và chuyển trực tiếp YUV_420_888 -> BGR (xử lý chuẩn rowStride & pixelStride cho mọi độ phân giải).
 * Dùng tuần tự trên 1 luồng phân tích (single-thread executor).
 */
class FramePreprocessor {
    private val lock = Any()
    private var isReleased = false
    private var nv21Buffer = ByteArray(0)
    private var yRowScratch = ByteArray(0)
    private var uRowScratch = ByteArray(0)
    private var vRowScratch = ByteArray(0)
    private var yuvMat = Mat()
    private val bgrMat = Mat()
    private val rotatedMat = Mat()

    fun processToBgr(imageProxy: ImageProxy, isFrontCamera: Boolean): Mat? = synchronized(lock) {
        if (isReleased) return null

        val width = imageProxy.width
        val height = imageProxy.height
        val ySize = width * height
        val nv21Size = ySize + (width * height) / 2
        if (nv21Buffer.size != nv21Size) {
            nv21Buffer = ByteArray(nv21Size)
        }

        val yPlane = imageProxy.planes[0]
        val uPlane = imageProxy.planes[1]
        val vPlane = imageProxy.planes[2]

        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        yBuffer.rewind()
        uBuffer.rewind()
        vBuffer.rewind()

        // 1. Copy kênh Y có xét rowStride & pixelStride
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        if (yRowStride == width && yPixelStride == 1 && yBuffer.remaining() >= ySize) {
            yBuffer.get(nv21Buffer, 0, ySize)
        } else {
            if (yRowScratch.size < yRowStride) {
                yRowScratch = ByteArray(yRowStride)
            }
            for (row in 0 until height) {
                val readLen = minOf(yRowStride, yBuffer.remaining())
                if (readLen <= 0) break
                yBuffer.get(yRowScratch, 0, readLen)
                val dstRowOffset = row * width
                if (yPixelStride == 1) {
                    System.arraycopy(yRowScratch, 0, nv21Buffer, dstRowOffset, minOf(width, readLen))
                } else {
                    for (col in 0 until width) {
                        val srcIdx = col * yPixelStride
                        nv21Buffer[dstRowOffset + col] = if (srcIdx < readLen) yRowScratch[srcIdx] else 0
                    }
                }
            }
        }

        // 2. Ghép kênh V, U xen kẽ theo chuẩn NV21 (tương thích cả I420, NV12, NV21 & padding stride)
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        if (uRowScratch.size < uRowStride) uRowScratch = ByteArray(uRowStride)
        if (vRowScratch.size < vRowStride) vRowScratch = ByteArray(vRowStride)

        var outPos = ySize
        val requiredV = (chromaWidth - 1) * vPixelStride + 1
        val requiredU = (chromaWidth - 1) * uPixelStride + 1
        repeat(chromaHeight) {
            val vReadLen = minOf(vRowStride, vBuffer.remaining())
            val uReadLen = minOf(uRowStride, uBuffer.remaining())
            if (vReadLen > 0) vBuffer.get(vRowScratch, 0, vReadLen)
            if (uReadLen > 0) uBuffer.get(uRowScratch, 0, uReadLen)
            if (vReadLen >= requiredV && uReadLen >= requiredU) {
                var vIdx = 0
                var uIdx = 0
                repeat(chromaWidth) {
                    nv21Buffer[outPos++] = vRowScratch[vIdx]
                    nv21Buffer[outPos++] = uRowScratch[uIdx]
                    vIdx += vPixelStride
                    uIdx += uPixelStride
                }
            } else {
                for (col in 0 until chromaWidth) {
                    val vIdx = col * vPixelStride
                    val uIdx = col * uPixelStride
                    nv21Buffer[outPos++] = if (vIdx < vReadLen) vRowScratch[vIdx] else 128.toByte()
                    nv21Buffer[outPos++] = if (uIdx < uReadLen) uRowScratch[uIdx] else 128.toByte()
                }
            }
        }

        val yuvRows = height + (height / 2)
        if (yuvMat.rows() != yuvRows || yuvMat.cols() != width || yuvMat.type() != CvType.CV_8UC1) {
            yuvMat.release()
            yuvMat = Mat(yuvRows, width, CvType.CV_8UC1)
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

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        yuvMat.release()
        bgrMat.release()
        rotatedMat.release()
    }
}
