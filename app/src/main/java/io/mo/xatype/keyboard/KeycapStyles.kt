package io.mo.xatype.keyboard

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

internal enum class KeycapOutline(val title: String) {
    RECTANGLE("直角矩形"), ROUNDED("圆角矩形"), CAPSULE("胶囊"), OVAL("椭圆"), CUT("切角矩形"),
    FREEFORM("自由轮廓")
}

internal data class KeycapEdges(val topLeft: Int, val topRight: Int, val bottomRight: Int, val bottomLeft: Int) {
    fun values() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    companion object {
        fun all(value: Int) = KeycapEdges(value, value, value, value)
    }
}

internal data class KeycapInsets(val top: Int = 0, val right: Int = 0, val bottom: Int = 0, val left: Int = 0) {
    fun values() = listOf(top, right, bottom, left)
}

internal data class KeycapShape(
    val outline: KeycapOutline = KeycapOutline.ROUNDED,
    val corners: KeycapEdges = KeycapEdges.all(28),
    val insets: KeycapInsets = KeycapInsets(),
    val contour: KeycapContour = KeycapContour.rectangle
)

internal enum class KeycapFill(val title: String) {
    NATIVE("原生"), SOLID("纯色"), IMAGE("图片"), CLEAR("透明")
}

/** Source pixels expressed in ten-thousandths of the shared image dimensions. */
internal data class KeycapImageSlice(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init {
        require(left in 0 until right && right <= SCALE && top in 0 until bottom && bottom <= SCALE) {
            "键帽图片切片超出范围"
        }
    }

    fun values() = listOf(left, top, right, bottom)

    companion object {
        const val SCALE = 10_000
        fun fromFractions(left: Float, top: Float, right: Float, bottom: Float): KeycapImageSlice {
            fun units(value: Float) = (value * SCALE).roundToInt().coerceIn(0, SCALE)
            val l = units(left).coerceAtMost(SCALE - 1)
            val t = units(top).coerceAtMost(SCALE - 1)
            return KeycapImageSlice(l, t, units(right).coerceAtLeast(l + 1), units(bottom).coerceAtLeast(t + 1))
        }
    }
}

internal enum class Finish(val title: String) {
    FLAT("平面"), LINEAR("纵向渐变"), SIDE("横向渐变"), RADIAL("径向渐变"), METAL("银隅"), GLASS("翠泠"), SOFT("朦胧")
}

internal enum class PressEffect(val title: String) {
    DEFAULT("默认"), RIPPLE("涟漪"), LIGHT("发光"), SPARK("星芒")
}

internal data class KeycapBackground(
    val fill: KeycapFill = KeycapFill.NATIVE,
    val color: Int = 0xffdddddd.toInt(),
    val image: String? = null,
    val opacity: Int = 100,
    val fillBounds: Boolean = true,
    val zoom: Int = 100,
    val x: Int = 0,
    val y: Int = 0,
    val slice: KeycapImageSlice? = null,
    // Resolved only when a keyboard backdrop supplies an opacity for native keys.
    val nativeOpacity: Int = 100,
    val finish: Finish = Finish.FLAT,
    val end: Int = 0xffabbfd4.toInt(),
    val border: Int = 0,
    val edge: Int = -1,
    val light: Int = 0,
    val depth: Int = 0,
    val depthAngle: Int? = null,
    val patch: Int = 0,
    val effect: PressEffect = PressEffect.DEFAULT
) {
    val drawingOpacity get() = if (fill == KeycapFill.NATIVE) nativeOpacity else opacity
}

internal enum class KeycapText(val title: String) {
    DEFAULT("跟随键盘"), AUTO("自动对比"), CUSTOM("自定义")
}

internal data class KeycapLabel(val mode: KeycapText = KeycapText.DEFAULT, val color: Int = -1, val outline: Boolean = false,
    val hidden: Boolean = false, val text: String = "", val hint: String = "",
    val font: Int = 0, val size: Int = 100, val x: Int = 0, val y: Int = 0,
    val hintSize: Int = 55, val hintX: Int = 30, val hintY: Int = -30,
    val icon: String? = null, val bold: Boolean = false, val hintColor: Int? = null
) {
    private val replacesText get() = hidden || text.isNotEmpty() || hint.isNotEmpty() || icon != null ||
        font != 0 || bold || x != 0 || y != 0
    val custom get() = replacesText || size != 100

    fun displayMain(caption: String) = displayLetter(text, caption).ifEmpty { caption }
    fun displayHint(caption: String) = displayLetter(hint, caption)

    private fun displayLetter(value: String, caption: String): String {
        val letter = value.singleOrNull() ?: return value
        if (letter !in 'a'..'z' && letter !in 'A'..'Z') return value
        return when (caption.singleOrNull() ?: return value) {
            in 'A'..'Z' -> letter.uppercaseChar().toString()
            in 'a'..'z' -> letter.lowercaseChar().toString()
            else -> value
        }
    }

    // A size change alone keeps the host font, case, hints and swipe labels.
    val nativeTextScale: Float? get() = if (replacesText) null else size / 100f
}

/** Null properties inherit independently. A native fill is an explicit value. */
internal data class KeycapStyle(
    val shape: KeycapShape? = null,
    val background: KeycapBackground? = null,
    val pressed: KeycapBackground? = null,
    val label: KeycapLabel? = null,
    val mainColor: Int? = null
) {
    fun withBackground(isPressed: Boolean, value: KeycapBackground?) =
        if (isPressed) copy(pressed = value) else copy(background = value)

    fun editLabel(resolved: KeycapStyle, change: (KeycapLabel) -> KeycapLabel) =
        copy(mainColor = resolved.mainColor, label = change(resolved.label ?: KeycapLabel()))

    fun withoutHints(hideAll: Boolean, hiddenDigit: String? = null): KeycapStyle {
        if (label == null || label.hint.isEmpty() || (!hideAll && label.hint != hiddenDigit)) return this
        return copy(label = label.copy(hint = ""))
    }

    val empty get() = this == KeycapStyle()

    fun inherit(default: KeycapStyle) = KeycapStyle(
        shape ?: default.shape, background ?: default.background,
        pressed ?: default.pressed, label ?: default.label,
        mainColor ?: default.mainColor.takeIf { label == null }
    )

    fun imageIds() = listOfNotNull(background?.image, pressed?.image, label?.icon).toSet()
}

internal enum class ToolbarIcon(val title: String, vararg val resources: String) {
    APPS("功能菜单", "ic_toolbar_apps"),
    SWITCH("键盘选择", "ic_toolbar_keyboard"),
    EMOJI("表情", "ic_toolbar_emoji"),
    CLIPBOARD("剪贴板", "ic_system_clipboard"),
    VOICE("语音输入", "ic_mode_voice", "ic_toolbar_voice"),
    COLLAPSE("收起键盘", "ic_toolbar_collapse"),
    LAYOUT("键盘调节", "ic_toolbar_layout"),
    TRANSLATE("翻译", "ic_toolbar_translate"),
    REPLY("AI表达", "ic_toolbar_smart_reply"),
    AI("超级小爱", "ic_intent_ai_express", "ic_toolbar_ai"),
    FLOATING("悬浮键盘", "ic_toolbar_floating_keyboard"),
    SPLIT("分离键盘", "ic_toolbar_split_keyboard"),
    TRADITIONAL("繁体输入", "ic_apps_panel_traditional"),
    SETTINGS("设置", "ic_apps_panel_settings"),
    MANAGE("工具栏管理", "ic_apps_panel_toolbar"),
    UNDO("撤销清空", "ic_typeless_undo"),
    DONE("完成编辑", "ic_toolbar_edit_done")
}

internal enum class SymbolColor(val title: String, val field: String) {
    PANEL("面板背景", "keyboardBackground"),
    SIDEBAR("分类栏与功能键背景", "keyBackgroundSpecial"),
    GRID("符号区背景", "keyBackgroundDefault"),
    TEXT("分类与符号文字", "keyTextColor"),
    DIVIDER("分隔线", "dividerColor")
}

internal enum class BarColor(val title: String) {
    BAR("工具栏背景"), ICON("工具栏图标"), TOP("键盘顶部背景"), WORD("候选文字"),
    FIRST("首选文字"), SELECTED("候选选中背景"), PRESSED("候选按压背景")
}

internal data class ToolbarPanel(
    val enabled: Boolean = false,
    val radius: Int = 12,
    val horizontal: Int = 6,
    val vertical: Int = 5,
    val shadow: Int = 3,
    val offsetX: Int = 0,
    val offsetY: Int = 0
) {
    companion object {
        const val MAX_OFFSET_X = 16
        const val MAX_OFFSET_Y = 12
    }
}

internal data class KeycapStyles(
    private val styles: Map<String, KeycapStyle> = emptyMap(),
    val artwork: KeyboardArtwork? = null,
    val cover: String? = null,
    val stickers: List<KeySticker> = emptyList(),
    val barColors: Map<BarColor, Int> = emptyMap(),
    val toolbar: ToolbarPanel = ToolbarPanel(),
    val toolbarIcons: Map<ToolbarIcon, String> = emptyMap(),
    val symbolColors: Map<SymbolColor, Int> = emptyMap()
) {
    fun get(id: String): KeycapStyle = styles[id] ?: KeycapStyle()

    /** The candidate sidebar has its own row count, so it uses the unbroken column crop. */
    val t9SidebarBackground: KeycapBackground? by lazy { joinSidebarSlices(KeycapLayout.T9) }
    private val numberSidebarBackground: KeycapBackground? by lazy { joinSidebarSlices(KeycapLayout.OTHER) }

    fun sidebarBackground(layout: KeycapLayout): KeycapBackground? = when (layout) {
        KeycapLayout.T9 -> t9SidebarBackground
        KeycapLayout.OTHER -> numberSidebarBackground
        else -> null
    }

    val sidebarPanel by lazy { sidebarPanel(KeycapLayout.T9) }

    fun sidebarPanel(layout: KeycapLayout): KeycapStyle {
        val bar = get(sidebarId(layout))
        return KeycapStyle(shape = bar.shape, background = bar.background ?: sidebarBackground(layout))
    }

    fun sidebarCell(id: String, layout: KeycapLayout = KeycapLayout.T9): KeycapStyle {
        val bar = get(sidebarId(layout))
        return if (continuousSidebar(layout)) bar.copy(background = sidebarPanel(layout).background).inherit(get(id))
        else bar.inherit(get(id))
    }

    fun continuousSidebar(layout: KeycapLayout) = get(sidebarId(layout)).let { it.background != null || it.shape != null }

    // With no candidates the host shows scrollable punctuation over the same panel.
    fun useSidebarPanel(hasCandidates: Boolean, layout: KeycapLayout) = hasCandidates || continuousSidebar(layout)

    private fun joinSidebarSlices(layout: KeycapLayout): KeycapBackground? {
        val sidebarKeys = KeycapKeys.sidebar(layout)
        if (sidebarKeys.isEmpty()) return null
        val backgrounds = sidebarKeys.map { key ->
            styles[KeycapKeys.sidebarId(layout, key.id)]?.background ?: return null
        }
        val first = backgrounds.first()
        val start = first.slice ?: return null
        if (first.fill != KeycapFill.IMAGE || first.image == null) return null
        var bottom = start.bottom
        for (background in backgrounds.drop(1)) {
            val slice = background.slice ?: return null
            if (background.copy(slice = start) != first || slice.left != start.left ||
                slice.right != start.right || slice.top != bottom) return null
            bottom = slice.bottom
        }
        return first.copy(slice = start.copy(bottom = bottom))
    }

    fun resolve(id: String, letter: Boolean): KeycapStyle {
        if (id == SYMBOL_GRID || id == SYMBOL_RAIL || id == SIDEBAR || id == NUMBER_SIDEBAR) return get(id)
        val defaults = get(if (letter) LETTERS else FUNCTIONS)
        // Hidden legends can be baked into the tile. The separator needs its own
        // caption, so only inherit a Shift slice meant for a separate legend.
        val slotBackground = KeycapKeys.collageSlotVariants[id]?.let { get(it) }
            ?.takeUnless { it.label?.hidden == true }?.background
            ?.takeIf { it.fill == KeycapFill.IMAGE && it.slice != null }
        return get(id).inherit(if (slotBackground == null) defaults else defaults.copy(background = slotBackground))
    }

    fun with(id: String, style: KeycapStyle) =
        copy(styles = if (style.empty) styles - id else styles + (id to style))

    // Preserve the original label mode for hints, including automatic contrast.
    fun withMainColor(color: Int): KeycapStyles {
        val updated = styles.toMutableMap()
        val groups = setOf(LETTERS, FUNCTIONS, SIDEBAR, NUMBER_SIDEBAR, SYMBOL_GRID, SYMBOL_RAIL)
        for (id in groups + styles.keys) {
            val style = get(id)
            if (id in groups || style.label != null || style.mainColor != null) {
                updated[id] = style.copy(mainColor = color)
            }
        }
        return copy(styles = updated)
    }

    fun <T> editKeys(keys: Collection<T>, id: (T) -> String, resolve: (T) -> KeycapStyle,
                     change: T.(KeycapStyle, KeycapStyle) -> KeycapStyle): KeycapStyles =
        withEdits(keys.associate { item ->
            val key = id(item)
            key to item.change(get(key), resolve(item))
        })

    private fun withEdits(edits: Map<String, KeycapStyle>): KeycapStyles {
        val updated = styles.toMutableMap()
        for ((id, style) in edits) {
            if (style.empty) updated.remove(id) else updated[id] = style
        }
        return copy(styles = updated)
    }

    fun editShapes(keys: Map<String, Boolean>, change: (KeycapShape?) -> KeycapShape?): KeycapStyles {
        return withEdits(keys.mapValues { (id, letter) ->
            get(id).copy(shape = change(resolve(id, letter).shape))
        })
    }

    fun withBackgrounds(backgrounds: Map<String, KeycapBackground>): KeycapStyles {
        val updates = backgrounds.mapValuesTo(LinkedHashMap()) { (id, background) ->
            get(id).copy(background = background)
        }
        for ((variant, slot) in KeycapKeys.collageSlotVariants) {
            val existing = styles[variant] ?: continue
            backgrounds[slot]?.let { updates[variant] = existing.copy(background = it) }
        }
        return copy(styles = styles + updates)
    }

    fun imageIds(): Set<String> = styles.values.flatMapTo(linkedSetOf(), KeycapStyle::imageIds).apply {
        artwork?.background?.image?.let(::add)
        cover?.let(::add)
        addAll(toolbarIcons.values)
        stickers.mapTo(this) { it.image }
    }

    fun configuredKeys(layout: KeycapLayout): Set<String> =
        styles.keys.filterTo(linkedSetOf()) { it.startsWith("${layout.name}:") }

    fun encode(): String {
        val hasTheme = artwork != null || cover != null || stickers.isNotEmpty() ||
            symbolColors.isNotEmpty() || toolbarIcons.isNotEmpty() || barColors.isNotEmpty() || toolbar != ToolbarPanel()
        if (styles.isEmpty() && !hasTheme) return ""
        val root = JSONObject()
        if (hasTheme) {
            val theme = JSONObject().put("cover", cover)
            if (toolbarIcons.isNotEmpty()) theme.put("toolbarIcons", JSONObject().apply {
                toolbarIcons.forEach { (key, image) -> put(key.name, image) }
            })
            if (toolbar != ToolbarPanel()) theme.put("toolbar", JSONObject()
                .put("enabled", toolbar.enabled).put("radius", toolbar.radius)
                .put("horizontal", toolbar.horizontal).put("vertical", toolbar.vertical)
                .put("shadow", toolbar.shadow)
                .put("offsetX", toolbar.offsetX).put("offsetY", toolbar.offsetY))
            if (symbolColors.isNotEmpty()) theme.put("symbols", JSONObject().apply {
                symbolColors.forEach { (role, color) -> put(role.name, color) }
            })
            if (barColors.isNotEmpty()) theme.put("bar", JSONObject().apply {
                barColors.forEach { (key, color) -> put(key.name, color) }
            })
            if (stickers.isNotEmpty()) theme.put("stickers", JSONArray(stickers.map { it.json() }))
            artwork?.let {
                theme.put("backdrop", encodeBackground(it.background)).put("keyOpacity", it.keyOpacity)
                    .put("overlayOpacity", it.overlayOpacity)
            }
            root.put(THEME, theme)
        }
        for ((id, style) in styles) {
            val item = JSONObject().put("mainColor", style.mainColor)
            style.shape?.let { shape ->
                val json = JSONObject().put("outline", shape.outline.name)
                    .put("corners", JSONArray(shape.corners.values())).put("insets", JSONArray(shape.insets.values()))
                if (shape.outline == KeycapOutline.FREEFORM || shape.contour != KeycapContour.rectangle) {
                    json.put("points", JSONArray(shape.contour.coordinates()))
                }
                item.put("shape", json)
            }
            style.background?.let { item.put("background", encodeBackground(it)) }
            style.pressed?.let { item.put("pressed", encodeBackground(it)) }
            style.label?.let { item.put("label", JSONObject().put("mode", it.mode.name)
                .put("color", it.color).put("outline", it.outline).apply {
                    if (it != KeycapLabel(it.mode, it.color, it.outline)) {
                        put("hidden", it.hidden).put("text", it.text).put("hint", it.hint).put("font", it.font)
                        put("size", it.size).put("x", it.x).put("y", it.y).put("hintSize", it.hintSize)
                        put("hintX", it.hintX).put("hintY", it.hintY).put("icon", it.icon).put("bold", it.bold)
                        put("hintColor", it.hintColor)
                    }
                }) }
            root.put(id, item)
        }
        return root.toString()
    }

    companion object {
        const val SYMBOL_GRID = "symbols:grid"
        const val SYMBOL_RAIL = "symbols:rail"
        const val SIDEBAR = "T9:sidebar"
        const val NUMBER_SIDEBAR = "OTHER:sidebar"
        fun sidebarId(layout: KeycapLayout) = if (layout == KeycapLayout.OTHER) NUMBER_SIDEBAR else SIDEBAR
        const val LETTERS = "letters"
        const val FUNCTIONS = "functions"
        const val MAX_BYTES = 96 * 1024
        private const val THEME = "_keyboard"
        private val idPattern = Regex("[a-zA-Z0-9_:-]{1,64}")
        private val imagePattern = Regex("[a-f0-9]{64}")

        fun isImageId(id: String) = imagePattern.matches(id)

        fun decode(raw: String): KeycapStyles = runCatching { parse(raw) }.getOrDefault(KeycapStyles())

        fun parse(raw: String): KeycapStyles {
            if (raw.isEmpty()) return KeycapStyles()
            require(raw.length <= MAX_BYTES) { "键帽设置过大" }
            val root = JSONObject(raw)
            require(root.length() - (if (root.has(THEME)) 1 else 0) <= 320) { "键帽设置过多" }
            val theme = if (root.has(THEME)) root.getJSONObject(THEME) else null
            val artwork = theme?.takeIf { it.has("backdrop") }?.let {
                KeyboardArtwork(background(it.getJSONObject("backdrop")), it.inRange("keyOpacity", 0, 0..100),
                    it.inRange("overlayOpacity", 100, 0..100))
            }
            val cover = theme?.takeIf { it.has("cover") }?.getString("cover")?.also {
                require(isImageId(it)) { "主题封面标识无效" }
            }
            val entries = buildMap {
                for (id in root.keys()) {
                    if (id == THEME) continue
                    require(idPattern.matches(id)) { "键帽标识无效" }
                    val item = root.getJSONObject(id)
                    val shape = item.optJSONObject("shape")?.let {
                        val corners = it.getJSONArray("corners").ints(0..100)
                        val insets = it.getJSONArray("insets").ints(0..35)
                        val outline = KeycapOutline.valueOf(it.getString("outline"))
                        val contour = if (outline == KeycapOutline.FREEFORM || it.has("points")) {
                            val points = it.getJSONArray("points")
                            require(points.length() <= KeycapContour.MAX_POINTS * 3)
                            KeycapContour.fromCoordinates(IntArray(points.length()) { i -> points.getInt(i) })
                        } else KeycapContour.rectangle
                        KeycapShape(outline,
                            KeycapEdges(corners[0], corners[1], corners[2], corners[3]),
                            KeycapInsets(insets[0], insets[1], insets[2], insets[3]), contour)
                    }
                    val label = item.optJSONObject("label")?.let {
                        KeycapLabel(KeycapText.valueOf(it.getString("mode")), it.getInt("color"), it.optBoolean("outline"),
                            it.optBoolean("hidden"), it.optString("text").also { s -> require(s.length <= 24) },
                            it.optString("hint").also { s -> require(s.length <= 24) }, it.inRange("font", 0, 0..3),
                            it.inRange("size", 100, 30..200), it.inRange("x", 0, -50..50), it.inRange("y", 0, -50..50),
                            it.inRange("hintSize", 55, 20..120), it.inRange("hintX", 30, -50..50), it.inRange("hintY", -30, -50..50),
                            it.optString("icon").takeIf(::isImageId), it.optBoolean("bold"),
                            if (it.has("hintColor")) it.getInt("hintColor") else null)
                    }
                    val style = KeycapStyle(shape, item.optJSONObject("background")?.let(::background),
                        item.optJSONObject("pressed")?.let(::background), label,
                        if (item.has("mainColor")) item.getInt("mainColor") else null)
                    if (!style.empty) put(id, style)
                }
            }
            val stickers = theme?.optJSONArray("stickers")?.let { list ->
                require(list.length() <= KeySticker.LIMIT)
                List(list.length()) { KeySticker.parse(list.getJSONObject(it)) }
            }.orEmpty()
            val bar = theme?.optJSONObject("bar")
            val colors = BarColor.entries.filter { bar?.has(it.name) == true }.associateWith { bar!!.getInt(it.name) }
            val toolbar = theme?.takeIf { it.has("toolbar") }?.getJSONObject("toolbar")?.let {
                ToolbarPanel(it.getBoolean("enabled"), it.inRange("radius", 12, 0..32),
                    it.inRange("horizontal", 6, 0..16), it.inRange("vertical", 5, 0..12),
                    it.inRange("shadow", 3, 0..8),
                    it.inRange("offsetX", 0, -ToolbarPanel.MAX_OFFSET_X..ToolbarPanel.MAX_OFFSET_X),
                    it.inRange("offsetY", 0, -ToolbarPanel.MAX_OFFSET_Y..ToolbarPanel.MAX_OFFSET_Y))
            } ?: ToolbarPanel()
            val icons = theme?.takeIf { it.has("toolbarIcons") }?.getJSONObject("toolbarIcons")
            val toolbarIcons = icons?.keys()?.asSequence()?.associate { key ->
                ToolbarIcon.valueOf(key) to icons.getString(key).also {
                    require(isImageId(it)) { "工具栏图标标识无效" }
                }
            }.orEmpty()
            val symbols = theme?.optJSONObject("symbols")
            val symbolColors = SymbolColor.entries.filter { symbols?.has(it.name) == true }
                .associateWith { symbols!!.getInt(it.name) }
            return KeycapStyles(entries, artwork, cover, stickers, colors, toolbar, toolbarIcons, symbolColors)
        }

        private fun JSONArray.ints(range: IntRange): List<Int> {
            require(length() == 4)
            return (0..3).map { getInt(it).also { value -> require(value in range) } }
        }

        private fun encodeBackground(value: KeycapBackground) = JSONObject()
            .put("fill", value.fill.name).put("color", value.color).put("image", value.image)
            .put("opacity", value.opacity).put("fillBounds", value.fillBounds)
            .put("zoom", value.zoom).put("x", value.x).put("y", value.y)
            .apply {
                if (value.finish != Finish.FLAT) put("finish", value.finish.name)
                if (value.end != 0xffabbfd4.toInt()) put("end", value.end)
                if (value.border != 0) put("border", value.border)
                if (value.edge != -1) put("edge", value.edge)
                if (value.light != 0) put("light", value.light)
                if (value.depth != 0) put("depth", value.depth)
                value.depthAngle?.let { put("depthAngle", it) }
                if (value.patch != 0) put("patch", value.patch)
                if (value.effect != PressEffect.DEFAULT) put("effect", value.effect.name)
            }
            .apply { value.slice?.let { put("slice", JSONArray(it.values())) } }

        private fun background(value: JSONObject): KeycapBackground {
            val fill = KeycapFill.valueOf(value.getString("fill"))
            val image = value.optString("image").takeIf(::isImageId)
            require(fill != KeycapFill.IMAGE || image != null) { "图片键帽缺少素材" }
            val slice = if (value.has("slice")) {
                val edges = value.getJSONArray("slice").ints(0..KeycapImageSlice.SCALE)
                require(image != null) { "键帽图片切片缺少素材" }
                KeycapImageSlice(edges[0], edges[1], edges[2], edges[3])
            } else null
            return KeycapBackground(fill, value.optInt("color", -1), image,
                value.inRange("opacity", 100, 0..100), value.optBoolean("fillBounds", true),
                value.inRange("zoom", 100, 100..400), value.inRange("x", 0, -100..100),
                value.inRange("y", 0, -100..100), slice,
                finish = Finish.valueOf(value.optString("finish", "FLAT")), end = value.optInt("end", 0xffabbfd4.toInt()),
                border = value.inRange("border", 0, 0..10), edge = value.optInt("edge", -1),
                light = value.inRange("light", 0, 0..100), depth = value.inRange("depth", 0, 0..100),
                depthAngle = if (value.has("depthAngle")) value.inRange("depthAngle", -1, 0..360) else null,
                patch = value.inRange("patch", 0, 0..45), effect = PressEffect.valueOf(value.optString("effect", "DEFAULT")))
        }

        private fun JSONObject.inRange(key: String, default: Int, range: IntRange) =
            optInt(key, default).also { require(it in range) }
    }
}
