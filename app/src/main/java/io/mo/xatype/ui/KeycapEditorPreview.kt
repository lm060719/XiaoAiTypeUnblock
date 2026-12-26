package io.mo.xatype.ui

import io.mo.xatype.keyboard.drawKeyLegend
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import io.mo.xatype.R
import io.mo.xatype.keyboard.KeycapDrawing
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapKeys
import io.mo.xatype.keyboard.KeycapStyle
import io.mo.xatype.keyboard.PositionKey
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal open class KeycapEditorPreview(context: Context, private val images: KeycapImages.Cache) : View(context) {
    var editCorners = false
    var editImage = false
    var changeCorner: (Int, Int) -> Unit = { _, _ -> }
    var changeCrop: (Int, Int, Int) -> Unit = { _, _, _ -> }
    var finishGesture: () -> Unit = {}
    var style = KeycapStyle()
        set(value) { field = value; invalidate() }
    var sample = ""
    var sidebar = false
    var sidebarKeys: List<PositionKey> = KeycapKeys.t9Sidebar
    var surface = Color.WHITE
    var nativeFill = Color.WHITE
    var nativeText = Color.BLACK
    var showPressed = false
    var aspect = 1f

    protected val drawing = KeycapDrawing()
    protected open val previewWidth get() = resources.getDimension(R.dimen.keycap_edit_preview_width)
    private val bounds = RectF()
    private val editableBounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val grip = resources.getDimension(R.dimen.keycap_edit_handle_radius)
    private val gap = resources.getDimension(R.dimen.space_lg)
    private var corner = -1
    private var previousX = 0f
    private var previousY = 0f
    private var imageX = 0f
    private var imageY = 0f
    private var zoom = 100f
    private val scaling = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(100f, 400f)
            applyCrop()
            return true
        }
    })

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val maxWidth = min(width.toFloat(), previewWidth) - gap * 2
        val maxHeight = height - gap * 2
        val h = min(maxHeight, maxWidth / aspect)
        val w = h * aspect
        bounds.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        if (bounds.isEmpty) return
        val background = if (showPressed) style.pressed ?: style.background else style.background
        val bitmap = images.get(background?.image)
        canvas.drawColor(surface)
        drawing.geometry(bounds, style.shape, if (sidebar) 0f else resources.getDimension(R.dimen.radius_sm))
        drawing.fill(canvas, background, bitmap, nativeFill)
        val effective = style.copy(background = background)
        val baseColor = drawing.labelColor(effective, bitmap, nativeFill, surface, nativeText)
        val textColor = effective.mainColor ?: baseColor
        if (sidebar) drawing.sidebarLabels(canvas, bounds, style.label, textColor, sidebarKeys)
        else if (!drawKeyLegend(canvas, bounds, style.label, sample, baseColor, images.get(style.label?.icon), textColor)) {
            paint.textSize = resources.getDimension(R.dimen.settings_chord_preview_size)
            paint.color = textColor
            val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2
            if (style.label?.outline == true) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = grip / 2
                paint.color = if (io.mo.xatype.hooks.KeyboardContrast.isDark(textColor)) Color.WHITE else Color.BLACK
                canvas.drawText(sample, bounds.centerX(), baseline, paint)
                paint.style = Paint.Style.FILL
                paint.color = textColor
            }
            canvas.drawText(sample, bounds.centerX(), baseline, paint)
        }

        if (editCorners) {
            drawing.outline.computeBounds(editableBounds, true)
            val tint = context.getColor(R.color.primary)
            val corners = style.shape?.corners?.values() ?: return
            for (index in corners.indices) {
                val (x, y) = handle(index, corners[index])
                paint.color = context.getColor(R.color.on_primary)
                canvas.drawCircle(x, y, grip + 1f, paint)
                paint.color = tint
                canvas.drawCircle(x, y, grip, paint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editCorners && !editImage) return super.onTouchEvent(event)
        if (editImage) scaling.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (editCorners) {
                    val values = style.shape?.corners?.values() ?: return false
                    corner = values.indices.minBy { index ->
                        val (x, y) = handle(index, values[index])
                        abs(x - event.x) + abs(y - event.y)
                    }
                }
                val background = if (showPressed) style.pressed ?: style.background else style.background
                imageX = background?.x?.toFloat() ?: 0f
                imageY = background?.y?.toFloat() ?: 0f
                zoom = background?.zoom?.toFloat() ?: 100f
                previousX = event.x
                previousY = event.y
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (editCorners && corner >= 0 && editableBounds.width() > 0f) {
                    val left = corner == 0 || corner == 3
                    val distance = if (left) event.x - editableBounds.left else editableBounds.right - event.x
                    val max = min(editableBounds.width(), editableBounds.height()) / 2
                    changeCorner(corner, (distance / max * 100).roundToInt().coerceIn(0, 100))
                }
                if (editImage && !scaling.isInProgress && event.pointerCount == 1 && !bounds.isEmpty) {
                    imageX = (imageX + (event.x - previousX) * 200 / bounds.width()).coerceIn(-100f, 100f)
                    imageY = (imageY + (event.y - previousY) * 200 / bounds.height()).coerceIn(-100f, 100f)
                    applyCrop()
                }
                previousX = event.x
                previousY = event.y
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = if (event.actionIndex == 0) 1 else 0
                previousX = event.getX(remaining)
                previousY = event.getY(remaining)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                corner = -1
                parent.requestDisallowInterceptTouchEvent(false)
                finishGesture()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun performClick() = super.performClick()

    private fun applyCrop() = changeCrop(imageX.roundToInt(), imageY.roundToInt(), zoom.roundToInt())

    private fun handle(index: Int, value: Int): Pair<Float, Float> {
        val left = index == 0 || index == 3
        val top = index < 2
        val radius = min(editableBounds.width(), editableBounds.height()) * value / 200f
        val x = if (left) editableBounds.left + radius else editableBounds.right - radius
        val y = if (top) editableBounds.top else editableBounds.bottom
        return x to y
    }
}
