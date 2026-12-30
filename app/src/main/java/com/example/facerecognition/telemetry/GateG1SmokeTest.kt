package com.example.facerecognition.telemetry

import android.content.Context
import android.util.Log
import org.opencv.android.OpenCVLoader
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.objdetect.FaceDetectorYN
import java.io.File

private fun copyAssetToCache(context: Context, assetName: String): File {
    val outFile = File(context.cacheDir, assetName)
    if (!outFile.exists()) {
        context.assets.open(assetName).use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        }
    }
    return outFile
}

fun runGateG1SmokeTest(context: Context) {
    if (!OpenCVLoader.initLocal()) {
        Log.e("GateG1", "OpenCV initLocal FAILED")
        return
    }
    Log.i("GateG1", "OpenCV initLocal OK")

    val modelFile = copyAssetToCache(context, "face_detection_yunet_2023mar.onnx")
    val imgFile = copyAssetToCache(context, "test_face.jpg")

    val img = Imgcodecs.imread(imgFile.absolutePath)
    if (img.empty()) {
        Log.e("GateG1", "Failed to read test_face.jpg")
        return
    }

    val detector = FaceDetectorYN.create(
        modelFile.absolutePath,
        "",
        Size(img.cols().toDouble(), img.rows().toDouble()),
        0.6f, // score threshold ban đầu
        0.3f, // nms threshold
        5000
    )

    val faces = Mat()
    try {
        val t0 = System.nanoTime()
        detector.detect(img, faces)
        val detectMs = (System.nanoTime() - t0) / 1_000_000.0

        Log.i("GateG1", "Image: ${img.cols()}x${img.rows()} | Faces: ${faces.rows()} | detect_ms: ${"%.2f".format(detectMs)}")
        for (i in 0 until faces.rows()) {
            val x = faces.get(i, 0)[0]
            val y = faces.get(i, 1)[0]
            val w = faces.get(i, 2)[0]
            val h = faces.get(i, 3)[0]
            val score = faces.get(i, 14)[0]
            Log.i("GateG1", "Face #$i bbox=($x, $y, $w, $h) score=${"%.3f".format(score)}")
        }
    } finally {
        faces.release()
        img.release()
    }
}