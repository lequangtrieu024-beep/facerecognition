package com.example.facerecognition

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun EvalControlDialog(
    currentSession: EvalSession,
    logPath: String,
    onUpdateAndClose: (EvalSession) -> Unit,
    onDismiss: () -> Unit
) {
    var clipId by remember { mutableStateOf(currentSession.clipId) }
    var subjectGt by remember { mutableStateOf(currentSession.subjectGt) }
    var condition by remember { mutableStateOf(currentSession.condition) }
    var isRecording by remember { mutableStateOf(currentSession.isRecording) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chế độ đánh giá (CSV)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = clipId,
                    onValueChange = { clipId = it },
                    label = { Text("clip_id (vd: C1_An_01)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = subjectGt,
                    onValueChange = { subjectGt = it },
                    label = { Text("subject_gt (vd: An / unknown)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = condition,
                    onValueChange = { condition = it },
                    label = { Text("condition (C1..C9)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        if (isRecording) "Trạng thái: ĐANG GHI" else "Trạng thái: DỪNG",
                        color = if (isRecording) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Switch(checked = isRecording, onCheckedChange = { isRecording = it })
                }
                Text(
                    "File: $logPath",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onUpdateAndClose(
                        EvalSession(
                            clipId = clipId.trim().ifEmpty { "clip_01" },
                            subjectGt = subjectGt.trim().ifEmpty { "unknown" },
                            condition = condition.trim().ifEmpty { "C1" },
                            isRecording = isRecording
                        )
                    )
                }
            ) {
                Text("Áp dụng")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}