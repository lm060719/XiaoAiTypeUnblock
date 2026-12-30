package io.mo.xatype.ui

import android.net.Uri
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.ExtensionStore
import io.mo.xatype.keyboard.PersonalDictionary
import io.mo.xatype.keyboard.PersonalDictionary.Entry
import io.mo.xatype.keyboard.ShortcutText
import java.util.concurrent.Executors

internal class ShortcutFiles(
    private val activity: PersonalDictionaryActivity,
    private val personal: () -> List<Entry>,
    private val savePersonal: (List<Entry>) -> Boolean
) {
    companion object {
        private val worker = Executors.newSingleThreadExecutor()
    }

    // Separate registrations keep the destination and merge policy across picker recreation.
    private fun picker(extended: Boolean, replace: Boolean) =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) preview(uri, extended, replace)
        }

    private val mergePersonal = picker(false, false)
    private val replacePersonal = picker(false, true)
    private val mergeTable = picker(true, false)
    private val replaceTable = picker(true, true)

    private fun exporter(extended: Boolean) =
        activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri == null) return@registerForActivityResult
            val current = personal()
            background({
                val rows = if (extended) ExtensionStore.read(activity) else current
                require(rows.isNotEmpty()) { "没有可导出的词条" }
                checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use {
                    ShortcutText.write(it, rows)
                }
                rows.size
            }) { toast("已导出 $it 条") }
        }

    private val personalExport = exporter(false)
    private val tableExport = exporter(true)

    fun export(extended: Boolean) {
        if (extended) tableExport.launch("扩展码表.txt")
        else if (personal().isEmpty()) toast("没有可导出的词条")
        else personalExport.launch("个人字典.txt")
    }

    fun choose(extended: Boolean) {
        val target = if (extended) "扩展码表（最多 10 万条）" else "个人字典（最多 500 条）"
        AlertDialog.Builder(activity).setTitle("导入$target")
            .setMessage("选择 UTF-8 文本（最多 8 MB），每行一条，如 xm 小米17 或 xm,1=小米17。\n\n合并会保留原词条并跳过重复项。覆盖会替换全部原词条。选择文件后可预览。")
            .setPositiveButton("合并") { _, _ ->
                (if (extended) mergeTable else mergePersonal).launch(arrayOf("*/*"))
            }.setNeutralButton("覆盖") { _, _ ->
                (if (extended) replaceTable else replacePersonal).launch(arrayOf("*/*"))
            }.setNegativeButton("取消", null).show()
    }

    private fun preview(uri: Uri, extended: Boolean, replace: Boolean) {
        val current = personal()
        background({
            val base = when {
                replace -> emptyList()
                extended -> ExtensionStore.read(activity)
                else -> current
            }
            checkNotNull(activity.contentResolver.openInputStream(uri)).use {
                ShortcutText.parse(it, base, if (extended) ShortcutText.MAX_ROWS else PersonalDictionary.MAX_ENTRIES)
            }
        }) { preview ->
            val target = if (extended) "扩展码表" else "个人字典"
            val action = if (replace) "覆盖" else "合并"
            val summary = buildString {
                if (replace) appendLine("将替换${target}中的全部原词条。")
                appendLine("导入 ${preview.added} 条，重复 ${preview.duplicates} 条，完成后共 ${preview.rows.size} 条。")
                preview.firstError?.let { appendLine("跳过 ${preview.invalid} 行，首个格式错误在第 $it 行。") }
                preview.rows.takeLast(preview.added.coerceAtMost(3)).forEach {
                    appendLine("${it.shortcut} → ${it.phrase.take(32)}")
                }
            }
            val dialog = AlertDialog.Builder(activity).setTitle("$action$target").setMessage(summary)
                .setNegativeButton("取消", null)
            if (preview.added > 0) dialog.setPositiveButton("确认$action") { _, _ ->
                if (extended) saveTable(preview.rows)
                else if (savePersonal(preview.rows)) toast("已保存，重启输入法后生效")
            }
            dialog.show()
        }
    }

    private fun saveTable(rows: List<Entry>) {
        background({ ExtensionStore.save(activity, rows) }) {
            activity.contentResolver.notifyChange(ConfigManager.CONFIG_URI, null)
            toast("扩展码表现有 ${rows.size} 条，重启输入法后生效")
        }
    }

    fun manage(kit: SettingsKit) {
        val prefs = ConfigManager.getLocalPrefs(activity)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(12))
        }
        val dialog = AlertDialog.Builder(activity).setTitle("扩展码表")
            .setView(ScrollView(activity).apply { addView(content) }).setPositiveButton("完成", null).create()
        fun toggle(title: String, key: String, summary: String) =
            kit.switchRow(title, prefs.getBoolean(key, false), summary = summary) {
                prefs.edit().putBoolean(key, it).apply()
            }.view
        kit.group(content, null, listOf(
            toggle("启用扩展码表", ConfigManager.KEY_EXTENSION_TABLE, "独立于个人字典，支持 26 键全拼。修改后请重启输入法。"),
            toggle("双拼辅助码", ConfigManager.KEY_EXTENSION_SHUANGPIN, "启用扩展码表后，也在 26 键双拼下匹配完整编码。"),
            kit.navRow("导入码表") { dialog.dismiss(); choose(true) },
            kit.navRow("导出码表") { dialog.dismiss(); export(true) },
            kit.navRow("清空码表") {
                AlertDialog.Builder(activity).setTitle("清空扩展码表？")
                    .setMessage("全部扩展词条将被删除，个人字典保持不变。")
                    .setNegativeButton("取消", null).setPositiveButton("清空") { _, _ ->
                        dialog.dismiss()
                        saveTable(emptyList())
                    }.show()
            }
        ))
        dialog.show()
    }

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    private fun <T> background(task: () -> T, done: (T) -> Unit) {
        val progress = AlertDialog.Builder(activity).setMessage("正在处理词条…").setCancelable(false).show()
        worker.execute {
            val result = runCatching(task)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                progress.dismiss()
                result.fold(done) {
                    toast(when (it) {
                        is java.nio.charset.CharacterCodingException -> "文件编码错误，请使用 UTF-8"
                        is IllegalArgumentException -> it.message ?: "词条格式错误"
                        else -> "读写失败，请检查文件和可用空间"
                    })
                }
            }
        }
    }
}
