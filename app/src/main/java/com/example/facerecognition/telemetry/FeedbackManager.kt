package com.example.facerecognition.telemetry

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Phản hồi âm thanh (ToneGenerator) và rung nhẹ (Haptic) khi điểm danh thành công
 * hoặc phát hiện giả mạo. An toàn trên cả thiết bị không có bộ rung như board HDMI XVN.
 */
class FeedbackManager(context: Context) {
    private val appContext = context.applicationContext
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    private val toneGenerator: ToneGenerator? = runCatching {
        ToneGenerator(AudioManager.STREAM_NOTIFICATION, 65)
    }.getOrNull()

    fun playMatchSuccess() {
        runCatching {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_ACK, 120)
        }
        vibrateOneShot(45L)
    }

    fun playSpoofAlert() {
        runCatching {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_NACK, 180)
        }
        vibrateDoublePulse()
    }

    private fun vibrateOneShot(durationMs: Long) {
        val vib = vibrator ?: return
        runCatching {
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(durationMs)
            }
        }
    }

    private fun vibrateDoublePulse() {
        val vib = vibrator ?: return
        runCatching {
            if (!vib.hasVibrator()) return
            val timings = longArrayOf(0L, 65L, 70L, 95L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(timings, -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(timings, -1)
            }
        }
    }

    fun release() {
        runCatching { toneGenerator?.release() }
    }
}
