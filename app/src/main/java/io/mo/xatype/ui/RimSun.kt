package io.mo.xatype.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.MotionEvent
import androidx.core.view.ViewCompat
import io.mo.xatype.hooks.GlassRim.Point

/** Only the keyboard area takes the gesture. The floating card still moves by its title. */
internal class RimSun(private val view: KeyboardPreviewView, private val save: (Int) -> Unit) {
    private val density = view.resources.displayMetrics.density
    private val margin = 16f * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val glow = RadialGradient(0f, 0f, 23f * density,
        intArrayOf(0xffffee96.toInt(), 0x88ffb300.toInt(), 0x00ffb300),
        floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
    private val actions = mutableListOf<Int>()
    private var pointer = -1
    var dragging: Point? = null
        private set

    private fun current() = dragging ?: Point.decode(view.style.rimPoint) ?: Point.initial(view.style.rimLight)

    fun enable(enabled: Boolean) {
        if (enabled == actions.isNotEmpty()) return
        if (!enabled) {
            cancel()
            actions.forEach { ViewCompat.removeAccessibilityAction(view, it) }
            actions.clear()
            return
        }
        fun action(name: String, dx: Float, dy: Float) {
            actions += ViewCompat.addAccessibilityAction(view, name) { _, _ ->
                val point = current()
                save(Point(point.x + dx, point.y + dy).encode())
                true
            }
        }
        action("光源向左", -0.05f, 0f)
        action("光源向右", 0.05f, 0f)
        action("光源向上", 0f, -0.05f)
        action("光源向下", 0f, 0.05f)
    }

    private fun cancel() {
        pointer = -1
        dragging = null
        view.parent?.requestDisallowInterceptTouchEvent(false)
        view.invalidate()
    }

    fun touch(event: MotionEvent, top: Float): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            pointer = event.getPointerId(0)
            view.parent?.requestDisallowInterceptTouchEvent(true)
        }
        val index = event.findPointerIndex(pointer)
        if (index < 0 || action == MotionEvent.ACTION_CANCEL) {
            cancel()
            return true
        }
        val end = action == MotionEvent.ACTION_UP ||
            (action == MotionEvent.ACTION_POINTER_UP && index == event.actionIndex)
        val point = Point(
            ((event.getX(index) - margin) / (view.width - 2 * margin).coerceAtLeast(1f)).coerceIn(0f, 1f),
            ((event.getY(index) - top - margin) / (view.height - top - 2 * margin).coerceAtLeast(1f)).coerceIn(0f, 1f)
        )
        dragging = point
        view.invalidate()
        if (end) {
            cancel()
            save(point.encode())
            view.performClick()
        }
        return true
    }

    fun draw(canvas: Canvas, top: Float) {
        val point = current()
        val level = canvas.save()
        canvas.translate(margin + point.x * (view.width - 2 * margin),
            top + margin + point.y * (view.height - top - 2 * margin))
        paint.shader = glow
        canvas.drawCircle(0f, 0f, 23f * density, paint)
        paint.shader = null
        canvas.scale(density, density)
        paint.color = 0xffffa000.toInt()
        paint.strokeWidth = 2.4f
        repeat(8) {
            canvas.drawLine(0f, -10.5f, 0f, -13.5f, paint)
            canvas.rotate(45f)
        }
        canvas.drawCircle(0f, 0f, 8.5f, paint)
        paint.color = Color.WHITE
        canvas.drawCircle(0f, 0f, 7.4f, paint)
        paint.color = 0xffffcd36.toInt()
        canvas.drawCircle(0f, 0f, 5.8f, paint)
        canvas.restoreToCount(level)
    }
}
