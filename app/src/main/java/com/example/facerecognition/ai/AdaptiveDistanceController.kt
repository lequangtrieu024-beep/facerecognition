package com.example.facerecognition.ai

import kotlin.math.abs

enum class DistanceZone(val label: String, val targetZoom: Float) {
    NEAR("Gần", 1.0f),     // < 1.0m
    MID("Trung", 1.5f),    // 1.0m - 2.0m
    FAR("Xa", 2.0f),       // >= 2.0m
}

data class AdaptiveDistanceDecision(
    val zone: DistanceZone,
    val recommendedZoom: Float,
    val zoomChanged: Boolean,
    val smoothedDistanceM: Float,
)

/**
 * Bộ điều khiển tự động chuyển đổi Zoom & chế độ xử lý theo **khoảng cách thực (mét)**
 * khớp 100% với chỉ số `Cách ~X.Xm` của CameraOpticsCalculator trên cả OPPO và XVN:
 * - Gần (`< 1.0 m`): Zoom `1.0x`, YuNet nhanh `320px`, MiniFASNet chuẩn `0.65`.
 * - Tầm trung (`1.0 m – 2.0 m`): Zoom `1.5x`, MiniFASNet `0.55`, Unsharp Mask + Fusion khi cần.
 * - Xa (`>= 2.0 m`): Zoom `2.0x`, YuNet `480px` + High-Res ROI + Fusion 4 frame + Schmitt hold.
 *   (Mức `3.0x` vẫn giữ sẵn nút bấm tay để không tự phóng quá to đùng bất ngờ trên màn hình.)
 *
 * Dùng EMA smoothing + vùng trễ Hysteresis quanh biên 1.0m (`0.92..1.08m`) và 2.0m (`1.88..2.08m`)
 * + cooldown 900ms để chuyển mượt từng nấc, không bao giờ nhảy qua lại.
 */
class AdaptiveDistanceController(
    private val switchCooldownMs: Long = 900L,
    private val noFaceResetDelayMs: Long = 2_500L,
) {
    private var currentZone: DistanceZone = DistanceZone.NEAR
    private var smoothedDistanceM: Float = -1f
    private var lastZoomSwitchMs: Long = -switchCooldownMs
    private var noFaceSinceMs: Long = -1L

    fun update(
        estimatedDistanceM: Float?,
        currentZoomRatio: Float,
        maxSafeZoom: Float,
        nowElapsedMs: Long,
        tooCloseTriggered: Boolean = false,
    ): AdaptiveDistanceDecision {
        val safeMax = maxSafeZoom.coerceAtLeast(1.0f)
        val safeZoom = currentZoomRatio.coerceIn(1.0f, safeMax)

        // Không có mặt trong khung > 2.5s -> tự lùi về 1.0x mở góc quét rộng nhất
        if (estimatedDistanceM == null || estimatedDistanceM <= 0f) {
            if (noFaceSinceMs < 0L) {
                noFaceSinceMs = nowElapsedMs
            }
            if ((nowElapsedMs - noFaceSinceMs) >= noFaceResetDelayMs && currentZone != DistanceZone.NEAR) {
                currentZone = DistanceZone.NEAR
                smoothedDistanceM = -1f
                lastZoomSwitchMs = nowElapsedMs
                return AdaptiveDistanceDecision(
                    zone = DistanceZone.NEAR,
                    recommendedZoom = 1.0f,
                    zoomChanged = safeZoom > 1.05f,
                    smoothedDistanceM = 0f,
                )
            }
            return AdaptiveDistanceDecision(
                zone = currentZone,
                recommendedZoom = currentZone.targetZoom.coerceIn(1.0f, safeMax),
                zoomChanged = false,
                smoothedDistanceM = if (smoothedDistanceM >= 0f) smoothedDistanceM else 0f,
            )
        }

        noFaceSinceMs = -1L

        // Nếu chạm cảnh báo QUÁ GẦN lúc đang zoom -> lùi ngay lập tức về 1.0x (bỏ qua cooldown)
        if (tooCloseTriggered && currentZone != DistanceZone.NEAR) {
            currentZone = DistanceZone.NEAR
            smoothedDistanceM = 0.6f
            lastZoomSwitchMs = nowElapsedMs
            return AdaptiveDistanceDecision(
                zone = DistanceZone.NEAR,
                recommendedZoom = 1.0f,
                zoomChanged = safeZoom > 1.05f,
                smoothedDistanceM = smoothedDistanceM,
            )
        }

        // Lọc mượt khoảng cách ước lượng (mét) bằng EMA (đã bất biến theo mức Zoom)
        smoothedDistanceM = if (smoothedDistanceM < 0f) {
            estimatedDistanceM
        } else {
            smoothedDistanceM * 0.65f + estimatedDistanceM * 0.35f
        }

        val desiredZone = evaluateZoneWithHysteresis(currentZone, smoothedDistanceM)
        val canSwitchNow = (nowElapsedMs - lastZoomSwitchMs) >= switchCooldownMs

        return if (desiredZone != currentZone && canSwitchNow) {
            val steppedZone = stepOneZoneToward(currentZone, desiredZone)
            val prevTarget = currentZone.targetZoom.coerceIn(1.0f, safeMax)
            val nextTarget = steppedZone.targetZoom.coerceIn(1.0f, safeMax)
            currentZone = steppedZone
            lastZoomSwitchMs = nowElapsedMs
            AdaptiveDistanceDecision(
                zone = steppedZone,
                recommendedZoom = nextTarget,
                zoomChanged = abs(nextTarget - prevTarget) >= 0.05f || abs(nextTarget - safeZoom) >= 0.05f,
                smoothedDistanceM = smoothedDistanceM,
            )
        } else {
            val target = currentZone.targetZoom.coerceIn(1.0f, safeMax)
            AdaptiveDistanceDecision(
                zone = currentZone,
                recommendedZoom = target,
                zoomChanged = false,
                smoothedDistanceM = smoothedDistanceM,
            )
        }
    }

    fun syncManualZoom(zoomRatio: Float, nowElapsedMs: Long) {
        currentZone = when {
            zoomRatio >= 1.75f -> DistanceZone.FAR
            zoomRatio >= 1.25f -> DistanceZone.MID
            else -> DistanceZone.NEAR
        }
        lastZoomSwitchMs = nowElapsedMs
        noFaceSinceMs = -1L
    }

    fun reset() {
        currentZone = DistanceZone.NEAR
        smoothedDistanceM = -1f
        lastZoomSwitchMs = -switchCooldownMs
        noFaceSinceMs = -1L
    }

    private fun stepOneZoneToward(current: DistanceZone, target: DistanceZone): DistanceZone {
        val diff = target.ordinal - current.ordinal
        return when {
            diff > 0 -> DistanceZone.entries[(current.ordinal + 1).coerceAtMost(DistanceZone.entries.lastIndex)]
            diff < 0 -> DistanceZone.entries[(current.ordinal - 1).coerceAtLeast(0)]
            else -> current
        }
    }

    private fun evaluateZoneWithHysteresis(current: DistanceZone, distM: Float): DistanceZone {
        // Mốc chuẩn theo yêu cầu: Gần (< 1.0m), Trung (1.0m - 2.0m), Xa (>= 2.0m)
        // Kèm vùng trễ ±0.08m quanh 1.0m và ±0.10m quanh 2.0m chống nhảy qua lại ngay biên
        return when (current) {
            DistanceZone.NEAR -> when {
                distM >= 2.08f -> DistanceZone.FAR
                distM >= 1.08f -> DistanceZone.MID
                else -> DistanceZone.NEAR
            }
            DistanceZone.MID -> when {
                distM <= 0.92f -> DistanceZone.NEAR
                distM >= 2.08f -> DistanceZone.FAR
                else -> DistanceZone.MID
            }
            DistanceZone.FAR -> when {
                distM <= 0.92f -> DistanceZone.NEAR
                distM <= 1.88f -> DistanceZone.MID
                else -> DistanceZone.FAR
            }
        }
    }
}
