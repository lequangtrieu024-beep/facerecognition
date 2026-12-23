package com.example.facerecognition

import android.content.Context
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import java.io.File
import java.io.FileOutputStream

data class FaceBox(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val score: Float
)

data class DetectResult(
    val faces: List<FaceBox>,
    val frameWidth: Int,
    val frameHeight: Int,
    val detectMs: Double,
    val bgrMat: Mat? = null,
    val firstFaceRow: Mat? = null
)

class YuNetLiveDetector(
    context: Context,
    modelAssetName: String = "face_detection_yunet_2023mar.onnx",
    scoreThreshold: Float = 0.7f,
    nmsThreshold: Float = 0.3f,
    topK: Int = 5000
) {
    private val detector: FaceDetectorYN
    private val bgrMat = Mat()
    private val facesMat = Mat()
    private var lastW = -1
    private var lastH = -1

    init {
        val modelFile = copyAssetIfNeeded(context, modelAssetName)
        detector = FaceDetectorYN.create(
            modelFile.absolutePath,
            "",
            Size(320.0, 320.0),
            scoreThreshold,
            nmsThreshold,
            topK
        )
    }

    fun detect(rgbaMat: Mat): DetectResult {
        val startNs = System.nanoTime()

        Imgproc.cvtColor(rgbaMat, bgrMat, Imgproc.COLOR_RGBA2BGR)

        val w = bgrMat.cols()
        val h = bgrMat.rows()
        if (w != lastW || h != lastH) {
            detector.inputSize = Size(w.toDouble(), h.toDouble())
            lastW = w
            lastH = h
        }

        detector.detect(bgrMat, facesMat)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0

        val results = mutableListOf<FaceBox>()
        var firstRow: Mat? = null
        if (facesMat.rows() > 0) {
            firstRow = facesMat.row(0).clone()
            for (i in 0 until facesMat.rows()) {
                val x = facesMat.get(i, 0)[0].toFloat()
                val y = facesMat.get(i, 1)[0].toFloat()
                val bw = facesMat.get(i, 2)[0].toFloat()
                val bh = facesMat.get(i, 3)[0].toFloat()
                val score = facesMat.get(i, 14)[0].toFloat()
                results.add(FaceBox(x, y, bw, bh, score))
            }
        }

        return DetectResult(
            faces = results,
            frameWidth = w,
            frameHeight = h,
            detectMs = elapsedMs,
            bgrMat = bgrMat,
            firstFaceRow = firstRow
        )
    }

    fun release() {
        bgrMat.release()
        facesMat.release()
    }

    private fun copyAssetIfNeeded(context: Context, assetName: String): File {
        val outFile = File(context.filesDir, assetName)
        if (outFile.exists() && outFile.length() > 0L) return outFile
        context.assets.open(assetName).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }
}