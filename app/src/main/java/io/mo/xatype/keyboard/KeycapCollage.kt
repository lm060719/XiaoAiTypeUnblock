package io.mo.xatype.keyboard

/** The keyboard grid and the source crop both use coordinates in 0..1. */
internal object KeycapCollage {
    const val ASPECT_RATIO = 1.48f
    private const val HORIZONTAL_HALF_GAP = .045f
    private const val VERTICAL_HALF_GAP = .06f

    data class Cell(val id: String, val key: PositionKey, val left: Float, val top: Float,
                    val right: Float, val bottom: Float)

    data class Framing(val fullImage: Boolean = true, val zoom: Int = 100, val x: Int = 0, val y: Int = 0)

    fun cells(layout: KeycapLayout, rows: List<List<PositionKey?>>): List<Cell> {
        val widths = rows.map { row -> row.sumOf { (it?.weight ?: 1f).toDouble() }.toFloat() }
        val width = widths.maxOrNull() ?: return emptyList()
        if (width <= 0f) return emptyList()
        val identifiers = mutableSetOf<String>()
        return buildList {
            rows.forEachIndexed { rowIndex, row ->
                var x = (width - widths[rowIndex]) / 2
                for (key in row) {
                    val start = x
                    x += key?.weight ?: 1f
                    if (key == null) continue
                    val id = KeycapKeys.id(layout, key.id, "") ?: continue
                    if (identifiers.add(id)) add(Cell(id, key,
                        (start + HORIZONTAL_HALF_GAP) / width, (rowIndex + VERTICAL_HALF_GAP) / rows.size,
                        (x - HORIZONTAL_HALF_GAP) / width, (rowIndex + 1 - VERTICAL_HALF_GAP) / rows.size))
                }
            }
        }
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
