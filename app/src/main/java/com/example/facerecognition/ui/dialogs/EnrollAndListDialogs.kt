package com.example.facerecognition.ui.dialogs

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.facerecognition.data.GalleryBackupManager
import com.example.facerecognition.data.PersonEntity
import com.example.facerecognition.ui.overlay.ENROLL_POSE_STEPS

private val DialogSurfaceColor = Color(0xFF111827)
private val DialogCardColor = Color(0xFF1E293B)
private val DialogBorderColor = Color.White.copy(alpha = 0.12f)
private val DialogAccentBlue = Color(0xFF3B82F6)
private val DialogAccentCyan = Color(0xFF38BDF8)

@Composable
fun EnrollNameDialog(
    sampleCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    subtitleOverride: String? = null,
) {
    var name by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = DialogSurfaceColor,
            border = BorderStroke(1.dp, DialogBorderColor),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(DialogAccentBlue.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        FaceBadgeIcon(
                            color = DialogAccentCyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Column {
                        Text(
                            text = "Đăng ký khuôn mặt",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = subtitleOverride ?: if (sampleCount == ENROLL_POSE_STEPS.size) {
                                "Đã thu thập $sampleCount mẫu (Thẳng · Trái · Phải · Trên · Dưới)"
                            } else {
                                "Đã thu thập $sampleCount mẫu đặc trưng"
                            },
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nhập tên") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = DialogAccentCyan,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                        focusedLabelColor = DialogAccentCyan,
                        unfocusedLabelColor = Color(0xFF94A3B8),
                        cursorColor = DialogAccentCyan
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFF94A3B8)
                        )
                    ) {
                        Text("Hủy", fontWeight = FontWeight.Medium)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(name.trim()) },
                        enabled = name.trim().isNotEmpty(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DialogAccentBlue,
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF334155),
                            disabledContentColor = Color(0xFF64748B)
                        )
                    ) {
                        Text("Lưu vào DB", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
fun PersonListDialog(
    persons: List<PersonEntity>,
    onRename: (Long, String) -> Unit,
    onDelete: (Long) -> Unit,
    onDismiss: () -> Unit,
    onAddSamples: ((PersonEntity) -> Unit)? = null,
    onImportPersons: ((List<PersonEntity>) -> Unit)? = null,
) {
    val context = LocalContext.current
    var editingPerson by remember { mutableStateOf<PersonEntity?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var backupStatus by remember { mutableStateOf<String?>(null) }

    val filteredPersons = remember(persons, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) persons else persons.filter { it.name.lowercase().contains(q) }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            backupStatus = runCatching {
                val count = GalleryBackupManager.writeBackupToUri(context, uri, persons)
                "Đã sao lưu $count hồ sơ ra tệp JSON."
            }.getOrElse { e -> "Lỗi sao lưu: ${e.message}" }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && onImportPersons != null) {
            backupStatus = runCatching {
                val imported = GalleryBackupManager.readBackupFromUri(context, uri)
                if (imported.isEmpty()) {
                    "Tệp không có hồ sơ khuôn mặt hợp lệ."
                } else {
                    onImportPersons(imported)
                    "Đã khôi phục ${imported.size} hồ sơ từ JSON."
                }
            }.getOrElse { e -> "Lỗi khôi phục: ${e.message}" }
        }
    }

    val avatarColors = remember {
        listOf(
            Color(0xFF3B82F6),
            Color(0xFF10B981),
            Color(0xFF8B5CF6),
            Color(0xFFF59E0B),
            Color(0xFFEC4899),
            Color(0xFF06B6D4)
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = DialogSurfaceColor,
            border = BorderStroke(1.dp, DialogBorderColor),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Danh bạ đã đăng ký",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${persons.size} hồ sơ trong cơ sở dữ liệu",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = DialogAccentBlue.copy(alpha = 0.20f)
                    ) {
                        Text(
                            text = persons.size.toString(),
                            color = DialogAccentCyan,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                if (persons.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text("Tìm tên trong danh bạ...", color = Color(0xFF64748B), fontSize = 12.5.sp)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DialogAccentCyan,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.14f),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = DialogAccentCyan,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (filteredPersons.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = DialogCardColor.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 24.dp, horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            FaceBadgeIcon(
                                color = Color(0xFF64748B),
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = if (persons.isEmpty()) {
                                    "Chưa có khuôn mặt nào trong cơ sở dữ liệu."
                                } else {
                                    "Không tìm thấy hồ sơ khớp \"$searchQuery\"."
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredPersons, key = { it.id }) { person ->
                            val initial = person.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                            val avatarColor = avatarColors[(person.id % avatarColors.size).toInt().coerceAtLeast(0)]

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = DialogCardColor,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        val avatarBitmap = remember(person.id, person.avatarJpeg?.size) {
                                            person.avatarJpeg?.let { bytes ->
                                                runCatching {
                                                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                                                }.getOrNull()
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(CircleShape)
                                                .background(avatarColor.copy(alpha = 0.22f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (avatarBitmap != null) {
                                                Image(
                                                    bitmap = avatarBitmap,
                                                    contentDescription = person.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                Text(
                                                    text = initial,
                                                    color = avatarColor,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = person.name,
                                                color = Color.White,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${person.sampleCount} mẫu (128D L2)",
                                                color = Color(0xFF94A3B8),
                                                fontSize = 12.sp
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))

                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (onAddSamples != null) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = Color(0xFF10B981).copy(alpha = 0.18f),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { onAddSamples(person) }
                                            ) {
                                                Text(
                                                    text = "+Mẫu",
                                                    color = Color(0xFF6EE7B7),
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = DialogAccentBlue.copy(alpha = 0.16f),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { editingPerson = person }
                                        ) {
                                            Text(
                                                text = "Sửa",
                                                color = DialogAccentCyan,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFFEF4444).copy(alpha = 0.14f),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { onDelete(person.id) }
                                        ) {
                                            Text(
                                                text = "Xóa",
                                                color = Color(0xFFFCA5A5),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (backupStatus != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = backupStatus!!,
                        color = Color(0xFF86EFAC),
                        fontSize = 11.5.sp,
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (persons.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF10B981).copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { exportLauncher.launch("face_gallery_backup.json") },
                            ) {
                                Text(
                                    text = "Sao lưu",
                                    color = Color(0xFFA7F3D0),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                        }
                        if (onImportPersons != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF2563EB).copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { importLauncher.launch(arrayOf("application/json", "*/*")) },
                            ) {
                                Text(
                                    text = "Khôi phục",
                                    color = Color(0xFFBAE6FD),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF334155),
                            contentColor = Color.White
                        )
                    ) {
                        Text("Đóng", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    editingPerson?.let { person ->
        RenamePersonDialog(
            currentName = person.name,
            onDismiss = { editingPerson = null },
            onConfirm = { newName ->
                onRename(person.id, newName)
                editingPerson = null
            }
        )
    }
}

@Composable
fun RenamePersonDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameValue by remember(currentName) {
        mutableStateOf(
            TextFieldValue(
                text = currentName,
                selection = TextRange(currentName.length)
            )
        )
    }
    val focusRequester = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    var hasRequestedFocus by remember { mutableStateOf(false) }

    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused && !hasRequestedFocus) {
            hasRequestedFocus = true
            focusRequester.requestFocus()
        }
    }

    val trimmedName = nameValue.text.trim()
    val canSave = trimmedName.isNotEmpty() && trimmedName != currentName.trim()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = DialogSurfaceColor,
            border = BorderStroke(1.dp, DialogBorderColor),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(DialogAccentBlue.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        FaceBadgeIcon(
                            color = DialogAccentCyan,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Column {
                        Text(
                            text = "Sửa tên danh bạ",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tên hiện tại: $currentName",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                OutlinedTextField(
                    value = nameValue,
                    onValueChange = { nameValue = it },
                    label = { Text("Tên mới") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (canSave) {
                                onConfirm(trimmedName)
                            }
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = DialogAccentCyan,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                        focusedLabelColor = DialogAccentCyan,
                        unfocusedLabelColor = Color(0xFF94A3B8),
                        cursorColor = DialogAccentCyan
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color(0xFF94A3B8)
                        )
                    ) {
                        Text("Hủy", fontWeight = FontWeight.Medium)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(trimmedName) },
                        enabled = canSave,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DialogAccentBlue,
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF334155),
                            disabledContentColor = Color(0xFF64748B)
                        )
                    ) {
                        Text("Lưu", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun FaceBadgeIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)

        // Khung 4 góc thu nhỏ
        val b = w * 0.28f
        val path = Path().apply {
            moveTo(0f, b); lineTo(0f, 0f); lineTo(b, 0f)
            moveTo(w - b, 0f); lineTo(w, 0f); lineTo(w, b)
            moveTo(w, h - b); lineTo(w, h); lineTo(w - b, h)
            moveTo(b, h); lineTo(0f, h); lineTo(0f, h - b)
        }
        drawPath(path, color = color, style = stroke)

        // Đầu & vai đơn giản
        drawCircle(
            color = color,
            radius = w * 0.14f,
            center = Offset(w * 0.5f, h * 0.38f),
            style = stroke
        )
        drawArc(
            color = color,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.56f),
            size = Size(w * 0.52f, h * 0.42f),
            style = stroke
        )
    }
}
