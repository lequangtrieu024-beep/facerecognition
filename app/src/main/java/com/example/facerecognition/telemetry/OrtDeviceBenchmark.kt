package com.example.facerecognition.telemetry

import android.content.Context
import android.util.Log
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.FaceDetectorYN
import org.opencv.objdetect.FaceRecognizerSF
import java.io.File
import java.io.FileOutputStream
import com.example.facerecognition.ai.FaceBox
import com.example.facerecognition.ai.FaceMatcher
import com.example.facerecognition.ai.GpuCapabilityProbe
import com.example.facerecognition.ai.MiniFASNetSpoofDetector
import com.example.facerecognition.ai.OrtBackend
import com.example.facerecognition.ai.OrtModelSession
import com.example.facerecognition.ai.SFaceEmbedder

/**
 * Benchmark đối chiếu OpenCV DNN CPU vs ONNX Runtime (CPU / XNNPACK / NNAPI FP16)
 * trực tiếp trên thiết bị thật (OPPO CPH2325, PowerVR GE8320).
 * Chạy trên background thread để không chặn UI.
 */
object OrtDeviceBenchmark {
    private const val TAG = "OrtBench"

    fun runAsync(context: Context) {
        val appContext = context.applicationContext
        Thread {
            try {
                run(appContext)
            } catch (e: Throwable) {
                Log.e(TAG, "Benchmark failed", e)
            }
        }.apply {
            name = "OrtDeviceBenchmark"
            isDaemon = true
            start()
        }
    }

    private fun run(context: Context) {
        val gpuSummary = GpuCapabilityProbe.logDeviceInfo(context)
        Log.i(TAG, "=== START BENCHMARK | $gpuSummary ===")

        val imgFile = copyAsset(context, "test_face.jpg")
        val sfaceFile = copyAsset(context, "face_recognition_sface_2021dec.onnx")
        val yunetFile = copyAsset(context, "face_detection_yunet_2023mar.onnx")

        val img = Imgcodecs.imread(imgFile.absolutePath)
        val detector = FaceDetectorYN.create(
            yunetFile.absolutePath,
            "",
            Size(img.cols().toDouble(), img.rows().toDouble()),
            0.7f,
            0.3f,
            5000,
        )
        val faces = Mat()
        detector.detect(img, faces)
        val faceRow = faces.row(0)

        val recognizer = FaceRecognizerSF.create(sfaceFile.absolutePath, "")
        val aligned = Mat()
        recognizer.alignCrop(img, faceRow, aligned)

        val warmup = 3
        val iters = 15

        // 1. OpenCV DNN CPU baseline (SFace)
        val featMat = Mat()
        repeat(warmup) { recognizer.feature(aligned, featMat) }
        val cvTimes = DoubleArray(iters) {
            val t0 = System.nanoTime()
            recognizer.feature(aligned, featMat)
            (System.nanoTime() - t0) / 1_000_000.0
        }
        val baselineVec = FloatArray(featMat.cols())
        featMat.get(0, 0, baselineVec)
        val normBase = FaceMatcher.l2Normalize(baselineVec)
        logStats("SFace OpenCV-CPU", cvTimes, cosine = 1.0f)

        // 2. ONNX Runtime backends (SFace FP32 & SFace INT8)
        val byteScratch = ByteArray(112 * 112 * 3)
        val sfaceVariants = listOf(
            "SFace-FP32" to SFaceEmbedder.MODEL_FP32_ASSET,
            "SFace-INT8" to SFaceEmbedder.MODEL_INT8_ASSET,
        )
        for ((variantLabel, assetName) in sfaceVariants) {
            for (backend in listOf(OrtBackend.CPU, OrtBackend.XNNPACK, OrtBackend.NNAPI_FP16)) {
                var session: OrtModelSession? = null
                try {
                    val tInit0 = System.nanoTime()
                    session = OrtModelSession.create(
                        context = context,
                        assetName = assetName,
                        inputShape = longArrayOf(1L, 3L, 112L, 112L),
                        preferredOrder = listOf(backend),
                        numThreads = 4,
                    )
                    val initMs = (System.nanoTime() - tInit0) / 1_000_000.0
                    if (session.backend != backend) {
                        Log.w(TAG, "$variantLabel ${backend.label} fell back to ${session.backend.label}")
                        continue
                    }
                    var outVec = FloatArray(0)
                    repeat(warmup) {
                        outVec = session.run { dst ->
                            OrtModelSession.writeMatToNchwFloatBuffer(aligned, byteScratch, dst, swapRB = true)
                        }
                    }
                    val times = DoubleArray(iters) {
                        val t0 = System.nanoTime()
                        outVec = session.run { dst ->
                            OrtModelSession.writeMatToNchwFloatBuffer(aligned, byteScratch, dst, swapRB = true)
                        }
                        (System.nanoTime() - t0) / 1_000_000.0
                    }
                    val cos = FaceMatcher.cosineSimilarity(normBase, FaceMatcher.l2Normalize(outVec))
                    logStats("$variantLabel ${backend.label} (init=${"%.0f".format(initMs)}ms)", times, cosine = cos)
                } catch (e: Throwable) {
                    Log.w(TAG, "$variantLabel ${backend.label} UNSUPPORTED/FAILED: ${e.javaClass.simpleName}: ${e.message}")
                } finally {
                    session?.close()
                }
            }
        }

        // 3. MiniFASNetV2 (80x80) quick OpenCV vs ORT comparison
        val spoofSmall = Mat()
        Imgproc.resize(aligned, spoofSmall, Size(80.0, 80.0))
        val spoofBytes = ByteArray(80 * 80 * 3)
        for (backend in listOf(OrtBackend.CPU, OrtBackend.XNNPACK, OrtBackend.NNAPI_FP16)) {
            var session: OrtModelSession? = null
            try {
                session = OrtModelSession.create(
                    context = context,
                    assetName = MiniFASNetSpoofDetector.MODEL_V2_ASSET,
                    inputShape = longArrayOf(1L, 3L, 80L, 80L),
                    preferredOrder = listOf(backend),
                    numThreads = 4,
                )
                repeat(warmup) {
                    session.run { dst ->
                        OrtModelSession.writeMatToNchwFloatBuffer(spoofSmall, spoofBytes, dst, swapRB = false)
                    }
                }
                val times = DoubleArray(iters) {
                    val t0 = System.nanoTime()
                    session.run { dst ->
                        OrtModelSession.writeMatToNchwFloatBuffer(spoofSmall, spoofBytes, dst, swapRB = false)
                    }
                    (System.nanoTime() - t0) / 1_000_000.0
                }
                logStats("MiniFASNetV2 ${backend.label}", times, cosine = null)
            } catch (e: Throwable) {
                Log.w(TAG, "MiniFASNetV2 ${backend.label} UNSUPPORTED/FAILED: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                session?.close()
            }
        }

        // 4. OpenCV MiniFASNetV2 baseline
        val cvSpoof = MiniFASNetSpoofDetector(context, useDualModel = false)
        val fakeBox = FaceBox(
            x = faceRow.get(0, 0)[0].toFloat(),
            y = faceRow.get(0, 1)[0].toFloat(),
            width = faceRow.get(0, 2)[0].toFloat(),
            height = faceRow.get(0, 3)[0].toFloat(),
            score = 0.9f,
        )
        repeat(warmup) { cvSpoof.predict(img, fakeBox) }
        val cvSpoofTimes = DoubleArray(iters) { cvSpoof.predict(img, fakeBox).spoofMs }
        logStats("MiniFASNetV2 OpenCV-CPU", cvSpoofTimes, cosine = null)
        cvSpoof.release()

        spoofSmall.release()
        featMat.release()
        aligned.release()
        faceRow.release()
        faces.release()
        img.release()
        Log.i(TAG, "=== END BENCHMARK ===")
    }

    private fun logStats(name: String, times: DoubleArray, cosine: Float?) {
        val sorted = times.sortedArray()
        val mean = sorted.average()
        val p50 = sorted[sorted.size / 2]
        val p95 = sorted[((sorted.size - 1) * 0.95).toInt()]
        val cosPart = cosine?.let { " | cos_vs_cv=%.6f".format(it) } ?: ""
        Log.i(TAG, "$name -> mean=%.2f ms | p50=%.2f ms | p95=%.2f ms$cosPart".format(mean, p50, p95))
    }

    private fun copyAsset(context: Context, assetName: String): File {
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
