package com.example.facerecognition.ui.overlay

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import com.example.facerecognition.ai.FaceMatcher
import com.example.facerecognition.ai.MiniFASNetSpoofDetector
import com.example.facerecognition.data.AppSettings

/**
 * Cụm điều khiển Zoom & độ phân giải 1 chạm dùng chung cho cả OPPO (CameraX)
 * lẫn XVN (Cam PC / Video dùng Digital ROI Crop Zoom):
 * - Gọn gàng vừa khít mọi màn hình điện thoại (không bị tràn/cắt mép phải).
 * - Gồm: Auto (Gần/Trung/Xa) · 1080p/720p/480p · 1x / 1.5x / 2x / 3x · Kéo (thanh trượt).
 * - Tự hiển thị thẻ T & Liveness đang áp dụng ở thanh phụ nhỏ gọn ngay phía trên khi Zoom >= 1.5x hoặc mở Kéo.
 */
@Composable
fun SmartZoomControlBar(
    zoomRatio: Float,
    maxSafeZoom: Float,
    showSlider: Boolean,
    onToggleSlider: () -> Unit,
    onSelectZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
    hdRoiLabel: String? = null,
    onCycleResolution: (() -> Unit)? = null,
    autoEnabled: Boolean = false,
    autoZoneLabel: String? = null,
    onToggleAuto: (() -> Unit)? = null,
) {
    val canZoom = maxSafeZoom > 1.05f
    val presets = buildList {
        add(1.0f)
        if (maxSafeZoom >= 1.5f) add(1.5f)
        if (maxSafeZoom >= 2.0f) add(2.0f)
        if (maxSafeZoom >= 2.95f) {
            add(3.0f.coerceAtMost(maxSafeZoom))
        } else if (maxSafeZoom > 2.15f) {
            add((maxSafeZoom * 10f).roundToInt() / 10f)
        } else if (maxSafeZoom > 1.15f && maxSafeZoom < 1.5f) {
            add((maxSafeZoom * 10f).roundToInt() / 10f)
        }
    }.distinct()

    val activeT = FaceMatcher.effectiveThresholdForZoom(AppSettings.DEFAULT_THRESHOLD_T, zoomRatio)
    val activeLivenessTh = MiniFASNetSpoofDetector.effectiveRealThresholdForZoom(zoomRatio)
    val isZoomRelaxed = canZoom && zoomRatio >= MiniFASNetSpoofDetector.ZOOM_RELAX_TRIGGER_RATIO

    Column(
        modifier = modifier.padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // Thanh phụ phía trên: hiện khi mở thanh trượt Kéo hoặc khi Zoom >= 1.5x đang tự nới T & Liveness
        if (canZoom && (showSlider || isZoomRelaxed)) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xD90B1220),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                modifier = Modifier.widthIn(max = 300.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = if (showSlider) 2.dp else 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (showSlider) {
                        Text(
                            text = String.format(Locale.US, "%.2fx", zoomRatio),
                            color = Color(0xFF7DD3FC),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Slider(
                            value = zoomRatio.coerceIn(1.0f, maxSafeZoom),
                            onValueChange = { raw ->
                                val snapped = (raw * 20f).roundToInt() / 20f
                                onSelectZoom(snapped)
                            },
                            valueRange = 1.0f..maxSafeZoom,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFF38BDF8),
                                activeTrackColor = Color(0xFF2563EB),
                                inactiveTrackColor = Color(0xFF334155),
                            ),
                        )
                    }
                    Text(
                        text = String.format(Locale.US, "T=%.2f", activeT),
                        color = Color(0xFFBAE6FD),
                        fontSize = 10.2.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (isZoomRelaxed) {
                        Text(
                            text = String.format(Locale.US, "· Liveness=%.2f", activeLivenessTh),
                            color = Color(0xFFFDE68A),
                            fontSize = 10.2.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        // Thanh điều khiển chính 1 dòng gọn gàng, vừa khít chiều ngang điện thoại
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xCC0B1220),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (canZoom && onToggleAuto != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (autoEnabled) {
                            Color(0xFF10B981).copy(alpha = 0.28f)
                        } else {
                            Color.White.copy(alpha = 0.08f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (autoEnabled) Color(0xFF34D399) else Color.White.copy(alpha = 0.16f),
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onToggleAuto),
                    ) {
                        Text(
                            text = if (autoEnabled && !autoZoneLabel.isNullOrBlank()) {
                                "Auto:$autoZoneLabel"
                            } else {
                                "Auto"
                            },
                            color = if (autoEnabled) Color(0xFFA7F3D0) else Color(0xFFCBD5E1),
                            fontSize = 10.2.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                if (hdRoiLabel != null || onCycleResolution != null) {
                    val shortRoi = when {
                        hdRoiLabel == null -> "480p"
                        hdRoiLabel.contains("1080") || hdRoiLabel.contains("Full HD", ignoreCase = true) -> "1080p"
                        hdRoiLabel.contains("720") -> "720p"
                        hdRoiLabel.contains("480") -> "480p"
                        else -> hdRoiLabel
                    }
                    val isFhd = shortRoi == "1080p"
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isFhd) {
                            Color(0xFF10B981).copy(alpha = 0.28f)
                        } else {
                            Color(0xFF38BDF8).copy(alpha = 0.20f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isFhd) Color(0xFF34D399) else Color(0xFF38BDF8).copy(alpha = 0.50f),
                        ),
                        modifier = if (onCycleResolution != null) {
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(onClick = onCycleResolution)
                        } else {
                            Modifier
                        },
                    ) {
                        Text(
                            text = shortRoi,
                            color = if (isFhd) Color(0xFFA7F3D0) else Color(0xFFBAE6FD),
                            fontSize = 10.2.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                if (canZoom) {
                    presets.forEach { preset ->
                        val isSelected = abs(zoomRatio - preset) < 0.06f
                        val label = if (abs(preset - preset.roundToInt()) < 0.05f) {
                            "${preset.roundToInt()}x"
                        } else {
                            String.format(Locale.US, "%.1fx", preset)
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) Color(0xFF2563EB).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) Color(0xFF38BDF8) else Color.Transparent,
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectZoom(preset) },
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) Color.White else Color(0xFFCBD5E1),
                                fontSize = 10.8.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (showSlider) Color(0xFF38BDF8).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onToggleSlider),
                    ) {
                        Text(
                            text = if (showSlider) "Ẩn" else "Kéo",
                            color = Color(0xFFE2E8F0),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
