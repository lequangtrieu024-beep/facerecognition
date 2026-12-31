package com.example.facerecognition.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import org.opencv.core.Core
import java.io.File

data class ThermalProfile(
    val label: String,
    val batteryTempC: Float,
    val minFrameIntervalMs: Long,
    val embedIntervalFrames: Int,
    val openCvThreads: Int,
    val sensorSource: String = "BAT",
) {
    val displayLabel: String
        get() = if (sensorSource == "BAT") label else "$sensorSource $label"
}

/**
 * Tự động điều tiết nhịp frame, chu kỳ chạy SFace và số luồng OpenCV theo nhiệt độ máy.
 * - Thiết bị có pin (điện thoại): đọc BatteryManager.EXTRA_TEMPERATURE (ngưỡng WARM >= 38.5°C, HOT >= 41.0°C).
 * - Thiết bị không có pin (như board HDMI XVN): tự fallback sang /sys/class/thermal/thermal_zone*
 *   (ưu tiên soc_max / cpu / soc / pmic) và dùng ngưỡng SoC phù hợp (WARM >= 68°C, HOT >= 78°C).
 */
class ThermalGovernor(
    context: Context,
    private val sampleIntervalMs: Long = 3_000L
) {
    private data class ThermalReading(
        val tempC: Float,
        val source: String,
        val isSocSensor: Boolean,
    )

    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    // Cache đường dẫn cảm biến sysfs tốt nhất (quét 1 lần khi cần fallback cho thiết bị không có pin)
    private var sysfsSensorScanned = false
    private var cachedSysfsTempFile: File? = null
    private var cachedSysfsSourceName: String = "SoC"

    private var lastSampleElapsedMs = 0L
    private var lastAppliedThreads = -1
    private var currentProfile = buildProfile(
        reading = ThermalReading(tempC = 0f, source = "BAT", isSocSensor = false),
        thermalStatus = 0,
    )

    fun current(nowElapsedMs: Long = SystemClock.elapsedRealtime()): ThermalProfile {
        if (lastSampleElapsedMs == 0L || (nowElapsedMs - lastSampleElapsedMs) >= sampleIntervalMs) {
            lastSampleElapsedMs = nowElapsedMs
            val reading = readTemperature()
            val thermalStatus = readThermalStatus()
            val next = buildProfile(reading, thermalStatus)

            if (next.openCvThreads != lastAppliedThreads) {
                try {
                    Core.setNumThreads(next.openCvThreads)
                    lastAppliedThreads = next.openCvThreads
                    Log.i(
                        "ThermalGov",
                        "Mode=${next.displayLabel} | temp=${"%.1f".format(reading.tempC)}C | threads=${next.openCvThreads} | interval=${next.minFrameIntervalMs}ms | embedEvery=${next.embedIntervalFrames}"
                    )
                } catch (e: Exception) {
                    Log.w("ThermalGov", "Could not update OpenCV thread count", e)
                }
            }
            currentProfile = next
        }
        return currentProfile
    }

    private fun readTemperature(): ThermalReading {
        val batteryTemp = readBatteryTempC()
        if (batteryTemp > 1.0f) {
            return ThermalReading(tempC = batteryTemp, source = "BAT", isSocSensor = false)
        }

        val socTemp = readSysfsThermalC()
        if (socTemp > 1.0f) {
            return ThermalReading(tempC = socTemp, source = cachedSysfsSourceName, isSocSensor = true)
        }

        return ThermalReading(tempC = 0f, source = "N/A", isSocSensor = false)
    }

    private fun readBatteryTempC(): Float {
        return try {
            val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val rawTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            rawTenths / 10f
        } catch (_: Exception) {
            0f
        }
    }

    private fun readSysfsThermalC(): Float {
        if (!sysfsSensorScanned) {
            sysfsSensorScanned = true
            discoverBestSysfsSensor()
        }
        val file = cachedSysfsTempFile ?: return 0f
        return parseTempFileC(file) ?: 0f
    }

    private fun discoverBestSysfsSensor() {
        val thermalDir = File("/sys/class/thermal")
        val zones = try {
            thermalDir.listFiles { f -> f.name.startsWith("thermal_zone") }
        } catch (_: Exception) {
            null
        } ?: return

        var bestPriority = Int.MAX_VALUE
        var bestFile: File? = null
        var bestSource = "SoC"

        for (zone in zones) {
            val tempFile = File(zone, "temp")
            val parsedTemp = parseTempFileC(tempFile) ?: continue
            if (parsedTemp < 5f || parsedTemp > 125f) continue

            val rawType = try {
                File(zone, "type").readText().trim().lowercase()
            } catch (_: Exception) {
                ""
            }

            val (priority, label) = when {
                rawType == "soc_max" || rawType.contains("soc_max") -> 0 to "SoC"
                rawType.startsWith("cpu") || rawType.contains("cpu") -> 1 to "CPU"
                rawType.startsWith("soc") || rawType.contains("soc") -> 2 to "SoC"
                rawType.contains("gpu") || rawType.contains("apu") -> 3 to "SoC"
                rawType.contains("pmic") -> 4 to "PMIC"
                else -> 5 to "SoC"
            }

            if (priority < bestPriority) {
                bestPriority = priority
                bestFile = tempFile
                bestSource = label
            }
        }

        if (bestFile != null) {
            cachedSysfsTempFile = bestFile
            cachedSysfsSourceName = bestSource
            Log.i("ThermalGov", "Selected sysfs thermal sensor: ${bestFile.absolutePath} ($bestSource)")
        }
    }

    private fun parseTempFileC(file: File): Float? {
        return try {
            if (!file.canRead()) return null
            val raw = file.readText().trim().toFloatOrNull() ?: return null
            if (raw <= 0f) return null
            // Linux thermal_zone thường trả millidegree (vd: 47121 -> 47.1°C), một số board trả degree trực tiếp
            val celsius = when {
                raw > 1000f -> raw / 1000f
                raw > 150f -> raw / 10f
                else -> raw
            }
            if (celsius in 5f..125f) celsius else null
        } catch (_: Exception) {
            null
        }
    }

    private fun readThermalStatus(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            } catch (_: Exception) {
                PowerManager.THERMAL_STATUS_NONE
            }
        } else {
            0
        }
    }

    private fun buildProfile(reading: ThermalReading, thermalStatus: Int): ThermalProfile {
        val warmThreshold = if (reading.isSocSensor) 68.0f else 38.5f
        val hotThreshold = if (reading.isSocSensor) 78.0f else 41.0f

        val isHot = reading.tempC >= hotThreshold ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)
        val isWarm = !isHot && (
            reading.tempC >= warmThreshold ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalStatus >= PowerManager.THERMAL_STATUS_LIGHT)
            )

        return when {
            isHot -> ThermalProfile(
                label = "HOT",
                batteryTempC = reading.tempC,
                minFrameIntervalMs = 95L, // Trần ~10.5 FPS để hạ nhiệt
                embedIntervalFrames = 16,
                openCvThreads = minOf(2, maxCores),
                sensorSource = reading.source,
            )
            isWarm -> ThermalProfile(
                label = "WARM",
                batteryTempC = reading.tempC,
                minFrameIntervalMs = 65L, // Trần ~15.4 FPS, giữ mượt mà không nóng máy
                embedIntervalFrames = 12,
                openCvThreads = minOf(3, maxCores),
                sensorSource = reading.source,
            )
            else -> ThermalProfile(
                label = "COOL",
                batteryTempC = reading.tempC,
                minFrameIntervalMs = 28L, // Trần ~35 FPS khi máy mát cho mượt tối đa
                embedIntervalFrames = 8,
                openCvThreads = minOf(4, maxCores),
                sensorSource = reading.source,
            )
        }
    }
}
