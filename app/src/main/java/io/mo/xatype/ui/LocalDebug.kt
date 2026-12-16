package io.mo.xatype.ui

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.mo.xatype.BuildConfig
import io.mo.xatype.compat.LocalRepair
import io.mo.xatype.compat.RepairRequest
import io.mo.xatype.config.ConfigManager
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Opt-in, short-lived connections to the local Android wireless debugging server only. */
internal object LocalDebug {
    private const val ALIAS = "xatype-local-wireless-tls"
    private const val PAIRED = "local_debug_paired"
    private const val PORT = "local_debug_port"
    private const val ATTEMPT = "last_local_repair"
    private val lock = Mutex()
    private fun prefs(context: Context) = context.getSharedPreferences("local_repair", Context.MODE_PRIVATE)
    fun paired(context: Context) = prefs(context).getBoolean(PAIRED, false)
    fun port(context: Context) = prefs(context).getInt(PORT, 0)
    fun updatePort(context: Context, port: Int) = prefs(context).edit().putInt(PORT, port).apply()
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private class Client(store: KeyStore) : AbsAdbConnectionManager() {
        private val key = store.getKey(ALIAS, null) as PrivateKey
        private val cert = checkNotNull(store.getCertificate(ALIAS))
        init {
            setHostAddress("127.0.0.1")
            setApi(Build.VERSION.SDK_INT)
            setTimeout(6, TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)
        }
        override fun getPrivateKey() = key
        override fun getCertificate() = cert
        override fun getDeviceName() = "XiaoAiTypeUnblock"

        fun runFixed(command: String): String {
            // ADB may signal peer close either as EOF or as an IOException.
            val suffix = "__XATYPE_END__"
            val output = StringBuilder()
            openStream("shell:$command\necho $suffix").use { stream ->
                val input = stream.openInputStream().bufferedReader()
                while (output.length < 32768) {
                    val line = input.readLine() ?: break
                    if (line == suffix) return output.toString().trim()
                    output.appendLine(line)
                }
            }
            throw IOException("Incomplete ADB response")
        }
    }

    suspend fun pair(context: Context, port: Int, code: String, connectPort: Int) = withContext(Dispatchers.IO) {
        require(port in 1024..65535 && code.matches(Regex("[0-9]{6}")))
        require(connectPort == 0 || connectPort in 1024..65535)
        lock.withLock {
            val store = keys()
            // Remove the unused key from the initial test build.
            if (store.containsAlias("xatype-local-wireless")) store.deleteEntry("xatype-local-wireless")
            if (!store.containsAlias(ALIAS)) {
                val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
                generator.initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    // Conscrypt signs the already padded TLS digest via an RSA cipher.
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                        KeyProperties.SIGNATURE_PADDING_RSA_PSS).build())
                generator.generateKeyPair()
            }
            check(Client(store).pair(port, code))
            prefs(context).edit().putBoolean(PAIRED, true).putInt(PORT, connectPort).apply()
        }
    }

    suspend fun forget(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            keys().deleteEntry(ALIAS)
            prefs(context).edit().clear().apply()
        }
    }

    private fun deviceCommand(command: String): String {
        // Even the foreground-user check requires a privileged caller.
        val script = if (command.startsWith("su -c '") && command.endsWith("'"))
            command.removePrefix("su -c '").dropLast(1) else command
        val process = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        process.outputStream.close()
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }
        if (process.waitFor() != 0 && !output.startsWith("{")) {
            throw LocalRepair.Problem("无法执行本机命令，请检查 Root 授权和 LSPosed 版本")
        }
        return output
    }

    private fun tlsPort(context: Context): Int {
        val local = runCatching {
            deviceCommand("su -c 'dumpsys adb | grep -E ^[[:space:]]*tls_port= | head -1'")
                .substringAfter("tls_port=").trim().toIntOrNull()
        }.getOrNull()
        return local?.takeIf { it in 1024..65535 } ?: port(context)
    }

    suspend fun repair(context: Context, stamp: String, ticket: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val settings = prefs(context)
            if (settings.getString(ATTEMPT, null) == stamp) return@withLock false
            fun attempt(shell: (String) -> String): Boolean {
                val repair = LocalRepair(context.applicationInfo.sourceDir, BuildConfig.VERSION_CODE, shell)
                val changed = repair.repair {
                    ConfigManager.getLocalPrefs(context).getBoolean(ModuleReload.KEY, false) &&
                        RepairRequest.claim(ticket) && settings.edit().putString(ATTEMPT, stamp).commit()
                }
                if (changed) repair.restart()
                return changed
            }
            try {
                return@withLock attempt(::deviceCommand)
            } catch (e: LocalRepair.AuthorizationDenied) {
                android.util.Log.i("XatypeRepair", "LSPosed declined direct Root access")
                if (!paired(context) || Build.VERSION.SDK_INT < 30) throw e
            }
            val port = tlsPort(context)
            check(port in 1024..65535) { "请打开无线调试，或在本机配对中填写当前连接端口" }
            val client = Client(keys())
            try {
                check(client.connect(port)) { "无线调试未连接，请核对连接端口" }
                attempt(client::runFixed)
            } finally {
                runCatching { client.disconnect() }
            }
        }
    }
}
