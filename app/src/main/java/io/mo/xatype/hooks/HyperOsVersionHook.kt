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

    /** The one place the faked HyperOS 4 identity lives; every overload answers from here. */
    private const val PROP_OS_VERSION_CODE = "ro.mi.os.version.code"
    private const val PROP_OS_VERSION_NAME = "ro.mi.os.version.name"
    private const val PROP_OS_VERSION_INCREMENTAL = "ro.mi.os.version.incremental"
    private const val PROP_MIUI_VERSION_CODE = "ro.miui.ui.version.code"
    private const val PROP_MIUI_VERSION_NAME = "ro.miui.ui.version.name"

    private const val MOCK_OS_VERSION_CODE = "4"
    private const val MOCK_OS_VERSION_NAME = "OS4.0"
    private const val MOCK_OS_VERSION_INCREMENTAL = "OS4.0.1.0"
    private const val MOCK_MIUI_VERSION_CODE = "15"
    private const val MOCK_MIUI_VERSION_NAME = "V15"

    /** [MOCK_OS_VERSION_CODE] / [MOCK_MIUI_VERSION_CODE] seen through the numeric overloads. */
    private val MOCK_OS_VERSION_CODE_INT = MOCK_OS_VERSION_CODE.toInt()
    private val MOCK_OS_VERSION_CODE_LONG = MOCK_OS_VERSION_CODE.toLong()
    private val MOCK_MIUI_VERSION_CODE_INT = MOCK_MIUI_VERSION_CODE.toInt()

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

                    when (key) {
                        PROP_OS_VERSION_CODE -> MOCK_OS_VERSION_CODE_INT
                        // getInt returns a primitive, so the caller's default argument never has
                        // to stand in for a null result; reading it was dead work on every call.
                        PROP_MIUI_VERSION_CODE -> {
                            val orig = (chain.proceed() as? Number)?.toInt() ?: 0
                            if (orig <= 0) MOCK_MIUI_VERSION_CODE_INT else orig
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
                    if (key == PROP_OS_VERSION_CODE) {
                        MOCK_OS_VERSION_CODE_LONG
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
        PROP_OS_VERSION_CODE -> MOCK_OS_VERSION_CODE
        PROP_OS_VERSION_NAME -> MOCK_OS_VERSION_NAME
        PROP_OS_VERSION_INCREMENTAL -> MOCK_OS_VERSION_INCREMENTAL
        else -> null
    }

    /**
     * MIUI-branding fallbacks, consulted only by get(String, String) and only when the host
     * reports nothing usable. [original] is `chain.proceed()`, called at most once.
     */
    private fun mockedMiuiString(key: String, original: () -> String?): String? = when (key) {
        PROP_MIUI_VERSION_CODE ->
            original()?.takeUnless { it.isEmpty() || it == "0" } ?: MOCK_MIUI_VERSION_CODE
        PROP_MIUI_VERSION_NAME ->
            original()?.takeUnless { it.isEmpty() || it == "unknown" } ?: MOCK_MIUI_VERSION_NAME
        else -> null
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
                    field.setBoolean(null, false)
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
            true
        }

        // isServiceSupport(Context) -> return true
        hookAiVersionGetter(module, aiVersionClass, "isServiceSupport") { chain ->
            if (!ConfigManager.isOsVersionUnblockEnabled()) return@hookAiVersionGetter chain.proceed()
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
