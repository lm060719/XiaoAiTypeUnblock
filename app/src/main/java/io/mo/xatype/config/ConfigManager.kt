package io.mo.xatype.config

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.provider.LogContentProvider
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 净化/机型解锁相关开关。
 *
 * 取值由设置应用通过 [LogContentProvider] 下发到被 Hook 的宿主进程，本对象在内存中缓存；
 * 宿主进程内每个 Hook 调用前按需从 Provider 重新同步一次。
 *
 * 仅保留六项净化功能与详细日志开关，键盘、外观、剪贴板、词库等配置均已移除。
 */
object ConfigManager {
    const val PREFS_NAME = "settings"

    const val KEY_AI_SAFETY = "pref_ai_safety"
    const val KEY_VOICE_MODERATION = "pref_voice_moderation"
    const val KEY_CLOUD_BLACKLIST = "pref_cloud_blacklist"
    const val KEY_OS_VERSION_UNBLOCK = "pref_os_version_unblock"
    const val KEY_AI_ABILITY_UNLOCK = "pref_ai_ability_unlock"
    const val KEY_TELEMETRY_BLOCK = "pref_telemetry_block"
    const val KEY_VERBOSE_LOG = "pref_verbose_log"

    /** The settings app notifies this URI after every write to the settings file. */
    val CONFIG_URI: Uri = Uri.parse("content://io.mo.xatype.logprovider/config")
    private val PROVIDER_URI: Uri = Uri.parse("content://io.mo.xatype.logprovider")

    private val ALL_KEYS = listOf(
        KEY_AI_SAFETY, KEY_VOICE_MODERATION, KEY_CLOUD_BLACKLIST,
        KEY_OS_VERSION_UNBLOCK, KEY_AI_ABILITY_UNLOCK, KEY_TELEMETRY_BLOCK,
        KEY_VERBOSE_LOG
    )

    private val defaults: Map<String, Boolean> = ALL_KEYS.associateWith { false }

    @Volatile private var module: XposedInterface? = null
    /** Latest local snapshot, overlaid with settings received from the provider. */
    @Volatile private var values: Map<String, Boolean>? = null
    /** Context retained so a first switch read can lazily fetch the provider when nothing synced yet. */
    @Volatile private var attachedContext: Context? = null
    @Volatile internal var systemUiProcess = false
    @Volatile private var observing = false
    @Volatile private var observerAttempted = false
    @Volatile private var failureLogged = false
    private var stopObserver: (() -> Unit)? = null
    private val syncing = AtomicBoolean()

    @Synchronized
    fun init(module: XposedInterface, ime: Boolean, systemUi: Boolean) {
        if (systemUi) systemUiProcess = true
        if (this.module == null) HookLifetime.onWorkerCleanup(::stopObserving)
        this.module = module
    }

    /**
     * Makes sure the cached settings are current. Without a working change observer it
     * falls back to syncing every call.
     */
    fun syncFromProvider(context: Context, force: Boolean = false) {
        if (HookLifetime.retired) return
        val app = context.applicationContext ?: context
        attachedContext = app
        if (!observerAttempted) registerObserver(app)
        if (!force && values != null && observing) return
        if (syncing.compareAndSet(false, true)) {
            try { fetch(app) } finally { syncing.set(false) }
        }
    }

    /**
     * Ensures a snapshot is loaded before a switch is read. The previous build relied on a
     * non-purification hook to trigger the first provider sync; after those hooks were removed,
     * the cache could stay empty and every switch would fall back to its default (off).
     */
    @Synchronized
    private fun ensureLoaded() {
        if (HookLifetime.retired || values != null) return
        val app = attachedContext ?: XposedUtils.currentApplication() ?: return
        attachedContext = app
        if (syncing.compareAndSet(false, true)) {
            try { fetch(app) } finally { syncing.set(false) }
        }
    }

    private fun fetch(context: Context) {
        try {
            val bundle = context.contentResolver.call(
                PROVIDER_URI, LogContentProvider.METHOD_GET_CONFIG, null, Bundle()
            ) ?: return
            val incoming = ALL_KEYS.associateWith { key -> bundle.getBoolean(key, false) }
            synchronized(this) { values = incoming }
            if (failureLogged) {
                failureLogged = false
                module?.let { XposedUtils.log(it, "[Config] Settings sync recovered") }
            }
        } catch (t: Throwable) {
            if (!failureLogged) {
                failureLogged = true
                val using = if (values == null) "defaults (all features off)" else "last synced values"
                module?.let { XposedUtils.logWarn(it, "[Config] Settings sync failed, using $using: $t") }
            }
        }
    }

    private fun bool(key: String): Boolean {
        ensureLoaded()
        return current()[key] ?: false
    }
    private fun current(): Map<String, Boolean> = values ?: defaults

    fun isAiSafetyEnabled() = bool(KEY_AI_SAFETY)
    fun isVoiceModerationEnabled() = bool(KEY_VOICE_MODERATION)
    fun isCloudBlacklistEnabled() = bool(KEY_CLOUD_BLACKLIST)
    fun isOsVersionUnblockEnabled() = bool(KEY_OS_VERSION_UNBLOCK)
    fun isAiAbilityUnlockEnabled() = bool(KEY_AI_ABILITY_UNLOCK)
    fun isTelemetryBlockEnabled() = bool(KEY_TELEMETRY_BLOCK)
    fun isVerboseLogEnabled() = bool(KEY_VERBOSE_LOG)

    fun getLocalPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** One observer per process. Changes are fetched on its own thread. */
    @Synchronized
    private fun registerObserver(context: Context) {
        if (observerAttempted || HookLifetime.retired) return
        observerAttempted = true
        val thread = HandlerThread("xatype-config").apply { start() }
        val handler = Handler(thread.looper)
        val refresh = Runnable { fetch(context) }
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(refresh)
                handler.postDelayed(refresh, 120L)
            }
        }
        try {
            context.contentResolver.registerContentObserver(CONFIG_URI, false, observer)
            observing = true
            stopObserver = {
                thread.quit()
                context.contentResolver.unregisterContentObserver(observer)
                thread.join(4_000)
                check(!thread.isAlive) { "Config observer is still running" }
            }
        } catch (t: Throwable) {
            thread.quitSafely()
            module?.let { XposedUtils.logWarn(it, "[Config] Change observer unavailable, syncing on every show: $t") }
        }
    }

    private fun stopObserving() {
        val stop = synchronized(this) { stopObserver.also { stopObserver = null } }
        stop?.invoke()
    }
}
