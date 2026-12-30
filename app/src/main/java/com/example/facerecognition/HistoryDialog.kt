package com.example.facerecognition

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ghi lịch sử chỉ khi chuyển từ `No face` sang ĐÃ KHỚP (>= T) hoặc Giả mạo:
 * - Khi có mặt trong khung hình: mỗi người khớp chỉ được ghi đúng 1 lần, kể cả khi người đó
 *   tạm tụt xuống Unknown rồi quay lại >= T mà chưa rời khỏi khung hình.
 * - Chỉ khi khung hình chuyển về `No face` (gọi [onNoFace]) thì mới mở khóa để ghi lượt mới.
 */
class RecognitionLogThrottle(
    private val cooldownMs: Long = 3_000L,
) {
    private val loggedInCurrentVisit = HashSet<String>()
    private val lastLoggedByKey = HashMap<String, Long>()

    @Synchronized
    fun onNoFace() {
        loggedInCurrentVisit.clear()
    }

    @Synchronized
    fun onMatchedKeys(currentMatchedKeys: Set<String>, nowMs: Long): List<String> {
        val newlyTriggered = ArrayList<String>()
        for (key in currentMatchedKeys) {
            if (loggedInCurrentVisit.add(key)) {
                val prev = lastLoggedByKey[key]
                if (prev == null || (nowMs - prev) >= cooldownMs) {
                    lastLoggedByKey[key] = nowMs
                    newlyTriggered.add(key)
                }
            }
        }
        return newlyTriggered
    }

    @Synchronized
    fun reset() {
        loggedInCurrentVisit.clear()
        lastLoggedByKey.clear()
    }
}

fun exportRecognitionHistoryCsv(context: Context, logs: List<RecognitionLogEntity>): File {
    val dir = context.getExternalFilesDir(null) ?: context.filesDir
    val outFile = File(dir, "attendance_history.csv")
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    outFile.bufferedWriter(Charsets.UTF_8).use { writer ->
        writer.write("id,timestamp,person_name,cosine_score,is_match,is_spoof,spoof_label,source_mode\n")
        for (log in logs) {
            val safeName = log.personName.replace(",", " ").replace("\n", " ")
            writer.write(
                String.format(
                    Locale.US,
                    "%d,%s,%s,%.4f,%b,%b,%s,%s\n",
                    log.id,
                    fmt.format(Date(log.timestampMs)),
                    safeName,
                    log.cosineScore,
                    log.isMatch,
                    log.isSpoof,
                    log.spoofLabel,
                    log.sourceMode,
                )
            )
        }
    }
    return outFile
}

@Composable
fun HistoryDialog(
    logs: List<RecognitionLogEntity>,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") } // ALL | MATCH | SPOOF
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss · dd/MM", Locale.getDefault()) }

    val matchCount = logs.count { it.isMatch && !it.isSpoof }
    val spoofCount = logs.count { it.isSpoof }
    val filteredLogs = remember(logs, searchQuery, filterMode) {
        val q = searchQuery.trim().lowercase()
        logs.filter { item ->
            val passFilter = when (filterMode) {
                "MATCH" -> item.isMatch && !item.isSpoof
                "SPOOF" -> item.isSpoof
                else -> true
            }
            val passSearch = q.isEmpty() ||
                item.personName.lowercase().contains(q) ||
                item.spoofLabel.lowercase().contains(q) ||
                item.sourceMode.lowercase().contains(q)
            passFilter && passSearch
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0F172A),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            shadowElevation = 20.dp,
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Lịch sử nhận diện / Điểm danh",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Chỉ ghi khi chuyển từ No face sang khớp >= T hoặc Giả mạo",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.5.sp,
                        )
                    }
                    if (logs.isNotEmpty()) {
                        TextButton(onClick = {
                            exportStatus = null
                            onClearAll()
                        }) {
                            Text("Xóa hết", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Thanh lọc kiêm thống kê nhanh (chạm để lọc Tất cả / Đã khớp / Giả mạo)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HistoryStatChip(
                        label = "Tất cả",
                        value = logs.size.toString(),
                        accent = Color(0xFF38BDF8),
                        selected = filterMode == "ALL",
                        onClick = { filterMode = "ALL" },
                        modifier = Modifier.weight(1f),
                    )
                    HistoryStatChip(
                        label = "Đã khớp",
                        value = matchCount.toString(),
                        accent = Color(0xFF10B981),
                        selected = filterMode == "MATCH",
                        onClick = { filterMode = "MATCH" },
                        modifier = Modifier.weight(1f),
                    )
                    HistoryStatChip(
                        label = "Giả mạo",
                        value = spoofCount.toString(),
                        accent = Color(0xFFEF4444),
                        selected = filterMode == "SPOOF",
                        onClick = { filterMode = "SPOOF" },
                        modifier = Modifier.weight(1f),
                    )
                }

                if (logs.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text("Tìm theo tên, nguồn (CAMERA/VIDEO)...", color = Color(0xFF64748B), fontSize = 12.5.sp)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFF38BDF8),
                            unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = Color(0xFF38BDF8),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = Color.White.copy(alpha = 0.10f),
                )

                if (filteredLogs.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E293B).copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (logs.isEmpty()) {
                                "Chưa có lượt nhận diện nào được ghi nhận."
                            } else {
                                "Không có dòng nào khớp bộ lọc hiện tại."
                            },
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 22.dp, horizontal = 16.dp),
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(filteredLogs, key = { it.id }) { item ->
                            val dotColor = when {
                                item.isSpoof -> Color(0xFFEF4444)
                                item.isMatch -> Color(0xFF10B981)
                                else -> Color(0xFFF59E0B)
                            }
                            val titleText = if (item.isSpoof) {
                                "Giả mạo (${item.spoofLabel.ifBlank { "Spoof" }})"
                            } else {
                                item.personName
                            }
                            val detailText = if (item.isSpoof) {
                                String.format(Locale.US, "liveness %.2f · %s", item.cosineScore, item.sourceMode)
                            } else {
                                // TC4: chỉ hiển thị điểm cosine thô, không hiển thị %
                                String.format(Locale.US, "cosine %.3f · %s", item.cosineScore, item.sourceMode)
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF1E293B),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(dotColor),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = titleText,
                                                color = if (item.isSpoof) Color(0xFFFECACA) else Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = detailText,
                                                color = Color(0xFF94A3B8),
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                        }
                                    }
                                    Text(
                                        text = timeFormatter.format(Date(item.timestampMs)),
                                        color = Color(0xFFCBD5E1),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    }
                }

                if (exportStatus != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = exportStatus!!,
                        color = Color(0xFF86EFAC),
                        fontSize = 11.5.sp,
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (filteredLogs.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF10B981).copy(alpha = 0.20f),
                            border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    val file = exportRecognitionHistoryCsv(context, filteredLogs)
                                    exportStatus = "Đã xuất ${filteredLogs.size} dòng ra ${file.name}"
                                },
                        ) {
                            Text(
                                text = "Xuất CSV",
                                color = Color(0xFFA7F3D0),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.padding(vertical = 11.dp),
                            )
                        }
                    }
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("Đóng", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryStatChip(
    label: String,
    value: String,
    accent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = if (selected) 0.26f else 0.10f),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = accent.copy(alpha = if (selected) 0.90f else 0.30f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = label,
                color = accent,
                fontSize = 10.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}
