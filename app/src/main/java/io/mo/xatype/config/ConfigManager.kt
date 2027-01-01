package io.mo.xatype.config

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.BuildConfig
import io.mo.xatype.provider.ConfigProvider
import io.mo.xatype.util.XposedUtils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 净化/机型解锁相关开关。
 *
 * 取值由设置应用通过 [ConfigProvider] 下发：宿主进程第一次读取开关时向 Provider
 * 读一次，成功后缓存到进程结束；失败后 [RETRY_DELAY_MS] 内不再重试，避免高频 Hook
 * 反复发起跨进程调用。设置页的改动在输入法进程重启后生效。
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

    /** Built from the same fields the manifest uses, so the two can never drift apart. */
    private val PROVIDER_URI: Uri =
        Uri.parse("content://${BuildConfig.APPLICATION_ID}.${ConfigProvider.AUTHORITY_SUFFIX}")

    /** 全部开关；设置页与 [ConfigProvider] 都按这张表遍历，新增开关只需改这里。 */
    val ALL_KEYS = listOf(
        KEY_AI_SAFETY, KEY_VOICE_MODERATION, KEY_CLOUD_BLACKLIST,
        KEY_OS_VERSION_UNBLOCK, KEY_AI_ABILITY_UNLOCK, KEY_TELEMETRY_BLOCK,
        KEY_VERBOSE_LOG
    )

    /** 读取失败后的重试间隔；期间开关继续按默认值（全 off）返回。 */
    private const val RETRY_DELAY_MS = 5_000L

    @Volatile private var module: XposedInterface? = null
    /** 进程内快照；非空表示已经成功读到过设置。 */
    @Volatile private var values: Map<String, Boolean>? = null
    /** 保留上下文，供第一次读开关时补做懒加载。 */
    @Volatile private var attachedContext: Context? = null
    @Volatile private var failureLogged = false
    @Volatile private var retryAfter = 0L
    private val syncing = AtomicBoolean()
    /** 配置首次加载成功后执行一次的监听器。 */
    private val loadedListeners = mutableListOf<() -> Unit>()

    fun init(module: XposedInterface) {
        this.module = module
    }

    /**
     * 配置首次加载成功后执行一次；已经加载过则立即执行。
     *
     * 供只在安装阶段才有机会拿到的对象使用：安装发生在 Application 创建之前，
     * 那时读开关只能拿到默认的 off，之后也没有第二次机会。
     */
    fun onLoaded(listener: () -> Unit) {
        val runNow = synchronized(loadedListeners) {
            if (values != null) {
                true
            } else {
                loadedListeners += listener
                false
            }
        }
        if (runNow) listener()
    }

    /** 宿主进程启动时读一次；之后重复调用不会重复跨进程。 */
    fun syncFromProvider(context: Context) {
        val app = context.applicationContext ?: context
        attachedContext = app
        load(app)
    }

    /**
     * 第一次读开关时补一次懒加载。旧实现依赖已删除的键盘/剪贴板 Hook 触发首次同步，
     * 精简后若安装阶段拿不到 Application，缓存会一直为空、开关全部退回默认 off。
     */
    private fun ensureLoaded() {
        if (values != null) return
        // 这行会从每一次 SystemProperties 读取上走到。读不到设置时提前返回，
        // 避免在失败窗口内反复做 ActivityThread 反射。
        if (SystemClock.elapsedRealtime() < retryAfter) return
        val app = attachedContext ?: XposedUtils.currentApplication() ?: return
        attachedContext = app
        load(app)
    }

    private fun load(context: Context) {
        if (values != null) return
        if (SystemClock.elapsedRealtime() < retryAfter) return
        // 只有一个线程真正跨进程；其余线程立刻用默认值返回，不阻塞宿主 Hook。
        if (!syncing.compareAndSet(false, true)) return
        retryAfter = SystemClock.elapsedRealtime() + RETRY_DELAY_MS
        try {
            val bundle = context.contentResolver.call(
                PROVIDER_URI, ConfigProvider.METHOD_GET_CONFIG, null, Bundle()
            ) ?: return
            values = ALL_KEYS.associateWith { key -> bundle.getBoolean(key, false) }
            retryAfter = 0L
            if (failureLogged) {
                failureLogged = false
                module?.let { XposedUtils.log(it, "[Config] Settings sync recovered") }
            }
            notifyLoaded()
        } catch (t: Throwable) {
            if (!failureLogged) {
                failureLogged = true
                module?.let {
                    XposedUtils.logWarn(
                        it,
                        "[Config] Settings sync failed, using defaults (all features off) " +
                            "and retrying in ${RETRY_DELAY_MS / 1000}s: $t"
                    )
                }
            }
        } finally {
            syncing.set(false)
        }
    }

    private fun bool(key: String): Boolean {
        ensureLoaded()
        return values?.get(key) ?: false
    }

    /** 配置第一次读到手时通知一次，之后清空；单个回调失败不影响其它。 */
    private fun notifyLoaded() {
        val pending = synchronized(loadedListeners) {
            loadedListeners.toList().also { loadedListeners.clear() }
        }
        pending.forEach { listener ->
            try {
                listener()
            } catch (t: Throwable) {
                module?.let { XposedUtils.logError(it, "[Config] Post-load step failed", t) }
            }
        }
    }

    fun isAiSafetyEnabled() = bool(KEY_AI_SAFETY)
    fun isVoiceModerationEnabled() = bool(KEY_VOICE_MODERATION)
    fun isCloudBlacklistEnabled() = bool(KEY_CLOUD_BLACKLIST)
    fun isOsVersionUnblockEnabled() = bool(KEY_OS_VERSION_UNBLOCK)
    fun isAiAbilityUnlockEnabled() = bool(KEY_AI_ABILITY_UNLOCK)
    fun isTelemetryBlockEnabled() = bool(KEY_TELEMETRY_BLOCK)
    fun isVerboseLogEnabled() = bool(KEY_VERBOSE_LOG)

    fun getLocalPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
