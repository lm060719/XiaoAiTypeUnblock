package io.mo.xatype

import android.app.Application
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.mo.xatype.compat.AdaptationReporter
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.hooks.AiAbilityUnlockHook
import io.mo.xatype.hooks.AiSafetyHook
import io.mo.xatype.hooks.CloudBlacklistHook
import io.mo.xatype.hooks.HyperOsVersionHook
import io.mo.xatype.hooks.TelemetryBlockHook
import io.mo.xatype.hooks.VoiceModerationHook
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime
import java.io.File

/**
 * 极简提取版：仅装载「内容与隐私净化 / 系统与机型解锁」六项 Hook。
 *
 * 保留项：
 *  - HyperOsVersionHook    解除澎湃 OS 4+ 限制
 *  - AiAbilityUnlockHook   解除 AI 功能机型限制
 *  - AiSafetyHook          解除 AI 表达拦截
 *  - VoiceModerationHook   解除语音转写审查
 *  - CloudBlacklistHook    拦截云端黑名单下发
 *  - TelemetryBlockHook    拦截小米遥测与埋点
 *
 * 剪贴板、键盘、外观、词库、诊断等相关 Hook 不再装载。
 */
class XiaoAiTypeModule : XposedModule() {

    private var processCacheDir: File? = null
    private val packages = LinkedHashMap<Pair<String, ClassLoader>, LoadedPackage>()

    private data class LoadedPackage(
        val name: String,
        val loader: ClassLoader,
        val apk: String,
        val dataDir: String,
        val first: Boolean
    ) {
        fun snapshot(): Array<Any> = arrayOf(name, loader, apk, dataDir, first)
    }

    companion object {
        const val TARGET_PACKAGE = "com.xiaomi.type"
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        registerPackage(param, param.defaultClassLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) registerPackage(param, param.classLoader)
    }

    @Synchronized
    private fun registerPackage(param: XposedModuleInterface.PackageLoadedParam, loader: ClassLoader) {
        if (HookLifetime.retired) return
        if (param.packageName != TARGET_PACKAGE) return
        val loaded = LoadedPackage(param.packageName, loader, param.applicationInfo.sourceDir,
            param.applicationInfo.deviceProtectedDataDir, param.isFirstPackage)
        if (packages.putIfAbsent(loaded.name to loaded.loader, loaded) == null) install(loaded)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        val state = synchronized(this) {
            packages.values.map(LoadedPackage::snapshot).toTypedArray()
        }
        param.setSavedInstanceState(state)
        return HookLifetime.retire(this)
    }

    @Synchronized
    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        val state = param.savedInstanceState as Array<*>
        val application = XposedUtils.currentApplication()
        if (application != null && packages.isEmpty()) {
            ConfigManager.init(this, application.packageName == TARGET_PACKAGE, systemUi = false)
            ConfigManager.syncFromProvider(application)
        }
        for (snapshot in state[0] as Array<*>) {
            val entry = snapshot as Array<*>
            val loaded = LoadedPackage(entry[0] as String, entry[1] as ClassLoader,
                entry[2] as String, entry[3] as String, entry[4] as Boolean)
            packages[loaded.name to loaded.loader] = loaded
            install(loaded, application)
        }
        param.oldHookHandles.forEach { it.unhook() }
        XposedUtils.log(this, "Hot reload complete: ${BuildConfig.VERSION_NAME} in ${param.processName}")
    }

    private fun install(loaded: LoadedPackage, application: Application? = null) {
        ConfigManager.init(this, loaded.first && loaded.name == TARGET_PACKAGE, systemUi = false)
        val app = application ?: XposedUtils.currentApplication()
        if (app != null) {
            try {
                ConfigManager.syncFromProvider(app, force = true)
            } catch (t: Throwable) {
                XposedUtils.logError(this, "Initial settings sync failed", t)
            }
        }
        AdaptationReporter.install(this, application)
        if (loaded.first) {
            processCacheDir = File(loaded.dataDir, "cache")
        }

        val classLoader = loaded.loader
        XposedUtils.log(this, "================================================")
        XposedUtils.log(this, "XiaoAiTypeUnblock initialized on libxposed API 102")
        XposedUtils.log(this, "Target: ${loaded.name} (FirstPackage=${loaded.first})")
        XposedUtils.log(this, "Framework: $frameworkName $frameworkVersion (API ${apiVersion})")
        if (loaded.name == TARGET_PACKAGE) {
            XposedUtils.log(
                this,
                "Target compatibility profile: " +
                    TargetCompatibility.detect(classLoader).name
            )
            initHostSymbols(loaded)
        }
        XposedUtils.log(this, "================================================")

        try {
            HyperOsVersionHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing HyperOsVersionHook", t)
        }

        try {
            AiSafetyHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing AiSafetyHook", t)
        }

        try {
            AiAbilityUnlockHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing AiAbilityUnlockHook", t)
        }

        try {
            TelemetryBlockHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing TelemetryBlockHook", t)
        }

        try {
            VoiceModerationHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing VoiceModerationHook", t)
        }

        try {
            CloudBlacklistHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing CloudBlacklistHook", t)
        }

        AdaptationReporter.report(this, TARGET_PACKAGE, HostSymbols)
        XposedUtils.log(this, "XiaoAiTypeUnblock purify hooks installation complete.")
    }

    private fun initHostSymbols(loaded: LoadedPackage) {
        try {
            val cache = File(loaded.dataDir, "cache/xatype-symbols.json")
            val summary = HostSymbols.init(
                loaded.loader,
                loaded.apk,
                cache,
                XposedUtils.moduleStamp(this)
            )
            XposedUtils.log(this, "Host symbols: $summary")
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error resolving host symbols", t)
        }
    }
}
