package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.keyboard.HandwritingPinyin
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import kotlin.math.roundToInt

internal class ClipboardSearchPanel private constructor(
    private val popup: PopupWindow,
    private val host: LinearLayout,
    private val service: InputMethodService,
    private val read: (Any) -> String?,
    private val module: XposedInterface
) : View.OnAttachStateChangeListener {
    private val context = host.context
    private val main = Handler(context.mainLooper)
    private val palette = KeyboardStyleV209Hook.clipboardPalette(host)
    private val entry = label("搜索剪贴板").apply {
        setOnClickListener {
            runCatching { open() }.onFailure {
                XposedUtils.logError(module, "Clipboard search failed", it)
                if (popup.isShowing) stopSearch() else dispose()
                Toast.makeText(context, "暂时无法搜索剪贴板", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private var input: ClipboardSearchInput? = null
    private var window: PopupWindow? = null
    @Volatile private var generation = 0

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()

    private fun label(value: String) = TextView(context).apply {
        text = value
        textSize = 15f
        setTextColor(palette.primaryText)
        gravity = Gravity.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x22888888), GradientDrawable().apply {
            setColor(palette.card)
            cornerRadius = dp(10).toFloat()
        }, null)
    }

    private fun stopSearch() {
        generation++
        val session = input
        input = null
        session?.abort()
        window?.dismiss()
        window = null
    }

    private fun dispose() {
        host.removeOnAttachStateChangeListener(this)
        host.removeView(entry)
        stopSearch()
        if (active === this) active = null
    }

    override fun onViewAttachedToWindow(v: View) = Unit

    override fun onViewDetachedFromWindow(v: View) {
        main.post { if (input == null) dispose() }
    }

    private fun open() {
        if (input != null || !popup.isShowing) return
        // MIUI hides the keyboard while its clipboard is open. The inputArea can
        // also span the entire screen, so its first child is not a keyboard anchor.
        val decor = checkNotNull(service.window.window?.decorView)
        val clipboard = IntArray(2)
        host.getLocationOnScreen(clipboard)
        val width = host.width
        check(decor.isAttachedToWindow && width > 0) { "Clipboard window is detached" }
        val models = (XposedUtils.getObjectField(popup, "mCurrentImeClipboardList") as? List<*>)
            ?.filterNotNull().orEmpty()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(10), dp(10), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(if (KeyboardContrast.isDark(palette.primaryText)) 0xffeef0f4.toInt() else 0xff1e222a.toInt())
                cornerRadius = dp(16).toFloat()
            }
            clipToOutline = true
        }
        val header = LinearLayout(context)
        val field = label("").apply {
            hint = "搜索剪贴板"
            setHintTextColor(palette.secondaryText)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.START
        }
        header.addView(field, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        header.addView(label("取消").apply {
            background = null
            setOnClickListener { input?.finish(module, null) }
        }, dp(56), MATCH_PARENT)
        panel.addView(header, MATCH_PARENT, dp(36))
        val adapter = Results()
        val list = ListView(context).apply {
            divider = null
            dividerHeight = dp(4)
            this.adapter = adapter
            setOnItemClickListener { _, _, index, _ ->
                val original = adapter.items.getOrNull(index) ?: return@setOnItemClickListener
                if (isEnabled) input?.finish(module, original)
            }
        }
        val empty = label("正在读取…").apply { background = null }
        panel.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        panel.addView(empty, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        for (view in listOf(list, empty)) {
            (view.layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(6), 0, dp(6))
        }
        list.emptyView = empty

        val records = lazy { models.mapNotNull { runCatching { read(it) }.getOrNull() } }
        fun search(key: String) {
            field.text = key
            val normalized = normalizeClipboardQuery(key)
            val request = ++generation
            list.isEnabled = false
            worker {
                if (generation != request) return@worker
                val matches = records.value.filter {
                    if (generation != request) return@worker
                    clipboardMatches(it, normalized) { dictionary(module) }
                }
                main.post {
                    if (generation != request) return@post
                    empty.text = if (key.isEmpty()) "暂无文字记录" else "没有匹配的记录"
                    adapter.items = matches
                    adapter.notifyDataSetChanged()
                    list.isEnabled = true
                    list.setSelection(0)
                }
            }
        }
        // A non-focusable subwindow leaves the native candidate bar and keyboard interactive.
        val results = PopupWindow(panel, width, dp(200), false).apply {
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            isClippingEnabled = false
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        val origin = IntArray(2)
        fun align(): Boolean {
            decor.getLocationOnScreen(origin)
            val top = clipboardSearchTop(
                clipboard[1] - origin[1], KeyboardStyleHook.resolveKeyboardContentTop(service, decor),
                decor.height, dp(36) + dp(88) - origin[1]
            ) ?: return false
            val height = minOf(dp(200), origin[1] + top - dp(36))
            val left = clipboard[0] - origin[0]
            val y = top - height
            if (results.isShowing) results.update(left, y, width, height)
            else {
                results.height = height
                results.showAtLocation(decor, Gravity.TOP or Gravity.LEFT, left, y)
            }
            return results.isShowing
        }
        fun realign() {
            if (window !== results || !results.isShowing) return
            if (!runCatching { align() }.getOrDefault(false)) input?.finish(module, null)
        }
        val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> realign() }
        val session = ClipboardSearchInput(service, field, { results.dismiss() }, ::search)
        window = results
        input = session
        results.setOnDismissListener {
            decor.removeOnLayoutChangeListener(layout)
            if (window === results) {
                window = null
                if (input === session) dispose()
            }
        }
        session.start()
        check(align()) { "No space above the clipboard for search results" }
        popup.dismiss()
        host.removeOnAttachStateChangeListener(this)
        decor.addOnLayoutChangeListener(layout)
        decor.postOnAnimation { realign() }
        search("")
    }

    private inner class Results : BaseAdapter() {
        var items = emptyList<String>()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? TextView ?: label("").apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            row.text = items[position].take(256)
            return row
        }
    }

    companion object {
        private val textTypes = setOf(2, 3, 10)
        private var active: ClipboardSearchPanel? = null
        private val worker = HookLifetime.worker("ClipboardSearch")
        private var table: Map<Int, String>? = null

        private fun dictionary(module: XposedInterface): Map<Int, String> {
            table?.let { return it }
            return runCatching {
                ZipFile(module.moduleApplicationInfo.sourceDir).use { zip ->
                    GZIPInputStream(zip.getInputStream(zip.getEntry("assets/keyboard18/pinyin.table")))
                        .bufferedReader().useLines(HandwritingPinyin::singleCharacters)
                }
            }.getOrDefault(emptyMap()).also { table = it }
        }

        fun cleanup() {
            active?.dispose()
        }

        @SuppressLint("DiscouragedApi")
        fun attach(module: XposedInterface, popup: PopupWindow) {
            cleanup()
            val root = popup.contentView ?: return
            val id = root.resources.getIdentifier("list_view_layout", "id", "com.miui.phrase")
            val list = root.findViewById<View>(id) ?: return
            val host = list.parent as? LinearLayout ?: return
            if (host.orientation != LinearLayout.VERTICAL) return
            val service = XposedUtils.getObjectField(popup, "mInputMethodService") as? InputMethodService ?: return
            val loader = popup.javaClass.classLoader ?: return
            val model = loader.loadClass("com.miui.inputmethod.ClipboardContentModel")
            val type = model.getMethod("getType")
            val text = loader.loadClass("com.miui.inputmethod.MiuiClipboardManager")
                .getMethod("getFirstTextInClipData", model)
            val panel = ClipboardSearchPanel(popup, host, service, { item ->
                if ((type.invoke(item) as Int) in textTypes) (text.invoke(null, item) as? String)
                    ?.takeIf { it.isNotBlank() } else null
            }, module)
            with(panel) {
                host.addView(entry, host.indexOfChild(list), LinearLayout.LayoutParams(MATCH_PARENT, dp(34)).apply {
                    setMargins(dp(14), dp(2), dp(14), dp(2))
                })
                host.addOnAttachStateChangeListener(panel)
                active = panel
            }
        }
    }
}
