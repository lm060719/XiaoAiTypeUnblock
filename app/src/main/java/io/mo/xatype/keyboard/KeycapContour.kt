package io.mo.xatype.keyboard

/** Coordinates are thousandths of the visible key after applying the four insets. */
internal data class ContourPoint(val x: Int, val y: Int, val smooth: Boolean = false)

internal data class KeycapContour(val points: List<ContourPoint>) {
    fun move(index: Int, x: Int, y: Int): KeycapContour? = edit {
        this[index] = this[index].copy(x = x.coerceIn(0, SCALE), y = y.coerceIn(0, SCALE))
    }

    fun insertAfter(index: Int): KeycapContour? = edit {
        val a = this[index]
        val b = this[(index + 1) % size]
        add(index + 1, ContourPoint((a.x + b.x) / 2, (a.y + b.y) / 2))
    }

    fun remove(index: Int): KeycapContour? = edit { removeAt(index) }

    fun toggleSmooth(index: Int) = KeycapContour(points.toMutableList().apply {
        this[index] = this[index].copy(smooth = !this[index].smooth)
    })

    private inline fun edit(change: MutableList<ContourPoint>.() -> Unit): KeycapContour? =
        points.toMutableList().apply(change).takeIf { valid(it) }?.let(::KeycapContour)

    fun coordinates() = points.flatMap { listOf(it.x, it.y, if (it.smooth) 1 else 0) }.toIntArray()

    companion object {
        const val SCALE = 1000
        const val MAX_POINTS = 16
        val rectangle = KeycapContour(listOf(ContourPoint(0, 0), ContourPoint(SCALE, 0),
            ContourPoint(SCALE, SCALE), ContourPoint(0, SCALE)))

        fun fromCoordinates(values: IntArray): KeycapContour {
            require(values.size in 9..MAX_POINTS * 3 && values.size % 3 == 0)
            val points = List(values.size / 3) { i ->
                val flag = values[i * 3 + 2]
                require(flag in 0..1)
                ContourPoint(values[i * 3], values[i * 3 + 1], flag == 1)
            }
            require(valid(points)) { "键帽轮廓无效" }
            return KeycapContour(points)
        }

        // Keep clockwise order in screen coordinates. Concave shapes are allowed.
        private fun valid(points: List<ContourPoint>): Boolean {
            val n = points.size
            if (n !in 3..MAX_POINTS || points.any { it.x !in 0..SCALE || it.y !in 0..SCALE }) return false
            var area = 0
            for (i in points.indices) {
                val a = points[i]
                val b = points[(i + 1) % n]
                val dx = a.x - b.x
                val dy = a.y - b.y
                if (dx * dx + dy * dy < 25 * 25) return false
                area += a.x * b.y - a.y * b.x
                for (j in i + 2 until n) {
                    if (i == 0 && j == n - 1) continue
                    val c = points[j]
                    val d = points[(j + 1) % n]
                    if (maxOf(a.x, b.x) < minOf(c.x, d.x) || maxOf(c.x, d.x) < minOf(a.x, b.x) ||
                        maxOf(a.y, b.y) < minOf(c.y, d.y) || maxOf(c.y, d.y) < minOf(a.y, b.y)) continue
                    if (side(a, b, c) * side(a, b, d) <= 0 && side(c, d, a) * side(c, d, b) <= 0) return false
                }
            }
            return area > 0
        }

        private fun side(a: ContourPoint, b: ContourPoint, p: ContourPoint) =
            ((b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)).compareTo(0)
    }
}
