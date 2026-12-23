package com.example.facerecognition

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
fun RecognitionInfoPanel(
    matchResult: MatchResult?,
    detectMs: Double,
    embedMs: Double,
    showDebug: Boolean,
    onToggleDebug: () -> Unit,
    onEnrollSample: () -> Unit,
    galleryCount: Int,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = matchResult?.displayName ?: "No face",
                color = if (matchResult?.isMatch == true) Color.Green else Color.Yellow,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onEnrollSample) {
                    Text("Lưu mẫu ($galleryCount)")
                }
                Button(onClick = onToggleDebug) {
                    Text(if (showDebug) "Debug: ON" else "Debug: OFF")
                }
            }
        }

        // Quy tắc TC4: CHỈ hiển thị cosine similarity thô, KHÔNG nhân 100, KHÔNG dùng "%"
        if (matchResult != null && matchResult.top1Id != null) {
            Text(
                text = String.format(
                    Locale.US,
                    "Tương đồng (cosine): %.3f (ngưỡng %.3f)",
                    matchResult.top1Score,
                    matchResult.thresholdT
                ),
                color = Color.White,
                fontSize = 14.sp
            )
        }

        // Chế độ Debug (chỉ dùng khi test/đánh giá, ẩn khi demo)
        if (showDebug && matchResult != null) {
            Spacer(modifier = Modifier.height(6.dp))
            val top2Str = matchResult.top2Score?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            val marginStr = matchResult.margin?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
            Text(
                text = String.format(
                    Locale.US,
                    "top1: %s (%.3f) | top2: %s | margin: %s | T=%.3f, M=%.3f",
                    matchResult.top1Name ?: "null",
                    matchResult.top1Score,
                    top2Str,
                    marginStr,
                    matchResult.thresholdT,
                    matchResult.marginM
                ),
                color = Color.Cyan,
                fontSize = 12.sp
            )
            Text(
                text = String.format(
                    Locale.US,
                    "det: %.1f ms | emb: %.1f ms | match: %.2f ms",
                    detectMs,
                    embedMs,
                    matchResult.matchMs
                ),
                color = Color.LightGray,
                fontSize = 12.sp
            )
        }
    }
}