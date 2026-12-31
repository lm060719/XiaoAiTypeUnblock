package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import java.lang.ref.WeakReference

/** Hosts the [TextEditPanel] overlay on top of the IME input view. */
internal object TextEditHook {
    private var currentInputView = WeakReference<View>(null)
    private var openPanel: TextEditPanel? = null
    private var panelService = WeakReference<InputMethodService>(null)

    fun install(module: XposedInterface, loader: ClassLoader) {
        HookLifetime.onMainCleanup { close() }

        val serviceClass = loader.loadClass("com.mi.ime.MiInputMethodService")
        val selectionArgs = Array(6) { Int::class.javaPrimitiveType!! }
        val selectionMethod = runCatching {
            serviceClass.getMethod("onUpdateSelection", *selectionArgs)
        }.getOrNull()
        XposedUtils.findMethodExact(serviceClass, "onCreateInputView")?.let { method ->
            module.hook(method).intercept { chain ->
                val view = chain.proceed() as? View
                if (view != null) currentInputView = WeakReference(view)
                view
            }
        }
        XposedUtils.findMethodExact(
            InputMethodService::class.java,
            "onFinishInputView",
            Boolean::class.javaPrimitiveType!!
        )?.let { method ->
            module.hook(method).intercept { chain ->
                close()
                chain.proceed()
            }
        }
        XposedUtils.findMethodExact(InputMethodService::class.java, "hideWindow")?.let { method ->
            module.hook(method).intercept { chain ->
                close()
                chain.proceed()
            }
        }
        selectionMethod?.let { method ->
            module.hook(method).intercept { chain ->
                val result = chain.proceed()
                if (KeyboardPositionsHook.minimalDark && serviceClass.isInstance(chain.thisObject)) {
                    KeycapStyleHook.updateSearch?.invoke(chain.getArg(2) as Int, chain.getArg(3) as Int)
                }
                if (openPanel != null && chain.thisObject === panelService.get()) {
                    val start = chain.getArg(2) as Int
                    val end = chain.getArg(3) as Int
                    openPanel?.updateSelection(start >= 0 && end >= 0 && start != end)
                }
                result
            }
        }
    }

    /** Triggered by downward-swipe shortcuts when bound to [KeyboardShortcuts.TEXT_EDIT]. */
    fun perform(module: XposedInterface, service: InputMethodService, action: String): Boolean {
        if (action != KeyboardShortcuts.TEXT_EDIT) return false
        val editor = service.currentInputEditorInfo ?: return true
        Handler(Looper.getMainLooper()).post {
            if (HookLifetime.retired || !ConfigManager.isKeyboardShortcutsEnabled() ||
                !service.isInputViewShown || service.currentInputEditorInfo !== editor) return@post
            open(module, service)
        }
        return true
    }

    fun open(module: XposedInterface, service: InputMethodService) {
        Handler(Looper.getMainLooper()).post {
            if (HookLifetime.retired || !service.isInputViewShown) return@post
            runCatching {
                val host = resolveInputView(service)
                val parent = host?.parent as? FrameLayout
                if (host == null || parent == null || !host.isAttachedToWindow) {
                    Toast.makeText(service, "暂时无法打开文字编辑", Toast.LENGTH_SHORT).show()
                    return@runCatching
                }
                val editor = service.currentInputEditorInfo
                service.currentInputConnection?.finishComposingText()
                val feedback = KeyboardHapticsHook.keyPressFeedback(module, service)
                close()
                val panel = TextEditPanel(
                    host = host,
                    parent = parent,
                    connectionProvider = {
                        if (service.isInputViewShown && (editor == null || service.currentInputEditorInfo === editor)) {
                            service.currentInputConnection
                        } else null
                    },
                    keyPressFeedback = feedback,
                    contentTop = { KeyboardStyleHook.resolveKeyboardContentTop(service, host) }
                )
                openPanel = panel
                panelService = WeakReference(service)
                panel.onClose = {
                    if (openPanel === panel) {
                        openPanel = null
                        panelService.clear()
                    }
                }
                panel.show()
            }.onFailure { failure ->
                XposedUtils.logError(module, "[Text Edit] Could not open text edit panel", failure)
                Toast.makeText(service, "暂时无法打开文字编辑", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun close() {
        val panel = openPanel ?: return
        panel.close()
    }

    internal fun resolveInputView(service: InputMethodService): View? {
        val fromField = runCatching {
            XposedUtils.getObjectField(service, "currentImeRootView") as? View
        }.getOrNull()
        if (fromField != null && fromField.isAttachedToWindow && fromField.parent is FrameLayout) {
            return fromField
        }
        val cached = currentInputView.get()
        if (cached != null && cached.isAttachedToWindow && cached.parent is FrameLayout) {
            return cached
        }
        val inputArea = service.window?.window?.findViewById<FrameLayout>(android.R.id.inputArea)
        return inputArea?.takeIf { it.childCount > 0 }?.getChildAt(0)
    }
}
