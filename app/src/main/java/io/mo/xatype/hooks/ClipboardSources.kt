package io.mo.xatype.hooks

import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.view.Gravity
import android.view.View
import android.widget.RelativeLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.doOnNextLayout
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import org.json.JSONArray
import java.util.zip.ZipFile

internal data class ClipOrigin(val key: String, val label: String)

// Optical adjustment after layout, shared by clipboard and search cards.
internal fun clipboardContentOffset(bottomSource: Boolean, density: Float): Float =
    (if (bottomSource) 4 else 3) * density

// Older versions prefixed foreground-app package names with a tilde.
internal fun clipboardSourcePackage(raw: String) = raw.removePrefix("~")

internal fun remoteTextAllowed(label: String?, previous: Long, time: Long, sensitive: Boolean) =
    label == "universalClipData" && time > 0 && previous != time && !sensitive

internal object ClipboardSources {
    const val REMOTE = "remote"
    @Volatile private var continuityBitmap: Bitmap? = null

    // The panel runs in the IME process, whose Resources cannot resolve module IDs.
    fun continuityIcon(context: Context, module: XposedInterface): BitmapDrawable? {
        val bitmap = continuityBitmap ?: runCatching {
            ZipFile(module.moduleApplicationInfo.sourceDir).use { zip ->
                val entry = zip.getEntry("assets/mi_pc_continuity.png") ?: return null
                zip.getInputStream(entry).use { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()?.also { continuityBitmap = it } ?: return null
        return BitmapDrawable(context.resources, bitmap)
    }

    fun sourceIcon(context: Context, module: XposedInterface, key: String) = when (key) {
        REMOTE -> continuityIcon(context, module)
        "" -> null
        else -> runCatching { context.packageManager.getApplicationIcon(key) }.getOrNull()
    }

    private val unknown = ClipOrigin("", "来源未知")
    private val labels = android.util.LruCache<String, String>(128)
    private val sourceMethod by lazy {
        runCatching { ClipboardManager::class.java.getMethod("getPrimaryClipSource") }.getOrNull()
    }

    private fun store(context: Context) =
        context.getSharedPreferences("xatype_clip_origins", Context.MODE_PRIVATE)

    private fun remember(prefs: SharedPreferences, time: Long, value: String) {
        val edit = prefs.edit().putString(time.toString(), value)
        if (prefs.all.size >= 4096) {
            prefs.all.keys.sortedBy { it.toLongOrNull() }.take(256).forEach(edit::remove)
        }
        edit.apply()
    }

    @Suppress("DEPRECATION")
    private fun source(context: Context, clipboard: ClipboardManager): String? {
        val exact = runCatching { sourceMethod?.invoke(clipboard) as? String }.getOrNull()
        if (!exact.isNullOrBlank()) return exact
        val top = context.getSystemService(ActivityManager::class.java)
            ?.getRunningTasks(1)?.firstOrNull()?.topActivity?.packageName ?: return null
        return if (top == context.packageName) null else top
    }

    fun install(module: XposedInterface, manager: Class<*>) {
        val app by lazy { checkNotNull(XposedUtils.currentApplication()) }
        val model = manager.classLoader!!.loadClass("com.miui.inputmethod.ClipboardContentModel")
        val timestamp = manager.getDeclaredField("sLatestClipboardTimeStamp").apply { isAccessible = true }
        val record = manager.getDeclaredMethod("recordClipboardData", ClipboardManager::class.java)
        module.hook(record).intercept { chain ->
            val clipboard = chain.getArg(0) as? ClipboardManager ?: return@intercept chain.proceed()
            if (!ConfigManager.isClipboardRemoteEnabled()) return@intercept chain.proceed()
            val previous = timestamp.getLong(null)
            val result = chain.proceed()
            runCatching {
                if (app.packageName != "com.xiaomi.type") return@runCatching
                val time = timestamp.getLong(null)
                val description = clipboard.primaryClipDescription ?: return@runCatching
                if (description.timestamp != time || !remoteTextAllowed(
                        description.label?.toString(), previous, time,
                        description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
                    )) return@runCatching
                val clip = clipboard.primaryClip ?: return@runCatching
                if (clip.description.timestamp != time || clip.itemCount != 1) return@runCatching
                val item = clip.getItemAt(0)
                if (item.uri != null || item.intent != null) return@runCatching
                val text = item.text?.toString()?.takeIf { it.isNotBlank() } ?: return@runCatching
                saveRemote(manager, model, chain.thisObject!!, time, text)
            }.onFailure { XposedUtils.logWarn(module, "[Clipboard] Remote text unavailable: ${it.javaClass.simpleName}") }
            result
        }
        // Record only accepted local entries, before the host notifies an open panel.
        val getTime = model.getMethod("getTime")
        val across = model.getMethod("isAcrossDevices")
        val add = manager.getMethod("addClipDataToPhrase", Context::class.java, Boolean::class.javaPrimitiveType, model)
        module.hook(add).intercept { chain ->
            if (chain.getArg(1) == true && ConfigManager.isClipboardSourceEnabled()) runCatching {
                val entry = chain.getArg(2) ?: return@runCatching
                if (app.packageName != "com.xiaomi.type" || across.invoke(entry) == true) return@runCatching
                val time = getTime.invoke(entry) as Long
                val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return@runCatching
                if (time <= 0 || clipboard.primaryClipDescription?.timestamp != time) return@runCatching
                val origin = source(app, clipboard) ?: return@runCatching
                if (clipboard.primaryClipDescription?.timestamp == time) remember(store(app), time, origin)
            }
            chain.proceed()
        }
        // Selecting a history card promotes it by changing its timestamp in place.
        module.hook(model.getMethod("setTime", Long::class.javaPrimitiveType)).intercept { chain ->
            if (ConfigManager.isClipboardSourceEnabled()) runCatching {
                val old = getTime.invoke(chain.thisObject) as Long
                if (old > 0) {
                    val prefs = store(app)
                    prefs.getString(old.toString(), null)?.let { remember(prefs, chain.getArg(0) as Long, it) }
                }
            }
            chain.proceed()
        }
    }

    private fun saveRemote(manager: Class<*>, model: Class<*>, instance: Any, time: Long, text: String) {
        val context = XposedUtils.getObjectField(instance, "mContext") as Context
        val limit = manager.getDeclaredField("MAX_CLIP_CONTENT_SIZE").apply { isAccessible = true }.getInt(null)
        val item = manager.classLoader!!.loadClass("com.miui.inputmethod.ClipDataItemModel")
        val json = item.getMethod("toJSONObject").invoke(item.getConstructor(String::class.java).newInstance(text.take(limit)))
        val entry = model.getConstructor().newInstance()
        model.getMethod("setContent", String::class.java).invoke(entry, JSONArray().put(json).toString())
        model.getMethod("setTime", Long::class.javaPrimitiveType).invoke(entry, time)
        model.getMethod("setType", Int::class.javaPrimitiveType).invoke(entry, 10)
        model.getMethod("setAcrossDevices", Boolean::class.javaPrimitiveType).invoke(entry, true)
        manager.getMethod("addClipDataToPhrase", Context::class.java, Boolean::class.javaPrimitiveType, model)
            .invoke(null, context, true, entry)
    }

    @Suppress("DEPRECATION")
    fun origin(context: Context, entry: Any): ClipOrigin = runCatching {
        val model = entry.javaClass
        if (model.getMethod("isAcrossDevices").invoke(entry) == true) {
            val name = model.getMethod("getDeviceName").invoke(entry) as? String
            return ClipOrigin(REMOTE, name?.takeIf { it.isNotBlank() }?.let { "跨设备 · $it" } ?: "跨设备")
        }
        val time = model.getMethod("getTime").invoke(entry) as Long
        val raw = store(context).getString(time.toString(), null) ?: return unknown
        val pkg = clipboardSourcePackage(raw)
        val pm = context.packageManager
        val label = labels.get(pkg) ?: runCatching {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().also { labels.put(pkg, it) }
        }.getOrDefault(pkg)
        ClipOrigin(pkg, label)
    }.getOrDefault(unknown)

    private fun positionSource(holder: Any, label: View, top: TextView, isLink: Boolean) {
        val parent = label.parent as? RelativeLayout ?: return
        val tail = XposedUtils.getObjectField(holder, "textItemBottom") as? View ?: return
        if (top.parent !== parent || tail.parent !== parent || tail.id == View.NO_ID) return
        val sourceParams = label.layoutParams as? RelativeLayout.LayoutParams ?: return
        val textParams = top.layoutParams as? RelativeLayout.LayoutParams ?: return
        val button = if (isLink) XposedUtils.getObjectField(holder, "typeLayout") as? View else null
        val action = button?.takeIf { it.visibility == View.VISIBLE && it.parent === parent.parent }
        val position = ConfigManager.clipboardSourcePosition()
        val gap = maxOf(sourceParams.topMargin, sourceParams.bottomMargin)

        // Center the entire BELOW chain, preserving the source's horizontal alignment.
        parent.setVerticalGravity(Gravity.CENTER_VERTICAL)
        parent.translationY = clipboardContentOffset(position.bottom, parent.resources.displayMetrics.density)
        // The wrap-content card can measure its MATCH_PARENT child at content height.
        (parent.parent as? View)?.let { card ->
            parent.minimumHeight = (card.minimumHeight - card.paddingTop - card.paddingBottom)
                .coerceAtLeast(0)
        }

        // MIUI chains top text, image, and bottom text via BELOW. RelativeLayout
        // follows GONE anchors back to the last visible item in that chain.
        sourceParams.removeRule(RelativeLayout.BELOW)
        textParams.removeRule(RelativeLayout.BELOW)
        if (position.bottom) {
            sourceParams.removeRule(RelativeLayout.ALIGN_PARENT_TOP)
            sourceParams.addRule(RelativeLayout.BELOW, tail.id)
        } else {
            sourceParams.addRule(RelativeLayout.ALIGN_PARENT_TOP)
            textParams.addRule(RelativeLayout.BELOW, label.id)
        }
        sourceParams.topMargin = if (position.bottom) gap else 0
        sourceParams.bottomMargin = if (position.bottom) 0 else gap
        sourceParams.width = if (position.right) RelativeLayout.LayoutParams.WRAP_CONTENT
            else RelativeLayout.LayoutParams.MATCH_PARENT
        if (position.right) {
            sourceParams.addRule(RelativeLayout.ALIGN_PARENT_RIGHT)
            // Leave room for the action icon on link and shopping-code cards.
            sourceParams.rightMargin = top.paddingRight
        } else {
            sourceParams.removeRule(RelativeLayout.ALIGN_PARENT_RIGHT)
            sourceParams.rightMargin = 0
        }
        top.layoutParams = textParams
        label.layoutParams = sourceParams
        if (action != null) {
            val card = parent.parent as View
            card.doOnNextLayout {
                // The source can be above or below the URL, so the shift must be signed.
                val center = (action.top + action.bottom) / 2f
                // Use a stable URL sample so font padding and different suffixes
                // don't change the visual baseline from one link to the next.
                val bounds = Rect()
                top.paint.getTextBounds("https", 0, 5, bounds)
                val textCenter = top.top + top.baseline + bounds.exactCenterY()
                parent.translationY = center - parent.top - textCenter
                // Mirror the lower badge around the visible URL, not the padded TextView.
                label.translationY = if (position.bottom) 0f else {
                    val mirroredTop = 2 * textCenter - top.bottom - gap - label.height
                    // Give the upper badge an extra 3dp of space above the URL.
                    mirroredTop - label.top - 3 * card.resources.displayMetrics.density
                }
            }
        }
    }

    fun bind(module: XposedInterface, context: Context, holder: Any, entry: Any, isLink: Boolean) {
        if (!ConfigManager.isClipboardSourceEnabled()) {
            // The fallback has no device type, so MIUI leaves the recycled tip unchanged.
            if (entry.javaClass.getMethod("isAcrossDevices").invoke(entry) != true) return
            val icon = XposedUtils.getObjectField(holder, "acrossDevicesIconType") as ImageView
            val generic = (entry.javaClass.getMethod("getDeviceType").invoke(entry) as? String).isNullOrEmpty()
            val serviceIcon = if (generic) continuityIcon(context, module) else null
            if (generic) icon.setImageDrawable(serviceIcon)
            icon.visibility = if (!generic || serviceIcon != null) View.VISIBLE else View.GONE
            if (generic) (XposedUtils.getObjectField(holder, "acrossDevicesTipText") as TextView).text = "跨设备"
            return
        }
        val origin = origin(context, entry)
        val tip = XposedUtils.getObjectField(holder, "acrossDevicesTipText") as TextView
        val icon = XposedUtils.getObjectField(holder, "acrossDevicesIconType") as ImageView
        val layout = XposedUtils.getObjectField(holder, "acrossDevicesTipLayout") as View
        val top = XposedUtils.getObjectField(holder, "textItemTop") as TextView
        tip.text = origin.label
        tip.isSingleLine = true
        tip.ellipsize = android.text.TextUtils.TruncateAt.END
        tip.maxWidth = (180 * context.resources.displayMetrics.density).toInt()
        val drawable = sourceIcon(context, module, origin.key)
        icon.setImageDrawable(drawable)
        icon.visibility = if (drawable == null) View.GONE else View.VISIBLE
        top.setPadding(top.paddingLeft, 0, top.paddingRight, 0)
        layout.visibility = View.VISIBLE
        positionSource(holder, layout, top, isLink)
    }
}
