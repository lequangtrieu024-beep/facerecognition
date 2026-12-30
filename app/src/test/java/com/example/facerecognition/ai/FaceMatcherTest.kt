package com.example.facerecognition.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.facerecognition.data.AppSettings
import com.example.facerecognition.data.EmbeddingConverter
import com.example.facerecognition.data.GalleryBackupManager
import com.example.facerecognition.data.PersonEntity
import com.example.facerecognition.media.OrientationRotationHelper
import com.example.facerecognition.telemetry.RecognitionLogThrottle

class FaceMatcherTest {

    private val config = MatchConfig(thresholdT = 0.50f, marginM = 0.10f, useMargin = true)

    @Test
    fun emptyGallery_returnsUnknown() {
        val q = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val res = FaceMatcher.match(q, emptyList(), config)
        assertFalse(res.isMatch)
        assertEquals("Unknown", res.displayName)
        assertNull(res.top2Score)
        assertNull(res.margin)
    }

    @Test
    fun singlePerson_aboveThreshold_ignoresMarginAndMatches() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(0.9f, 0.2f, 0f))
        val res = FaceMatcher.match(q, gallery, config)
        assertTrue(res.isMatch)
        assertEquals("An", res.displayName)
        assertNull(res.margin)
    }

    @Test
    fun twoPeople_aboveThresholdAndMargin_matchesTop1() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))),
            GalleryTemplate(2L, "Binh", FaceMatcher.l2Normalize(floatArrayOf(0f, 1f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(0.95f, 0.1f, 0f))
        val res = FaceMatcher.match(q, gallery, config)
        assertTrue(res.isMatch)
        assertEquals("An", res.displayName)
        assertTrue((res.margin ?: 0f) >= config.marginM)
    }

    @Test
    fun twoPeople_aboveThresholdButSmallMargin_returnsUnknown() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))),
            GalleryTemplate(2L, "Binh", FaceMatcher.l2Normalize(floatArrayOf(0.98f, 0.1f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(1f, 0.05f, 0f))
        val res = FaceMatcher.match(q, gallery, config)
        assertFalse(res.isMatch)
        assertEquals("Unknown", res.displayName)
    }

    @Test
    fun belowThreshold_returnsUnknown() {
        val gallery = listOf(
            GalleryTemplate(1L, "An", FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f)))
        )
        val q = FaceMatcher.l2Normalize(floatArrayOf(0f, 1f, 0f)) // orthogonal -> cosine = 0
        val res = FaceMatcher.match(q, gallery, config)
        assertFalse(res.isMatch)
        assertEquals("Unknown", res.displayName)
    }

    @Test
    fun multiTemplatePerson_matchesBestPoseByMaxCosine() {
        val straight = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f))
        val turned = FaceMatcher.l2Normalize(floatArrayOf(0.2f, 0.98f, 0f))
        val gallery = listOf(
            GalleryTemplate(1L, "An", straight, templates = listOf(straight, turned)),
            GalleryTemplate(2L, "Binh", FaceMatcher.l2Normalize(floatArrayOf(0f, 0f, 1f)))
        )
        val qTurned = FaceMatcher.l2Normalize(floatArrayOf(0.25f, 0.96f, 0f))
        val res = FaceMatcher.match(qTurned, gallery, config)
        assertTrue(res.isMatch)
        assertEquals("An", res.displayName)
        assertTrue(res.top1Score > 0.95f)
    }

    @Test
    fun embeddingConverter_roundTripsMultiTemplateAndLegacySingle() {
        val samples = List(5) { idx ->
            FloatArray(EmbeddingConverter.EMBEDDING_DIM) { dim ->
                if (dim == idx) 1f else 0f
            }
        }
        val packed = EmbeddingConverter.toByteArrayList(samples)
        val unpacked = EmbeddingConverter.toTemplates(packed)
        assertEquals(5, unpacked.size)
        assertEquals(1f, FaceMatcher.cosineSimilarity(samples[3], unpacked[3]), 1e-5f)

        val legacyBytes = EmbeddingConverter.toByteArray(samples[0])
        val legacyUnpacked = EmbeddingConverter.toTemplates(legacyBytes)
        assertEquals(1, legacyUnpacked.size)
        assertEquals(1f, FaceMatcher.cosineSimilarity(samples[0], legacyUnpacked[0]), 1e-5f)
    }

    @Test
    fun matchQualityGate_rejectsSmallDistantOrLowScoreFace() {
        val tooFar = MatchQualityGate.evaluate(
            faceWidth = 42f,
            faceScore = 0.92f,
            frameWidth = 480,
            frameHeight = 640,
        )
        assertFalse(tooFar.isAcceptable)
        assertEquals("QUÁ XA", tooFar.badge)

        val lowScore = MatchQualityGate.evaluate(
            faceWidth = 140f,
            faceScore = 0.68f,
            frameWidth = 480,
            frameHeight = 640,
        )
        assertFalse(lowScore.isAcceptable)
        assertEquals("CHƯA RÕ", lowScore.badge)

        val ok = MatchQualityGate.evaluate(
            faceWidth = 140f,
            faceScore = 0.91f,
            frameWidth = 480,
            frameHeight = 640,
        )
        assertTrue(ok.isAcceptable)
        assertNull(ok.hint)
    }

    @Test
    fun matchTemporalSmoother_rejectsSingleSpikeAndConfirmsTwoOfThreeSameId() {
        val smoother = MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2)
        val matchAn = MatchResult(true, "An", 1L, "An", 0.68f, null, null, 0.1, 0.65f, 0.05f)
        val matchBinh = MatchResult(true, "Binh", 2L, "Binh", 0.67f, 0.60f, 0.07f, 0.1, 0.65f, 0.05f)
        val unknown = MatchResult(false, "Unknown", 1L, "An", 0.45f, null, null, 0.1, 0.65f, 0.05f)

        // 1 frame nhiễu vượt T -> vẫn giữ Unknown và yêu cầu xác nhận frame kế
        val first = smoother.push(matchAn)
        assertFalse(first.isMatch)
        assertEquals("Unknown", first.displayName)
        assertTrue(smoother.needsConfirmation(first))

        // Đổi sang ID khác -> chưa đủ 2 phiếu cho cùng 1 người
        val secondOther = smoother.push(matchBinh)
        assertFalse(secondOther.isMatch)
        assertEquals("Unknown", secondOther.displayName)

        // Frame thứ 3 lại khớp An -> đủ 2/3 cho An -> xác nhận!
        val confirmed = smoother.push(matchAn)
        assertTrue(confirmed.isMatch)
        assertEquals("An", confirmed.displayName)
        assertFalse(smoother.needsConfirmation(confirmed))

        // Frame tiếp theo vẫn là An -> 2/3 phiếu gần nhất là An
        val held = smoother.push(matchAn)
        assertTrue(held.isMatch)
        assertEquals("An", held.displayName)

        // 1 frame rớt nhẹ dưới T (history = [An, An, Unknown]) -> giữ An để không nháy về Unknown
        val singleDip = smoother.push(unknown)
        assertTrue(singleDip.isMatch)
        assertEquals("An", singleDip.displayName)

        // Frame tiếp theo tiếp tục dưới T (history = [An, Unknown, Unknown]) -> chuyển về Unknown
        val dropToUnknown = smoother.push(unknown)
        assertFalse(dropToUnknown.isMatch)
        assertEquals("Unknown", dropToUnknown.displayName)

        // Sau reset, 1 frame khớp sát ngưỡng (0.68 < 0.75) phải chờ xác nhận lại từ đầu
        smoother.reset()
        assertFalse(smoother.push(unknown).isMatch)
        assertFalse(smoother.push(matchAn).isMatch)

        // Điểm rất cao (>= T + 0.10 = 0.75, vd 0.83) -> xác nhận NGAY ở frame đầu tiên, không hiện Unknown vô lý
        smoother.reset()
        val veryHighMatch = MatchResult(true, "An", 1L, "An", 0.83f, null, null, 0.1, 0.65f, 0.05f)
        val instant = smoother.push(veryHighMatch)
        assertTrue(instant.isMatch)
        assertEquals("An", instant.displayName)
    }

    @Test
    fun appSettings_toMatchConfig_respectsMarginToggle() {
        val defaultCfg = AppSettings().toMatchConfig()
        assertEquals(0.60f, defaultCfg.thresholdT, 1e-5f)
        assertEquals(0.05f, defaultCfg.marginM, 1e-5f)
        assertTrue(defaultCfg.useMargin)

        val zeroMarginCfg = AppSettings(thresholdT = 0.70f, marginM = 0f).toMatchConfig()
        assertEquals(0.70f, zeroMarginCfg.thresholdT, 1e-5f)
        assertFalse(zeroMarginCfg.useMargin)
    }

    @Test
    fun recognitionLogThrottle_recordsOnlyAfterNoFaceNotFromUnknown() {
        val throttle = RecognitionLogThrottle(cooldownMs = 3_000L)

        // 1. Từ No face -> MATCH:1 => ghi 1 lần
        assertEquals(listOf("MATCH:1"), throttle.onMatchedKeys(setOf("MATCH:1"), 10_000L))

        // 2. Đứng yên hoặc tụt xuống Unknown (emptySet nhưng CHƯA No face) rồi khớp lại => KHÔNG ghi thêm
        assertEquals(emptyList<String>(), throttle.onMatchedKeys(emptySet(), 14_000L))
        assertEquals(emptyList<String>(), throttle.onMatchedKeys(setOf("MATCH:1"), 15_000L))
        assertEquals(emptyList<String>(), throttle.onMatchedKeys(setOf("MATCH:1"), 70_000L))

        // 3. Người thứ 2 bước vào chung khung hình => ghi 1 lần cho MATCH:2
        assertEquals(listOf("MATCH:2"), throttle.onMatchedKeys(setOf("MATCH:1", "MATCH:2"), 71_000L))

        // 4. Rời hẳn khung hình (No face) => mở khóa phiên mới
        throttle.onNoFace()

        // 5. Quay lại: MATCH:1 đã qua >= 3s từ 10s -> ghi mới; MATCH:2 mới ghi ở 71s nên 72.5s chưa đủ cooldown 3s
        assertEquals(listOf("MATCH:1"), throttle.onMatchedKeys(setOf("MATCH:1", "MATCH:2"), 72_500L))

        // 6. Rời hẳn (No face) rồi quay lại sau > 3s => ghi lượt mới cho MATCH:2
        throttle.onNoFace()
        assertEquals(listOf("MATCH:2"), throttle.onMatchedKeys(setOf("MATCH:2"), 76_000L))
    }

    @Test
    fun orientationRotationHelper_mapsLandscapeAnglesAndInverseBoxesAccurately() {
        // Khi UI khóa dọc (displayRotation=0) và người dùng quay ngang trái (270° -> ROTATION_90=1)
        val rotLeft = OrientationRotationHelper.orientationToSurfaceRotation(270, 0)
        assertEquals(1, rotLeft)
        val cwStepsLeft = OrientationRotationHelper.computeUprightCwSteps(displayRotation = 0, deviceRotation = rotLeft)
        assertEquals(3, cwStepsLeft) // cần xoay 90° CCW (3 bước CW) để dựng thẳng mặt

        // Quy đổi ngược bbox từ ảnh dựng thẳng (640x480) về màn hình dọc (480x640)
        val uprightBox = FaceBox(x = 200f, y = 40f, width = 120f, height = 140f, score = 0.95f)
        val mappedLeft = OrientationRotationHelper.mapBoxFromUprightToDisplay(
            box = uprightBox,
            cwSteps = cwStepsLeft,
            displayW = 480,
            displayH = 640,
        )
        assertEquals(300f, mappedLeft.x, 1e-3f) // 480 - (40 + 140)
        assertEquals(200f, mappedLeft.y, 1e-3f)
        assertEquals(140f, mappedLeft.width, 1e-3f)
        assertEquals(120f, mappedLeft.height, 1e-3f)

        // Khi Auto-Rotate BẬT (displayRotation == deviceRotation) => 0 bước xoay
        assertEquals(0, OrientationRotationHelper.computeUprightCwSteps(displayRotation = 1, deviceRotation = 1))
    }

    @Test
    fun activeLivenessController_requiresChallengePoseAndResetsOnNoFace() {
        val controller = ActiveLivenessController(holdFramesRequired = 2, random = kotlin.random.Random(1))
        // Baseline chính diện (mắt ngang ở y=100, mũi giữa x=150 y=150, miệng y=200 -> yaw≈0, pitch=0.50)
        val frontal = FaceLandmarks(100f, 100f, 200f, 100f, 150f, 150f, 120f, 200f, 180f, 200f)
        val s1 = controller.evaluate(frontal)
        assertFalse(s1.isPassed)
        assertEquals("XÁC THỰC", s1.badge)
        val challenge = s1.challenge!!

        // Giữ nguyên mặt đứng yên -> chưa vượt qua thử thách
        assertFalse(controller.evaluate(frontal).isPassed)

        // Tạo tư thế thỏa mãn đúng thử thách ngẫu nhiên đã chọn
        val targetLm = when (challenge) {
            ActiveChallengeType.TURN_LEFT -> FaceLandmarks(100f, 100f, 200f, 100f, 120f, 150f, 120f, 200f, 180f, 200f)
            ActiveChallengeType.TURN_RIGHT -> FaceLandmarks(100f, 100f, 200f, 100f, 180f, 150f, 120f, 200f, 180f, 200f)
            ActiveChallengeType.LOOK_UP -> FaceLandmarks(100f, 100f, 200f, 100f, 150f, 132f, 120f, 200f, 180f, 200f)
        }
        // Frame 1 đúng tư thế -> mới 1/2
        assertFalse(controller.evaluate(targetLm).isPassed)
        // Frame 2 giữ đúng tư thế -> VƯỢT QUA
        assertTrue(controller.evaluate(targetLm).isPassed)
        // Các frame tiếp theo vẫn giữ trạng thái đã vượt qua
        assertTrue(controller.evaluate(frontal).isPassed)

        // Sau khi No face -> phải yêu cầu xác thực lại
        controller.onNoFace()
        assertFalse(controller.evaluate(frontal).isPassed)
    }

    @Test
    fun galleryBackupManager_mergeNewSamples_appendsDistinctAndSkipsDuplicates() {
        val v1 = FloatArray(EmbeddingConverter.EMBEDDING_DIM) { if (it == 0) 1f else 0f }
        val v2 = FloatArray(EmbeddingConverter.EMBEDDING_DIM) { if (it == 1) 1f else 0f }
        val existing = PersonEntity(
            id = 7L,
            name = "An",
            embedding = EmbeddingConverter.toByteArrayList(listOf(v1)),
            sampleCount = 1,
            avatarJpeg = null,
        )
        val merged = GalleryBackupManager.mergeNewSamples(
            existing = existing,
            newSamples = listOf(v1.copyOf(), v2),
            newAvatarJpeg = byteArrayOf(1, 2, 3),
        )
        // v1 trùng sát (>0.995) bị bỏ qua, v2 khác biệt được gộp -> tổng 2 mẫu + cập nhật avatar mới
        assertEquals(2, merged.sampleCount)
        assertEquals(2, EmbeddingConverter.toTemplates(merged.embedding).size)
        assertEquals(3, merged.avatarJpeg?.size)
        assertEquals(320, AppSettings(fastDetectMode = true).yunetMaxInputSide)
        assertEquals(416, AppSettings(fastDetectMode = false).yunetMaxInputSide)
    }
}