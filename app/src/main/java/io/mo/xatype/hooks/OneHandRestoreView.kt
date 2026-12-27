package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.view.ViewTreeObserver
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import io.mo.xatype.config.ConfigManager
import kotlin.math.roundToInt

/** Keep the entire touch target inside the unused strip, even at 90% width. */
internal class OneHandRestoreView(
    val host: View,
    private val service: InputMethodService,
    restore: () -> Unit
) : View(host.context), ViewTreeObserver.OnGlobalLayoutListener {
    private var tintColor: Int? = null
    private var pointsRight = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.6f
    }
    private val chevron = Path().apply {
        moveTo(-4f, -8f)
        lineTo(4f, 0f)
        lineTo(-4f, 8f)
    }

    init {
        contentDescription = "恢复全宽键盘"
        isFocusable = true
        setOnClickListener { restore() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(this)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnGlobalLayoutListener(this)
        super.onDetachedFromWindow()
    }

    override fun onGlobalLayout() {
        // The IME root can cover the app above the visible keyboard.
        if (host.height <= 0 || height <= 0) return
        val contentTop = KeyboardStyleHook.resolveKeyboardContentTop(service, host)
        val keyboardHeight = TextEditBounds.height(
            host.height, contentTop, host.rootView.height, (320 * resources.displayMetrics.density).roundToInt()
        )
        translationY = host.y + host.height - keyboardHeight / 2f - top - height / 2f
    }

    fun place(area: FrameLayout, geometry: OneHandPolicy.Geometry) {
        val density = resources.displayMetrics.density
        fun px(dp: Int) = (dp * density).roundToInt()
        val gap = px(geometry.leftMargin + geometry.rightMargin)
        val size = minOf(px(48), gap)
        val edge = (gap - size) / 2
        pointsRight = geometry.leftMargin + geometry.offset == 0
        val gravity = Gravity.BOTTOM or if (pointsRight) Gravity.RIGHT else Gravity.LEFT
        val params = layoutParams as? FrameLayout.LayoutParams
        if (params == null || params.gravity != gravity || params.width != size ||
            params.height != px(48) || params.leftMargin != edge) {
            val next = FrameLayout.LayoutParams(size, px(48), gravity).apply {
                leftMargin = edge
                rightMargin = edge
            }
            if (parent == null) area.addView(this, next) else layoutParams = next
        }

        onGlobalLayout()
        val custom = ConfigManager.getTextColor().takeIf { it.isNotBlank() }
            ?.let { runCatching { Color.parseColor(it) }.getOrNull() }
        val dark = ConfigManager.appDarkOverride() ?: ReadabilityScrim.surfaceDark(context)
        val tint = custom ?: if (dark) Color.WHITE else Color.BLACK
        invalidate()
        if (tintColor == tint) return
        tintColor = tint
        paint.color = tint
        paint.alpha = 155
        val mask = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = px(12).toFloat()
        }
        background = RippleDrawable(ColorStateList.valueOf((tint and 0xffffff) or 0x24000000), null, mask)
    }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(resources.displayMetrics.density, width / 16f, height / 24f)
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(if (pointsRight) scale else -scale, scale)
        canvas.drawPath(chevron, paint)
    }
}
