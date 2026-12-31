package com.example.facerecognition.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniFASNetSpoofDetectorTest {

    @Test
    fun softmax3_sumsToOneAndPreservesMax() {
        val probs = MiniFASNetSpoofDetector.softmax3(0.5f, 3.0f, 1.0f)
        val sum = probs[0] + probs[1] + probs[2]
        assertEquals(1.0f, sum, 1e-5f)
        assertEquals(LivenessLabel.REAL, MiniFASNetSpoofDetector.classifyProbabilities(probs[0], probs[1], probs[2]))
    }

    @Test
    fun classifyProbabilities_flagsSpoofWhenOneModelDetectsScreenAndAvgRealDropsBelowThreshold() {
        // Trường hợp thực tế đo được: V2 (scale=2.7) trả real=0.988, V1SE (scale=4.0) trả screen=0.991
        // => trung bình real=0.495 (< 0.65) -> phải cảnh báo Giả mạo (Màn hình)
        val avgPaper = (0.000f + 0.008f) / 2f
        val avgReal = (0.988f + 0.001f) / 2f
        val avgScreen = (0.012f + 0.991f) / 2f
        assertEquals(
            LivenessLabel.SCREEN,
            MiniFASNetSpoofDetector.classifyProbabilities(avgPaper, avgReal, avgScreen),
        )
        // Trường hợp người thật rõ ràng -> vẫn PASS
        assertEquals(
            LivenessLabel.REAL,
            MiniFASNetSpoofDetector.classifyProbabilities(0.001f, 0.993f, 0.006f),
        )
    }

    @Test
    fun expandedCropBounds_staysWithinImageAndExpandsByScale() {
        val bounds = MiniFASNetSpoofDetector.computeExpandedCropBounds(
            srcW = 480,
            srcH = 640,
            x = 190f,
            y = 260f,
            boxW = 100f,
            boxH = 100f,
            scale = 2.7f,
        )
        assertTrue(bounds.left >= 0)
        assertTrue(bounds.top >= 0)
        assertTrue(bounds.right < 480)
        assertTrue(bounds.bottom < 640)
        assertEquals(270.0, bounds.width.toDouble(), 2.0)
        assertEquals(270.0, bounds.height.toDouble(), 2.0)
    }

    @Test
    fun expandedCropBounds_shiftsOppositeSideWhenNearEdge() {
        val bounds = MiniFASNetSpoofDetector.computeExpandedCropBounds(
            srcW = 480,
            srcH = 640,
            x = 5f,
            y = 10f,
            boxW = 100f,
            boxH = 100f,
            scale = 2.7f,
        )
        assertEquals(0, bounds.left)
        assertEquals(0, bounds.top)
        assertEquals(270.0, bounds.width.toDouble(), 2.0)
        assertEquals(270.0, bounds.height.toDouble(), 2.0)
    }

    @Test
    fun temporalSmoother_ignoresSingleFrameFlickerAndFlagsTwoOfThreeSpoofs() {
        val smoother = SpoofTemporalSmoother(windowSize = 3, spoofVotesRequired = 2)
        val real = SpoofResult(true, LivenessLabel.REAL, 0.90f, 0.05f, 0.05f, 20.0)
        val screen = SpoofResult(false, LivenessLabel.SCREEN, 0.15f, 0.10f, 0.75f, 22.0)

        assertTrue(smoother.push(real).isReal)
        // 1 frame bị rung/giả đơn lẻ -> chưa cảnh báo giả
        assertTrue(smoother.push(screen).isReal)
        // Frame thứ 2 báo spoof trong cửa sổ 3 frame (2/3) -> cảnh báo Giả mạo (Màn hình)
        val flagged = smoother.push(screen)
        assertFalse(flagged.isReal)
        assertEquals(LivenessLabel.SCREEN, flagged.label)
    }

    @Test
    fun effectiveRealThresholdForZoom_relaxesTieredUpTo3xAndPreservesNormalAt1x() {
        assertEquals(0.65f, MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(1.0f), 1e-5f)
        assertEquals(0.65f, MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(1.3f), 1e-5f)
        assertEquals(0.55f, MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(1.5f), 1e-5f)
        assertEquals(0.55f, MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(2.0f), 1e-5f)
        assertEquals(0.48f, MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(2.5f), 1e-5f)
        assertEquals(0.48f, MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(3.0f), 1e-5f)

        // Khi zoom 1.5x-2.0x (ngưỡng nới 0.55): điểm real = 0.58 vẫn được chấp nhận là người thật,
        // trong khi ở 1.0x (0.65) sẽ bị nghi ngờ Screen nếu nhiễu hạt nhẹ
        val relaxedTh = MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(1.5f)
        assertEquals(
            LivenessLabel.REAL,
            MiniFASNetSpoofDetector.classifyProbabilities(0.05f, 0.58f, 0.37f, realThreshold = relaxedTh),
        )
        assertEquals(
            LivenessLabel.SCREEN,
            MiniFASNetSpoofDetector.classifyProbabilities(0.05f, 0.58f, 0.37f, realThreshold = 0.65f),
        )
    }

    @Test
    fun closeFaceZoomGuard_pausesSpoofWhenFaceOverflowsContextAndSkipsV1SE() {
        // Mặt ở gần + zoom 1.5x chiếm 330x380 trên ảnh 480x640 -> availableScale ~ 1.45 < 1.62 -> QUÁ GẦN (không báo giả mạo nhầm)
        assertTrue(
            MiniFASNetSpoofDetector.isTooCloseForSpoof(
                srcW = 480,
                srcH = 640,
                boxW = 330f,
                boxH = 380f,
                zoomRatio = 1.5f,
            )
        )
        // Mặt ở khoảng cách vừa (160x200 trên 480x640 -> availableScale ~ 3.0 >= 2.3) -> chạy đầy đủ V2 + V1SE bình thường
        assertFalse(
            MiniFASNetSpoofDetector.isTooCloseForSpoof(
                srcW = 480,
                srcH = 640,
                boxW = 160f,
                boxH = 200f,
                zoomRatio = 1.0f,
            )
        )
        assertTrue(
            MiniFASNetSpoofDetector.computeAvailableContextScale(480, 640, 160f, 200f) >=
                MiniFASNetSpoofDetector.MIN_CONTEXT_SCALE_FOR_V1SE
        )
    }
}
