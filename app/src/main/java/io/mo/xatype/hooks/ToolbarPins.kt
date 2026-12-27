package io.mo.xatype.hooks

import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.view.HapticFeedbackConstants
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostCoroutines
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Modifier

/** Private toolbar items. Leave the host enum constants and native dispatcher entries intact. */
internal class ToolbarPins private constructor(val hand: Any, val edit: Any, private val write: Any,
                                            val onInputView: (InputMethodService) -> Unit) {
    fun available() = listOfNotNull(
        hand.takeIf { OneHandHook.service() != null },
        edit.takeIf { ConfigManager.isTextEditPanelEnabled() },
        write.takeIf { handwritingAvailable() }
    )

    companion object {
        private const val HAND = "xatype_one_hand"
        private const val WRITE = "xatype_handwriting"
        private const val EDIT = "xatype_text_edit"

        private const val WRITE_REMOVED = "xatype_handwriting_removed"

        private fun handwritingAvailable() =
            ConfigManager.isToolbarHandwritingEnabled() && KeyboardShortcutsHook.hasHandwriting()

        fun install(module: XposedInterface, loader: ClassLoader, layout: Any, clipboard: Any,
                    handLabel: Int, editLabel: Int, writeLabel: Int): ToolbarPins {
            val methods = HostSymbols.methods(HostSymbols.TOOLBAR_PINS)
            val (read, publish, action, dispatch) = methods
            val state = checkNotNull(HostSymbols.field(HostSymbols.TOOLBAR_PIN_STATE))
            val prefs = read.declaringClass.declaredFields.single {
                Modifier.isStatic(it.modifiers) && it.type == SharedPreferences::class.java
            }.apply { isAccessible = true }
            val getValue = state.type.getMethod("getValue")
            val type = action.declaringClass.asSubclass(Enum::class.java)
            val fields = type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
                .associateBy { it.apply { isAccessible = true }.name }
            val id = fields.getValue("a")
            check(id.get(layout) == "keyboard_layout" && id.get(clipboard) == "clipboard")
            val init = module.getInvoker(Enum::class.java.getDeclaredConstructor(String::class.java, Int::class.javaPrimitiveType))
            fun item(template: Any, key: String, index: Int, title: Int): Any {
                val result = init.newInstanceSpecial(type, key.uppercase(), checkNotNull(type.enumConstants).size + index)
                fields.values.forEach { it.set(result, it.get(template)) }
                id.set(result, key)
                fields.getValue("c").setInt(result, title)
                fields.getValue("e").setInt(result, title)
                return result
            }
            val hand = item(layout, HAND, 0, handLabel)
            val edit = item(clipboard, EDIT, 1, editLabel)
            val write = item(layout, WRITE, 2, writeLabel)
            fun bindIcon(service: InputMethodService, target: Any, name: String) {
                val drawable = service.resources.getIdentifier(name, "drawable", service.packageName)
                if (drawable != 0) {
                    fields.getValue("b").setInt(target, drawable)
                    fields.getValue("d").set(target, drawable)
                }
            }
            val unit = if (dispatch.parameterCount == 3) HostCoroutines(loader).unit else null
            // Identity-only tokens travel through the same callback as native toolbar clicks.
            val allocate = module.getInvoker(Any::class.java.getDeclaredConstructor())
            val tokenType = checkNotNull(action.invoke(clipboard)).javaClass
            val handToken = allocate.newInstanceSpecial(tokenType)
            val editToken = allocate.newInstanceSpecial(tokenType)
            val writeToken = allocate.newInstanceSpecial(tokenType)
            module.hook(dispatch).intercept { chain ->
                val token = chain.getArg(1)
                if (token !== handToken && token !== editToken && token !== writeToken) return@intercept chain.proceed()
                val ime = chain.getArg(0) as InputMethodService
                ime.window?.window?.decorView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (token === handToken) OneHandHook.perform(ime, OneHandPolicy.MENU_ACTION)
                else if (token === writeToken) KeyboardShortcutsHook.toggleHandwriting(ime)
                else TextEditHook.open(module, ime)
                unit
            }
            module.hook(action).intercept { chain ->
                when {
                    chain.thisObject === hand -> handToken
                    chain.thisObject === write -> writeToken
                    chain.thisObject === edit -> editToken
                    else -> chain.proceed()
                }
            }
            methods.forEach { module.deoptimize(it) }

            // The native reader drops unknown IDs. Merge only our IDs into its filtered
            // result, without rewriting preferences or reviving unavailable native items.
            fun restore() {
                val settings = prefs.get(null) as? SharedPreferences
                val raw = settings?.getString("toolbar_pinned_tools", null).orEmpty()
                val showWrite = handwritingAvailable()
                if (!showWrite && HAND !in raw && EDIT !in raw && WRITE !in raw) return
                val flow = checkNotNull(state.get(null))
                val current = (getValue.invoke(flow) as List<*>).filterNotNull()
                val native = current.filterNot { id.get(it) == HAND || id.get(it) == EDIT || id.get(it) == WRITE }
                val extras = buildMap {
                    put(HAND, hand)
                    if (ConfigManager.isTextEditPanelEnabled()) put(EDIT, edit)
                    if (showWrite) put(WRITE, write)
                }
                val defaultPin = write.takeIf { showWrite && settings?.getBoolean(WRITE_REMOVED, false) != true }
                val merged = ToolbarPinOrder.restore(raw, native, extras, defaultPin) { id.get(it) as String }
                if (merged != current) publish.invoke(flow, null, merged)
            }
            module.hook(read).intercept { chain ->
                val result = chain.proceed()
                runCatching { restore() }.onFailure { XposedUtils.logError(module, "Toolbar pin restore failed", it) }
                result
            }
            // Older versions never saved the shortcut. Distinguish that default from explicit removal.
            read.declaringClass.declaredMethods.singleOrNull {
                Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE &&
                    it.parameterTypes.contentEquals(arrayOf(List::class.java))
            }?.let { save ->
                module.hook(save).intercept { chain ->
                    if (!handwritingAvailable()) return@intercept chain.proceed()
                    val removed = (chain.getArg(0) as List<*>).none { it === write }
                    val result = chain.proceed()
                    runCatching {
                        (prefs.get(null) as? SharedPreferences)?.edit()?.putBoolean(WRITE_REMOVED, removed)?.apply()
                        restore()
                    }.onFailure { XposedUtils.logError(module, "Toolbar refresh failed", it) }
                    result
                }
                module.deoptimize(save)
            }
            val pins = ToolbarPins(hand, edit, write) { service ->
                runCatching {
                    bindIcon(service, write, "ic_mode_handwriting")
                    bindIcon(service, hand, "ic_layout_adjust_move")
                    bindIcon(service, edit, "ic_memory_edit")
                    restore()
                }.onFailure { XposedUtils.logError(module, "Toolbar initialization failed", it) }
            }
            runCatching { restore() }.onFailure { XposedUtils.logError(module, "Toolbar pin restore failed", it) }
            return pins
        }
    }
}
