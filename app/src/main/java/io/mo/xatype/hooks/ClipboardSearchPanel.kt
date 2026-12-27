package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.content.res.Configuration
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
    private val feedback: () -> Unit,
    private val module: XposedInterface
) : View.OnAttachStateChangeListener {
    private val context = host.context
    private val main = Handler(context.mainLooper)
    private val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val ink = if (dark) 0xffeeeeee.toInt() else 0xff202124.toInt()
    private val surface = if (dark) 0x20ffffff else 0x10000000
    private val entry = label("搜索剪贴板").apply {
        setOnClickListener {
            runCatching { open() }.onFailure {
                close()
                Toast.makeText(context, "暂时无法搜索剪贴板", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private var pane: LinearLayout? = null
    private var reservedBottom = 0
    private var previousClip = false
    private val accessibility = mutableMapOf<View, Int>()
    @Volatile private var generation = 0

    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()

    private fun label(value: String) = TextView(context).apply {
        text = value
        textSize = 15f
        setTextColor(ink)
        gravity = Gravity.CENTER
        background = RippleDrawable(ColorStateList.valueOf(0x22888888), GradientDrawable().apply {
            setColor(surface)
            cornerRadius = dp(10).toFloat()
        }, null)
    }

    private fun close() {
        generation++
        val panel = pane ?: return
        host.removeView(panel)
        host.clipChildren = previousClip
        accessibility.forEach { (child, mode) -> child.importantForAccessibility = mode }
        accessibility.clear()
        pane = null
    }

    private fun dispose() {
        host.removeOnAttachStateChangeListener(this)
        close()
        host.removeView(entry)
        if (active === this) active = null
    }

    override fun onViewAttachedToWindow(v: View) = Unit

    override fun onViewDetachedFromWindow(v: View) {
        generation++
        main.post { dispose() }
    }

    private fun open() {
        if (pane != null || !popup.isShowing) return
        val editor = service.currentInputEditorInfo ?: return
        val connection = service.currentInputConnection ?: return
        val models = (XposedUtils.getObjectField(popup, "mCurrentImeClipboardList") as? List<*>)
            ?.filterNotNull().orEmpty()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        val header = LinearLayout(context)
        val field = label("").apply {
            hint = "拼音、首字母、英文或数字"
            setHintTextColor(if (dark) 0xffaaaaaa.toInt() else 0xff666666.toInt())
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.START
        }
        header.addView(field, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        header.addView(label("取消").apply {
            background = null
            setOnClickListener { close() }
        }, dp(56), MATCH_PARENT)
        panel.addView(header, MATCH_PARENT, dp(36))
        val adapter = Results()
        val list = ListView(context).apply {
            divider = null
            dividerHeight = dp(4)
            this.adapter = adapter
            setOnItemClickListener { _, _, index, _ ->
                val original = adapter.items.getOrNull(index) ?: return@setOnItemClickListener
                if (popup.isShowing && service.currentInputEditorInfo === editor &&
                    service.currentInputConnection === connection && connection.commitText(original, 1)
                ) {
                    close()
                    popup.dismiss()
                } else {
                    Toast.makeText(context, "请重新选中输入框", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val empty = label("正在读取…").apply { background = null }
        panel.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        panel.addView(empty, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        list.emptyView = empty

        // A clipboard popup covers the IME. Keep keystrokes local until a result is chosen.
        var query = ""
        val records = lazy { models.mapNotNull { runCatching { read(it) }.getOrNull() } }
        fun search(key: String) {
            query = key
            field.text = key
            val request = ++generation
            list.isEnabled = false
            worker {
                if (generation != request) return@worker
                val matches = records.value.filter {
                    if (generation != request) return@worker
                    clipboardMatches(it, key) { dictionary(module) }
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
        val bottom = reservedBottom
        val rowHeight = ((host.height - bottom - dp(44)) / 6).coerceIn(dp(20), dp(42))
        for (keys in listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm⌫")) {
            val row = LinearLayout(context)
            for (key in keys) {
                val button = label(key.uppercaseChar().toString())
                button.setOnClickListener {
                    feedback()
                    if (key == '⌫') search(query.dropLast(1))
                    else if (query.length < 64) search(query + key)
                }
                if (key == '⌫') {
                    button.contentDescription = "退格"
                    button.setOnLongClickListener { search(""); true }
                }
                row.addView(button, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                })
            }
            panel.addView(row, MATCH_PARENT, rowHeight)
        }
        // MIUI disables clipping for overscroll. Keep the displaced controls outside
        // the visible and accessible area without changing their state or list data.
        previousClip = host.clipChildren
        host.clipChildren = true
        for (index in 0 until host.childCount) {
            val child = host.getChildAt(index)
            accessibility[child] = child.importantForAccessibility
            child.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        pane = panel
        host.addView(panel, 0, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            bottomMargin = bottom
        })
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
            }, KeyboardHapticsHook.keyPressFeedback(module, service), module)
            with(panel) {
                reservedBottom = (list.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
                host.addView(entry, host.indexOfChild(list), LinearLayout.LayoutParams(MATCH_PARENT, dp(34)).apply {
                    setMargins(dp(14), dp(2), dp(14), dp(2))
                })
                host.addOnAttachStateChangeListener(panel)
                active = panel
            }
        }
    }
}
