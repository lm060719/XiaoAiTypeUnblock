package io.mo.xatype.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import org.json.JSONObject
import kotlin.math.min

internal data class KeySticker(
    val image: String, val x: Int = 50, val y: Int = 50, val size: Int = 35,
    val angle: Int = 0, val opacity: Int = 100, val flipX: Boolean = false, val flipY: Boolean = false
) {
    init {
        require(KeycapStyles.isImageId(image))
        require(x in 0..100 && y in 0..100 && size in 5..150 && angle in -180..180 && opacity in 0..100)
    }

    fun json() = JSONObject().put("image", image).put("x", x).put("y", y).put("size", size)
        .put("angle", angle).put("opacity", opacity).put("flipX", flipX).put("flipY", flipY)

    companion object {
        const val LIMIT = 8
        fun parse(j: JSONObject) = KeySticker(j.getString("image"), j.getInt("x"), j.getInt("y"),
            j.getInt("size"), j.getInt("angle"), j.getInt("opacity"), j.optBoolean("flipX"), j.optBoolean("flipY"))
    }
}

internal class StickerDrawing {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val target = RectF()

    fun draw(canvas: Canvas, bounds: RectF, layers: List<KeySticker>, image: (String) -> Bitmap?) {
        if (bounds.isEmpty) return
        for (layer in layers) {
            val bitmap = image(layer.image) ?: continue
            val scale = min(bounds.width() / bitmap.width, bounds.height() / bitmap.height) * layer.size / 200f
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            target.set(-w, -h, w, h)
            val save = canvas.save()
            try {
                canvas.clipRect(bounds)
                canvas.translate(bounds.left + bounds.width() * layer.x / 100, bounds.top + bounds.height() * layer.y / 100)
                canvas.rotate(layer.angle.toFloat())
                canvas.scale(if (layer.flipX) -1f else 1f, if (layer.flipY) -1f else 1f)
                paint.alpha = layer.opacity * 255 / 100
                canvas.drawBitmap(bitmap, null, target, paint)
            } finally { canvas.restoreToCount(save) }
        }
    }
}
