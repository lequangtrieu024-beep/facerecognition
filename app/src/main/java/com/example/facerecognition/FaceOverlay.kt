package com.example.facerecognition

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.max

@Composable
fun FaceOverlay(
    faces: List<FaceBox>,
    frameWidth: Int,
    frameHeight: Int
) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (frameWidth <= 0 || frameHeight <= 0 || faces.isEmpty()) return@Canvas

        // PreviewView đang dùng ScaleType.FILL_CENTER
        val scale = max(
            size.width / frameWidth.toFloat(),
            size.height / frameHeight.toFloat()
        )
        val dx = (size.width - frameWidth * scale) / 2f
        val dy = (size.height - frameHeight * scale) / 2f

        for (face in faces) {
            val left = face.x * scale + dx
            val top = face.y * scale + dy
            val w = face.width * scale
            val h = face.height * scale

            drawRect(
                color = Color.Green,
                topLeft = Offset(left, top),
                size = Size(w, h),
                style = Stroke(width = 6f)
            )
        }
    }
}