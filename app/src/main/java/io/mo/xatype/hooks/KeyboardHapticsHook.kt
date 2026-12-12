package io.mo.xatype.hooks

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.util.AttributeSet
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardHapticBinding
import io.mo.xatype.compat.NativeVibrationSlider
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardHaptics
import io.mo.xatype.util.XposedUtils
import java.util.concurrent.atomic.AtomicBoolean

/** Extend the native intensity range or replace the host's key-press tick. */
object KeyboardHapticsHook {
    @Volatile private var hostBinding: KeyboardHapticBinding? = null

    internal fun keyPressFeedback(module: XposedInterface, service: InputMethodService): () -> Unit {
        val play = runCatching { hostBinding?.keyPressFeedback(service) }.getOrElse {
            XposedUtils.logError(module, "Unable to bind clipboard keyboard feedback", it)
            null
        } ?: return {}
        var available = true
        return {
            if (available) {
                runCatching(play).onFailure {
                    available = false
                    XposedUtils.logError(module, "Unable to play clipboard keyboard feedback", it)
                }
            }
        }
    }

    fun install(module: XposedInterface, loader: ClassLoader) {
        val binding = KeyboardHapticBinding(Class.forName("com.mi.ime.MiInputMethodService", false, loader))
        hostBinding = binding
        val enabledReader = HostSymbols.method(HostSymbols.KEYBOARD_HAPTIC_ENABLED)
        val firstKeyLogged = AtomicBoolean()
        val oneShotResultLogged = AtomicBoolean()
        val playbackFailureLogged = AtomicBoolean()
        var failureLogged = false
        fun sync(context: Context) {
            runCatching { ConfigManager.syncFromProvider(context) }.onFailure { failure ->
                if (!failureLogged) {
                    failureLogged = true
                    XposedUtils.logError(module, "Unable to sync native vibration limit", failure)
                }
            }
        }

        module.hook(binding.dispatch).intercept { chain ->
            val context = runCatching { binding.context(checkNotNull(chain.thisObject)) }.getOrElse {
                if (!failureLogged) {
                    failureLogged = true
                    XposedUtils.logError(module, "Native vibration context unavailable", it)
                }
                return@intercept chain.proceed()
            }
            sync(context)
            if (chain.getArg(0) !== binding.keyPressEvent) return@intercept chain.proceed()
            val mode = ConfigManager.keyboardHapticsMode()
            val verbose = ConfigManager.isVerboseLogEnabled()
            if (verbose && firstKeyLogged.compareAndSet(false, true)) {
                XposedUtils.logDebug(module, "[Haptics] Key press reached dispatcher: mode=$mode")
            }
            if (mode == KeyboardHaptics.Mode.ONE_SHOT) {
                val amplitude = ConfigManager.getHapticAmplitude()
                val duration = ConfigManager.getHapticDuration()
                var enabled: Boolean? = null
                val replaced = runCatching {
                    enabled = enabledReader?.invoke(null, KeyboardHaptics.ENABLED_KEY, true) as? Boolean
                    enabled == true && KeyboardHaptics.playOneShot(context, amplitude, duration)
                }.getOrElse {
                    if (playbackFailureLogged.compareAndSet(false, true)) {
                        XposedUtils.logError(module, "Custom keyboard vibration unavailable", it)
                    }
                    false
                }
                if (verbose && oneShotResultLogged.compareAndSet(false, true)) {
                    val result = when {
                        !replaced -> "native fallback"
                        amplitude == 0 -> "muted"
                        else -> "submitted"
                    }
                    XposedUtils.logDebug(module, "[Haptics] One-shot: nativeEnabled=$enabled " +
                        "amplitude=$amplitude durationMs=$duration result=$result")
                }
                if (replaced) return@intercept null
            }
            chain.proceed()
        }
        module.deoptimize(binding.dispatch)

        val reader = checkNotNull(HostSymbols.method(HostSymbols.KEYBOARD_HAPTIC_INTENSITY))
        val preference = Class.forName("androidx.preference.SeekBarPreference", false, loader)
        val constructor = preference.getDeclaredConstructor(Context::class.java, AttributeSet::class.java)
        // Cap old saved values outside scheme one so they cannot affect native playback.
        module.hook(reader).intercept { chain ->
            val native = chain.proceed() as Int
            if (chain.getArg(1) != KeyboardHaptics.INTENSITY_KEY) native
            else KeyboardHaptics.intensity(native, ConfigManager.isNativeVibrationLimitEnabled())
        }
        module.deoptimize(reader)

        // Extend before Preference restores its saved value, avoiding the native 100-value clamp.
        module.hook(constructor).intercept { chain ->
            val result = chain.proceed()
            runCatching {
                val slider = checkNotNull(chain.thisObject)
                if (NativeVibrationSlider.isIntensity(slider)) {
                    sync(chain.getArg(0) as Context)
                    if (ConfigManager.isNativeVibrationLimitEnabled()) {
                        NativeVibrationSlider.extend(slider)
                        XposedUtils.logDebug(module) { "[Haptics] Native vibration slider expanded to ${KeyboardHaptics.EXTENDED_MAX}" }
                    }
                }
            }.onFailure {
                HostSymbols.markUnavailable(HostSymbols.KEYBOARD_HAPTICS, it)
                XposedUtils.logError(module, "Native vibration slider range unavailable", it)
            }
            result
        }
        XposedUtils.log(module, "Native vibration slider limit installed (100 -> ${KeyboardHaptics.EXTENDED_MAX})")
    }
}
