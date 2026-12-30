package com.example.facerecognition

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Cấu hình nhận diện lưu bền vững bằng SharedPreferences.
 * Cho phép tinh chỉnh trực tiếp ngưỡng T/M, khoảng cách tối thiểu, Liveness, GPU và số mặt nhận diện
 * ngay trên giao diện app mà không cần build lại.
 */
data class AppSettings(
    val thresholdT: Float = DEFAULT_THRESHOLD_T,
    val marginM: Float = DEFAULT_MARGIN_M,
    val minFaceWidthPx: Float = DEFAULT_MIN_FACE_WIDTH_PX,
    val livenessEnabled: Boolean = true,
    val useGpuBackend: Boolean = false,
    val maxRecognizedFaces: Int = DEFAULT_MAX_FACES,
) {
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
    }
}

object AppSettingsStore {
    private const val PREFS_NAME = "face_recognition_settings"
    private const val KEY_THRESHOLD_T = "threshold_t"
    private const val KEY_MARGIN_M = "margin_m"
    private const val KEY_MIN_FACE_WIDTH = "min_face_width_px"
    private const val KEY_LIVENESS = "liveness_enabled"
    private const val KEY_USE_GPU = "use_gpu_backend"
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
            useGpuBackend = prefs.getBoolean(KEY_USE_GPU, false),
            maxRecognizedFaces = prefs.getInt(KEY_MAX_FACES, AppSettings.DEFAULT_MAX_FACES).coerceIn(1, 3),
        )
    }

    private fun saveToPrefs(appContext: Context, settings: AppSettings) {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_THRESHOLD_T, settings.thresholdT)
            .putFloat(KEY_MARGIN_M, settings.marginM)
            .putFloat(KEY_MIN_FACE_WIDTH, settings.minFaceWidthPx)
            .putBoolean(KEY_LIVENESS, settings.livenessEnabled)
            .putBoolean(KEY_USE_GPU, settings.useGpuBackend)
            .putInt(KEY_MAX_FACES, settings.maxRecognizedFaces)
            .apply()
    }
}

@Composable
fun SettingsDialog(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0F172A),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            shadowElevation = 20.dp,
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Cài đặt nhận diện",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Áp dụng ngay lập tức & tự lưu vào máy",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                        )
                    }
                    TextButton(onClick = onReset) {
                        Text("Mặc định", color = Color(0xFF38BDF8), fontSize = 12.5.sp)
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Color.White.copy(alpha = 0.10f),
                )

                // Ngưỡng cosine T
                SettingSliderRow(
                    title = "Ngưỡng tương đồng (T)",
                    valueLabel = String.format(Locale.US, "%.2f", settings.thresholdT),
                    hint = "T cao hơn -> ít nhận nhầm người lạ (FAR giảm), nhưng khó khớp ở góc nghiêng.",
                    value = settings.thresholdT,
                    valueRange = 0.45f..0.80f,
                    onValueChange = { raw ->
                        val snapped = (raw * 100f).roundToInt() / 100f
                        onUpdate { it.copy(thresholdT = snapped) }
                    },
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Margin M
                SettingSliderRow(
                    title = "Khoảng cách top1 - top2 (M)",
                    valueLabel = String.format(Locale.US, "%.2f", settings.marginM),
                    hint = "Chỉ áp dụng khi danh bạ >= 2 người để tránh nhầm 2 người giống nhau.",
                    value = settings.marginM,
                    valueRange = 0.00f..0.15f,
                    onValueChange = { raw ->
                        val snapped = (raw * 100f).roundToInt() / 100f
                        onUpdate { it.copy(marginM = snapped) }
                    },
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Khoảng cách tối thiểu (minFaceWidthPx)
                SettingSliderRow(
                    title = "Bề rộng mặt tối thiểu",
                    valueLabel = "${settings.minFaceWidthPx.roundToInt()} px",
                    hint = "Nhỏ hơn -> nhận diện xa hơn; lớn hơn -> chặn mặt mờ/xa tốt hơn.",
                    value = settings.minFaceWidthPx,
                    valueRange = 30f..140f,
                    onValueChange = { raw ->
                        val snapped = (raw / 2f).roundToInt() * 2f
                        onUpdate { it.copy(minFaceWidthPx = snapped) }
                    },
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Số khuôn mặt nhận diện đồng thời (1..3)
                Text(
                    text = "Số khuôn mặt nhận diện đồng thời",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(1, 2, 3).forEach { count ->
                        val selected = settings.maxRecognizedFaces == count
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) Color(0xFF2563EB).copy(alpha = 0.28f) else Color(0xFF1E293B),
                            border = BorderStroke(
                                1.dp,
                                if (selected) Color(0xFF38BDF8) else Color.White.copy(alpha = 0.10f),
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onUpdate { it.copy(maxRecognizedFaces = count) } },
                        ) {
                            Text(
                                text = "$count mặt",
                                color = if (selected) Color(0xFFE0F2FE) else Color(0xFFCBD5E1),
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier
                                    .padding(vertical = 9.dp)
                                    .fillMaxWidth(),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
                Spacer(modifier = Modifier.height(10.dp))

                // Bật / Tắt Anti-Spoofing
                SettingSwitchRow(
                    title = "Chống giả mạo (MiniFASNetV2+V1SE)",
                    subtitle = "Chặn ảnh in / màn hình (nên tắt trên webcam máy ảo hoặc Cam PC).",
                    checked = settings.livenessEnabled,
                    onCheckedChange = { enabled -> onUpdate { it.copy(livenessEnabled = enabled) } },
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Bật / Tắt GPU NNAPI
                SettingSwitchRow(
                    title = "Ưu tiên GPU / NNAPI (FP16) cho SFace",
                    subtitle = "Mặc định tắt (ORT-XNNPACK CPU ổn định & nhanh nhất trên MT6765G).",
                    checked = settings.useGpuBackend,
                    onCheckedChange = { enabled -> onUpdate { it.copy(useGpuBackend = enabled) } },
                )

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2563EB),
                        contentColor = Color.White,
                    ),
                ) {
                    Text("Đóng", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SettingSliderRow(
    title: String,
    valueLabel: String,
    hint: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF1E293B),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.45f)),
            ) {
                Text(
                    text = valueLabel,
                    color = Color(0xFF7DD3FC),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF38BDF8),
                activeTrackColor = Color(0xFF2563EB),
                inactiveTrackColor = Color(0xFF334155),
            ),
        )
        Text(
            text = hint,
            color = Color(0xFF94A3B8),
            fontSize = 11.sp,
            lineHeight = 14.sp,
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                color = Color(0xFF94A3B8),
                fontSize = 11.sp,
                lineHeight = 14.sp,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Color(0xFF10B981),
                uncheckedThumbColor = Color(0xFFCBD5E1),
                uncheckedTrackColor = Color(0xFF334155),
            ),
        )
    }
}
