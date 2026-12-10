package io.mo.xatype.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Native percentage values pass through unchanged, including zero (silent). */
object KeyboardHaptics {
    const val ENABLED_KEY = "vibration_enabled"
    const val INTENSITY_KEY = "vibration_intensity"
    const val SLIDER_KEY = "kf_vibration_intensity"
    const val NATIVE_MAX = 100
    const val EXTENDED_MAX = 200
    const val DEFAULT_AMPLITUDE = 255
    const val DEFAULT_DURATION_MS = 22
    val AMPLITUDE_RANGE = 0..255
    val DURATION_RANGE_MS = 5..60

    enum class Mode(val title: String) {
        OFF("关闭"),
        NATIVE_200("方案1"),
        ONE_SHOT("方案2");

        companion object {
            fun resolve(value: String?, legacyNativeLimit: Boolean): Mode =
                entries.firstOrNull { it.name == value } ?: if (legacyNativeLimit) NATIVE_200 else OFF
        }
    }

    fun intensity(value: Int, enabled: Boolean) = value.coerceIn(0, if (enabled) EXTENDED_MAX else NATIVE_MAX)

    /** Returns true when the requested tick was sent or intentionally silenced. */
    @Suppress("DEPRECATION")
    fun playOneShot(context: Context, amplitude: Int, durationMs: Int): Boolean {
        val strength = amplitude.coerceIn(AMPLITUDE_RANGE)
        if (strength == 0) return true
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        } ?: return false
        if (!vibrator.hasVibrator()) return false
        val effect = VibrationEffect.createOneShot(durationMs.coerceIn(DURATION_RANGE_MS).toLong(), strength)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            vibrator.vibrate(effect, attributes)
        }
        return true
    }
}
