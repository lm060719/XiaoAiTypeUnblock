package io.mo.xatype.hooks

import io.mo.xatype.keyboard.KeySticker
import io.mo.xatype.keyboard.StickerDrawing
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardArtwork
import io.mo.xatype.keyboard.KeyboardArtworkColors
import io.mo.xatype.keyboard.KeyboardArtworkDrawing
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.util.HookLifetime

internal object KeyboardThemeRuntime {
    @Volatile private var decoded = "" to KeycapStyles()

    fun styles(): KeycapStyles {
        val raw = ConfigManager.getKeycapStyles()
        val cached = decoded
        if (raw == cached.first) return cached.second
        return KeycapStyles.decode(raw).also { decoded = raw to it }
    }

    fun artwork(): KeyboardArtwork? = if (ConfigManager.isStyleEnabled()) styles().artwork else null

    fun colors() = KeyboardArtworkColors.forDark(ConfigManager.isDarkAppearance())

    val headerDp: Int get() = if (ConfigManager.isToolbarHeightEnabled()) ConfigManager.getToolbarHeight()
        else ConfigManager.TOOLBAR_HEIGHT_DEFAULT

    fun owns(view: View) = view.background is Background

    private val decode by lazy { HookLifetime.worker("xatype-keyboard-artwork") }
    private var cache: KeycapImages.Cache? = null

    @Synchronized
    fun assets(context: Context): KeycapImages.Cache = cache ?: KeycapImages.Cache(context.applicationContext, remote = true)
        .also { cache = it }

    fun apply(view: View, artwork: KeyboardArtwork, dark: Boolean) {
        val previous = view.background as? Background
        if (previous?.artwork == artwork && previous.dark == dark && previous.header == headerDp) return
        val density = view.resources.displayMetrics.density
        val next = Background(artwork, dark, headerDp, density)
        view.background = next
        if (previous != null && previous.artwork.background.image == artwork.background.image && previous.bitmap != null) {
            next.bitmap = previous.bitmap
            return
        }
        val images = assets(view.context)
        val main = Handler(Looper.getMainLooper())
        decode {
            val bitmap = images.get(artwork.background.image)
            if (bitmap != null) main.post {
                if (!HookLifetime.retired) {
                    next.bitmap = bitmap
                    next.invalidateSelf()
                }
            }
        }
    }

    private val overlays = java.util.WeakHashMap<View, java.lang.ref.WeakReference<Stickers>>()

    fun updateStickers(view: View, layers: List<KeySticker>) {
        val previous = overlays[view]?.get()
        if (previous != null && previous.layers == layers && previous.root === view.rootView) return
        previous?.remove()
        if (layers.isEmpty() || !view.isAttachedToWindow) return
        val next = Stickers(view, view.rootView, layers)
        overlays[view] = java.lang.ref.WeakReference(next)
        view.addOnAttachStateChangeListener(next)
        view.addOnLayoutChangeListener(next)
        next.position()
        next.root.overlay.add(next)
        val images = assets(view.context)
        val main = Handler(Looper.getMainLooper())
        decode {
            val data = layers.map { it.image }.distinct().associateWith { images.get(it) }
            main.post {
                if (!HookLifetime.retired && overlays[view]?.get() === next) {
                    next.images = data
                    next.invalidateSelf()
                }
            }
        }
    }

    // A Drawable on the IME window does not participate in touch dispatch.
    private class Stickers(val view: View, val root: View, val layers: List<KeySticker>) :
        Drawable(), View.OnAttachStateChangeListener, View.OnLayoutChangeListener {
        private val area = RectF()
        private val drawing = StickerDrawing()
        var images = emptyMap<String, Bitmap?>()
        fun position() {
            val point = IntArray(2)
            view.getLocationInWindow(point)
            setBounds(point[0], point[1], point[0] + view.width, point[1] + view.height)
        }

        override fun draw(canvas: Canvas) {
            if (HookLifetime.retired || !view.isShown || !ConfigManager.isStyleEnabled()) return
            area.set(bounds)
            drawing.draw(canvas, area, layers, images::get)
        }

        fun remove() {
            overlays.remove(view)
            root.overlay.remove(this)
            view.removeOnAttachStateChangeListener(this)
            view.removeOnLayoutChangeListener(this)
        }

        override fun onViewDetachedFromWindow(v: View) = remove()
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) = position()
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class Background(val artwork: KeyboardArtwork, val dark: Boolean, val header: Int,
                             private val density: Float) : Drawable() {
        var bitmap: Bitmap? = null
        private val drawing = KeyboardArtworkDrawing()
        private val area = RectF()
        private val colors = KeyboardArtworkColors.forDark(dark)

        override fun draw(canvas: Canvas) {
            area.set(bounds)
            drawing.draw(canvas, area, artwork, bitmap, colors, header * density,
                KeyboardArtworkDrawing.FOOTER_DP * density, KeyboardArtworkDrawing.FADE_DP * density)
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: ColorFilter?) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.OPAQUE
    }
}
