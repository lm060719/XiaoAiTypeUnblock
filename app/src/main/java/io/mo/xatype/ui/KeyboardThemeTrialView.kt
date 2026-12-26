package io.mo.xatype.ui

import io.mo.xatype.keyboard.drawKeyLegend
import io.mo.xatype.keyboard.BarColor
import io.mo.xatype.keyboard.ToolbarPanelDrawable
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import io.mo.xatype.R
import io.mo.xatype.hooks.KeyboardContrast
import io.mo.xatype.keyboard.KeyboardArtworkColors
import io.mo.xatype.keyboard.KeyboardArtworkDrawing
import io.mo.xatype.keyboard.KeycapCollage
import io.mo.xatype.keyboard.KeycapDrawing
import io.mo.xatype.keyboard.KeycapFill
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapKeys
import io.mo.xatype.keyboard.KeycapLayout
import io.mo.xatype.keyboard.KeycapStyle
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.keyboard.CustomKey
import io.mo.xatype.keyboard.PositionKey
import io.mo.xatype.keyboard.PositionKeyCode
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Keys
import kotlin.math.roundToInt

internal class KeyboardThemeTrialView(
    context: Context,
    private val images: KeycapImages.Cache,
    private val configuration: Configuration,
    private val rows: (KeycapLayout) -> List<List<PositionKey?>>,
    private val sidebarFor: (KeycapLayout) -> List<PositionKey>,
    private val styleFor: (KeycapLayout, PositionKey, Boolean) -> KeycapStyle,
    private val requestCandidates: (KeycapLayout, String, (List<String>) -> Unit) -> Unit
) : LinearLayout(context) {
    data class Configuration(
        val dark: Boolean, val surface: Int, val text: Int, val firstCandidate: Int?, val headerDp: Int,
        val popup: Int?, val popupSelected: Int?, val popupText: Int?, val cornerDp: Int,
        val letterFill: Int, val functionFill: Int, val bottomDp: Int
    )

    private enum class Panel { MAIN, NUMBERS, SYMBOLS }

    private var sidebarKeys = emptyList<PositionKey>()
    private val kit = SettingsKit(context)
    private val colors = KeyboardArtworkColors.forDark(configuration.dark)
    private val density = resources.displayMetrics.density
    private val footer = (KeyboardArtworkDrawing.FOOTER_DP * density).roundToInt()
    private val header = kit.dp(configuration.headerDp)
    private val artworkDrawing = KeyboardArtworkDrawing()
    private val bounds = RectF()
    private val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val grid = Grid()
    private var composition = ""
    private var committed = ""
    private var words = emptyList<String>()
    private var popup: PopupWindow? = null
    private var panel = Panel.MAIN
    private var english = false
    private var upper = false
    private val output = kit.resourceLabel("", R.dimen.settings_title_size, R.color.text_primary).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.START
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    var stickerTouch: ((View, android.view.MotionEvent) -> Boolean)? = null

    private val frame = object : LinearLayout(context) {
        init { orientation = VERTICAL; setWillNotDraw(false) }
        private val stickers = io.mo.xatype.keyboard.StickerDrawing()
        override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean =
            stickerTouch?.invoke(this, event) ?: super.dispatchTouchEvent(event)

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            bounds.set(0f, 0f, width.toFloat(), height.toFloat())
            stickers.draw(canvas, bounds, theme.stickers, images::get)
        }
        override fun onDraw(canvas: Canvas) {
            val artwork = theme.artwork
            if (artwork == null) canvas.drawColor(configuration.surface) else {
                bounds.set(0f, 0f, width.toFloat(), height.toFloat())
                artworkDrawing.draw(canvas, bounds, artwork, images.get(artwork.background.image), colors,
                    header.toFloat(), footer.toFloat(), KeyboardArtworkDrawing.FADE_DP * density)
            }
        }
    }

    var theme = KeycapStyles()
        set(value) {
            val onlyLayers = field.stickers != value.stickers && field.copy(stickers = value.stickers) == value
            field = value
            if (onlyLayers) {
                frame.invalidate()
                return
            }
            grid.refreshKeys()
            frame.invalidate()
            showBar()
        }

    var layout = KeycapLayout.QWERTY
        set(value) {
            if (value == field) return
            flush()
            field = value
            panel = Panel.MAIN
            english = false
            upper = false
            rebuild()
        }

    init {
        orientation = VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(output, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(kit.navRow("清空") {
                composition = ""
                committed = ""
                update()
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        })
        frame.background = GradientDrawable().apply {
            setColor(configuration.surface)
            cornerRadius = configuration.cornerDp * density
        }
        frame.clipToOutline = true
        frame.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, header))
        frame.addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        frame.addView(View(context), LayoutParams(LayoutParams.MATCH_PARENT, footer + kit.dp(configuration.bottomDp)))
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        rebuild()
    }

    private val visibleLayout get() = when {
        panel != Panel.MAIN -> KeycapLayout.OTHER
        english && layout != KeycapLayout.OTHER -> KeycapLayout.QWERTY
        else -> layout
    }
    private val surfaceText get() = if (theme.artwork == null) configuration.text else colors.surfaceInk(configuration.text)
    private val readableComposition get() = when (visibleLayout) {
        KeycapLayout.KEYBOARD18 -> Keyboard18Keys.readable(composition)
        KeycapLayout.KEYBOARD14 -> Keyboard14Keys.readable(composition)
        else -> composition
    }

    private fun rebuild() {
        popup?.dismiss()
        val current = visibleLayout
        val keyRows = if (panel == Panel.SYMBOLS) KeycapKeys.symbolRows() else rows(current)
        sidebarKeys = sidebarFor(current)
        grid.cells = KeycapCollage.cells(current, keyRows, sidebarKeys)
        update()
    }

    private fun update() {
        val raw = composition
        val current = visibleLayout
        words = emptyList()
        grid.refreshKeys()
        showBar()
        if (raw.isNotEmpty()) requestCandidates(current, raw) { result ->
            if (raw == composition && current == visibleLayout && isAttachedToWindow) {
                words = result
                showBar()
            }
        }
    }

    private fun showBar() {
        output.text = (committed + readableComposition).ifEmpty { "试打内容" }
        bar.removeAllViews()
        val colorsByRole = theme.barColors
        if (theme.toolbar.enabled && composition.isEmpty()) {
            bar.background = ToolbarPanelDrawable(theme, density, header.toFloat(), configuration.dark)
        } else bar.setBackgroundColor((if (composition.isEmpty()) colorsByRole[BarColor.BAR] else null)
            ?: colorsByRole[BarColor.TOP] ?: Color.TRANSPARENT)
        if (composition.isEmpty()) {
            bar.addView(barItem(if (english) "英文" else visibleLayout.title).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPaddingRelative(kit.dimen(R.dimen.space_md), 0, 0, 0)
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            for ((label, target) in listOf("123" to Panel.NUMBERS, "符号" to Panel.SYMBOLS)) {
                bar.addView(barItem(label) { openPanel(target) }, LayoutParams(kit.dimen(R.dimen.settings_touch_height), -1))
            }
            return
        }
        val candidates = words.ifEmpty { listOf(readableComposition) }
        for ((index, value) in candidates.withIndex()) {
            bar.addView(barItem(value) { flush(value); update() }.apply {
                val first = colorsByRole[BarColor.FIRST] ?: configuration.firstCandidate?.let {
                    if (theme.artwork == null) it else colors.surfaceInk(it)
                }
                setTextColor(if (index == 0 && first != null) first else colorsByRole[BarColor.WORD] ?: surfaceText)
                val selected = colorsByRole[BarColor.SELECTED]
                val pressed = colorsByRole[BarColor.PRESSED]
                if (selected != null || pressed != null) background = android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(pressed ?: colors.candidateChip))
                    addState(intArrayOf(), android.graphics.drawable.ColorDrawable(if (index == 0) selected ?: Color.TRANSPARENT else Color.TRANSPARENT))
                }
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    private fun barItem(label: String, action: (() -> Unit)? = null) =
        kit.resourceLabel(label, R.dimen.settings_description_size, R.color.text_primary).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(theme.barColors[BarColor.ICON] ?: surfaceText)
            if (action != null) {
                background = kit.selectableBackground()
                setOnClickListener { action() }
            }
        }

    private fun flush(value: String = words.firstOrNull() ?: readableComposition) {
        committed = (committed + value).takeLast(MAX_OUTPUT)
        composition = ""
    }

    private fun openPanel(target: Panel) {
        flush()
        panel = if (panel == target || layout == KeycapLayout.OTHER && target == Panel.NUMBERS) Panel.MAIN else target
        rebuild()
    }

    private fun tap(key: PositionKey) {
        val custom = key.custom
        if (custom is CustomKey.Text) {
            insert(custom.value)
            update()
            return
        }
        when ((custom as? CustomKey.Function)?.id ?: key.id) {
            PositionKeyCode.DELETE -> if (composition.isNotEmpty()) composition = removeLast(composition)
                else committed = removeLast(committed)
            PositionKeyCode.NUMBERS -> { openPanel(Panel.NUMBERS); return }
            PositionKeyCode.SYMBOLS, KeycapKeys.T9_SYMBOLS -> { openPanel(Panel.SYMBOLS); return }
            PositionKeyCode.RETURN -> {
                flush()
                if (panel != Panel.MAIN) { panel = Panel.MAIN; rebuild(); return }
            }
            PositionKeyCode.LANGUAGE -> {
                flush()
                if (panel != Panel.MAIN) { panel = Panel.MAIN; rebuild(); return }
                english = !english
                rebuild()
                return
            }
            PositionKeyCode.SHIFT -> if (composition.isNotEmpty()) appendToken("'") else upper = !upper
            PositionKeyCode.SEPARATOR -> appendToken("'")
            PositionKeyCode.ENTER -> if (composition.isEmpty()) flush("\n") else flush()
            PositionKeyCode.SPACE -> if (composition.isEmpty()) flush(" ") else flush()
            -11 -> composition = ""
            else -> {
                val letter = KeycapKeys.previewLetter(visibleLayout, key)
                if (visibleLayout == KeycapLayout.QWERTY && key.id in '0'.code..'9'.code) insert(key.label)
                else if (!english && visibleLayout != KeycapLayout.OTHER && (letter || visibleLayout == KeycapLayout.STROKE && key.id in '1'.code..'5'.code)) {
                    val token = if (visibleLayout == KeycapLayout.T9 || visibleLayout == KeycapLayout.QWERTY ||
                        visibleLayout == KeycapLayout.KEYBOARD18 || visibleLayout == KeycapLayout.KEYBOARD14)
                        key.id.toChar().toString() else key.label
                    appendToken(token)
                } else insert(if (letter && !upper) key.label.lowercase() else key.label)
            }
        }
        update()
    }

    private fun appendToken(value: String) {
        if (composition.length + value.length <= MAX_COMPOSITION) composition += value
    }

    private fun insert(value: String) {
        flush()
        flush(value)
    }

    private fun removeLast(value: String) = when {
        value.isEmpty() -> value
        else -> value.substring(0, value.offsetByCodePoints(value.length, -1))
    }

    private fun showPopup(anchor: View, key: PositionKey): Boolean {
        val letters = key.label.filter { it in 'A'..'Z' }
        val choices = if (KeycapKeys.previewLetter(visibleLayout, key)) {
            (letters.map { it.lowercase() } + listOfNotNull(key.hint, key.label.firstOrNull()?.takeIf(Char::isDigit)?.toString()) +
                if (letters.length == 1) listOf(letters) else emptyList()).distinct()
        } else if (key.id >= 0) listOf(key.label) else return false
        if (choices.isEmpty()) return false
        popup?.dismiss()
        val (background, selected, ink) = KeyboardArtworkColors.popupColors(colors, configuration.popup,
            configuration.popupSelected, configuration.popupText)
        val radius = kit.dimen(R.dimen.radius_sm).toFloat()
        val content = LinearLayout(context).apply {
            this.background = GradientDrawable().apply { setColor(background); cornerRadius = radius }
            clipToOutline = true
        }
        val size = kit.dimen(R.dimen.settings_touch_height)
        choices.forEachIndexed { index, label ->
            content.addView(barItem(label) {
                insert(label)
                popup?.dismiss()
                update()
            }.apply {
                setTextColor(ink)
                if (index == 0) setBackgroundColor(selected)
            }, LayoutParams(size, size))
        }
        popup = PopupWindow(content, size * choices.size, size, true).apply {
            isOutsideTouchable = true
            elevation = kit.dimen(R.dimen.space_xs).toFloat()
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            showAsDropDown(anchor, 0, -anchor.height - size)
        }
        return true
    }

    override fun onDetachedFromWindow() {
        popup?.dismiss()
        popup = null
        super.onDetachedFromWindow()
    }

    private inner class Grid : ViewGroup(context) {
        var cells: List<KeycapCollage.Cell> = emptyList()
            set(value) {
                field = value
                removeAllViews()
                value.forEach { addView(Key(it)) }
                requestLayout()
            }

        fun refreshKeys() {
            for (index in 0 until childCount) (getChildAt(index) as Key).refresh()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = maxOf((width / KeycapCollage.ASPECT_RATIO).roundToInt(),
                kit.dimen(R.dimen.settings_touch_height) * 4)
            setMeasuredDimension(width, height)
            cells.forEachIndexed { index, cell ->
                getChildAt(index).measure(exact((width * cell.right).roundToInt() - (width * cell.left).roundToInt()),
                    exact((height * cell.bottom).roundToInt() - (height * cell.top).roundToInt()))
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            cells.forEachIndexed { index, cell ->
                getChildAt(index).layout((width * cell.left).roundToInt(), (height * cell.top).roundToInt(),
                    (width * cell.right).roundToInt(), (height * cell.bottom).roundToInt())
            }
        }

        private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    }

    private inner class Key(private val cell: KeycapCollage.Cell) : AppCompatTextView(this@KeyboardThemeTrialView.context) {
        private val drawing = KeycapDrawing()
        private val area = RectF()
        private var resolved = KeycapStyle()
        private var continuousSidebar = false
        private val key get() = if (visibleLayout == KeycapLayout.QWERTY && cell.key.id == PositionKeyCode.SHIFT &&
            composition.isNotEmpty()) cell.key.copy(id = PositionKeyCode.SEPARATOR, label = "分词", spokenLabel = "分词")
            else cell.key

        init {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.settings_description_size))
            setOnClickListener {
                if (cell.sidebar) {
                    insert(key.label)
                    update()
                } else tap(key)
            }
            setOnLongClickListener { showPopup(this, key) }
        }

        fun refresh() {
            val letter = KeycapKeys.previewLetter(visibleLayout, key)
            val base = styleFor(visibleLayout, key, cell.sidebar)
            val joinSlices = cell.sidebar && visibleLayout == KeycapLayout.T9 &&
                sidebarKeys != KeycapKeys.t9Sidebar && theme.t9SidebarBackground != null
            continuousSidebar = cell.sidebar && (theme.continuousSidebar(visibleLayout) || joinSlices)
            val style = if (joinSlices) base.copy(background = theme.sidebarPanel(visibleLayout).background) else base
            resolved = theme.artwork?.keyStyle(style) ?: style
            contentDescription = key.spokenLabel
            text = if (!cell.sidebar && english && letter && !upper) key.label.lowercase() else key.label
            invalidate()
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            area.set(0f, 0f, width.toFloat(), height.toFloat())
            if (area.isEmpty) return
            val native = if (KeycapKeys.previewLetter(visibleLayout, key)) configuration.letterFill else configuration.functionFill
            val fill = if (isPressed) resolved.pressed?.takeUnless { it.fill == KeycapFill.NATIVE } else null
            val style = if (fill == null) resolved else resolved.copy(background = fill)
            val bitmap = images.get(style.background?.image)
            val surface = if (theme.artwork == null) configuration.surface else colors.base
            val baseColor = drawing.labelColor(style, bitmap, native, surface, configuration.text)
            val color = style.mainColor ?: baseColor
            if (continuousSidebar) {
                drawing.sidebarFill(canvas, area, sidebarKeys.indexOf(key), style, bitmap, native, sidebarKeys.size)
            } else {
                drawing.geometry(area, style.shape, if (cell.sidebar) 0f else kit.dimen(R.dimen.radius_sm).toFloat())
                drawing.fill(canvas, style.background, bitmap, native)
            }
            if (isPressed) drawing.feedback(canvas, resolved.background, 1f, color)
            if (isPressed && fill == null) drawing.pressHighlight(canvas, color, 1f)
            if (drawKeyLegend(canvas, area, style.label, text.toString(), baseColor, images.get(style.label?.icon), color)) return
            val ink = paint
            val label = TextUtils.ellipsize(text, ink, width.toFloat(), TextUtils.TruncateAt.END).toString()
            ink.textAlign = Paint.Align.CENTER
            val baseline = area.centerY() - (ink.ascent() + ink.descent()) / 2
            if (style.label?.outline == true) {
                ink.style = Paint.Style.STROKE
                ink.strokeWidth = 1.6f * density
                ink.color = if (KeyboardContrast.isDark(color)) Color.WHITE else Color.BLACK
                canvas.drawText(label, area.centerX(), baseline, ink)
                ink.style = Paint.Style.FILL
            }
            ink.color = color
            canvas.drawText(label, area.centerX(), baseline, ink)
            ink.textAlign = Paint.Align.LEFT
        }
    }

    private companion object {
        const val MAX_COMPOSITION = 24
        const val MAX_OUTPUT = 256
    }
}
