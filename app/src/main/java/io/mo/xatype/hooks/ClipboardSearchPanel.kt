package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HandwritingPinyin
import io.mo.xatype.ui.SpringAnimator
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import kotlin.math.roundToInt

internal class ClipboardSearchPanel private constructor(
    private val popup: PopupWindow,
    private val host: LinearLayout,
    private val list: View,
    private val service: InputMethodService,
    private val read: (Any) -> String?,
    private val module: XposedInterface
) : View.OnAttachStateChangeListener {
    private val context = host.context
    private val density = context.resources.displayMetrics.density
    private val main = Handler(context.mainLooper)
    private val palette = resolvePalette()
    private val fieldStyle = clipboardSearchFieldColors(
        card = palette.card,
        primaryText = palette.primaryText,
        darkText = KeyboardContrast.isDark(palette.primaryText)
    )
    private val showSources = ConfigManager.isClipboardSourceEnabled()
    private val compact = ConfigManager.isClipboardCompactEnabled()
    private var selected: String? = null
    private var sourceMenu: SourceMenu? = null
    private val icons = android.util.LruCache<String, Drawable.ConstantState>(32)

    private fun sourceIcon(key: String?, size: Int): Drawable? {
        if (key.isNullOrEmpty()) return null
        val icon = icons.get(key)?.newDrawable() ?: ClipboardSources.sourceIcon(context, module, key)
            ?.also { drawable -> drawable.constantState?.let { icons.put(key, it) } }
        return icon?.mutate()?.apply { setBounds(0, 0, size, size) }
    }

    private var filteredList: ListView? = null
    private val entry = LinearLayout(context).apply {
        val showSearch = ConfigManager.isClipboardSearchEnabled()
        if (showSources) {
            val filter = cardLabel("全部来源 ▾").apply {
                textSize = 12f
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                compoundDrawablePadding = dp(4)
                setPadding(dp(8), 0, dp(8), 0)
                setOnClickListener { chooseSource(this) }
            }
            addView(filter, LinearLayout.LayoutParams(if (showSearch) dp(100) else MATCH_PARENT, MATCH_PARENT).apply {
                if (showSearch) marginEnd = dp(6)
            })
        }
        if (showSearch) addView(searchEntry(), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
    }

    private fun searchEntry() = searchField(active = false).apply {
        text = SEARCH_HINT
        setOnClickListener {
            runCatching { open() }.onFailure {
                XposedUtils.logError(module, "Clipboard search failed", it)
                if (popup.isShowing) stopSearch() else dispose()
                Toast.makeText(context, "暂时无法搜索剪贴板", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private val layoutObserver = ViewTreeObserver.OnGlobalLayoutListener { syncHorizontalMargins() }
    private var attachedVto: ViewTreeObserver? = null
    private var input: ClipboardSearchInput? = null
    private var window: PopupWindow? = null
    @Volatile private var generation = 0

    private fun dp(n: Int) = (n * density).roundToInt()

    private fun resolvePalette(): KeyboardStyleV209Hook.ClipboardPalette {
        if (!ConfigManager.isStyleEnabled() || ConfigManager.isOfficialAppearance()) {
            val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            return if (night) {
                KeyboardStyleV209Hook.ClipboardPalette(
                    card = Color.argb(72, 255, 255, 255),
                    cardPressed = Color.argb(108, 255, 255, 255),
                    tabTrack = Color.argb(46, 255, 255, 255),
                    tabSelected = Color.argb(96, 255, 255, 255),
                    primaryText = Color.rgb(245, 247, 252),
                    secondaryText = Color.argb(178, 245, 247, 252)
                )
            } else {
                KeyboardStyleV209Hook.ClipboardPalette(
                    card = Color.WHITE,
                    cardPressed = Color.argb(230, 240, 242, 246),
                    tabTrack = Color.argb(16, 0, 0, 0),
                    tabSelected = Color.WHITE,
                    primaryText = Color.rgb(20, 22, 27),
                    secondaryText = Color.argb(150, 20, 22, 27)
                )
            }
        }
        return KeyboardStyleV209Hook.clipboardPalette(host)
    }

    private fun searchField(active: Boolean) = TextView(context).apply {
        val radius = dp(ENTRY_HEIGHT_DP / 2).toFloat()
        val strokePx = maxOf(1, (0.85f * density).roundToInt())
        textSize = if (active) 14f else 13.5f
        setTextColor(if (active) palette.primaryText else fieldStyle.hint)
        if (active) {
            hint = SEARCH_HINT
            setHintTextColor(fieldStyle.hint)
        }
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        isSingleLine = true
        ellipsize = if (active) TextUtils.TruncateAt.START else TextUtils.TruncateAt.END
        setPadding(dp(14), 0, dp(14), 0)
        compoundDrawablePadding = dp(8)
        setCompoundDrawablesWithIntrinsicBounds(
            SearchIconDrawable(dp(15), 1.6f * density, fieldStyle.hint),
            null,
            null,
            null
        )
        val box = GradientDrawable().apply {
            setColor(fieldStyle.fill)
            cornerRadius = radius
            setStroke(strokePx, fieldStyle.stroke)
        }
        background = if (active) {
            box
        } else {
            val mask = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = radius
            }
            RippleDrawable(ColorStateList.valueOf(fieldStyle.ripple), box, mask)
        }
    }

    private fun cardLabel(value: String) = TextView(context).apply {
        text = value
        textSize = 14.5f
        setTextColor(palette.primaryText)
        gravity = Gravity.CENTER
        background = cardBackground()
    }

    private fun cardBackground(): RippleDrawable {
        val radius = dp(18).toFloat()
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = radius
        }
        return RippleDrawable(ColorStateList.valueOf(fieldStyle.ripple), GradientDrawable().apply {
            setColor(palette.card)
            cornerRadius = radius
        }, mask)
    }

    private fun observeLayout() {
        if (attachedVto?.isAlive == true) return
        val vto = host.viewTreeObserver
        if (vto.isAlive) {
            vto.addOnGlobalLayoutListener(layoutObserver)
            attachedVto = vto
        }
    }

    private fun unobserveLayout() {
        attachedVto?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(layoutObserver)
        attachedVto = null
    }

    private fun syncHorizontalMargins() {
        val card = findFirstCard(list) ?: return
        if (host.width <= 0 || card.width <= 0) return
        var cardLeft = card.left
        var parent = card.parent
        while (parent is View && parent !== host) {
            cardLeft += parent.left - parent.scrollX
            parent = parent.parent
        }
        if (parent !== host) return
        val (leftMargin, rightMargin) = clipboardSearchHorizontalMargins(
            hostWidth = host.width,
            hostPaddingLeft = host.paddingLeft,
            hostPaddingRight = host.paddingRight,
            cardLeftInHost = cardLeft,
            cardWidth = card.width,
            maxMargin = dp(48),
            maxAsymmetry = dp(8)
        ) ?: return
        val lp = entry.layoutParams as? LinearLayout.LayoutParams ?: return
        if (lp.leftMargin != leftMargin || lp.rightMargin != rightMargin) {
            lp.leftMargin = leftMargin
            lp.rightMargin = rightMargin
            entry.layoutParams = lp
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun findFirstCard(view: View): View? {
        if (!view.isShown) return null
        val id = view.id
        if (id != View.NO_ID) {
            val name = runCatching { view.resources.getResourceEntryName(id) }.getOrNull()
            if ((name == "clipboard_item_layout" || name == "phrase_item_layout") && view.width > 0) {
                return view
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findFirstCard(view.getChildAt(index))?.let { return it }
            }
        }
        return null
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
        unobserveLayout()
        host.removeOnAttachStateChangeListener(this)
        clearFilter()
        sourceMenu?.dismissNow()
        host.removeView(entry)
        stopSearch()
        if (active === this) active = null
    }

    override fun onViewAttachedToWindow(v: View) {
        observeLayout()
        syncHorizontalMargins()
    }

    override fun onViewDetachedFromWindow(v: View) {
        unobserveLayout()
        main.post { if (input == null) dispose() }
    }

    private data class Record(val model: Any, val text: String?, val origin: ClipOrigin?, val preview: String)

    private fun pasteMedia(model: Any) {
        val manager = model.javaClass.classLoader!!.loadClass("com.miui.inputmethod.MiuiClipboardManager")
        val type = model.javaClass.getMethod("getType").invoke(model) as Int
        val commit = manager.getMethod("commitClipDataAndTrack", android.content.Context::class.java,
            InputMethodService::class.java, model.javaClass, Int::class.javaPrimitiveType, Handler::class.java)
        val handler = XposedUtils.getObjectField(popup, "mSubHandler") as Handler
        val connection = service.currentInputConnection
        check(handler.post {
            if (service.currentInputConnection !== connection) return@post
            runCatching { commit.invoke(null, context, service, model, type, main) }
                .onFailure { main.post { Toast.makeText(context, "无法粘贴此条记录", Toast.LENGTH_SHORT).show() } }
        })
    }

    private fun currentModels() =
        (XposedUtils.getObjectField(popup, "mCurrentImeClipboardList") as? List<*>)
            ?.filterNotNull().orEmpty()

    private fun readRecords(models: List<Any>) =
        models.mapNotNull { model ->
            runCatching {
                val text = read(model)
                if (text == null && !showSources) return@runCatching null
                val source = if (showSources) ClipboardSources.origin(service, model) else null
                val preview = text?.take(256) ?: run {
                    val content = model.javaClass.getMethod("getContent").invoke(model) as String
                    val item = org.json.JSONArray(content).optJSONObject(0)
                    item?.optString("uriFileName")?.takeIf { it.isNotBlank() } ?: "图片或文件"
                }
                Record(model, text, source, preview)
            }.getOrNull()
        }

    private fun resultList(adapter: Results, onClick: (Record) -> Unit) =
        ListView(context).apply {
            divider = null
            dividerHeight = dp(6)
            this.adapter = adapter
            setOnItemClickListener { _, _, index, _ ->
                if (isEnabled) adapter.items.getOrNull(index)?.let(onClick)
            }
        }

    private fun chooseSource(filter: TextView) {
        sourceMenu?.let {
            it.dismiss()
            return
        }
        val models = currentModels()
        val request = ++generation
        filter.isEnabled = false
        worker {
            val records = readRecords(models)
            val origins = records.mapNotNull { it.origin }.distinctBy { it.key }.map {
                it.key to (if (it.key == ClipboardSources.REMOTE) "跨设备" else it.label)
            }
            main.post {
                filter.isEnabled = true
                if (generation != request || !popup.isShowing || !filter.isAttachedToWindow || !filter.isShown) return@post
                val choices = listOf(null to "全部来源") + origins
                showSourceMenu(filter, choices) { key, label ->
                    if (generation != request || !popup.isShowing) return@showSourceMenu
                    filter.text = "$label ▾"
                    filter.setCompoundDrawablesRelative(sourceIcon(key, dp(16)), null, null, null)
                    selected = key
                    clearFilter()
                    if (key != null) showFiltered(records.filter { it.origin?.key == key })
                }
            }
        }
    }

    private fun showSourceMenu(
        anchor: View,
        choices: List<Pair<String?, String>>,
        onSelect: (String?, String) -> Unit
    ) {
        sourceMenu?.dismissNow()
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val colors = if (night) DARK_MENU else LIGHT_MENU
        val inset = dp(8)
        val rowHeight = maxOf(dp(48), TextView(context).apply { textSize = 15f }.lineHeight + dp(16))
        // The clipboard is already a popup. A second window can be stacked behind it.
        val root = anchor.rootView as? FrameLayout ?: return
        val location = IntArray(2)
        anchor.getLocationInWindow(location)
        val top = location[1] + anchor.height + dp(4)
        val width = minOf(dp(248), entry.width)
        val height = minOf(rowHeight * minOf(choices.size, 6) + 2 * inset, root.height - top - inset)
        if (height <= 0 || width <= 0) return
        val menu = SourceMenu(top)
        val options = ListView(context).apply {
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(colors.surface)
            }
            clipToOutline = true
            divider = null
            setPadding(inset, inset, inset, inset)
            adapter = object : BaseAdapter() {
                override fun getCount() = choices.size
                override fun getItem(position: Int) = choices[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val (key, label) = getItem(position)
                    val row = convertView as? SourceRow ?: SourceRow(colors, rowHeight)
                    row.bind(key, label, selected == key)
                    return row
                }
            }
            setOnItemClickListener { _, _, index, _ ->
                if (!isEnabled) return@setOnItemClickListener
                val (key, label) = choices[index]
                menu.dismiss()
                onSelect(key, label)
            }
            setSelection((choices.indexOfFirst { it.first == selected } - 2).coerceAtLeast(0))
        }
        menu.addView(options, FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = location[0].coerceIn(0, (root.width - width).coerceAtLeast(0))
            topMargin = top
        })
        sourceMenu = menu
        root.addView(menu, MATCH_PARENT, MATCH_PARENT)
        menu.open()
    }

    private inner class SourceMenu(private val menuTop: Int) : FrameLayout(this@ClipboardSearchPanel.context) {
        private var progress = 0f
        private var closing = false
        private val spring = SpringAnimator(
            SpringAnimator.MICRO_STIFFNESS, SpringAnimator.STANDARD_DAMPING,
            precision = 0.01f, onUpdate = ::render
        )

        fun open() {
            setOnClickListener { dismiss() }
            render(0f)
            spring.start(0f, 1f)
        }

        private fun render(value: Float) {
            progress = value
            val surface = getChildAt(0)
            surface.pivotX = 0f
            surface.pivotY = 0f
            surface.alpha = value
            surface.scaleX = 0.92f + 0.08f * value
            surface.scaleY = 0.78f + 0.22f * value
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            // Keep the header interactive, including a direct tap into search.
            if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y < menuTop) {
                if (event.y < menuTop - entry.height - dp(4)) dismiss()
                return false
            }
            return super.dispatchTouchEvent(event)
        }

        fun dismiss() {
            if (closing) return
            closing = true
            getChildAt(0).isEnabled = false
            spring.onEnd = ::dismissNow
            spring.start(progress, 0f)
        }

        fun dismissNow() {
            spring.stop()
            (parent as? ViewGroup)?.removeView(this)
            if (sourceMenu === this) sourceMenu = null
        }
    }

    private data class MenuColors(val surface: Int, val text: Int, val highlight: Int, val accent: Int)

    private inner class SourceRow(private val colors: MenuColors, heightPx: Int) :
        LinearLayout(this@ClipboardSearchPanel.context) {
        private val badge = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(colors.accent)
            textSize = 17f
        }
        private val name = TextView(context).apply {
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            textSize = 15f
        }
        private val check = TextView(context).apply {
            text = "✓"
            textSize = 17f
            setTextColor(colors.accent)
            gravity = Gravity.CENTER
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = android.widget.AbsListView.LayoutParams(MATCH_PARENT, heightPx)
            setPadding(dp(10), 0, dp(10), 0)
            addView(badge, dp(26), dp(26))
            addView(name, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            addView(check, dp(24), WRAP_CONTENT)
        }

        fun bind(key: String?, label: String, checked: Boolean) {
            badge.background = sourceIcon(key, dp(26))
            badge.text = when {
                badge.background != null -> ""
                key == null -> "▦"
                key.isEmpty() -> "?"
                else -> label.take(1)
            }
            name.text = label
            name.setTextColor(if (checked) colors.accent else colors.text)
            name.paint.isFakeBoldText = checked
            check.visibility = if (checked) VISIBLE else INVISIBLE
            contentDescription = if (checked) "$label，已选中" else label
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (checked) this@SourceRow.colors.highlight else Color.TRANSPARENT)
            }
        }
    }

    private fun clearFilter() {
        filteredList?.let {
            host.removeView(it)
            list.visibility = View.VISIBLE
            filteredList = null
        }
    }

    private fun showFiltered(records: List<Record>) {
        // Keep the host's clipboard data intact so clearing the filter restores its list.
        val adapter = Results().apply { items = records }
        val filtered = resultList(adapter) { record ->
            runCatching {
                if (record.text != null) check(service.currentInputConnection?.commitText(record.text, 1) == true)
                else pasteMedia(record.model)
                popup.dismiss()
            }.onFailure {
                Toast.makeText(context, "无法粘贴此条记录", Toast.LENGTH_SHORT).show()
            }
        }
        val params = LinearLayout.LayoutParams(list.layoutParams as LinearLayout.LayoutParams)
        // The native card insets live inside the recycler, not on its outer container.
        val aligned = entry.layoutParams as LinearLayout.LayoutParams
        params.width = MATCH_PARENT
        params.leftMargin = aligned.leftMargin
        params.rightMargin = aligned.rightMargin
        filtered.dividerHeight = dp(if (compact) 4 else 8)
        filtered.isVerticalScrollBarEnabled = false
        host.addView(filtered, host.indexOfChild(list), params)
        list.visibility = View.GONE
        filteredList = filtered
    }

    private fun open() {
        if (input != null || !popup.isShowing) return
        sourceMenu?.dismissNow()
        // MIUI hides the keyboard while its clipboard is open. The inputArea can
        // also span the entire screen, so its first child is not a keyboard anchor.
        val decor = checkNotNull(service.window.window?.decorView)
        val clipboard = IntArray(2)
        host.getLocationOnScreen(clipboard)
        val width = host.width
        check(decor.isAttachedToWindow && width > 0) { "Clipboard window is detached" }
        val models = currentModels()
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(12), dp(10), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(if (KeyboardContrast.isDark(palette.primaryText)) 0xffeef0f4.toInt() else 0xff1e222a.toInt())
                cornerRadius = dp(18).toFloat()
            }
            clipToOutline = true
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        val field = searchField(active = true)
        header.addView(field, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        header.addView(TextView(context).apply {
            text = "取消"
            textSize = 14f
            setTextColor(palette.secondaryText)
            gravity = Gravity.CENTER
            setOnClickListener { input?.finish(module, null) }
        }, dp(52), MATCH_PARENT)
        panel.addView(header, MATCH_PARENT, dp(ENTRY_HEIGHT_DP))
        val adapter = Results()
        val listView = resultList(adapter) { original ->
            if (original.text != null) input?.finish(module, original.text)
            else input?.finish(module, null) { pasteMedia(original.model) }
        }
        val empty = TextView(context).apply {
            text = "正在读取…"
            textSize = 13.5f
            setTextColor(palette.secondaryText)
            gravity = Gravity.CENTER
        }
        panel.addView(listView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        panel.addView(empty, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        for (view in listOf(listView, empty)) {
            (view.layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(8), 0, dp(4))
        }
        listView.emptyView = empty

        val records = lazy { readRecords(models) }
        fun search(key: String) {
            field.text = key
            val source = selected
            val normalized = normalizeClipboardQuery(key)
            val request = ++generation
            listView.isEnabled = false
            worker {
                if (generation != request) return@worker
                val matches = records.value.filter {
                    if (generation != request) return@worker
                    clipboardRecordMatches(source, it.origin?.key, it.text ?: it.preview, normalized) { dictionary(module) }
                }
                main.post {
                    if (generation != request) return@post
                    empty.text = if (key.isEmpty() && !showSources) "暂无文字记录" else "没有匹配的记录"
                    adapter.items = matches
                    adapter.notifyDataSetChanged()
                    listView.isEnabled = true
                    listView.setSelection(0)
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
                decor.height, dp(ENTRY_HEIGHT_DP) + dp(88) - origin[1]
            ) ?: return false
            val height = minOf(dp(200), origin[1] + top - dp(ENTRY_HEIGHT_DP))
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
        unobserveLayout()
        host.removeOnAttachStateChangeListener(this)
        decor.addOnLayoutChangeListener(layout)
        decor.postOnAnimation { realign() }
        search("")
    }

    private inner class ResultCard : LinearLayout(this@ClipboardSearchPanel.context) {
        private val position = ConfigManager.clipboardSourcePosition()
        private val source = TextView(context).apply {
            textSize = 11.6f
            setTextColor(palette.secondaryText)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            compoundDrawablePadding = dp(2)
        }
        private val preview = TextView(context).apply {
            textSize = 14.5f
            setTextColor(palette.primaryText)
            ellipsize = TextUtils.TruncateAt.END
        }

        init {
            orientation = VERTICAL
            background = cardBackground()
            clipToPadding = false
            val inset = dp(if (compact) 3 else 9)
            setPadding(dp(12), inset, dp(12), inset)
            gravity = Gravity.CENTER_VERTICAL
            if (compact) minimumHeight = dp(48)
            addView(preview, MATCH_PARENT, WRAP_CONTENT)
            addView(source, if (position.bottom) 1 else 0, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = if (position.right) Gravity.RIGHT else Gravity.LEFT
            })
        }

        fun bind(record: Record) {
            val origin = record.origin
            val offset = if (origin == null) 0f else clipboardContentOffset(position.bottom, density)
            preview.translationY = offset
            source.translationY = offset
            preview.maxLines = if (compact || origin != null) 1 else 2
            preview.text = record.preview
            source.visibility = if (origin == null) GONE else VISIBLE
            source.text = origin?.label
            val icon = sourceIcon(origin?.key, dp(13))
            source.setCompoundDrawables(icon, null, null, null)
        }
    }

    private inner class Results : BaseAdapter() {
        var items = emptyList<Record>()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (convertView as? ResultCard ?: ResultCard()).apply { bind(items[position]) }
    }

    private class SearchIconDrawable(
        private val size: Int,
        strokeWidth: Float,
        color: Int
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            strokeCap = Paint.Cap.ROUND
            this.color = color
        }

        override fun getIntrinsicWidth(): Int = size
        override fun getIntrinsicHeight(): Int = size

        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat()
            if (s <= 0f) return
            val ox = b.left.toFloat()
            val oy = b.top.toFloat()
            canvas.drawCircle(ox + s * 0.43f, oy + s * 0.43f, s * 0.27f, paint)
            canvas.drawLine(ox + s * 0.63f, oy + s * 0.63f, ox + s * 0.86f, oy + s * 0.86f, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    companion object {
        private val LIGHT_MENU = MenuColors(0xfffafbff.toInt(), 0xff191c24.toInt(), 0xffe5edff.toInt(), 0xff214fae.toInt())
        private val DARK_MENU = MenuColors(0xff20232b.toInt(), 0xfff1f3fa.toInt(), 0xff303f5b.toInt(), 0xffb5ceff.toInt())
        private const val SEARCH_HINT = "搜索剪贴板"
        private const val ENTRY_HEIGHT_DP = 36
        private const val DEFAULT_SIDE_MARGIN_DP = 18
        private const val ENTRY_TOP_MARGIN_DP = 4
        private const val ENTRY_BOTTOM_MARGIN_DP = 12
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
            ConfigManager.syncFromProvider(service)
            if (!ConfigManager.isClipboardSearchEnabled() && !ConfigManager.isClipboardSourceEnabled()) return
            val loader = popup.javaClass.classLoader ?: return
            val model = loader.loadClass("com.miui.inputmethod.ClipboardContentModel")
            val type = model.getMethod("getType")
            val text = loader.loadClass("com.miui.inputmethod.MiuiClipboardManager")
                .getMethod("getFirstTextInClipData", model)
            val panel = ClipboardSearchPanel(popup, host, list, service, { item ->
                if ((type.invoke(item) as Int) in textTypes) (text.invoke(null, item) as? String)
                    ?.takeIf { it.isNotBlank() } else null
            }, module)
            with(panel) {
                host.addView(
                    entry,
                    host.indexOfChild(list),
                    LinearLayout.LayoutParams(MATCH_PARENT, dp(ENTRY_HEIGHT_DP)).apply {
                        setMargins(
                            dp(DEFAULT_SIDE_MARGIN_DP),
                            dp(ENTRY_TOP_MARGIN_DP),
                            dp(DEFAULT_SIDE_MARGIN_DP),
                            dp(ENTRY_BOTTOM_MARGIN_DP)
                        )
                    }
                )
                host.addOnAttachStateChangeListener(panel)
                if (host.isAttachedToWindow) {
                    observeLayout()
                    syncHorizontalMargins()
                }
                entry.post { syncHorizontalMargins() }
                active = panel
            }
        }
    }
}
