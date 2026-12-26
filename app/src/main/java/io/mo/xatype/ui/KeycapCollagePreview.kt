package io.mo.xatype.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import io.mo.xatype.R
import io.mo.xatype.keyboard.KeycapBackground
import io.mo.xatype.keyboard.KeycapCollage
import io.mo.xatype.keyboard.KeycapDrawing
import io.mo.xatype.keyboard.KeycapStyle
import kotlin.math.min
import kotlin.math.roundToInt

internal class KeycapCollagePreview(
    context: Context,
    private val image: Bitmap,
    private val imageId: String,
    private val cells: List<KeycapCollage.Cell>,
    private val surface: Int,
    private val labelColor: Int,
    private val keyStyle: (KeycapCollage.Cell) -> KeycapStyle,
    private val onFrameChange: (KeycapCollage.Framing) -> Unit
) : View(context) {
    private val board = RectF()
    private val keyBounds = RectF()
    private val drawing = KeycapDrawing()
    private val radius = resources.getDimension(R.dimen.radius_sm)
    private val labelSize = resources.getDimension(R.dimen.settings_description_size)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var backgrounds = emptyMap<String, KeycapBackground>()
    private var previousX = 0f
    private var previousY = 0f
    private var panX = 0f
    private var panY = 0f
    private var zoom = 100f
    private val scaling = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(100f, 400f)
            moveFrame()
            return true
        }
    })

    var framing = KeycapCollage.Framing()
        set(value) {
            field = value
            backgrounds = KeycapCollage.backgrounds(cells, imageId, image.width, image.height, value)
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = (width / KeycapCollage.ASPECT_RATIO).roundToInt()
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val width = min(w.toFloat(), h * KeycapCollage.ASPECT_RATIO)
        val height = width / KeycapCollage.ASPECT_RATIO
        board.set((w - width) / 2, (h - height) / 2, (w + width) / 2, (h + height) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(surface)
        if (board.isEmpty) return
        for (cell in cells) {
            val background = backgrounds[cell.id] ?: continue
            val settings = keyStyle(cell).copy(background = background)
            keyBounds.set(board.left + board.width() * cell.left, board.top + board.height() * cell.top,
                board.left + board.width() * cell.right, board.top + board.height() * cell.bottom)
            drawing.geometry(keyBounds, settings.shape, if (cell.sidebar) 0f else radius)
            drawing.fill(canvas, background, image, surface)
            text.textSize = min(labelSize, keyBounds.width() / cell.key.label.length.coerceAtLeast(1) * 1.35f)
            text.alpha = 255
            text.color = settings.mainColor ?: drawing.labelColor(settings, image, surface, surface, labelColor)
            val baseline = keyBounds.centerY() - (text.ascent() + text.descent()) / 2
            canvas.drawText(cell.key.label, keyBounds.centerX(), baseline, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (board.isEmpty) return false
        scaling.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                previousX = event.x
                previousY = event.y
                panX = framing.x.toFloat()
                panY = framing.y.toFloat()
                zoom = framing.zoom.toFloat()
                parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaling.isInProgress && event.pointerCount == 1) {
                    panX = (panX - (event.x - previousX) / board.width() * 200).coerceIn(-100f, 100f)
                    panY = (panY - (event.y - previousY) / board.height() * 200).coerceIn(-100f, 100f)
                    moveFrame()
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
                parent.requestDisallowInterceptTouchEvent(false)
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun performClick() = super.performClick()

    private fun moveFrame() = onFrameChange(framing.copy(zoom = zoom.roundToInt(),
        x = panX.roundToInt(), y = panY.roundToInt()))
}
