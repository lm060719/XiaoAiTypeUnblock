package io.mo.xatype.dict

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class MigrationEdition(val packageName: String, val label: String) {
    fun installed(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

/** Read-only access to known dictionary paths in the selected app's Android user directory. */
internal class MigrationSourceFiles(context: Context, packageName: String, private val label: String) {
    class ReadError(message: String, val missing: Boolean) : IllegalStateException(message)

    private val directories: List<String>

    val applicationInfo = try {
        context.packageManager.getApplicationInfo(packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        error("当前 Android 用户未安装$label")
    }

    init {
        val dir = checkNotNull(applicationInfo.dataDir)
        check(dir.matches(Regex("/data/(?:user/[0-9]+|data)/${Regex.escape(packageName)}"))) {
            "${label}数据目录不受支持"
        }
        directories = if (dir.startsWith("/data/user/0/")) listOf(dir, "/data/data/$packageName") else listOf(dir)
    }

    fun <T> locate(probe: (String, List<String>) -> T): T {
        var firstError: ReadError? = null
        for (options in listOf(emptyList(), listOf("-M"), listOf("-mm"))) {
            for (dir in directories) {
                try {
                    return probe(dir, options)
                } catch (e: ReadError) {
                    if (firstError == null) firstError = e
                    if (options.isEmpty() && !e.missing) throw e
                }
            }
        }
        throw checkNotNull(firstError)
    }

    fun read(command: String, limit: Int, options: List<String>, missingMessage: String): ByteArray {
        val process = try {
            ProcessBuilder(listOf("su") + options + listOf("-c", command)).redirectErrorStream(true).start()
        } catch (_: IOException) {
            error("需要 Root 权限读取${label}的本地词库")
        }
        val timeout = watchdog.schedule({ process.destroyForcibly() }, 20, TimeUnit.SECONDS)
        try {
            val out = ByteArrayOutputStream()
            process.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(count <= limit - out.size()) { "${label}词库文件超出读取范围" }
                    out.write(buffer, 0, count)
                }
            }
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) {
                val diagnostic = out.toString("UTF-8")
                val missing = "No such file" in diagnostic
                Log.w("XatypeDictionary", "Root dictionary read failed for $label")
                throw ReadError(when {
                    missing -> missingMessage
                    "Permission denied" in diagnostic -> "请在 Root 管理器中授权本模块读取${label}词库"
                    else -> "无法读取${label}词库，请检查 Root 授权后重试"
                }, missing)
            }
            return out.toByteArray()
        } finally {
            timeout.cancel(false)
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private companion object {
        val watchdog = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "xatype-dictionary-root-timeout").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}
