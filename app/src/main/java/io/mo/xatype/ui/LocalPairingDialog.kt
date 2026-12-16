package io.mo.xatype.ui

import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import io.mo.xatype.config.ConfigManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun MainActivity.showLocalPairing(kit: SettingsKit) {
    val paired = LocalDebug.paired(this)
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val inset = kit.dp(18)
        setPadding(inset, 0, inset, 0)
    }
    fun field(title: String, secret: Boolean = false) = kit.editorInput().apply {
        hint = title
        contentDescription = title
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_NUMBER or if (secret) InputType.TYPE_NUMBER_VARIATION_PASSWORD else 0
        filters = arrayOf(InputFilter.LengthFilter(if (secret) 6 else 5))
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(8) })
    }
    val pairing = field("配对端口")
    val code = field("6 位配对码", true)
    val port = field("连接端口（留空自动获取）")
    LocalDebug.port(this).takeIf { it > 0 }?.let { port.setText(it.toString()) }
    val dialog = EditorDialog(kit, "本机无线调试配对", body,
        message = "将系统开发者选项与此页分屏。打开无线调试，点「使用配对码配对设备」，输入弹窗中的端口和配对码。连接端口在无线调试主页。\n\n仅连接本机。需授权无线调试和 Root，并开启 LSPosed 2.2.2 (7954) 开发者模式。" +
            if (paired) "\n已配对。前两项留空可只更新连接端口。" else "",
        confirm = if (paired) "保存" else "配对", cancel = "取消")
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.positive.setOnClickListener {
        val pairingPort = pairing.text.toString().toIntOrNull()
        val digits = code.text.toString()
        val connectPort = if (port.text.isNullOrEmpty()) 0 else port.text.toString().toIntOrNull() ?: -1
        val updating = paired && pairing.text.isNullOrEmpty() && digits.isEmpty()
        if (!updating && (pairingPort ?: 0) !in 1024..65535) {
            pairing.error = "请填写配对弹窗里的端口"
        } else if (!updating && !digits.matches(Regex("[0-9]{6}"))) {
            code.error = "请输入 6 位数字"
        } else if (connectPort != 0 && (connectPort !in 1024..65535 || connectPort == pairingPort)) {
            port.error = "请使用无线调试主页的连接端口，或留空"
        } else {
            code.text?.clear()
            dialog.positive.isEnabled = false
            dialog.positive.text = "连接中…"
            dialog.setCancelable(false)
            lifecycleScope.launch {
                try {
                    if (updating) LocalDebug.updatePort(this@showLocalPairing, connectPort)
                    else LocalDebug.pair(applicationContext, checkNotNull(pairingPort), digits, connectPort)
                    dialog.dismiss()
                    val enabled = ConfigManager.getLocalPrefs(this@showLocalPairing).getBoolean(ModuleReload.KEY, false)
                    Toast.makeText(applicationContext, if (enabled) "已保存本机配对设置" else "已配对，请开启自动修复旧版模块缓存",
                        Toast.LENGTH_LONG).show()
                    recreate()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("XatypeRepair", "Pairing failed: ${e.javaClass.simpleName}")
                    dialog.setCancelable(true)
                    dialog.positive.isEnabled = true
                    dialog.positive.text = "重试"
                    code.error = "配对失败，请检查端口并获取新配对码"
                }
            }
        }
    }
    if (paired) dialog.removeAction("删除本机配对密钥") {
        lifecycleScope.launch {
            LocalDebug.forget(applicationContext)
            Toast.makeText(applicationContext, "已删除密钥。请在系统无线调试中忘记对应设备", Toast.LENGTH_LONG).show()
            recreate()
        }
    }
    dialog.show()
}
