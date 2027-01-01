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
import io.mo.xatype.hooks.ClipboardPermanentHook
import io.mo.xatype.hooks.ClipboardProviderWarmup
import io.mo.xatype.hooks.ClipboardSensitiveHook
import io.mo.xatype.hooks.ClipboardShortcutHook
import io.mo.xatype.hooks.ClipboardSplitHook
import io.mo.xatype.hooks.CloudBlacklistHook
import io.mo.xatype.hooks.HyperOsVersionHook
import io.mo.xatype.hooks.InputDiagnosticsHook
import io.mo.xatype.hooks.ScreenshotClipboardHook
import io.mo.xatype.hooks.SystemUiNavigationGuardHook
import io.mo.xatype.hooks.TelemetryBlockHook
import io.mo.xatype.hooks.VoiceModerationHook
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime
import java.io.File

/**
 * 精简版入口：仅保留「净化」与「剪贴板」相关 Hook。
 * 键盘布局/手势/双拼/形码/多语言/词库以及外观美化相关 Hook 已整体移除。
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
        // No objects defined in this module's class loader cross the reload boundary.
        fun snapshot(): Array<Any> = arrayOf(name, loader, apk, dataDir, first)
    }

    companion object {
        const val TARGET_PACKAGE = "com.xiaomi.type"
        const val PHRASE_PACKAGE = "com.miui.phrase"
        const val SYSTEM_UI_PACKAGE = "com.android.systemui"
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        registerPackage(param, param.defaultClassLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        // The earlier onPackageLoaded callback is only available on Android 10 and newer.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) registerPackage(param, param.classLoader)
    }

    @Synchronized
    private fun registerPackage(param: XposedModuleInterface.PackageLoadedParam, loader: ClassLoader) {
        if (HookLifetime.retired) return
        if (
            param.packageName != TARGET_PACKAGE &&
            param.packageName != PHRASE_PACKAGE &&
            param.packageName != SYSTEM_UI_PACKAGE
        ) return
        val loaded = LoadedPackage(param.packageName, loader, param.applicationInfo.sourceDir,
            param.applicationInfo.deviceProtectedDataDir, param.isFirstPackage)
        if (packages.putIfAbsent(loaded.name to loaded.loader, loaded) == null) install(loaded)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        val state = synchronized(this) {
            arrayOf(
                packages.values.map(LoadedPackage::snapshot).toTypedArray(),
                ClipboardPermanentHook.pluginLoaders()
            )
        }
        param.setSavedInstanceState(state)
        return HookLifetime.retire(this)
    }

    @Synchronized
    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        val state = param.savedInstanceState as Array<*>
        val application = XposedUtils.currentApplication()
        if (application != null && packages.isEmpty()) {
            ConfigManager.init(this, application.packageName == TARGET_PACKAGE,
                systemUi = application.packageName == SYSTEM_UI_PACKAGE)
            ConfigManager.syncFromProvider(application)
        }
        for (snapshot in state[0] as Array<*>) {
            val entry = snapshot as Array<*>
            val loaded = LoadedPackage(entry[0] as String, entry[1] as ClassLoader,
                entry[2] as String, entry[3] as String, entry[4] as Boolean)
            packages[loaded.name to loaded.loader] = loaded
            install(loaded, application)
        }
        for (loader in state[1] as Array<*>) {
            ClipboardPermanentHook.reattachPlugin(this, loader as ClassLoader)
        }
        param.oldHookHandles.forEach { it.unhook() }
        XposedUtils.log(this, "Hot reload complete: ${BuildConfig.VERSION_NAME} in ${param.processName}")
    }

    private fun install(loaded: LoadedPackage, application: Application? = null) {
        ConfigManager.init(this, loaded.first && loaded.name == TARGET_PACKAGE,
            systemUi = loaded.name == SYSTEM_UI_PACKAGE)
        AdaptationReporter.install(this, application)
        if (loaded.first) {
            // The process's own storage; phrase classes also load inside the IME.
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

        if (loaded.name == SYSTEM_UI_PACKAGE) {
            try {
                ScreenshotClipboardHook.install(this, application)
            } catch (t: Throwable) {
                XposedUtils.logError(this, "Error installing ScreenshotClipboardHook", t)
            }
            try {
                SystemUiNavigationGuardHook.install(this, classLoader)
            } catch (t: Throwable) {
                XposedUtils.logError(this, "Error installing SystemUiNavigationGuardHook", t)
            }
            return
        }

        try {
            if (loaded.name == PHRASE_PACKAGE) {
                ClipboardPermanentHook.install(
                    this,
                    classLoader,
                    loaded.apk,
                    processCacheDir
                )
            } else {
                ClipboardPermanentHook.install(this, classLoader, cacheDir = processCacheDir)
            }
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing ClipboardPermanentHook", t)
        }

        // com.miui.phrase owns persistence. The remaining hooks target only the
        // Xiaomi input method process.
        if (loaded.name == PHRASE_PACKAGE) return

        try {
            ClipboardProviderWarmup.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing ClipboardProviderWarmup", t)
        }

        try {
            ClipboardSplitHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing ClipboardSplitHook", t)
        }

        try {
            ClipboardShortcutHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Clipboard shortcuts unavailable for this host", t)
        }

        if (BuildConfig.INPUT_DIAGNOSTICS) {
            try {
                InputDiagnosticsHook.install(this, classLoader)
            } catch (t: Throwable) {
                XposedUtils.logError(this, "Error installing InputDiagnosticsHook", t)
            }
        }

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

        try {
            ClipboardSensitiveHook.install(this, classLoader)
        } catch (t: Throwable) {
            XposedUtils.logError(this, "Error installing ClipboardSensitiveHook", t)
        }

        AdaptationReporter.report(this, TARGET_PACKAGE, HostSymbols)
        XposedUtils.log(this, "XiaoAiTypeUnblock hooks installation complete.")
    }

    private fun initHostSymbols(loaded: LoadedPackage) {
        try {
            // Device-protected storage stays readable before the first unlock,
            // when the input method already runs.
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
