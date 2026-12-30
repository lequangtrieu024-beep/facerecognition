package com.example.facerecognition.ai

import kotlin.random.Random
import com.example.facerecognition.enrollment.HeadPose
import com.example.facerecognition.enrollment.HeadPoseEstimator

enum class ActiveChallengeType(val prompt: String) {
    TURN_LEFT("Quay nhẹ sang trái"),
    TURN_RIGHT("Quay nhẹ sang phải"),
    LOOK_UP("Hơi ngẩng đầu lên"),
}

data class ActiveLivenessStatus(
    val isPassed: Boolean,
    val badge: String? = null,
    val hint: String? = null,
    val challenge: ActiveChallengeType? = null,
)

/**
 * Xác thực chủ động (Active Liveness) dùng trực tiếp 5 điểm mốc YuNet (không thêm model AI):
 * Yêu cầu 1 động tác ngẫu nhiên (quay trái / quay phải / ngẩng đầu) khi khuôn mặt xuất hiện
 * để chống ảnh in sắc nét hoặc màn hình tĩnh độ phân giải cao.
 */
class ActiveLivenessController(
    private val holdFramesRequired: Int = 2,
    private val random: Random = Random.Default,
) {
    private var currentChallenge: ActiveChallengeType? = null
    private var baselinePose: HeadPose? = null
    private var holdFrames = 0
    private var passed = false

    fun onNoFace() {
        currentChallenge = null
        baselinePose = null
        holdFrames = 0
        passed = false
    }

    fun evaluate(landmarks: FaceLandmarks?): ActiveLivenessStatus {
        if (passed) {
            return ActiveLivenessStatus(isPassed = true)
        }
        val challenge = currentChallenge ?: pickChallenge().also { currentChallenge = it }
        if (landmarks == null) {
            return ActiveLivenessStatus(
                isPassed = false,
                badge = "XÁC THỰC",
                hint = "Xác thực: ${challenge.prompt}",
                challenge = challenge,
            )
        }

        val pose = HeadPoseEstimator.estimate(landmarks)
        val base = baselinePose
        if (base == null) {
            baselinePose = pose
            return ActiveLivenessStatus(
                isPassed = false,
                badge = "XÁC THỰC",
                hint = "Xác thực: ${challenge.prompt}",
                challenge = challenge,
            )
        }

        val deltaYaw = pose.yawRatio - base.yawRatio
        val deltaPitch = pose.pitchRatio - base.pitchRatio
        val satisfied = when (challenge) {
            ActiveChallengeType.TURN_LEFT -> deltaYaw <= -0.11f || pose.yawRatio <= -0.15f
            ActiveChallengeType.TURN_RIGHT -> deltaYaw >= 0.11f || pose.yawRatio >= 0.15f
            ActiveChallengeType.LOOK_UP -> deltaPitch <= -0.045f || pose.pitchRatio <= 0.45f
        }

        if (satisfied) {
            holdFrames++
            if (holdFrames >= holdFramesRequired) {
                passed = true
                return ActiveLivenessStatus(isPassed = true, challenge = challenge)
            }
        } else {
            holdFrames = 0
        }

        return ActiveLivenessStatus(
            isPassed = false,
            badge = "XÁC THỰC",
            hint = "Xác thực: ${challenge.prompt}",
            challenge = challenge,
        )
    }

    private fun pickChallenge(): ActiveChallengeType {
        val values = ActiveChallengeType.entries
        return values[random.nextInt(values.size)]
    }
}
