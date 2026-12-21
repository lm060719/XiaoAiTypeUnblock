package io.mo.xatype.hooks

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Handler
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.mo.xatype.ui.SpringAnimator
import java.util.Locale
import kotlin.math.roundToInt

internal class ClipboardSplitPanel(
    private val host: View,
    private val parent: FrameLayout,
    private val words: List<String>,
    roundBottom: Boolean,
    private val keyPressFeedback: () -> Unit,
    private val commit: (String) -> Boolean
) {
    private val context = host.context
    private val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    private val palette = if (dark) darkPalette else lightPalette
    private val pane = LinearLayout(context)
    private val header = LinearLayout(context)
    private val heading = LinearLayout(context)
    private val pager = LinearLayout(context)
    private var compact = false
    private val scroll = ClipboardWordScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }
    private val selection = ClipboardWordSelection(words)
    private val countBadge = TextView(context).apply {
        textSize = BADGE_SIZE
        setTextColor(palette.badgeText)
        gravity = Gravity.CENTER
        setPadding(dp(BADGE_PAD_H), dp(BADGE_PAD_V), dp(BADGE_PAD_H), dp(BADGE_PAD_V))
        background = roundedRect(palette.badgeBg, dp(BADGE_RADIUS))
        visibility = View.GONE
    }
    private val clearButton = actionTextButton("清空") { clearSelection() }
    private val previewText = TextView(context).apply {
        textSize = PREVIEW_SIZE
        isSingleLine = true
        gravity = Gravity.CENTER_VERTICAL
    }
    private val previewScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        setPadding(dp(PREVIEW_PAD_H), 0, dp(PREVIEW_PAD_H), 0)
        background = roundedRect(palette.previewBg, dp(PREVIEW_RADIUS), palette.previewStroke)
        addView(previewText, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }
    private val confirm = ClipboardConfirmSlider(
        context, palette.sliderTrack, palette.sliderStroke, palette.secondaryText,
        palette.selection, palette.onSelection,
        onSlideStarted = keyPressFeedback, onConfirm = ::submit
    )
    private val flow = ClipboardWordFlow(context, dp(CHIP_GAP_H), dp(CHIP_GAP_V)) { index, chip ->
        toggle(chip, page * PAGE_SIZE + index)
    }
    private val previous = pagerButton("上一页") { showPage(page - 1) }
    private val next = pagerButton("下一页") { showPage(page + 1) }
    private val pageLabel = TextView(context).apply {
        textSize = PAGER_SIZE
        gravity = Gravity.CENTER
        setTextColor(palette.secondaryText)
    }
    private val lastPage = words.lastIndex / PAGE_SIZE
    private var page = 0
    private var submitted = false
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
            // The parent may still be dispatching the detach to its children.
            Handler(context.mainLooper).post { close() }
        }
    }

    private val scrollPreview = Runnable { previewScroll.fullScroll(View.FOCUS_RIGHT) }
    private var previewPending = false
    private val refreshPreview = Runnable {
        previewPending = false
        if (!compact && selection.hasSelection) {
            previewText.text = selection.text()
            previewText.setTextColor(palette.text)
            previewScroll.post(scrollPreview)
        }
    }

    init {
        val corner = dp(PANEL_RADIUS).toFloat()
        val bottom = if (roundBottom) corner else 0f
        pane.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) accessibilityPaneTitle = "剪贴板拆分"
            setPadding(dp(PANEL_INSET_H), dp(PANEL_INSET_TOP), dp(PANEL_INSET_H), dp(PANEL_INSET_BOTTOM))
            background = GradientDrawable().apply {
                setColor(palette.surface)
                cornerRadii = floatArrayOf(corner, corner, corner, corner, bottom, bottom, bottom, bottom)
            }
            clipToOutline = roundBottom
        }

        // 1. Header bar: title + selected count badge on left, clear + circular close on right.
        heading.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = "词组拆分"
                textSize = TITLE_SIZE
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.text)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(countBadge, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(BADGE_GAP)
            })
        }
        pane.addView(header.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(clearButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(HEADER_ACTION_GAP)
            })
            addView(closeButton(), LinearLayout.LayoutParams(dp(CLOSE_SIZE), dp(CLOSE_SIZE)))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(SECTION_GAP)
        })

        // 2. Live selected-text preview strip.
        pane.addView(previewScroll, LinearLayout.LayoutParams(MATCH_PARENT, dp(PREVIEW_HEIGHT)).apply {
            bottomMargin = dp(SECTION_GAP)
        })

        // 3. Compact flowing word chips area.
        scroll.addView(flow, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        pane.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // 4. Optional pagination row for very long clipboard entries.
        if (lastPage > 0) {
            pane.addView(pager.apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(previous)
                addView(pageLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(next)
            }, pagerParams())
        }

        // 5. Ergonomic bottom slide-to-confirm bar.
        pane.addView(confirm, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(SLIDER_TOP_GAP)
        })

        updateSelectionUi()
        showPage(0)
    }

    fun show() {
        alignPane()
        parent.addView(pane)
        host.visibility = View.INVISIBLE
        host.addOnLayoutChangeListener(onHostLayout)
        host.addOnAttachStateChangeListener(onHostDetach)
    }

    private fun alignPane() {
        val bounds = FrameLayout.LayoutParams(host.layoutParams as FrameLayout.LayoutParams)
        if (bounds.width == WRAP_CONTENT) bounds.width = host.width
        if (bounds.height == WRAP_CONTENT) bounds.height = host.height
        val available = host.height.takeIf { it > 0 } ?: bounds.height
        val fixed = dp(PANEL_INSET_TOP) + dp(PANEL_INSET_BOTTOM) + dp(CLOSE_SIZE) +
            2 * dp(SECTION_GAP) + dp(PREVIEW_HEIGHT) + dp(SLIDER_TOP_GAP) + confirm.minimumHeight +
            if (lastPage > 0) dp(PAGER_HEIGHT) + dp(PAGER_TOP_GAP) else 0
        setCompact(available < fixed + dp(CHIP_MIN_HEIGHT * 2 + CHIP_GAP_V))
        pane.layoutParams = bounds
        pane.layoutDirection = host.layoutDirection
        pane.pivotX = host.pivotX
        pane.pivotY = host.pivotY
        pane.scaleX = host.scaleX
        pane.scaleY = host.scaleY
        pane.translationX = host.translationX
        pane.translationY = host.translationY
    }

    private fun pagerParams() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = dp(PAGER_TOP_GAP)
    }

    private fun setCompact(enabled: Boolean) {
        if (compact == enabled) return
        compact = enabled
        previewScroll.visibility = if (enabled) View.GONE else View.VISIBLE
        pane.setPadding(dp(PANEL_INSET_H), if (enabled) 0 else dp(PANEL_INSET_TOP),
            dp(PANEL_INSET_H), if (enabled) 0 else dp(PANEL_INSET_BOTTOM))
        (header.layoutParams as LinearLayout.LayoutParams).bottomMargin = if (enabled) 0 else dp(SECTION_GAP)
        (confirm.layoutParams as LinearLayout.LayoutParams).topMargin = if (enabled) 0 else dp(SLIDER_TOP_GAP)
        if (lastPage > 0) {
            if (enabled) {
                pane.removeView(pager)
                heading.visibility = View.GONE
                header.addView(pager, 0, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            } else {
                header.removeView(pager)
                heading.visibility = View.VISIBLE
                pane.addView(pager, pane.indexOfChild(confirm), pagerParams())
            }
        }
        updateSelectionUi()
    }

    var onClose: (() -> Unit)? = null

    fun close() {
        if (pane.parent !== parent) return
        pane.removeCallbacks(refreshPreview)
        previewScroll.removeCallbacks(scrollPreview)
        dismissal.stop()
        host.removeOnLayoutChangeListener(onHostLayout)
        host.removeOnAttachStateChangeListener(onHostDetach)
        parent.removeView(pane)
        host.visibility = View.VISIBLE
        onClose?.invoke()
    }

    private fun showPage(index: Int) {
        if (submitted) return
        flow.finishDrag()
        page = index
        flow.removeAllViews()
        val start = page * PAGE_SIZE
        for (wordIndex in start until minOf(start + PAGE_SIZE, words.size)) {
            val chip = chipButton(words[wordIndex]) {
                toggle(it, wordIndex)
            }
            chip.isSelected = wordIndex in selection
            chip.setOnLongClickListener { flow.startDrag(it) }
            flow.addView(chip)
        }
        scroll.scrollTo(0, 0)
        previous.isEnabled = page > 0
        next.isEnabled = page < lastPage
        pageLabel.text = String.format(Locale.getDefault(), "%d / %d", page + 1, lastPage + 1)
    }

    private fun toggle(chip: View, index: Int) {
        if (submitted) return
        chip.isSelected = selection.toggle(index)
        updateSelectionUi()
        keyPressFeedback()
    }

    private fun clearSelection() {
        if (submitted || !selection.clear()) return
        for (i in 0 until flow.childCount) {
            flow.getChildAt(i).isSelected = false
        }
        updateSelectionUi()
        keyPressFeedback()
    }

    private fun updateSelectionUi() {
        val count = selection.count
        val hasSelection = count > 0
        confirm.setSelectionAvailable(hasSelection)
        clearButton.isEnabled = hasSelection
        clearButton.alpha = if (hasSelection) 1f else 0.4f
        previewScroll.removeCallbacks(scrollPreview)
        if (hasSelection) {
            countBadge.text = String.format(Locale.getDefault(), "已选 %d 词", count)
            countBadge.visibility = View.VISIBLE
            if (!compact && !previewPending) {
                previewPending = true
                pane.postOnAnimation(refreshPreview)
            }
        } else {
            countBadge.visibility = View.GONE
            previewText.text = "点选或长按拖动选择词块"
            previewText.setTextColor(palette.secondaryText)
            previewScroll.scrollTo(0, 0)
        }
    }

    private fun submit() {
        if (submitted || !selection.hasSelection || pane.parent !== parent) return
        submitted = true
        if (!runCatching { commit(selection.text()) }.getOrDefault(false)) {
            Toast.makeText(context, "无法输入到当前输入框", Toast.LENGTH_SHORT).show()
            close()
            return
        }
        confirm.showConfirmed()
        keyPressFeedback()
        host.visibility = View.VISIBLE
        dismissal.start(0f, 1f)
    }

    private fun chipButton(label: String, action: (View) -> Unit): Button =
        Button(context, null, 0).apply {
            text = label
            isAllCaps = false
            textSize = CHIP_TEXT_SIZE
            gravity = Gravity.CENTER
            isFocusable = true
            isHapticFeedbackEnabled = false
            minimumWidth = 0
            minimumHeight = 0
            minWidth = dp(CHIP_MIN_WIDTH)
            minHeight = dp(CHIP_MIN_HEIGHT)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                intArrayOf(palette.onSelection, palette.text)
            ))
            background = chipBackground()
            setPadding(dp(CHIP_PAD_H), dp(CHIP_PAD_V), dp(CHIP_PAD_H), dp(CHIP_PAD_V))
            setOnClickListener {
                if (!submitted) action(it)
            }
        }

    private fun chipBackground(): RippleDrawable {
        val normal = roundedRect(palette.chip, dp(CHIP_RADIUS))
        val selected = roundedRect(palette.selection, dp(CHIP_RADIUS))
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), selected)
            addState(intArrayOf(), normal)
        }
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), states, null)
    }

    private fun actionTextButton(label: String, action: () -> Unit): Button =
        Button(context, null, 0).apply {
            text = label
            isAllCaps = false
            textSize = HEADER_ACTION_SIZE
            gravity = Gravity.CENTER
            isFocusable = true
            isHapticFeedbackEnabled = false
            minimumWidth = 0
            minimumHeight = 0
            minWidth = dp(ACTION_MIN_WIDTH)
            minHeight = dp(CLOSE_SIZE)
            setTextColor(palette.secondaryText)
            background = RippleDrawable(
                ColorStateList.valueOf(palette.ripple), null, roundedRect(0xFF000000.toInt(), dp(CHIP_RADIUS))
            )
            setPadding(dp(ACTION_PAD_H), 0, dp(ACTION_PAD_H), 0)
            setOnClickListener {
                if (!submitted) action()
            }
        }

    private fun closeButton(): Button =
        Button(context, null, 0).apply {
            text = "×"
            contentDescription = "返回"
            isAllCaps = false
            textSize = CLOSE_TEXT_SIZE
            gravity = Gravity.CENTER
            isFocusable = true
            isHapticFeedbackEnabled = false
            minimumWidth = 0
            minimumHeight = 0
            setTextColor(palette.secondaryText)
            setPadding(0, 0, 0, dp(1))
            background = RippleDrawable(
                ColorStateList.valueOf(palette.ripple),
                roundedRect(palette.closeBg, dp(CLOSE_SIZE / 2)),
                null
            )
            setOnClickListener {
                if (!submitted) {
                    keyPressFeedback()
                    close()
                }
            }
        }

    private fun pagerButton(label: String, action: () -> Unit): Button =
        Button(context, null, 0).apply {
            text = label
            isAllCaps = false
            textSize = PAGER_SIZE
            gravity = Gravity.CENTER
            isFocusable = true
            isHapticFeedbackEnabled = false
            minimumWidth = 0
            minimumHeight = 0
            minWidth = dp(PAGER_MIN_WIDTH)
            minHeight = dp(PAGER_HEIGHT)
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(palette.disabledText, palette.secondaryText)
            ))
            background = RippleDrawable(
                ColorStateList.valueOf(palette.ripple), null, roundedRect(0xFF000000.toInt(), dp(CHIP_RADIUS))
            )
            setPadding(dp(ACTION_PAD_H), 0, dp(ACTION_PAD_H), 0)
            setOnClickListener {
                if (!submitted) {
                    keyPressFeedback()
                    action()
                }
            }
        }

    private fun roundedRect(color: Int, radiusPx: Int, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx.toFloat()
        if (strokeColor != 0) setStroke(dp(1), strokeColor)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private data class Palette(
        val surface: Int,
        val previewBg: Int,
        val previewStroke: Int,
        val chip: Int,
        val text: Int,
        val secondaryText: Int,
        val disabledText: Int,
        val badgeBg: Int,
        val badgeText: Int,
        val selection: Int,
        val onSelection: Int,
        val closeBg: Int,
        val sliderTrack: Int,
        val sliderStroke: Int,
        val ripple: Int
    )

    private companion object {
        const val PAGE_SIZE = 80
        const val PANEL_RADIUS = 18
        const val PANEL_INSET_H = 12
        const val PANEL_INSET_TOP = 10
        const val PANEL_INSET_BOTTOM = 8
        const val SECTION_GAP = 7
        const val TITLE_SIZE = 15.5f
        const val BADGE_SIZE = 11.5f
        const val BADGE_GAP = 8
        const val BADGE_PAD_H = 8
        const val BADGE_PAD_V = 2
        const val BADGE_RADIUS = 10
        const val HEADER_ACTION_SIZE = 13f
        const val HEADER_ACTION_GAP = 6
        const val ACTION_MIN_WIDTH = 36
        const val ACTION_PAD_H = 8
        const val CLOSE_SIZE = 28
        const val CLOSE_TEXT_SIZE = 17f
        const val PREVIEW_HEIGHT = 34
        const val PREVIEW_RADIUS = 10
        const val PREVIEW_PAD_H = 11
        const val PREVIEW_SIZE = 13.5f
        const val CHIP_TEXT_SIZE = 13.5f
        const val CHIP_MIN_WIDTH = 28
        const val CHIP_MIN_HEIGHT = 29
        const val CHIP_PAD_H = 8
        const val CHIP_PAD_V = 4
        const val CHIP_RADIUS = 8
        const val CHIP_GAP_H = 5
        const val CHIP_GAP_V = 5
        const val PAGER_SIZE = 12.5f
        const val PAGER_HEIGHT = 28
        const val PAGER_MIN_WIDTH = 48
        const val PAGER_TOP_GAP = 4
        const val SLIDER_TOP_GAP = 6
        const val DISMISS_TRAVEL = 8

        val lightPalette = Palette(
            surface = 0xFFF7F8FA.toInt(),
            previewBg = 0xFFECEFF4.toInt(),
            previewStroke = 0xFFDCE2EC.toInt(),
            chip = 0xFFE8ECF2.toInt(),
            text = 0xFF1A1F2C.toInt(),
            secondaryText = 0xFF6B7280.toInt(),
            disabledText = 0xFFA3AAB5.toInt(),
            badgeBg = 0xFFDBEAFE.toInt(),
            badgeText = 0xFF1D63ED.toInt(),
            selection = 0xFF1677FF.toInt(),
            onSelection = 0xFFFFFFFF.toInt(),
            closeBg = 0xFFE5E9F0.toInt(),
            sliderTrack = 0xFFECEFF4.toInt(),
            sliderStroke = 0xFFD9E0EA.toInt(),
            ripple = 0x1F1A1F2C
        )
        val darkPalette = Palette(
            surface = 0xFF1E222A.toInt(),
            previewBg = 0xFF282D37.toInt(),
            previewStroke = 0xFF394150.toInt(),
            chip = 0xFF323844.toInt(),
            text = 0xFFF1F5F9.toInt(),
            secondaryText = 0xFF94A3B8.toInt(),
            disabledText = 0xFF64748B.toInt(),
            badgeBg = 0xFF1E3A5F.toInt(),
            badgeText = 0xFF60A5FA.toInt(),
            selection = 0xFF1677FF.toInt(),
            onSelection = 0xFFFFFFFF.toInt(),
            closeBg = 0xFF323844.toInt(),
            sliderTrack = 0xFF282D37.toInt(),
            sliderStroke = 0xFF3A4252.toInt(),
            ripple = 0x2DF1F5F9
        )
    }
}
