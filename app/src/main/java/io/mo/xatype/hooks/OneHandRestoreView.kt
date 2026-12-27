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
    selectSide: (Int) -> Unit
) : FrameLayout(host.context), ViewTreeObserver.OnGlobalLayoutListener {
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

    private val exchange = Path().apply {
        moveTo(-8f, -4f)
        lineTo(8f, -4f)
        lineTo(4f, -8f)
        moveTo(8f, 4f)
        lineTo(-8f, 4f)
        lineTo(-4f, 8f)
    }

    private class IconButton(host: View, val icon: Path, val paint: Paint) : View(host.context) {
        override fun onDraw(canvas: Canvas) {
            val scale = minOf(resources.displayMetrics.density, width / 22f, height / 24f)
            canvas.translate(width / 2f, height / 2f)
            canvas.scale(scale, scale)
            canvas.drawPath(icon, paint)
        }
    }

    private val restore = IconButton(host, chevron, paint)
    private val swap = IconButton(host, exchange, paint)

    init {
        restore.contentDescription = "恢复全宽键盘"
        restore.setOnClickListener { selectSide(OneHandPolicy.OFF) }
        swap.setOnClickListener {
            selectSide(if (pointsRight) OneHandPolicy.RIGHT else OneHandPolicy.LEFT)
        }
        val size = (48 * resources.displayMetrics.density).roundToInt()
        restore.isFocusable = true
        swap.isFocusable = true
        addView(restore, LayoutParams(LayoutParams.MATCH_PARENT, size, Gravity.TOP))
        addView(swap, LayoutParams(LayoutParams.MATCH_PARENT, size, Gravity.BOTTOM))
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
        restore.scaleX = if (pointsRight) 1f else -1f
        swap.contentDescription = if (pointsRight) "切换到右手模式" else "切换到左手模式"
        val gravity = Gravity.BOTTOM or if (pointsRight) Gravity.RIGHT else Gravity.LEFT
        val params = layoutParams as? FrameLayout.LayoutParams
        if (params == null || params.gravity != gravity || params.width != size ||
            params.height != px(104) || params.leftMargin != edge) {
            val next = FrameLayout.LayoutParams(size, px(104), gravity).apply {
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
        if (tintColor == tint) return
        tintColor = tint
        paint.color = tint
        paint.alpha = 155
        val ripple = ColorStateList.valueOf((tint and 0xffffff) or 0x24000000)
        for (button in listOf(restore, swap)) {
            val mask = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = px(12).toFloat()
            }
            button.background = RippleDrawable(ripple, null, mask)
            button.invalidate()
        }
    }
}
