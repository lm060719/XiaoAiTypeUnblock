package io.mo.xatype.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import io.mo.xatype.config.ConfigManager

/** Settings bridge for the hooked processes; only the input method reads it. */
class ConfigProvider : ContentProvider() {

    companion object {
        const val METHOD_GET_CONFIG = "get_config"

        /** The manifest declares the authority as `${applicationId}.[AUTHORITY_SUFFIX]`. */
        const val AUTHORITY_SUFFIX = "configprovider"
    }

    /** The hooked process reads the settings once per process; nothing to warm up here. */
    override fun onCreate(): Boolean = true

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
            ConfigManager.ALL_KEYS.forEach { key -> putBoolean(key, local.getBoolean(key, false)) }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
