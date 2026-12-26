package io.mo.xatype.hooks

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.graphics.drawable.toDrawable
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.language.KanaFlick
import io.mo.xatype.util.XposedUtils
import kotlin.math.roundToInt

/** A short-lived gesture on one measured Compose key. Never installs an input-view overlay. */
internal class JapaneseKeyGesture(
    private val module: XposedInterface,
    val view: View,
    private val ime: InputMethodService,
    private val group: String?,
    private val bounds: RectF,
    down: MotionEvent,
    private val send: (Char?) -> Unit
) {
    private val editor = ime.currentInputEditorInfo
    private val connection = ime.currentInputConnection
    private val x = down.rawX
    private val y = down.rawY
    private val density = view.resources.displayMetrics.density
    private var cancelled = false
    private var menuOpened = false
    private val dark = view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private var bubble: PopupWindow? = null
    private var direction = -1
    private val longPress = Runnable {
        if (valid()) {
            menuOpened = runCatching { showMenu(); true }.getOrDefault(false)
            if (menuOpened) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun dp(size: Int) = (density * size).roundToInt()
    private fun valid() = !cancelled && JapaneseLayout.visible && view.isAttachedToWindow &&
        editor === ime.currentInputEditorInfo && connection === ime.currentInputConnection

    fun start() {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (group == null) view.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
        else update(0)
    }

    fun cancel() {
        cancelled = true
        cleanup()
    }

    private fun cleanup() {
        view.removeCallbacks(longPress)
        bubble?.dismiss()
        bubble = null
    }

    fun event(event: MotionEvent) {
        if (event.pointerCount != 1 || event.actionMasked == MotionEvent.ACTION_CANCEL || !valid()) {
            cancel()
            return
        }
        val dx = event.rawX - x
        val dy = event.rawY - y
        if (group != null) update(KanaFlick.direction(dx, dy, dp(14).toFloat()))
        else if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > dp(16)) view.removeCallbacks(longPress)
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            cleanup()
            if (!menuOpened) dispatch(group?.get(direction))
        }
    }

    private fun dispatch(c: Char?) {
        if (valid()) runCatching { send(c) }.onFailure {
            XposedUtils.logError(module, "Japanese key dispatch failed", it)
        }
    }

    private fun text(value: String) = TextView(view.context).apply {
        text = value
        textSize = 16f
        gravity = Gravity.CENTER
        setTextColor(if (dark) Color.WHITE else Color.BLACK)
        includeFontPadding = false
    }

    private fun popup(content: View, width: Int, height: Int, interactive: Boolean): PopupWindow {
        content.background = GradientDrawable().apply {
            setColor(if (dark) 0xf038393e.toInt() else 0xf0ffffff.toInt())
            cornerRadius = dp(12).toFloat()
        }
        val origin = IntArray(2)
        view.rootView.getLocationOnScreen(origin)
        val left = (bounds.centerX().toInt() - origin[0] - width / 2)
            .coerceIn(0, maxOf(0, view.rootView.width - width))
        val top = maxOf(0, bounds.top.toInt() - origin[1] - height - dp(4))
        return PopupWindow(content, width, height, false).apply {
            isTouchable = interactive
            isOutsideTouchable = interactive
            elevation = dp(5).toFloat()
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            showAtLocation(view, Gravity.TOP or Gravity.START, left, top)
            if (interactive) content.postDelayed({ dismiss() }, 5000)
        }
    }

    private fun update(index: Int) {
        val choices = group ?: return
        if (direction == index) return
        direction = index
        runCatching {
            fun shown(i: Int) = if (index == i) "【${choices[i]}】" else choices[i].toString()
            val label = listOf(shown(2), shown(1) + shown(0) + shown(3), shown(4)).joinToString("\n")
            val existing = bubble?.contentView as? TextView
            if (existing == null) bubble = popup(text(label), dp(110), dp(84), false)
            else existing.text = label
        }
    }

    private fun showMenu() {
        val row = LinearLayout(view.context)
        lateinit var window: PopupWindow
        fun item(title: String, action: () -> Unit) {
            val button = text(title).apply {
                setOnClickListener {
                    window.dismiss()
                    if (valid()) action()
                }
            }
            row.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        item("🌐 中文") { KeyboardSelectionHook.returnToPinyin(module, ime) }
        item(if (JapaneseLayout.flick()) "ローマ字" else "かな") {
            JapaneseLayout.choose(!JapaneseLayout.flick())
            KeyboardSelectionHook.refreshEngine(module, ime, "PINYIN")
        }
        item("缩短") { dispatch(KanaFlick.SHORTEN) }
        item("延长") { dispatch(KanaFlick.EXTEND) }
        window = popup(row, minOf(view.width, dp(300)), dp(50), true)
    }
}
