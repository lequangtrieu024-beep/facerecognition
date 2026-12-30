package com.example.facerecognition.telemetry

import android.os.SystemClock
import android.util.Log
import java.util.Locale
import com.example.facerecognition.ai.DetectResult
import com.example.facerecognition.ai.MatchResult
import com.example.facerecognition.ai.SpoofResult

/**
 * In định kỳ (mặc định mỗi 1 giây) toàn bộ chỉ số runtime của app ra Logcat tag `FaceMetrics`
 * để terminal trên máy tính có thể theo dõi trực tiếp qua `adb logcat` hoặc `python scripts/watch_metrics.py`.
 */
class MetricsConsoleLogger(
    private val mode: String,
    private val intervalMs: Long = 1_000L,
) {
    private var lastEmitElapsedMs = 0L

    fun maybeLog(
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        fps: Double,
        detectResult: DetectResult,
        spoofResult: SpoofResult?,
        livenessEnabled: Boolean,
        embedMs: Double,
        backendLabel: String,
        matchResult: MatchResult?,
        qualityBadge: String?,
        tempC: Float,
        thermalDisplayLabel: String,
        gallerySize: Int,
        thresholdT: Float,
    ) {
        if (lastEmitElapsedMs != 0L && (nowElapsedMs - lastEmitElapsedMs) < intervalMs) {
            return
        }
        lastEmitElapsedMs = nowElapsedMs

        val status = when {
            spoofResult != null && !spoofResult.isReal -> "SPOOF(${spoofResult.label.debugName})"
            qualityBadge != null -> qualityBadge
            matchResult != null -> if (matchResult.isMatch) "MATCH:${matchResult.displayName}" else "UNKNOWN"
            else -> "NO_FACE"
        }

        val livenessStr = when {
            !livenessEnabled -> "OFF"
            spoofResult != null -> String.format(
                Locale.US,
                "%s(%.2f)/%.1fms",
                spoofResult.label.debugName,
                spoofResult.realScore,
                spoofResult.spoofMs,
            )
            else -> "ON(wait)"
        }

        val top1Str = if (matchResult != null) {
            String.format(Locale.US, "%s(%.3f)", matchResult.top1Name ?: "null", matchResult.top1Score)
        } else {
            "N/A"
        }
        val top2Str = matchResult?.top2Score?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
        val marginStr = matchResult?.margin?.let { String.format(Locale.US, "%.3f", it) } ?: "N/A"
        val matchMs = matchResult?.matchMs ?: 0.0

        val line = String.format(
            Locale.US,
            "[%s] status=%s | faces=%d | fps=%.1f | det=%.1fms | live=%s | emb=%.1fms(%s) | match=%.2fms | top1=%s top2=%s margin=%s T=%.2f | temp=%.1fC(%s) | db=%d",
            mode,
            status,
            detectResult.faces.size,
            fps,
            detectResult.detectMs,
            livenessStr,
            embedMs,
            backendLabel,
            matchMs,
            top1Str,
            top2Str,
            marginStr,
            thresholdT,
            tempC,
            thermalDisplayLabel,
            gallerySize,
        )
        Log.i(TAG, line)
    }

    companion object {
        const val TAG = "FaceMetrics"
    }
}
