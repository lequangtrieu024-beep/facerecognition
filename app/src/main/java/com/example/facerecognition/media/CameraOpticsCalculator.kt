package com.example.facerecognition.media

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import java.util.Locale
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

data class CameraOpticsSummary(
    val horizontalFovDeg: Float,
    val frameWidth: Int,
    val frameHeight: Int,
    val zoomRatio: Float,
    val lineWidthAt1m: Float,
    val lineWidthAt2m: Float,
    val estimatedFaceDistanceM: Float?,
    val lineWidthAtFaceM: Float?,
    val maxRecognizeDistanceM: Float,
    val maxDetectDistanceM: Float,
) {
    /**
     * Dòng tóm tắt quang học gọn cho Debug HUD (không dùng "%" theo chuẩn TC4).
     */
    fun toHudLine(zoneTag: String? = null): String {
        val prefix = if (!zoneTag.isNullOrBlank()) "$zoneTag | " else ""
        val res = if (frameWidth > 0 && frameHeight > 0) "${frameWidth}x${frameHeight}" else "N/A"
        return if (estimatedFaceDistanceM != null && lineWidthAtFaceM != null) {
            String.format(
                Locale.US,
                "%s%s | FOV %.0f° | Cách ~%.1fm · Rộng ~%.2fm | Max ~%.1fm",
                prefix,
                res,
                horizontalFovDeg,
                estimatedFaceDistanceM,
                lineWidthAtFaceM,
                maxRecognizeDistanceM,
            )
        } else {
            String.format(
                Locale.US,
                "%s%s | FOV %.0f° | Rộng @1m: %.2fm · @2m: %.2fm | Max ~%.1fm",
                prefix,
                res,
                horizontalFovDeg,
                lineWidthAt1m,
                lineWidthAt2m,
                maxRecognizeDistanceM,
            )
        }
    }
}

/**
 * Tính toán quang học camera theo mô hình Pinhole cho cả điện thoại thật (OPPO Camera2)
 * và XVN (Webcam PC / Video):
 * - Đọc tiêu cự (focal length) & kích thước cảm biến thật từ Camera2 để ra góc FOV chính xác.
 * - Tính độ rộng vùng quét chiếu trên 1 đường thẳng ngang tại khoảng cách d & mức zoom z.
 * - Ước tính khoảng cách từ khuôn mặt tới camera và tầm xa tối đa nhận diện / phát hiện.
 */
object CameraOpticsCalculator {
    const val AVG_HUMAN_FACE_WIDTH_M = 0.145f
    const val DEFAULT_REAR_PORTRAIT_FOV_DEG = 51f
    const val DEFAULT_FRONT_PORTRAIT_FOV_DEG = 60f
    const val DEFAULT_PC_WEBCAM_FOV_DEG = 70f
    private const val DEG_TO_RAD = (Math.PI / 180.0).toFloat()
    private const val RAD_TO_DEG = (180.0 / Math.PI).toFloat()

    /**
     * Đọc góc mở ngang thực tế (ở mức 1.0x) từ Camera2 API dựa trên cảm biến vật lý + tiêu cự.
     * Tự động quy đổi theo hướng ảnh đang hiển thị (dọc hay ngang) và tỷ lệ khung hình 4:3 / 16:9.
     */
    fun queryHardwareHorizontalFovDeg(
        context: Context,
        isFrontCamera: Boolean,
        frameWidth: Int,
        frameHeight: Int,
    ): Float {
        val fallback = defaultFovDeg(isFrontCamera, frameWidth, frameHeight)
        return try {
            val cm = context.getSystemService(CameraManager::class.java) ?: return fallback
            val targetFacing = if (isFrontCamera) {
                CameraCharacteristics.LENS_FACING_FRONT
            } else {
                CameraCharacteristics.LENS_FACING_BACK
            }
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) != targetFacing) continue
                val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                if (focals == null || focals.isEmpty() || sensorSize == null) continue
                val focalMm = focals[0]
                if (focalMm <= 0.1f || sensorSize.width <= 0.1f || sensorSize.height <= 0.1f) continue

                val longMm = max(sensorSize.width, sensorSize.height)
                val shortMm = min(sensorSize.width, sensorSize.height)
                val sensorRatio = longMm / shortMm

                // Tính kích thước vật lý hiệu dụng theo trục ngang của khung hình hiện tại
                val isPortrait = frameHeight > frameWidth
                val effectiveHorizMm = if (frameWidth > 0 && frameHeight > 0) {
                    val frameLong = max(frameWidth, frameHeight).toFloat()
                    val frameShort = min(frameWidth, frameHeight).toFloat()
                    val frameRatio = frameLong / frameShort
                    // Nếu khung 16:9 cắt từ cảm biến 4:3 -> cạnh ngắn bị crop lại
                    val croppedShortMm = if (frameRatio > sensorRatio) {
                        longMm / frameRatio
                    } else {
                        shortMm
                    }
                    if (isPortrait) croppedShortMm else longMm
                } else {
                    shortMm
                }

                val fovDeg = (2.0 * atan((effectiveHorizMm / (2.0 * focalMm))) * RAD_TO_DEG).toFloat()
                if (fovDeg in 25f..115f) {
                    return fovDeg
                }
            }
            fallback
        } catch (_: Exception) {
            fallback
        }
    }

    fun defaultFovDeg(isFrontCamera: Boolean, frameWidth: Int, frameHeight: Int): Float {
        val isPortrait = frameHeight >= frameWidth
        return when {
            isFrontCamera && isPortrait -> DEFAULT_FRONT_PORTRAIT_FOV_DEG
            isFrontCamera -> 75f
            isPortrait -> DEFAULT_REAR_PORTRAIT_FOV_DEG
            else -> 65f
        }
    }

    /**
     * Độ rộng vùng quét chiếu trên 1 đường thẳng ngang (mét) tại khoảng cách [distanceM] và mức [zoomRatio].
     */
    fun computeLineWidthM(
        baseHorizontalFovDeg: Float,
        distanceM: Float,
        zoomRatio: Float = 1.0f,
    ): Float {
        val safeZoom = zoomRatio.coerceAtLeast(1.0f)
        val halfRad = (baseHorizontalFovDeg.coerceIn(20f, 120f) * 0.5f) * DEG_TO_RAD
        return ((2f * distanceM.coerceAtLeast(0f) * tan(halfRad)) / safeZoom)
    }

    /**
     * Tính toàn bộ thông số quang học trực tiếp cho frame hiện tại (dùng cho cả OPPO và XVN).
     * - [isDigitalCrop]: true với XVN Cam PC / Video (đã cắt khung theo zoomRatio nên mật độ px/m giữ nguyên,
     *   nhưng YuNet thu nhỏ ít hơn nên tầm bắt mặt tăng lên).
     */
    fun computeSummary(
        baseHorizontalFovDeg: Float,
        frameWidth: Int,
        frameHeight: Int,
        zoomRatio: Float,
        minFaceWidthPx: Float,
        yunetMaxInputSide: Int,
        primaryFaceWidthPx: Float? = null,
        isDigitalCrop: Boolean = false,
    ): CameraOpticsSummary {
        val safeZoom = zoomRatio.coerceAtLeast(1.0f)
        val safeW = frameWidth.coerceAtLeast(1)
        val safeH = frameHeight.coerceAtLeast(1)
        val line1m = computeLineWidthM(baseHorizontalFovDeg, 1.0f, safeZoom)
        val line2m = line1m * 2f

        // Hiệu chỉnh góc FOV hiệu dụng sau zoom (hiển thị chính xác góc nhìn thực tế hiện tại)
        val halfRad = (baseHorizontalFovDeg.coerceIn(20f, 120f) * 0.5f) * DEG_TO_RAD
        val effectiveFovDeg = (2.0 * atan(tan(halfRad).toDouble() / safeZoom.toDouble()) * RAD_TO_DEG).toFloat()

        // Số pixel trên mỗi mét ở khoảng cách 1m trên khung ảnh hiện tại (đã gồm hoặc chưa gồm crop)
        // Trên cả OPPO (full frame zoom) lẫn XVN (cropped frame): chiều ngang ảnh safeW tương ứng đúng line1m tại d=1m!
        val pxPerMeterAt1m = safeW.toFloat() / max(0.05f, line1m)

        val estDistM = if (primaryFaceWidthPx != null && primaryFaceWidthPx >= 8f) {
            ((AVG_HUMAN_FACE_WIDTH_M * pxPerMeterAt1m) / primaryFaceWidthPx).coerceIn(0.2f, 12.0f)
        } else {
            null
        }
        val lineAtFaceM = estDistM?.let { line1m * it }

        // Tầm xa tối đa theo 2 giới hạn song song:
        // 1) Giới hạn cổng chất lượng nhận diện (minFaceWidthPx, chia theo zoom nếu Digital ROI Crop)
        val effectiveRecMinPx = if (isDigitalCrop && safeZoom > 1.01f) {
            (minFaceWidthPx / safeZoom).coerceAtLeast(20f)
        } else {
            minFaceWidthPx.coerceAtLeast(20f)
        }
        // 2) Giới hạn phát hiện YuNet (~18px trên ảnh đã scale về yunetMaxInputSide)
        val maxSide = max(safeW, safeH).toFloat()
        val yunetScale = if (maxSide > yunetMaxInputSide) {
            yunetMaxInputSide.toFloat() / maxSide
        } else {
            1.0f
        }
        val minPxForYunetDetect = (18f / yunetScale).coerceAtLeast(18f)

        val maxDetectM = ((AVG_HUMAN_FACE_WIDTH_M * pxPerMeterAt1m) / minPxForYunetDetect).coerceIn(0.5f, 8.0f)
        val recLimitPx = max(effectiveRecMinPx, minPxForYunetDetect)
        val maxRecognizeM = ((AVG_HUMAN_FACE_WIDTH_M * pxPerMeterAt1m) / recLimitPx)
            .coerceIn(0.5f, maxDetectM)

        return CameraOpticsSummary(
            horizontalFovDeg = effectiveFovDeg,
            frameWidth = safeW,
            frameHeight = safeH,
            zoomRatio = safeZoom,
            lineWidthAt1m = line1m,
            lineWidthAt2m = line2m,
            estimatedFaceDistanceM = estDistM,
            lineWidthAtFaceM = lineAtFaceM,
            maxRecognizeDistanceM = maxRecognizeM,
            maxDetectDistanceM = maxDetectM,
        )
    }
}
