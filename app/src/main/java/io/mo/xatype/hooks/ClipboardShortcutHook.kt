package io.mo.xatype.hooks

import io.mo.xatype.compat.imeMethod

import android.annotation.SuppressLint
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils

internal object ClipboardShortcutHook {
    private const val POPUP_CLASS = "com.miui.inputmethod.InputMethodClipboardPhrasePopupView"
    private const val PHRASE_PACKAGE = "com.miui.phrase"
    private class PhraseRequest(var popup: PopupWindow? = null)

    private val phraseRequest = ThreadLocal<PhraseRequest>()
    private var open: ((InputMethodService, Boolean) -> Unit)? = null

    fun install(module: XposedInterface, loader: ClassLoader) {
        val serviceClass = loader.loadClass("com.mi.ime.MiInputMethodService")
        val toggle = serviceClass.imeMethod("toggleSystemClipboardForCurrentKeyboard")
        val show = PopupWindow::class.java.getMethod(
            "showAtLocation", View::class.java, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        module.hook(show).intercept { chain ->
            val result = chain.proceed()
            phraseRequest.get()?.let { request ->
                val popup = chain.thisObject as? PopupWindow
                if (popup?.javaClass?.name == POPUP_CLASS) request.popup = popup
            }
            result
        }
        open = { service, phrases ->
            if (!phrases) {
                toggle.invoke(service)
            } else {
                // The native opener builds and shows the popup before returning. Scope the
                // selection to this call so opening it from the toolbar still shows clipboard.
                val request = PhraseRequest()
                phraseRequest.set(request)
                try {
                    toggle.invoke(service)
                } finally {
                    phraseRequest.remove()
                }
                request.popup?.takeIf { it.isShowing }?.let(::selectPhrases)
            }
        }
        HookLifetime.onMainCleanup { open = null }
    }

    fun perform(module: XposedInterface, service: InputMethodService, action: String): Boolean {
        if (action != KeyboardShortcuts.CLIPBOARD && action != KeyboardShortcuts.PHRASES) return false
        val editor = service.currentInputEditorInfo ?: return true
        Handler(Looper.getMainLooper()).post {
            if (HookLifetime.retired || !ConfigManager.isKeyboardShortcutsEnabled() ||
                !service.isInputViewShown || service.currentInputEditorInfo !== editor) return@post
            runCatching {
                checkNotNull(open)(service, action == KeyboardShortcuts.PHRASES)
            }.onFailure { failure ->
                XposedUtils.logError(module, "Could not open shortcut panel: $action", failure)
                Toast.makeText(service, "暂时无法打开$action", Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }

    @SuppressLint("DiscouragedApi") // View IDs belong to the installed system plugin.
    private fun selectPhrases(popup: PopupWindow) {
        val root = checkNotNull(popup.contentView)
        val navigatorId = root.resources.getIdentifier("clipboard_top_navigator", "id", PHRASE_PACKAGE)
        val navigator = root.findViewById<View>(navigatorId)
        val tab = if (navigator != null) {
            // Click the native second tab so its selection listener also swaps the list.
            val items = navigator.javaClass.getMethod("getItemContainer").invoke(navigator) as? ViewGroup
            items?.getChildAt(1)
        } else {
            val phrasesId = root.resources.getIdentifier("phrase_text", "id", PHRASE_PACKAGE)
            root.findViewById<View>(phrasesId)
        }
        check(tab?.callOnClick() == true) { "Phrases tab unavailable" }
    }
}
