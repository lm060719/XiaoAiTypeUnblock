package io.mo.xatype.ui

import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.Toolbar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.NestedScrollView
import io.mo.xatype.R
import io.mo.xatype.dict.OnlineDictApplier
import io.mo.xatype.dict.OnlineDictClient
import io.mo.xatype.dict.OnlineDictSource
import io.mo.xatype.dict.OnlineDictStore
import io.mo.xatype.dict.RimeWordExtractor
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Online word list: choose one of two Rime projects, check for updates, download and queue the
 * import. The keyboard applies the queued list the next time its engine starts.
 */
class OnlineDictActivity : SettingsActivity() {
    private lateinit var kit: SettingsKit
    private lateinit var body: LinearLayout
    private val worker = Executors.newSingleThreadExecutor()
    private val cancelled = AtomicBoolean(false)
    private var busyMessage: String? = null
    private var busyProgress: Int? = null
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var statusProgress: ProgressBar
    private val statusListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!isDestroyed && ::statusProgress.isInitialized) {
            when (key) {
                OnlineDictStore.HOST_RUNNING, OnlineDictStore.HOST_REVISION -> render()
                OnlineDictStore.HOST_TIME -> refreshStatus()
            }
        }
    }
    private var checkedThisVisit = false
    private var importSource: OnlineDictSource? = null
    private var pickingFiles = false
    private val openFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pickingFiles = false
        val source = importSource
        importSource = null
        if (uris.isNotEmpty() && source != null) importLocal(source, uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importSource = OnlineDictSource.byId(savedInstanceState?.getString("import_source"))
        pickingFiles = savedInstanceState?.getBoolean("picking_files") ?: false
        kit = SettingsKit(this)
        val style = ShapeUiStyle(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.color(R.color.background_light))
        }
        val toolbar = Toolbar(this).apply {
            title = "在线词库"
            setTitleTextColor(style.primary)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            navigationIcon?.setTint(style.primary)
            setNavigationContentDescription("返回")
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, style.dp(ShapeUiStyle.BUTTON)))
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_xl))
        }
        root.addView(NestedScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::finish)
        render()
    }

    override fun onStart() {
        super.onStart()
        OnlineDictStore.prefs(this).registerOnSharedPreferenceChangeListener(statusListener)
    }

    override fun onStop() {
        OnlineDictStore.prefs(this).unregisterOnSharedPreferenceChangeListener(statusListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::body.isInitialized && busyMessage == null) render()
        maybeAutoCheck()
    }

    override fun onDestroy() {
        cancelled.set(true)
        worker.shutdown()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("import_source", importSource?.id)
        outState.putBoolean("picking_files", pickingFiles)
        super.onSaveInstanceState(outState)
    }

    // ------------------------------------------------------------------ rendering

    private fun render() {
        val state = OnlineDictStore.snapshot(this)
        val current = OnlineDictSource.byId(state.getString(OnlineDictStore.SOURCE))
        body.removeAllViews()

        val busy = busyMessage != null
        kit.group(body, null, listOf(statusRow(state, current)))
        val sources = OnlineDictSource.entries
        val sourceRows = mutableListOf<View>(kit.choiceRow("词库来源", R.drawable.ic_text_fields,
            "选择在线词库的来源", sources.map { it.title }, { sources.indexOf(current) }, enabled = !busy) { index ->
            if (busyMessage == null) confirmSwitch(sources[index], current)
        })
        sourceRows += kit.choiceRow("手动导入词库", R.drawable.ic_shape_import, "从设备存储选择词库文件",
            sources.map { it.title }, { -1 }, enabled = !busy && !pickingFiles, emptyLabel = "选择来源",
            detail = SettingsKit.Detail("从设备存储选择雾凇拼音或万象拼音词库，无需连接 GitHub。",
                notes = listOf("支持上游 ZIP 词库包或 UTF-8 .dict.yaml 文件，可多选词表合并导入。",
                    "ZIP 中提取雾凇的 base、ext 或万象的 jichu 词表；其他压缩格式请先解压。",
                    "导入成功后替换上次导入的词，并关闭自动在线更新；重启输入法生效。"))) { index ->
            if (!busy && !pickingFiles) confirmLocalSource(sources[index])
        }
        kit.group(body, null, sourceRows).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = kit.dimen(R.dimen.space_lg)
        }

        val rows = ArrayList<View>()
        if (current != null) {
            val latest = state.getString(OnlineDictStore.LATEST_VERSION).orEmpty()
            val installed = state.getString(OnlineDictStore.VERSION).orEmpty()
            val hasUpdate = latest.isNotEmpty() && latest != installed
            rows += kit.navRow(if (hasUpdate) "下载并导入更新" else "检查更新",
                R.drawable.ic_restart) {
                if (busy) return@navRow
                if (hasUpdate) install(current) else checkNow(current, manual = true)
            }
            if (!pending(state) && !state.containsKey(OnlineDictStore.IMPORT_LIMIT)) {
                rows += kit.navRow("重新导入以补足词条", R.drawable.ic_shape_import) {
                    if (busy) return@navRow
                    if (state.getBoolean(OnlineDictStore.LOCAL)) confirmLocalSource(current) else install(current)
                }
            } else if (!pending(state) && state.getInt(OnlineDictStore.HOST_IMPORTED) == 0 &&
                state.getString(OnlineDictStore.HOST_STATUS).orEmpty().isNotEmpty() && OnlineDictStore.hasWords(this)) {
                rows += kit.navRow("重新导入", R.drawable.ic_shape_import) {
                    if (busy) return@navRow
                    runCatching { OnlineDictStore.requeue(this) }.onFailure { toast(it.message ?: "无法保存导入请求") }
                    render()
                }
            }
            rows += kit.navRow("清除导入的词", R.drawable.ic_shape_restore) {
                if (!busy) confirmClear()
            }
        }
        val cap = state.getInt(OnlineDictStore.MAX_WORDS)
        val caps = OnlineDictStore.CAPS
        rows += kit.choiceRow("词条数量上限", R.drawable.ic_text_fields, "仅计算新增词条，重新导入后生效",
            caps.map { "$it 条" }, { caps.indexOf(cap) }, enabled = !busy) { index ->
            if (caps[index] != cap) changeCap(caps[index], current)
        }
        rows += kit.switchRow("打开页面时自动更新",
            state.getBoolean(OnlineDictStore.AUTO_UPDATE), R.drawable.ic_restart) { value ->
            runCatching { OnlineDictStore.setAutoUpdate(this, value) }
                .onFailure { toast(it.message ?: "无法保存设置") }
            if (value) maybeAutoCheck()
        }.view
        kit.group(body, "更新与管理", rows)

        if (pending(state)) {
            kit.group(body, null, listOf(kit.navRow(getString(R.string.restart_to_apply), R.drawable.ic_restart) {
                ImeRestarter.restart(this) { if (!isDestroyed) render() }
            })).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = kit.dimen(R.dimen.space_lg)
            }
        }
    }

    private fun pending(state: Bundle) = state.getLong(OnlineDictStore.REVISION) > 0 &&
        state.getLong(OnlineDictStore.HOST_REVISION) != state.getLong(OnlineDictStore.REVISION)

    private fun statusRow(state: Bundle, current: OnlineDictSource?): View {
        val row = kit.row().apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            val pad = kit.dimen(R.dimen.settings_row_padding)
            setPadding(pad, pad, pad, pad)
            isClickable = false
            isFocusable = false
            foreground = null
        }
        statusTitle = kit.resourceLabel("", R.dimen.settings_title_size, R.color.text_primary, bold = true)
        statusDetail = kit.resourceLabel("", R.dimen.settings_description_size, R.color.text_secondary)
        statusProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(kit.color(R.color.primary))
            indeterminateTintList = progressTintList
            progressBackgroundTintList = ColorStateList.valueOf(kit.color(R.color.card_stroke))
        }
        row.addView(statusTitle, LinearLayout.LayoutParams(-1, -2))
        row.addView(statusDetail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dimen(R.dimen.space_xs) })
        row.addView(statusProgress, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.space_lg)).apply {
            topMargin = kit.dimen(R.dimen.space_sm)
        })
        updateStatus(state, current)
        return row
    }

    private fun refreshStatus() {
        val state = OnlineDictStore.snapshot(this)
        updateStatus(state, OnlineDictSource.byId(state.getString(OnlineDictStore.SOURCE)))
    }

    private fun updateStatus(state: Bundle, current: OnlineDictSource?) {
        val title: String
        val lines = ArrayList<String>()
        val hostRunning = pending(state) && state.getBoolean(OnlineDictStore.HOST_RUNNING)
        var progress = busyProgress
        when {
            busyMessage != null -> { title = busyMessage!! }
            hostRunning -> {
                title = hostLine(state)
                val done = state.getInt(OnlineDictStore.HOST_DONE)
                val total = state.getInt(OnlineDictStore.HOST_TOTAL)
                if (total > 0) {
                    progress = (done.toLong() * statusProgress.max / total).toInt()
                    lines += "$done / $total 条"
                }
                lines += "请等待完成，期间不要再次重启输入法"
            }
            current == null && state.getString(OnlineDictStore.ACTION) != OnlineDictStore.ACTION_CLEAR -> {
                title = "尚未导入"
            }
            current == null -> title = if (pending(state)) "已排队清除，重启输入法后生效" else hostLine(state)
            else -> {
                title = "${current.title} ${state.getString(OnlineDictStore.LABEL)}"
                lines += "已整理 ${state.getInt(OnlineDictStore.COUNT)} 条候选词"
                lines += if (pending(state)) "已排队，等待输入法启动；已重启时请稍候，期间不要再次重启" else hostLine(state)
            }
        }
        val latestTime = state.getLong(OnlineDictStore.CHECK_TIME)
        if (latestTime > 0 && current != null) lines += "上次检查：" +
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(latestTime))
        statusTitle.text = title
        statusDetail.text = lines.joinToString("\n")
        statusDetail.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        statusDetail.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        statusProgress.visibility = if (busyMessage != null || hostRunning) View.VISIBLE else View.GONE
        statusProgress.isIndeterminate = progress == null
        progress?.let { statusProgress.progress = it.coerceIn(0, statusProgress.max) }
        statusProgress.contentDescription = title
    }

    private fun hostLine(state: Bundle): String {
        val status = state.getString(OnlineDictStore.HOST_STATUS).orEmpty()
        return status.ifEmpty { "输入法尚未回报" }
    }

    // -------------------------------------------------------------------- actions

    private fun confirmLocalSource(source: OnlineDictSource) {
        AlertDialog.Builder(this).setTitle("导入${source.title}")
            .setMessage("选择 ZIP 词库包或解压后的 UTF-8 .dict.yaml 文件，可多选词表。" +
                "\n\n将替换上次导入的词，并关闭自动在线更新。词库版权归原项目所有。")
            .setPositiveButton("选择文件") { _, _ ->
                importSource = source
                pickingFiles = true
                runCatching { openFiles.launch(arrayOf("*/*")) }.onFailure {
                    pickingFiles = false
                    importSource = null
                    toast("无法打开文件选择器，请确认设备已安装文件管理器")
                }
            }.setNegativeButton("取消", null).show()
    }

    private fun importLocal(source: OnlineDictSource, uris: List<Uri>) = runTask("正在读取本地词库…", local = true) {
        val files = uris.distinct().map { uri ->
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')
            RimeWordExtractor.LocalFile(name) {
                contentResolver.openInputStream(uri) ?: error("无法读取词库文件，请重新选择")
            }
        }
        val words = RimeWordExtractor.extractLocal(files, source, OnlineDictApplier.TOTAL_LIMIT,
            { count -> setBusy("正在整理本地词条… $count") }, cancelled::get)
        check(!cancelled.get()) { "已取消" }
        val label = "本地 · " + files.first().name.take(80) + if (files.size > 1) " 等 ${files.size} 个文件" else ""
        OnlineDictStore.install(this, source,
            OnlineDictClient.Release("local:${UUID.randomUUID()}", label, "", -1, null), words, local = true)
        checkedThisVisit = true
        null
    }

    private fun confirmSwitch(source: OnlineDictSource, current: OnlineDictSource?) {
        if (source == current) {
            checkNow(source, manual = true)
            return
        }
        AlertDialog.Builder(this).setTitle("使用${source.title}？")
            .setMessage("将下载约 ${if (source == OnlineDictSource.RIME_ICE) 15 else 30} MB 的词库压缩包。" +
                (if (current != null) "上一来源「${current.title}」导入的词会在输入法重启后移除。" else "") +
                "\n\n词库来自 ${source.repository}，版权归原项目所有。")
            .setPositiveButton("下载并导入") { _, _ -> install(source) }
            .setNegativeButton("取消", null).show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this).setTitle("清除导入的词？")
            .setMessage("输入法重启后，删除由本功能导入的词。你自己输入或学习过的词不会被删除。")
            .setPositiveButton("清除") { _, _ ->
                runCatching { OnlineDictStore.requestClear(this) }
                    .onFailure { toast(it.message ?: "无法保存清除请求") }
                render()
            }.setNegativeButton("取消", null).show()
    }

    private fun changeCap(cap: Int, current: OnlineDictSource?) {
        runCatching { OnlineDictStore.setMaxWords(this, cap) }.onFailure {
            toast("无法保存设置")
            return
        }
        render()
        if (OnlineDictStore.snapshot(this).getBoolean(OnlineDictStore.LOCAL)) {
            toast("请重新选择本地词库文件，按新的数量上限导入")
        } else if (current != null) AlertDialog.Builder(this).setTitle("重新导入？")
            .setMessage("按新的数量上限重新下载并导入${current.title}。")
            .setPositiveButton("重新导入") { _, _ -> install(current) }
            .setNegativeButton("稍后", null).show()
    }

    private fun maybeAutoCheck() {
        if (checkedThisVisit || busyMessage != null || pickingFiles) return
        val state = OnlineDictStore.snapshot(this)
        val current = OnlineDictSource.byId(state.getString(OnlineDictStore.SOURCE)) ?: return
        if (!state.getBoolean(OnlineDictStore.AUTO_UPDATE)) return
        checkedThisVisit = true
        checkNow(current, manual = false)
    }

    /** Looks up the latest release; with auto update on and a newer version, continues straight into the import. */
    private fun checkNow(source: OnlineDictSource, manual: Boolean) = runTask("正在检查更新…") {
        val release = OnlineDictClient.fetchLatest(source)
        OnlineDictStore.saveCheck(this, release)
        val state = OnlineDictStore.snapshot(this)
        val newer = release.version != state.getString(OnlineDictStore.VERSION)
        when {
            newer && state.getBoolean(OnlineDictStore.AUTO_UPDATE) -> { downloadAndQueue(source, release); null }
            newer -> "发现新版本 ${release.label}"
            manual -> "已是最新版本（${release.label}）"
            else -> null
        }
    }

    private fun install(source: OnlineDictSource) = runTask("正在获取发布信息…") {
        val release = OnlineDictClient.forDownload(source)
        if (cancelled.get()) return@runTask null
        if (release.version.isEmpty()) setBusy("正在直连下载词库…")
        else OnlineDictStore.saveCheck(this, release)
        downloadAndQueue(source, release)
        null
    }

    private fun downloadAndQueue(source: OnlineDictSource, release: OnlineDictClient.Release) {
        val archive = OnlineDictStore.archiveFile(this).also { it.parentFile?.mkdirs() }
        try {
            val downloaded = OnlineDictClient.download(release, archive, { done, total ->
                val mb = done / 1048576.0
                val progress = if (total > 0) (done * 1000 / total).toInt().coerceIn(0, 1000) else null
                setBusy(if (total > 0) "正在下载 %.1f / %.1f MB · %d%%".format(mb, total / 1048576.0, progress!! / 10)
                    else "正在下载 %.1f MB".format(mb), progress)
            }, cancelled::get)
            setBusy("正在整理词条…")
            val words = archive.inputStream().buffered().use {
                RimeWordExtractor.extract(it, source.dictFiles, OnlineDictApplier.TOTAL_LIMIT,
                    { n -> setBusy("正在整理词条… $n") }, cancelled::get)
            }
            OnlineDictStore.install(this, source, downloaded, words)
        } finally {
            archive.delete()
        }
    }

    // ------------------------------------------------------------------- plumbing

    private fun setBusy(message: String, progress: Int? = null) = runOnUiThread {
        if (isDestroyed || busyMessage == null) return@runOnUiThread
        busyMessage = message
        busyProgress = progress
        refreshStatus()
    }

    /** Runs [operation] off the main thread; a returned string is shown as a toast. */
    private fun runTask(message: String, local: Boolean = false, operation: () -> String?) {
        if (busyMessage != null) return
        busyMessage = message
        busyProgress = null
        render()
        worker.execute {
            val result = runCatching(operation)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busyMessage = null
                busyProgress = null
                render()
                result.onSuccess { text -> text?.let(::toast) ?: run {
                    if (OnlineDictStore.snapshot(this).let(::pending)) toast("已排队，重启输入法后开始导入")
                } }.onFailure { error ->
                    AlertDialog.Builder(this).setTitle("操作未完成")
                        .setMessage(if (local) error.message?.takeIf { text -> text.any { it in '一'..'鿿' } }
                            ?: "无法读取词库，请检查文件是否完整、格式是否正确，或重新选择文件授予读取权限"
                            else OnlineDictClient.describe(error))
                        .setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
