package io.mo.xatype.ui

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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.AppCompatTextView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.mo.xatype.R
import io.mo.xatype.config.AppearanceProfiles
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeycapBackground
import io.mo.xatype.keyboard.KeycapCollage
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
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class KeycapEditorActivity : SettingsActivity() {
    private enum class Section(val title: String) { SHAPE("形状"), BACKGROUND("背景"), LABEL("字标") }
    private data class Target(val id: String, val name: String, val letter: Boolean) {
        val group get() = id == KeycapStyles.LETTERS || id == KeycapStyles.FUNCTIONS
    }
    private data class CollageDraft(val layout: KeycapLayout, val image: String, val framing: KeycapCollage.Framing)

    private val prefs by lazy { ConfigManager.getLocalPrefs(this) }
    private val dark by lazy { intent.getBooleanExtra(AppearanceProfiles.EXTRA_DARK, false) }
    private val profile by lazy { AppearanceProfiles.forProfile(prefs, dark) }
    private val kit by lazy { SettingsKit(this) }
    private val images by lazy { KeycapImages.Cache(this) }
    private val importer by lazy { ViewModelProvider(this)[ImageImport::class.java] }
    private val letters = Target(KeycapStyles.LETTERS, "字母键", true)
    private val functions = Target(KeycapStyles.FUNCTIONS, "功能键", false)
    private var layout = KeycapLayout.QWERTY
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
    private var collageDialog: AlertDialog? = null
    private var styles = KeycapStyles()
    private val legacyEdits = mutableMapOf<Boolean, KeycapBackground?>()
    private lateinit var groupButtons: LinearLayout
    private lateinit var keyboard: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var selection: TextView
    private lateinit var layoutValue: TextView
    private lateinit var preview: KeycapEditorPreview
    private lateinit var apply: Button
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
        styles = KeycapStyles.decode(profile.getString(ConfigManager.KEY_KEYCAP_STYLES, "").orEmpty())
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
        val toolbar = Toolbar(this).apply {
            title = "键帽样式"
            subtitle = if (dark) "深色配置" else "浅色配置"
            setTitleTextColor(kit.color(R.color.text_primary))
            setSubtitleTextColor(kit.color(R.color.text_secondary))
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(kit.color(R.color.text_primary))
            navigationContentDescription = "返回"
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        val side = kit.dimen(R.dimen.space_lg)
        val body = column().apply { setPadding(side, 0, side, side) }
        root.addView(NestedScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))

        layoutValue = kit.rowValue(layout.title)
        kit.group(body, null, listOf(
            kit.navRow("键盘布局", R.drawable.ic_nav_keyboard, value = layoutValue) {
                options("键盘布局", KeycapLayout.entries.map(KeycapLayout::title), layout.ordinal) { index ->
                    val next = KeycapLayout.entries[index]
                    if (layout != next) {
                        layout = next
                        shapeSelection.clear()
                        if (!target.group) target = letters
                    }
                    layoutValue.text = layout.title
                    showKeyboard()
                    showPanel()
                }
            },
            kit.navRow("选择单个按键") {
                val keys = availableKeys()
                options("选择单个按键", keys.map(Target::name) + "输入其他按键",
                    keys.indexOfFirst { it.id == target.id }) { if (it == keys.size) enterKey() else select(keys[it]) }
            },
            kit.navRow("整图分配", R.drawable.ic_nav_palette, summary = "用一张图片铺满当前布局") {
                chooseImage(COLLAGE_TARGET_PREFIX + layout.name, isPressed = false)
            }
        ), first = true)
        groupButtons = LinearLayout(this)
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
        tabs = LinearLayout(this)
        body.addView(tabs, spaced())
        preview = KeycapEditorPreview(this, images).apply {
            changeCorner = { index, value -> changeShape { shape ->
                val updated = if (linked) KeycapEdges.all(value) else cornersWith(shape, index, value)
                shape.copy(corners = updated)
            } }
            changeCrop = { x, y, zoom -> changeBackground { it.copy(x = x, y = y, zoom = zoom) } }
            finishGesture = { save(); showPanel() }
        }
        body.addView(preview, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.keycap_edit_preview_height)))
        panel = column()
        body.addView(panel)

        val footer = column().apply { setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_sm)) }
        apply = Button(this).apply {
            text = "重启输入法并应用"
            isAllCaps = false
            setTextColor(kit.color(R.color.on_primary))
            kit.primaryButton(this)
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnClickListener {
                save()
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
        SettingsWindow.applyPage(window, root, toolbar, footer, onBack = ::finish)
        refreshApply()
        showKeyboard()
        showPanel()
        collageDraft?.let(::showCollage)

        importer.result.observe(this) { result ->
            if (result == null) return@observe
            pickerTarget = null
            importer.result.value = null
            val collage = collageLayout(result.target)
            val chosen = if (collage == null) findTarget(result.target) else null
            if (result.image != null && collage != null) {
                showCollage(CollageDraft(collage, result.image, KeycapCollage.Framing()))
            } else if (result.image != null && chosen != null) {
                applyImage(chosen, result.image, result.pressed)
                SettingsKit.confirmHaptic(preview)
            } else {
                Toast.makeText(this, result.error ?: "无法保存键帽图片", Toast.LENGTH_LONG).show()
            }
            showPanel()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        save()
        outState.putString("layout", layout.name)
        outState.putString("section", section.name)
        outState.putString("target", target.id)
        outState.putBoolean("selectingShapes", selectingShapes)
        outState.putStringArrayList("shapeSelection", ArrayList(shapeSelection.keys))
        outState.putBoolean("pressed", pressed)
        outState.putBoolean("linked", linked)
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

    override fun onPause() {
        save()
        super.onPause()
    }

    override fun onDestroy() {
        collageDialog?.setOnDismissListener(null)
        collageDialog?.dismiss()
        super.onDestroy()
    }

    private fun layoutRows(current: KeycapLayout = layout) = KeycapKeys.rows(current) {
        prefs.getString(it.prefKey, null)
    }

    private fun keyTarget(key: PositionKey, current: KeycapLayout = layout) =
        Target(checkNotNull(KeycapKeys.id(current, key.id, "")), key.spokenLabel, KeycapKeys.previewLetter(current, key))

    private fun findTarget(id: String): Target? = when (id) {
        letters.id -> letters
        functions.id -> functions
        else -> KeycapLayout.entries.firstOrNull { it.name == id.substringBefore(':') }?.let { current ->
            layoutRows(current).asSequence().flatten().filterNotNull().map { keyTarget(it, current) }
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
        val input = AppCompatEditText(this).apply {
            setSingleLine()
            hint = "例如 § 或 #-8"
        }
        val dialog = AlertDialog.Builder(this).setTitle("输入其他按键")
            .setMessage("输入一个字符，或在按键编号前加 #。").setView(input)
            .setNegativeButton("取消", null).setPositiveButton("确定", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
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
        save()
        selectingShapes = false
        shapeSelection.clear()
        target = item
        showPanel()
        SettingsKit.tickHaptic(selection)
    }

    private fun availableKeys() = (layoutRows().flatten().filterNotNull().map { keyTarget(it) } +
        styles.configuredKeys(layout).mapNotNull(::findTarget)).distinctBy(Target::id)

    private fun toggleMultiSelect() {
        if (selectingShapes) {
            select(shapeSelection.values.lastOrNull() ?: target)
            return
        }
        save()
        selectingShapes = true
        section = Section.SHAPE
        if (!target.group) shapeSelection[target.id] = target
        showPanel()
        SettingsKit.tickHaptic(selection)
    }

    private fun selectTile(item: Target) {
        if (!selectingShapes) {
            select(item)
            return
        }
        save()
        if (shapeSelection.remove(item.id) == null) shapeSelection[item.id] = item
        showPanel()
        SettingsKit.tickHaptic(selection)
    }

    private fun chooseShapeKeys() {
        val keys = (availableKeys() + shapeSelection.values).distinctBy(Target::id)
        val checked = BooleanArray(keys.size) { keys[it].id in shapeSelection }
        AlertDialog.Builder(this).setTitle("选择键帽")
            .setMultiChoiceItems(keys.map(Target::name).toTypedArray(), checked) { _, index, value ->
                checked[index] = value
            }.setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                shapeSelection.clear()
                keys.filterIndexed { index, _ -> checked[index] }.associateByTo(shapeSelection, Target::id)
                showPanel()
            }.show()
    }

    private fun showKeyboard() {
        keyboard.removeAllViews()
        tiles.clear()
        val rows = layoutRows()
        val widest = rows.maxOf { row -> row.sumOf { (it?.weight ?: 1f).toDouble() } }.toFloat()
        for (row in rows) {
            val line = LinearLayout(this).apply { gravity = Gravity.CENTER; weightSum = widest }
            for (key in row) {
                val view = if (key == null) View(this) else Tile(key, keyTarget(key)).also(tiles::add)
                val size = kit.dimen(R.dimen.settings_touch_height)
                line.addView(view, LinearLayout.LayoutParams(0, size, key?.weight ?: 1f))
            }
            keyboard.addView(line)
        }
    }

    private fun showPanel() {
        groupButtons.removeAllViews()
        groupButtons.addView(tab(letters.name, !selectingShapes && target == letters) { select(letters) }, weighted())
        groupButtons.addView(tab(functions.name, !selectingShapes && target == functions) { select(functions) }, weighted())
        groupButtons.addView(tab(if (selectingShapes) "完成多选" else "多选形状", selectingShapes, ::toggleMultiSelect), weighted())
        tabs.visibility = if (selectingShapes) View.GONE else View.VISIBLE
        tabs.removeAllViews()
        for (item in Section.entries) {
            tabs.addView(tab(item.title, item == section) {
                save()
                section = item
                showPanel()
            }, weighted())
        }
        selection.text = when {
            selectingShapes && shapeSelection.isEmpty() -> "点按预览中的键帽开始多选"
            selectingShapes -> "已选 ${shapeSelection.size} 个键帽"
            target.group -> "${target.name}默认样式"
            else -> "${target.name}键"
        }
        panel.removeAllViews()
        if (selectingShapes) {
            panel.addView(kit.navRow("从列表多选", onClick = ::chooseShapeKeys))
            if (shapeSelection.isNotEmpty()) showShape()
            refreshPreview()
            return
        }
        when (section) {
            Section.SHAPE -> showShape()
            Section.BACKGROUND -> showBackground()
            Section.LABEL -> showLabel()
        }
        panel.addView(kit.navRow(if (target.group) "重置分组默认样式" else "恢复跟随分组") {
            if (target.group) clearLegacy(target.letter)
            update(target, KeycapStyle())
            save()
            showPanel()
        })
        refreshPreview()
    }

    private fun showShape() {
        val keys = shapeTargets()
        val current = keys.map { styles.resolve(it.id, it.letter).shape }
        val outlines = keys.map { styles.get(it.id).shape?.outline }.distinct()
        val options = listOf(if (!selectingShapes && target.group) "原生" else "跟随分组") +
            KeycapOutline.entries.map(KeycapOutline::title)
        val selected = if (outlines.size == 1) outlines.single()?.let { it.ordinal + 1 } ?: 0 else -1
        choice("轮廓", options, selected) { index ->
            editShapes { shape ->
                if (index == 0) null else (shape ?: KeycapShape()).copy(outline = KeycapOutline.entries[index - 1])
            }
            save()
            showPanel()
        }
        val shapes = current.filterNotNull()
        if (shapes.size != current.size) return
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
        if (updated == styles) return
        styles = updated
        dirty = true
        refreshPreview()
    }

    private fun showBackground() {
        choice("状态", listOf("普通态", "按压态"), if (pressed) 1 else 0) { pressed = it == 1; showPanel() }
        val explicit = if (pressed) styles.get(target.id).pressed else styles.get(target.id).background
        val value = if (pressed) effective(target).pressed else effective(target).background
        val options = listOf(when {
            pressed && target.group -> "自动反馈"
            !target.group -> "跟随分组"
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
        if (styles.imageIds().any { it != value?.image }) {
            panel.addView(kit.navRow("选用已有图片") { chooseExistingImage(value?.image) })
        }
        when (value?.fill) {
            KeycapFill.IMAGE -> {
                panel.addView(kit.navRow("更换图片") { chooseImage() })
                choice("适配方式", listOf("填满", "完整显示"), if (value.fillBounds) 0 else 1) {
                    setBackground(value.copy(fillBounds = it == 0, x = 0, y = 0))
                }
                slider("缩放", value.zoom, 100, 400) { zoom -> changeBackground { it.copy(zoom = zoom) } }
                slider("水平位置", value.x, -100, 100) { x -> changeBackground { it.copy(x = x) } }
                slider("垂直位置", value.y, -100, 100) { y -> changeBackground { it.copy(y = y) } }
            }
            KeycapFill.SOLID -> panel.addView(kit.navRow("纯色", value = kit.rowValue(hex(value.color))) {
                chooseColor(value.color) { setBackground(value.copy(color = it)) }
            })
            else -> Unit
        }
        if (value?.fill == KeycapFill.IMAGE || value?.fill == KeycapFill.SOLID) {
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
        val cells = KeycapCollage.cells(draft.layout, layoutRows(draft.layout))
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
        collageDialog = AlertDialog.Builder(this).setTitle("整图分配")
            .setView(NestedScrollView(this).apply { addView(content) })
            .setNegativeButton("取消", null).setPositiveButton("应用", null).create().apply {
                setOnDismissListener { collageDraft = null; collageDialog = null }
                show()
                getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { button ->
                    val backgrounds = KeycapCollage.backgrounds(cells, draft.image, bitmap.width, bitmap.height, board.framing)
                    val updated = styles.withBackgrounds(backgrounds)
                    val valid = runCatching { KeycapStyles.parse(updated.encode()) }
                    if (valid.isFailure) {
                        Toast.makeText(this@KeycapEditorActivity, "键帽配置已达到容量上限", Toast.LENGTH_LONG).show()
                    } else {
                        styles = updated
                        dirty = true
                        save()
                        showPanel()
                        SettingsKit.confirmHaptic(button)
                        dismiss()
                    }
                }
            }
    }

    private fun chooseExistingImage(current: String?) {
        val box = column()
        val dialog = AlertDialog.Builder(this).setTitle("选用已有图片")
            .setView(NestedScrollView(this).apply { addView(box) }).setNegativeButton("取消", null).create()
        styles.imageIds().filter { it != current }.forEachIndexed { index, id ->
            val bitmap = images.get(id) ?: return@forEachIndexed
            val thumbnail = ImageView(this).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.CENTER_CROP
                val size = kit.dimen(R.dimen.settings_touch_height)
                layoutParams = LinearLayout.LayoutParams(size, size)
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
        val value = base.copy(fill = KeycapFill.IMAGE, image = image, zoom = 100, x = 0, y = 0, slice = null)
        update(item, if (isPressed) current.copy(pressed = value) else current.copy(background = value))
        save()
    }

    private fun setBackground(value: KeycapBackground?) {
        val current = styles.get(target.id)
        update(target, if (pressed) current.copy(pressed = value) else current.copy(background = value))
        save()
        showPanel()
    }

    private fun changeBackground(change: (KeycapBackground) -> KeycapBackground) {
        val current = styles.get(target.id)
        val inherited = effective(target)
        val value = (if (pressed) inherited.pressed ?: inherited.background else inherited.background) ?: return
        update(target, if (pressed) current.copy(pressed = change(value)) else current.copy(background = change(value)))
    }

    private fun showLabel() {
        val current = effective(target).label ?: KeycapLabel()
        val modes = listOf("默认") + KeycapText.entries.map(KeycapText::title)
        choice("字标颜色", modes, styles.get(target.id).label?.let { it.mode.ordinal + 1 } ?: 0) { index ->
            setLabel(KeycapText.entries.getOrNull(index - 1)?.let { current.copy(mode = it) })
        }
        if (current.mode == KeycapText.CUSTOM) {
            panel.addView(kit.navRow("自定义字色", value = kit.rowValue(hex(current.color))) {
                chooseColor(current.color) { setLabel(current.copy(color = it)) }
            })
        }
        panel.addView(kit.switchRow("字标描边", current.outline) { setLabel(current.copy(outline = it)) }.view)
    }

    private fun setLabel(value: KeycapLabel?) {
        update(target, styles.get(target.id).copy(label = value))
        save()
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
        legacyEdits[letter] = null
        dirty = true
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
        val group = styles.get(if (item.letter) letters.id else functions.id)
        val legacy = if (item.letter in legacyEdits) legacyEdits[item.letter] else readColor(legacyColor(item.letter))?.let {
            KeycapBackground(KeycapFill.SOLID, it, opacity = profile.getInt(legacyOpacity(item.letter), 100))
        }
        val defaults = group.inherit(KeycapStyle(background = legacy))
        return if (item.group) defaults else styles.resolve(item.id, item.letter).inherit(defaults)
    }

    private fun refreshPreview() {
        val shown = if (selectingShapes) shapeSelection.values.lastOrNull() else target
        preview.visibility = if (shown == null) View.GONE else View.VISIBLE
        tiles.forEach { tile ->
            tile.isSelected = if (selectingShapes) tile.item.id in shapeSelection else tile.item == target
            tile.invalidate()
        }
        if (shown == null) return
        val style = effective(shown)
        preview.style = style
        preview.surface = surface()
        preview.sample = if (shown.group) { if (shown.letter) "A" else "空格" } else shown.name
        preview.nativeFill = nativeFill(shown.letter)
        preview.nativeText = defaultText()
        val sample = tiles.firstOrNull { it.item == shown } ?: tiles.firstOrNull {
            if (shown.letter) it.item.letter else it.item.id.endsWith(":32")
        }
        preview.aspect = sample?.aspect() ?: 1f
        preview.showPressed = section == Section.BACKGROUND && pressed
        preview.editCorners = section == Section.SHAPE && shapeTargets().all {
            when (styles.resolve(it.id, it.letter).shape?.outline) {
                KeycapOutline.ROUNDED, KeycapOutline.CUT -> true
                else -> false
            }
        }
        preview.editImage = section == Section.BACKGROUND &&
            (if (pressed) style.pressed else style.background)?.fill == KeycapFill.IMAGE
        preview.contentDescription = "${shown.name}键帽预览"
        preview.invalidate()
    }

    private fun update(item: Target, style: KeycapStyle) {
        val previous = styles.get(item.id)
        val changed = styles.with(item.id, style)
        if (changed == styles) return
        if (item.group && previous.background != style.background) {
            legacyEdits[item.letter] = style.background?.takeIf { it.fill == KeycapFill.SOLID }
        }
        styles = changed
        dirty = true
        refreshPreview()
    }

    private fun save() {
        if (!dirty) return
        profile.edit {
            putString(ConfigManager.KEY_KEYCAP_STYLES, styles.encode())
            for ((letter, background) in legacyEdits) {
                if (background == null) {
                    remove(legacyColor(letter))
                    remove(legacyOpacity(letter))
                } else {
                    putString(legacyColor(letter), hex(background.color))
                    putInt(legacyOpacity(letter), background.opacity)
                }
            }
        }
        legacyEdits.clear()
        dirty = false
        needsRestart = true
        setResult(RESULT_OK)
        refreshApply()
    }

    private fun refreshApply() {
        apply.isEnabled = needsRestart
        apply.alpha = if (needsRestart) 1f else .55f
    }

    private fun choice(title: String, labels: List<String>, selected: Int, select: (Int) -> Unit) {
        panel.addView(kit.navRow(title, value = kit.rowValue(labels.getOrNull(selected) ?: "混合")) {
            options(title, labels, selected, select)
        })
    }

    private fun options(title: String, labels: List<String>, selected: Int, select: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
            dialog.dismiss()
            select(index)
        }.setNegativeButton("取消", null).show()
    }

    private fun slider(title: String, value: Int, min: Int, max: Int, mixed: Boolean = false, change: (Int) -> Unit) {
        val initial = if (mixed) "$title  混合" else "$title  $value%"
        val label = kit.resourceLabel(initial, R.dimen.settings_description_size, R.color.text_secondary)
        panel.addView(label, spaced())
        panel.addView(kit.seekBar(max - min, value - min, title).apply {
            minimumHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val percent = progress + min
                    label.text = "$title  $percent%"
                    change(percent)
                    if (!bar.isPressed) save()
                }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    save()
                    SettingsKit.tickHaptic(bar)
                }
            })
        })
    }

    private fun chooseColor(color: Int, saveColor: (Int) -> Unit) {
        val content = column().apply {
            val spacing = kit.dimen(R.dimen.space_lg)
            setPadding(spacing, kit.dimen(R.dimen.space_sm), spacing, 0)
        }
        val input = AppCompatEditText(this).apply {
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
        val dialog = AlertDialog.Builder(this).setTitle("颜色").setView(content)
            .setNegativeButton("取消", null).setPositiveButton("确定", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = input.text.toString().trim().removePrefix("#")
            if (text.length != 6 || text.toIntOrNull(16) == null) input.error = "请输入 6 位十六进制颜色"
            else {
                saveColor("#$text".toColorInt())
                dialog.dismiss()
            }
        }
    }

    private fun hex(value: Int) = "#%06X".format(value and 0xffffff)

    private fun tab(title: String, selected: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = title
        gravity = Gravity.CENTER
        minHeight = kit.dimen(R.dimen.settings_touch_height)
        setTextColor(kit.color(if (selected) R.color.primary else R.color.text_secondary))
        if (selected) setTypeface(typeface, Typeface.BOLD)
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
            val style = effective(item)
            val background = style.background
            val image = images.get(background?.image)
            val native = nativeFill(item.letter)
            val radius = resources.getDimension(R.dimen.radius_sm)
            drawing.geometry(rect, style.shape, radius)
            drawing.fill(canvas, background, image, native)
            if (isSelected) canvas.drawRoundRect(rect, radius, radius, selected)
            val color = drawing.labelColor(style, image, native, surface(), defaultText())
            if (currentTextColor != color) setTextColor(color)
            if (style.label?.outline == true) {
                val stroke = if (io.mo.xatype.hooks.KeyboardContrast.isDark(color)) Color.WHITE else Color.BLACK
                setShadowLayer(kit.dimen(R.dimen.space_xs) / 3f, 0f, 0f, stroke)
            } else if (shadowRadius != 0f) setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            super.onDraw(canvas)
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
                val image = runCatching { KeycapImages.fromUri(app, uri, collageLayout(target) != null) }
                loading = false
                result.postValue(Result(target, pressed, image.getOrNull(),
                    image.exceptionOrNull()?.message?.let { "无法导入图片：$it" }))
            }
        }

        override fun onCleared() { worker.shutdownNow() }
    }

    private companion object {
        const val COLLAGE_TARGET_PREFIX = "collage:"

        fun collageLayout(target: String): KeycapLayout? =
            KeycapLayout.entries.firstOrNull { target == COLLAGE_TARGET_PREFIX + it.name }
    }
}
