package io.mo.xatype.ui

import io.mo.xatype.keyboard.Sidebar
import io.mo.xatype.keyboard.drawKeyLegend
import android.view.MotionEvent
import io.mo.xatype.keyboard.SymbolColor
import io.mo.xatype.keyboard.BarColor
import io.mo.xatype.keyboard.ToolbarIcon
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.AppCompatTextView
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.toColorInt
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import io.mo.xatype.R
import io.mo.xatype.config.AppearanceProfiles
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardArtwork
import io.mo.xatype.keyboard.KeycapBackground
import io.mo.xatype.keyboard.KeycapCollage
import io.mo.xatype.keyboard.KeycapContour
import io.mo.xatype.keyboard.KeySticker
import io.mo.xatype.keyboard.Finish
import io.mo.xatype.keyboard.PressEffect
import io.mo.xatype.keyboard.KeycapDrawing
import io.mo.xatype.keyboard.KeycapEdges
import io.mo.xatype.keyboard.KeycapFill
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapInsets
import io.mo.xatype.keyboard.KeycapKeys
import io.mo.xatype.keyboard.KeycapLabel
import io.mo.xatype.keyboard.KeycapLayout
import io.mo.xatype.keyboard.KeycapOutline
import io.mo.xatype.keyboard.KeycapShape
import io.mo.xatype.keyboard.KeycapStyle
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.keyboard.KeycapText
import io.mo.xatype.keyboard.PositionKey
import io.mo.xatype.keyboard.PositionKeyCode
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class KeycapEditorActivity : SettingsActivity() {
    private enum class Section(val title: String) { SHAPE("形状"), BACKGROUND("背景"), LABEL("字标") }
    private data class Target(val id: String, val name: String, val letter: Boolean) {
        val group get() = id == KeycapStyles.LETTERS || id == KeycapStyles.FUNCTIONS
    }
    private data class CollageDraft(val layout: KeycapLayout, val image: String, val framing: KeycapCollage.Framing)

    private val hideHints get() = prefs.getBoolean(ConfigManager.KEY_HIDE_KEY_HINTS, false)
    private val prefs by lazy { ConfigManager.getLocalPrefs(this) }
    private var dark = false
    private val profile get() = AppearanceProfiles.forProfile(prefs, dark)
    private val kit by lazy { SettingsKit(this) }
    private val images by lazy { KeycapImages.Cache(this) }
    private val importer by lazy { ViewModelProvider(this)[ImageImport::class.java] }
    private val sidebar get() = Target(KeycapStyles.sidebarId(layout), "左侧符号栏", false)
    private val symbolGrid = Target(KeycapStyles.SYMBOL_GRID, "符号键", true)
    private val symbolRail = Target(KeycapStyles.SYMBOL_RAIL, "分类与功能键", false)
    private val letters = Target(KeycapStyles.LETTERS, "字母键", true)
    private val functions = Target(KeycapStyles.FUNCTIONS, "功能键", false)
    private var layout = KeycapLayout.QWERTY
    private var editingSymbols = false
    private var professional = false
    private lateinit var toolbar: Toolbar
    private lateinit var profileTabs: LinearLayout
    private lateinit var modeTabs: LinearLayout
    private lateinit var themeOptions: LinearLayout
    private var target = letters
    private var section = Section.SHAPE
    private var selectingShapes = false
    private val shapeSelection = linkedMapOf<String, Target>()
    private var pressed = false
    private var linked = true
    private var dirty = false
    private var needsRestart = false
    private var pickerTarget: String? = null
    private var pickerPressed = false
    private var collageDraft: CollageDraft? = null
    private var collageDialog: EditorDialog? = null
    private var contourEditor: KeycapContourEditor? = null
    private var contourDialog: EditorDialog? = null
    private var styles = KeycapStyles()
    private data class Draft(val theme: KeycapStyles, val legacy: Map<Boolean, KeycapBackground?>, val dirty: Boolean)
    private val undo = ArrayDeque<Draft>()
    private val redo = ArrayDeque<Draft>()
    private var copied: KeycapStyle? = null
    private lateinit var history: LinearLayout
    private var dragging = false
    private var recorded = false

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            dragging = true
            recorded = false
        }
        return try { super.dispatchTouchEvent(event) } finally {
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP ||
                event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) dragging = false
        }
    }

    private fun snapshot() = Draft(styles, legacyEdits.toMap(), dirty)

    private fun remember() {
        if (dragging && recorded) return
        recorded = true
        if (undo.size >= 30) undo.removeFirst()
        undo.addLast(snapshot())
        redo.clear()
    }

    private fun restore(from: ArrayDeque<Draft>, to: ArrayDeque<Draft>) {
        val draft = from.removeLastOrNull() ?: return
        to.addLast(snapshot())
        styles = draft.theme
        legacyEdits.clear()
        legacyEdits.putAll(draft.legacy)
        dirty = draft.dirty
        refreshApply()
        showPanel()
    }

    private fun refreshHistory() {
        val enabled = listOf(undo.isNotEmpty(), redo.isNotEmpty(), !selectingShapes, copied != null && !selectingShapes)
        enabled.forEachIndexed { i, active ->
            history.getChildAt(i).apply { isEnabled = active; alpha = if (active) 1f else .35f }
        }
    }
    private val legacyEdits = mutableMapOf<Boolean, KeycapBackground?>()
    private lateinit var groupButtons: LinearLayout
    private lateinit var keyboard: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var selection: TextView
    private lateinit var layoutValue: TextView
    private lateinit var preview: KeycapEditorPreview
    private lateinit var apply: Button
    private lateinit var backdropValue: TextView
    private lateinit var coverValue: TextView
    private val tiles = mutableListOf<Tile>()

    private val photo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = pickerTarget
        if (uri == null || id == null) {
            pickerTarget = null
        } else {
            importer.import(this, uri, id, pickerPressed)
            showPanel()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppearanceProfiles.initialize(prefs)
        dark = savedInstanceState?.getBoolean("dark")
            ?: intent.getBooleanExtra(AppearanceProfiles.EXTRA_DARK, false)
        professional = savedInstanceState?.getBoolean("professional")
            ?: getPreferences(MODE_PRIVATE).getBoolean("professional", false)
        styles = KeycapStyles.decode(savedInstanceState?.getString("draft") ?:
            profile.getString(ConfigManager.KEY_KEYCAP_STYLES, "").orEmpty())
        dirty = savedInstanceState?.containsKey("draft") == true
        savedInstanceState?.getBooleanArray("legacyEdits")?.forEach { letter ->
            val id = if (letter) KeycapStyles.LETTERS else KeycapStyles.FUNCTIONS
            legacyEdits[letter] = styles.get(id).background?.takeIf { it.fill == KeycapFill.SOLID }
        }
        editingSymbols = savedInstanceState?.getBoolean("editingSymbols") ?: false
        layout = savedInstanceState?.getString("layout")?.let(KeycapLayout::valueOf) ?: layout
        section = savedInstanceState?.getString("section")?.let(Section::valueOf) ?: section
        target = savedInstanceState?.getString("target")?.let(::findTarget) ?: letters
        selectingShapes = savedInstanceState?.getBoolean("selectingShapes") ?: false
        savedInstanceState?.getStringArrayList("shapeSelection").orEmpty().mapNotNull(::findTarget)
            .filter { !it.group && it.id.startsWith("${layout.name}:") }
            .associateByTo(shapeSelection, Target::id)
        pressed = savedInstanceState?.getBoolean("pressed") ?: false
        linked = savedInstanceState?.getBoolean("linked", true) ?: true
        needsRestart = savedInstanceState?.getBoolean("restart") ?: false
        pickerTarget = savedInstanceState?.getString("picker")
        pickerPressed = savedInstanceState?.getBoolean("pickerPressed") ?: false
        savedInstanceState?.getBundle("collage")?.let { saved ->
            val name = saved.getString("layout") ?: return@let
            val image = saved.getString("image") ?: return@let
            collageDraft = CollageDraft(KeycapLayout.valueOf(name), image, KeycapCollage.Framing(
                saved.getBoolean("full"), saved.getInt("zoom"), saved.getInt("x"), saved.getInt("y")
            ))
        }
        if (needsRestart) setResult(RESULT_OK)

        val root = column().apply { setBackgroundColor(kit.color(R.color.background_light)) }
        toolbar = Toolbar(this).apply {
            title = "键盘主题"
            subtitle = if (dark) "深色配置" else "浅色配置"
            setTitleTextColor(kit.color(R.color.text_primary))
            setSubtitleTextColor(kit.color(R.color.text_secondary))
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(kit.color(R.color.text_primary))
            navigationContentDescription = "返回"
            setNavigationOnClickListener { closeEditor() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        val side = kit.dimen(R.dimen.space_lg)
        val body = column().apply { setPadding(side, 0, side, side) }
        root.addView(NestedScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))

        profileTabs = tabGroup()
        body.addView(profileTabs, spaced())
        modeTabs = tabGroup()
        body.addView(modeTabs, spaced())
        themeOptions = column()
        body.addView(themeOptions, spaced())
        groupButtons = tabGroup()
        body.addView(groupButtons, spaced())
        keyboard = kit.card().apply {
            val padding = kit.dimen(R.dimen.space_xs)
            setPadding(padding, padding, padding, padding)
            backgroundTintList = ColorStateList.valueOf(surface())
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (::preview.isInitialized) refreshPreview()
            }
        }
        body.addView(keyboard, spaced())
        selection = kit.resourceLabel("", R.dimen.settings_title_size, R.color.text_primary, bold = true)
            .apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        body.addView(selection, spaced())
        tabs = tabGroup()
        body.addView(tabs, spaced())
        history = LinearLayout(this).apply {
            addView(tab("撤销", false) { restore(undo, redo) }, weighted())
            addView(tab("重做", false) { restore(redo, undo) }, weighted())
            addView(tab("复制", false) { copied = effective(target); refreshHistory() }, weighted())
            addView(tab("粘贴", false) { copied?.let { update(target, it); showPanel() } }, weighted())
        }
        body.addView(history)
        preview = KeycapEditorPreview(this, images).apply {
            changeCorner = { index, value -> changeShape { shape ->
                val updated = if (linked) KeycapEdges.all(value) else cornersWith(shape, index, value)
                shape.copy(corners = updated)
            } }
            changeCrop = { x, y, zoom -> changeBackground { it.copy(x = x, y = y, zoom = zoom) } }
            finishGesture = { showPanel() }
        }
        body.addView(preview, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.keycap_edit_preview_height)))
        panel = column()
        body.addView(panel)

        val footer = column().apply { setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_sm)) }
        apply = Button(this).apply {
            text = "应用并重启输入法"
            isAllCaps = false
            setTextColor(kit.color(R.color.on_primary))
            kit.primaryButton(this)
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnClickListener {
                if (!commitDraft()) return@setOnClickListener
                isEnabled = false
                ImeRestarter.restart(this@KeycapEditorActivity) { success ->
                    if (success) {
                        needsRestart = false
                        setResult(RESULT_CANCELED)
                    }
                    if (!isDestroyed) refreshApply()
                }
            }
        }
        footer.addView(apply, LinearLayout.LayoutParams(-1, -2))
        root.addView(footer)
        setContentView(root)
        SettingsWindow.applyPage(window, root, toolbar, footer, onBack = ::closeEditor)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = closeEditor()
        })
        showMode()
        showKeyboard()
        showPanel()
        collageDraft?.let(::showCollage)
        savedInstanceState?.getIntArray("contourDraft")?.let { points ->
            preview.post { if (!isFinishing && !isDestroyed) showContour(KeycapContour.fromCoordinates(points)) }
        }

        importer.result.observe(this) { result ->
            if (result == null) return@observe
            pickerTarget = null
            importer.result.value = null
            val collage = collageLayout(result.target)
            val chosen = if (collage == null) findTarget(result.target.removePrefix("_icon:")) else null
            val icon = ToolbarIcon.entries.firstOrNull { result.target == "_toolbar:$it" }
            if (result.image != null && icon != null) {
                changeTheme(styles.copy(toolbarIcons = styles.toolbarIcons + (icon to result.image)))
                showToolbarIcons()
            } else if (result.image != null && collage != null) {
                showCollage(CollageDraft(collage, result.image, KeycapCollage.Framing()))
            } else if (result.image != null && result.target == BACKDROP_TARGET) {
                val background = KeycapBackground(KeycapFill.IMAGE, image = result.image)
                changeTheme(styles.copy(artwork = styles.artwork?.copy(background = background) ?: KeyboardArtwork(background)))
                showArtwork()
            } else if (result.image != null && result.target == "_sticker" && styles.stickers.size < KeySticker.LIMIT) {
                changeTheme(styles.copy(stickers = styles.stickers + KeySticker(result.image)))
                showStickers()
            } else if (result.image != null && result.target == COVER_TARGET) {
                changeTheme(styles.copy(cover = result.image))
            } else if (result.image != null && chosen != null) {
                if (result.target.startsWith("_icon:")) {
                    val label = effective(chosen).label ?: KeycapLabel()
                    update(chosen, styles.get(chosen.id).copy(label = label.copy(icon = result.image, hidden = false)))
                } else applyImage(chosen, result.image, result.pressed)
                SettingsKit.confirmHaptic(preview)
            } else {
                Toast.makeText(this, result.error ?: "无法保存键帽图片", Toast.LENGTH_LONG).show()
            }
            showPanel()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (dirty) {
            outState.putString("draft", styles.encode())
            outState.putBooleanArray("legacyEdits", legacyEdits.keys.toBooleanArray())
        }
        outState.putBoolean("dark", dark)
        outState.putBoolean("editingSymbols", editingSymbols)
        outState.putString("layout", layout.name)
        outState.putBoolean("professional", professional)
        outState.putString("section", section.name)
        outState.putString("target", target.id)
        outState.putBoolean("selectingShapes", selectingShapes)
        outState.putStringArrayList("shapeSelection", ArrayList(shapeSelection.keys))
        outState.putBoolean("pressed", pressed)
        outState.putBoolean("linked", linked)
        contourEditor?.let { outState.putIntArray("contourDraft", it.contour.coordinates()) }
        outState.putBoolean("restart", needsRestart)
        outState.putString("picker", pickerTarget)
        outState.putBoolean("pickerPressed", pickerPressed)
        collageDraft?.let { draft ->
            outState.putBundle("collage", Bundle().apply {
                putString("layout", draft.layout.name)
                putString("image", draft.image)
                putBoolean("full", draft.framing.fullImage)
                putInt("zoom", draft.framing.zoom)
                putInt("x", draft.framing.x)
                putInt("y", draft.framing.y)
            })
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        contourDialog?.dismiss()
        collageDialog?.setOnDismissListener(null)
        collageDialog?.dismiss()
        super.onDestroy()
    }

    private fun closeEditor() {
        if (!dirty) {
            finish()
            return
        }
        EditorDialog(kit, "放弃修改？", message = "退出后，未应用的修改将丢失。",
            confirm = "放弃修改", cancel = "继续编辑", destructive = true) { finish() }.show()
    }

    private fun trialView(): KeyboardThemeTrialView {
        fun previewFill(letter: Boolean): Int {
            val legacy = effective(if (letter) letters else functions).background?.takeIf { it.fill == KeycapFill.SOLID }
            return legacy?.let { io.mo.xatype.hooks.BackgroundOpacity.argb(it.color, it.opacity) } ?: nativeFill(letter)
        }
        val config = KeyboardThemeTrialView.Configuration(dark, surface(), defaultText(),
            readColor(ConfigManager.KEY_CANDIDATE_TEXT_COLOR),
            if (prefs.getBoolean(ConfigManager.KEY_TOOLBAR_HEIGHT_ENABLED, false))
                prefs.getInt(ConfigManager.KEY_TOOLBAR_HEIGHT, ConfigManager.TOOLBAR_HEIGHT_DEFAULT)
            else ConfigManager.TOOLBAR_HEIGHT_DEFAULT,
            readColor(ConfigManager.KEY_KEY_POPUP_BACKGROUND), readColor(ConfigManager.KEY_KEY_POPUP_SELECTED),
            readColor(ConfigManager.KEY_KEY_POPUP_TEXT), profile.getInt(ConfigManager.KEY_CORNER_RADIUS, 16),
            previewFill(true), previewFill(false),
            if (prefs.getBoolean(ConfigManager.KEY_BOTTOM_SPACING_ENABLED, false))
                prefs.getInt(ConfigManager.KEY_BOTTOM_SPACING, 0) / 4 else 0)
        var query: Job? = null
        return KeyboardThemeTrialView(this, images, config, ::layoutRows, ::sidebarPreviewKeys, { current, key, sidebar ->
            val item = keyTarget(key, current)
            val style = if (sidebar) styles.sidebarCell(item.id, current) else if (styles.artwork == null) effective(item)
            else styles.resolve(item.id, item.letter)
            style.withoutHints(hideHints)
        }) { layout, raw, callback ->
            query?.cancel()
            query = lifecycleScope.launch {
                val app = applicationContext
                val candidates = withContext(Dispatchers.Default) {
                    runCatching { ThemeTrialCandidates.load(app).words(layout, raw) }.getOrDefault(emptyList())
                }
                callback(candidates)
            }
        }.apply {
            theme = styles
            layout = this@KeycapEditorActivity.layout
        }
    }

    private fun showTrial() {
        val content = column()
        val board = trialView()
        val value = kit.rowValue(board.layout.title)
        content.addView(kit.navRow("试打布局", value = value) {
            options("试打布局", KeycapLayout.entries.map(KeycapLayout::title), board.layout.ordinal) { index ->
                board.layout = KeycapLayout.entries[index]
                value.text = board.layout.title
            }
        })
        content.addView(board)
        EditorDialog(kit, "试打主题", content).show()
    }

    private fun showCover() {
        val explicit = styles.cover
        val bitmap = images.get(explicit ?: styles.artwork?.background?.image)
        val status = when {
            bitmap == null && explicit != null -> "封面加载失败，请重新选择图片"
            bitmap == null -> "尚未设置封面"
            explicit == null -> "当前使用整盘底图作为封面"
            else -> "当前使用自选图片作为封面"
        }
        val preview = column().apply {
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, 0, side, 0)
            addView(ImageView(this@KeycapEditorActivity).apply {
                background = kit.rounded(R.color.background_light)
                clipToOutline = true
                if (bitmap != null) {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(bitmap)
                } else {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setImageResource(R.drawable.ic_editor_cover)
                    setColorFilter(kit.color(R.color.text_secondary))
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.keycap_edit_preview_height)))
            addView(kit.resourceLabel(status, R.dimen.settings_description_size, R.color.text_secondary).apply {
                gravity = Gravity.CENTER
            }, spaced())
        }
        val dialog = EditorDialog(kit, "主题封面", preview,
            confirm = if (explicit == null) "选择图片" else "更换图片", cancel = "取消") {
            chooseImage(COVER_TARGET, false)
        }
        if (explicit != null) dialog.removeAction("清除封面") { changeTheme(styles.copy(cover = null)) }
        dialog.show()
    }

    private fun showToolbarIcons() {
        val content = column()
        val dialog = EditorDialog(kit, "自定义工具栏图标", content)
        for (icon in ToolbarIcon.entries) {
            val image = styles.toolbarIcons[icon]
            fun pick() {
                dialog.dismiss()
                chooseImage("_toolbar:$icon", false)
            }
            val row = kit.navRow(icon.title) {
                if (image == null) pick()
                else EditorDialog(kit, icon.title, confirm = "更换图标", onConfirm = ::pick,
                    cancel = "恢复默认", onCancelButton = {
                        changeTheme(styles.copy(toolbarIcons = styles.toolbarIcons - icon))
                        dialog.dismiss()
                        showToolbarIcons()
                    }).show()
            }
            if (image != null) {
                val size = kit.dimen(R.dimen.settings_touch_height)
                row.addView(ImageView(this).apply {
                    setImageBitmap(images.get(image))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(size / 5, size / 5, size / 5, size / 5)
                }, row.childCount - 1, LinearLayout.LayoutParams(size, size))
            }
            content.addView(row)
        }
        dialog.show()
    }

    private fun symbolPreview() = object : View(this@KeycapEditorActivity) {
        init { contentDescription = "符号面板预览" }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        val drawing = KeycapDrawing()
        val rect = RectF()
        val samples = listOf("常用", "@", "⑥", "⑤", "、", "中文", "《", "：", "—", "④", "返回", "③", "②", "？", "=")
        val legends = arrayOfNulls<KeycapLabel>(samples.size)
        val defaultLabel = KeycapLabel()
        var lastGrid: KeycapStyle? = null
        var lastRail: KeycapStyle? = null

        override fun onDraw(canvas: Canvas) {
            val colors = styles.symbolColors
            val gap = kit.dp(4).toFloat()
            val radius = gap * 1.5f
            val w = (width - 3 * gap) / 5
            val h = (height - 2 * gap) / 3
            val grid = w + 2 * gap
            paint.color = colors[SymbolColor.PANEL] ?: surface()
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 2 * gap, 2 * gap, paint)
            paint.color = colors[SymbolColor.SIDEBAR] ?: readColor(ConfigManager.KEY_FUNCTION_KEYCAP_COLOR)
                ?: if (dark) 0xff383840.toInt() else 0xffe3e9ee.toInt()
            canvas.drawRoundRect(gap, gap, grid - gap, 2 * h + gap, radius, radius, paint)
            canvas.drawRoundRect(gap, 2 * h + 2 * gap, grid - gap, height - gap, radius, radius, paint)
            paint.color = colors[SymbolColor.GRID] ?: readColor(ConfigManager.KEY_LETTER_KEYCAP_COLOR)
                ?: if (dark) 0xff303034.toInt() else Color.WHITE
            canvas.drawRoundRect(grid, gap, width - gap, height - gap, radius, radius, paint)
            paint.color = colors[SymbolColor.DIVIDER] ?: if (dark) 0x30ffffff else 0x18000000
            for (i in 1..3) canvas.drawLine(grid + i * w, gap, grid + i * w, height - gap, paint)
            for (i in 1..2) canvas.drawLine(grid, gap + i * h, width - gap, gap + i * h, paint)
            val ink = colors[SymbolColor.TEXT] ?: defaultText()
            val gridStyle = styles.get(symbolGrid.id)
            val railStyle = styles.get(symbolRail.id)
            samples.forEachIndexed { i, text ->
                val rail = i % 5 == 0
                val left = if (rail) gap else grid + (i % 5 - 1) * w
                val top = gap + i / 5 * h
                rect.set(left, top, left + w, top + h)
                val style = if (rail) railStyle else gridStyle
                val image = images.get(style.background?.image)
                val native = colors[if (rail) SymbolColor.SIDEBAR else SymbolColor.GRID] ?: nativeFill(!rail)
                val color = drawing.symbolCell(canvas, rect, style, image, native, surface(), ink)
                if (style != (if (rail) lastRail else lastGrid)) {
                    legends[i] = if (style.label != null || style.background != null)
                        (style.label ?: defaultLabel).copy(text = text) else null
                }
                if (!drawKeyLegend(canvas, rect, legends[i], text, color, null)) {
                    paint.color = color
                    paint.textSize = minOf(kit.dp(15).toFloat(), w * 0.4f)
                    canvas.drawText(text, rect.centerX(), rect.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
                }
            }
            lastGrid = gridStyle
            lastRail = railStyle
        }
    }

    private fun showSymbolColors() {
        fun label(color: Int?) = when (color) {
            null -> "默认"
            0 -> "透明"
            else -> hex(color)
        }
        for (role in SymbolColor.entries) {
            val value = kit.rowValue(label(styles.symbolColors[role]))
            fun update(color: Int?) {
                val colors = if (color == null) styles.symbolColors - role else styles.symbolColors + (role to color)
                changeTheme(styles.copy(symbolColors = colors))
                value.text = label(color)
            }
            panel.addView(kit.navRow(role.title, value = value) {
                val current = styles.symbolColors[role]
                val actions = mutableListOf("更改颜色", "恢复默认")
                if (role != SymbolColor.TEXT) actions.add("透明")
                options(role.title, actions, -1) {
                    when (it) {
                        0 -> chooseColor(current ?: if (role == SymbolColor.TEXT) defaultText() else surface()) { update(it) }
                        1 -> update(null)
                        2 -> update(0)
                    }
                }
            })
        }
    }

    private fun showBarColors() {
        val board = trialView()
        val content = column().apply {
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, 0, side, 0)
            addView(board)
        }
        val controls = column()
        fun updatePanel(panel: io.mo.xatype.keyboard.ToolbarPanel) {
            changeTheme(styles.copy(toolbar = panel))
            board.theme = styles
            controls.visibility = if (panel.enabled) View.VISIBLE else View.GONE
        }
        content.addView(kit.switchRow("悬浮工具栏底板", styles.toolbar.enabled) {
            updatePanel(styles.toolbar.copy(enabled = it))
        }.view)
        controls.visibility = if (styles.toolbar.enabled) View.VISIBLE else View.GONE
        content.addView(controls)
        fun dimension(label: String, initial: Int, max: Int, update: (Int) -> Unit) {
            val title = kit.resourceLabel("$label $initial dp", R.dimen.settings_description_size, R.color.text_secondary)
            controls.addView(title, spaced())
            controls.addView(kit.seekBar(max, initial, label).apply {
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = SettingsKit.tickHaptic(bar)
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        title.text = "$label $progress dp"
                        update(progress)
                    }
                })
            }, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.settings_touch_height)))
        }
        dimension("圆角", styles.toolbar.radius, 32) { updatePanel(styles.toolbar.copy(radius = it)) }
        dimension("左右边距", styles.toolbar.horizontal, 16) { updatePanel(styles.toolbar.copy(horizontal = it)) }
        dimension("上下边距", styles.toolbar.vertical, 12) { updatePanel(styles.toolbar.copy(vertical = it)) }
        dimension("阴影", styles.toolbar.shadow, 8) { updatePanel(styles.toolbar.copy(shadow = it)) }
        for (key in BarColor.entries) {
            val value = kit.rowValue(styles.barColors[key]?.let(::hex) ?: "默认")
            fun update(color: Int?) {
                val colors = if (color == null) styles.barColors - key else styles.barColors + (key to color)
                changeTheme(styles.copy(barColors = colors))
                value.text = color?.let(::hex) ?: "默认"
                board.theme = styles
            }
            content.addView(kit.navRow(key.title, value = value) {
                val current = styles.barColors[key]
                val ink = key in listOf(BarColor.ICON, BarColor.WORD, BarColor.FIRST)
                fun pick() = chooseColor(current ?: if (ink) defaultText() else surface()) { update(it) }
                if (current == null) pick() else options(key.title, listOf("更改颜色", "恢复默认"), -1) {
                    if (it == 0) pick() else update(null)
                }
            })
        }
        EditorDialog(kit, "工具栏与候选栏", content).show()
    }

    private fun showStickers(selected: Int = styles.stickers.lastIndex) {
        val layers = styles.stickers
        if (layers.isEmpty()) {
            chooseImage("_sticker", false)
            return
        }
        val index = selected.coerceIn(layers.indices)
        val layer = layers[index]
        val board = trialView()
        val content = column().apply {
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, 0, side, 0)
            addView(board)
        }
        val dialog = EditorDialog(kit, "贴纸图层", content)
        fun change(transform: (KeySticker) -> KeySticker) {
            val current = styles.stickers.toMutableList()
            current[index] = transform(current[index])
            changeTheme(styles.copy(stickers = current))
            board.theme = styles
        }
        fun replace(items: List<KeySticker>, next: Int) {
            changeTheme(styles.copy(stickers = items))
            dialog.dismiss()
            if (items.isNotEmpty()) showStickers(next)
        }
        val controls = mutableListOf<SeekBar>()
        fun slider(name: String, value: Int, range: IntRange, transform: (KeySticker, Int) -> KeySticker) {
            val suffix = if (name == "旋转") "°" else "%"
            val label = kit.resourceLabel("$name  $value$suffix", R.dimen.settings_description_size, R.color.text_secondary)
            content.addView(label, spaced())
            content.addView(kit.seekBar(range.last - range.first, value - range.first, name).apply {
                controls.add(this)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) { dragging = true; recorded = false }
                    override fun onStopTrackingTouch(bar: SeekBar) { dragging = false; SettingsKit.tickHaptic(bar) }
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        val n = progress + range.first
                        label.text = "$name  $n$suffix"
                        if (fromUser) change { transform(it, n) }
                    }
                })
            }, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.settings_touch_height)))
        }
        content.addView(kit.navRow("当前图层", value = kit.rowValue("${index + 1} / ${layers.size}")) {
            options("图层", layers.indices.map { "贴纸 ${it + 1}" }, index) { dialog.dismiss(); showStickers(it) }
        })
        if (layers.size < KeySticker.LIMIT) content.addView(kit.navRow("添加贴纸") {
            dialog.dismiss()
            chooseImage("_sticker", false)
        })
        slider("水平位置", layer.x, 0..100) { s, v -> s.copy(x = v) }
        slider("垂直位置", layer.y, 0..100) { s, v -> s.copy(y = v) }
        slider("缩放", layer.size, 5..150) { s, v -> s.copy(size = v) }
        slider("旋转", layer.angle, -180..180) { s, v -> s.copy(angle = v) }
        slider("不透明度", layer.opacity, 0..100) { s, v -> s.copy(opacity = v) }
        var startX = 0f
        var startY = 0f
        var start = layer
        var span = 0f
        board.stickerTouch = { view, event ->
            fun distance() = kotlin.math.hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.parent.requestDisallowInterceptTouchEvent(true)
                    dragging = true
                    recorded = false
                    startX = event.x
                    startY = event.y
                    start = styles.stickers[index]
                    span = 0f
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2) {
                    span = distance().coerceAtLeast(1f)
                    start = styles.stickers[index]
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount == 2 && span > 0f) {
                        val size = (start.size * distance() / span).roundToInt().coerceIn(5, 150)
                        change { it.copy(size = size) }
                        controls[2].progress = size - 5
                    } else if (event.pointerCount == 1 && span == 0f) {
                        val x = (start.x + 100 * (event.x - startX) / view.width).roundToInt().coerceIn(0, 100)
                        val y = (start.y + 100 * (event.y - startY) / view.height).roundToInt().coerceIn(0, 100)
                        change { it.copy(x = x, y = y) }
                        controls[0].progress = x
                        controls[1].progress = y
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    view.parent.requestDisallowInterceptTouchEvent(false)
                }
            }
            true
        }
        content.addView(kit.switchRow("水平翻转", layer.flipX) { v -> change { it.copy(flipX = v) } }.view)
        content.addView(kit.switchRow("垂直翻转", layer.flipY) { v -> change { it.copy(flipY = v) } }.view)
        fun move(to: Int) {
            val items = styles.stickers.toMutableList()
            items.add(to, items.removeAt(index))
            replace(items, to)
        }
        if (index < layers.lastIndex) content.addView(kit.navRow("上移一层") { move(index + 1) })
        if (index > 0) content.addView(kit.navRow("下移一层") { move(index - 1) })
        if (layers.size < KeySticker.LIMIT) content.addView(kit.navRow("复制图层") {
            replace(styles.stickers + styles.stickers[index], layers.size)
        })
        content.addView(kit.navRow("删除图层") {
            replace(styles.stickers.filterIndexed { i, _ -> i != index }, index)
        })
        dialog.show()
    }

    private fun showArtwork() {
        val artwork = styles.artwork
        if (artwork == null) {
            chooseImage(BACKDROP_TARGET, false)
            return
        }
        val content = column().apply {
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, 0, side, 0)
        }
        val board = trialView()
        content.addView(board)
        fun update(change: (KeyboardArtwork) -> KeyboardArtwork) {
            val current = styles.artwork ?: return
            changeTheme(styles.copy(artwork = change(current)))
            board.theme = styles
        }
        content.addView(kit.switchRow("裁切填满键盘", artwork.background.fillBounds) { enabled ->
            update { it.copy(background = it.background.copy(fillBounds = enabled)) }
        }.view)
        fun slider(label: String, initial: Int, range: IntRange, onChange: (Int) -> Unit) {
            val title = kit.resourceLabel("$label $initial%", R.dimen.settings_description_size, R.color.text_secondary)
            content.addView(title, spaced())
            content.addView(kit.seekBar(range.last - range.first, initial - range.first, label).apply {
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar) = SettingsKit.tickHaptic(bar)
                    override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val value = progress + range.first
                        title.text = "$label $value%"
                        onChange(value)
                    }
                })
            }, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.settings_touch_height)))
        }
        if (professional) {
            slider("未单独设置的键帽不透明度", artwork.keyOpacity, 0..100) { value -> update { it.copy(keyOpacity = value) } }
            slider("已设置的键帽背景不透明度", artwork.overlayOpacity, 0..100) { value ->
                update { it.copy(overlayOpacity = value) }
            }
        } else {
            slider("键帽不透明度", artwork.keyOpacity, 0..100) { value ->
                update { it.copy(keyOpacity = value, overlayOpacity = value) }
            }
        }
        slider("图片不透明度", artwork.background.opacity, 0..100) { value ->
            update { it.copy(background = it.background.copy(opacity = value)) }
        }
        slider("缩放", artwork.background.zoom, 100..400) { value ->
            update { it.copy(background = it.background.copy(zoom = value)) }
        }
        slider("水平位置", artwork.background.x, -100..100) { value ->
            update { it.copy(background = it.background.copy(x = value)) }
        }
        slider("垂直位置", artwork.background.y, -100..100) { value ->
            update { it.copy(background = it.background.copy(y = value)) }
        }
        EditorDialog(kit, "整盘底图", content, cancel = "更换图片",
            onCancelButton = { chooseImage(BACKDROP_TARGET, false) }).apply {
            removeAction("移除底图") { changeTheme(styles.copy(artwork = null)) }
            show()
        }
    }

    private fun changeTheme(value: KeycapStyles, before: () -> Unit = {}) {
        if (value == styles) return
        remember()
        before()
        styles = value
        dirty = true
        refreshApply()
        refreshPreview()
    }

    private fun layoutRows(current: KeycapLayout = layout) = KeycapKeys.rows(
        current,
        qwertyNumberRow = prefs.getBoolean(ConfigManager.KEY_QWERTY_NUMBER_ROW, false)
    ) {
        prefs.getString(it.prefKey, null)
    }

    private fun sidebarPreviewKeys(current: KeycapLayout = layout): List<PositionKey> {
        val sidebar = current.positions?.sidebar ?: return emptyList()
        val count = prefs.getInt(sidebar.countKey, Sidebar.DEFAULT_VISIBLE_COUNT)
            .coerceIn(Sidebar.VISIBLE_COUNT_RANGE)
        return sidebar.preview(prefs.getString(sidebar.symbolsKey, null), count)
    }

    private fun keyTarget(key: PositionKey, current: KeycapLayout = layout) =
        Target(checkNotNull(KeycapKeys.id(current, key.id, "")), key.spokenLabel, KeycapKeys.previewLetter(current, key))

    private fun findTarget(id: String): Target? = when (id) {
        KeycapStyles.SIDEBAR, KeycapStyles.NUMBER_SIDEBAR -> sidebar.copy(id = id)
        symbolGrid.id -> symbolGrid
        symbolRail.id -> symbolRail
        letters.id -> letters
        functions.id -> functions
        else -> KeycapLayout.entries.firstOrNull { it.name == id.substringBefore(':') }?.let { current ->
            layoutRows(current).asSequence().flatten().filterNotNull().filter { it.id != PositionKeyCode.EMPTY }.map { keyTarget(it, current) }
                .firstOrNull { it.id == id } ?: id.substringAfter(':').toIntOrNull()?.let { otherKey(it, current) }
        }
    }

    private fun otherKey(code: Int, current: KeycapLayout): Target? {
        val id = KeycapKeys.id(current, code, "") ?: return null
        val symbol = if (Character.isValidCodePoint(code) && !Character.isISOControl(code))
            String(Character.toChars(code)) else "#$code"
        return Target(id, symbol, KeycapKeys.letter(current, code, symbol))
    }

    private fun enterKey() {
        val input = kit.editorInput().apply {
            setSingleLine()
            hint = "例如 § 或 #-8"
        }
        val dialog = EditorDialog(kit, "输入其他按键", input,
            message = "输入一个字符，或在按键编号前加 #。", confirm = "确定", cancel = "取消")
        dialog.show()
        dialog.positive.setOnClickListener {
            val value = input.text.toString().trim()
            val code = if (value.startsWith("#") && value.length > 1) value.drop(1).toIntOrNull()
            else if (value.codePointCount(0, value.length) == 1) value.codePointAt(0) else null
            val key = code?.let { otherKey(it, layout) }
            if (key == null) input.error = "请输入一个字符或有效的按键编号"
            else {
                select(findTarget(key.id) ?: key)
                dialog.dismiss()
            }
        }
    }

    private fun select(item: Target) {
        selectingShapes = false
        shapeSelection.clear()
        target = item
        if (item == sidebar) pressed = false
        showPanel()
        SettingsKit.tickHaptic(selection)
    }

    private fun availableKeys() = (layoutRows().flatten().filterNotNull().filter { it.id != PositionKeyCode.EMPTY }.map { keyTarget(it) } +
        listOfNotNull(sidebar.takeIf { layout.hasSidebar }) + styles.configuredKeys(layout).mapNotNull(::findTarget)).distinctBy(Target::id)

    private fun toggleMultiSelect() {
        if (selectingShapes) {
            select(shapeSelection.values.lastOrNull() ?: target)
            return
        }
        selectingShapes = true
        section = Section.SHAPE
        if (!target.group) shapeSelection[target.id] = target
        showPanel()
        SettingsKit.tickHaptic(selection)
    }

    private fun selectTile(item: Target) {
        if (!professional) {
            select(if (item == sidebar) sidebar else if (item.letter) letters else functions)
            return
        }
        if (!selectingShapes) {
            select(item)
            return
        }
        if (shapeSelection.remove(item.id) == null) shapeSelection[item.id] = item
        showPanel()
        SettingsKit.tickHaptic(selection)
    }

    private fun chooseShapeKeys() {
        val keys = (availableKeys() + shapeSelection.values).distinctBy(Target::id)
        val checked = BooleanArray(keys.size) { keys[it].id in shapeSelection }
        val list = column()
        keys.forEachIndexed { index, key ->
            list.addView(kit.switchRow(key.name, checked[index]) { checked[index] = it }.view)
        }
        EditorDialog(kit, "选择键帽", list, confirm = "确定", cancel = "取消") {
            shapeSelection.clear()
            keys.filterIndexed { index, _ -> checked[index] }.associateByTo(shapeSelection, Target::id)
            showPanel()
        }.show()
    }

    private fun switchProfile(nextDark: Boolean) {
        if (dark == nextDark) return
        // Keep the destination profile stable until the result observer consumes the image.
        if (pickerTarget != null || importer.loading) {
            Toast.makeText(this, "???????????", Toast.LENGTH_SHORT).show()
            return
        }
        if (!dirty) {
            applyProfileSwitch(nextDark)
            return
        }
        val currentLabel = if (dark) "深色" else "浅色"
        EditorDialog(
            kit,
            "切换前保存修改？",
            message = "当前${currentLabel}配置有未应用的修改，切换前是否保存？",
            confirm = "保存并切换",
            cancel = "放弃并切换",
            onCancelButton = { applyProfileSwitch(nextDark) }
        ) {
            if (commitDraft()) applyProfileSwitch(nextDark)
        }.show()
    }

    private fun applyProfileSwitch(nextDark: Boolean) {
        dark = nextDark
        styles = KeycapStyles.decode(profile.getString(ConfigManager.KEY_KEYCAP_STYLES, "").orEmpty())
        legacyEdits.clear()
        undo.clear()
        redo.clear()
        dirty = false
        selectingShapes = false
        shapeSelection.clear()
        pressed = false
        toolbar.subtitle = if (dark) "深色配置" else "浅色配置"
        keyboard.backgroundTintList = ColorStateList.valueOf(surface())
        showMode()
        showKeyboard()
        showPanel()
    }

    private fun switchMode(next: Boolean) {
        if (professional == next) return
        professional = next
        getPreferences(MODE_PRIVATE).edit().putBoolean("professional", next).apply()
        if (!professional) {
            if (!editingSymbols && target != sidebar) target = if (target.letter) letters else functions
            selectingShapes = false
            shapeSelection.clear()
            pressed = false
        }
        showMode()
        showPanel()
    }

    private fun showMode() {
        profileTabs.removeAllViews()
        profileTabs.addView(tab("浅色配置", !dark) { switchProfile(false) }, weighted())
        profileTabs.addView(tab("深色配置", dark) { switchProfile(true) }, weighted())
        modeTabs.removeAllViews()
        modeTabs.addView(tab("简易模式", !professional) { switchMode(false) }, weighted())
        modeTabs.addView(tab("专业模式", professional) { switchMode(true) }, weighted())
        val visibility = if (professional) View.VISIBLE else View.GONE
        history.getChildAt(2).visibility = visibility
        history.getChildAt(3).visibility = visibility
        selection.visibility = visibility
        themeOptions.removeAllViews()
        layoutValue = kit.rowValue(if (editingSymbols) "符号面板" else layout.title)
        backdropValue = kit.rowValue("")
        coverValue = kit.rowValue("")
        refreshApply()
        kit.group(themeOptions, null, listOfNotNull(
            kit.navRow("整盘底图", R.drawable.ic_nav_palette, value = backdropValue, onClick = ::showArtwork),
            if (!professional) null else kit.navRow("工具栏与候选栏") { showBarColors() },
            if (!professional) null else kit.navRow("自定义工具栏图标") { showToolbarIcons() },
            if (!professional) null else kit.navRow("贴纸图层") { showStickers() },
            if (!professional) null else kit.navRow("主题封面", value = coverValue, onClick = ::showCover),
            kit.navRow("试打主题", R.drawable.ic_nav_keyboard, onClick = ::showTrial)
        ), first = true)
        kit.group(themeOptions, "键帽", listOfNotNull(
            kit.navRow("键盘布局", R.drawable.ic_nav_keyboard, value = layoutValue) {
                val layouts = KeycapLayout.entries
                val selected = if (editingSymbols) layouts.size else layout.ordinal
                options("键盘布局", layouts.map(KeycapLayout::title) + "符号面板", selected) { index ->
                    val next = layouts.getOrNull(index)
                    if (editingSymbols != (next == null)) {
                        selectingShapes = false
                        shapeSelection.clear()
                        pressed = false
                        target = if (next == null) symbolGrid else letters
                    }
                    editingSymbols = next == null
                    if (next != null && layout != next) {
                        layout = next
                        shapeSelection.clear()
                        if (!target.group) target = letters
                    }
                    showMode()
                    showKeyboard()
                    showPanel()
                }
            },
            if (!professional || editingSymbols) null else kit.navRow("选择单个按键") {
                val keys = availableKeys()
                options("选择单个按键", keys.map(Target::name) + "输入其他按键",
                    keys.indexOfFirst { it.id == target.id }) { if (it == keys.size) enterKey() else select(keys[it]) }
            },
            if (!professional || editingSymbols) null else kit.navRow("整图分配", R.drawable.ic_nav_palette, summary = "将图片裁成当前布局的键帽切片") {
                chooseImage(COLLAGE_TARGET_PREFIX + layout.name, isPressed = false)
            }
        ))
    }

    private fun showKeyboard() {
        keyboard.removeAllViews()
        tiles.clear()
        if (editingSymbols) {
            keyboard.addView(symbolPreview(), LinearLayout.LayoutParams(-1, kit.dp(148)))
            return
        }
        val rows = layoutRows()
        val widest = rows.maxOf { KeycapKeys.rowWidth(layout, it) }
        val size = kit.dimen(R.dimen.settings_touch_height)
        val main = if (layout.hasSidebar) column() else keyboard
        if (main !== keyboard) {
            val sideWidth = KeycapKeys.slotWeight(layout, null)
            val sidebarLabel = KeycapKeys.sidebar(layout).firstOrNull()?.label ?: "，"
            keyboard.addView(LinearLayout(this).apply {
                addView(Tile(PositionKey(0, sidebarLabel, sidebar.name), sidebar).also(tiles::add),
                    LinearLayout.LayoutParams(0, size * (rows.size - 1), sideWidth))
                addView(main, LinearLayout.LayoutParams(0, -2, widest - sideWidth))
            })
        }
        for ((index, source) in rows.withIndex()) {
            val container = if (index == rows.lastIndex) keyboard else main
            val row = if (container === keyboard) source else source.drop(1)
            val line = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                weightSum = if (container !== keyboard || layout.fullWidthRows) KeycapKeys.rowWidth(layout, row) else widest
            }
            for (key in row) {
                val view = if (key == null || key.id == PositionKeyCode.EMPTY) View(this) else Tile(key, keyTarget(key)).also(tiles::add)
                line.addView(view, LinearLayout.LayoutParams(0, size, KeycapKeys.slotWeight(layout, key)))
            }
            container.addView(line)
        }
    }

    private fun showPanel() {
        groupButtons.removeAllViews()
        val groups = if (editingSymbols) listOf(symbolGrid, symbolRail) else listOf(letters, functions)
        for (item in groups) groupButtons.addView(tab(item.name, !selectingShapes && target == item) { select(item) }, weighted())
        if (professional && !editingSymbols) groupButtons.addView(tab(if (selectingShapes) "完成多选" else "多选形状", selectingShapes, ::toggleMultiSelect), weighted())
        tabs.visibility = if (selectingShapes) View.GONE else View.VISIBLE
        tabs.removeAllViews()
        for (item in Section.entries) {
            val title = if (!professional && item == Section.LABEL) "文字" else item.title
            tabs.addView(tab(title, item == section) {
                section = item
                showPanel()
            }, weighted())
        }
        selection.text = when {
            editingSymbols -> target.name
            selectingShapes && shapeSelection.isEmpty() -> "点按预览中的键帽开始多选"
            selectingShapes -> "已选 ${shapeSelection.size} 个键帽"
            target == sidebar -> sidebar.name
            target.group -> "${target.name}默认样式"
            else -> "${target.name}键"
        }
        refreshHistory()
        panel.removeAllViews()
        if (selectingShapes) {
            panel.addView(kit.navRow("从列表多选", onClick = ::chooseShapeKeys))
            if (shapeSelection.isNotEmpty()) showShape()
            refreshPreview()
            return
        }
        when (section) {
            Section.SHAPE -> showShape()
            Section.BACKGROUND -> {
                showBackground()
                if (editingSymbols) showSymbolColors()
            }
            Section.LABEL -> showLabel()
        }
        if (professional || editingSymbols || target == sidebar) panel.addView(kit.navRow(when {
            editingSymbols -> "重置${target.name}样式"
            target == sidebar -> "重置符号栏样式"
            target.group -> "重置分组默认样式"
            else -> "恢复跟随分组"
        }) {
            if (target.group) clearLegacy(target.letter)
            update(target, KeycapStyle())
            showPanel()
        })
        refreshPreview()
    }

    private fun showShape() {
        val keys = shapeTargets()
        val current = keys.map { styles.resolve(it.id, it.letter).shape }
        val outlines = keys.map { styles.get(it.id).shape?.outline }.distinct()
        val available = KeycapOutline.entries.filter {
            professional || it != KeycapOutline.FREEFORM || it in outlines
        }
        val options = listOf(if (!selectingShapes && (editingSymbols || target.group || target == sidebar)) "原生" else "跟随分组") +
            available.map(KeycapOutline::title)
        val selected = if (outlines.size == 1) outlines.single()?.let { available.indexOf(it) + 1 } ?: 0 else -1
        choice("轮廓", options, selected) { index ->
            val outline = available.getOrNull(index - 1)
            if (outline == KeycapOutline.FREEFORM) {
                if (!professional) return@choice
                showContour()
                return@choice
            }
            editShapes { shape ->
                if (outline == null) null else (shape ?: KeycapShape()).copy(outline = outline)
            }
            showPanel()
        }
        val shapes = current.filterNotNull()
        if (editingSymbols && !professional) {
            val insets = shapes.firstOrNull()?.insets ?: KeycapInsets()
            slider("按键大小", 100 - insets.left - insets.right, 30, 100,
                mixed = insets.top + insets.bottom != insets.left + insets.right) { size ->
                val gap = (100 - size) / 2
                val opposite = 100 - size - gap
                changeShape { it.copy(insets = KeycapInsets(gap, opposite, opposite, gap)) }
            }
        }
        if (shapes.size != current.size) return
        if (!professional) {
            val shape = shapes.single()
            if (shape.outline == KeycapOutline.ROUNDED || shape.outline == KeycapOutline.CUT) {
                val corners = shape.corners.values()
                slider(if (shape.outline == KeycapOutline.ROUNDED) "圆角" else "切角", corners.first(), 0, 100,
                    mixed = corners.distinct().size > 1) { value ->
                    changeShape { it.copy(corners = KeycapEdges.all(value)) }
                }
            }
            return
        }
        if (shapes.all { it.outline == KeycapOutline.FREEFORM }) {
            val contours = shapes.map { it.contour }.distinct()
            val value = if (contours.size == 1) "${contours.single().points.size} 个点" else "混合"
            panel.addView(kit.navRow("编辑控制点", value = kit.rowValue(value)) { showContour() })
        }
        if (shapes.all { it.outline == KeycapOutline.ROUNDED || it.outline == KeycapOutline.CUT }) {
            panel.addView(kit.switchRow("四角联动", linked) { enabled -> linked = enabled; showPanel() }.view)
            val names = listOf("左上", "右上", "右下", "左下")
            for (index in (if (linked) 0..0 else 0..3)) {
                val values = if (linked) shapes.flatMap { it.corners.values() }
                    else shapes.map { it.corners.values()[index] }
                slider(if (linked) "四角" else names[index], values.first(), 0, 100,
                    mixed = values.any { it != values.first() } && selectingShapes) { value ->
                    changeShape { it.copy(corners = if (linked) KeycapEdges.all(value) else cornersWith(it, index, value)) }
                }
            }
        }
        val names = listOf("上方内缩", "右侧内缩", "下方内缩", "左侧内缩")
        for (index in names.indices) {
            val values = shapes.map { it.insets.values()[index] }
            slider(names[index], values.first(), 0, 35, mixed = values.any { it != values.first() }) { value ->
                changeShape { shape ->
                    val points = shape.insets.values().toMutableList()
                    points[index] = value
                    shape.copy(insets = KeycapInsets(points[0], points[1], points[2], points[3]))
                }
            }
        }
    }

    private fun showContour(draft: KeycapContour? = null) {
        val count = shapeTargets().size
        if (count == 0) return
        val editor = KeycapContourEditor(this, images).apply {
            initialize(preview, draft)
            contentDescription = "自由轮廓，拖动圆点调整，点加号插入控制点"
        }
        val margin = kit.dimen(R.dimen.space_lg)
        val content = column().apply { setPadding(margin, 0, margin, 0) }
        val scope = if (count > 1) "以最后选中的键为预览，完成后同步到 $count 个键。\n" else ""
        content.addView(kit.resourceLabel(scope + "拖动圆点调整轮廓，点边上的 ＋ 加点。边线不能交叉。",
            R.dimen.settings_description_size, R.color.text_secondary), spaced())
        content.addView(editor, LinearLayout.LayoutParams(-1, kit.dp(268)))
        val status = kit.resourceLabel("", R.dimen.settings_description_size, R.color.text_secondary)
        content.addView(status, spaced())
        val curve = tab("", false) { editor.replace(editor.contour.toggleSmooth(editor.selected)) }
        val remove = tab("删点", false) { editor.contour.remove(editor.selected)?.let(editor::replace) }
        val undo = tab("撤销", false) { editor.undo() }
        val reset = tab("重置", false) { editor.replace(KeycapContour.rectangle) }
        content.addView(LinearLayout(this).apply {
            for (action in listOf(curve, remove, undo, reset)) addView(action, weighted())
        })
        fun TextView.available(enabled: Boolean) {
            isEnabled = enabled
            alpha = if (enabled) 1f else .4f
        }
        editor.onChange = {
            val points = editor.contour.points
            val point = points[editor.selected]
            val kind = if (point.smooth) "曲线" else "尖角"
            val limit = if (points.size == KeycapContour.MAX_POINTS) " · 已达上限" else ""
            status.text = getString(R.string.keycap_contour_position, editor.selected + 1, points.size, kind,
                point.x / 10f, point.y / 10f, limit)
            curve.text = if (point.smooth) "转尖角" else "转曲线"
            remove.available(editor.contour.remove(editor.selected) != null)
            undo.available(editor.canUndo)
            reset.available(editor.contour != KeycapContour.rectangle)
        }
        editor.onChange()
        contourEditor = editor
        contourDialog = EditorDialog(kit, "自由轮廓", content, cancel = "取消") {
            changeShape { it.copy(outline = KeycapOutline.FREEFORM, contour = editor.contour) }
            showPanel()
        }.apply {
            setOnDismissListener {
                contourEditor = null
                contourDialog = null
            }
            show()
        }
    }

    private fun shapeTargets(): Collection<Target> = if (selectingShapes) shapeSelection.values else listOf(target)

    private fun cornersWith(shape: KeycapShape, index: Int, value: Int): KeycapEdges {
        val points = shape.corners.values().toMutableList()
        points[index] = value
        return KeycapEdges(points[0], points[1], points[2], points[3])
    }

    private fun changeShape(change: (KeycapShape) -> KeycapShape) {
        editShapes { change(it ?: KeycapShape()) }
    }

    private fun editShapes(change: (KeycapShape?) -> KeycapShape?) {
        val updated = styles.editShapes(shapeTargets().associate { it.id to it.letter }, change)
        changeTheme(updated)
    }

    private fun showBackground() {
        if (professional && !editingSymbols && target != sidebar) choice("状态", listOf("普通态", "按压态"), if (pressed) 1 else 0) { pressed = it == 1; showPanel() }
        val explicit = if (pressed) styles.get(target.id).pressed else styles.get(target.id).background
        val value = if (pressed) effective(target).pressed else effective(target).background
        val options = listOf(when {
            pressed && target.group -> "自动反馈"
            !editingSymbols && !target.group && target != sidebar -> "跟随分组"
            else -> "默认"
        }) + KeycapFill.entries.map(KeycapFill::title)
        val selected = (if (target.group) value else explicit)?.let { it.fill.ordinal + 1 } ?: 0
        choice("背景类型", options, selected) { index ->
            val fill = KeycapFill.entries.getOrNull(index - 1)
            when {
                fill == KeycapFill.IMAGE && value?.image == null -> chooseImage()
                fill == null -> {
                    if (!pressed && target.group) clearLegacy(target.letter)
                    setBackground(null)
                }
                else -> {
                    if (!pressed && target.group && fill == KeycapFill.NATIVE) clearLegacy(target.letter)
                    setBackground((value ?: KeycapBackground(color = nativeFill(target.letter))).copy(fill = fill))
                }
            }
        }
        if (importer.loading) panel.addView(kit.resourceLabel("正在处理图片…", R.dimen.settings_description_size,
            R.color.text_secondary).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE })
        if (professional && styles.imageIds().any { it != value?.image }) {
            panel.addView(kit.navRow("选用已有图片") { chooseExistingImage(value?.image) })
        }
        fun latest() = (if (pressed) effective(target).pressed else effective(target).background)
            ?: KeycapBackground(KeycapFill.SOLID, nativeFill(target.letter))
        if (professional) {
            choice("材质", Finish.entries.map(Finish::title), value?.takeIf { it.fill == KeycapFill.SOLID }?.finish?.ordinal ?: 0) { i ->
                val base = latest().copy(fill = KeycapFill.SOLID, finish = Finish.entries[i])
                setBackground(when (base.finish) {
                    Finish.METAL -> base.copy(color = 0xfffafafa.toInt(), end = 0xffcdced0.toInt(), light = 90, depth = 65,
                        border = 1, edge = 0xffaaaaaa.toInt(), opacity = 100)
                    Finish.GLASS -> base.copy(color = 0xffa0ceac.toInt(), end = 0xff548a64.toInt(), light = 100, depth = 46,
                        border = 0, opacity = 72)
                    Finish.SOFT -> base.copy(color = 0xffeef3fa.toInt(), end = 0xffd6e0ee.toInt(), light = 45, depth = 18,
                        border = 0, opacity = 100)
                    Finish.FLAT -> base.copy(light = 0, depth = 0, border = 0)
                    else -> base
                })
            }
            if (!editingSymbols && !pressed && target != sidebar) choice("按压特效", PressEffect.entries.map(PressEffect::title), value?.effect?.ordinal ?: 0) {
                setBackground((effective(target).background ?: KeycapBackground()).copy(effect = PressEffect.entries[it]))
            }
        }
        when (value?.fill) {
            KeycapFill.IMAGE -> {
                panel.addView(kit.navRow("更换图片") { chooseImage() })
                if (professional) {
                    val modes = if (value.slice == null) listOf("填满", "完整显示", "九宫格拉伸") else listOf("填满", "完整显示")
                    choice("适配方式", modes, if (value.patch > 0) 2 else if (value.fillBounds) 0 else 1) {
                        setBackground(latest().copy(fillBounds = it == 0, patch = if (it == 2) 25 else 0, x = 0, y = 0))
                    }
                    if (value.patch > 0) slider("固定边距", value.patch, 1, 45) { n -> changeBackground { it.copy(patch = n) } }
                    else {
                        slider("缩放", value.zoom, 100, 400) { zoom -> changeBackground { it.copy(zoom = zoom) } }
                        slider("水平位置", value.x, -100, 100) { x -> changeBackground { it.copy(x = x) } }
                        slider("垂直位置", value.y, -100, 100) { y -> changeBackground { it.copy(y = y) } }
                    }
                }
            }
            KeycapFill.SOLID -> panel.addView(kit.navRow(if (value.finish == Finish.FLAT) "纯色" else "起始色", value = kit.rowValue(hex(value.color))) {
                chooseColor(value.color) { setBackground(latest().copy(color = it)) }
            })
            else -> Unit
        }
        if (value?.fill == KeycapFill.IMAGE || value?.fill == KeycapFill.SOLID) {
            if (value.fill == KeycapFill.SOLID && value.finish != Finish.FLAT)
                panel.addView(kit.navRow("结束色", value = kit.rowValue(hex(value.end))) {
                    chooseColor(latest().end) { setBackground(latest().copy(end = it)) }
                })
            if (professional) {
                panel.addView(kit.navRow("描边颜色", value = kit.rowValue(hex(value.edge))) {
                    chooseColor(latest().edge) { setBackground(latest().copy(edge = it)) }
                })
                slider("描边宽度", value.border, 0, 10) { n -> changeBackground { it.copy(border = n) } }
                slider("边缘高光", value.light, 0, 100) { n -> changeBackground { it.copy(light = n) } }
                slider("内阴影", value.depth, 0, 100) { n -> changeBackground { it.copy(depth = n) } }
                slider("内阴影角度", value.depthAngle ?: -1, -1, 360, unit = "°", minimumLabel = "自动") { n ->
                    changeBackground { it.copy(depthAngle = n.takeIf { it >= 0 }) }
                }
            }
            slider("不透明度", value.opacity, 0, 100) { opacity -> changeBackground { it.copy(opacity = opacity) } }
        }
    }

    private fun chooseImage(request: String = target.id, isPressed: Boolean = pressed) {
        if (importer.loading || pickerTarget != null) {
            Toast.makeText(this, "正在导入图片", Toast.LENGTH_SHORT).show()
            return
        }
        pickerTarget = request
        pickerPressed = isPressed
        runCatching { photo.launch(arrayOf("image/*")) }.onFailure {
            pickerTarget = null
            Toast.makeText(this, "无法打开图片选择器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showCollage(draft: CollageDraft) {
        val bitmap = images.get(draft.image)
        val rows = layoutRows(draft.layout)
        val cells = KeycapCollage.cells(draft.layout, rows, sidebarPreviewKeys(draft.layout))
        if (bitmap == null || cells.isEmpty()) {
            collageDraft = null
            Toast.makeText(this, "无法预览整图", Toast.LENGTH_LONG).show()
            return
        }
        collageDraft = draft
        val margin = kit.dimen(R.dimen.space_lg)
        val content = column().apply { setPadding(margin, 0, margin, 0) }
        content.addView(kit.resourceLabel("${draft.layout.title} · 替换 ${cells.size} 个键的普通态背景",
            R.dimen.settings_description_size, R.color.text_secondary), spaced())
        val zoomValue = kit.resourceLabel("", R.dimen.settings_description_size, R.color.text_secondary)
        val zoom = kit.seekBar(300, draft.framing.zoom - 100, "整图缩放")
        val horizontal = kit.seekBar(200, draft.framing.x + 100, "整图水平位置")
        val vertical = kit.seekBar(200, draft.framing.y + 100, "整图垂直位置")
        lateinit var board: KeycapCollagePreview
        fun frame(value: KeycapCollage.Framing) {
            if (collageDraft?.framing != value || zoomValue.text.isEmpty()) {
                collageDraft = draft.copy(framing = value)
                board.framing = value
                zoomValue.text = "缩放 ${value.zoom}%"
                zoom.progress = value.zoom - 100
                horizontal.progress = value.x + 100
                vertical.progress = value.y + 100
            }
        }
        board = KeycapCollagePreview(this, bitmap, draft.image, cells, surface(), defaultText(),
            { cell -> effective(keyTarget(cell.key, draft.layout)) }, ::frame).apply {
            contentDescription = "整图键帽预览，可拖动和双指缩放"
        }
        content.addView(board, spaced())
        content.addView(kit.switchRow("保持原图比例", !draft.framing.fullImage) { keep ->
            frame(board.framing.copy(fullImage = keep.not()))
        }.view)
        for ((label, bar) in listOf(zoomValue to zoom,
            kit.resourceLabel("水平位置", R.dimen.settings_description_size, R.color.text_secondary) to horizontal,
            kit.resourceLabel("垂直位置", R.dimen.settings_description_size, R.color.text_secondary) to vertical)) {
            content.addView(label)
            content.addView(bar, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.settings_touch_height)))
        }
        fun control(bar: SeekBar, changed: (Int) -> KeycapCollage.Framing) {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = SettingsKit.tickHaptic(bar)
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) frame(changed(progress))
                }
            })
        }
        control(zoom) { board.framing.copy(zoom = it + 100) }
        control(horizontal) { board.framing.copy(x = it - 100) }
        control(vertical) { board.framing.copy(y = it - 100) }
        frame(draft.framing)
        collageDialog = EditorDialog(kit, "整图分配", content, confirm = "应用", cancel = "取消").apply {
            setOnDismissListener { collageDraft = null; collageDialog = null }
            show()
            positive.setOnClickListener { button ->
                // Store the canonical slices so themes can reassemble a full column on any layout.
                val backgrounds = KeycapCollage.backgrounds(KeycapCollage.cells(draft.layout, rows), draft.image, bitmap.width, bitmap.height, board.framing)
                val updated = styles.withBackgrounds(backgrounds)
                val valid = runCatching { KeycapStyles.parse(updated.encode()) }
                if (valid.isFailure) {
                    Toast.makeText(this@KeycapEditorActivity, "键帽配置已达到容量上限", Toast.LENGTH_LONG).show()
                } else {
                    changeTheme(updated)
                    showPanel()
                    SettingsKit.confirmHaptic(button)
                    dismiss()
                }
            }
        }
    }

    private fun chooseExistingImage(current: String?) {
        val box = column()
        val dialog = EditorDialog(kit, "选用已有图片", box, confirm = "取消")
        styles.imageIds().filter { it != current }.forEachIndexed { index, id ->
            val bitmap = images.get(id) ?: return@forEachIndexed
            val thumbnail = ImageView(this).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.CENTER_CROP
                val size = kit.dimen(R.dimen.settings_touch_height)
                background = kit.rounded(R.color.background_light, R.dimen.radius_sm)
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = kit.dimen(R.dimen.space_md) }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            box.addView(kit.navRow("图片 ${index + 1}", value = null) {
                applyImage(target, id, pressed)
                dialog.dismiss()
                showPanel()
            }.apply { addView(thumbnail, 0) })
        }
        dialog.show()
    }

    private fun applyImage(item: Target, image: String, isPressed: Boolean) {
        val current = styles.get(item.id)
        val inherited = effective(item)
        val base = (if (isPressed) inherited.pressed ?: inherited.background else inherited.background) ?: KeycapBackground()
        val value = base.copy(fill = KeycapFill.IMAGE, image = image, patch = 0, zoom = 100, x = 0, y = 0, slice = null)
        update(item, if (isPressed) current.copy(pressed = value) else current.copy(background = value))
    }

    private fun setBackground(value: KeycapBackground?) {
        val current = styles.get(target.id)
        update(target, if (pressed) current.copy(pressed = value) else current.copy(background = value))
        showPanel()
    }

    private fun changeBackground(change: (KeycapBackground) -> KeycapBackground) {
        val current = styles.get(target.id)
        val inherited = effective(target)
        val value = (if (pressed) inherited.pressed ?: inherited.background else inherited.background) ?: return
        update(target, if (pressed) current.copy(pressed = change(value)) else current.copy(background = change(value)))
    }

    private fun showLabel() {
        fun latest() = effective(target).label ?: KeycapLabel()
        val current = latest()
        fun adjust(change: (KeycapLabel) -> KeycapLabel) = update(target, styles.get(target.id).copy(label = change(latest())))
        if (!professional) {
            panel.addView(kit.switchRow("显示文字", !current.hidden) { setLabel(latest().copy(hidden = !it)) }.view)
            if (current.hidden) return
            choice("文字颜色", KeycapText.entries.map(KeycapText::title), current.mode.ordinal) {
                setLabel(latest().copy(mode = KeycapText.entries[it]))
            }
            if (current.mode == KeycapText.CUSTOM) {
                panel.addView(kit.navRow("自定义字色", value = kit.rowValue(hex(current.color))) {
                    chooseColor(current.color) { setLabel(latest().copy(color = it)) }
                })
            }
            panel.addView(kit.switchRow("加粗", current.bold) { setLabel(latest().copy(bold = it)) }.view)
            slider("文字大小", current.size, 30, 200) { n -> adjust { it.copy(size = n) } }
            return
        }
        panel.addView(kit.switchRow("隐藏字标", current.hidden) { setLabel(latest().copy(hidden = it)) }.view)
        if (current.hidden) return
        fun field(title: String, value: String, change: (String) -> Unit) {
            panel.addView(kit.navRow(title, value = kit.rowValue(value.ifEmpty { "默认" })) {
                val input = kit.editorInput().apply {
                    isSingleLine = true
                    filters = arrayOf(android.text.InputFilter.LengthFilter(24))
                    setText(value)
                }
                EditorDialog(kit, title, input, confirm = "确定", cancel = "取消") {
                    change(input.text.toString().trim())
                }.apply {
                    removeAction("清除") { change("") }
                    show()
                }
            })
        }
        if (!editingSymbols && target != sidebar) {
            panel.addView(kit.navRow(if (current.icon == null) "选择图标" else "更换图标") { chooseImage("_icon:" + target.id, false) })
            if (current.icon != null) panel.addView(kit.navRow("移除图标") { setLabel(latest().copy(icon = null)) })
            else field("主字符", current.text) { setLabel(latest().copy(text = it)) }
            field("副字符", current.hint) { setLabel(latest().copy(hint = it)) }
        }
        if (target != symbolRail) choice("字体", listOf("系统", "衬线", "等宽", "窄体"), current.font) { setLabel(latest().copy(font = it)) }
        panel.addView(kit.switchRow("加粗", current.bold) { setLabel(latest().copy(bold = it)) }.view)
        slider("主标大小", current.size, 30, 200) { n -> adjust { it.copy(size = n) } }
        slider("主标水平位置", current.x, -50, 50) { n -> adjust { it.copy(x = n) } }
        slider("主标垂直位置", current.y, -50, 50) { n -> adjust { it.copy(y = n) } }
        if (current.hint.isNotEmpty()) {
            panel.addView(kit.navRow("副字符颜色", value = kit.rowValue(current.hintColor?.let(::hex) ?: "跟随")) {
                chooseColor(current.hintColor ?: defaultText()) { setLabel(latest().copy(hintColor = it)) }
            })
            if (current.hintColor != null) panel.addView(kit.navRow("跟随主字色") { setLabel(latest().copy(hintColor = null)) })
            slider("副字符大小", current.hintSize, 20, 120) { n -> adjust { it.copy(hintSize = n) } }
            slider("副字符水平位置", current.hintX, -50, 50) { n -> adjust { it.copy(hintX = n) } }
            slider("副字符垂直位置", current.hintY, -50, 50) { n -> adjust { it.copy(hintY = n) } }
        }
        val modes = listOf("默认") + KeycapText.entries.map(KeycapText::title)
        choice("字标颜色", modes, styles.get(target.id).label?.let { it.mode.ordinal + 1 } ?: 0) { index ->
            setLabel(KeycapText.entries.getOrNull(index - 1)?.let { latest().copy(mode = it) })
        }
        if (current.mode == KeycapText.CUSTOM) {
            panel.addView(kit.navRow("自定义字色", value = kit.rowValue(hex(current.color))) {
                chooseColor(current.color) { setLabel(latest().copy(color = it)) }
            })
        }
        panel.addView(kit.switchRow("字标描边", current.outline) { setLabel(latest().copy(outline = it)) }.view)
    }

    private fun setLabel(value: KeycapLabel?) {
        update(target, styles.get(target.id).copy(label = value))
        showPanel()
    }

    private fun nativeFill(letter: Boolean): Int = if (dark) {
        if (letter) 0xff3a3a3c.toInt() else 0xff2a2a2c.toInt()
    } else if (letter) Color.WHITE else 0xffd9dde3.toInt()

    private fun legacyColor(letter: Boolean) = if (letter) ConfigManager.KEY_LETTER_KEYCAP_COLOR
        else ConfigManager.KEY_FUNCTION_KEYCAP_COLOR

    private fun legacyOpacity(letter: Boolean) = if (letter) ConfigManager.KEY_LETTER_KEYCAP_OPACITY
        else ConfigManager.KEY_FUNCTION_KEYCAP_OPACITY

    private fun clearLegacy(letter: Boolean) {
        if (profile.getString(legacyColor(letter), "").isNullOrEmpty() &&
            profile.getInt(legacyOpacity(letter), 100) == 100) return
        if (letter in legacyEdits && legacyEdits[letter] == null) return
        remember()
        legacyEdits[letter] = null
        dirty = true
        refreshApply()
    }

    private fun surface(): Int = if (profile.getInt(ConfigManager.KEY_BG_TYPE, 0) == 1) {
        readColor(ConfigManager.KEY_BG_COLOR) ?: (if (dark) Color.BLACK else Color.WHITE)
    } else if (dark) 0xff1c1c1e.toInt() else 0xfff2f3f5.toInt()

    private fun defaultText() = readColor(ConfigManager.KEY_TEXT_COLOR) ?:
        if (io.mo.xatype.hooks.KeyboardContrast.isDark(surface())) Color.WHITE else Color.BLACK

    private fun readColor(key: String) = profile.getString(key, null)?.takeIf(String::isNotEmpty)?.let {
        runCatching { it.toColorInt() }.getOrNull()
    }

    private fun effective(item: Target): KeycapStyle {
        if (item == sidebar || item == symbolGrid || item == symbolRail) return styles.get(item.id)
        val group = styles.get(if (item.letter) letters.id else functions.id)
        val legacy = if (item.letter in legacyEdits) legacyEdits[item.letter] else readColor(legacyColor(item.letter))?.let {
            KeycapBackground(KeycapFill.SOLID, it, opacity = profile.getInt(legacyOpacity(item.letter), 100))
        }
        val defaults = group.inherit(KeycapStyle(background = legacy))
        return if (item.group) defaults else styles.resolve(item.id, item.letter).inherit(defaults)
    }

    private fun refreshPreview() {
        if (editingSymbols) {
            preview.visibility = View.GONE
            keyboard.getChildAt(0)?.invalidate()
            return
        }
        val shown = if (selectingShapes) shapeSelection.values.lastOrNull() else target
        preview.visibility = if (shown == null) View.GONE else View.VISIBLE
        tiles.forEach { tile ->
            tile.isSelected = if (selectingShapes) tile.item.id in shapeSelection else tile.item == target
            tile.invalidate()
        }
        if (shown == null) return
        val style = if (shown == sidebar) styles.get(shown.id).inherit(styles.sidebarPanel(layout)) else effective(shown)
        preview.style = style
        preview.surface = surface()
        preview.sidebar = shown == sidebar
        preview.sidebarKeys = sidebarPreviewKeys(layout)
        preview.sample = if (shown.group) { if (shown.letter) "A" else "空格" } else shown.name
        preview.nativeFill = nativeFill(shown.letter)
        preview.nativeText = defaultText()
        val sample = tiles.firstOrNull { it.item == shown } ?: tiles.firstOrNull {
            if (shown.letter) it.item.letter else it.item.id.endsWith(":32")
        }
        preview.aspect = sample?.aspect() ?: 1f
        preview.showPressed = section == Section.BACKGROUND && pressed
        preview.editCorners = professional && section == Section.SHAPE && shapeTargets().all {
            when (styles.resolve(it.id, it.letter).shape?.outline) {
                KeycapOutline.ROUNDED, KeycapOutline.CUT -> true
                else -> false
            }
        }
        preview.editImage = section == Section.BACKGROUND &&
            (if (pressed) style.pressed else style.background)?.let { it.fill == KeycapFill.IMAGE && it.patch == 0 } == true
        preview.contentDescription = "${shown.name}键帽预览"
        preview.invalidate()
    }

    private fun update(item: Target, style: KeycapStyle) {
        val previous = styles.get(item.id)
        val changed = styles.with(item.id, when (item) {
            sidebar, symbolGrid, symbolRail -> style.copy(pressed = null, label = style.label?.copy(
                text = "", hint = "", icon = null, font = if (item == symbolRail) 0 else style.label.font))
            else -> style
        })
        if (changed == styles) return
        changeTheme(changed) {
            if (item.group && previous.background != style.background) {
                legacyEdits[item.letter] = style.background?.takeIf { it.fill == KeycapFill.SOLID }
            }
        }
    }

    private fun commitDraft(): Boolean {
        if (!dirty) return true
        val raw = styles.encode()
        if (runCatching { KeycapStyles.parse(raw) }.isFailure) {
            Toast.makeText(this, "主题配置已达到容量上限", Toast.LENGTH_LONG).show()
            return false
        }
        val saved = profile.edit().apply {
            putString(ConfigManager.KEY_KEYCAP_STYLES, raw)
            for ((letter, background) in legacyEdits) {
                if (background == null) {
                    remove(legacyColor(letter))
                    remove(legacyOpacity(letter))
                } else {
                    putString(legacyColor(letter), hex(background.color))
                    putInt(legacyOpacity(letter), background.opacity)
                }
            }
        }.commit()
        if (!saved) {
            Toast.makeText(this, "无法保存主题，请重试", Toast.LENGTH_LONG).show()
            return false
        }
        legacyEdits.clear()
        undo.clear()
        redo.clear()
        refreshHistory()
        dirty = false
        needsRestart = true
        setResult(RESULT_OK)
        return true
    }

    private fun refreshApply() {
        refreshHistory()
        apply.isEnabled = dirty || needsRestart
        apply.alpha = if (apply.isEnabled) 1f else .55f
        backdropValue.text = if (styles.artwork == null) "未设置" else "已设置"
        coverValue.text = when {
            styles.cover != null -> "自选图片"
            styles.artwork != null -> "使用底图"
            else -> "未设置"
        }
    }

    private fun choice(title: String, labels: List<String>, selected: Int, select: (Int) -> Unit) {
        panel.addView(kit.navRow(title, value = kit.rowValue(labels.getOrNull(selected) ?: "混合")) {
            options(title, labels, selected, select)
        })
    }

    private fun options(title: String, labels: List<String>, selected: Int, select: (Int) -> Unit) {
        val list = column().apply {
            val inset = kit.dimen(R.dimen.space_lg)
            setPadding(inset, 0, inset, 0)
        }
        val dialog = EditorDialog(kit, title, list, confirm = "取消")
        labels.forEachIndexed { index, label ->
            list.addView(tab(label, index == selected) {
                dialog.dismiss()
                select(index)
            })
        }
        dialog.show()
    }

    private fun slider(title: String, value: Int, min: Int, max: Int, mixed: Boolean = false, unit: String = "%",
                       minimumLabel: String? = null, change: (Int) -> Unit) {
        fun caption(n: Int) = if (n == min && minimumLabel != null) "$title  $minimumLabel" else "$title  $n$unit"
        val initial = if (mixed) "$title  混合" else caption(value)
        val label = kit.resourceLabel(initial, R.dimen.settings_description_size, R.color.text_secondary)
        panel.addView(label, spaced())
        panel.addView(kit.seekBar(max - min, value - min, title).apply {
            minimumHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val current = progress + min
                    label.text = caption(current)
                    change(current)
                }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    SettingsKit.tickHaptic(bar)
                    if (editingSymbols && section == Section.SHAPE && !professional) showPanel()
                }
            })
        })
    }

    private fun chooseColor(color: Int, saveColor: (Int) -> Unit) {
        val content = column().apply {
            val spacing = kit.dimen(R.dimen.space_lg)
            setPadding(spacing, kit.dimen(R.dimen.space_sm), spacing, 0)
        }
        val input = kit.editorInput().apply {
            setText(hex(color))
            hint = "#RRGGBB"
            filters = arrayOf(InputFilter.LengthFilter(7))
            maxLines = 1
        }
        content.addView(input)
        val wheel = ColorWheelView(this).apply { setColor(color) }
        val size = kit.dimen(R.dimen.keycap_color_wheel_size)
        content.addView(wheel, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val initial = FloatArray(3).also { Color.colorToHSV(color, it) }
        val brightness = kit.seekBar(100, (initial[2] * 100).roundToInt(), "明度")
        content.addView(brightness, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.settings_touch_height)))
        wheel.onColorChangedListener = { current, _, _, value, fromUser ->
            brightness.progress = (value * 100).roundToInt()
            if (fromUser && hex(current) != input.text.toString()) {
                input.setText(hex(current))
                input.setSelection(input.length())
            }
        }
        input.doAfterTextChanged {
            val typed = it?.toString()?.trim()?.removePrefix("#").orEmpty()
            if (typed.length == 6 && typed.toIntOrNull(16) != null) {
                val current = "#$typed".toColorInt()
                if (current != wheel.getColor()) wheel.setColor(current)
            }
        }
        brightness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) wheel.setBrightness(progress / 100f, fromUser = true)
            }
        })
        val dialog = EditorDialog(kit, "颜色", content, confirm = "确定", cancel = "取消")
        dialog.show()
        dialog.positive.setOnClickListener {
            val text = input.text.toString().trim().removePrefix("#")
            if (text.length != 6 || text.toIntOrNull(16) == null) input.error = "请输入 6 位十六进制颜色"
            else {
                saveColor("#$text".toColorInt())
                dialog.dismiss()
            }
        }
    }

    private fun hex(value: Int) = "#%06X".format(value and 0xffffff)

    private fun tabGroup() = LinearLayout(this).apply {
        background = kit.rounded(R.color.surface_light, R.dimen.radius_card)
        val inset = kit.dimen(R.dimen.space_xs)
        setPadding(inset, inset, inset, inset)
    }

    private fun tab(title: String, selected: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = title
        gravity = Gravity.CENTER
        minHeight = kit.dimen(R.dimen.settings_touch_height)
        setTextColor(kit.color(if (selected) R.color.primary else R.color.text_secondary))
        if (selected) setTypeface(typeface, Typeface.BOLD)
        background = kit.pressable(if (selected) R.color.background_light else android.R.color.transparent)
        isSelected = selected
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun spaced() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dimen(R.dimen.space_sm) }

    private inner class Tile(key: PositionKey, val item: Target) : AppCompatTextView(this@KeycapEditorActivity) {
        private val drawing = KeycapDrawing()
        private val rect = RectF()
        private val edge = kit.dimen(R.dimen.space_xs) / 2f
        private val selected = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = kit.color(R.color.primary)
            strokeWidth = kit.dimen(R.dimen.key_positions_selected_stroke).toFloat()
        }

        init {
            text = key.label
            contentDescription = key.spokenLabel
            gravity = Gravity.CENTER
            minWidth = 0
            maxLines = 1
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.settings_description_size))
            isFocusable = true
            setOnClickListener { selectTile(item) }
        }

        fun aspect(): Float = if (width > 0 && height > 0) ((width - edge * 2) / (height - edge * 2))
            .coerceIn(.4f, 5f) else 1f

        override fun onDraw(canvas: Canvas) {
            if (width <= edge * 2 || height <= edge * 2) return
            rect.set(edge, edge, width - edge, height - edge)
            val style = if (item == sidebar) styles.get(item.id).inherit(styles.sidebarPanel(this@KeycapEditorActivity.layout)) else effective(item).withoutHints(hideHints)
            val background = style.background
            val image = images.get(background?.image)
            val native = nativeFill(item.letter)
            val radius = resources.getDimension(R.dimen.radius_sm)
            drawing.geometry(rect, style.shape, if (item == sidebar) 0f else radius)
            drawing.fill(canvas, background, image, native)
            if (isSelected) canvas.drawRoundRect(rect, radius, radius, selected)
            val color = drawing.labelColor(style, image, native, surface(), defaultText())
            if (item == sidebar) {
                drawing.sidebarLabels(canvas, rect, style.label, color, sidebarPreviewKeys(this@KeycapEditorActivity.layout))
                return
            }
            val scale = style.label?.nativeTextScale
            if (scale == null && drawKeyLegend(canvas, rect, style.label, text.toString(), color, images.get(style.label?.icon))) return
            if (currentTextColor != color) setTextColor(color)
            if (style.label?.outline == true) {
                val stroke = if (io.mo.xatype.hooks.KeyboardContrast.isDark(color)) Color.WHITE else Color.BLACK
                setShadowLayer(kit.dimen(R.dimen.space_xs) / 3f, 0f, 0f, stroke)
            } else if (shadowRadius != 0f) setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            if (scale == null || scale == 1f) return super.onDraw(canvas)
            val save = canvas.save()
            try {
                canvas.clipRect(rect)
                canvas.scale(scale, scale, rect.centerX(), rect.centerY())
                super.onDraw(canvas)
            } finally { canvas.restoreToCount(save) }
        }
    }

    class ImageImport : ViewModel() {
        data class Result(val target: String, val pressed: Boolean, val image: String?, val error: String?)
        val result = MutableLiveData<Result?>()
        private val worker = Executors.newSingleThreadExecutor()
        @Volatile var loading = false
            private set

        fun import(context: Context, uri: Uri, target: String, pressed: Boolean) {
            val app = context.applicationContext
            loading = true
            worker.execute {
                val image = runCatching { KeycapImages.fromUri(app, uri, target == BACKDROP_TARGET || collageLayout(target) != null) }
                loading = false
                result.postValue(Result(target, pressed, image.getOrNull(),
                    image.exceptionOrNull()?.message?.let { "无法导入图片：$it" }))
            }
        }

        override fun onCleared() { worker.shutdownNow() }
    }

    private companion object {
        const val COLLAGE_TARGET_PREFIX = "collage:"
        const val BACKDROP_TARGET = "_backdrop"
        const val COVER_TARGET = "_cover"

        fun collageLayout(target: String): KeycapLayout? =
            KeycapLayout.entries.firstOrNull { target == COLLAGE_TARGET_PREFIX + it.name }
    }
}
