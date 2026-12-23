package io.mo.xatype.keyboard

/** The keyboard grid and the source crop both use coordinates in 0..1. */
internal object KeycapCollage {
    const val ASPECT_RATIO = 1.48f

    // Atlas cells can be square even when the artwork was designed for a 10 × 4 keyboard.
    fun portraitAspect(code: Int): Float =
        (KeyboardPositions.QWERTY.keys[code]?.weight ?: 1f) * ASPECT_RATIO * 4 / 10
    private const val HORIZONTAL_HALF_GAP = .045f
    private const val FULL_WIDTH_HALF_GAP = .0065f
    private const val VERTICAL_HALF_GAP = .06f

    data class Cell(val id: String, val key: PositionKey, val left: Float, val top: Float,
                    val right: Float, val bottom: Float, val sidebar: Boolean = false)

    data class Framing(val fullImage: Boolean = true, val zoom: Int = 100, val x: Int = 0, val y: Int = 0)

    fun cells(layout: KeycapLayout, rows: List<List<PositionKey?>>,
              sidebarKeys: List<PositionKey> = KeycapKeys.sidebar(layout)): List<Cell> {
        val widths = rows.map { KeycapKeys.rowWidth(layout, it) }
        val width = widths.maxOrNull() ?: return emptyList()
        if (width <= 0f) return emptyList()
        val gap = if (layout.fullWidthRows) FULL_WIDTH_HALF_GAP else HORIZONTAL_HALF_GAP / width
        val identifiers = mutableSetOf<String>()
        val grid = buildList {
            rows.forEachIndexed { rowIndex, row ->
                val rowWidth = widths[rowIndex]
                val scale = if (layout.fullWidthRows) rowWidth else width
                var x = (scale - rowWidth) / 2
                for (key in row) {
                    val start = x
                    x += KeycapKeys.slotWeight(layout, key)
                    if (key == null) continue
                    val id = KeycapKeys.id(layout, key.id, "") ?: continue
                    if (identifiers.add(id)) add(Cell(id, key,
                        start / scale + gap, (rowIndex + VERTICAL_HALF_GAP) / rows.size,
                        x / scale - gap, (rowIndex + 1 - VERTICAL_HALF_GAP) / rows.size))
                }
            }
        }
        if (sidebarKeys.isEmpty() || rows.size != 4 || rows.first().isEmpty() || rows.first().first() != null) return grid
        // Stacked symbols share the space beside the top three rows.
        val left = gap
        val right = KeycapKeys.slotWeight(layout, rows.first().first()) / widths.first() - gap
        val top = VERTICAL_HALF_GAP / rows.size
        val bottom = (3 - VERTICAL_HALF_GAP) / rows.size
        val height = (bottom - top) / sidebarKeys.size
        val sidebar = sidebarKeys.mapIndexed { index, key ->
            val id = KeycapKeys.sidebarId(layout, key.id) ?: "${layout.name}:sidebar:$index"
            Cell(id, key, left, top + index * height,
                right, top + (index + 1) * height, sidebar = true)
        }
        return sidebar + grid
    }

    fun backgrounds(cells: List<Cell>, id: String, bitmapWidth: Int, bitmapHeight: Int,
                    framing: Framing): Map<String, KeycapBackground> {
        val aspect = bitmapWidth.toFloat() / bitmapHeight
        val zoom = framing.zoom / 100f
        val w = if (framing.fullImage) 1f / zoom else (ASPECT_RATIO / aspect).coerceAtMost(1f) / zoom
        val h = if (framing.fullImage) 1f / zoom else (aspect / ASPECT_RATIO).coerceAtMost(1f) / zoom
        val left = (1 - w) * (framing.x + 100) / 200
        val top = (1 - h) * (framing.y + 100) / 200
        return cells.associate { cell ->
            val slice = KeycapImageSlice.fromFractions(left + w * cell.left, top + h * cell.top,
                left + w * cell.right, top + h * cell.bottom)
            cell.id to KeycapBackground(KeycapFill.IMAGE, image = id, slice = slice)
        }
    }
}
