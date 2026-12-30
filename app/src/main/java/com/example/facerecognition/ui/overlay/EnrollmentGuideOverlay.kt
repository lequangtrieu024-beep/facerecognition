package com.example.facerecognition.ui.overlay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.facerecognition.ui.theme.FacerecognitionTheme
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import com.example.facerecognition.enrollment.EnrollPoseSlot
import com.example.facerecognition.enrollment.EnrollStatusLevel
import com.example.facerecognition.enrollment.EnrollmentUiState

/**
 * Giao diện hướng dẫn đăng ký khuôn mặt có khung oval định vị giữa màn hình,
 * thanh tiến trình giữ ổn định tự chụp (auto-capture), phản hồi thời gian thực,
 * rung nhẹ khi chụp xong 1 góc và nút Chụp tay / Bỏ qua dự phòng.
 */
@Composable
fun EnrollmentGuideOverlay(
    state: EnrollmentUiState,
    showMetrics: Boolean,
    onManualCapture: () -> Unit,
    onSkipSlot: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var flashGreen by remember { mutableStateOf(false) }

    LaunchedEffect(state.captureFlashCount) {
        if (state.captureFlashCount > 0) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            flashGreen = true
            delay(320.milliseconds)
            flashGreen = false
        }
    }

    val targetBorderColor = when {
        flashGreen || state.statusLevel == EnrollStatusLevel.CAPTURED -> Color(0xFF10B981)
        state.statusLevel == EnrollStatusLevel.READY -> Color(0xFF34D399)
        state.statusLevel == EnrollStatusLevel.WARNING -> Color(0xFFF59E0B)
        state.statusLevel == EnrollStatusLevel.GUIDING -> Color(0xFF38BDF8)
        else -> Color.White.copy(alpha = 0.78f)
    }
    val borderColor by animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = tween(180),
        label = "ovalBorderColor",
    )

    val holdFraction by animateFloatAsState(
        targetValue = (state.holdFrames.toFloat() / state.requiredHoldFrames.coerceAtLeast(1)).coerceIn(0f, 1f),
        animationSpec = tween(120),
        label = "holdProgress",
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Lớp phủ mờ ngoài khung oval + viền oval + vòng tiến độ tự chụp
        Canvas(modifier = Modifier.fillMaxSize()) {
            val isLandscape = size.width > size.height
            val ovalHeight = if (isLandscape) {
                min(size.height * 0.50f, 380.dp.toPx())
            } else {
                min(size.width * 0.84f, size.height * 0.42f)
            }
            val ovalWidth = ovalHeight * 0.76f
            val left = (size.width - ovalWidth) / 2f
            val top = (size.height - ovalHeight) / 2f + (if (isLandscape) 12.dp.toPx() else 20.dp.toPx())
            val ovalRect = Rect(left, top, left + ovalWidth, top + ovalHeight)

            // Đục lỗ oval bằng EvenOdd (tương thích mọi GPU Android)
            val scrimPath = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                addOval(ovalRect)
            }
            drawPath(scrimPath, color = Color.Black.copy(alpha = 0.58f))

            // Viền nền oval
            drawOval(
                color = borderColor.copy(alpha = if (flashGreen) 1f else 0.72f),
                topLeft = Offset(left, top),
                size = Size(ovalWidth, ovalHeight),
                style = Stroke(width = if (flashGreen) 6.dp.toPx() else 3.dp.toPx()),
            )

            // Vòng tiến độ giữ ổn định (holdFrames / requiredHoldFrames)
            if (holdFraction > 0f) {
                val pad = 8.dp.toPx()
                drawArc(
                    color = Color(0xFF10B981),
                    startAngle = -90f,
                    sweepAngle = 360f * holdFraction,
                    useCenter = false,
                    topLeft = Offset(left - pad, top - pad),
                    size = Size(ovalWidth + pad * 2f, ovalHeight + pad * 2f),
                    style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        // Thẻ tiêu đề + tiến trình 5 góc mặt phía trên
        Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0F172A).copy(alpha = 0.90f),
            border = BorderStroke(1.dp, borderColor.copy(alpha = 0.55f)),
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Đăng ký tự động · ${state.capturedCount}/${state.totalSlots}",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = borderColor.copy(alpha = 0.22f),
                    ) {
                        Text(
                            text = state.currentSlot.label,
                            color = borderColor,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                // 5 chấm tròn / thẻ góc mặt
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EnrollPoseSlot.entries.forEachIndexed { idx, slot ->
                        val isDone = slot in state.capturedSlots
                        val isCurrent = idx == state.currentSlotIndex
                        val bg = when {
                            isDone -> Color(0xFF10B981).copy(alpha = 0.28f)
                            isCurrent -> Color(0xFF38BDF8).copy(alpha = 0.24f)
                            else -> Color.White.copy(alpha = 0.06f)
                        }
                        val brd = when {
                            isDone -> Color(0xFF34D399)
                            isCurrent -> Color(0xFF38BDF8)
                            else -> Color.White.copy(alpha = 0.14f)
                        }
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            color = bg,
                            border = BorderStroke(1.dp, brd),
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 5.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (!isDone) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(brd)
                                    )
                                    Spacer(modifier = Modifier.size(4.dp))
                                }
                                Text(
                                    text = if (isDone) "✓ ${slot.shortLabel}" else slot.shortLabel,
                                    color = if (isDone || isCurrent) Color.White else Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    fontWeight = if (isDone || isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (showMetrics && state.metricsText.isNotEmpty()) {
                    Text(
                        text = state.metricsText,
                        color = Color(0xFF93C5FD),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        // Thông báo thời gian thực + nút dự phòng (Chụp tay / Bỏ qua / Hủy) phía dưới
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0xFF0F172A).copy(alpha = 0.90f),
                border = BorderStroke(1.dp, borderColor.copy(alpha = 0.7f)),
            ) {
                Text(
                    text = if (state.timedOut) {
                        "${state.statusMessage} (hoặc bấm Chụp tay / Bỏ qua)"
                    } else {
                        state.statusMessage
                    },
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0xFFEF4444).copy(alpha = 0.24f),
                    border = BorderStroke(1.dp, Color(0xFFFCA5A5).copy(alpha = 0.6f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onCancel),
                ) {
                    Text(
                        text = "Hủy",
                        color = Color(0xFFFEE2E2),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (state.timedOut) Color(0xFFD97706) else Color(0xFF334155),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onSkipSlot),
                ) {
                    Text(
                        text = "Bỏ qua",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (state.timedOut) Color(0xFF10B981) else Color(0xFF2563EB),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onManualCapture),
                ) {
                    Text(
                        text = "Chụp tay",
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Preview(name = "Enrollment Guide Overlay")
@Composable
private fun EnrollmentGuideOverlayPreview() {
    FacerecognitionTheme {
        EnrollmentGuideOverlay(
            state = EnrollmentUiState(
                isActive = true,
                currentSlotIndex = 1,
                capturedSlots = setOf(EnrollPoseSlot.FRONTAL),
                capturedCount = 1,
                holdFrames = 3,
                requiredHoldFrames = 5,
                statusMessage = "Giữ yên... (3/5)",
                statusLevel = EnrollStatusLevel.READY,
                metricsText = "yaw=-0.21 pitch=0.47 | nét=138 | sáng=124 | score=0.93",
            ),
            showMetrics = true,
            onManualCapture = {},
            onSkipSlot = {},
            onCancel = {},
        )
    }
}
