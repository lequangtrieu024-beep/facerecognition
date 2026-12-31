package com.example.facerecognition.media

import android.graphics.Bitmap
import org.opencv.core.Mat
import org.opencv.core.Rect
import kotlin.math.roundToInt
import com.example.facerecognition.ai.CropBounds
import com.example.facerecognition.ai.MiniFASNetSpoofDetector

/**
 * Tiện ích Digital ROI Crop Zoom cho thiết bị không có camera quang học (như XVN dùng Cam PC / Video):
 * cắt trực tiếp khung trung tâm theo tỷ lệ `1 / zoomRatio` từ ảnh gốc độ phân giải đầy đủ
 * (KHÔNG kéo giãn phóng vỡ hạt trước khi đưa vào YuNet / MiniFASNet / SFace).
 */
object DigitalZoomHelper {
    private const val MIN_EFFECTIVE_ZOOM = 1.01f

    fun computeCenterCropBounds(
        srcW: Int,
        srcH: Int,
        zoomRatio: Float,
    ): CropBounds {
        val safeW = srcW.coerceAtLeast(1)
        val safeH = srcH.coerceAtLeast(1)
        val clampedZoom = zoomRatio.coerceIn(1.0f, MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM)
        if (clampedZoom <= MIN_EFFECTIVE_ZOOM) {
            return CropBounds(left = 0, top = 0, right = safeW - 1, bottom = safeH - 1)
        }

        val cropW = (safeW / clampedZoom).roundToInt().coerceIn(2, safeW)
        val cropH = (safeH / clampedZoom).roundToInt().coerceIn(2, safeH)
        val left = ((safeW - cropW) / 2).coerceIn(0, safeW - cropW)
        val top = ((safeH - cropH) / 2).coerceIn(0, safeH - cropH)
        return CropBounds(
            left = left,
            top = top,
            right = left + cropW - 1,
            bottom = top + cropH - 1,
        )
    }

    /**
     * Cắt trực tiếp Bitmap hiển thị theo Digital ROI Crop (tái dùng [src] nếu zoom ~ 1.0x).
     * Lưu ý: nếu tạo Bitmap mới, caller chịu trách nhiệm recycle Bitmap gốc nếu cần.
     */
    fun cropBitmapIfNeeded(src: Bitmap, zoomRatio: Float): Bitmap {
        val clampedZoom = zoomRatio.coerceIn(1.0f, MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM)
        if (clampedZoom <= MIN_EFFECTIVE_ZOOM || src.width < 4 || src.height < 4) {
            return src
        }
        val b = computeCenterCropBounds(src.width, src.height, clampedZoom)
        return Bitmap.createBitmap(src, b.left, b.top, b.width, b.height)
    }

    /**
     * Cắt Digital ROI từ [srcBgr] vào buffer liên tục [dstCrop] (không phóng vỡ pixel).
     * Nếu zoom ~ 1.0x, trả trực tiếp [srcBgr] (0 copy).
     */
    fun cropBgrMat(srcBgr: Mat, dstCrop: Mat, zoomRatio: Float): Mat {
        val clampedZoom = zoomRatio.coerceIn(1.0f, MiniFASNetSpoofDetector.MAX_SAFE_DIGITAL_ZOOM)
        if (clampedZoom <= MIN_EFFECTIVE_ZOOM || srcBgr.cols() < 4 || srcBgr.rows() < 4) {
            return srcBgr
        }
        val b = computeCenterCropBounds(srcBgr.cols(), srcBgr.rows(), clampedZoom)
        val sub = srcBgr.submat(Rect(b.left, b.top, b.width, b.height))
        try {
            sub.copyTo(dstCrop)
        } finally {
            sub.release()
        }
        return dstCrop
    }
}
