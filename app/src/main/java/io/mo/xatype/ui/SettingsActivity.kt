package io.mo.xatype.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs

abstract class SettingsActivity : AppCompatActivity() {
    private lateinit var appearance: SettingsTheme
    private var initialOptions: Map<String, *> = emptyMap<String, Any>()
    private var removeBackAnimation: (() -> Unit)? = null
    private var edge = 0
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    override fun attachBaseContext(newBase: Context) {
        delegate.localNightMode = SettingsTheme(newBase).nightMode
        super.attachBaseContext(newBase)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appearance = SettingsTheme(this)
        initialOptions = appearance.prefs.all
    }

    override fun onPostResume() {
        super.onPostResume()
        if (appearance.active && initialOptions != appearance.prefs.all) {
            recreate()
            return
        }
        if (Build.VERSION.SDK_INT >= 34 && appearance.active && removeBackAnimation == null) {
            // With no intercepting callback Android can preview the previous activity itself.
            if (!appearance[ThemeOption.PREDICT] || this is MainActivity)
                removeBackAnimation = registerBackAnimation(appearance[ThemeOption.PREDICT])
        }
    }

    override fun onPause() {
        removeBackAnimation?.invoke()
        removeBackAnimation = null
        super.onPause()
    }

    private fun resetMotion() {
        window.decorView.translationX = 0f
        window.decorView.scaleX = 1f
        window.decorView.scaleY = 1f
    }

    @RequiresApi(34)
    private fun registerBackAnimation(animate: Boolean): () -> Unit {
        val callback = if (!animate) OnBackInvokedCallback { onBackPressedDispatcher.onBackPressed() }
        else object : OnBackAnimationCallback {
            override fun onBackProgressed(event: BackEvent) {
                val root = window.decorView
                val direction = if (event.swipeEdge == BackEvent.EDGE_LEFT) 1 else -1
                root.translationX = direction * root.width * 0.12f * event.progress
                root.scaleX = 1f - 0.035f * event.progress
                root.scaleY = root.scaleX
            }
            override fun onBackCancelled() = resetMotion()
            override fun onBackInvoked() {
                resetMotion()
                onBackPressedDispatcher.onBackPressed()
            }
        }
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        return {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
            resetMotion()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!appearance[ThemeOption.SWIPE]) return super.dispatchTouchEvent(event)
        val root = window.decorView
        val density = resources.displayMetrics.density
        val distance = (event.x - downX) * edge
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                edge = when {
                    downX < 22 * density -> 1
                    downX > root.width - 22 * density -> -1
                    else -> 0
                }
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> if (edge != 0) {
                val dy = abs(event.y - downY)
                val slop = ViewConfiguration.get(this).scaledTouchSlop
                if (!dragging && dy > slop && dy > distance) edge = 0
                if (!dragging && distance > slop * 2 && distance > dy * 2) {
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    dragging = true
                }
                if (dragging) {
                    root.translationX = edge * distance.coerceIn(0f, root.width * 0.45f) * 0.45f
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> {
                edge = 0
                if (dragging) {
                    dragging = false
                    resetMotion()
                    if (event.actionMasked == MotionEvent.ACTION_UP && distance >= 64 * density)
                        onBackPressedDispatcher.onBackPressed()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
