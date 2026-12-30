package com.example.facerecognition.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.facerecognition.ui.theme.FacerecognitionTheme

private data class LicenseItem(
    val name: String,
    val version: String,
    val license: String,
    val source: String,
    val details: String,
    val sha256: String? = null,
)

private val ThirdPartyLicenses = listOf(
    LicenseItem(
        name = "OpenCV Android SDK",
        version = "4.14.0",
        license = "Apache-2.0",
        source = "github.com/opencv/opencv (tag 4.14.0)",
        details = "Phát hành dưới giấy phép Apache License 2.0. Giữ nguyên thông báo bản quyền và file LICENSE gốc trong docs/licenses/opencv-4.14.0/.",
        sha256 = "e8cfaf2e51f2e2127a6ede91718d1ef7587f8b6e62db922816e7c33a1f1116a7",
    ),
    LicenseItem(
        name = "YuNet (Face Detection)",
        version = "face_detection_yunet_2023mar.onnx (232,589 B)",
        license = "MIT",
        source = "opencv/opencv_zoo · models/face_detection_yunet",
        details = "Copyright (c) 2020 Shiqi Yu. Nguồn huấn luyện gốc: ShiqiYu/libfacedetection.train (BSD-3-Clause); thư mục model trên OpenCV Zoo phát hành theo MIT License.",
        sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
    ),
    LicenseItem(
        name = "SFace (Face Recognition FP32 & INT8)",
        version = "FP32 (38.7 MB) + INT8 (9.9 MB, OpenCV Zoo)",
        license = "Apache-2.0",
        source = "opencv/opencv_zoo · models/face_recognition_sface",
        details = "Tuyên bố Apache-2.0 trong thư mục model của OpenCV Zoo (gồm cả bản lượng tử hóa INT8). Lưu ý: repo gốc zhongyy/SFace không có file LICENSE riêng (đã ghi chú trong docs/licenses/sface/).",
        sha256 = "FP32: 0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79\nINT8: 2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a",
    ),
    LicenseItem(
        name = "MiniFASNetV2 & V1SE (Passive Anti-Spoofing)",
        version = "2.7_80x80 (1.74 MB) + 4_0_0_80x80 (1.74 MB)",
        license = "Apache-2.0",
        source = "QingHeYang/Silent-Face-Anti-Spoofing-onnx (gốc minivision-ai)",
        details = "Phát hành dưới giấy phép Apache License 2.0. Kết hợp 2 góc nhìn scale=2.7 và scale=4.0 để phát hiện ảnh in/màn hình cơ bản. Chi tiết trong docs/licenses/minifasnet/.",
        sha256 = "V2: 0cbe5caec95c31de9d2ef845cb85407d76aecd1b6a2c0e343f7d35306bfbccb8\nV1SE: a25886a85cdcfa2c4ea23edb71de35f250c17827b4cadd253a972b28c80fdf1e",
    ),
    LicenseItem(
        name = "ONNX Runtime Android",
        version = "1.32.0",
        license = "MIT",
        source = "github.com/microsoft/onnxruntime · Maven Central",
        details = "Copyright (c) Microsoft Corporation. Runtime suy luận SFace có cơ chế fallback tự động (XNNPACK -> CPU -> OpenCV).",
    ),
    LicenseItem(
        name = "AndroidX, CameraX, Compose, Room & Kotlin",
        version = "Theo cấu hình Gradle",
        license = "Apache-2.0",
        source = "Google Maven / JetBrains",
        details = "Các thư viện nền tảng AndroidX, CameraX 1.4.1, Jetpack Compose, Room 2.7.0 và Kotlin Standard Library phát hành theo Apache License 2.0.",
    ),
)

@Composable
fun LicenseDialog(
    onDismiss: () -> Unit,
) {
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
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            shadowElevation = 20.dp,
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Giấy phép & Nguồn mở",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Thông tin bản quyền bên thứ ba (Third-Party Notices) và lưu ý đo lường.",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                )

                Spacer(modifier = Modifier.height(14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 430.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThirdPartyLicenses.forEach { item ->
                        LicenseCard(item)
                    }

                    // Lưu ý bắt buộc theo TC1 & TC4
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Lưu ý đánh giá & hiển thị điểm",
                                color = Color(0xFFFDE68A),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "• Benchmark trong model card (WIDER Face / LFW) KHÔNG phải độ chính xác thực tế của ứng dụng này; kết quả chỉ dựa trên dữ liệu tự đo trên thiết bị Android.",
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                            Text(
                                text = "• Điểm tương đồng (cosine similarity) nằm trong [-1, 1], KHÔNG phải xác suất (%) nhận diện đúng khi chưa hiệu chuẩn (calibration).",
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                            Text(
                                text = "• Passive Liveness (MiniFASNetV2 + V1SE) trên 1 camera RGB chỉ chặn tốt ảnh in và màn hình cơ bản; chưa chống được mặt nạ 3D hoặc màn hình độ phân giải siêu cao.",
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White,
                    ),
                ) {
                    Text(
                        text = "Đóng",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun LicenseCard(item: LicenseItem) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.name,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF38BDF8).copy(alpha = 0.18f),
                ) {
                    Text(
                        text = item.license,
                        color = Color(0xFF7DD3FC),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Text(
                text = "${item.version} · ${item.source}",
                color = Color(0xFF94A3B8),
                fontSize = 11.5.sp,
            )
            Text(
                text = item.details,
                color = Color(0xFFCBD5E1),
                fontSize = 12.sp,
                lineHeight = 16.5.sp,
            )
            if (item.sha256 != null) {
                Text(
                    text = "SHA-256: ${item.sha256}",
                    color = Color(0xFF86EFAC),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 13.5.sp,
                )
            }
        }
    }
}

@Preview(name = "License Dialog")
@Composable
private fun LicenseDialogPreview() {
    FacerecognitionTheme {
        LicenseDialog(onDismiss = {})
    }
}
