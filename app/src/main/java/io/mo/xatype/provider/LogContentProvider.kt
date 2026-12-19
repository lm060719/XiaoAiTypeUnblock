package io.mo.xatype.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import io.mo.xatype.compat.AdaptationStatus
import io.mo.xatype.compat.RepairRequest
import io.mo.xatype.config.AppearanceProfiles
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.config.ConfigSchema
import io.mo.xatype.config.ImeKeyboardCache
import io.mo.xatype.keyboard18.Keyboard18Store
import io.mo.xatype.shape.ShapeStore
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.keyboard.InlinePinyinRelay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** Settings, the keyboard background image and adaptation reports for the hooked processes. */
class LogContentProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "io.mo.xatype.logprovider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")

        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_SET_ONE_HAND = "set_one_hand"
        const val BG_IMAGE_FILENAME = "bg_image.png"
        private const val BG_IMAGE_PATH = "/$BG_IMAGE_FILENAME"
        private const val KEYCAP_IMAGES_PATH = "keycaps"
        private const val INLINE_RELAY_PREFS = "inline_pinyin_relay"
        internal fun keycapUri(id: String): Uri = CONTENT_URI.buildUpon()
            .appendPath(KEYCAP_IMAGES_PATH).appendPath(id).build()
    }

    /** Held here because SharedPreferences only keeps weak references to listeners. */
    private var settingsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var keyboardListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onCreate(): Boolean {
        val ctx = context ?: return true
        // Every settings write in this process reaches the hooked processes as one notification.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            ctx.contentResolver.notifyChange(ConfigManager.CONFIG_URI, null)
        }
        ctx.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(listener)
        settingsListener = listener
        val keyboards = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ShapeStore.REVISION || key == Keyboard18Store.REVISION || key == null)
                ctx.contentResolver.notifyChange(ConfigManager.CONFIG_URI, null)
        }
        ShapeStore.prefs(ctx).registerOnSharedPreferenceChangeListener(keyboards)
        Keyboard18Store.prefs(ctx).registerOnSharedPreferenceChangeListener(keyboards)
        keyboardListener = keyboards
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == "claim_cache_repair" && android.os.Binder.getCallingUid() == 2000) {
            return Bundle().apply { putBoolean("approved", RepairRequest.claim(arg)) }
        }
        ProviderAccess.require(context, ProviderAccess.SCOPE)
        return when (method) {
            AdaptationStatus.METHOD_REPORT -> { saveAdaptationReport(extras); Bundle() }
            METHOD_GET_CONFIG -> readConfig(extras)
            METHOD_SET_ONE_HAND -> {
                ProviderAccess.require(context, ProviderAccess.IME_ONLY)
                val side = requireNotNull(extras).getInt(ConfigManager.KEY_ONE_HAND_SIDE, -1)
                require(side in 0..2)
                val editor = ConfigManager.editOneHandSide(ConfigManager.getLocalPrefs(checkNotNull(context)), side)
                val last = extras.getInt(ConfigManager.KEY_ONE_HAND_LAST_SIDE, 0)
                if (side == 0 && last in 1..2) editor.putInt(ConfigManager.KEY_ONE_HAND_LAST_SIDE, last)
                check(editor.commit())
                Bundle()
            }
            InlinePinyinRelay.METHOD_CANDIDATE -> {
                ProviderAccess.require(context, ProviderAccess.IME_ONLY)
                val ctx = checkNotNull(context)
                // Only pinyin-shaped, bounded strings may be relayed between IME processes.
                val text = InlinePinyinRelay.sanitize(extras?.getString(InlinePinyinRelay.EXTRA_TEXT))
                if (text != null) {
                    ctx.getSharedPreferences(INLINE_RELAY_PREFS, Context.MODE_PRIVATE).edit()
                        .putString(InlinePinyinRelay.EXTRA_TEXT, text)
                        .putLong(InlinePinyinRelay.EXTRA_AT, extras?.getLong(InlinePinyinRelay.EXTRA_AT) ?: 0L)
                        .apply()
                    ctx.contentResolver.notifyChange(InlinePinyinRelay.URI, null)
                }
                Bundle()
            }
            InlinePinyinRelay.METHOD_GET_CANDIDATE -> {
                ProviderAccess.require(context, ProviderAccess.IME_ONLY)
                val ctx = checkNotNull(context)
                val prefs = ctx.getSharedPreferences(INLINE_RELAY_PREFS, Context.MODE_PRIVATE)
                val candidate = Bundle().apply {
                    putString(InlinePinyinRelay.EXTRA_TEXT, prefs.getString(InlinePinyinRelay.EXTRA_TEXT, ""))
                    putLong(InlinePinyinRelay.EXTRA_AT, prefs.getLong(InlinePinyinRelay.EXTRA_AT, 0L))
                }
                // Read once, then clear: the relay only holds one transient candidate.
                prefs.edit().remove(InlinePinyinRelay.EXTRA_TEXT).remove(InlinePinyinRelay.EXTRA_AT).apply()
                candidate
            }
            else -> super.call(method, arg, extras)
        }
    }

    private fun readConfig(extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle()
        val local = ctx.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        AppearanceProfiles.initialize(local)
        val systemDark = extras?.getBoolean(AppearanceProfiles.EXTRA_DARK)
            ?: ((ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES)
        val profile = AppearanceProfiles.selected(local, systemDark)
        return ConfigSchema.toBundle(ConfigSchema.read(local, profile)).apply {
            putBoolean(AppearanceProfiles.ACTIVE_DARK, AppearanceProfiles.usesDark(local, systemDark))
            // Personal phrases are shared only with the input method and our own process.
            if (android.os.Binder.getCallingUid() != android.os.Process.myUid() &&
                !ProviderAccess.isAllowed(ctx, android.os.Binder.getCallingUid(), ProviderAccess.IME_ONLY)) {
                remove(ConfigManager.KEY_PERSONAL_DICTIONARY_ENTRIES)
                remove(ConfigManager.KEY_KEYCAP_STYLES)
            } else if (extras?.getBoolean(AppearanceProfiles.OTHER_PROFILE) == true) {
                putBundle(ImeKeyboardCache.SHAPE, ShapeStore.pickerSnapshot(ctx))
                putBundle(ImeKeyboardCache.GROUPED, Keyboard18Store.snapshot(ctx))
                if (AppearanceProfiles.usesDark(local, systemDark) == AppearanceProfiles.usesDark(local, !systemDark))
                    return@apply
                val other = ConfigSchema.read(local, AppearanceProfiles.selected(local, !systemDark))
                putBundle(AppearanceProfiles.OTHER_PROFILE, Bundle().apply {
                    for (entry in ConfigSchema.entries) {
                        if (entry.scope == ConfigSchema.Scope.PROFILE) entry.put(this, other[entry.key])
                    }
                })
            }
        }
    }

    private fun saveAdaptationReport(extras: Bundle?) {
        val ctx = context ?: return
        val caller = callingPackage
        val reported = extras?.getString(AdaptationStatus.EXTRA_PACKAGE) ?: return
        val trusted = setOf(AdaptationStatus.IME_PACKAGE, AdaptationStatus.PHRASE_PACKAGE)
        if (caller !in trusted || reported !in trusted) return
        val json = JSONObject()
            .put(AdaptationStatus.EXTRA_VERSION_CODE, extras.getLong(AdaptationStatus.EXTRA_VERSION_CODE, -1L))
            .put(AdaptationStatus.EXTRA_MODULE_STAMP, extras.getString(AdaptationStatus.EXTRA_MODULE_STAMP))
            .put(AdaptationStatus.EXTRA_SOURCE, extras.getString(AdaptationStatus.EXTRA_SOURCE))
            .put(
                AdaptationStatus.EXTRA_MISSING,
                JSONArray(extras.getStringArrayList(AdaptationStatus.EXTRA_MISSING).orEmpty())
            )
        ctx.getSharedPreferences(AdaptationStatus.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(reported, json.toString()).apply()
    }

    /** Read-only keyboard images for the input method. */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        ProviderAccess.require(context, ProviderAccess.IME_ONLY)
        val ctx = checkNotNull(context)
        if (mode != "r") throw FileNotFoundException("Read-only background image URI required")
        val segments = uri.pathSegments
        val file = when {
            uri.path == BG_IMAGE_PATH -> File(ctx.filesDir, BG_IMAGE_FILENAME)
            segments.size == 2 && segments.first() == KEYCAP_IMAGES_PATH && KeycapStyles.isImageId(segments.last()) ->
                KeycapImages.file(ctx, segments.last())
            else -> throw FileNotFoundException("Unknown keyboard image")
        }
        if (!file.isFile || !file.canRead()) throw FileNotFoundException("No background image")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = if (uri.path == BG_IMAGE_PATH ||
        uri.pathSegments.firstOrNull() == KEYCAP_IMAGES_PATH) "image/png" else null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
