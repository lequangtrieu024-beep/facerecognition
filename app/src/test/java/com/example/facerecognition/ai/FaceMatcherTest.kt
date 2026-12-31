package com.example.facerecognition.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.facerecognition.data.AppSettings
import com.example.facerecognition.data.CaptureResolutionMode
import com.example.facerecognition.data.EmbeddingConverter
import com.example.facerecognition.data.GalleryBackupManager
import com.example.facerecognition.data.PersonEntity
import com.example.facerecognition.media.CameraOpticsCalculator
import com.example.facerecognition.media.DigitalZoomHelper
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
        assertEquals(480, AppSettings(fastDetectMode = false).yunetMaxInputSide)
        assertEquals(480, AppSettings(fastDetectMode = false).effectiveYunetInputSide("COOL"))
        assertEquals(384, AppSettings(fastDetectMode = false).effectiveYunetInputSide("WARM"))
        assertEquals(320, AppSettings(fastDetectMode = false).effectiveYunetInputSide("HOT"))
        assertEquals(320, AppSettings(fastDetectMode = true).effectiveYunetInputSide("COOL"))
    }

    @Test
    fun roundRobinFaceScheduler_prioritizesUrgentAndRotatesFairlyOneFacePerFrame() {
        val scheduler = RoundRobinFaceScheduler()

        // Track 2 mới vào khung (urgent) phải được ưu tiên hơn Track 1 chỉ đến hạn làm mới định kỳ
        val pickUrgent = scheduler.selectTrackForFrame(
            listOf(
                ScheduledTrackCandidate(trackId = 1, needsUrgentInference = false, needsPeriodicRefresh = true, framesSinceLastHeavy = 10, faceArea = 10_000f),
                ScheduledTrackCandidate(trackId = 2, needsUrgentInference = true, needsPeriodicRefresh = true, framesSinceLastHeavy = Int.MAX_VALUE, faceArea = 5_000f),
            )
        )
        assertEquals(2, pickUrgent)

        // Khi cả 3 mặt đều đã ổn định và cùng đến hạn làm mới -> xoay vòng Round-Robin từng mặt/frame
        val periodic = listOf(
            ScheduledTrackCandidate(trackId = 1, needsUrgentInference = false, needsPeriodicRefresh = true, framesSinceLastHeavy = 12, faceArea = 8_000f),
            ScheduledTrackCandidate(trackId = 2, needsUrgentInference = false, needsPeriodicRefresh = true, framesSinceLastHeavy = 12, faceArea = 8_000f),
            ScheduledTrackCandidate(trackId = 3, needsUrgentInference = false, needsPeriodicRefresh = true, framesSinceLastHeavy = 12, faceArea = 8_000f),
        )
        assertEquals(3, scheduler.selectTrackForFrame(periodic))
        assertEquals(1, scheduler.selectTrackForFrame(periodic))
        assertEquals(2, scheduler.selectTrackForFrame(periodic))
        assertEquals(3, scheduler.selectTrackForFrame(periodic))
    }

    @Test
    fun highResRoiBounds_expandsSmallFaceWithinFrameLimits() {
        // Mặt nhỏ 24x28 ở giữa ảnh 640x480 -> ROI tối thiểu 96x96 nằm gọn trong ảnh
        val smallFace = FaceBox(x = 300f, y = 220f, width = 24f, height = 28f, score = 0.85f)
        val roi = YuNetLiveDetector.computeHighResRoiBounds(smallFace, imgW = 640, imgH = 480)
        assertEquals(96, roi.width)
        assertEquals(96, roi.height)
        assertTrue(roi.left in 0..639 && roi.right in 0..639)
        assertTrue(roi.top in 0..479 && roi.bottom in 0..479)
        assertTrue(roi.left <= 300 && roi.right >= 324)

        // Mặt nhỏ sát góc trên-trái (0, 0) không bị âm tọa độ
        val cornerFace = FaceBox(x = 4f, y = 4f, width = 24f, height = 24f, score = 0.80f)
        val cornerRoi = YuNetLiveDetector.computeHighResRoiBounds(cornerFace, imgW = 640, imgH = 480)
        assertEquals(0, cornerRoi.left)
        assertEquals(0, cornerRoi.top)
        assertEquals(96, cornerRoi.width)
    }

    @Test
    fun facePoseGuard_allowsMildAnglesAndBlocksExtremeYawOrPitch() {
        // Nhìn thẳng (yaw ~ 0°, pitch ~ 0°) -> hợp lệ
        val frontal = FaceLandmarks(100f, 100f, 200f, 100f, 150f, 150f, 120f, 200f, 180f, 200f)
        assertFalse(FacePoseGuard.evaluate(frontal).isExtremeAngle)

        // Hơi nghiêng ~21° (trong biên ±30° của multi-template 5 góc) -> vẫn hợp lệ
        val mildTurn = FaceLandmarks(100f, 100f, 200f, 100f, 175f, 150f, 120f, 200f, 180f, 200f)
        assertFalse(FacePoseGuard.evaluate(mildTurn).isExtremeAngle)

        // Quay ngang mạnh ~38° (> 30°) -> tạm dừng Spoof & nhắc nhìn thẳng
        val extremeYaw = FaceLandmarks(100f, 100f, 200f, 100f, 195f, 150f, 120f, 200f, 180f, 200f)
        val yawVerdict = FacePoseGuard.evaluate(extremeYaw)
        assertTrue(yawVerdict.isExtremeAngle)
        assertEquals(FacePoseGuard.BADGE_LOOK_STRAIGHT, yawVerdict.badge)
        assertEquals(FacePoseGuard.HINT_LOOK_STRAIGHT, yawVerdict.hint)

        // Ngẩng mạnh ~31° (pitchRatio = 0.25 -> |pitch| > 25°) -> tạm dừng Spoof & nhắc nhìn thẳng
        val extremePitchUp = FaceLandmarks(100f, 100f, 200f, 100f, 150f, 125f, 120f, 200f, 180f, 200f)
        assertTrue(FacePoseGuard.evaluate(extremePitchUp).isExtremeAngle)

        // Đầu nằm ngang (roll ~ 90°, 2 mắt xếp dọc và miệng nằm sang ngang) -> tạm dừng Spoof & nhắc giữ thẳng đầu
        val sidewaysHead = FaceLandmarks(
            rightEyeX = 100f, rightEyeY = 100f,
            leftEyeX = 100f, leftEyeY = 200f,
            noseX = 150f, noseY = 150f,
            rightMouthX = 200f, rightMouthY = 120f,
            leftMouthX = 200f, leftMouthY = 180f,
        )
        val rollVerdict = FacePoseGuard.evaluate(sidewaysHead)
        assertTrue(rollVerdict.isExtremeAngle)
        assertEquals(90f, kotlin.math.abs(rollVerdict.rollDeg), 1f)
        assertEquals(FacePoseGuard.BADGE_KEEP_HEAD_UPRIGHT, rollVerdict.badge)
        assertEquals(FacePoseGuard.HINT_KEEP_HEAD_UPRIGHT, rollVerdict.hint)
    }

    @Test
    fun digitalZoomHelper_computesCenteredRoiAndClampsMaxSafeZoom() {
        // 1.0x giữ nguyên toàn khung 1280x720
        val full = DigitalZoomHelper.computeCenterCropBounds(1280, 720, 1.0f)
        assertEquals(0, full.left)
        assertEquals(0, full.top)
        assertEquals(1280, full.width)
        assertEquals(720, full.height)

        // 1.5x cắt trung tâm đúng 853x480
        val z15 = DigitalZoomHelper.computeCenterCropBounds(1280, 720, 1.5f)
        assertEquals(853, z15.width)
        assertEquals(480, z15.height)
        assertEquals((1280 - 853) / 2, z15.left)
        assertEquals((720 - 480) / 2, z15.top)

        // 3.0x cắt trung tâm đúng 427x240, và vượt 3.0x (vd 5.0x) bị khóa chặt ở 3.0x
        val z30 = DigitalZoomHelper.computeCenterCropBounds(1280, 720, 3.0f)
        assertEquals(427, z30.width)
        assertEquals(240, z30.height)
        val zClamped = DigitalZoomHelper.computeCenterCropBounds(1280, 720, 5.0f)
        assertEquals(z30, zClamped)

        // Trên XVN khi zoom 1.8x vào mặt ở xa (30px trên khung crop 711x400):
        // ở 1.0x bị chặn "QUÁ XA" (< 52px), nhưng ở digitalZoomRatio = 1.8x (52 / 1.8 = 28.9px) phải cho nhận diện!
        val blockedAt1x = MatchQualityGate.evaluate(
            faceWidth = 30f,
            faceScore = 0.70f,
            frameWidth = 711,
            frameHeight = 400,
            minFaceWidthPx = 52f,
            digitalZoomRatio = 1.0f,
        )
        assertFalse(blockedAt1x.isAcceptable)
        assertEquals("QUÁ XA", blockedAt1x.badge)

        val passedAt18x = MatchQualityGate.evaluate(
            faceWidth = 30f,
            faceScore = 0.70f,
            frameWidth = 711,
            frameHeight = 400,
            minFaceWidthPx = 52f,
            digitalZoomRatio = 1.8f,
        )
        assertTrue(passedAt18x.isAcceptable)
    }

    @Test
    fun fuseEmbeddings_boostsNoisyFarGenuineAndKeepsImpostorLow() {
        val target = FaceMatcher.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
        // 4 frame người quen đứng xa bị nhiễu ngược chiều nhau -> mỗi frame đơn lẻ chỉ ~0.55 (< 0.60)
        val noisyGenuineFrames = listOf(
            FaceMatcher.l2Normalize(floatArrayOf(0.55f, 0.83f, 0f, 0f)),
            FaceMatcher.l2Normalize(floatArrayOf(0.55f, -0.83f, 0f, 0f)),
            FaceMatcher.l2Normalize(floatArrayOf(0.55f, 0f, 0.83f, 0f)),
            FaceMatcher.l2Normalize(floatArrayOf(0.55f, 0f, -0.83f, 0f)),
        )
        for (single in noisyGenuineFrames) {
            assertTrue(FaceMatcher.cosineSimilarity(single, target) < 0.60f)
        }
        // Sau khi gộp trung bình L2 4 frame -> nhiễu triệt tiêu, cosine vượt xa ngưỡng 0.60!
        val fusedGenuine = FaceMatcher.fuseEmbeddings(noisyGenuineFrames)
        assertTrue(FaceMatcher.cosineSimilarity(fusedGenuine, target) > 0.99f)

        // Người lạ đứng xa (vector gốc vuông góc trục target) dù có nhiễu vẫn giữ cosine thấp
        val noisyImpostorFrames = listOf(
            FaceMatcher.l2Normalize(floatArrayOf(0.20f, 0.95f, 0.24f, 0f)),
            FaceMatcher.l2Normalize(floatArrayOf(-0.10f, 0.96f, -0.26f, 0f)),
            FaceMatcher.l2Normalize(floatArrayOf(0.15f, 0.98f, 0.12f, 0f)),
            FaceMatcher.l2Normalize(floatArrayOf(-0.05f, 0.99f, -0.10f, 0f)),
        )
        val fusedImpostor = FaceMatcher.fuseEmbeddings(noisyImpostorFrames)
        assertTrue(FaceMatcher.cosineSimilarity(fusedImpostor, target) < 0.30f)
    }

    @Test
    fun temporalSmoother_schmittHoldBandPreventsZoomFlickerWhileBlockingStrangers() {
        val smoother = MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2)
        val match62 = MatchResult(true, "An", 1L, "An", 0.62f, null, null, 0.1, 0.60f, 0.05f)
        val slightDip57 = MatchResult(false, "Unknown", 1L, "An", 0.57f, null, null, 0.1, 0.60f, 0.05f)
        val deepDrop35 = MatchResult(false, "Unknown", 1L, "An", 0.35f, null, null, 0.1, 0.60f, 0.05f)

        // Người lạ chưa từng vượt T (điểm 0.57 < 0.60) -> LUÔN là Unknown
        assertFalse(smoother.push(slightDip57).isMatch)
        assertFalse(smoother.push(slightDip57).isMatch)

        // Sau khi xác nhận An (2 frame >= 0.60): dù các frame tầm xa / zoom 1.8x dao động 0.57 (trong dải T - 0.05)
        // vẫn giữ ổn định tên "An", KHÔNG nhảy nháy Unknown!
        assertFalse(smoother.push(match62).isMatch)
        assertTrue(smoother.push(match62).isMatch)
        assertEquals("An", smoother.push(slightDip57).displayName)
        assertEquals("An", smoother.push(slightDip57).displayName)
        assertEquals("An", smoother.push(slightDip57).displayName)

        // Nhưng nếu thực sự rớt sâu (0.35 < 0.55) 2 frame liên tiếp -> thả về Unknown ngay
        assertTrue(smoother.push(deepDrop35).isMatch) // 1 frame rung đơn lẻ vẫn giữ
        val released = smoother.push(deepDrop35)      // frame 2 rớt sâu -> Unknown
        assertFalse(released.isMatch)
        assertEquals("Unknown", released.displayName)
    }

    @Test
    fun cameraOpticsCalculator_computesLineWidthDistanceAndFullHdMaxRange() {
        // XVN Webcam PC (FOV 70°): ở 1m rộng ngang ~1.40m (1.0x), ~0.70m (2.0x), ~0.467m (3.0x)
        assertEquals(1.40f, CameraOpticsCalculator.computeLineWidthM(70f, 1.0f, 1.0f), 0.01f)
        assertEquals(0.70f, CameraOpticsCalculator.computeLineWidthM(70f, 1.0f, 2.0f), 0.01f)
        assertEquals(0.467f, CameraOpticsCalculator.computeLineWidthM(70f, 1.0f, 3.0f), 0.01f)

        // OPPO Cam sau dọc 4:3 (FOV 51°): ở 2m rộng ngang ~1.91m
        assertEquals(1.91f, CameraOpticsCalculator.computeLineWidthM(51f, 2.0f, 1.0f), 0.02f)

        // Mặt rộng ~133px trên khung HD 1280x720 (70°) -> ước lượng khoảng cách ~1.0m, rộng ngang ~1.40m
        val hdSummary = CameraOpticsCalculator.computeSummary(
            baseHorizontalFovDeg = 70f,
            frameWidth = 1280,
            frameHeight = 720,
            zoomRatio = 1.0f,
            minFaceWidthPx = 52f,
            yunetMaxInputSide = 480,
            primaryFaceWidthPx = 133f,
            isDigitalCrop = true,
        )
        assertEquals(1.0f, hdSummary.estimatedFaceDistanceM ?: 0f, 0.05f)
        assertEquals(1.40f, hdSummary.lineWidthAtFaceM ?: 0f, 0.06f)
        // Quy tắc TC4: dòng HUD quang học không chứa "%"
        assertFalse(hdSummary.toHudLine().contains("%"))

        // Full HD 1920x1080 cắt Digital ROI 3.0x (640x360) cho tầm xa nhận diện cao hơn hẳn 480p 1.0x
        val sdSummary = CameraOpticsCalculator.computeSummary(
            baseHorizontalFovDeg = 70f,
            frameWidth = 640,
            frameHeight = 480,
            zoomRatio = 1.0f,
            minFaceWidthPx = 52f,
            yunetMaxInputSide = 480,
            isDigitalCrop = true,
        )
        val fhdZoom3Summary = CameraOpticsCalculator.computeSummary(
            baseHorizontalFovDeg = 70f,
            frameWidth = 640,
            frameHeight = 360,
            zoomRatio = 3.0f,
            minFaceWidthPx = 52f,
            yunetMaxInputSide = 480,
            isDigitalCrop = true,
        )
        assertTrue(fhdZoom3Summary.maxRecognizeDistanceM > sdSummary.maxRecognizeDistanceM * 2f)

        // CaptureResolutionMode tương thích ngược cờ HD cũ
        assertEquals(CaptureResolutionMode.HD_720P, CaptureResolutionMode.fromStoredName(null, legacyHdFlag = true))
        assertEquals(CaptureResolutionMode.FHD_1080P, CaptureResolutionMode.fromStoredName("FHD_1080P", legacyHdFlag = false))
        assertEquals(1920, CaptureResolutionMode.FHD_1080P.targetWidth)
        assertEquals(1080, CaptureResolutionMode.FHD_1080P.targetHeight)
    }

    @Test
    fun adaptiveDistanceController_followsExactMeterRangesNear1mMid1to2mFar2mPlus() {
        val ctrl = AdaptiveDistanceController(switchCooldownMs = 900L, noFaceResetDelayMs = 2_500L)

        // 1. Gần (< 1.0m, vd 0.8m) -> giữ NEAR (1.0x)
        val dNear = ctrl.update(0.80f, currentZoomRatio = 1.0f, maxSafeZoom = 3.0f, nowElapsedMs = 0L)
        assertEquals(DistanceZone.NEAR, dNear.zone)
        assertEquals(1.0f, dNear.recommendedZoom, 1e-4f)
        assertFalse(dNear.zoomChanged)

        // 2. Bước ra tầm trung (1.0m - 2.0m, vd 1.5m) -> chuyển lên MID (1.5x)
        var decision = dNear
        var t = 1_000L
        repeat(4) {
            decision = ctrl.update(1.50f, currentZoomRatio = decision.recommendedZoom, maxSafeZoom = 3.0f, nowElapsedMs = t)
            t += 100L
        }
        assertEquals(DistanceZone.MID, decision.zone)
        assertEquals(1.5f, decision.recommendedZoom, 1e-4f)

        // 3. Bước ra xa (>= 2.0m, vd 2.4m) sau cooldown -> chuyển lên FAR (2.0x), KHÔNG nhảy to đùng lên 3.0x
        t += 1_000L
        repeat(5) {
            decision = ctrl.update(2.40f, currentZoomRatio = decision.recommendedZoom, maxSafeZoom = 3.0f, nowElapsedMs = t)
            t += 100L
        }
        assertEquals(DistanceZone.FAR, decision.zone)
        assertEquals(2.0f, decision.recommendedZoom, 1e-4f)

        // 4. Tiến sát gây cảnh báo QUÁ GẦN -> lùi ngay lập tức về 1.0x (bỏ qua cooldown)
        val tooClose = ctrl.update(
            estimatedDistanceM = 0.55f,
            currentZoomRatio = 2.0f,
            maxSafeZoom = 3.0f,
            nowElapsedMs = t + 100L,
            tooCloseTriggered = true,
        )
        assertEquals(DistanceZone.NEAR, tooClose.zone)
        assertEquals(1.0f, tooClose.recommendedZoom, 1e-4f)
        assertTrue(tooClose.zoomChanged)

        // 5. Khi ở FAR rồi rời khỏi khung hình (No face) > 2.5s -> tự lùi về 1.0x
        ctrl.syncManualZoom(2.0f, nowElapsedMs = 20_000L)
        assertFalse(ctrl.update(null, currentZoomRatio = 2.0f, maxSafeZoom = 3.0f, nowElapsedMs = 20_500L).zoomChanged)
        val nf2 = ctrl.update(null, currentZoomRatio = 2.0f, maxSafeZoom = 3.0f, nowElapsedMs = 23_100L)
        assertEquals(DistanceZone.NEAR, nf2.zone)
        assertEquals(1.0f, nf2.recommendedZoom, 1e-4f)
        assertTrue(nf2.zoomChanged)
    }

    @Test
    fun effectiveThresholdForZoom_adaptsAndRequiresThreeVotesInRelaxedBand() {
        assertEquals(0.60f, FaceMatcher.effectiveThresholdForZoom(0.60f, 1.0f), 1e-5f)
        assertEquals(0.58f, FaceMatcher.effectiveThresholdForZoom(0.60f, 1.5f), 1e-5f)
        assertEquals(0.55f, FaceMatcher.effectiveThresholdForZoom(0.60f, 2.0f), 1e-5f)
        assertEquals(0.55f, FaceMatcher.effectiveThresholdForZoom(0.60f, 3.0f), 1e-5f)

        // Khi T tự nới xuống 0.55 ở Zoom 2.0x, điểm 0.57 (< 0.60) bắt buộc đủ 3/3 frame liên tiếp mới chốt
        val smoother = MatchTemporalSmoother(windowSize = 3, confirmVotesRequired = 2)
        val farMatch57 = MatchResult(true, "An", 1L, "An", 0.57f, null, null, 0.1, 0.55f, 0.05f)
        assertFalse(smoother.push(farMatch57).isMatch) // frame 1/3 -> Unknown
        assertFalse(smoother.push(farMatch57).isMatch) // frame 2/3 -> vẫn Unknown (siết chặt hơn 2/3)
        val confirmed = smoother.push(farMatch57)       // frame 3/3 -> ĐÃ KHỚP!
        assertTrue(confirmed.isMatch)
        assertEquals("An", confirmed.displayName)
    }
}