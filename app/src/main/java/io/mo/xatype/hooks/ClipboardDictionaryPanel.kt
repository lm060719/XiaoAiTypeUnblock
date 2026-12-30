package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import io.mo.xatype.keyboard.PersonalDictionary
import io.mo.xatype.config.ConfigManager
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** A local keypad keeps the foreground app's selection and input connection untouched. */
internal class ClipboardDictionaryPanel private constructor(
    private val service: InputMethodService,
    private val host: View,
    private val phrase: String
) : LinearLayout(host.context) {
    private val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val ink = if (dark) Color.WHITE else 0xFF18212B.toInt()
    private val muted = if (dark) 0xFFB5BDC6.toInt() else 0xFF526071.toInt()
    private val tile = if (dark) 0xFF393D44.toInt() else Color.WHITE
    private val accent = 0xFF007A67.toInt()
    private val code = StringBuilder()
    private var saving = false
    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()
    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun label(value: String, size: Int, color: Int = ink) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER
        setSingleLine()
        includeFontPadding = false
    }

    private fun button(value: String, color: Int, fill: Int, size: Int, click: () -> Unit) =
        label(value, size, color).apply {
            background = RippleDrawable(ColorStateList.valueOf(0x334EACAB), shape(fill, 9), null)
            setOnClickListener { if (!saving) click() }
        }

    private val field = label("", 16).apply {
        gravity = Gravity.CENTER_VERTICAL
        hint = "快捷码（1–32 个英文字母）"
        setHintTextColor(muted)
    }
    private val save = button("保存", Color.WHITE, accent, 15, ::submit)
    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        background = shape(tile, 11)
        setPadding(dp(12), 0, dp(12), 0)
        addView(field, FrameLayout.LayoutParams(-2, -1))
    }

    init {
        orientation = VERTICAL
        isClickable = true
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        background = shape(if (dark) 0xFF202329.toInt() else 0xFFEEF1F5.toInt(), 22)
        elevation = dp(6).toFloat()
        setPadding(dp(9), dp(8), dp(9), dp(10))
        val header = LinearLayout(context)
        header.addView(button("取消", muted, Color.TRANSPARENT, 15, ::close), LayoutParams(dp(62), -1))
        header.addView(label("添加到个人字典", 17).apply {
            setTypeface(typeface, Typeface.BOLD)
        }, LayoutParams(0, -1, 1f))
        header.addView(save, LayoutParams(dp(62), -1))
        addView(header, LayoutParams(-1, 0, 1f))
        val preview = HorizontalScrollView(context).apply {
            isFillViewport = true
            setPadding(dp(6), 0, dp(6), 0)
            addView(label(phrase.replace('\n', ' '), 14, muted), FrameLayout.LayoutParams(-2, -1))
        }
        addView(preview, LayoutParams(-1, 0, 0.92f))
        addView(scroll, LayoutParams(-1, 0, 1.06f).apply { bottomMargin = dp(5) })
        for (letters in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")) {
            val row = LinearLayout(context)
            for (letter in letters) {
                row.addView(button(letter.toString(), ink, tile, 18) {
                    if (code.length < PersonalDictionary.MAX_SHORTCUT) {
                        code.append(letter)
                        update()
                    } else message("快捷码最多 32 个字母")
                }, keyParams(1f))
            }
            if (letters.length == 7) {
                row.addView(button("⌫", ink, tile, 20) {
                    if (code.isNotEmpty()) code.deleteCharAt(code.lastIndex)
                    update()
                }.apply {
                    contentDescription = "退格，长按清空"
                    setOnLongClickListener {
                        if (!saving) { code.clear(); update() }
                        true
                    }
                }, keyParams(1.65f))
            }
            addView(row, LayoutParams(-1, 0, 1.25f))
        }
        update()
    }

    private fun keyParams(weight: Float) = LayoutParams(0, -1, weight).apply {
        setMargins(dp(2), dp(3), dp(2), dp(3))
    }

    private fun update() {
        field.text = code.toString()
        scroll.post { scroll.fullScroll(View.FOCUS_RIGHT) }
        save.text = if (saving) "保存中" else "保存"
        save.isEnabled = code.isNotEmpty() && !saving
        save.alpha = if (save.isEnabled) 1f else 0.55f
    }

    private fun message(value: String) = Toast.makeText(service, value, Toast.LENGTH_SHORT).show()

    private fun submit() {
        if (saving || code.isEmpty()) return
        val start = android.os.SystemClock.elapsedRealtime()
        val shortcut = code.toString()
        saving = true
        update()
        thread(name = "ClipboardDictionarySave") {
            val error = try {
                ConfigManager.addDictionaryEntry(service, PersonalDictionary.entry(shortcut, phrase))
                null
            } catch (failure: IllegalArgumentException) {
                failure.message ?: "词条无效"
            } catch (_: Exception) {
                "保存失败，请重试"
            }
            Handler(Looper.getMainLooper()).post {
                if (error == null) {
                    close()
                    android.util.Log.d("XiaoAiTypeUnblock", "Dictionary local save ms=" +
                        (android.os.SystemClock.elapsedRealtime() - start))
                    message("已保存到本机")
                } else {
                    message(error)
                    saving = false
                    update()
                }
            }
        }
    }

    private fun close() {
        (parent as? FrameLayout)?.removeView(this)
        host.visibility = View.VISIBLE
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // The plugin can reuse its popup content after dismissal.
        Handler(Looper.getMainLooper()).post { if (!isAttachedToWindow) close() }
    }

    companion object {
        @SuppressLint("DiscouragedApi")
        fun show(service: InputMethodService, popup: PopupWindow, phrase: String) {
            val root = checkNotNull(popup.contentView)
            val id = root.resources.getIdentifier("inside_view", "id", "com.miui.phrase")
            val host = checkNotNull(root.findViewById<View>(id))
            val parent = host.parent as FrameLayout
            check(popup.isShowing && host.isAttachedToWindow && host.visibility == View.VISIBLE)
            val panel = ClipboardDictionaryPanel(service, host, phrase)
            val inset = panel.dp(6)
            val bounds = FrameLayout.LayoutParams(host.width - inset * 2, host.height - inset * 2)
            bounds.leftMargin = host.left + inset
            bounds.topMargin = host.top + inset
            parent.addView(panel, bounds)
            host.visibility = View.INVISIBLE
        }
    }
}
