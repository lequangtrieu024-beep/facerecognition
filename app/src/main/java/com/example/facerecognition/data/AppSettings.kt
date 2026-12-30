package com.example.facerecognition.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.example.facerecognition.ai.MatchConfig
import com.example.facerecognition.ai.MatchQualityGate

/**
 * Cấu hình nhận diện lưu bền vững bằng SharedPreferences.
 * Cho phép tinh chỉnh trực tiếp ngưỡng T/M, khoảng cách tối thiểu, chế độ YuNet 320/416px,
 * SFace FP32/INT8, Liveness thụ động/chủ động, GPU và phản hồi âm thanh/rung ngay trên app.
 */
data class AppSettings(
    val thresholdT: Float = DEFAULT_THRESHOLD_T,
    val marginM: Float = DEFAULT_MARGIN_M,
    val minFaceWidthPx: Float = DEFAULT_MIN_FACE_WIDTH_PX,
    val livenessEnabled: Boolean = true,
    val activeLivenessEnabled: Boolean = false,
    val useGpuBackend: Boolean = false,
    val useInt8SFace: Boolean = false,
    val fastDetectMode: Boolean = false,
    val feedbackEnabled: Boolean = true,
    val maxRecognizedFaces: Int = DEFAULT_MAX_FACES,
) {
    val yunetMaxInputSide: Int
        get() = if (fastDetectMode) FAST_DETECT_SIDE else FAR_DETECT_SIDE

    fun toMatchConfig(): MatchConfig = MatchConfig(
        thresholdT = thresholdT,
        marginM = marginM,
        useMargin = marginM > 0f,
    )

    companion object {
        const val DEFAULT_THRESHOLD_T = 0.60f
        const val DEFAULT_MARGIN_M = 0.05f
        const val DEFAULT_MIN_FACE_WIDTH_PX = MatchQualityGate.DEFAULT_MIN_FACE_WIDTH_PX
        const val DEFAULT_MAX_FACES = 3
        const val FAST_DETECT_SIDE = 320
        const val FAR_DETECT_SIDE = 416
    }
}

object AppSettingsStore {
    private const val PREFS_NAME = "face_recognition_settings"
    private const val KEY_THRESHOLD_T = "threshold_t"
    private const val KEY_MARGIN_M = "margin_m"
    private const val KEY_MIN_FACE_WIDTH = "min_face_width_px"
    private const val KEY_LIVENESS = "liveness_enabled"
    private const val KEY_ACTIVE_LIVENESS = "active_liveness_enabled"
    private const val KEY_USE_GPU = "use_gpu_backend"
    private const val KEY_USE_INT8 = "use_int8_sface"
    private const val KEY_FAST_DETECT = "fast_detect_mode"
    private const val KEY_FEEDBACK = "feedback_enabled"
    private const val KEY_MAX_FACES = "max_recognized_faces"

    @Volatile
    private var stateFlow: MutableStateFlow<AppSettings>? = null

    fun observe(context: Context): StateFlow<AppSettings> {
        return getOrCreateFlow(context).asStateFlow()
    }

    fun update(context: Context, transform: (AppSettings) -> AppSettings) {
        val flow = getOrCreateFlow(context)
        val next = transform(flow.value).let { s ->
            s.copy(
                thresholdT = s.thresholdT.coerceIn(0.45f, 0.80f),
                marginM = s.marginM.coerceIn(0.00f, 0.15f),
                minFaceWidthPx = s.minFaceWidthPx.coerceIn(30f, 140f),
                maxRecognizedFaces = s.maxRecognizedFaces.coerceIn(1, 3),
            )
        }
        flow.value = next
        saveToPrefs(context.applicationContext, next)
    }

    fun resetDefaults(context: Context) {
        update(context) { AppSettings() }
    }

    private fun getOrCreateFlow(context: Context): MutableStateFlow<AppSettings> {
        return stateFlow ?: synchronized(this) {
            stateFlow ?: MutableStateFlow(loadFromPrefs(context.applicationContext)).also {
                stateFlow = it
            }
        }
    }

    private fun loadFromPrefs(appContext: Context): AppSettings {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppSettings(
            thresholdT = prefs.getFloat(KEY_THRESHOLD_T, AppSettings.DEFAULT_THRESHOLD_T).coerceIn(0.45f, 0.80f),
            marginM = prefs.getFloat(KEY_MARGIN_M, AppSettings.DEFAULT_MARGIN_M).coerceIn(0.00f, 0.15f),
            minFaceWidthPx = prefs.getFloat(KEY_MIN_FACE_WIDTH, AppSettings.DEFAULT_MIN_FACE_WIDTH_PX).coerceIn(30f, 140f),
            livenessEnabled = prefs.getBoolean(KEY_LIVENESS, true),
            activeLivenessEnabled = prefs.getBoolean(KEY_ACTIVE_LIVENESS, false),
            useGpuBackend = prefs.getBoolean(KEY_USE_GPU, false),
            useInt8SFace = prefs.getBoolean(KEY_USE_INT8, false),
            fastDetectMode = prefs.getBoolean(KEY_FAST_DETECT, false),
            feedbackEnabled = prefs.getBoolean(KEY_FEEDBACK, true),
            maxRecognizedFaces = prefs.getInt(KEY_MAX_FACES, AppSettings.DEFAULT_MAX_FACES).coerceIn(1, 3),
        )
    }

    private fun saveToPrefs(appContext: Context, settings: AppSettings) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putFloat(KEY_THRESHOLD_T, settings.thresholdT)
            putFloat(KEY_MARGIN_M, settings.marginM)
            putFloat(KEY_MIN_FACE_WIDTH, settings.minFaceWidthPx)
            putBoolean(KEY_LIVENESS, settings.livenessEnabled)
            putBoolean(KEY_ACTIVE_LIVENESS, settings.activeLivenessEnabled)
            putBoolean(KEY_USE_GPU, settings.useGpuBackend)
            putBoolean(KEY_USE_INT8, settings.useInt8SFace)
            putBoolean(KEY_FAST_DETECT, settings.fastDetectMode)
            putBoolean(KEY_FEEDBACK, settings.feedbackEnabled)
            putInt(KEY_MAX_FACES, settings.maxRecognizedFaces)
        }
    }
}
