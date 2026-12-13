package io.mo.xatype.config

import android.content.Context
import io.mo.xatype.XiaoAiTypeModule
import io.mo.xatype.util.XposedUtils
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Host-only files. Never use a plug-in's storage or a public/external directory. */
internal class ImeRuntimeCache(val root: File) {
    val themeDirectory get() = File(root, "theme-v1")
    val keyboards get() = File(root, "keyboards-v1")
    private val globals = File(root, "settings-v1.json")
    private val pending = File(root, "pending-side.json")

    fun settings(): Map<String, Any?>? = readJson(globals)?.let { json ->
        runCatching {
            val data = json.getString("data")
            check(json.getString("sha256") == digest(data.toByteArray()))
            val obj = JSONObject(data)
            val raw = globalKeys.associateWith { obj.opt(it) }
            ConfigSchema.normalize(raw).filterKeys(globalKeys::contains)
        }.getOrNull()
    }

    fun saveSettings(values: Map<String, Any?>) {
        val data = JSONObject()
        for (key in globalKeys) values[key]?.let { data.put(key, it) }
        val text = data.toString()
        saveJson(globals, JSONObject().put("sha256", digest(text.toByteArray())).put("data", text))
    }

    data class Side(val side: Int, val last: Int) {
        init { require(side in 0..2 && last in 1..2) }
        fun applyTo(values: Map<String, Any?>) = values + mapOf(
            ConfigManager.KEY_ONE_HAND_SIDE to side, ConfigManager.KEY_ONE_HAND_LAST_SIDE to last)
    }

    fun pendingSide(): Side? = readJson(pending)?.let {
        runCatching { Side(it.getInt("side"), it.getInt("last")) }.getOrNull()
    }

    fun queueSide(change: Side) {
        saveJson(pending, JSONObject().put("side", change.side).put("last", change.last))
    }

    fun clearSide() { pending.delete() }

    companion object {
        // Profile fields and the switches that activate them are committed with their images.
        private val globalKeys by lazy {
            ConfigSchema.entries.filter { it.scope == ConfigSchema.Scope.GLOBAL }
                .map { it.key }.toSet() - setOf(ConfigManager.KEY_STYLE_ENABLED, ConfigManager.KEY_SCRIM_ENABLED)
        }

        fun forIme(context: Context): ImeRuntimeCache {
            val app = context.applicationContext ?: context
            val host = if (app.packageName == XiaoAiTypeModule.TARGET_PACKAGE && !app.isDeviceProtectedStorage)
                app else checkNotNull(XposedUtils.currentApplication())
            check(host.packageName == XiaoAiTypeModule.TARGET_PACKAGE && !host.isDeviceProtectedStorage)
            return ImeRuntimeCache(File(host.noBackupFilesDir, "xatype"))
        }

        fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

        fun readJson(file: File): JSONObject? = runCatching {
            if (!file.isFile || file.length() !in 1..MAX_JSON_BYTES) return null
            JSONObject(file.readText())
        }.getOrNull()

        fun saveJson(file: File, json: JSONObject) {
            val bytes = json.toString().toByteArray()
            require(bytes.size <= MAX_JSON_BYTES)
            if (file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)) return
            write(file, bytes)
        }

        private const val MAX_JSON_BYTES = 4 * 1024 * 1024
        fun write(file: File, data: ByteArray) {
            val directory = checkNotNull(file.parentFile)
            check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
            val tmp = File.createTempFile("pending-", ".tmp", directory)
            try {
                tmp.outputStream().use { it.write(data); it.fd.sync() }
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                tmp.delete()
            }
        }
    }
}
