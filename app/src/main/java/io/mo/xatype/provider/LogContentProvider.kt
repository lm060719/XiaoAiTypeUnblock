package io.mo.xatype.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.mo.xatype.config.ConfigManager

/** Settings bridge for the hooked processes. */
class LogContentProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "io.mo.xatype.logprovider"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")

        const val METHOD_GET_CONFIG = "get_config"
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

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
