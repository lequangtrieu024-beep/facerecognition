package com.example.facerecognition.enrollment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.facerecognition.ai.FaceLandmarks
import com.example.facerecognition.ai.FaceMatcher

class EnrollmentControllerTest {

    private fun makeLandmarks(
        noseOffsetX: Float = 0f,
        pitchFraction: Float = 0.48f,
    ): FaceLandmarks {
        val eyeY = 100f
        val mouthY = 180f
        val eyeMidX = 150f
        return FaceLandmarks(
            rightEyeX = 110f,
            rightEyeY = eyeY,
            leftEyeX = 190f,
            leftEyeY = eyeY,
            noseX = eyeMidX + noseOffsetX,
            noseY = eyeY + (mouthY - eyeY) * pitchFraction,
            rightMouthX = 120f,
            rightMouthY = mouthY,
            leftMouthX = 180f,
            leftMouthY = mouthY,
        )
    }

    @Test
    fun headPoseEstimator_classifiesAllFiveSlotsWithRelativeBaseline() {
        // Giả lập người dùng có góc nhìn thẳng tự nhiên cao hơn (pitchRatio = 0.60)
        val baseline = HeadPoseEstimator.estimate(makeLandmarks(noseOffsetX = 0f, pitchFraction = 0.60f))
        assertTrue(HeadPoseEstimator.matchesSlot(baseline, EnrollPoseSlot.FRONTAL))

        // Ngẩng nhẹ lên (chỉ giảm 0.06 từ 0.60 -> 0.54, trước đây 0.54 bị trượt vì yêu cầu <= 0.40!)
        val slightUp = HeadPoseEstimator.estimate(makeLandmarks(noseOffsetX = 0f, pitchFraction = 0.54f))
        assertTrue(HeadPoseEstimator.matchesSlot(slightUp, EnrollPoseSlot.UP, baselinePose = baseline))
        assertFalse(HeadPoseEstimator.matchesSlot(baseline, EnrollPoseSlot.UP, baselinePose = baseline))

        // Cúi nhẹ xuống (tăng 0.07 từ 0.60 -> 0.67)
        val slightDown = HeadPoseEstimator.estimate(makeLandmarks(noseOffsetX = 0f, pitchFraction = 0.67f))
        assertTrue(HeadPoseEstimator.matchesSlot(slightDown, EnrollPoseSlot.DOWN, baselinePose = baseline))

        val left = HeadPoseEstimator.estimate(makeLandmarks(noseOffsetX = -15f, pitchFraction = 0.60f))
        assertTrue(HeadPoseEstimator.matchesSlot(left, EnrollPoseSlot.LEFT, baselinePose = baseline))

        val right = HeadPoseEstimator.estimate(makeLandmarks(noseOffsetX = 15f, pitchFraction = 0.60f))
        assertTrue(HeadPoseEstimator.matchesSlot(right, EnrollPoseSlot.RIGHT, baselinePose = baseline))
    }

    @Test
    fun diversityCheck_rejectsNearlyIdenticalEmbedding() {
        val base = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val almostSame = FaceMatcher.l2Normalize(floatArrayOf(0.99f, 0.05f, 0f))
        val distinct = FaceMatcher.l2Normalize(floatArrayOf(0.8f, 0.6f, 0f))

        assertFalse(HeadPoseEstimator.isDiverseSample(almostSame, listOf(base), maxCosine = 0.96f))
        assertTrue(HeadPoseEstimator.isDiverseSample(distinct, listOf(base), maxCosine = 0.96f))
    }

    @Test
    fun sessionController_autoCapturesAfterFiveStableFramesAndCompletes() {
        val config = QualityConfig(requiredStableFrames = 5, postCaptureCooldownMs = 500L, poseTimeoutMs = 10_000L)
        val ctrl = EnrollmentSessionController(config)
        val ready = QualityCheckResult(isReadyForPose = true, message = "Giữ yên...", level = EnrollStatusLevel.READY)

        var now = 1_000L
        ctrl.start(now)

        for (slot in 0 until 5) {
            repeat(4) {
                val res = ctrl.onQualityEvaluated(ready, now)
                assertTrue(res is EnrollFrameOutcome.InProgress)
                now += 100L
            }
            val trigger = ctrl.onQualityEvaluated(ready, now)
            assertTrue(trigger is EnrollFrameOutcome.NeedEmbeddingForAutoCapture)

            val uniqueVec = FloatArray(5) { idx -> if (idx == slot) 1f else 0f }
            val commit = ctrl.tryCommitSample(uniqueVec, now)
            if (slot < 4) {
                assertTrue(commit is EnrollFrameOutcome.InProgress)
                assertEquals(slot + 1, (commit as EnrollFrameOutcome.InProgress).uiState.capturedCount)
                now += 600L // qua cooldown
            } else {
                assertTrue(commit is EnrollFrameOutcome.Completed)
                val completed = commit as EnrollFrameOutcome.Completed
                assertEquals(5, completed.samples.size)
                assertFalse(completed.uiState.isActive)
            }
        }
    }

    @Test
    fun sessionController_rejectsDuplicateDuringAutoCaptureAndSupportsTimeout() {
        val config = QualityConfig(requiredStableFrames = 2, postCaptureCooldownMs = 100L, poseTimeoutMs = 1_000L)
        val ctrl = EnrollmentSessionController(config)
        ctrl.start(0L)

        val vec = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val first = ctrl.tryCommitSample(vec, 100L)
        assertTrue(first is EnrollFrameOutcome.InProgress)

        val duplicate = ctrl.tryCommitSample(vec, 300L, enforceDiversity = true)
        assertTrue(duplicate is EnrollFrameOutcome.InProgress)
        val dupState = (duplicate as EnrollFrameOutcome.InProgress).uiState
        assertEquals(1, dupState.capturedCount)
        assertEquals(EnrollStatusLevel.WARNING, dupState.statusLevel)

        val waitState = ctrl.onQualityEvaluated(
            QualityCheckResult(isReadyForPose = false, message = "Quay nhẹ sang trái", level = EnrollStatusLevel.GUIDING),
            nowElapsedMs = 1_500L,
        )
        assertTrue((waitState as EnrollFrameOutcome.InProgress).uiState.timedOut)
    }
}
