package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.KeyboardHapticBinding
import io.mo.xatype.util.XposedUtils

/** Native feedback for clipboard word selection. */
object KeyboardHapticsHook {
    internal fun keyPressFeedback(module: XposedInterface, service: InputMethodService): () -> Unit {
        val play = runCatching { KeyboardHapticBinding(Class.forName("com.mi.ime.MiInputMethodService", false, service.classLoader)).keyPressFeedback(service) }.getOrElse {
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

}
