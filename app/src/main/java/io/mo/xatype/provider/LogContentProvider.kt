package io.mo.xatype.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.mo.xatype.compat.AdaptationStatus
import io.mo.xatype.config.ConfigManager
import org.json.JSONArray
import org.json.JSONObject

/** Settings and adaptation reports for the hooked processes. */
class LogContentProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "io.mo.xatype.logprovider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")

        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_REPORT = AdaptationStatus.METHOD_REPORT
    }

    /** Held here because SharedPreferences only keeps weak references to listeners. */
    private var settingsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onCreate(): Boolean {
        val ctx = context ?: return true
        // Every settings write in this process reaches the hooked processes as one notification.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            ctx.contentResolver.notifyChange(ConfigManager.CONFIG_URI, null)
        }
        ctx.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(listener)
        settingsListener = listener
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        ProviderAccess.require(context, ProviderAccess.SCOPE)
        return when (method) {
            METHOD_REPORT -> {
                saveAdaptationReport(extras)
                Bundle()
            }
            METHOD_GET_CONFIG -> readConfig()
            else -> super.call(method, arg, extras)
        }
    }

    private fun readConfig(): Bundle {
        val ctx = context ?: return Bundle()
        val local = ctx.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        return Bundle().apply {
            putBoolean(ConfigManager.KEY_AI_SAFETY, local.getBoolean(ConfigManager.KEY_AI_SAFETY, false))
            putBoolean(ConfigManager.KEY_VOICE_MODERATION, local.getBoolean(ConfigManager.KEY_VOICE_MODERATION, false))
            putBoolean(ConfigManager.KEY_CLOUD_BLACKLIST, local.getBoolean(ConfigManager.KEY_CLOUD_BLACKLIST, false))
            putBoolean(ConfigManager.KEY_OS_VERSION_UNBLOCK, local.getBoolean(ConfigManager.KEY_OS_VERSION_UNBLOCK, false))
            putBoolean(ConfigManager.KEY_AI_ABILITY_UNLOCK, local.getBoolean(ConfigManager.KEY_AI_ABILITY_UNLOCK, false))
            putBoolean(ConfigManager.KEY_TELEMETRY_BLOCK, local.getBoolean(ConfigManager.KEY_TELEMETRY_BLOCK, false))
            putBoolean(ConfigManager.KEY_VERBOSE_LOG, local.getBoolean(ConfigManager.KEY_VERBOSE_LOG, false))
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

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
