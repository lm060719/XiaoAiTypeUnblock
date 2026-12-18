package io.mo.xatype.hooks

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.ToolbarIcon
import io.mo.xatype.util.XposedUtils
import java.util.WeakHashMap

internal object KeyboardToolbarIconHook {
    fun install(module: XposedInterface) {
        val resource = checkNotNull(HostSymbols.method(HostSymbols.TOOLBAR_PAINTER))
        val raster = checkNotNull(HostSymbols.clazz(HostSymbols.TOOLBAR_BITMAP))
        val rows = HostSymbols.methods(HostSymbols.TOOLBAR_ROWS)
        check(rows.isNotEmpty() && resource.returnType.isAssignableFrom(raster))
        val painter = bitmapPainter(module, raster)
        val tint = raster.declaredMethods.single {
            it.returnType == Void.TYPE && it.parameterCount == 1 && !it.parameterTypes[0].isPrimitive &&
                it.parameterTypes[0].declaredFields.any { field -> android.graphics.ColorFilter::class.java.isAssignableFrom(field.type) }
        }
        val active = ThreadLocal<Map<ToolbarIcon, String>>()
        val custom = WeakHashMap<Any, Boolean>()
        val app by lazy { checkNotNull(XposedUtils.currentApplication()) }
        val ids by lazy {
            buildMap {
                for (icon in ToolbarIcon.entries) for (name in icon.resources) {
                    val id = app.resources.getIdentifier(name, "drawable", app.packageName)
                    if (id != 0) put(id, icon)
                }
            }
        }
        val icons = android.util.LruCache<String, Bitmap>(20)
        // Keep the native Compose groups and gesture targets. Skip monochrome tint only
        // for our own bitmap painters so full-colour images retain their alpha and RGB.
        module.hook(tint).intercept { chain ->
            if (custom.containsKey(chain.thisObject)) null else chain.proceed()
        }
        module.hook(resource).intercept { chain ->
            val original = chain.proceed()
            val configured = active.get() ?: return@intercept original
            runCatching {
                val key = ids[chain.getArg(0) as Int] ?: return@intercept original
                val id = configured[key] ?: return@intercept original
                val bitmap = icons.get(id) ?: KeyboardThemeRuntime.assets(app).get(id)?.let {
                    square(it).also { result -> icons.put(id, result) }
                } ?: return@intercept original
                painter(bitmap).also { custom[it] = true }
            }.getOrDefault(original)
        }
        for (row in rows) {
            module.deoptimize(row)
            module.hook(row).intercept { chain ->
                val configured = if (ConfigManager.isStyleEnabled()) KeyboardThemeRuntime.styles().toolbarIcons else emptyMap()
                if (configured.isEmpty()) return@intercept chain.proceed()
                val previous = active.get()
                active.set(configured)
                try { chain.proceed() } finally {
                    if (previous == null) active.remove() else active.set(previous)
                }
            }
        }
    }

    private fun bitmapPainter(module: XposedInterface, type: Class<*>): (Bitmap) -> Any {
        if (type.declaredConstructors.isNotEmpty()) {
            val painter = type.declaredConstructors.single { it.parameterCount == 1 }.apply { isAccessible = true }
            val image = painter.parameterTypes.single().getDeclaredConstructor(Bitmap::class.java).apply { isAccessible = true }
            return { painter.newInstance(image.newInstance(it)) }
        }
        // 21788 inlines both Painter and BitmapPainter initializers in painterResource.
        val base = checkNotNull(type.superclass)
        require(type.name == "ax" && base.name == "x14")
        fun field(owner: Class<*>, name: String) = owner.getDeclaredField(name).apply { isAccessible = true }
        val initialize = module.getInvoker(base.getDeclaredConstructor())
        val image = field(type, "e")
        val wrap = image.type.getDeclaredConstructor(Bitmap::class.java)
        val size = field(type, "f")
        val quality = field(type, "g")
        val intrinsic = field(type, "h")
        val opacity = field(type, "i")
        return { bitmap ->
            val dimensions = (bitmap.width.toLong() shl 32) or bitmap.height.toLong()
            initialize.newInstanceSpecial(type.asSubclass(base)).also {
                image.set(it, wrap.newInstance(bitmap))
                size.setLong(it, dimensions)
                intrinsic.setLong(it, dimensions)
                quality.setInt(it, 1)
                opacity.setFloat(it, 1f)
            }
        }
    }

    private fun square(source: Bitmap): Bitmap {
        val side = maxOf(source.width, source.height).coerceAtMost(192)
        val scale = side.toFloat() / maxOf(source.width, source.height)
        val x = (side - source.width * scale) / 2
        val y = (side - source.height * scale) / 2
        return Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(source, null, RectF(x, y, side - x, side - y), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
}
