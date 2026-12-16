package io.mo.xatype.compat

import org.junit.Assert.*
import org.junit.Test

class LocalRepairTest {
    private var current = false
    private var missing = false
    private var enabled = true
    private var toggled = false
    private var restarted = false
    private var refreshWorks = true
    private var scopeChanged = false

    private val repair = LocalRepair("/new/base.apk", 204) { cmd ->
        when {
            cmd == "am get-current-user" -> "0"
            cmd == "pm path --user 0 io.mo.xatype" -> "package:/new/base.apk"
            "module disable" in cmd -> {
                assertTrue("trap restore EXIT" in cmd)
                assertTrue("module enable --user=0 io.mo.xatype" in cmd)
                assertTrue("module disable --user=0 io.mo.xatype" in cmd)
                toggled = true
                current = refreshWorks
                if (enabled) "enabled" else "unchanged"
            }
            "module show" in cmd && missing && !current ->
                """{"ok":false,"error":{"code":"MODULE_NOT_FOUND"}}"""
            "module show" in cmd -> {
                val path = if (current) "new" else "old"
                val version = if (current) 204 else 203
                """{"ok":true,"command":"module show","data":{"packageName":"io.mo.xatype",
                    "versionCode":$version,"apkPath":"/$path/base.apk","users":[{"userId":0,"enabled":$enabled}]}}"""
            }
            "scope list" in cmd -> {
                val phrase = if (scopeChanged && toggled) "other" else "com.miui.phrase"
                """{"ok":true,"command":"scope list","data":{"modulePackageName":"io.mo.xatype",
                   "scope":[{"userId":0,"packageName":"com.xiaomi.type"},{"userId":0,"packageName":"$phrase"}]}}"""
            }
            "force-stop" in cmd -> {
                assertTrue(current)
                assertTrue("force-stop --user 0 com.xiaomi.type" in cmd)
                assertTrue("force-stop --user 0 com.miui.phrase" in cmd)
                assertFalse("com.android.systemui" in cmd)
                restarted = true
                "restarted"
            }
            "content gettype" in cmd -> "Result: null"
            "--json status" in cmd -> """{"ok":true,"command":"status","data":{"versionCode":7954,"daemonRunning":true,
                        "developerMode":true,"safeMode":false}}"""
            else -> error(cmd)
        }
    }

    @Test fun currentBuildSkipsToggle() {
        current = true
        assertFalse(repair.repair { error("Unexpected approval") })
        assertFalse(toggled || restarted)
    }

    @Test fun respectsDisabledModule() {
        enabled = false
        assertThrows(IllegalStateException::class.java) { repair.repair { true } }
        assertFalse(toggled || restarted)
    }

    @Test fun cancelledBeforeToggle() {
        assertFalse(repair.repair { false })
        assertFalse(toggled)
    }

    @Test fun refreshThenRestart() {
        assertTrue(repair.repair { true })
        repair.restart()
        assertTrue(toggled && restarted)
    }

    @Test fun missingEntryStillRequiresAChange() {
        missing = true
        enabled = false
        assertThrows(IllegalStateException::class.java) { repair.repair { true } }
        assertFalse(restarted)
    }

    @Test fun missingRegistryEntryOn7954() {
        missing = true
        assertTrue(repair.repair { true })
        assertTrue(toggled)
    }

    @Test fun staleAfterEnableStopsBeforeRestart() {
        refreshWorks = false
        assertThrows(IllegalStateException::class.java) { repair.repair { true } }
        assertTrue(toggled && !restarted)
    }

    @Test fun scopeMismatchStopsBeforeRestart() {
        scopeChanged = true
        assertThrows(IllegalStateException::class.java) { repair.repair { true } }
        assertTrue(toggled && !restarted)
    }
}
