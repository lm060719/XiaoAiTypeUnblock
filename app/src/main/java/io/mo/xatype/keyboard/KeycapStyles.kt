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
    val nativeOpacity: Int = 100
) {
    val drawingOpacity get() = if (fill == KeycapFill.NATIVE) nativeOpacity else opacity
}

internal enum class KeycapText(val title: String) {
    DEFAULT("跟随键盘"), AUTO("自动对比"), CUSTOM("自定义")
}

internal data class KeycapLabel(val mode: KeycapText = KeycapText.DEFAULT, val color: Int = -1, val outline: Boolean = false)

/** Null properties inherit independently. A native fill is an explicit value. */
internal data class KeycapStyle(
    val shape: KeycapShape? = null,
    val background: KeycapBackground? = null,
    val pressed: KeycapBackground? = null,
    val label: KeycapLabel? = null
) {
    val empty get() = this == KeycapStyle()

    fun inherit(default: KeycapStyle) = KeycapStyle(
        shape ?: default.shape, background ?: default.background,
        pressed ?: default.pressed, label ?: default.label
    )

    fun imageIds() = listOfNotNull(background?.image, pressed?.image).toSet()
}

internal data class KeycapStyles(
    private val styles: Map<String, KeycapStyle> = emptyMap(),
    val artwork: KeyboardArtwork? = null,
    val cover: String? = null
) {
    fun get(id: String): KeycapStyle = styles[id] ?: KeycapStyle()

    /** The candidate sidebar has its own row count, so it uses the unbroken column crop. */
    val t9SidebarBackground: KeycapBackground? by lazy { joinT9SidebarSlices() }

    private fun joinT9SidebarSlices(): KeycapBackground? {
        val backgrounds = KeycapKeys.t9Sidebar.map { key ->
            styles[KeycapKeys.t9SidebarId(key.id)]?.background ?: return null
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
        val defaults = get(if (letter) LETTERS else FUNCTIONS)
        val slotBackground = KeycapKeys.collageSlotVariants[id]?.let { get(it).background }
            ?.takeIf { it.fill == KeycapFill.IMAGE && it.slice != null }
        return get(id).inherit(if (slotBackground == null) defaults else defaults.copy(background = slotBackground))
    }

    fun with(id: String, style: KeycapStyle) =
        copy(styles = if (style.empty) styles - id else styles + (id to style))

    fun editShapes(keys: Map<String, Boolean>, change: (KeycapShape?) -> KeycapShape?): KeycapStyles {
        val updated = styles.toMutableMap()
        for ((id, letter) in keys) {
            val style = get(id).copy(shape = change(resolve(id, letter).shape))
            if (style.empty) updated.remove(id) else updated[id] = style
        }
        return copy(styles = updated)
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
    }

    fun configuredKeys(layout: KeycapLayout): Set<String> =
        styles.keys.filterTo(linkedSetOf()) { it.startsWith("${layout.name}:") }

    fun encode(): String {
        if (styles.isEmpty() && artwork == null && cover == null) return ""
        val root = JSONObject()
        if (artwork != null || cover != null) {
            val theme = JSONObject().put("cover", cover)
            artwork?.let {
                theme.put("backdrop", encodeBackground(it.background)).put("keyOpacity", it.keyOpacity)
                    .put("overlayOpacity", it.overlayOpacity)
            }
            root.put(THEME, theme)
        }
        for ((id, style) in styles) {
            val item = JSONObject()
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
                .put("color", it.color).put("outline", it.outline)) }
            root.put(id, item)
        }
        return root.toString()
    }

    companion object {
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
                        KeycapLabel(KeycapText.valueOf(it.getString("mode")), it.getInt("color"), it.optBoolean("outline"))
                    }
                    val style = KeycapStyle(shape, item.optJSONObject("background")?.let(::background),
                        item.optJSONObject("pressed")?.let(::background), label)
                    if (!style.empty) put(id, style)
                }
            }
            return KeycapStyles(entries, artwork, cover)
        }

        private fun JSONArray.ints(range: IntRange): List<Int> {
            require(length() == 4)
            return (0..3).map { getInt(it).also { value -> require(value in range) } }
        }

        private fun encodeBackground(value: KeycapBackground) = JSONObject()
            .put("fill", value.fill.name).put("color", value.color).put("image", value.image)
            .put("opacity", value.opacity).put("fillBounds", value.fillBounds)
            .put("zoom", value.zoom).put("x", value.x).put("y", value.y)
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
                value.inRange("y", 0, -100..100), slice)
        }

        private fun JSONObject.inRange(key: String, default: Int, range: IntRange) =
            optInt(key, default).also { require(it in range) }
    }
}
