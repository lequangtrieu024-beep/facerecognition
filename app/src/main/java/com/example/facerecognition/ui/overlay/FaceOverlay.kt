package com.example.facerecognition.ui.overlay

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min
import com.example.facerecognition.ai.FaceBox

/**
 * Thông tin hiển thị cho từng khuôn mặt khi nhận diện nhiều người cùng khung hình.
 * Lưu ý TC4: label chỉ chứa tên + điểm cosine thô (vd "triệu · 0.81"), KHÔNG chứa "%".
 */
data class FaceOverlayItem(
    val face: FaceBox,
    val label: String? = null,
    val isMatch: Boolean? = null,
    val isSpoof: Boolean = false,
)

@Composable
fun FaceOverlay(
    faces: List<FaceBox>,
    frameWidth: Int,
    frameHeight: Int,
    isMatch: Boolean? = null,
    isSpoof: Boolean = false,
    fitInside: Boolean = false,
    labeledFaces: List<FaceOverlayItem> = emptyList(),
) {
    val targetPrimaryColor = when {
        isSpoof -> Color(0xFFEF4444) // đỏ cảnh báo giả mạo
        isMatch == true -> Color(0xFF10B981)
        isMatch == false -> Color(0xFFF59E0B)
        else -> Color(0xFF38BDF8)
    }
    val primaryAccent by animateColorAsState(
        targetValue = targetPrimaryColor,
        animationSpec = tween(durationMillis = 220),
        label = "faceBoxAccent"
    )
    val textMeasurer = rememberTextMeasurer()

    val drawItems = if (labeledFaces.isNotEmpty()) {
        labeledFaces
    } else {
        faces.mapIndexed { idx, f ->
            FaceOverlayItem(
                face = f,
                label = null,
                isMatch = if (idx == 0) isMatch else null,
                isSpoof = if (idx == 0) isSpoof else false,
            )
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        if ((frameWidth <= 0) || (frameHeight <= 0) || drawItems.isEmpty()) return@Canvas

        // FILL_CENTER dùng max, còn ContentScale.Fit (chế độ Video / Cam PC) dùng min
        val scale = if (fitInside) {
            min(
                size.width / frameWidth.toFloat(),
                size.height / frameHeight.toFloat()
            )
        } else {
            max(
                size.width / frameWidth.toFloat(),
                size.height / frameHeight.toFloat()
            )
        }
        val dx = (size.width - frameWidth * scale) / 2f
        val dy = (size.height - frameHeight * scale) / 2f

        val strokeWidth = 3.2.dp.toPx()
        val glowStrokeWidth = 8.dp.toPx()
        val thinFrameStroke = 1.dp.toPx()
        val cornerRadius = 18.dp.toPx()
        val pillPadH = 8.dp.toPx()
        val pillPadV = 3.dp.toPx()
        val pillGap = 6.dp.toPx()
        val pillRadius = 8.dp.toPx()

        drawItems.forEachIndexed { index, item ->
            val f = item.face
            val left = f.x * scale + dx
            val top = f.y * scale + dy
            val w = f.width * scale
            val h = f.height * scale
            val right = left + w
            val bottom = top + h

            val accent = when {
                labeledFaces.isEmpty() && index == 0 -> primaryAccent
                item.isSpoof -> Color(0xFFEF4444)
                item.isMatch == true -> Color(0xFF10B981)
                item.isMatch == false -> Color(0xFFF59E0B)
                else -> Color(0xFF38BDF8)
            }
            val r = min(cornerRadius, min(w, h) * 0.25f)
            val arm = min(28.dp.toPx(), min(w, h) * 0.24f)

            // Khung kính mỏng phủ nhẹ bên trong
            drawRoundRect(
                color = accent.copy(alpha = 0.08f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(r, r)
            )
            drawRoundRect(
                color = accent.copy(alpha = 0.30f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(r, r),
                style = Stroke(width = thinFrameStroke)
            )

            // 4 góc ngắm bo tròn kiểu viewfinder hiện đại
            val cornersPath = Path().apply {
                moveTo(left, top + arm)
                lineTo(left, top + r)
                quadraticTo(left, top, left + r, top)
                lineTo(left + arm, top)

                moveTo(right - arm, top)
                lineTo(right - r, top)
                quadraticTo(right, top, right, top + r)
                lineTo(right, top + arm)

                moveTo(left, bottom - arm)
                lineTo(left, bottom - r)
                quadraticTo(left, bottom, left + r, bottom)
                lineTo(left + arm, bottom)

                moveTo(right - arm, bottom)
                lineTo(right - r, bottom)
                quadraticTo(right, bottom, right, bottom - r)
                lineTo(right, bottom - arm)
            }

            drawPath(
                path = cornersPath,
                color = accent.copy(alpha = 0.24f),
                style = Stroke(
                    width = glowStrokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
            drawPath(
                path = cornersPath,
                color = accent,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Nhãn tên + cosine đặt gọn ngay mép dưới khung mặt (căn giữa cằm) để không bị HUD phía trên đè
            val labelText = item.label
            if (!labelText.isNullOrBlank()) {
                val measured = textMeasurer.measure(
                    text = labelText,
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                )
                val pillW = measured.size.width + pillPadH * 2f
                val pillH = measured.size.height + pillPadV * 2f
                val centerX = left + w / 2f
                val pillX = (centerX - pillW / 2f).coerceIn(4f, (size.width - pillW - 4f).coerceAtLeast(4f))
                val bottomSafeLimit = (size.height - 132.dp.toPx()).coerceAtLeast(pillH + 8f)
                val preferredBelowY = bottom + pillGap
                val pillY = if (preferredBelowY + pillH <= bottomSafeLimit) {
                    preferredBelowY
                } else {
                    (top - pillH - pillGap).coerceAtLeast(4f)
                }

                drawRoundRect(
                    color = Color(0xFF090D16).copy(alpha = 0.84f),
                    topLeft = Offset(pillX, pillY),
                    size = Size(pillW, pillH),
                    cornerRadius = CornerRadius(pillRadius, pillRadius),
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.85f),
                    topLeft = Offset(pillX, pillY),
                    size = Size(pillW, pillH),
                    cornerRadius = CornerRadius(pillRadius, pillRadius),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(pillX + pillPadH, pillY + pillPadV),
                )
            }
        }
    }
}
