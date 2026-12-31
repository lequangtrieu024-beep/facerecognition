package com.example.facerecognition

import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.facerecognition.ui.theme.FacerecognitionTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core
import kotlin.time.Duration.Companion.milliseconds
import com.example.facerecognition.data.AppDatabase
import com.example.facerecognition.data.EmbeddingConverter
import com.example.facerecognition.data.PersonEntity
import com.example.facerecognition.enrollment.ImageEnrollResult
import com.example.facerecognition.enrollment.ImageSampleEnroller
import com.example.facerecognition.telemetry.OrtDeviceBenchmark
import com.example.facerecognition.telemetry.runGateG1SmokeTest
import com.example.facerecognition.ui.dialogs.EnrollNameDialog
import com.example.facerecognition.ui.screens.CameraPreviewScreen
import com.example.facerecognition.ui.screens.PcWebcamScreen
import com.example.facerecognition.ui.screens.VideoTestScreen

private enum class AppSourceMode {
    CAMERA,
    VIDEO,
    PC_WEBCAM,
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val runOrtBench = intent?.getBooleanExtra("run_ort_bench", false) == true

        if (OpenCVLoader.initLocal()) {
            // Giới hạn số luồng OpenCV (tối đa 4) để tránh tranh chấp cụm nhân và quá nhiệt (thermal throttling)
            val optimalThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
            Core.setNumThreads(optimalThreads)
            Log.i("CamX", "OpenCV initLocal OK | threads=$optimalThreads")
            val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            if (runOrtBench) {
                OrtDeviceBenchmark.runAsync(this)
            } else if (isDebuggable) {
                val appCtx = applicationContext
                Thread({ runGateG1SmokeTest(appCtx) }, "gate-g1-smoke").start()
            }
        }

        setContent {
            FacerecognitionTheme {
                if (runOrtBench) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF009688)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Running ORT vs OpenCV benchmark (check Logcat: OrtBench)...", color = Color.White)
                    }
                    return@FacerecognitionTheme
                }
                val context = LocalContext.current
                val rootScope = rememberCoroutineScope()
                val rootPersonDao = remember { AppDatabase.getInstance(context).personDao() }

                var sourceMode by remember { mutableStateOf(AppSourceMode.CAMERA) }
                var useFrontCamera by remember { mutableStateOf(true) }
                var selectedVideoUri by remember { mutableStateOf<Uri?>(null) }
                var isVideoPaused by remember { mutableStateOf(false) }

                var isExtractingPhotos by remember { mutableStateOf(false) }
                var photoEnrollResult by remember { mutableStateOf<ImageEnrollResult?>(null) }
                var statusBanner by remember { mutableStateOf<String?>(null) }
                var isGuidedEnrollActive by remember { mutableStateOf(false) }

                LaunchedEffect(statusBanner) {
                    if (statusBanner != null) {
                        delay(3500.milliseconds)
                        statusBanner = null
                    }
                }

                val videoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetContent()
                ) { uri ->
                    if (uri != null) {
                        selectedVideoUri = uri
                        isVideoPaused = false
                        sourceMode = AppSourceMode.VIDEO
                    }
                }

                val imagePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetMultipleContents()
                ) { uris ->
                    if (uris.isNotEmpty()) {
                        isExtractingPhotos = true
                        statusBanner = null
                        rootScope.launch {
                            val result = ImageSampleEnroller.extractFromUris(context, uris)
                            isExtractingPhotos = false
                            if (result.embeddings.isNotEmpty()) {
                                photoEnrollResult = result
                            } else {
                                statusBanner = "Không tìm thấy khuôn mặt trong ${result.totalSelected} ảnh đã chọn."
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    when {
                        sourceMode == AppSourceMode.VIDEO && selectedVideoUri != null -> {
                            VideoTestScreen(
                                videoUri = selectedVideoUri!!,
                                isPaused = isVideoPaused || isExtractingPhotos || photoEnrollResult != null,
                                onEnrollmentActiveChanged = { isGuidedEnrollActive = it },
                            )
                        }
                        sourceMode == AppSourceMode.PC_WEBCAM -> {
                            PcWebcamScreen(
                                onEnrollmentActiveChanged = { isGuidedEnrollActive = it },
                            )
                        }
                        else -> {
                            CameraPreviewScreen(
                                useFrontCamera = useFrontCamera,
                                onEnrollmentActiveChanged = { isGuidedEnrollActive = it },
                            )
                        }
                    }

                    val bannerText = when {
                        isExtractingPhotos -> "Đang trích xuất khuôn mặt từ ảnh..."
                        statusBanner != null -> statusBanner
                        else -> null
                    }
                    if (bannerText != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(start = 20.dp, end = 20.dp, bottom = 122.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF0F172A).copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.5f)),
                            shadowElevation = 10.dp,
                        ) {
                            Text(
                                text = bannerText,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }

                    if (!isGuidedEnrollActive) {
                        val compactPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp)
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(start = 8.dp, end = 8.dp, bottom = 68.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(
                                onClick = { imagePicker.launch("image/*") },
                                enabled = !isExtractingPhotos,
                                contentPadding = compactPadding,
                                modifier = Modifier.height(36.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF16A34A),
                                    contentColor = Color.White,
                                )
                            ) {
                                Text("Mẫu từ ảnh", fontSize = 11.8.sp, maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = { videoPicker.launch("video/*") },
                                contentPadding = compactPadding,
                                modifier = Modifier.height(36.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF2563EB),
                                    contentColor = Color.White,
                                )
                            ) {
                                Text("Chọn Video", fontSize = 11.8.sp, maxLines = 1, softWrap = false)
                            }
                            if (sourceMode != AppSourceMode.PC_WEBCAM) {
                                Button(
                                    onClick = { sourceMode = AppSourceMode.PC_WEBCAM },
                                    contentPadding = compactPadding,
                                    modifier = Modifier.height(36.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF7C3AED),
                                        contentColor = Color.White,
                                    )
                                ) {
                                    Text("Cam PC", fontSize = 11.8.sp, maxLines = 1, softWrap = false)
                                }
                            }
                            when (sourceMode) {
                                AppSourceMode.CAMERA -> {
                                    Button(
                                        onClick = { useFrontCamera = !useFrontCamera },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(36.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF0F766E),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text(
                                            if (useFrontCamera) "Cam sau" else "Cam trước",
                                            fontSize = 11.8.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                                AppSourceMode.VIDEO -> {
                                    Button(
                                        onClick = { isVideoPaused = !isVideoPaused },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF334155),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text(
                                            if (isVideoPaused) "Tiếp tục" else "Tạm dừng",
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                    Button(
                                        onClick = { sourceMode = AppSourceMode.CAMERA },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF0F766E),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text("Camera", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                    }
                                }
                                AppSourceMode.PC_WEBCAM -> {
                                    Button(
                                        onClick = { sourceMode = AppSourceMode.CAMERA },
                                        contentPadding = compactPadding,
                                        modifier = Modifier.height(38.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF0F766E),
                                            contentColor = Color.White,
                                        )
                                    ) {
                                        Text("Camera", fontSize = 12.5.sp, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }

                    val pendingPhotoResult = photoEnrollResult
                    if (pendingPhotoResult != null) {
                        EnrollNameDialog(
                            sampleCount = pendingPhotoResult.embeddings.size,
                            subtitleOverride = "Đã trích xuất ${pendingPhotoResult.embeddings.size}/${pendingPhotoResult.totalSelected} ảnh có khuôn mặt",
                            onDismiss = { photoEnrollResult = null },
                            onConfirm = { name ->
                                val packed = EmbeddingConverter.toByteArrayList(pendingPhotoResult.embeddings)
                                val count = pendingPhotoResult.embeddings.size
                                val avatar = pendingPhotoResult.avatarJpeg
                                rootScope.launch {
                                    rootPersonDao.insert(
                                        PersonEntity(
                                            name = name,
                                            embedding = packed,
                                            sampleCount = count,
                                            avatarJpeg = avatar,
                                        )
                                    )
                                }
                                photoEnrollResult = null
                                statusBanner = "Đã lưu \"$name\" ($count mẫu từ ảnh) vào Danh bạ."
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(
        text = " $name",
        modifier = modifier
    )
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    FacerecognitionTheme {
        Greeting("Android")
    }
}
