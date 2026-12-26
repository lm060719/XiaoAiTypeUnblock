package io.mo.xatype.ui

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.MutableLiveData
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.language.LanguageCatalog
import io.mo.xatype.language.LanguagePack
import io.mo.xatype.language.LanguageStore
import java.util.concurrent.Executors

class LanguageActivity : SettingsActivity() {
    private lateinit var kit: SettingsKit
    private lateinit var body: LinearLayout
    private var importing: String? = null
    private val importPack = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pack = LanguageCatalog.all.firstOrNull { it.tag == importing }
        importing = null
        if (uri != null && pack != null) Install.start(applicationContext, pack, uri)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("importing", importing)
        outState.putBoolean("changed", changedSettings)
        super.onSaveInstanceState(outState)
    }

    private var changedSettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importing = savedInstanceState?.getString("importing")
        if (savedInstanceState?.getBoolean("changed") == true) markChanged()
        kit = SettingsKit(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.color(R.color.background_light))
        }
        val toolbar = Toolbar(this).apply {
            title = "多语言管理"
            setTitleTextColor(kit.color(R.color.text_primary))
            setBackgroundColor(kit.color(R.color.surface_light))
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(kit.color(R.color.text_primary))
            setNavigationContentDescription("返回")
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, MATCH_PARENT, kit.dp(56))
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = if (kit.miuiX) kit.dp(12) else kit.dimen(R.dimen.space_lg)
            setPadding(side, kit.dp(8), side, kit.dimen(R.dimen.space_xl))
        }
        root.addView(NestedScrollView(this).apply { addView(body) }, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::finish)
        Install.progress.observe(this) { status ->
            render(status)
            Install.message?.let {
                Toast.makeText(this, it, Toast.LENGTH_LONG).show()
                Install.message = null
            }
            if (Install.changed) {
                Install.changed = false
                markChanged()
            }
        }
    }

    private fun render(status: String?) {
        body.removeAllViews()
        for (pack in LanguageCatalog.all) {
            if (status != null && pack.tag != Install.active) continue
            val installed = LanguageStore.installed(this, pack)
            if (status != null) {
                kit.group(body, pack.label, listOf(kit.rowTitle(status).apply {
                    setPadding(kit.dp(18), kit.dp(20), kit.dp(18), kit.dp(20))
                }), first = true)
            } else if (installed) {
                kit.group(body, "已添加", listOf(
                    kit.switchRow(pack.label, LanguageStore.enabled(this, pack), R.drawable.ic_nav_keyboard) {
                        LanguageStore.setEnabled(this, pack, it)
                        changed()
                    }.view,
                    kit.navRow("删除语言包", value = kit.rowValue("%.1f MiB".format(java.util.Locale.ROOT, pack.size / 1048576.0))) {
                        EditorDialog(kit, "删除 ${pack.label}？", confirm = "删除", cancel = "取消",
                            destructive = true) {
                            if (pack.file(LanguageStore.directory(this)).delete()) {
                                changed()
                                render(null)
                            } else Toast.makeText(this, "删除失败", Toast.LENGTH_SHORT).show()
                        }.show()
                    }
                ), first = true)
            } else {
                kit.group(body, "可添加语言", listOf(
                    kit.navRow(pack.label, R.drawable.ic_nav_keyboard, value = kit.rowValue("下载")) {
                        EditorDialog(kit, "下载 ${pack.label}？", message = "下载约 92 MiB，安装时请预留 240 MiB 空间。",
                            confirm = "下载", cancel = "取消") {
                            Install.start(applicationContext, pack, null)
                        }.show()
                    },
                    kit.navRow("从文件导入", R.drawable.ic_shape_import) {
                        importing = pack.tag
                        importPack.launch(arrayOf("*/*"))
                    }
                ), first = true)
            }
        }
        kit.group(body, "日语", listOf(
            kit.navRow("罗马字 26 键", R.drawable.ic_nav_keyboard) {
                InfoSheet.show(this, "日语输入", SettingsKit.Detail(
                    "启用后重启输入法，在小爱键盘选择面板中选择「日本語」。",
                    listOf("输入 nihongo，点选「日本語」「にほんご」或「ニホンゴ」。",
                        "空格确认首选，退格撤销上一次按键。", "输入 nn 表示「ん」，双写辅音输入促音，例如 gakkou → 学校。")))
            },
            kit.navRow("词典与许可", value = kit.rowValue("Mozc")) {
                val notice = assets.open("languages/mozc-notices.txt").bufferedReader().use { it.readText() }
                InfoSheet.show(this, "Mozc dictionary_oss", SettingsKit.Detail(notice))
            }
        ))
    }

    private fun markChanged() {
        changedSettings = true
        setResult(RESULT_OK)
    }

    private fun changed() {
        markChanged()
        contentResolver.notifyChange(ConfigManager.CONFIG_URI, null)
    }

    /** Single writer survives rotation and never retains an Activity. */
    private object Install {
        var active: String? = null
        val progress = MutableLiveData<String?>(null)
        private val worker = Executors.newSingleThreadExecutor()
        @Volatile var message: String? = null
        @Volatile var changed = false

        fun start(context: Context, pack: LanguagePack, uri: Uri?) {
            if (progress.value != null) return
            active = pack.tag
            progress.value = "正在准备语言包"
            worker.execute {
                message = runCatching {
                    val directory = LanguageStore.directory(context)
                    if (uri == null) pack.download(directory) { progress.postValue(it) }
                    else {
                        checkNotNull(context.contentResolver.openInputStream(uri)).use { pack.install(directory, it) }
                        pack.clearDownload(directory)
                    }
                    LanguageStore.setEnabled(context, pack, true)
                    changed = true
                    context.contentResolver.notifyChange(ConfigManager.CONFIG_URI, null)
                    "已添加 ${pack.label}，请重启输入法"
                }.getOrElse { it.message ?: "安装失败，请重试" }
                progress.postValue(null)
            }
        }
    }
}
