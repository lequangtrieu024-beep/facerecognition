package com.example.facerecognition

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.example.facerecognition.ui.theme.FacerecognitionTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runGateG1SmokeTest(this)
        enableEdgeToEdge()
        if (org.opencv.android.OpenCVLoader.initLocal()) {
            // Giới hạn số luồng OpenCV (tối đa 4) để tránh tranh chấp cụm nhân và quá nhiệt (thermal throttling)
            val optimalThreads = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
            org.opencv.core.Core.setNumThreads(optimalThreads)
            android.util.Log.i("CamX", "OpenCV initLocal OK | threads=$optimalThreads")
        }

        setContent {
            FacerecognitionTheme {
                CameraPreviewScreen(useFrontCamera = true) // đổi thành false nếu test webcam sau trên AVD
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