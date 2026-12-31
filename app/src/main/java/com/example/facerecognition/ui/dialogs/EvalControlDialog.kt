package com.example.facerecognition.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.facerecognition.telemetry.EvalSession

@Composable
fun EvalControlDialog(
    currentSession: EvalSession,
    logPath: String,
    autoMetricsCsvPath: String = "",
    onUpdateAndClose: (EvalSession) -> Unit,
    onDismiss: () -> Unit,
) {
    var clipId by remember(currentSession) {
        mutableStateOf(
            TextFieldValue(
                text = currentSession.clipId,
                selection = TextRange(currentSession.clipId.length)
            )
        )
    }
    var subjectGt by remember(currentSession) {
        mutableStateOf(
            TextFieldValue(
                text = currentSession.subjectGt,
                selection = TextRange(currentSession.subjectGt.length)
            )
        )
    }
    var condition by remember(currentSession) {
        mutableStateOf(
            TextFieldValue(
                text = currentSession.condition,
                selection = TextRange(currentSession.condition.length)
            )
        )
    }
    var isRecording by remember(currentSession) { mutableStateOf(currentSession.isRecording) }

    val windowInfo = LocalWindowInfo.current
    val clipIdFocus = remember { FocusRequester() }
    val subjectGtFocus = remember { FocusRequester() }
    val conditionFocus = remember { FocusRequester() }
    val switchFocus = remember { FocusRequester() }
    val dismissFocus = remember { FocusRequester() }
    val applyFocus = remember { FocusRequester() }
    var hasRequestedInitialFocus by remember { mutableStateOf(false) }

    // Đợi cửa sổ Dialog thực sự nhận focus rồi mới focus ô đầu tiên để gõ ngay bằng bàn phím máy tính
    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused && !hasRequestedInitialFocus) {
            hasRequestedInitialFocus = true
            clipIdFocus.requestFocus()
        }
    }

    val applyAndClose = {
        onUpdateAndClose(
            EvalSession(
                clipId = clipId.text.trim().ifEmpty { "clip_01" },
                subjectGt = subjectGt.text.trim().ifEmpty { "unknown" },
                condition = condition.text.trim().ifEmpty { "C1" },
                isRecording = isRecording
            )
        )
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedBorderColor = Color(0xFF38BDF8),
        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
        focusedLabelColor = Color(0xFF38BDF8),
        unfocusedLabelColor = Color(0xFF94A3B8),
        cursorColor = Color(0xFF38BDF8)
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF111827),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.key == Key.Escape -> {
                            onDismiss()
                            true
                        }
                        (event.key == Key.Enter || event.key == Key.NumPadEnter) && event.isCtrlPressed -> {
                            applyAndClose()
                            true
                        }
                        else -> false
                    }
                }
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Chế độ đánh giá (CSV)",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )

                EvalTextField(
                    value = clipId,
                    onValueChange = { clipId = it },
                    label = "clip_id (vd: C1_An_01)",
                    colors = fieldColors,
                    focusRequester = clipIdFocus,
                    previousFocus = applyFocus,
                    nextFocus = subjectGtFocus,
                    imeAction = ImeAction.Next,
                    onSubmitAction = { subjectGtFocus.requestFocus() }
                )

                EvalTextField(
                    value = subjectGt,
                    onValueChange = { subjectGt = it },
                    label = "subject_gt (vd: An / unknown)",
                    colors = fieldColors,
                    focusRequester = subjectGtFocus,
                    previousFocus = clipIdFocus,
                    nextFocus = conditionFocus,
                    imeAction = ImeAction.Next,
                    onSubmitAction = { conditionFocus.requestFocus() }
                )

                EvalTextField(
                    value = condition,
                    onValueChange = { condition = it },
                    label = "condition (C1..C9)",
                    colors = fieldColors,
                    focusRequester = conditionFocus,
                    previousFocus = subjectGtFocus,
                    nextFocus = switchFocus,
                    imeAction = ImeAction.Done,
                    onSubmitAction = applyAndClose
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isRecording) {
                        Color(0xFFEF4444).copy(alpha = 0.14f)
                    } else {
                        Color(0xFF1E293B)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isRecording) Color(0xFFEF4444).copy(alpha = 0.45f)
                        else Color.White.copy(alpha = 0.08f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isRecording) Color(0xFFEF4444) else Color(0xFF64748B)
                                    )
                            )
                            Text(
                                text = if (isRecording) "Trạng thái: ĐANG GHI" else "Trạng thái: DỪNG",
                                color = if (isRecording) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Switch(
                            checked = isRecording,
                            onCheckedChange = { isRecording = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = Color(0xFFEF4444),
                                uncheckedThumbColor = Color(0xFF94A3B8),
                                uncheckedTrackColor = Color(0xFF334155)
                            ),
                            modifier = Modifier
                                .focusRequester(switchFocus)
                                .focusProperties {
                                    previous = conditionFocus
                                    next = dismissFocus
                                }
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.05f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Eval CSV: $logPath",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        if (autoMetricsCsvPath.isNotBlank()) {
                            Text(
                                text = "Auto CSV (tự ghi): $autoMetricsCsvPath",
                                color = Color(0xFF34D399),
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFF94A3B8)
                        ),
                        modifier = Modifier
                            .focusRequester(dismissFocus)
                            .focusProperties {
                                previous = switchFocus
                                next = applyFocus
                            }
                    ) {
                        Text("Đóng", fontWeight = FontWeight.Medium)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = applyAndClose,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2563EB),
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .focusRequester(applyFocus)
                            .focusProperties {
                                previous = dismissFocus
                                next = clipIdFocus
                            }
                    ) {
                        Text("Áp dụng", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun EvalTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    label: String,
    colors: TextFieldColors,
    focusRequester: FocusRequester,
    previousFocus: FocusRequester,
    nextFocus: FocusRequester,
    imeAction: ImeAction,
    onSubmitAction: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = imeAction,
            autoCorrectEnabled = false
        ),
        keyboardActions = KeyboardActions(
            onNext = { onSubmitAction() },
            onDone = { onSubmitAction() }
        ),
        shape = RoundedCornerShape(14.dp),
        colors = colors,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .focusProperties {
                previous = previousFocus
                next = nextFocus
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Tab -> {
                        if (event.isShiftPressed) {
                            previousFocus.requestFocus()
                        } else {
                            nextFocus.requestFocus()
                        }
                        true
                    }
                    (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                        !event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed -> {
                        onSubmitAction()
                        true
                    }
                    else -> false
                }
            }
    )
}
