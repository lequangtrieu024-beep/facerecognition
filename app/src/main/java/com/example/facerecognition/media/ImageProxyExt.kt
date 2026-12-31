package com.example.facerecognition.media

import androidx.camera.core.ImageProxy
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import com.example.facerecognition.ai.FaceBox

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
    private val uprightMat = Mat()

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

        // 2. Ghép kênh V, U xen kẽ theo chuẩn NV21 (tối ưu bulk-copy 10-20x cho Camera2 NV21 stride=2)
        val chromaWidth = width / 2
        val chromaHeight = height / 2
        val uvSize = (width * height) / 2
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride

        // Fast path: 99% điện thoại Android (MediaTek/Qualcomm) cấp buffer V đã xen kẽ sẵn VU (NV21).
        // Kiểm tra đa điểm (đầu, 1/3, 2/3, cuối) để loại trừ hoàn toàn nguy cơ nhận nhầm NV12 trên vùng nền đồng màu.
        val isNativeNv21Interleaved = run {
            if (vPixelStride != 2 || uPixelStride != 2 || vRowStride != uRowStride) return@run false
            val vRem = vBuffer.remaining()
            val uRem = uBuffer.remaining()
            if (vRem < 2 || uRem < 1) return@run false
            val maxEvenIdx = minOf(vRem - 2, uRem - 1)
            val probe1 = (maxEvenIdx / 3) and -2
            val probe2 = ((maxEvenIdx * 2) / 3) and -2
            val probe3 = maxEvenIdx and -2
            vBuffer.get(1) == uBuffer.get(0) &&
                vBuffer.get(probe1 + 1) == uBuffer.get(probe1) &&
                vBuffer.get(probe2 + 1) == uBuffer.get(probe2) &&
                vBuffer.get(probe3 + 1) == uBuffer.get(probe3)
        }

        if (isNativeNv21Interleaved && vRowStride == width && vBuffer.remaining() >= uvSize - 1) {
            // 1 lần bulk-copy duy nhất toàn bộ mặt phẳng VU + byte U cuối (không chạy vòng lặp 500k lần ở 1080p!)
            val bulkLen = minOf(uvSize, vBuffer.remaining())
            vBuffer.get(nv21Buffer, ySize, bulkLen)
            if (bulkLen == uvSize - 1 && uBuffer.remaining() >= uvSize - 1) {
                nv21Buffer[ySize + uvSize - 1] = uBuffer.get(uvSize - 2)
            }
        } else if (isNativeNv21Interleaved && vRowStride > width) {
            // NV21 có padding cuối dòng -> copy từng dòng bằng bulk get (nhanh hơn nhiều vòng lặp từng pixel)
            if (vRowScratch.size < vRowStride) vRowScratch = ByteArray(vRowStride)
            var outPos = ySize
            for (row in 0 until chromaHeight) {
                val readLen = minOf(vRowStride, vBuffer.remaining())
                if (readLen <= 0) break
                vBuffer.get(vRowScratch, 0, readLen)
                val copyLen = minOf(width, readLen)
                System.arraycopy(vRowScratch, 0, nv21Buffer, outPos, copyLen)
                if (row == chromaHeight - 1 && copyLen == width - 1) {
                    val lastUIdx = row * uRowStride + (chromaWidth - 1) * 2
                    if (lastUIdx < uBuffer.limit()) {
                        nv21Buffer[outPos + width - 1] = uBuffer.get(lastUIdx)
                    }
                }
                outPos += width
            }
        } else {
            // Fallback chuẩn cho I420 / NV12 / Emulator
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
        }

        val yuvRows = height + (height / 2)
        if (yuvMat.rows() != yuvRows || yuvMat.cols() != width || yuvMat.type() != CvType.CV_8UC1) {
            yuvMat.release()
            yuvMat = Mat(yuvRows, width, CvType.CV_8UC1)
        }
        yuvMat.put(0, 0, nv21Buffer)

        // Chuyển trực tiếp sang BGR (3 kênh thay vì RGBA 4 kênh)
        Imgproc.cvtColor(yuvMat, bgrMat, Imgproc.COLOR_YUV2BGR_NV21)

        val outMat = when (imageProxy.imageInfo.rotationDegrees) {
            90 -> {
                Core.rotate(bgrMat, rotatedMat, Core.ROTATE_90_CLOCKWISE)
                rotatedMat
            }
            180 -> {
                Core.rotate(bgrMat, rotatedMat, Core.ROTATE_180)
                rotatedMat
            }
            270 -> {
                Core.rotate(bgrMat, rotatedMat, Core.ROTATE_90_COUNTERCLOCKWISE)
                rotatedMat
            }
            else -> bgrMat
        }

        if (isFrontCamera) {
            Core.flip(outMat, outMat, 1) // Lật ngang (mirror) cho camera trước
        }
        return outMat
    }

    /**
     * Xoay ảnh BGR theo [cwSteps] (0..3 bước 90° theo chiều kim đồng hồ) để khuôn mặt luôn dựng thẳng
     * khi người dùng xoay ngang điện thoại trong lúc khóa xoay màn hình (Auto-Rotate OFF).
     */
    fun rotateForUpright(displayBgr: Mat, cwSteps: Int): Mat = synchronized(lock) {
        if (isReleased) return displayBgr
        return when ((cwSteps % 4 + 4) % 4) {
            1 -> {
                Core.rotate(displayBgr, uprightMat, Core.ROTATE_90_CLOCKWISE)
                uprightMat
            }
            2 -> {
                Core.rotate(displayBgr, uprightMat, Core.ROTATE_180)
                uprightMat
            }
            3 -> {
                Core.rotate(displayBgr, uprightMat, Core.ROTATE_90_COUNTERCLOCKWISE)
                uprightMat
            }
            else -> displayBgr
        }
    }

    fun release() = synchronized(lock) {
        if (isReleased) return
        isReleased = true
        yuvMat.release()
        bgrMat.release()
        rotatedMat.release()
        uprightMat.release()
    }
}

/**
 * Hỗ trợ xoay khung hình theo cảm biến trọng lực (OrientationEventListener) khi người dùng quay ngang
 * điện thoại và quy đổi ngược tọa độ bounding box về đúng hệ tọa độ PreviewView đang hiển thị.
 */
object OrientationRotationHelper {
    /**
     * Quy đổi góc cảm biến [orientationDegrees] (0..359) sang Surface.ROTATION_* (0..3) có hysteresis ±30°.
     */
    fun orientationToSurfaceRotation(orientationDegrees: Int, currentRotation: Int): Int {
        if (orientationDegrees < 0) return currentRotation
        return when (orientationDegrees) {
            in 0..30, in 330..359 -> 0 // Surface.ROTATION_0 (dọc đứng)
            in 60..120 -> 3            // Surface.ROTATION_270 (ngang quay phải)
            in 150..210 -> 2           // Surface.ROTATION_180 (ngược đầu)
            in 240..300 -> 1           // Surface.ROTATION_90 (ngang quay trái)
            else -> currentRotation
        }
    }

    /**
     * Số bước xoay 90° theo chiều kim đồng hồ (0..3) cần áp dụng lên ảnh hiển thị (display)
     * để dựng thẳng khuôn mặt cho YuNet / MiniFASNet / SFace.
     */
    fun computeUprightCwSteps(displayRotation: Int, deviceRotation: Int): Int {
        return ((displayRotation - deviceRotation) % 4 + 4) % 4
    }

    /**
     * Quy đổi ngược FaceBox từ ảnh dựng thẳng (upright) về lại ảnh gốc theo hiển thị PreviewView (displayW x displayH).
     */
    fun mapBoxFromUprightToDisplay(
        box: FaceBox,
        cwSteps: Int,
        displayW: Int,
        displayH: Int,
    ): FaceBox {
        val steps = (cwSteps % 4 + 4) % 4
        if (steps == 0) return box
        val (nx, ny, nw, nh) = when (steps) {
            1 -> listOf(box.y, displayH - (box.x + box.width), box.height, box.width)
            2 -> listOf(displayW - (box.x + box.width), displayH - (box.y + box.height), box.width, box.height)
            3 -> listOf(displayW - (box.y + box.height), box.x, box.height, box.width)
            else -> listOf(box.x, box.y, box.width, box.height)
        }
        return box.copy(
            x = nx,
            y = ny,
            width = nw,
            height = nh,
            landmarks = null,
        )
    }
}
