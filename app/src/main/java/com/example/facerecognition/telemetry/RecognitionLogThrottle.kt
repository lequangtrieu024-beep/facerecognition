package com.example.facerecognition.telemetry

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.example.facerecognition.data.RecognitionLogEntity

/**
 * Ghi lịch sử chỉ khi chuyển từ `No face` sang ĐÃ KHỚP (>= T) hoặc Giả mạo:
 * - Khi có mặt trong khung hình: mỗi người khớp chỉ được ghi đúng 1 lần, kể cả khi người đó
 *   tạm tụt xuống Unknown rồi quay lại >= T mà chưa rời khỏi khung hình.
 * - Chỉ khi khung hình chuyển về `No face` (gọi [onNoFace]) thì mới mở khóa để ghi lượt mới.
 */
class RecognitionLogThrottle(
    private val cooldownMs: Long = 3_000L,
) {
    private val loggedInCurrentVisit = HashSet<String>()
    private val lastLoggedByKey = HashMap<String, Long>()

    @Synchronized
    fun onNoFace() {
        loggedInCurrentVisit.clear()
    }

    @Synchronized
    fun onMatchedKeys(currentMatchedKeys: Set<String>, nowMs: Long): List<String> {
        val newlyTriggered = ArrayList<String>()
        for (key in currentMatchedKeys) {
            if (loggedInCurrentVisit.add(key)) {
                val prev = lastLoggedByKey[key]
                if (prev == null || (nowMs - prev) >= cooldownMs) {
                    lastLoggedByKey[key] = nowMs
                    newlyTriggered.add(key)
                }
            }
        }
        return newlyTriggered
    }

    @Synchronized
    fun reset() {
        loggedInCurrentVisit.clear()
        lastLoggedByKey.clear()
    }
}

fun exportRecognitionHistoryCsv(context: Context, logs: List<RecognitionLogEntity>): File {
    val dir = context.getExternalFilesDir(null) ?: context.filesDir
    val outFile = File(dir, "attendance_history.csv")
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    outFile.bufferedWriter(Charsets.UTF_8).use { writer ->
        writer.write("id,timestamp,person_name,cosine_score,is_match,is_spoof,spoof_label,source_mode\n")
        for (log in logs) {
            val safeName = log.personName.replace(",", " ").replace("\n", " ")
            writer.write(
                String.format(
                    Locale.US,
                    "%d,%s,%s,%.4f,%b,%b,%s,%s\n",
                    log.id,
                    fmt.format(Date(log.timestampMs)),
                    safeName,
                    log.cosineScore,
                    log.isMatch,
                    log.isSpoof,
                    log.spoofLabel,
                    log.sourceMode,
                )
            )
        }
    }
    return outFile
}
