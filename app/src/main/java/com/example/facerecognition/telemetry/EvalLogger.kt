package com.example.facerecognition.telemetry

import android.content.Context
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.util.Locale
import java.util.concurrent.Executors
import com.example.facerecognition.ai.DetectResult
import com.example.facerecognition.ai.MatchResult

data class EvalSession(
    val clipId: String = "clip_01",
    val subjectGt: String = "unknown",
    val condition: String = "C1",
    val isRecording: Boolean = false
)

class EvalLogger(context: Context) {
    val file: File = File(context.getExternalFilesDir(null), "eval_log.csv")
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var writer: BufferedWriter? = null

    init {
        ioExecutor.execute {
            ensureHeaderAndOpen()
        }
    }

    private fun ensureHeaderAndOpen() {
        try {
            val needHeader = !file.exists() || file.length() == 0L
            val w = BufferedWriter(FileWriter(file, true))
            if (needHeader) {
                w.write(
                    "timestamp_ms,clip_id,subject_gt,condition,face_detected,bbox," +
                            "detect_ms,embed_ms,match_ms,top1_id,top1_s,top2_s,margin,decision,threshold_T\n"
                )
                w.flush()
            }
            writer = w
        } catch (e: Exception) {
            Log.e("EvalLogger", "Failed to open eval_log.csv", e)
        }
    }

    fun logFrame(
        session: EvalSession,
        detectResult: DetectResult,
        embedMs: Double,
        matchResult: MatchResult?
    ) {
        if (!session.isRecording) return

        val nowMs = System.currentTimeMillis()
        val faceDetected = detectResult.faces.isNotEmpty()
        val bboxStr = if (faceDetected) {
            val f = detectResult.faces[0]
            String.format(Locale.US, "%.1f:%.1f:%.1f:%.1f", f.x, f.y, f.width, f.height)
        } else {
            "none"
        }

        val matchMs = matchResult?.matchMs ?: 0.0
        val top1Id = matchResult?.top1Id?.toString() ?: ""
        val top1S = matchResult?.top1Score ?: 0f
        val top2S = matchResult?.top2Score?.let { String.format(Locale.US, "%.4f", it) } ?: ""
        val margin = matchResult?.margin?.let { String.format(Locale.US, "%.4f", it) } ?: ""
        val decision = if (faceDetected) (matchResult?.displayName ?: "Unknown") else "NoFace"
        val thresholdT = matchResult?.thresholdT ?: 0f

        val line = String.format(
            Locale.US,
            "%d,%s,%s,%s,%b,%s,%.2f,%.2f,%.2f,%s,%.4f,%s,%s,%s,%.3f\n",
            nowMs,
            session.clipId,
            session.subjectGt,
            session.condition,
            faceDetected,
            bboxStr,
            detectResult.detectMs,
            embedMs,
            matchMs,
            top1Id,
            top1S,
            top2S,
            margin,
            decision,
            thresholdT
        )

        // Ghi bất đồng bộ để không chặn luồng phân tích camera
        if (!ioExecutor.isShutdown) {
            ioExecutor.execute {
                try {
                    if (writer == null) ensureHeaderAndOpen()
                    writer?.apply {
                        write(line)
                        flush()
                    }
                } catch (e: Exception) {
                    Log.e("EvalLogger", "Failed to append eval log", e)
                }
            }
        }
    }

    fun close() {
        if (!ioExecutor.isShutdown) {
            ioExecutor.execute {
                try {
                    writer?.flush()
                    writer?.close()
                    writer = null
                } catch (_: Exception) {
                }
            }
            ioExecutor.shutdown()
        }
    }
}