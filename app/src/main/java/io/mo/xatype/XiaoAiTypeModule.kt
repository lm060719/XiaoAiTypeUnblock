package io.mo.xatype

import android.os.Build
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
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

    private data class LoadedPackage(
        val name: String,
        val loader: ClassLoader,
        val apk: String,
        val dataDir: String,
        val first: Boolean
    )

    companion object {
        const val TARGET_PACKAGE = "com.xiaomi.type"

        /** Installed once per target process, in installation order. */
        private val HOOKS: List<Pair<String, (XposedInterface, ClassLoader) -> Unit>> = listOf(
            "HyperOsVersionHook" to HyperOsVersionHook::install,
            "AiSafetyHook" to AiSafetyHook::install,
            "AiAbilityUnlockHook" to AiAbilityUnlockHook::install,
            "TelemetryBlockHook" to TelemetryBlockHook::install,
            "VoiceModerationHook" to VoiceModerationHook::install,
            "CloudBlacklistHook" to CloudBlacklistHook::install
        )
    }

    /** Targets already installed; the key is exactly what [LoadedPackage] carries. */
    private val installedPackages = HashSet<Pair<String, ClassLoader>>()

    /** Called by libxposed only on API 29+; older devices arrive through [onPackageReady] instead. */
    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        registerPackage(param, param.defaultClassLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) registerPackage(param, param.classLoader)
    }

    @Synchronized
    private fun registerPackage(param: XposedModuleInterface.PackageLoadedParam, loader: ClassLoader) {
        if (param.packageName != TARGET_PACKAGE) return
        if (!installedPackages.add(param.packageName to loader)) return
        install(
            LoadedPackage(
                param.packageName,
                loader,
                param.applicationInfo.sourceDir,
                param.applicationInfo.deviceProtectedDataDir,
                param.isFirstPackage
            )
        )
    }

    private fun install(loaded: LoadedPackage) {
        ConfigManager.init(this)
        val app = XposedUtils.currentApplication()
        if (app != null) {
            try {
                ConfigManager.syncFromProvider(app)
            } catch (t: Throwable) {
                XposedUtils.logError(this, "Initial settings sync failed", t)
            }
        }

        val classLoader = loaded.loader
        XposedUtils.log(this, "=========================================")
        XposedUtils.log(this, "XiaoAiTypeUnblock initialized on libxposed API 102")
        XposedUtils.log(this, "Target: ${loaded.name} (FirstPackage=${loaded.first})")
        XposedUtils.log(this, "Framework: $frameworkName $frameworkVersion (API $apiVersion)")
        XposedUtils.log(
            this,
            "Target compatibility profile: " + TargetCompatibility.detect(classLoader).name
        )
        initHostSymbols(loaded)
        XposedUtils.log(this, "=========================================")

        HOOKS.forEach { (name, installer) ->
            try {
                installer(this, classLoader)
            } catch (t: Throwable) {
                XposedUtils.logError(this, "Error installing $name", t)
            }
        }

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
