package io.mo.xatype.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ViewConfiguration
import io.mo.xatype.R
import io.mo.xatype.keyboard.ContourPoint
import io.mo.xatype.keyboard.KeycapContour
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapOutline
import io.mo.xatype.keyboard.KeycapShape
import kotlin.math.roundToInt

/** Edits a local copy until the dialog is confirmed. One drag is one undo step. */
internal class KeycapContourEditor @JvmOverloads constructor(context: Context, images: KeycapImages.Cache = KeycapImages.Cache(context)) :
    KeycapEditorPreview(context, images) {
    override val previewWidth get() = width.toFloat()
    val contour get() = checkNotNull(style.shape).contour
    var selected = 0
        private set
    var onChange: () -> Unit = {}
    private data class Snapshot(val contour: KeycapContour, val selected: Int)
    private val history = ArrayDeque<Snapshot>()
    val canUndo get() = history.isNotEmpty()
    private val box = RectF()
    private val radius = resources.getDimension(R.dimen.keycap_edit_handle_radius)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val ink = context.getColor(R.color.primary)
    private val paper = context.getColor(R.color.on_primary)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = radius * .32f }
    private val guide = DashPathEffect(floatArrayOf(radius, radius), 0f)
    private var before: Snapshot? = null
    private var downX = 0f
    private var downY = 0f
    private var anchor = ContourPoint(0, 0)
    private var dragged = false

    fun initialize(source: KeycapEditorPreview, draft: KeycapContour?) {
        sample = source.sample
        aspect = source.aspect
        nativeFill = source.nativeFill
        nativeText = source.nativeText
        surface = source.surface
        val shape = source.style.shape ?: KeycapShape()
        style = source.style.copy(shape = shape.copy(outline = KeycapOutline.FREEFORM, contour = draft ?: shape.contour))
    }

    private fun display(value: KeycapContour, index: Int) {
        selected = index.coerceIn(value.points.indices)
        style = style.copy(shape = checkNotNull(style.shape).copy(contour = value))
        onChange()
    }

    private fun remember(snapshot: Snapshot) {
        if (history.size == 40) history.removeFirst()
        history.addLast(snapshot)
    }

    fun replace(value: KeycapContour) {
        if (value == contour) return
        remember(Snapshot(contour, selected))
        display(value, selected)
    }

    fun undo() {
        history.removeLastOrNull()?.let { display(it.contour, it.selected) }
    }

    private fun x(p: ContourPoint) = box.left + box.width() * p.x / KeycapContour.SCALE
    private fun y(p: ContourPoint) = box.top + box.height() * p.y / KeycapContour.SCALE

    private fun showInsert(a: ContourPoint, b: ContourPoint): Boolean {
        val dx = x(a) - x(b)
        val dy = y(a) - y(b)
        return contour.points.size < KeycapContour.MAX_POINTS && dx * dx + dy * dy >= radius * radius * 36
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawing.copyInsetBounds(box)
        if (box.isEmpty) return
        val points = contour.points
        pen.style = Paint.Style.STROKE
        pen.color = ink
        canvas.drawPath(drawing.outline, pen)
        pen.pathEffect = guide
        pen.alpha = 135
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            canvas.drawLine(x(a), y(a), x(b), y(b), pen)
        }
        pen.pathEffect = null
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            if (!showInsert(a, b)) continue
            val cx = (x(a) + x(b)) / 2
            val cy = (y(a) + y(b)) / 2
            pen.style = Paint.Style.FILL
            pen.color = paper
            canvas.drawCircle(cx, cy, radius * 1.4f, pen)
            pen.color = ink
            canvas.drawLine(cx - radius, cy, cx + radius, cy, pen)
            canvas.drawLine(cx, cy - radius, cx, cy + radius, pen)
        }
        for (i in points.indices) {
            val p = points[i]
            val r = if (i == selected) radius * 1.55f else radius
            pen.style = Paint.Style.FILL
            pen.color = paper
            canvas.drawCircle(x(p), y(p), r + pen.strokeWidth, pen)
            pen.color = ink
            if (i != selected) pen.style = Paint.Style.STROKE
            canvas.drawCircle(x(p), y(p), r, pen)
        }
    }

    private fun begin(event: MotionEvent): Boolean {
        if (box.isEmpty) return false
        val points = contour.points
        downX = event.x
        downY = event.y
        var best = radius * radius * 16
        var index = -1
        var insert = false
        fun hit(i: Int, x: Float, y: Float, midpoint: Boolean) {
            val dx = x - downX
            val dy = y - downY
            val distance = dx * dx + dy * dy
            if (distance < best) {
                best = distance
                index = i
                insert = midpoint
            }
        }
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            hit(i, x(a), y(a), false)
            if (showInsert(a, b)) hit(i, (x(a) + x(b)) / 2, (y(a) + y(b)) / 2, true)
        }
        if (index < 0) return false
        val next = if (insert) contour.insertAfter(index) ?: return false else contour
        before = Snapshot(contour, selected)
        display(next, if (insert) index + 1 else index)
        anchor = next.points[selected]
        dragged = false
        parent.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun performClick() = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) return begin(event)
        val start = before ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragged && dx * dx + dy * dy < touchSlop * touchSlop) return true
                dragged = true
                val x = anchor.x + (dx * KeycapContour.SCALE / box.width()).roundToInt()
                val y = anchor.y + (dy * KeycapContour.SCALE / box.height()).roundToInt()
                contour.move(selected, x, y)?.let { if (it != contour) display(it, selected) }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP -> {
                before = null
                parent.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    if (contour != start.contour) remember(start)
                    onChange()
                    if (!dragged) performClick()
                } else display(start.contour, start.selected)
            }
        }
        return true
    }
}
