package io.mo.xatype.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import kotlin.math.abs

/** Horizontal tab swipes, leaving edge-back and interactive horizontal controls alone. */
internal class TabSwipeLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    var pages: (() -> List<View>)? = null
    var selectedIndex: (() -> Int)? = null
    var onSelect: ((Int) -> Unit)? = null
    var onProgress: ((Float?) -> Unit)? = null
    private var offset = 0f
    private var origin = 0
    private var settlingTarget = 0
    private var velocity: VelocityTracker? = null
    private val spring = SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING) { movePages(it) }

    private fun movePages(value: Float) {
        offset = value
        if (width > 0) onProgress?.invoke((origin - value / width).coerceIn(0f, ((pages?.invoke()?.size ?: 1) - 1).toFloat()))
        pages?.invoke()?.forEachIndexed { index, page ->
            if (index == origin || index == origin - 1 || index == origin + 1) {
                page.translationX = (index - origin) * width.toFloat() + value
            }
        }
    }

    private fun finish(target: Int) {
        spring.stop()
        pages?.invoke()?.forEach { it.translationX = 0f }
        onSelect?.invoke(target)
        onProgress?.invoke(null)
        offset = 0f
    }

    private fun preparePages() {
        val all = pages?.invoke() ?: return
        origin = selectedIndex?.invoke() ?: return
        all.forEachIndexed { index, page ->
            page.animate().cancel()
            page.alpha = 1f
            if (abs(index - origin) <= 1) page.visibility = View.VISIBLE
        }
        movePages(0f)
    }
    var canSwipe: (() -> Boolean)? = null
    private var downX = 0f
    private var downY = 0f
    private var eligible = false
    private var dragging = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (spring.isRunning) finish(settlingTarget)
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                downX = event.x
                downY = event.y
                dragging = false
                val edge = 24 * resources.displayMetrics.density
                eligible = pages != null && onSelect != null && canSwipe?.invoke() != false && downX > edge && downX < width - edge &&
                    !hasHorizontalControl(this, downX, downY)
            }
            MotionEvent.ACTION_MOVE -> if (eligible) {
                val dx = event.x - downX
                val dy = event.y - downY
                if (abs(dy) > slop && abs(dy) >= abs(dx)) eligible = false
                if (abs(dx) > slop * 2 && abs(dx) > abs(dy) * 1.5f) {
                    preparePages()
                    dragging = true
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> eligible = false
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        velocity?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val count = pages?.invoke()?.size ?: 0
                val dx = event.x - downX
                val bounded = if ((origin == 0 && dx > 0) || (origin == count - 1 && dx < 0)) dx * 0.2f else dx
                movePages(bounded.coerceIn(-width.toFloat(), width.toFloat()))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                velocity?.computeCurrentVelocity(1000)
                val speed = velocity?.xVelocity ?: 0f
                val count = pages?.invoke()?.size ?: 0
                val predicted = offset + speed * 0.15f
                val direction = if (event.actionMasked != MotionEvent.ACTION_UP) 0 else when {
                    predicted < -width * 0.3f && origin < count - 1 -> 1
                    predicted > width * 0.3f && origin > 0 -> -1
                    else -> 0
                }
                settlingTarget = origin + direction
                spring.onEnd = { finish(settlingTarget) }
                spring.start(offset, -direction * width.toFloat(), speed)
                velocity?.recycle()
                velocity = null
                dragging = false
                eligible = false
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        spring.stop()
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }

    private fun hasHorizontalControl(group: ViewGroup, x: Float, y: Float): Boolean {
        for (i in group.childCount - 1 downTo 0) {
            val child = group.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val cx = x + group.scrollX - child.left - child.translationX
            val cy = y + group.scrollY - child.top - child.translationY
            if (cx < 0 || cy < 0 || cx >= child.width || cy >= child.height) continue
            if (child is SeekBar || child is EditText || child is FloatingPreviewCard ||
                child.canScrollHorizontally(-1) || child.canScrollHorizontally(1)) return true
            if (child is ViewGroup && hasHorizontalControl(child, cx, cy)) return true
        }
        return false
    }
}
