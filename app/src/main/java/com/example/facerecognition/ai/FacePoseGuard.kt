package com.example.facerecognition.ai

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max

data class PoseGuardVerdict(
    val yawDeg: Float,
    val pitchDeg: Float,
    val rollDeg: Float = 0f,
    val isExtremeAngle: Boolean,
    val badge: String? = null,
    val hint: String? = null,
)

/**
 * Ước lượng góc quay ngang (yaw), cúi/ngẩng (pitch) và nghiêng đầu ngang (roll) theo độ
 * từ 5 landmarks của YuNet (bất biến với camera trước/sau bị lật gương).
 *
 * Mục tiêu: khắc phục giới hạn góc nghiêng (±30° yaw / ±25° pitch / ±25° roll) của MiniFASNet & SFace:
 * vì MiniFASNet cắt ảnh theo khung thẳng đứng (không xoay theo mặt), khi người dùng nghiêng đầu
 * hoặc quay đầu nằm ngang sẽ dễ bị báo đỏ giả mạo nhầm. Khi vượt ngưỡng, tạm dừng kết luận Spoof
 * và nhắc người dùng giữ thẳng đầu / nhìn thẳng vào camera.
 */
object FacePoseGuard {
    const val MAX_SPOOF_YAW_DEG = 30f
    const val MAX_SPOOF_PITCH_DEG = 25f
    const val MAX_SPOOF_ROLL_DEG = 25f
    const val BADGE_LOOK_STRAIGHT = "NHÌN THẲNG"
    const val HINT_LOOK_STRAIGHT = "Vui lòng nhìn thẳng vào camera"
    const val BADGE_KEEP_HEAD_UPRIGHT = "GIỮ THẲNG ĐẦU"
    const val HINT_KEEP_HEAD_UPRIGHT = "Vui lòng giữ thẳng đầu trước camera"

    // Hệ số hiệu chuẩn hình học 3D chuẩn cho khuôn mặt người từ 5 điểm YuNet:
    // - |yawRatio| ~ 0.353 -> ~30°
    // - pitchRatio chính diện ~ 0.50; lệch ±0.20 (<=0.30 hoặc >=0.70) -> ±25°
    private const val YAW_RATIO_TO_DEG = 85f
    private const val NEUTRAL_PITCH_RATIO = 0.50f
    private const val PITCH_RATIO_TO_DEG = 125f
    private const val RAD_TO_DEG = (180.0 / Math.PI).toFloat()

    fun evaluate(
        landmarks: FaceLandmarks?,
        maxYawDeg: Float = MAX_SPOOF_YAW_DEG,
        maxPitchDeg: Float = MAX_SPOOF_PITCH_DEG,
        maxRollDeg: Float = MAX_SPOOF_ROLL_DEG,
    ): PoseGuardVerdict {
        if (landmarks == null) {
            return PoseGuardVerdict(yawDeg = 0f, pitchDeg = 0f, rollDeg = 0f, isExtremeAngle = false)
        }

        val dxEye = landmarks.leftEyeX - landmarks.rightEyeX
        val dyEye = landmarks.leftEyeY - landmarks.rightEyeY
        val eyeDist = max(1f, hypot(dxEye, dyEye))

        // Trục đơn vị dọc theo 2 mắt (bù roll khi tính yaw/pitch)
        val ux = dxEye / eyeDist
        val uy = dyEye / eyeDist

        val eyeMidX = (landmarks.rightEyeX + landmarks.leftEyeX) * 0.5f
        val eyeMidY = (landmarks.rightEyeY + landmarks.leftEyeY) * 0.5f
        val mouthMidX = (landmarks.rightMouthX + landmarks.leftMouthX) * 0.5f
        val mouthMidY = (landmarks.rightMouthY + landmarks.leftMouthY) * 0.5f

        // Góc nghiêng đầu (roll) tính từ vector mắt -> miệng so với trục thẳng đứng hướng xuống (0, +1).
        // Bất biến với lật gương cam trước/sau: thẳng đứng = 0°, đầu nằm ngang = ±90°, ngược đầu = ±180°.
        val downDx = mouthMidX - eyeMidX
        val downDy = mouthMidY - eyeMidY
        val rollDeg = if (hypot(downDx, downDy) >= 1f) {
            atan2(downDx, downDy) * RAD_TO_DEG
        } else {
            0f
        }

        // Trục vuông góc hướng từ mắt xuống miệng
        var vx = -uy
        var vy = ux
        val rawEyeToMouth = (downDx * vx) + (downDy * vy)
        if (rawEyeToMouth < 0f) {
            vx = -vx
            vy = -vy
        }
        val eyeToMouth = max(1f, abs(rawEyeToMouth))

        val noseDx = landmarks.noseX - eyeMidX
        val noseDy = landmarks.noseY - eyeMidY

        val yawRatio = (noseDx * ux + noseDy * uy) / eyeDist
        val pitchRatio = (noseDx * vx + noseDy * vy) / eyeToMouth

        val yawDeg = (yawRatio * YAW_RATIO_TO_DEG).coerceIn(-90f, 90f)
        val pitchDeg = ((pitchRatio - NEUTRAL_PITCH_RATIO) * PITCH_RATIO_TO_DEG).coerceIn(-90f, 90f)

        val extremeRoll = abs(rollDeg) > maxRollDeg
        val extremeYawOrPitch = abs(yawDeg) > maxYawDeg || abs(pitchDeg) > maxPitchDeg

        return when {
            extremeRoll -> PoseGuardVerdict(
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                rollDeg = rollDeg,
                isExtremeAngle = true,
                badge = BADGE_KEEP_HEAD_UPRIGHT,
                hint = HINT_KEEP_HEAD_UPRIGHT,
            )
            extremeYawOrPitch -> PoseGuardVerdict(
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                rollDeg = rollDeg,
                isExtremeAngle = true,
                badge = BADGE_LOOK_STRAIGHT,
                hint = HINT_LOOK_STRAIGHT,
            )
            else -> PoseGuardVerdict(
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                rollDeg = rollDeg,
                isExtremeAngle = false,
            )
        }
    }
}
