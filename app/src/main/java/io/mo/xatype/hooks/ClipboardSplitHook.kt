package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal object ClipboardSplitHook {
    private const val POPUP_CLASS = "com.miui.inputmethod.InputMethodClipboardPhrasePopupView"
    private const val ADAPTER_CLASS = "com.miui.inputmethod.InputMethodClipboardAdapter"
    private const val MODEL_CLASS = "com.miui.inputmethod.ClipboardContentModel"
    private const val MANAGER_CLASS = "com.miui.inputmethod.MiuiClipboardManager"
    private val textEntryTypes = setOf(2, 3, 10) // Taobao codes, links, and plain text.
    private val adapterClasses = mutableSetOf<Class<*>>()
    private val splitCards = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private var openPanel: ClipboardSplitPanel? = null

    fun install(module: XposedInterface, loader: ClassLoader) {
        runCatching { ClipboardSearchInput.install(module, loader) }
            .onFailure { XposedUtils.logError(module, "[Clipboard] Native search unavailable", it) }
        HookLifetime.onMainCleanup {
            ClipboardSearchPanel.cleanup()
            openPanel?.close()
            openPanel = null
            splitCards.forEach {
                it.setOnLongClickListener(null)
                it.isLongClickable = false
            }
            splitCards.clear()
        }
        val show = PopupWindow::class.java.getMethod(
            "showAtLocation", View::class.java, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        module.hook(show).intercept { chain ->
            val popup = chain.thisObject as? PopupWindow
            if (popup?.javaClass?.name == POPUP_CLASS) {
                runCatching {
                    if (ConfigManager.isClipboardSearchEnabled() || ConfigManager.isClipboardSourceEnabled()) {
                        ClipboardSearchPanel.attach(module, popup)
                    }
                }.onFailure { XposedUtils.logError(module, "[Clipboard] Search unavailable", it) }
                runCatching { removeUnusedBottomMargin(popup) }
                    .onFailure { XposedUtils.logError(module, "[Clipboard] Bottom margin adjustment failed", it) }
                runCatching {
                    popup.javaClass.classLoader?.let { installAdapter(module, it) }
                }.onFailure { XposedUtils.logError(module, "[Clipboard Split] Adapter unavailable", it) }
            }
            val result = chain.proceed()
            if (popup?.javaClass?.name == POPUP_CLASS && popup.isShowing) {
                runCatching { extendIntoGestureBar(popup, chain.getArg(0) as View) }
                    .onFailure { XposedUtils.logError(module, "[Clipboard] Gesture layout failed", it) }
            }
            result
        }
    }

    // The host subtracts the gesture inset from the popup height. Restore it on
    // the attached window before its first layout, keeping the panel top fixed.
    private fun extendIntoGestureBar(popup: PopupWindow, parent: View) {
        if (Build.VERSION.SDK_INT < 30 ||
            XposedUtils.getObjectField(popup, "mIsBottomAreaShowing") != false) return
        val decor = popup.contentView?.rootView ?: return
        val params = decor.layoutParams as? WindowManager.LayoutParams ?: return
        val ime = parent.rootView
        val bottom = ime.rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars())?.bottom ?: return
        if (bottom <= 0 || params.height <= 0 ||
            (params.width != ViewGroup.LayoutParams.MATCH_PARENT && params.width != ime.width)) return
        if (Settings.Global.getInt(parent.context.contentResolver, "force_fsg_nav_bar", 0) != 1) return
        // Only expand a docked panel ending exactly at the navigation bar.
        when (params.gravity and Gravity.VERTICAL_GRAVITY_MASK) {
            Gravity.TOP -> if (params.y + params.height != ime.height - bottom) return
            Gravity.BOTTOM -> if (params.y != bottom) return else params.y = 0
            else -> return
        }
        params.fitInsetsSides = params.fitInsetsSides and WindowInsets.Side.BOTTOM.inv()
        params.height += bottom
        decor.context.getSystemService(WindowManager::class.java).updateViewLayout(decor, params)

        // Scroll beneath the handle, but let the final card clear it at rest.
        val list = XposedUtils.getObjectField(popup, "mRecyclerView") as? ViewGroup ?: return
        list.clipToPadding = false
        list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, maxOf(list.paddingBottom, bottom))
    }

    // MIUIFrequentPhrase 5.7.8 reserves space even without the keyboard bottom bar.
    // Adjust the shared clipboard/phrase list before first layout.
    @SuppressLint("DiscouragedApi")
    private fun removeUnusedBottomMargin(popup: PopupWindow) {
        if (XposedUtils.getObjectField(popup, "mIsBottomAreaShowing") != false) return
        // The floating toolbar uses a fixed panel size. Regular popups follow the IME bounds.
        if (popup.width == XposedUtils.getObjectField(popup, "CLIPBOARD_DEFAULT_WIDTH") &&
            popup.height == XposedUtils.getObjectField(popup, "CLIPBOARD_DEFAULT_HEIGHT")
        ) return
        val root = popup.contentView ?: return
        val id = root.resources.getIdentifier("list_view_layout", "id", "com.miui.phrase")
        if (id == 0) return
        val list = root.findViewById<View>(id) ?: return
        val params = list.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (params.bottomMargin <= 0) return
        params.bottomMargin = 0
        list.layoutParams = params
    }

    private fun compactCard(card: View, holder: Any) {
        fun dp(value: Int) = (value * card.resources.displayMetrics.density).roundToInt()
        fun resizeSquare(field: String, size: Int) {
            val view = XposedUtils.getObjectField(holder, field) as? View ?: return
            val params = view.layoutParams ?: return
            if (params.width == size && params.height == size) return
            params.width = size
            params.height = size
            view.layoutParams = params
        }

        // Keep the touch target and let mixed content or larger fonts grow the row.
        card.minimumHeight = dp(48)
        card.setPadding(card.paddingLeft, dp(3), card.paddingRight, dp(3))
        val top = XposedUtils.getObjectField(holder, "textItemTop") as? TextView
        top?.apply {
            setPadding(paddingLeft, 0, paddingRight, 0)
            maxLines = 1
        }
        resizeSquare("deleteButton", dp(48))
        resizeSquare("imgItem", dp(26))
    }

    // Resolve against the actual plugin loader, including when the framework loads the APK.
    private fun installAdapter(module: XposedInterface, loader: ClassLoader) {
        val adapter = XposedUtils.findClass(ADAPTER_CLASS, loader) ?: return
        if (!adapterClasses.add(adapter)) return
        val holder = loader.loadClass("$ADAPTER_CLASS\$ViewHolder")
        val model = loader.loadClass(MODEL_CLASS)
        val manager = loader.loadClass(MANAGER_CLASS)
        val bind = adapter.getDeclaredMethod("onBindViewHolder", holder, Int::class.javaPrimitiveType)
        val list = adapter.getMethod("getAdapterList")
        val type = model.getMethod("getType")
        val text = manager.getMethod("getFirstTextInClipData", model)
        // Recycled holders and their swipe buttons share the adapter's initial density.
        val compactAdapters = WeakHashMap<Any, Boolean>()
        module.hook(bind).intercept { chain ->
            val result = chain.proceed()
            runCatching {
                val instance = chain.thisObject ?: return@runCatching
                val holderInstance = chain.getArg(0) ?: return@runCatching
                val card = XposedUtils.getObjectField(holderInstance, "itemLayout") as? View
                    ?: return@runCatching
                val entry = (list.invoke(instance) as? List<*>)?.getOrNull(chain.getArg(1) as Int)
                val popup = XposedUtils.getObjectField(instance, "mItemClickListener") as? PopupWindow
                val service = XposedUtils.getObjectField(instance, "mInputMethodService") as? InputMethodService
                if (compactAdapters.getOrPut(instance) { ConfigManager.isClipboardCompactEnabled() }) {
                    runCatching { compactCard(card, holderInstance) }
                        .onFailure { XposedUtils.logWarn(module, "[Clipboard] Compact layout unavailable") }
                }
                val entryType = entry?.let { type.invoke(it) as Int }
                if (entry != null && service != null) {
                    runCatching { ClipboardSources.bind(module, service, holderInstance, entry, isLink = entryType == 3) }
                }
                val canAdd = entry != null && entryType in textEntryTypes &&
                    popup?.javaClass?.name == POPUP_CLASS && service != null
                runCatching {
                    val delete = XposedUtils.getObjectField(holderInstance, "deleteButton") as? View
                    if (delete != null) ClipboardAddActions.bind(delete, canAdd) { dictionary ->
                        val original = runCatching { text.invoke(null, entry) as? String }.getOrNull()
                        ClipboardAddActions.open(checkNotNull(service), checkNotNull(popup), dictionary, original)
                    }
                }.onFailure { XposedUtils.logWarn(module, "[Clipboard] Swipe actions unavailable") }
                if (!ConfigManager.isClipboardSplitEnabled() ||
                    entry == null || popup?.javaClass?.name != POPUP_CLASS || service == null ||
                    entryType !in textEntryTypes
                ) {
                    if (splitCards.remove(card)) {
                        card.setOnLongClickListener(null)
                        card.isLongClickable = false
                    }
                    return@runCatching
                }
                if (card.isLongClickable && card !in splitCards) return@runCatching
                card.setOnLongClickListener {
                    if (!ConfigManager.isClipboardSplitEnabled()) return@setOnLongClickListener false
                    runCatching open@{
                        val original = text.invoke(null, entry) as? String ?: return@open false
                        showSplitPanel(module, popup, service, original)
                    }.getOrElse {
                        XposedUtils.logWarn(module, "[Clipboard Split] Could not open the split panel")
                        Toast.makeText(service, "暂时无法拆分文字", Toast.LENGTH_SHORT).show()
                        true
                    }
                }
                splitCards.add(card)
            }.onFailure { XposedUtils.logError(module, "[Clipboard Split] Card binding failed", it) }
            result
        }
    }

    @SuppressLint("DiscouragedApi") // The ID belongs to the separately installed clipboard APK.
    private fun showSplitPanel(
        module: XposedInterface, popup: PopupWindow, service: InputMethodService, text: String
    ): Boolean {
        if (!ConfigManager.isClipboardSplitEnabled()) return false
        val root = popup.contentView ?: return false
        val id = root.resources.getIdentifier("inside_view", "id", "com.miui.phrase")
        val inside = root.findViewById<View>(id) ?: return false
        if (!popup.isShowing || inside.visibility != View.VISIBLE || !inside.isAttachedToWindow) return false
        val parent = inside.parent as? FrameLayout ?: return false
        val words = clipboardWords(text)
        if (words.size < 2) return false
        val connection = service.currentInputConnection
        val editor = service.currentInputEditorInfo
        if (connection == null || editor == null) {
            Toast.makeText(service, "请先选中输入框", Toast.LENGTH_SHORT).show()
            return true
        }
        val feedback = KeyboardHapticsHook.keyPressFeedback(module, service)
        openPanel?.close()
        val panel = ClipboardSplitPanel(inside, parent, words, roundBottom = popup.width > 0, keyPressFeedback = feedback) { selectedText ->
            popup.isShowing && service.currentInputEditorInfo === editor &&
                service.currentInputConnection === connection && connection.commitText(selectedText, 1)
        }
        openPanel = panel
        panel.onClose = { if (openPanel === panel) openPanel = null }
        panel.show()
        return true
    }
}
