package io.mo.xatype.hooks

import android.content.ContentProviderClient
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils

internal class ClipboardProviderWarmup private constructor(private val module: XposedInterface) {
    private val worker = HookLifetime.worker("xatype-clipboard-provider")
    @Volatile private var visibleService: InputMethodService? = null
    private var client: ContentProviderClient? = null

    private fun onVisibilityChanged(service: InputMethodService, visible: Boolean) {
        if (HookLifetime.retired || (visibleService === service) == visible) return
        visibleService = if (visible) service else null
        worker {
            val current = visibleService
            if (current == null) {
                closeClient()
            } else if (client == null) {
                val startedAt = SystemClock.uptimeMillis()
                try {
                    // The popup checks this provider before drawing. Acquire it ahead of time
                    // and let the host perform its normal consent check when tapped.
                    client = current.contentResolver.acquireUnstableContentProviderClient(PHRASE_AUTHORITY)
                    if (visibleService == null || HookLifetime.retired) closeClient()
                    XposedUtils.logDebug(module) {
                        "[Clipboard timing] providerWarmupMs=${SystemClock.uptimeMillis() - startedAt} ready=${client != null}"
                    }
                } catch (e: RuntimeException) {
                    XposedUtils.logDebug(module) { "[Clipboard timing] Provider warmup unavailable: $e" }
                }
            }
        }
    }

    private fun closeClient() {
        val acquired = client ?: return
        client = null
        acquired.close()
    }

    companion object {
        private const val PHRASE_AUTHORITY = "miui.phrase"
        private const val IME_SERVICE = "com.mi.ime.MiInputMethodService"

        fun install(module: XposedInterface, loader: ClassLoader) {
            val serviceClass = XposedUtils.findClass(IME_SERVICE, loader) ?: return
            val warmup = ClipboardProviderWarmup(module)
            // Register before the lazy worker starts so hot reload drains it before closing.
            HookLifetime.onWorkerCleanup(warmup::closeClient)
            listOf("onStartInputView", "onWindowHidden", "onDestroy").forEach { name ->
                val parameters = if (name == "onStartInputView") {
                    arrayOf(android.view.inputmethod.EditorInfo::class.java, Boolean::class.javaPrimitiveType!!)
                } else emptyArray()
                val method = serviceClass.getMethod(name, *parameters)
                module.hook(method).intercept { chain ->
                    val service = chain.thisObject as? InputMethodService
                    if (service != null && serviceClass.isInstance(service)) {
                        warmup.onVisibilityChanged(service, name == "onStartInputView")
                    }
                    chain.proceed()
                }
            }
        }
    }
}
