package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.createBitmap
import io.mo.xatype.keyboard.LanguageCycle
import io.mo.xatype.ui.SpringAnimator

/** GlassNavigation's sliding pill, drawn with framework views inside the IME window. */
@SuppressLint("ViewConstructor") // Created only for a live IME gesture, never inflated from XML.
internal class LanguageGlassMenu(
    anchor: View,
    cycle: LanguageCycle,
    private val dark: Boolean,
    private val inset: Int,
    private val itemHeight: Int
) : FrameLayout(anchor.context) {
    private val density = resources.displayMetrics.density
    private val radius = itemHeight / 2f + inset
    private val backdrop = ImageView(context)
    private val pill = View(context)
    private val spring = SpringAnimator(1000f, 1f) { pill.translationY = it }
    private val labels: List<TextView>

    private fun tint() = GradientDrawable().apply {
        cornerRadius = radius
        setColor(if (dark) 0xff191a1e.toInt() else 0xfff6f7fa.toInt())
        alpha = 170
    }

    init {
        background = tint()
        clipToOutline = true
        foreground = GradientDrawable().apply {
            cornerRadius = radius
            setStroke((density * .7f).toInt().coerceAtLeast(1), if (dark) 0x36ffffff else 0x70ffffff)
        }
        backdrop.scaleType = ImageView.ScaleType.FIT_XY
        addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        pill.background = GradientDrawable().apply {
            cornerRadius = itemHeight / 2f
            setColor(if (dark) 0x20ffffff else 0x18000000)
        }
        addView(pill, itemParams())
        labels = cycle.options.mapIndexed { index, option ->
            TextView(context).apply {
                text = option.label
                gravity = Gravity.CENTER
                isSingleLine = true
                setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                addView(this, itemParams().apply { topMargin += index * itemHeight })
            }
        }
        select(cycle.current, false)
    }

    private fun itemParams() = LayoutParams(LayoutParams.MATCH_PARENT, itemHeight).apply {
        setMargins(inset, inset, inset, 0)
    }

    fun select(index: Int, animate: Boolean = true) {
        val target = (itemHeight * index).toFloat()
        if (animate) spring.start(pill.translationY, target) else pill.translationY = target
        labels.forEachIndexed { i, label ->
            label.setTextColor(if (dark) Color.WHITE else 0xff111216.toInt())
            label.paint.isFakeBoldText = i == index
            label.invalidate()
        }
    }

    // Sample only the covered keyboard rectangle, once per gesture. The separate popup
    // window is never included. Secure windows and older devices keep the stronger tint.
    fun frost(ime: InputMethodService) {
        if (Build.VERSION.SDK_INT < 31 || !isHardwareAccelerated) return
        val window = ime.window?.window ?: return
        val decor = window.decorView
        val origin = IntArray(2)
        val position = IntArray(2)
        decor.getLocationOnScreen(origin)
        getLocationOnScreen(position)
        val area = Rect(0, 0, width, height)
        area.offset(position[0] - origin[0], position[1] - origin[1])
        if (area.isEmpty || !Rect(0, 0, decor.width, decor.height).contains(area)) return
        val sample = createBitmap((width / 4).coerceAtLeast(1), (height / 4).coerceAtLeast(1))
        runCatching {
            PixelCopy.request(window, area, sample, { status ->
                if (status == PixelCopy.SUCCESS && isAttachedToWindow) {
                    val blur = 4f * density
                    backdrop.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
                    backdrop.setImageBitmap(sample)
                    // Once blurred pixels are available, suppress the sharp key legends underneath.
                    background.alpha = 255
                    backdrop.alpha = if (dark) .56f else .62f
                } else sample.recycle()
            }, handler)
        }.onFailure { sample.recycle() }
    }

    override fun onDetachedFromWindow() {
        spring.stop()
        super.onDetachedFromWindow()
    }
}
