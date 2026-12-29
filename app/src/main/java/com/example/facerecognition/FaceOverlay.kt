package com.example.facerecognition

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
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

@Composable
fun FaceOverlay(
    faces: List<FaceBox>,
    frameWidth: Int,
    frameHeight: Int,
    isMatch: Boolean? = null,
    isSpoof: Boolean = false,
    fitInside: Boolean = false,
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
    val secondaryAccent = Color(0xFF38BDF8)

    Canvas(modifier = Modifier.fillMaxSize()) {
        if ((frameWidth <= 0) || (frameHeight <= 0) || faces.isEmpty()) return@Canvas

        // FILL_CENTER dùng max, còn ContentScale.Fit (chế độ Video) dùng min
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

        val cornerRadiusPx = 16.dp.toPx()
        val glowStrokePx = 7.dp.toPx()
        val bracketStrokePx = 3.2.dp.toPx()
        val subtleBorderPx = 1.dp.toPx()

        faces.forEachIndexed { index, (x, y, width, height, _) ->
            val left = x * scale + dx
            val top = y * scale + dy
            val w = width * scale
            val h = height * scale
            val right = left + w
            val bottom = top + h

            val accent = if (index == 0) primaryAccent else secondaryAccent
            val minSide = min(w, h).coerceAtLeast(24f)
            val cornerLen = minSide * 0.23f
            val r = min(cornerRadiusPx, cornerLen * 0.65f)

            // Lớp phủ nhẹ bên trong khung khuôn mặt
            drawRoundRect(
                color = accent.copy(alpha = 0.07f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(r, r)
            )

            // Viền mảnh nối 4 góc
            drawRoundRect(
                color = accent.copy(alpha = 0.26f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(r, r),
                style = Stroke(width = subtleBorderPx)
            )

            val bracketPath = Path().apply {
                // Góc trên-trái
                moveTo(left, top + cornerLen)
                lineTo(left, top + r)
                quadraticTo(left, top, left + r, top)
                lineTo(left + cornerLen, top)

                // Góc trên-phải
                moveTo(right - cornerLen, top)
                lineTo(right - r, top)
                quadraticTo(right, top, right, top + r)
                lineTo(right, top + cornerLen)

                // Góc dưới-phải
                moveTo(right, bottom - cornerLen)
                lineTo(right, bottom - r)
                quadraticTo(right, bottom, right - r, bottom)
                lineTo(right - cornerLen, bottom)

                // Góc dưới-trái
                moveTo(left + cornerLen, bottom)
                lineTo(left + r, bottom)
                quadraticTo(left, bottom, left, bottom - r)
                lineTo(left, bottom - cornerLen)
            }

            // Hào quang nhẹ quanh 4 góc
            drawPath(
                path = bracketPath,
                color = accent.copy(alpha = 0.24f),
                style = Stroke(
                    width = glowStrokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Đường góc chính sắc nét
            drawPath(
                path = bracketPath,
                color = accent,
                style = Stroke(
                    width = bracketStrokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
