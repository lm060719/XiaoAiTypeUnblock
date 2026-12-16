package io.mo.xatype.compat

import org.json.JSONObject

/** Only the primary user's own module. Never edit framework files or change scope. */
internal class LocalRepair(
    private val apk: String,
    private val build: Int,
    private val shell: (String) -> String
) {
    class AuthorizationDenied : Exception()
    class Problem(message: String) : Exception(message)
    private companion object {
        const val PKG = "io.mo.xatype"
        const val CLI = "/data/adb/modules/zygisk_lsposed/lspctl"
        const val IME = "com.xiaomi.type"
        const val PHRASE = "com.miui.phrase"
    }

    private fun query(command: String, arguments: String = "", allowMissing: Boolean = false): JSONObject? {
        val response = JSONObject(shell("su -c 'timeout 10 $CLI --json $command $arguments'"))
        if (response.optJSONObject("error")?.optString("code") == "AUTH_DENIED") throw AuthorizationDenied()
        if (allowMissing && response.optJSONObject("error")?.optString("code") == "MODULE_NOT_FOUND") return null
        if (!response.optBoolean("ok") || response.getString("command") != command)
            throw Problem("LSPosed 拒绝操作，请检查调试授权、Root 和开发者模式")
        return response.getJSONObject("data")
    }

    private fun module(allowMissing: Boolean = false): JSONObject? {
        val data = query("module show", PKG, allowMissing) ?: return null
        check(data.getString("packageName") == PKG)
        val users = data.getJSONArray("users")
        check((0 until users.length()).any {
            val entry = users.getJSONObject(it)
            entry.getInt("userId") == 0 && entry.getBoolean("enabled")
        }) { "本模块未启用，已跳过修复" }
        return data
    }

    private fun scope(): Set<String> {
        val data = checkNotNull(query("scope list", "--user=0 $PKG"))
        check(data.getString("modulePackageName") == PKG)
        val items = data.getJSONArray("scope")
        val names = (0 until items.length()).map {
            val item = items.getJSONObject(it)
            check(item.getInt("userId") == 0)
            item.getString("packageName")
        }.toSet()
        check(IME in names && PHRASE in names) { "请在 LSPosed 检查输入法和剪贴板作用域" }
        return names
    }

    fun repair(approve: () -> Boolean): Boolean {
        check(shell("am get-current-user") == "0" && shell("pm path --user 0 $PKG") == "package:$apk") {
            "当前用户或安装路径不匹配，已停止修复"
        }
        val status = checkNotNull(query("status"))
        check(status.getInt("versionCode") == 7954 && status.getBoolean("daemonRunning") &&
            status.getBoolean("developerMode") && !status.getBoolean("safeMode")) {
            "需要 LSPosed 2.2.2 (7954) 开发者模式，且不能处于安全模式"
        }
        // 7954 can lose the APK registry entry during replacement while retaining
        // the user's enable flag. The disable response tells us whether to restore it.
        val previous = module(allowMissing = true)
        val before = previous?.let {
            val path = it.getString("apkPath")
            if (path == apk) return false
            check(path.isNotBlank() && it.getInt("versionCode") in 1..build)
            scope()
        }
        if (!approve()) return false
        val enable = "timeout 10 $CLI --json module enable --user=0 $PKG"
        val result = shell("""
            su -c '
            restore() { $enable || $enable; }
            reply=$(timeout 10 $CLI --json module disable --user=0 $PKG) || exit 2
            case "${'$'}reply" in
                *\"changed\":true*) trap restore EXIT ;;
                *) echo unchanged; exit 0 ;;
            esac
            restore || exit 3
            trap - EXIT
            '
        """.trimIndent())
        check(result != "unchanged") { "本模块未启用，已跳过修复" }
        val current = checkNotNull(module())
        check(current.getString("apkPath") == apk && current.getInt("versionCode") == build) {
            "框架仍未加载当前 APK，请在 LSPosed 中检查模块"
        }
        val after = scope()
        check(before == null || after == before) { "作用域已变化，请在 LSPosed 中检查" }
        return true
    }

    fun restart() {
        val script = io.mo.xatype.util.ImeRestartScript.build(0, listOf(PHRASE))
        check(shell("su -c '($script\n) && echo restarted'").lineSequence().last() == "restarted") {
            "模块已重新启用，请手动重启输入法"
        }
        // Resolve the provider MIME type without querying any clipboard data.
        shell("content gettype --uri content://miui.phrase/ --user 0")
    }
}
