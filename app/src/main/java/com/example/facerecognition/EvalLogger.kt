package com.example.facerecognition

import android.content.Context
import java.io.File
import java.util.Locale

data class EvalSession(
    val clipId: String = "clip_01",
    val subjectGt: String = "unknown",
    val condition: String = "C1",
    val isRecording: Boolean = false
)

class EvalLogger(context: Context) {
    val file: File = File(context.getExternalFilesDir(null), "eval_log.csv")

    init {
        ensureHeader()
    }

    private fun ensureHeader() {
        if (!file.exists() || file.length() == 0L) {
            file.writeText(
                "timestamp_ms,clip_id,subject_gt,condition,face_detected,bbox," +
                        "detect_ms,embed_ms,match_ms,top1_id,top1_s,top2_s,margin,decision,threshold_T\n"
            )
        }
    }

    @Synchronized
    fun logFrame(
        session: EvalSession,
        detectResult: DetectResult,
        embedMs: Double,
        matchResult: MatchResult?
    ) {
        if (!session.isRecording) return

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
            System.currentTimeMillis(),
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
        file.appendText(line)
    }
}