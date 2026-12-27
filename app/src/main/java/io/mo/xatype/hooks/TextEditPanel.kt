package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.mo.xatype.ui.SpringAnimator
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-keyboard text editing overlay panel:
 * - Header: "文字编辑" title + return arrow
 * - Left white card: 4-way cursor D-pad + center "开始选择" toggle + bottom row (|←, 全选, →|)
 * - Right column: Backspace (hold-to-repeat), 复制, 剪切, 粘贴
 */
internal class TextEditPanel(
    private val host: View,
    private val parent: FrameLayout,
    private val connectionProvider: () -> InputConnection?,
    private val keyPressFeedback: () -> Unit,
    private val contentTop: () -> Int?
) {
    private val context = host.context
    private val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val palette = if (dark) darkPalette else lightPalette
    private val controller = TextEditController()
    private val handler = Handler(Looper.getMainLooper())

    private val pane = LinearLayout(context)
    private lateinit var selectButton: TextView
    private lateinit var copyButton: TextView
    private lateinit var cutButton: TextView
    private lateinit var pasteButton: TextView

    private val refreshSelectionTask = Runnable { refreshActionStates() }
    private var activeRepeat: RepeatRunner? = null
    private var closing = false

    private val dismissal = SpringAnimator(
        SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING, precision = 0.005f
    ) { progress ->
        pane.alpha = 1f - progress
        pane.translationY = host.translationY + dp(DISMISS_TRAVEL) * progress
    }.apply { onEnd = ::close }

    private val onHostLayout = View.OnLayoutChangeListener {
            _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) alignPane()
    }

    private val onHostDetach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) {
            handler.post { close() }
        }
    }

    var onClose: (() -> Unit)? = null

    init {
        pane.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) accessibilityPaneTitle = "文字编辑"
            setBackgroundColor(palette.background)
        }

        // 1. Header bar: "文字编辑" on left, return arrow on right
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(8), dp(4))
            addView(TextView(context).apply {
                text = "文字编辑"
                textSize = 15.5f
                setTextColor(palette.headerText)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(iconButton(IconKind.RETURN, palette.headerIcon, "返回键盘") {
                keyPressFeedback()
                dismissAnimated()
            }, LinearLayout.LayoutParams(dp(44), dp(40)))
        }
        pane.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))

        // 2. Main content row: left D-pad card + right action column
        val mainRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(2), dp(5), dp(5))
        }

        val leftCard = buildLeftCard()
        val rightColumn = buildRightColumn()

        mainRow.addView(leftCard, LinearLayout.LayoutParams(0, MATCH_PARENT, 5.4f).apply {
            marginEnd = dp(5)
        })
        mainRow.addView(rightColumn, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        pane.addView(mainRow, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    }

    private fun buildLeftCard(): View {
        val cardRadius = dp(10).toFloat()
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(palette.cardSurface)
                cornerRadius = cardRadius
            }
            clipToOutline = true
        }

        // Upper D-pad area (3 rows: Up / [Left, 开始选择, Right] / Down)
        val dpad = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        val upButton = repeatingIconButton(IconKind.ARROW_UP, palette.dpadIcon, "向上移动光标", DPAD_REPEAT_MS) {
            withConnection { controller.move(it, TextEditController.Direction.UP) }
        }
        val downButton = repeatingIconButton(IconKind.ARROW_DOWN, palette.dpadIcon, "向下移动光标", DPAD_REPEAT_MS) {
            withConnection { controller.move(it, TextEditController.Direction.DOWN) }
        }
        val leftButton = repeatingIconButton(IconKind.ARROW_LEFT, palette.dpadIcon, "向左移动光标", DPAD_REPEAT_MS) {
            withConnection { controller.move(it, TextEditController.Direction.LEFT) }
        }
        val rightButton = repeatingIconButton(IconKind.ARROW_RIGHT, palette.dpadIcon, "向右移动光标", DPAD_REPEAT_MS) {
            withConnection { controller.move(it, TextEditController.Direction.RIGHT) }
        }

        selectButton = TextView(context).apply {
            text = "开始选择"
            textSize = 15.5f
            gravity = Gravity.CENTER
            contentDescription = "开始选择"
            setOnClickListener {
                keyPressFeedback()
                controller.toggleSelection()
                updateSelectButtonUi()
                scheduleRefresh()
            }
        }
        updateSelectButtonUi()

        val middleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(leftButton, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(selectButton, LinearLayout.LayoutParams(0, dp(48), 1.35f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
            addView(rightButton, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }

        dpad.addView(upButton, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        dpad.addView(middleRow, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.2f))
        dpad.addView(downButton, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        card.addView(dpad, LinearLayout.LayoutParams(MATCH_PARENT, 0, 3.25f))

        // Horizontal hairline divider
        card.addView(dividerView(), LinearLayout.LayoutParams(MATCH_PARENT, 1))

        // Bottom 3-column bar: |←  |  全选  |  →|
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(IconKind.LINE_START, palette.dpadIcon, "移至行首") {
                keyPressFeedback()
                withConnection { controller.moveLineBoundary(it, end = false) }
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(dividerView(), LinearLayout.LayoutParams(1, MATCH_PARENT))
            addView(TextView(context).apply {
                text = "全选"
                textSize = 15.5f
                gravity = Gravity.CENTER
                setTextColor(palette.primaryText)
                background = rippleBackground(0, 0f)
                setOnClickListener {
                    keyPressFeedback()
                    withConnection { controller.selectAll(it) }
                    updateSelectButtonUi()
                }
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(dividerView(), LinearLayout.LayoutParams(1, MATCH_PARENT))
            addView(iconButton(IconKind.LINE_END, palette.dpadIcon, "移至行尾") {
                keyPressFeedback()
                withConnection { controller.moveLineBoundary(it, end = true) }
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        card.addView(bottomRow, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        return card
    }

    private fun buildRightColumn(): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val gap = dp(5)
        val radius = dp(10).toFloat()

        val backspace = repeatingIconButton(
            IconKind.BACKSPACE, palette.activeActionText, "退格删除", BACKSPACE_REPEAT_MS,
            fillColor = palette.actionButtonBg, cornerRadius = radius
        ) {
            withConnection { controller.backspace(it) }
            updateSelectButtonUi()
        }

        copyButton = actionColumnButton("复制", radius) {
            keyPressFeedback()
            withConnection { controller.copy(it) }
            updateSelectButtonUi()
        }
        cutButton = actionColumnButton("剪切", radius) {
            keyPressFeedback()
            withConnection { controller.cut(it) }
            updateSelectButtonUi()
        }
        pasteButton = actionColumnButton("粘贴", radius) {
            keyPressFeedback()
            withConnection { controller.paste(it) }
            updateSelectButtonUi()
        }

        val buttons = listOf<View>(backspace, copyButton, cutButton, pasteButton)
        buttons.forEachIndexed { index, button ->
            column.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
                if (index > 0) topMargin = gap
            })
        }
        return column
    }

    private fun actionColumnButton(label: String, radius: Float, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 15.5f
            gravity = Gravity.CENTER
            setTextColor(palette.activeActionText)
            background = rippleBackground(palette.actionButtonBg, radius)
            setOnClickListener { onClick() }
        }

    private fun updateSelectButtonUi() {
        val active = controller.selecting
        selectButton.text = if (active) "结束选择" else "开始选择"
        selectButton.contentDescription = selectButton.text
        selectButton.setTextColor(if (active) palette.selectActiveText else palette.primaryText)
        val fill = if (active) palette.selectActiveBg else palette.cardSurface
        val stroke = if (active) 0 else palette.selectBorder
        selectButton.background = rippleBackground(fill, dp(8).toFloat(), stroke)
    }

    private fun refreshActionStates() {
        updateSelection(controller.hasSelection(connectionProvider()))
    }

    fun updateSelection(hasSelection: Boolean) {
        handler.removeCallbacks(refreshSelectionTask)
        copyButton.isEnabled = hasSelection
        copyButton.setTextColor(if (hasSelection) palette.activeActionText else palette.disabledActionText)
        cutButton.isEnabled = hasSelection
        cutButton.setTextColor(if (hasSelection) palette.activeActionText else palette.disabledActionText)
        pasteButton.setTextColor(palette.activeActionText)
    }

    private fun withConnection(action: (InputConnection) -> Unit) {
        val conn = connectionProvider() ?: return
        runCatching { action(conn) }
        scheduleRefresh()
    }

    private fun scheduleRefresh() {
        handler.removeCallbacks(refreshSelectionTask)
        handler.postDelayed(refreshSelectionTask, SELECTION_REFRESH_DELAY_MS)
    }

    fun show() {
        closing = false
        controller.reset()
        updateSelectButtonUi()
        check(host.width > 0 && host.height > 0)
        alignPane()
        if (pane.parent !== parent) parent.addView(pane)
        host.visibility = View.INVISIBLE
        host.addOnLayoutChangeListener(onHostLayout)
        host.addOnAttachStateChangeListener(onHostDetach)
        refreshActionStates()
        scheduleRefresh()
    }

    private fun dismissAnimated() {
        if (closing) return
        closing = true
        stopRepeat()
        host.visibility = View.VISIBLE
        dismissal.start(0f, 1f)
    }

    fun close() {
        stopRepeat()
        handler.removeCallbacks(refreshSelectionTask)
        dismissal.stop()
        if (pane.parent === parent) {
            host.removeOnLayoutChangeListener(onHostLayout)
            host.removeOnAttachStateChangeListener(onHostDetach)
            parent.removeView(pane)
            host.visibility = View.VISIBLE
        }
        controller.reset()
        onClose?.invoke()
    }

    private fun alignPane() {
        // Xiaomi's root extends above the keyboard into the application.
        val height = TextEditBounds.height(host.height, contentTop(), host.rootView.height, dp(320))
        if (height <= 0 || host.width <= 0) return
        val offset = host.height - height
        pane.layoutParams = FrameLayout.LayoutParams(host.width, height, Gravity.LEFT or Gravity.BOTTOM).apply {
            leftMargin = host.left - parent.paddingLeft
            bottomMargin = parent.height - parent.paddingBottom - host.bottom
        }
        pane.layoutDirection = host.layoutDirection
        pane.pivotX = host.pivotX
        pane.pivotY = host.pivotY - offset
        pane.scaleX = host.scaleX
        pane.scaleY = host.scaleY
        pane.translationX = host.translationX
        pane.translationY = host.translationY
    }

    private fun stopRepeat() {
        activeRepeat?.stop()
        activeRepeat = null
    }

    private fun dividerView() = View(context).apply { setBackgroundColor(palette.divider) }

    private fun iconButton(
        kind: IconKind,
        tint: Int,
        description: String,
        onClick: () -> Unit
    ): View = IconView(context, kind, tint).apply {
        contentDescription = description
        background = rippleBackground(0, dp(8).toFloat())
        setOnClickListener { onClick() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun repeatingIconButton(
        kind: IconKind,
        tint: Int,
        description: String,
        intervalMs: Long,
        fillColor: Int = 0,
        cornerRadius: Float = dp(8).toFloat(),
        onTrigger: () -> Unit
    ): View = IconView(context, kind, tint).apply {
        contentDescription = description
        background = rippleBackground(fillColor, cornerRadius)
        setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    stopRepeat()
                    keyPressFeedback()
                    onTrigger()
                    val interval = if (kind == IconKind.BACKSPACE) DeleteSpeedHook.interval(intervalMs) else intervalMs
                    activeRepeat = RepeatRunner(interval) {
                        keyPressFeedback()
                        onTrigger()
                    }.also { it.start() }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    stopRepeat()
                    true
                }
                else -> false
            }
        }
    }

    private inner class RepeatRunner(
        private val intervalMs: Long,
        private val tick: () -> Unit
    ) : Runnable {
        private var running = false

        fun start() {
            running = true
            handler.postDelayed(this, REPEAT_INITIAL_DELAY_MS)
        }

        fun stop() {
            running = false
            handler.removeCallbacks(this)
        }

        override fun run() {
            if (!running) return
            tick()
            handler.postDelayed(this, intervalMs)
        }
    }

    private fun rippleBackground(fillColor: Int, radius: Float, strokeColor: Int = 0): RippleDrawable {
        val content = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radius
            if (strokeColor != 0) setStroke(dp(1), strokeColor)
        }
        val mask = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = radius
        }
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), content, mask)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private enum class IconKind {
        RETURN, ARROW_UP, ARROW_DOWN, ARROW_LEFT, ARROW_RIGHT,
        LINE_START, LINE_END, BACKSPACE
    }

    /** Crisp custom vector icons matching the Xiaomi/MIUI text-editing aesthetic. */
    private class IconView(
        context: Context,
        private val kind: IconKind,
        tint: Int
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val size = min(width, height).coerceAtMost((24f * resources.displayMetrics.density).roundToInt())
                .toFloat().coerceAtLeast(1f)
            val save = canvas.save()
            try {
                canvas.translate(cx - size / 2f, cy - size / 2f)
                canvas.scale(size / 24f, size / 24f)
                paint.strokeWidth = 1.8f
                when (kind) {
                    IconKind.RETURN -> drawReturn(canvas)
                    IconKind.ARROW_UP -> drawHollowArrow(canvas, -90f)
                    IconKind.ARROW_DOWN -> drawHollowArrow(canvas, 90f)
                    IconKind.ARROW_LEFT -> drawHollowArrow(canvas, 180f)
                    IconKind.ARROW_RIGHT -> drawHollowArrow(canvas, 0f)
                    IconKind.LINE_START -> drawLineBoundaryArrow(canvas, end = false)
                    IconKind.LINE_END -> drawLineBoundaryArrow(canvas, end = true)
                    IconKind.BACKSPACE -> drawBackspace(canvas)
                }
            } finally {
                canvas.restoreToCount(save)
            }
        }

        private fun drawReturn(canvas: Canvas) {
            val path = Path().apply {
                moveTo(9f, 6f)
                lineTo(4f, 10.5f)
                lineTo(9f, 15f)
            }
            canvas.drawPath(path, paint)
            val stem = Path().apply {
                moveTo(4.5f, 10.5f)
                lineTo(15.5f, 10.5f)
                quadTo(20f, 10.5f, 20f, 15f)
                lineTo(20f, 18f)
            }
            canvas.drawPath(stem, paint)
        }

        private fun drawHollowArrow(canvas: Canvas, degrees: Float) {
            canvas.rotate(degrees, 12f, 12f)
            val path = Path().apply {
                moveTo(4.5f, 9f)
                lineTo(12f, 9f)
                lineTo(12f, 5f)
                lineTo(19.5f, 12f)
                lineTo(12f, 19f)
                lineTo(12f, 15f)
                lineTo(4.5f, 15f)
                close()
            }
            canvas.drawPath(path, paint)
        }

        private fun drawLineBoundaryArrow(canvas: Canvas, end: Boolean) {
            if (!end) {
                canvas.translate(24f, 0f)
                canvas.scale(-1f, 1f)
            }
            val arrow = Path().apply {
                moveTo(3f, 9.2f)
                lineTo(9.8f, 9.2f)
                lineTo(9.8f, 5.5f)
                lineTo(16.8f, 12f)
                lineTo(9.8f, 18.5f)
                lineTo(9.8f, 14.8f)
                lineTo(3f, 14.8f)
                close()
            }
            canvas.drawPath(arrow, paint)
            canvas.drawLine(20.5f, 6f, 20.5f, 18f, paint)
        }

        private fun drawBackspace(canvas: Canvas) {
            val outline = Path().apply {
                moveTo(8.5f, 5.5f)
                lineTo(20.5f, 5.5f)
                quadTo(22f, 5.5f, 22f, 7f)
                lineTo(22f, 17f)
                quadTo(22f, 18.5f, 20.5f, 18.5f)
                lineTo(8.5f, 18.5f)
                lineTo(2.5f, 12f)
                close()
            }
            canvas.drawPath(outline, paint)
            canvas.drawLine(11.5f, 9.5f, 16.5f, 14.5f, paint)
            canvas.drawLine(16.5f, 9.5f, 11.5f, 14.5f, paint)
        }

    }

    private data class Palette(
        val background: Int,
        val cardSurface: Int,
        val headerText: Int,
        val headerIcon: Int,
        val primaryText: Int,
        val dpadIcon: Int,
        val selectBorder: Int,
        val selectActiveBg: Int,
        val selectActiveText: Int,
        val divider: Int,
        val actionButtonBg: Int,
        val activeActionText: Int,
        val disabledActionText: Int,
        val ripple: Int
    )

    companion object {
        private const val REPEAT_INITIAL_DELAY_MS = 350L
        private const val DPAD_REPEAT_MS = 65L
        private const val BACKSPACE_REPEAT_MS = 55L
        private const val SELECTION_REFRESH_DELAY_MS = 60L
        private const val DISMISS_TRAVEL = 16

        private val lightPalette = Palette(
            background = 0xFFE6E7E9.toInt(),
            cardSurface = 0xFFFFFFFF.toInt(),
            headerText = 0xFF555555.toInt(),
            headerIcon = 0xFF555555.toInt(),
            primaryText = 0xFF222222.toInt(),
            dpadIcon = 0xFF555555.toInt(),
            selectBorder = 0xFFE0E0E0.toInt(),
            selectActiveBg = 0xFF1E88E5.toInt(),
            selectActiveText = 0xFFFFFFFF.toInt(),
            divider = 0xFFEAEAEA.toInt(),
            actionButtonBg = 0xFFCFD0D2.toInt(),
            activeActionText = 0xFF1C1C1E.toInt(),
            disabledActionText = 0xFF9A9CA0.toInt(),
            ripple = 0x20000000
        )

        private val darkPalette = Palette(
            background = 0xFF1B1B1D.toInt(),
            cardSurface = 0xFF2C2C2E.toInt(),
            headerText = 0xFFD1D1D6.toInt(),
            headerIcon = 0xFFD1D1D6.toInt(),
            primaryText = 0xFFF2F2F7.toInt(),
            dpadIcon = 0xFFD1D1D6.toInt(),
            selectBorder = 0xFF48484A.toInt(),
            selectActiveBg = 0xFF2979FF.toInt(),
            selectActiveText = 0xFFFFFFFF.toInt(),
            divider = 0xFF3A3A3C.toInt(),
            actionButtonBg = 0xFF3A3A3C.toInt(),
            activeActionText = 0xFFF2F2F7.toInt(),
            disabledActionText = 0xFF787880.toInt(),
            ripple = 0x28FFFFFF
        )
    }
}
