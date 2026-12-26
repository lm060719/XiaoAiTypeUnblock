package io.mo.xatype.hooks

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.PopupWindow
import androidx.core.view.doOnPreDraw
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.keyboard.LanguageCycle
import io.mo.xatype.util.XposedUtils
import kotlin.math.abs
import kotlin.math.roundToInt

internal class LanguageKeyGesture(
    private val module: XposedInterface,
    val view: View,
    private val ime: InputMethodService,
    private val cycle: LanguageCycle,
    private val bounds: RectF,
    down: MotionEvent
) : View.OnAttachStateChangeListener {
    private val editor = ime.currentInputEditorInfo
    private val connection = ime.currentInputConnection
    private val x = down.rawX
    private val y = down.rawY
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var cancelled = false
    private var popup: PopupWindow? = null
    private var left = 0
    private var top = 0
    private var selected = cycle.current
    private val dark = KeycapStyleHook.languageSurface?.takeIf { Color.alpha(it) > 0 }?.let(KeyboardContrast::isDark)
        ?: (view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    private val inset = dp(4)
    private val tolerance = dp(8)
    private val longPress = Runnable {
        if (valid()) runCatching { show() }.onFailure {
            cancel()
            XposedUtils.logError(module, "Language slider unavailable", it)
        }
    }

    private fun dp(value: Int) = (value * view.resources.displayMetrics.density).roundToInt()
    private fun valid() = !cancelled && view.isAttachedToWindow && ime.isInputViewShown &&
        editor === ime.currentInputEditorInfo && connection === ime.currentInputConnection

    fun start() {
        view.addOnAttachStateChangeListener(this)
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        view.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = cancel()

    fun cancel() {
        cancelled = true
        view.removeOnAttachStateChangeListener(this)
        view.removeCallbacks(longPress)
        popup?.dismiss()
        popup = null
    }

    fun event(event: MotionEvent) {
        if (!valid() || event.pointerCount != 1 || event.actionMasked == MotionEvent.ACTION_CANCEL) return cancel()
        val window = popup
        val moved = maxOf(abs(event.rawX - x), abs(event.rawY - y)) > slop
        if (window == null && moved) return cancel()
        // Keep the last visible selection on lift, even if the final touch sample drifts.
        if (window != null && event.actionMasked == MotionEvent.ACTION_MOVE && moved) {
            val index = cycle.indexAt(event.rawY - top - inset, window.height - 2 * inset, selected, tolerance)
            if (index != selected) {
                selected = index
                (window.contentView as LanguageGlassMenu).select(index)
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            cancel()
            if (window != null && (event.rawY < top - slop || event.rawY > bounds.bottom + slop ||
                    event.rawX < left - tolerance || event.rawX > left + window.width + tolerance)) return
            val target = if (window == null) cycle.next else cycle.options[selected]
            runCatching { KeyboardSelectionHook.switchLanguage(module, ime, cycle, target) }
                .onFailure { XposedUtils.logError(module, "Language selection failed", it) }
        }
    }

    private fun show() {
        val root = view.rootView
        val origin = IntArray(2)
        root.getLocationOnScreen(origin)
        val margin = minOf(dp(12), root.width / 8)
        val width = minOf(root.width - margin * 2, dp(100))
        val bottom = bounds.top.toInt() - dp(8)
        val available = bottom - origin[1] - inset * 3
        val itemHeight = (available / cycle.options.size).coerceIn(dp(32), dp(48))
        val height = itemHeight * cycle.options.size + inset * 2
        left = (bounds.centerX().toInt() - width / 2)
            .coerceIn(origin[0] + margin, origin[0] + root.width - margin - width)
        top = maxOf(origin[1], bottom - height)
        val menu = LanguageGlassMenu(view, cycle, dark, inset, itemHeight)
        val window = PopupWindow(menu, width, height, false).apply {
            isTouchable = false
            elevation = 0f
        }
        popup = window
        window.showAtLocation(view, Gravity.TOP or Gravity.START, left - origin[0], top - origin[1])
        menu.doOnPreDraw {
            if (popup !== window || !menu.isAttachedToWindow) return@doOnPreDraw
            // The window manager may adjust the popup for insets or a floating keyboard.
            val actual = IntArray(2)
            menu.getLocationOnScreen(actual)
            left = actual[0]
            top = actual[1]
            menu.frost(ime)
        }
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
}
