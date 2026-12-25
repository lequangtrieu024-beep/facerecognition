package com.example.facerecognition

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import org.opencv.core.Core

data class ThermalProfile(
    val label: String,
    val batteryTempC: Float,
    val minFrameIntervalMs: Long,
    val embedIntervalFrames: Int,
    val openCvThreads: Int
)

/**
 * Tự động điều tiết nhịp frame, chu kỳ chạy SFace và số luồng OpenCV theo nhiệt độ máy
 * để ngăn CPU trên các SoC tầm thấp (như MT6765G) chạy 100% tải liên tục và quá nhiệt (>= 43.5°C).
 */
class ThermalGovernor(
    context: Context,
    private val sampleIntervalMs: Long = 3_000L
) {
    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val maxCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private var lastSampleElapsedMs = 0L
    private var lastAppliedThreads = -1
    private var currentProfile = buildProfile(tempC = 0f, thermalStatus = 0)

    fun current(nowElapsedMs: Long = SystemClock.elapsedRealtime()): ThermalProfile {
        if (lastSampleElapsedMs == 0L || (nowElapsedMs - lastSampleElapsedMs) >= sampleIntervalMs) {
            lastSampleElapsedMs = nowElapsedMs
            val tempC = readBatteryTempC()
            val thermalStatus = readThermalStatus()
            val next = buildProfile(tempC, thermalStatus)

            if (next.openCvThreads != lastAppliedThreads) {
                try {
                    Core.setNumThreads(next.openCvThreads)
                    lastAppliedThreads = next.openCvThreads
                    Log.i(
                        "ThermalGov",
                        "Mode=${next.label} | temp=${"%.1f".format(tempC)}C | threads=${next.openCvThreads} | interval=${next.minFrameIntervalMs}ms | embedEvery=${next.embedIntervalFrames}"
                    )
                } catch (e: Exception) {
                    Log.w("ThermalGov", "Could not update OpenCV thread count", e)
                }
            }
            currentProfile = next
        }
        return currentProfile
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

    private fun buildProfile(tempC: Float, thermalStatus: Int): ThermalProfile {
        val isHot = tempC >= 41.0f ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)
        val isWarm = !isHot && (
            tempC >= 38.5f ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalStatus >= PowerManager.THERMAL_STATUS_LIGHT)
            )

        return when {
            isHot -> ThermalProfile(
                label = "HOT",
                batteryTempC = tempC,
                minFrameIntervalMs = 100L, // Trần ~10 FPS để hạ nhiệt trước khi chạm 43.5°C
                embedIntervalFrames = 15,
                openCvThreads = minOf(2, maxCores)
            )
            isWarm -> ThermalProfile(
                label = "WARM",
                batteryTempC = tempC,
                minFrameIntervalMs = 85L, // Trần ~11.8 FPS, giảm tải CPU trung bình
                embedIntervalFrames = 10,
                openCvThreads = minOf(3, maxCores)
            )
            else -> ThermalProfile(
                label = "COOL",
                batteryTempC = tempC,
                minFrameIntervalMs = 66L, // Trần ~15 FPS, tạo khoảng nghỉ CPU giữa các frame
                embedIntervalFrames = 6,
                openCvThreads = minOf(4, maxCores)
            )
        }
    }
}
