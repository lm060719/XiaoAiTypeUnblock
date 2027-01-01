package io.mo.xatype.hooks

import android.app.Activity
import android.content.Context
import android.os.Bundle
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.compat.TargetGeneration
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Modifier

object HyperOsVersionHook {

    private var hasLoggedSysProp = false

    fun install(module: XposedInterface, classLoader: ClassLoader) {
        val generation = TargetCompatibility.detect(classLoader)

        hookSystemProperties(module)

        val versionGate = HostSymbols.clazz(HostSymbols.OS_VERSION_GATE)
            ?: if (generation == TargetGeneration.LEGACY) {
                XposedUtils.findClass("z7.s0", classLoader)
            } else {
                null
            }
        if (versionGate != null) {
            // 这里的静态标志在进程内只读一次，所以复位必须等配置真正加载完成之后再执行：
            // 安装在 Application 创建之前，此刻读开关只会拿到默认的 off，之后也不会再跑一次。
            ConfigManager.onLoaded { patchVersionGate(module, versionGate) }
        } else {
            XposedUtils.log(
                module,
                "[HyperOS Unblock] OS version gate not located; relying on SystemProperties mock"
            )
        }

        // AIVersion also covers the ai_sdk metadata the service version is read from.
        hookAiVersion(module, classLoader)

        hookDialogHostActivity(module, classLoader)
    }

    /**
     * 1. Hook android.os.SystemProperties to report HyperOS 4.0+ environment.
     *
     * 四个重载共用同一套 key 过滤与 mock 表，只有返回类型不同。
     */
    private fun hookSystemProperties(module: XposedInterface) {
        try {
            val sysPropClass = Class.forName("android.os.SystemProperties")

            // get(String, String)
            val methodGet2 = XposedUtils.findMethodExact(
                sysPropClass, "get", String::class.java, String::class.java
            )
            if (methodGet2 != null) {
                module.hook(methodGet2).intercept { chain ->
                    val key = mockKey(chain) ?: return@intercept chain.proceed()
                    val mock = mockedString(key)
                        ?: mockedMiuiString(key, original = { chain.proceed() as? String })
                    if (mock == null) {
                        chain.proceed()
                    } else {
                        logPropertyMock(module, key, mock)
                        mock
                    }
                }
                XposedUtils.log(module, "[HyperOS Unblock] Hooked SystemProperties.get(String, String)")
            }

            // get(String)
            val methodGet1 = XposedUtils.findMethodExact(sysPropClass, "get", String::class.java)
            if (methodGet1 != null) {
                module.hook(methodGet1).intercept { chain ->
                    val key = mockKey(chain) ?: return@intercept chain.proceed()
                    val mock = mockedString(key)
                    if (mock == null) {
                        chain.proceed()
                    } else {
                        logPropertyMock(module, key, mock)
                        mock
                    }
                }
                XposedUtils.log(module, "[HyperOS Unblock] Hooked SystemProperties.get(String)")
            }

            // getInt(String, int)
            val methodGetInt = XposedUtils.findMethodExact(
                sysPropClass,
                "getInt",
                String::class.java,
                Integer.TYPE
            )
            if (methodGetInt != null) {
                module.hook(methodGetInt).intercept { chain ->
                    val key = mockKey(chain) ?: return@intercept chain.proceed()
                    val def = (chain.getArg(1) as? Number)?.toInt() ?: 0

                    when (key) {
                        "ro.mi.os.version.code" -> {
                            logPropertyMock(module, key, "4")
                            4
                        }
                        "ro.miui.ui.version.code" -> {
                            val orig = (chain.proceed() as? Number)?.toInt() ?: def
                            if (orig <= 0) 15 else orig
                        }
                        else -> chain.proceed()
                    }
                }
                XposedUtils.log(module, "[HyperOS Unblock] Hooked SystemProperties.getInt(String, int)")
            }

            // getLong(String, long)
            val methodGetLong = XposedUtils.findMethodExact(
                sysPropClass,
                "getLong",
                String::class.java,
                java.lang.Long.TYPE
            )
            if (methodGetLong != null) {
                module.hook(methodGetLong).intercept { chain ->
                    val key = mockKey(chain) ?: return@intercept chain.proceed()
                    if (key == "ro.mi.os.version.code") {
                        logPropertyMock(module, key, "4")
                        4L
                    } else {
                        chain.proceed()
                    }
                }
                XposedUtils.log(module, "[HyperOS Unblock] Hooked SystemProperties.getLong(String, long)")
            }
        } catch (t: Throwable) {
            XposedUtils.logError(module, "Failed to hook SystemProperties", t)
        }
    }

    /**
     * The property key this read must answer with a mock, or null when the host value stands.
     * SystemProperties is read constantly, so the key filter runs before anything else.
     */
    private fun mockKey(chain: XposedInterface.Chain): String? {
        val key = chain.getArg(0) as? String
        return key?.takeIf { isMockedProperty(it) && ConfigManager.isOsVersionUnblockEnabled() }
    }

    /** Every property the mock answers starts with this prefix ("ro.mi.os.*", "ro.miui.ui.*"). */
    private fun isMockedProperty(key: String?): Boolean = key != null && key.startsWith("ro.mi")

    /** Fixed overrides for the three `ro.mi.os.*` properties; null keeps the host value. */
    private fun mockedString(key: String): String? = when (key) {
        "ro.mi.os.version.code" -> "4"
        "ro.mi.os.version.name" -> "OS4.0"
        "ro.mi.os.version.incremental" -> "OS4.0.1.0"
        else -> null
    }

    /**
     * MIUI-branding fallbacks, consulted only by get(String, String) and only when the host
     * reports nothing usable. [original] is `chain.proceed()`, called at most once.
     */
    private fun mockedMiuiString(key: String, original: () -> String?): String? = when (key) {
        "ro.miui.ui.version.code" ->
            original()?.takeUnless { it.isEmpty() || it == "0" } ?: "15"
        "ro.miui.ui.version.name" ->
            original()?.takeUnless { it.isEmpty() || it == "unknown" } ?: "V15"
        else -> null
    }

    private fun logPropertyMock(module: XposedInterface, key: String, mockVal: String) {
        if (!hasLoggedSysProp) {
            hasLoggedSysProp = true
            XposedUtils.logDebug(module) { "[HyperOS Unblock] SystemProperties.$key -> mock '$mockVal'" }
        }
    }

    /**
     * 2. Reset the cached "below OS 4" flag in case its class initialized
     *    before the SystemProperties mock took effect.
     */
    private fun patchVersionGate(module: XposedInterface, gateClass: Class<*>) {
        // The flag is cached for the process lifetime, so respect the switch here.
        if (!ConfigManager.isOsVersionUnblockEnabled()) return
        try {
            for (field in gateClass.declaredFields) {
                if (Modifier.isStatic(field.modifiers) && field.type == java.lang.Boolean.TYPE) {
                    field.isAccessible = true
                    val oldVal = field.getBoolean(null)
                    field.setBoolean(null, false)
                    XposedUtils.logDebug(module) { "[HyperOS Unblock] Patched ${gateClass.name}.${field.name} from $oldVal to false" }
                }
            }
        } catch (t: Throwable) {
            XposedUtils.logError(module, "Failed to patch ${gateClass.name}", t)
        }
    }

    /**
     * 3. Hook com.xiaomi.taiyi.sdk.common.AIVersion to ensure AI service compatibility.
     */
    private fun hookAiVersion(module: XposedInterface, classLoader: ClassLoader) {
        val aiVersionClass = XposedUtils.findClass("com.xiaomi.taiyi.sdk.common.AIVersion", classLoader)
            ?: return

        // isOS4Service(Context) -> return true
        hookAiVersionGetter(module, aiVersionClass, "isOS4Service") { chain ->
            if (!ConfigManager.isOsVersionUnblockEnabled()) return@hookAiVersionGetter chain.proceed()
            XposedUtils.logDebug(module) { "[HyperOS Unblock] AIVersion.isOS4Service() -> true" }
            true
        }

        // isServiceSupport(Context) -> return true
        hookAiVersionGetter(module, aiVersionClass, "isServiceSupport") { chain ->
            if (!ConfigManager.isOsVersionUnblockEnabled()) return@hookAiVersionGetter chain.proceed()
            XposedUtils.logDebug(module) { "[HyperOS Unblock] AIVersion.isServiceSupport() -> true" }
            true
        }

        // SERVICE_SDK_INT(Context) -> at least 200
        hookAiVersionGetter(module, aiVersionClass, "SERVICE_SDK_INT") { chain ->
            if (!ConfigManager.isOsVersionUnblockEnabled()) return@hookAiVersionGetter chain.proceed()
            val orig = (chain.proceed() as? Number)?.toInt() ?: -1
            if (orig < 200) 200 else orig
        }

        // SERVICE_SDK_NAME(Context) -> keep native value when available, otherwise provide a compatible fallback.
        hookAiVersionGetter(module, aiVersionClass, "SERVICE_SDK_NAME") { chain ->
            if (!ConfigManager.isOsVersionUnblockEnabled()) return@hookAiVersionGetter chain.proceed()
            (chain.proceed() as? String)?.takeIf { it.isNotBlank() }
                ?: "2.0.0-b2a69a6-260410-SNAPSHOT01"
        }
    }

    /**
     * Hooks one `AIVersion` getter; [handler] passes through with `chain.proceed()` when the
     * switch is off, so the guard stays next to the value it returns.
     */
    private fun hookAiVersionGetter(
        module: XposedInterface,
        aiVersionClass: Class<*>,
        name: String,
        handler: (XposedInterface.Chain) -> Any?
    ) {
        val target = XposedUtils.findMethodExact(aiVersionClass, name, Context::class.java) ?: return
        try {
            module.hook(target).intercept { chain -> handler(chain) }
            XposedUtils.log(module, "[HyperOS Unblock] Hooked AIVersion.$name(Context)")
        } catch (t: Throwable) {
            XposedUtils.logError(module, "Failed to hook AIVersion.$name", t)
        }
    }

    /**
     * 4. Hook DialogHostActivity to block OS_VERSION_UNSUPPORTED dialog if triggered.
     */
    private fun hookDialogHostActivity(module: XposedInterface, classLoader: ClassLoader) {
        val dialogHostClass = XposedUtils.findClass("com.mi.ime.dialog.DialogHostActivity", classLoader)
            ?: return
        val methodOnCreate = XposedUtils.findMethodExact(dialogHostClass, "onCreate", Bundle::class.java)
            ?: return
        try {
            module.hook(methodOnCreate).intercept { chain ->
                if (!ConfigManager.isOsVersionUnblockEnabled()) return@intercept chain.proceed()
                val activity = chain.getThisObject() as? Activity
                val dialogType = activity?.intent?.getStringExtra("dialog_type")
                if ("OS_VERSION_UNSUPPORTED" == dialogType) {
                    XposedUtils.logDebug(module) { "[HyperOS Unblock] Suppressed OS_VERSION_UNSUPPORTED DialogHostActivity" }
                    activity.finish()
                    return@intercept null
                }
                chain.proceed()
            }
            XposedUtils.log(module, "[HyperOS Unblock] Hooked DialogHostActivity.onCreate(Bundle)")
        } catch (t: Throwable) {
            XposedUtils.logError(module, "Failed to hook DialogHostActivity.onCreate", t)
        }
    }
}
