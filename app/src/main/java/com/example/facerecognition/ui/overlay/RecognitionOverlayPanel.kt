package com.example.facerecognition.ui.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.facerecognition.ui.theme.FacerecognitionTheme
import java.util.Locale
import com.example.facerecognition.ai.MatchResult
import com.example.facerecognition.ai.SpoofResult

private val HudSurface = Color(0xFF433FB5).copy(alpha = 0.86f)
private val HudBorder = Color.White.copy(alpha = 0.14f)
private val MatchEmerald = Color(0xFF10B981)
private val MatchTextEmerald = Color(0xBF6EE78C)
private val UnknownAmber = Color(0xFFF5F10B)
private val UnknownTextAmber = Color(0xFFFDE68A)
private val IdleSlate = Color(0xFF3F51B5)
private val AccentCyan = Color(0x9F22FFCB)
private val PrimaryBlue = Color(0xFF21F375)

val ENROLL_POSE_STEPS = listOf(
    "Nhìn thẳng",
    "Quay trái",
    "Quay phải",
    "Ngẩng lên",
    "Cúi xuống",
)
private val EnrollPoseShortLabels = listOf("Thẳng", "Trái", "Phải", "Trên", "Dưới")

@Composable
fun RecognitionInfoPanel(
    matchResult: MatchResult?,
    detectMs: Double,
    embedMs: Double,
    showDebug: Boolean,
    onToggleDebug: () -> Unit,
    onEnrollSample: () -> Unit,
    galleryCount: Int,
    modifier: Modifier = Modifier,
    onResetSamples: () -> Unit = {},
    onStartGuidedEnroll: (() -> Unit)? = null,
    spoofResult: SpoofResult? = null,
    qualityBadge: String? = null,
    qualityHint: String? = null,
    livenessEnabled: Boolean = true,
    onToggleLiveness: (() -> Unit)? = null,
    useGpuBackend: Boolean = false,
    useInt8SFace: Boolean = false,
    activeBackendLabel: String = "ORT-XNNPACK",
    onToggleComputeMode: (() -> Unit)? = null,
    onTogglePrecision: (() -> Unit)? = null,
    fps: Double = 0.0,
    batteryTempC: Float = 0f,
    thermalMode: String = "COOL",
    opticsSummaryLine: String? = null,
) {
    val isSpoof = spoofResult != null && !spoofResult.isReal
    val showQualityHint = !isSpoof && qualityHint != null
    val statusColor by animateColorAsState(
        targetValue = when {
            isSpoof -> Color(0xFFEF4444)
            showQualityHint -> Color(0xFF38BDF8)
            matchResult?.isMatch == true -> MatchEmerald
            matchResult != null -> UnknownAmber
            else -> IdleSlate
        },
        animationSpec = tween(220),
        label = "statusColor",
    )

    val badgeTextColor by animateColorAsState(
        targetValue = when {
            isSpoof -> Color(0xFFFECACA)
            showQualityHint -> Color(0xFFBAE6FD)
            matchResult?.isMatch == true -> MatchTextEmerald
            matchResult != null -> UnknownTextAmber
            else -> Color(0xFFEBE2F0)
        },
        animationSpec = tween(220),
        label = "badgeTextColor",
    )

    val statusLabel = when {
        isSpoof -> "GIẢ MẠO"
        showQualityHint -> qualityBadge ?: "QUÁ XA"
        matchResult?.isMatch == true -> "ĐÃ KHỚP"
        matchResult != null -> "CHƯA KHỚP"
        else -> "CHỜ KHUÔN MẶT"
    }

    val pulseTransition = rememberInfiniteTransition(label = "hudPulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )

    Surface(
        modifier = modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        shape = RoundedCornerShape(20.dp),
        color = HudSurface,
        border = BorderStroke(1.dp, HudBorder),
        shadowElevation = 10.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            // Hàng trạng thái nhận diện + nút bật/tắt Debug
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Canvas(modifier = Modifier.size(18.dp)) {
                        drawCircle(
                            color = statusColor.copy(alpha = pulseAlpha * 0.35f),
                            radius = size.minDimension / 2f,
                        )
                        drawCircle(
                            color = statusColor,
                            radius = 4.5.dp.toPx(),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                isSpoof -> spoofResult.warningText
                                showQualityHint -> qualityHint
                                else -> matchResult?.displayName ?: "No face"
                            },
                            color = when {
                                isSpoof -> Color(0xFFFECACA)
                                showQualityHint -> Color(0xFFE0F2FE)
                                matchResult?.isMatch == true -> MatchTextEmerald
                                else -> Color.White
                            },
                            fontSize = if (isSpoof || showQualityHint) 15.sp else 19.sp,
                            lineHeight = if (isSpoof || showQualityHint) 19.sp else 23.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = if (isSpoof || showQualityHint) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = statusColor.copy(alpha = 0.20f),
                        ) {
                            Text(
                                text = statusLabel,
                                color = badgeTextColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.6.sp,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (showDebug) AccentCyan.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.09f),
                    border = BorderStroke(
                        1.dp,
                        if (showDebug) AccentCyan.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f),
                    ),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onToggleDebug),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Canvas(modifier = Modifier.size(7.dp)) {
                            drawCircle(color = if (showDebug) AccentCyan else IdleSlate)
                        }
                        Text(
                            text = if (showDebug) "Debug: ON" else "Debug: OFF",
                            color = if (showDebug) Color(0xFFBAE6FD) else Color(0xFFE2E8F0),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Quy tắc TC4: CHỈ hiển thị cosine similarity thô, KHÔNG nhân 100, KHÔNG dùng "%"
            if (!isSpoof && !showQualityHint && matchResult?.top1Id != null) {
                Spacer(modifier = Modifier.height(10.dp))

                val animatedScore by animateFloatAsState(
                    targetValue = matchResult.top1Score.coerceIn(0f, 1f),
                    animationSpec = tween(180),
                    label = "cosineScore",
                )
                val barColor = if (matchResult.isMatch) MatchEmerald else UnknownAmber

                Text(
                    text = String.format(
                        Locale.US,
                        "Tương đồng (cosine): %.3f (ngưỡng %.3f)",
                        matchResult.top1Score,
                        matchResult.thresholdT,
                    ),
                    color = Color(0xFFF1F5F9),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )

                Spacer(modifier = Modifier.height(6.dp))

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp),
                ) {
                    val trackHeight = 5.dp.toPx()
                    val trackTop = (size.height - trackHeight) / 2f
                    val radius = trackHeight / 2f

                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.14f),
                        topLeft = Offset(0f, trackTop),
                        size = Size(size.width, trackHeight),
                        cornerRadius = CornerRadius(radius, radius),
                    )

                    val fillWidth = (size.width * animatedScore).coerceIn(0f, size.width)
                    if (fillWidth > 0f) {
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(0f, trackTop),
                            size = Size(fillWidth, trackHeight),
                            cornerRadius = CornerRadius(radius, radius),
                        )
                    }

                    // Vạch đánh dấu vị trí ngưỡng T
                    val thresholdX = (size.width * matchResult.thresholdT.coerceIn(0f, 1f))
                        .coerceIn(2.dp.toPx(), size.width - 2.dp.toPx())
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(thresholdX - 1.dp.toPx(), 0f),
                        size = Size(2.dp.toPx(), size.height),
                        cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx()),
                    )
                }
            }

            // Khi đã có chế độ Đăng ký tự động 5 góc (khung oval), chỉ hiện 1 thanh CTA gọn để không che mặt
            Spacer(modifier = Modifier.height(8.dp))
            if (onStartGuidedEnroll != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Đăng ký khuôn mặt (5 góc tự động)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = PrimaryBlue,
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(onClick = onStartGuidedEnroll),
                        ) {
                            Text(
                                text = "Đăng ký 5 góc",
                                color = Color.Black,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            } else {
                val targetSamples = ENROLL_POSE_STEPS.size
                val currentPosePrompt = if (galleryCount < targetSamples) {
                    "Mẫu ${galleryCount + 1}/$targetSamples: ${ENROLL_POSE_STEPS[galleryCount]}"
                } else {
                    "Đã đủ $targetSamples/$targetSamples mẫu đăng ký"
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.07f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = currentPosePrompt,
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Canvas(
                                        modifier = Modifier
                                            .width(86.dp)
                                            .height(6.dp),
                                    ) {
                                        val gap = 4.dp.toPx()
                                        val radius = size.height / 2f
                                        var curX = 0f
                                        repeat(targetSamples) { index ->
                                            val filled = index < galleryCount
                                            val segWidth = if (filled) 15.dp.toPx() else 11.dp.toPx()
                                            drawRoundRect(
                                                color = if (filled) AccentCyan else Color.White.copy(alpha = 0.24f),
                                                topLeft = Offset(curX, 0f),
                                                size = Size(segWidth, size.height),
                                                cornerRadius = CornerRadius(radius, radius),
                                            )
                                            curX += segWidth + gap
                                        }
                                    }
                                    Text(
                                        text = "$galleryCount/$targetSamples",
                                        color = Color(0xFFCBE1CB),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (galleryCount > 0) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = Color(0xFFEF4444).copy(alpha = 0.22f),
                                        border = BorderStroke(1.dp, Color(0xFFFCA5A5).copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable(onClick = onResetSamples),
                                    ) {
                                        Text(
                                            text = "Hủy",
                                            color = Color(0xFFFEE2E2),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = PrimaryBlue,
                                    shadowElevation = 4.dp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable(onClick = onEnrollSample),
                                ) {
                                    Text(
                                        text = "Lưu mẫu ($galleryCount/$targetSamples)",
                                        color = Color.Black,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }

                        // 5 thẻ góc mặt: Thẳng · Trái · Phải · Trên · Dưới
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            EnrollPoseShortLabels.forEachIndexed { index, label ->
                                val isDone = index < galleryCount
                                val isCurrent = index == galleryCount
                                val chipBg = when {
                                    isDone -> MatchEmerald.copy(alpha = 0.28f)
                                    isCurrent -> Color.Black.copy(alpha = 0.22f)
                                    else -> Color.Black.copy(alpha = 0.06f)
                                }
                                val chipBorder = when {
                                    isDone -> AccentCyan.copy(alpha = 0.65f)
                                    isCurrent -> Color.White.copy(alpha = 0.85f)
                                    else -> Color.White.copy(alpha = 0.12f)
                                }
                                val chipText = when {
                                    isDone -> Color(0xFFA7F3D0)
                                    isCurrent -> Color.White
                                    else -> Color(0xFFCBD5E1).copy(alpha = 0.72f)
                                }

                                Surface(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    color = chipBg,
                                    border = BorderStroke(1.dp, chipBorder),
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = if (isDone) "✓ $label" else label,
                                            color = chipText,
                                            fontSize = 10.sp,
                                            fontWeight = if (isCurrent || isDone) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Chế độ Debug (chỉ dùng khi test/đánh giá, ẩn khi demo)
            AnimatedVisibility(
                visible = showDebug && (matchResult != null || spoofResult != null || onToggleLiveness != null || onToggleComputeMode != null),
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
            ) {
                Column {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 6.dp),
                        color = Color.Black.copy(alpha = 0.12f),
                    )
                    if (spoofResult != null || onToggleLiveness != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when {
                                    !livenessEnabled -> "Liveness: OFF (bỏ qua trên webcam/test)"
                                    spoofResult != null -> String.format(
                                        Locale.US,
                                        "Liveness: %s (%.2f) | spoof_ms: %.1f",
                                        spoofResult.label.debugName,
                                        spoofResult.realScore,
                                        spoofResult.spoofMs,
                                    )
                                    else -> "Liveness: ON"
                                },
                                color = when {
                                    !livenessEnabled -> Color(0xFFFDE68A)
                                    spoofResult?.isReal == true -> Color(0xFF86EFAC)
                                    spoofResult != null -> Color(0xFFFCA5A5)
                                    else -> Color(0xFFCBD5E1)
                                },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 15.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (onToggleLiveness != null) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (livenessEnabled) {
                                        Color(0xFF10B981).copy(alpha = 0.25f)
                                    } else {
                                        Color(0xFFF59E0B).copy(alpha = 0.28f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (livenessEnabled) Color(0xFF34D399) else Color(0xFFFBBF24),
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable(onClick = onToggleLiveness),
                                ) {
                                    Text(
                                        text = if (livenessEnabled) "Tắt" else "Bật",
                                        color = Color.White,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (onToggleComputeMode != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "SFace: $activeBackendLabel",
                                color = if (useGpuBackend) Color(0xFF7DD3FC) else Color(0xFFE2E8F0),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            if (onTogglePrecision != null) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (useInt8SFace) {
                                        Color(0xFF10B981).copy(alpha = 0.28f)
                                    } else {
                                        Color.White.copy(alpha = 0.12f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (useInt8SFace) Color(0xFF34D399) else Color.White.copy(alpha = 0.24f),
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable(onClick = onTogglePrecision),
                                ) {
                                    Text(
                                        text = if (useInt8SFace) "INT8" else "FP32",
                                        color = if (useInt8SFace) Color(0xFFA7F3D0) else Color.White,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (useGpuBackend) {
                                    Color(0xFF0EA5E9).copy(alpha = 0.28f)
                                } else {
                                    Color(0xFF6366F1).copy(alpha = 0.28f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (useGpuBackend) Color(0xFF38BDF8) else Color(0xFF818CF8),
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable(onClick = onToggleComputeMode),
                            ) {
                                Text(
                                    text = if (useGpuBackend) "GPU → CPU" else "CPU → GPU",
                                    color = Color.White,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    if (!opticsSummaryLine.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = opticsSummaryLine,
                            color = Color(0xFF93C5FD),
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.sp,
                        )
                    }
                    if (matchResult != null) {
                        val top2Str = matchResult.top2Score?.let {
                            String.format(Locale.US, "%.3f", it)
                        } ?: "N/A"
                        val marginStr = matchResult.margin?.let {
                            String.format(Locale.US, "%.3f", it)
                        } ?: "N/A"

                        Text(
                            text = String.format(
                                Locale.US,
                                "top1: %s (%.3f) | top2: %s | margin: %s | T=%.3f, M=%.3f | %.1f°C (%s)",
                                matchResult.top1Name ?: "null",
                                matchResult.top1Score,
                                top2Str,
                                marginStr,
                                matchResult.thresholdT,
                                matchResult.marginM,
                                batteryTempC,
                                thermalMode,
                            ),
                            color = Color(0xFFBAFDDE),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp,
                        )
                    } else if (batteryTempC > 0f) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "Nhiệt độ: %.1f°C (%s)",
                                batteryTempC,
                                thermalMode,
                            ),
                            color = Color(0xFFBAFDDE),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp,
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LatencyBadge(
                            label = "fps",
                            value = String.format(Locale.US, "%.1f", fps),
                            modifier = Modifier.weight(1f),
                        )
                        LatencyBadge(
                            label = "det",
                            value = String.format(Locale.US, "%.1f ms", detectMs),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LatencyBadge(
                            label = "emb",
                            value = String.format(Locale.US, "%.1f ms", embedMs),
                            modifier = Modifier.weight(1f),
                        )
                        val matchMsVal = matchResult?.matchMs ?: 0.0
                        val matchMsText = if (matchMsVal > 0.0 && matchMsVal < 0.05) {
                            String.format(Locale.US, "%.3f ms", matchMsVal)
                        } else {
                            String.format(Locale.US, "%.2f ms", matchMsVal)
                        }
                        LatencyBadge(
                            label = "match",
                            value = matchMsText,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LatencyBadge(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = Color.White.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = Color(0xFFCBD5E1),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = value,
                color = Color(0xFFF8FAFC),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Preview(name = "Recognition HUD Matched")
@Composable
private fun RecognitionInfoPanelPreview() {
    FacerecognitionTheme {
        RecognitionInfoPanel(
            matchResult = MatchResult(
                isMatch = true,
                displayName = "Minh Anh",
                top1Id = 1L,
                top1Name = "Minh Anh",
                top1Score = 0.612f,
                top2Score = 0.248f,
                margin = 0.364f,
                matchMs = 0.42,
                thresholdT = 0.6f,
                marginM = 0.05f,
            ),
            detectMs = 38.4,
            embedMs = 152.7,
            fps = 14.2,
            batteryTempC = 37.8f,
            thermalMode = "COOL",
            showDebug = true,
            onToggleDebug = {},
            onEnrollSample = {},
            galleryCount = 2,
        )
    }
}
