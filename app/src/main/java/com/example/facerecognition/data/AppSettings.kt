package com.example.facerecognition.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.example.facerecognition.ai.MatchConfig
import com.example.facerecognition.ai.MatchQualityGate

/**
 * Độ phân giải nguồn ảnh đầu vào dùng chung cho cả OPPO (CameraX) và XVN (Cam PC / Video):
 * - SD_480P (640x480): mượt nhất, FPS cao nhất.
 * - HD_720P (1280x720): cân bằng tầm xa và FPS (Digital ROI Crop sắc nét).
 * - FHD_1080P (1920x1080): Full HD, tầm xa & độ nét tối đa cho Digital ROI Crop và Zoom 2x-3x.
 */
enum class CaptureResolutionMode(
    val shortLabel: String,
    val targetWidth: Int,
    val targetHeight: Int,
    val videoMaxSide: Int,
    val roiBadgeLabel: String?,
) {
    SD_480P("480p", 640, 480, 480, null),
    HD_720P("HD 720p", 1280, 720, 720, "HD 720p ROI"),
    FHD_1080P("Full HD", 1920, 1080, 1080, "FHD 1080p ROI");

    companion object {
        fun fromStoredName(raw: String?, legacyHdFlag: Boolean): CaptureResolutionMode {
            if (!raw.isNullOrBlank()) {
                entries.firstOrNull { it.name == raw }?.let { return it }
            }
            return if (legacyHdFlag) HD_720P else SD_480P
        }
    }
}

/**
 * Cấu hình nhận diện lưu bền vững bằng SharedPreferences.
 * Cho phép tinh chỉnh trực tiếp ngưỡng T/M, khoảng cách tối thiểu, độ phân giải 480p/720p/Full HD 1080p,
 * chế độ YuNet 320/480px theo nhiệt, High-Res ROI, SFace FP32/INT8, Liveness, GPU và âm thanh/rung.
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
    val highResRoiEnabled: Boolean = true,
    val autoAdaptiveDistance: Boolean = true,
    val captureResolution: CaptureResolutionMode = CaptureResolutionMode.HD_720P,
    val feedbackEnabled: Boolean = true,
    val maxRecognizedFaces: Int = DEFAULT_MAX_FACES,
) {
    val hdCameraCapture: Boolean
        get() = captureResolution != CaptureResolutionMode.SD_480P

    val yunetMaxInputSide: Int
        get() = if (fastDetectMode) FAST_DETECT_SIDE else FAR_DETECT_SIDE

    /**
     * Điều chỉnh cạnh lớn đầu vào YuNet linh hoạt theo trạng thái nhiệt ThermalGovernor:
     * - Chế độ Mượt: luôn giữ 320px.
     * - Chế độ Tầm xa: COOL -> 480px (bắt mặt nhỏ 20-32px), WARM -> 384px, HOT -> 320px.
     */
    fun effectiveYunetInputSide(thermalLabel: String): Int {
        if (fastDetectMode) return FAST_DETECT_SIDE
        return when (thermalLabel) {
            "HOT" -> FAST_DETECT_SIDE
            "WARM" -> WARM_DETECT_SIDE
            else -> FAR_DETECT_SIDE
        }
    }

    fun toMatchConfig(): MatchConfig = MatchConfig(
        thresholdT = thresholdT,
        marginM = marginM,
        useMargin = marginM > 0f,
    )

    companion object {
        const val DEFAULT_THRESHOLD_T = 0.60f
        const val DEFAULT_MARGIN_M = 0.05f
        const val DEFAULT_MIN_FACE_WIDTH_PX = MatchQualityGate.DEFAULT_MIN_FACE_WIDTH_PX
        const val MIN_FACE_WIDTH_LIMIT_PX = 20f
        const val MAX_FACE_WIDTH_LIMIT_PX = 140f
        const val DEFAULT_MAX_FACES = 3
        const val MAX_RECOGNIZED_FACES_LIMIT = 5
        const val FAST_DETECT_SIDE = 320
        const val WARM_DETECT_SIDE = 384
        const val FAR_DETECT_SIDE = 480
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
    private const val KEY_HIGH_RES_ROI = "high_res_roi_enabled"
    private const val KEY_AUTO_ADAPTIVE_DISTANCE = "auto_adaptive_distance"
    private const val KEY_HD_CAMERA_CAPTURE = "hd_camera_capture"
    private const val KEY_CAPTURE_RESOLUTION = "capture_resolution_mode"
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
                minFaceWidthPx = s.minFaceWidthPx.coerceIn(
                    AppSettings.MIN_FACE_WIDTH_LIMIT_PX,
                    AppSettings.MAX_FACE_WIDTH_LIMIT_PX,
                ),
                maxRecognizedFaces = s.maxRecognizedFaces.coerceIn(1, AppSettings.MAX_RECOGNIZED_FACES_LIMIT),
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
        val resMode = CaptureResolutionMode.fromStoredName(
            raw = prefs.getString(KEY_CAPTURE_RESOLUTION, CaptureResolutionMode.HD_720P.name),
            legacyHdFlag = true,
        )
        // Luôn dùng bộ thông số tự động tối ưu theo khoảng cách/zoom,
        // chỉ lưu bền vững các công tắc 1 chạm trực tiếp trên màn hình (Liveness, CPU/GPU, INT8/FP32, Auto Zoom, 480p/720p/1080p).
        return AppSettings(
            livenessEnabled = prefs.getBoolean(KEY_LIVENESS, true),
            useGpuBackend = prefs.getBoolean(KEY_USE_GPU, false),
            useInt8SFace = prefs.getBoolean(KEY_USE_INT8, false),
            autoAdaptiveDistance = prefs.getBoolean(KEY_AUTO_ADAPTIVE_DISTANCE, true),
            captureResolution = resMode,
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
            putBoolean(KEY_HIGH_RES_ROI, settings.highResRoiEnabled)
            putBoolean(KEY_AUTO_ADAPTIVE_DISTANCE, settings.autoAdaptiveDistance)
            putBoolean(KEY_HD_CAMERA_CAPTURE, settings.hdCameraCapture)
            putString(KEY_CAPTURE_RESOLUTION, settings.captureResolution.name)
            putBoolean(KEY_FEEDBACK, settings.feedbackEnabled)
            putInt(KEY_MAX_FACES, settings.maxRecognizedFaces)
        }
    }
}
