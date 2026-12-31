package com.example.facerecognition.telemetry

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.example.facerecognition.ai.DetectResult
import com.example.facerecognition.ai.MatchResult
import com.example.facerecognition.ai.SpoofResult
import com.example.facerecognition.media.CameraOpticsSummary
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ảnh chụp toàn bộ 40 chỉ số runtime tại một thời điểm để ghi ra file CSV tự động mỗi lần chạy.
 * Lưu ý TC4: không dùng ký tự "%" hay cụm "xác suất"/"độ chính xác" cho cosine/liveness.
 */
data class RuntimeMetricsSnapshot(
    val timestampMs: Long,
    val mode: String,
    val status: String,
    val facesCount: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    val yunetInputSide: Int,
    val bboxX: Float?,
    val bboxY: Float?,
    val bboxW: Float?,
    val bboxH: Float?,
    val zoomRatio: Float,
    val autoDistanceEnabled: Boolean,
    val distanceZone: String,
    val fovDeg: Float?,
    val estDistanceM: Float?,
    val lineWidth1m: Float?,
    val lineWidthFaceM: Float?,
    val maxRangeM: Float?,
    val fps: Double,
    val detectMs: Double,
    val spoofMs: Double,
    val embedMs: Double,
    val matchMs: Double,
    val sfaceBackend: String,
    val livenessEnabled: Boolean,
    val livenessLabel: String,
    val livenessRealScore: Float?,
    val livenessThreshold: Float,
    val top1Id: Long?,
    val top1Name: String?,
    val top1Score: Float?,
    val top2Score: Float?,
    val margin: Float?,
    val thresholdT: Float,
    val marginM: Float,
    val gallerySize: Int,
    val tempC: Float,
    val thermalMode: String,
)

/**
 * Tự động ghi toàn bộ chỉ số runtime của ứng dụng ra file CSV riêng cho từng phiên chạy:
 * `<externalFilesDir>/metrics_csv/metrics_<MODE>_<yyyyMMdd_HHmmss>.csv`
 *
 * - Tự chạy ngay khi mở màn hình (không cần bấm nút REC thủ công).
 * - Ghi hoàn toàn bất đồng bộ trên SingleThreadExecutor + BufferedWriter để không gây giật/tụt FPS.
 * - Tự động ghi định kỳ mỗi [intervalMs] (mặc định 500ms) và ghi ngay lập tức mỗi khi `status` đổi trạng thái.
 */
class RuntimeMetricsCsvLogger(
    context: Context,
    private val mode: String,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
) {
    private val outputDir: File = File(context.getExternalFilesDir(null), SUBDIR_NAME)
    val file: File = File(outputDir, buildSessionFileName(mode, System.currentTimeMillis()))

    val relativeDisplayPath: String
        get() = "$SUBDIR_NAME/${file.name}"

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RuntimeMetricsCsvIO").apply { isDaemon = true }
    }
    private val isClosed = AtomicBoolean(false)

    private var writer: BufferedWriter? = null
    private var headerWritten = false
    private var pendingFlushRows = 0
    private var lastEmitElapsedMs = 0L
    private var lastLoggedStatus: String? = null

    fun maybeLog(
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis(),
        fps: Double,
        detectResult: DetectResult,
        yunetInputSide: Int,
        spoofResult: SpoofResult?,
        livenessEnabled: Boolean,
        livenessThreshold: Float,
        embedMs: Double,
        backendLabel: String,
        matchResult: MatchResult?,
        qualityBadge: String?,
        tempC: Float,
        thermalDisplayLabel: String,
        gallerySize: Int,
        thresholdT: Float,
        marginM: Float,
        zoomRatio: Float,
        autoDistanceEnabled: Boolean,
        distanceZone: String,
        optics: CameraOpticsSummary?,
    ) {
        if (isClosed.get()) return

        val status = resolveStatus(
            spoofResult = spoofResult,
            qualityBadge = qualityBadge,
            matchResult = matchResult,
        )
        val statusChanged = (lastLoggedStatus != null && status != lastLoggedStatus)
        if (!statusChanged && lastEmitElapsedMs != 0L && (nowElapsedMs - lastEmitElapsedMs) < intervalMs) {
            return
        }
        lastEmitElapsedMs = nowElapsedMs
        lastLoggedStatus = status

        val primaryFace = detectResult.faces.firstOrNull()
        val livenessLabel = when {
            !livenessEnabled -> "OFF"
            spoofResult != null -> spoofResult.label.debugName
            else -> "WAIT"
        }

        val snapshot = RuntimeMetricsSnapshot(
            timestampMs = nowWallMs,
            mode = mode,
            status = status,
            facesCount = detectResult.faces.size,
            frameWidth = detectResult.frameWidth,
            frameHeight = detectResult.frameHeight,
            yunetInputSide = yunetInputSide,
            bboxX = primaryFace?.x,
            bboxY = primaryFace?.y,
            bboxW = primaryFace?.width,
            bboxH = primaryFace?.height,
            zoomRatio = zoomRatio,
            autoDistanceEnabled = autoDistanceEnabled,
            distanceZone = distanceZone,
            fovDeg = optics?.horizontalFovDeg,
            estDistanceM = optics?.estimatedFaceDistanceM,
            lineWidth1m = optics?.lineWidthAt1m,
            lineWidthFaceM = optics?.lineWidthAtFaceM,
            maxRangeM = optics?.maxRecognizeDistanceM,
            fps = fps,
            detectMs = detectResult.detectMs,
            spoofMs = spoofResult?.spoofMs ?: 0.0,
            embedMs = embedMs,
            matchMs = matchResult?.matchMs ?: 0.0,
            sfaceBackend = backendLabel,
            livenessEnabled = livenessEnabled,
            livenessLabel = livenessLabel,
            livenessRealScore = spoofResult?.realScore,
            livenessThreshold = livenessThreshold,
            top1Id = matchResult?.top1Id,
            top1Name = matchResult?.top1Name,
            top1Score = matchResult?.top1Score,
            top2Score = matchResult?.top2Score,
            margin = matchResult?.margin,
            thresholdT = thresholdT,
            marginM = marginM,
            gallerySize = gallerySize,
            tempC = tempC,
            thermalMode = thermalDisplayLabel,
        )

        val csvRow = formatCsvRow(snapshot)
        if (!ioExecutor.isShutdown) {
            ioExecutor.execute {
                appendRowOnIoThread(csvRow, flushImmediately = statusChanged)
            }
        }
    }

    private fun appendRowOnIoThread(csvRow: String, flushImmediately: Boolean) {
        try {
            if (writer == null) {
                if (!outputDir.exists()) {
                    outputDir.mkdirs()
                }
                val needHeader = !file.exists() || file.length() == 0L
                val w = BufferedWriter(FileWriter(file, true), 8192)
                if (needHeader && !headerWritten) {
                    w.write(CSV_HEADER)
                    w.newLine()
                    w.flush()
                    headerWritten = true
                    Log.i(MetricsConsoleLogger.TAG, "AUTO_CSV_FILE=${file.absolutePath}")
                }
                writer = w
            }
            writer?.let { w ->
                w.write(csvRow)
                w.newLine()
                pendingFlushRows++
                if (flushImmediately || pendingFlushRows >= FLUSH_EVERY_N_ROWS) {
                    w.flush()
                    pendingFlushRows = 0
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write auto runtime CSV row", e)
        }
    }

    fun close() {
        if (!isClosed.compareAndSet(false, true)) return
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

    companion object {
        private const val TAG = "RuntimeMetricsCsv"
        const val SUBDIR_NAME = "metrics_csv"
        const val DEFAULT_INTERVAL_MS = 500L
        private const val FLUSH_EVERY_N_ROWS = 4

        val CSV_COLUMNS: List<String> = listOf(
            "timestamp_ms",
            "time_iso",
            "mode",
            "status",
            "faces_count",
            "frame_w",
            "frame_h",
            "yunet_input_side",
            "bbox_x",
            "bbox_y",
            "bbox_w",
            "bbox_h",
            "zoom_ratio",
            "auto_distance_enabled",
            "distance_zone",
            "fov_deg",
            "est_distance_m",
            "line_width_1m",
            "line_width_face_m",
            "max_range_m",
            "fps",
            "detect_ms",
            "spoof_ms",
            "embed_ms",
            "match_ms",
            "sface_backend",
            "liveness_enabled",
            "liveness_label",
            "liveness_real_score",
            "liveness_threshold",
            "top1_id",
            "top1_name",
            "top1_score",
            "top2_score",
            "margin",
            "threshold_T",
            "margin_M",
            "gallery_size",
            "temp_c",
            "thermal_mode",
        )

        val CSV_HEADER: String = CSV_COLUMNS.joinToString(",")

        private val isoFormatter = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        }
        private val fileTimestampFormatter = ThreadLocal.withInitial {
            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        }

        fun buildSessionFileName(mode: String, nowWallMs: Long): String {
            val safeMode = mode.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "RUN" }
            val stamp = fileTimestampFormatter.get()?.format(Date(nowWallMs)) ?: nowWallMs.toString()
            return "metrics_${safeMode}_${stamp}.csv"
        }

        fun resolveStatus(
            spoofResult: SpoofResult?,
            qualityBadge: String?,
            matchResult: MatchResult?,
        ): String = when {
            spoofResult != null && !spoofResult.isReal -> "SPOOF(${spoofResult.label.debugName})"
            qualityBadge != null -> qualityBadge
            matchResult != null -> if (matchResult.isMatch) "MATCH:${matchResult.displayName}" else "UNKNOWN"
            else -> "NO_FACE"
        }

        fun escapeCsvField(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            val cleaned = raw.replace('\r', ' ').replace('\n', ' ')
            return if (cleaned.indexOfAny(charArrayOf(',', '"')) >= 0) {
                "\"${cleaned.replace("\"", "\"\"")}\""
            } else {
                cleaned
            }
        }

        private fun fmtOptFloat(value: Float?, pattern: String): String {
            if (value == null || !value.isFinite()) return ""
            return String.format(Locale.US, pattern, value)
        }

        private fun fmtDouble(value: Double, pattern: String): String {
            val safe = if (value.isFinite()) value else 0.0
            return String.format(Locale.US, pattern, safe)
        }

        fun formatCsvRow(s: RuntimeMetricsSnapshot): String {
            val timeIso = isoFormatter.get()?.format(Date(s.timestampMs)) ?: ""
            val fields = listOf(
                s.timestampMs.toString(),
                escapeCsvField(timeIso),
                escapeCsvField(s.mode),
                escapeCsvField(s.status),
                s.facesCount.toString(),
                s.frameWidth.toString(),
                s.frameHeight.toString(),
                s.yunetInputSide.toString(),
                fmtOptFloat(s.bboxX, "%.1f"),
                fmtOptFloat(s.bboxY, "%.1f"),
                fmtOptFloat(s.bboxW, "%.1f"),
                fmtOptFloat(s.bboxH, "%.1f"),
                fmtOptFloat(s.zoomRatio, "%.2f"),
                s.autoDistanceEnabled.toString(),
                escapeCsvField(s.distanceZone),
                fmtOptFloat(s.fovDeg, "%.1f"),
                fmtOptFloat(s.estDistanceM, "%.2f"),
                fmtOptFloat(s.lineWidth1m, "%.2f"),
                fmtOptFloat(s.lineWidthFaceM, "%.2f"),
                fmtOptFloat(s.maxRangeM, "%.2f"),
                fmtDouble(s.fps, "%.1f"),
                fmtDouble(s.detectMs, "%.2f"),
                fmtDouble(s.spoofMs, "%.2f"),
                fmtDouble(s.embedMs, "%.2f"),
                fmtDouble(s.matchMs, "%.2f"),
                escapeCsvField(s.sfaceBackend),
                s.livenessEnabled.toString(),
                escapeCsvField(s.livenessLabel),
                fmtOptFloat(s.livenessRealScore, "%.4f"),
                fmtOptFloat(s.livenessThreshold, "%.2f"),
                s.top1Id?.toString() ?: "",
                escapeCsvField(s.top1Name),
                fmtOptFloat(s.top1Score, "%.4f"),
                fmtOptFloat(s.top2Score, "%.4f"),
                fmtOptFloat(s.margin, "%.4f"),
                fmtOptFloat(s.thresholdT, "%.3f"),
                fmtOptFloat(s.marginM, "%.3f"),
                s.gallerySize.toString(),
                fmtOptFloat(s.tempC, "%.1f"),
                escapeCsvField(s.thermalMode),
            )
            return fields.joinToString(",")
        }
    }
}
