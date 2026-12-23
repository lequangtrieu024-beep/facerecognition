package com.example.facerecognition

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import android.util.Size
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import java.io.File
import java.util.Locale

@Composable
fun CameraPreviewScreen(useFrontCamera: Boolean = true) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasCameraPermission) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Cấp quyền Camera")
            }
        }
        return
    }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val detector = remember { YuNetLiveDetector(context) }
    val embedder = remember { SFaceEmbedder(context) }
    var lastEmbedMs by remember { mutableDoubleStateOf(0.0) }
    var lastEmbedDim by remember { mutableIntStateOf(0) }

// File CSV lưu log thời gian (dùng Locale.US để tránh dấu phẩy thập phân)
    val csvFile = remember {
        File(context.getExternalFilesDir(null), "g3_timing.csv").apply {
            if (!exists()) {
                writeText("timestamp_ms,frame_w,frame_h,faces,detect_ms,embed_ms,total_ms,dim,norm\n")
            }
        }
    }
    var detectResult by remember { mutableStateOf(DetectResult(emptyList(), 0, 0, 0.0)) }

    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdown()
            detector.release()
            embedder.release()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }

                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                cameraProviderFuture.addListener({
                    val cameraProvider = cameraProviderFuture.get()

                    val preferredSelector = if (useFrontCamera) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }

                    val cameraSelector = when {
                        cameraProvider.hasCamera(preferredSelector) -> preferredSelector
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> {
                            Log.e("CamX", "Device/Emulator has NO available camera at all")
                            return@addListener
                        }
                    }

                    val actualIsFront = (cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA)

                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }

                    // Chọn độ phân giải ~640x480 để tối ưu tốc độ YuNet ở Ngày 4
                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    var lastFrameTimeMs = 0L
                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        val now = System.currentTimeMillis()
                        // Throttle ~10–15 fps (tối thiểu 80ms giữa 2 frame)
                        if (now - lastFrameTimeMs >= 80L) {
                            lastFrameTimeMs = now
                            try {
                                val mat = imageProxy.toRotatedRgbaMat(isFrontCamera = actualIsFront)
                                val result = detector.detect(mat)
                                var embedMs = 0.0
                                var dim = 0
                                var norm = 0f

                                if (result.bgrMat != null && result.firstFaceRow != null) {
                                    val emb = embedder.extract(result.bgrMat, result.firstFaceRow)
                                    embedMs = emb.embedMs
                                    dim = emb.embedding.size
                                    norm = emb.norm
                                    result.firstFaceRow.release()
                                }

                                detectResult = result
                                lastEmbedMs = embedMs
                                lastEmbedDim = dim

                                val totalMs = result.detectMs + embedMs
                                val line = String.format(
                                    Locale.US,
                                    "%d,%d,%d,%d,%.2f,%.2f,%.2f,%d,%.4f\n",
                                    System.currentTimeMillis(),
                                    result.frameWidth,
                                    result.frameHeight,
                                    result.faces.size,
                                    result.detectMs,
                                    embedMs,
                                    totalMs,
                                    dim,
                                    norm
                                )
                                csvFile.appendText(line)

                                Log.i(
                                    "GateG3",
                                    String.format(
                                        Locale.US,
                                        "Frame %dx%d | Faces: %d | detect: %.2f ms | embed: %.2f ms | total: %.2f ms | dim=%d | norm=%.3f",
                                        result.frameWidth,
                                        result.frameHeight,
                                        result.faces.size,
                                        result.detectMs,
                                        embedMs,
                                        totalMs,
                                        dim,
                                        norm
                                    )
                                )
                                mat.release()
                            } catch (e: Exception) {
                                Log.e("GateG3", "G3 detect+embed failed", e)
                            }
                        }
                        imageProxy.close()
                    }

                    try {
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            cameraSelector,
                            preview,
                            imageAnalysis
                        )
                        Log.i("CamX", "CameraX bound OK | front=$actualIsFront")
                    } catch (e: Exception) {
                        Log.e("CamX", "Use case binding failed", e)
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            }
        )

        FaceOverlay(
            faces = detectResult.faces,
            frameWidth = detectResult.frameWidth,
            frameHeight = detectResult.frameHeight
        )
        Text(
            text = String.format(
                Locale.US,
                "G3 Live | Faces: %d | det: %.1f ms | emb: %.1f ms | dim: %d",
                detectResult.faces.size,
                detectResult.detectMs,
                lastEmbedMs,
                lastEmbedDim
            ),
            color = Color.Green,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(16.dp)
                .background(
                    color = Color.Black.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}