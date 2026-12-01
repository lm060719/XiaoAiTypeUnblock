package io.mo.xatype.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import io.mo.xatype.R
import kotlin.math.abs
import kotlin.math.roundToInt

/** A sibling of the scrollable pages so the glass samples only what's behind it. */
internal class GlassTabBar(
    context: Context,
    private val onSelect: (Int) -> Unit
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()
    private val lens = RectF()
    private val lensClip = Path()
    private val tint = context.getColor(R.color.miui_glass_tint)
    private val highlight = context.getColor(R.color.miui_glass_lens)
    private val rim = context.getColor(R.color.miui_glass_rim)
    private val canvasColor = context.getColor(R.color.miui_canvas)
    private val activeColor = context.getColor(R.color.miui_accent)
    private val normalColor = context.getColor(R.color.text_primary)
    private var page: View? = null
    private val glassLocation = IntArray(2)
    private val pageLocation = IntArray(2)
    private var dirty = true
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener { refreshGlass() }
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        if (page?.isDirty == true && isShown) refreshGlass()
        true
    }

    private var blur: HardwareBlur? = null
    private var sample: Bitmap? = null
    private var sampleCanvas: Canvas? = null
    private var selected = 0
    private var center = 0f
    private var stretch = 0f
    private val motion = SpringAnimator(410f, 0.8f) {
        stretch = (abs(it - center) / dp(12f)).coerceAtMost(1f)
        center = it
        invalidate()
    }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var dragging = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val inset = dp(3f).roundToInt()
        setPadding(inset, inset, inset, inset)
        elevation = dp(6f)
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, width, height, height * .5f)
            }
        }
        clipToOutline = true
    }

    fun addTab(label: String, icon: Int) {
        val index = childCount
        val item = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(52f).roundToInt()
            isFocusable = true
            contentDescription = label
            setOnClickListener {
                if (selected != index) SettingsKit.tickHaptic(it)
                onSelect(index)
            }
        }
        item.addView(ImageView(context).apply {
            setImageResource(icon)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(dp(22f).roundToInt(), dp(22f).roundToInt()))
        item.addView(TextView(context).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        addView(item, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    }

    fun select(index: Int, source: View, animate: Boolean) {
        page = source
        selected = index
        for (i in 0 until childCount) {
            val item = getChildAt(i) as LinearLayout
            item.isSelected = i == index
            val color = if (item.isSelected) activeColor else normalColor
            (item.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(color)
            (item.getChildAt(1) as TextView).setTextColor(color)
        }
        settle(animate)
        refreshGlass()
    }

    private fun settle(animate: Boolean) {
        val item = getChildAt(selected) ?: return
        if (item.width == 0) return
        val target = item.left + item.width * .5f
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            motion.start(center, target)
        } else {
            motion.stop()
            center = target
            stretch = 0f
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val width = minOf(available, maxOf(dp(48f) * childCount, available * .82f).roundToInt(), dp(440f).roundToInt())
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed || center == 0f) {
            settle(false)
            refreshGlass()
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > touchSlop) {
                motion.stop()
                dragging = true
                return true
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        val half = getChildAt(selected).width * .5f
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val x = event.x.coerceIn(paddingLeft + half, width - paddingRight - half)
                stretch = (abs(x - center) / dp(12f)).coerceAtMost(1f)
                center = x
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                dragging = false
                val index = (0 until childCount).minBy { abs(getChildAt(it).let { v -> v.left + v.width * .5f } - event.x) }
                getChildAt(index).performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                settle(true)
            }
        }
        return true
    }

    private fun refreshGlass() {
        dirty = true
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnScrollChangedListener(scrollListener)
        viewTreeObserver.addOnPreDrawListener(preDraw)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnScrollChangedListener(scrollListener)
        viewTreeObserver.removeOnPreDrawListener(preDraw)
        motion.stop()
        if (Build.VERSION.SDK_INT >= 31) blur?.release()
        blur = null
        sampleCanvas = null
        sample = null
        dirty = true
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val source = page ?: return
        val hardware = Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated
        if (dirty) {
            getLocationInWindow(glassLocation)
            source.getLocationInWindow(pageLocation)
            val dx = pageLocation[0] - glassLocation[0] - source.scrollX
            val dy = pageLocation[1] - glassLocation[1] - source.scrollY
            if (hardware && Build.VERSION.SDK_INT >= 31) {
                val renderer = blur ?: HardwareBlur(dp(5f)).also { blur = it }
                renderer.record(source, dx, dy, width, height, canvasColor)
            } else {
                // Bilinear enlargement of a low-resolution strip softens the backdrop on Android 8–11.
                val w = (width / dp(4f)).roundToInt().coerceAtLeast(1)
                val h = (height / dp(4f)).roundToInt().coerceAtLeast(1)
                if (sample?.width != w || sample?.height != h) {
                    sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    sampleCanvas = Canvas(requireNotNull(sample))
                }
                sampleCanvas?.apply {
                    drawColor(canvasColor)
                    save()
                    scale(w.toFloat() / width, h.toFloat() / height)
                    translate(dx.toFloat(), dy.toFloat())
                    source.draw(this)
                    restore()
                }
            }
            dirty = false
        }
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        fun backdrop() {
            if (hardware && Build.VERSION.SDK_INT >= 31) blur?.draw(canvas)
            else sample?.let {
                paint.color = Color.WHITE
                canvas.drawBitmap(it, null, bounds, paint)
            }
        }
        backdrop()
        canvas.drawColor(tint)
        val half = getChildAt(selected).width * (.5f + .065f * stretch)
        val inset = dp(3f) + dp(2f) * stretch
        lens.set(center - half, inset, center + half, height - inset)
        val radius = lens.height() * .5f
        lensClip.rewind()
        lensClip.addRoundRect(lens, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(lensClip)
        canvas.scale(1.12f, 1.12f, center, height * .5f)
        backdrop()
        canvas.drawColor(tint)
        canvas.restore()
        paint.color = highlight
        canvas.drawRoundRect(lens, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = rim
        bounds.inset(paint.strokeWidth / 2, paint.strokeWidth / 2)
        canvas.drawRoundRect(bounds, height * .5f, height * .5f, paint)
        paint.style = Paint.Style.FILL
    }

    @RequiresApi(31)
    private class HardwareBlur(radius: Float) {
        private val node = RenderNode("Navigation backdrop").apply {
            setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }

        fun record(view: View, dx: Int, dy: Int, width: Int, height: Int, background: Int) {
            node.setPosition(0, 0, width, height)
            val canvas = node.beginRecording()
            try {
                canvas.drawColor(background)
                canvas.translate(dx.toFloat(), dy.toFloat())
                view.draw(canvas)
            } finally {
                node.endRecording()
            }
        }

        fun draw(canvas: Canvas) = canvas.drawRenderNode(node)
        fun release() = node.discardDisplayList()
    }
}
