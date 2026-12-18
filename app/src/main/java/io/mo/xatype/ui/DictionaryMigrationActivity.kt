package io.mo.xatype.ui

import android.app.Dialog
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.result.contract.ActivityResultContracts
import io.mo.xatype.dict.DictionaryText
import java.io.File
import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.Toolbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row as ButtonRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.mo.xatype.R
import io.mo.xatype.dict.BaiduMigrationSource
import io.mo.xatype.dict.IflytekMigrationSource
import io.mo.xatype.dict.MigrationEdition
import io.mo.xatype.dict.DictionaryMigration
import io.mo.xatype.dict.DictionaryMigration.Action
import io.mo.xatype.dict.DoubaoMigrationSource
import io.mo.xatype.dict.MigrationMailbox
import io.mo.xatype.dict.MigrationSourcePreview
import io.mo.xatype.dict.MigrationSourceWord
import io.mo.xatype.dict.PalmMigrationSource
import io.mo.xatype.dict.SogouMigrationSource
import io.mo.xatype.dict.WeTypeMigrationSource
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton

class DictionaryMigrationActivity : SettingsActivity() {
    private enum class Page(
        val tabLabel: String,
        val refreshLabel: String,
        val sourceName: String? = null,
        val readSource: ((Context) -> MigrationSourcePreview)? = null,
    ) {
        WECHAT("微信候选", "读取微信词库", "微信输入法", WeTypeMigrationSource::read),
        SOGOU("搜狗候选", "读取搜狗词库", "搜狗输入法"),
        DOUBAO("豆包候选", "读取豆包词库", "豆包输入法", DoubaoMigrationSource::read),
        BAIDU("百度候选", "读取百度词库", "百度输入法"),
        IFLYTEK("讯飞候选", "读取讯飞词库", "讯飞输入法小米版", IflytekMigrationSource::read),
        PALM("手心候选", "读取手心词库", "手心输入法", PalmMigrationSource::read),
        XIAO_AI("小爱词库", "读取小爱词库"),
        FILE("文件与备份", "选择文件", "文件"),
    }
    private data class Row(val word: String, val detail: String = "", val editable: Boolean = false)
    private lateinit var kit: SettingsKit
    private lateinit var selectedDictionary: TextView
    private data class Actions(
        val page: Page,
        val canRead: Boolean,
        val writeLabel: String,
        val canWrite: Boolean,
    )
    private var actionsState by mutableStateOf(Actions(Page.WECHAT, true, "导入候选", false))
    private lateinit var summary: TextView
    private lateinit var status: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var empty: TextView
    private lateinit var search: AppCompatEditText
    private lateinit var list: RecyclerView
    private val rows = Rows()
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val listWorker = Executors.newSingleThreadExecutor()
    private val listGeneration = AtomicInteger()
    // These two snapshots are accessed only by listWorker.
    private var sortedTargetSource: Set<String>? = null
    private var sortedTarget = emptyList<String>()
    private var page = Page.WECHAT
    private var renderedPage: Page? = null
    private val previews = mutableMapOf<Page, MigrationSourcePreview>()
    private val sourceNotices = mutableMapOf<Page, String>()
    private val selectedEditions = mutableMapOf<Page, MigrationEdition>()
    private val preview get() = previews[page]
    private var target: Set<String>? = null
    private var hostRequest: String? = null
    private var hostProgress: DictionaryMigration.Progress? = null
    private var scanningSourceName: String? = null
    private var saving: String? = null
    private val sourceBusy get() = scanningSourceName != null || saving != null
    private val backup by lazy { AtomicFile(File(noBackupFilesDir, "dictionary.txt")) }
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadFile(uri)
    }
    private val createFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) saveWords(uri)
    }
    private var notice = ""
    private var noticePage: Page? = null
    private var shownKeyboard = false
    private var shownKeyboardForRequest = false
    private var lastVerification = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = SettingsKit(this)
        page = savedInstanceState?.getString("page")?.let(Page::valueOf) ?: Page.WECHAT
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            setBackgroundColor(kit.color(R.color.background_light))
        }
        val toolbar = Toolbar(this).apply {
            title = "记忆词库迁移"
            setTitleTextColor(kit.color(R.color.text_primary))
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(kit.color(R.color.text_primary))
            setNavigationContentDescription("返回")
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, kit.dp(56)))
        val side = kit.dimen(R.dimen.space_lg)
        val gap = kit.dimen(R.dimen.space_sm)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dimen(R.dimen.space_xs), gap, kit.dimen(R.dimen.space_xs), 0)
            layoutParams = RecyclerView.LayoutParams(-1, -2)
        }
        val selector = FrameLayout(this)
        selectedDictionary = kit.rowValue(page.tabLabel)
        selector.addView(kit.navRow("当前词库", R.drawable.ic_nav_keyboard_outline, value = selectedDictionary) {
            selector.showChoicePopup(Page.entries.map { it.tabLabel }, page.ordinal) { show(Page.entries[it]) }
        })
        val files = kit.navRow("词库备份与导入导出", R.drawable.ic_shape_import) {
            if (!sourceBusy && hostRequest == null) fileActions()
        }
        val card = kit.group(controls, null, listOf(selector, files))
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, 0, side, side)
        }
        card.addView(actions)
        summary = kit.label("", 14f, R.color.text_secondary)
        actions.addView(summary)
        actions.addView(ComposeView(this).apply {
            setContent {
                ManagerTheme {
                    val state = actionsState
                    ButtonRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            text = state.page.refreshLabel, onClick = ::readCurrentDictionary,
                            modifier = Modifier.weight(1f), enabled = state.canRead, minHeight = 48.dp,
                            colors = if (state.canWrite) ButtonDefaults.textButtonColors()
                                else ButtonDefaults.textButtonColorsPrimary(),
                        )
                        TextButton(
                            text = state.writeLabel,
                            onClick = { if (page == Page.XIAO_AI) promptNewWord() else confirmImport() },
                            modifier = Modifier.weight(1f), enabled = state.canWrite, minHeight = 48.dp,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(kit.color(R.color.primary))
            indeterminateTintList = progressTintList
            progressBackgroundTintList = ColorStateList.valueOf(kit.color(R.color.card_stroke))
            visibility = View.GONE
        }
        actions.addView(progressBar, withTopMargin().apply { height = kit.dimen(R.dimen.space_sm) })
        status = kit.label("", 14f, R.color.text_secondary)
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        actions.addView(status, withTopMargin())
        search = inputField("搜索词条").apply {
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_SEARCH
            setText(savedInstanceState?.getString("query").orEmpty())
            doAfterTextChanged { refreshRows() }
        }
        root.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(side, gap, side, gap)
        })
        empty = kit.label("", 15f, R.color.text_secondary).apply {
            gravity = Gravity.CENTER
            setPadding(side, kit.dimen(R.dimen.space_xl), side, side)
        }
        controls.addView(empty)
        // Keep the action card scrollable with long summaries, large fonts or an open keyboard.
        list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@DictionaryMigrationActivity, 1).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int) = if (position == 0) spanCount else 1
                }
            }
            adapter = ConcatAdapter(ControlsAdapter(controls), rows)
            itemAnimator = null
            val gutter = kit.dimen(R.dimen.space_xs)
            setPadding(side - gutter, 0, side - gutter, side)
            clipToPadding = false
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) updateColumns()
            }
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestFocus()
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::finish)
        MigrationMailbox.status()?.let { stored ->
            if (savedInstanceState?.getString("saveRequest") == stored.request.id) {
                pendingSave = savedInstanceState.getString("saveMode")?.let(SaveMode::valueOf)
            }
            if (stored.result != null) {
                target = stored.result.words
                notice = stored.result.message
                lastVerification = verification(stored.result)
                afterRead(stored.result.ok)
            } else if (stored.error == null) {
                hostRequest = stored.request.id
                hostProgress = stored.progress
                notice = workingMessage(stored.request.action)
                main.post(poll)
            }
        }
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingSave?.let {
            outState.putString("saveRequest", hostRequest)
            outState.putString("saveMode", it.name)
        }
        outState.putString("page", page.name)
        outState.putString("query", search.text.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        listWorker.shutdownNow()
        super.onDestroy()
    }

    private fun inputField(placeholder: String) = AppCompatEditText(this).apply {
        hint = placeholder
        isSingleLine = true
        textSize = 16f
        minHeight = kit.dimen(R.dimen.settings_touch_height)
        if (kit.miuiX) background = MiuiXStyle.surface(context) else setBackgroundResource(R.drawable.bg_card)
        backgroundTintList = null
        val side = kit.dimen(R.dimen.space_lg)
        val gap = kit.dimen(R.dimen.space_sm)
        setPaddingRelative(side, gap, side, gap)
        setTextColor(kit.color(R.color.text_primary))
        setHintTextColor(kit.color(R.color.text_secondary))
    }

    private fun fileActions() {
        InfoSheet.choose(this, "小爱记忆词库", listOf("备份到本机", "恢复本机备份", "导入文本词库", "导出文本词库")) {
            when (it) {
                1 -> loadFile(null)
                2 -> chooseFile()
                else -> {
                    show(Page.XIAO_AI)
                    requestHost()
                    if (hostRequest != null) pendingSave = if (it == 3) SaveMode.EXPORT else SaveMode.BACKUP
                }
            }
        }
    }

    private fun chooseFile() {
        show(Page.FILE)
        openFile.launch(arrayOf("text/*", "application/octet-stream"))
    }

    private fun loadFile(uri: Uri?) {
        show(Page.FILE)
        search.text?.clear()
        scan(Page.FILE, if (uri == null) "本机备份" else "文件") { context ->
            val input = if (uri == null) {
                try { backup.openRead() } catch (_: java.io.FileNotFoundException) { error("暂无本机备份") }
            } else checkNotNull(context.contentResolver.openInputStream(uri)) { "无法打开词库文件" }
            input.use(DictionaryText::read)
        }
    }

    private enum class SaveMode { BACKUP, EXPORT }
    private var pendingSave: SaveMode? = null

    private fun afterRead(ok: Boolean) {
        val mode = pendingSave ?: return
        pendingSave = null
        if (!ok) return
        page = Page.XIAO_AI
        if (target.isNullOrEmpty()) {
            notice = "小爱词库为空，未保存"
        } else if (mode == SaveMode.EXPORT) {
            createFile.launch("小爱词库-${System.currentTimeMillis()}.txt")
        } else if (backup.baseFile.exists()) {
            confirmAction("更新本机备份", "将用当前 ${target?.size} 个词条覆盖上一次备份。", "覆盖备份") {
                saveWords(null)
            }
        } else saveWords(null)
    }

    private fun saveWords(uri: Uri?) {
        val words = target.orEmpty()
        val label = if (uri == null) "备份" else "导出"
        saving = label
        noticePage = Page.XIAO_AI
        render()
        worker.execute {
            val result = runCatching {
                val bytes = DictionaryText.encode(words)
                if (uri == null) {
                    val stream = backup.startWrite()
                    try {
                        stream.write(bytes)
                        backup.finishWrite(stream)
                        check(backup.readFully().contentEquals(bytes)) { "备份校验失败" }
                    } catch (e: Exception) {
                        backup.failWrite(stream)
                        throw e
                    }
                } else {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")) { "无法写入文件" }.use { it.write(bytes) }
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                saving = null
                notice = result.fold({ "已$label ${words.size} 个词条" }, { "${label}失败，${it.message.orEmpty()}" })
                render()
            }
        }
    }

    private fun readCurrentDictionary() {
        when (val source = page) {
            Page.FILE -> chooseFile()
            Page.XIAO_AI -> requestHost()
            Page.SOGOU -> chooseEdition(source, SogouMigrationSource.editions, SogouMigrationSource::read)
            Page.BAIDU -> chooseEdition(source, BaiduMigrationSource.editions, BaiduMigrationSource::read)
            else -> scan(source, checkNotNull(source.sourceName), checkNotNull(source.readSource))
        }
    }

    private fun withTopMargin() = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = kit.dimen(R.dimen.space_xs)
    }

    private fun show(next: Page) {
        if (page == next) return
        page = next
        render()
    }

    private fun chooseEdition(
        source: Page,
        editions: List<MigrationEdition>,
        read: (Context, MigrationEdition) -> MigrationSourcePreview,
    ) {
        val installed = editions.filter { it.installed(this) }
        fun select(edition: MigrationEdition) {
            selectedEditions[source] = edition
            scan(source, edition.label) { context -> read(context, edition) }
        }
        when (installed.size) {
            0 -> {
                previews.remove(source)
                selectedEditions.remove(source)
                if (noticePage == null || noticePage == source) notice = ""
                sourceNotices[source] = "当前 Android 用户未安装${source.sourceName}普通版或小米版"
                render()
            }
            1 -> select(installed.single())
            else -> InfoSheet.choose(this, "选择${source.sourceName}词库来源", installed.map { it.label }) {
                select(installed[it])
            }
        }
    }

    private fun scan(source: Page, name: String, readSource: (Context) -> MigrationSourcePreview) {
        if (sourceBusy || hostRequest != null) return
        scanningSourceName = name
        previews.remove(source)
        sourceNotices.remove(source)
        if (noticePage == null || noticePage == source) notice = ""
        render()
        worker.execute {
            val result = runCatching { readSource(applicationContext) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                scanningSourceName = null
                result.onSuccess { previews[source] = it }
                sourceNotices[source] = if (result.isSuccess) "${name}词库已读取"
                    else result.exceptionOrNull()?.message ?: "读取${name}词库失败"
                if (result.getOrNull()?.candidates?.isNotEmpty() == true && (target == null || source == Page.FILE) && page == source) {
                    requestHost()
                } else {
                    render()
                }
            }
        }
    }

    private fun requestHost(action: Action = Action.READ, words: List<String> = emptyList(), digest: String? = null) {
        if (hostRequest != null || sourceBusy) return
        noticePage = page
        val currentIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        if (currentIme?.substringBefore('/') != "com.xiaomi.type") {
            notice = "请先将超级小爱输入法设为当前键盘"
            render()
            return
        }
        try {
            hostRequest = MigrationMailbox.submit(this, action, words, digest)
        } catch (e: Exception) {
            notice = e.message ?: "无法连接小爱词库"
            render()
            return
        }
        notice = workingMessage(action)
        hostProgress = null
        if (action != Action.READ) lastVerification = ""
        shownKeyboardForRequest = false
        render()
        main.postDelayed(poll, 240)
        main.postDelayed(::wakeIme, 950)
    }

    private val poll = object : Runnable {
        override fun run() {
            val id = hostRequest ?: return
            val state = MigrationMailbox.status()
            if (state?.request?.id == id && state.result == null && state.error == null) {
                if (hostProgress != state.progress) {
                    hostProgress = state.progress
                    renderStatus()
                }
                main.postDelayed(this, 250)
                return
            }
            hostRequest = null
            hostProgress = null
            if (shownKeyboard) {
                WindowInsetsControllerCompat(window, search).hide(WindowInsetsCompat.Type.ime())
                search.clearFocus()
                shownKeyboard = false
            }
            val result = state?.takeIf { it.request.id == id }?.result
            if (result != null) {
                target = result.words
                notice = result.message
                if (result.planned > 0) {
                    lastVerification = verification(result)
                    page = Page.XIAO_AI
                    noticePage = page
                    if (result.ok) SettingsKit.confirmHaptic(selectedDictionary)
                }
            } else {
                if (state?.request?.action != Action.READ) target = null
                notice = state?.error ?: "小爱连接已结束，请重新读取词库"
            }
            afterRead(result?.ok == true)
            render()
        }
    }

    private fun workingMessage(action: Action): String = when (action) {
        Action.READ -> "正在读取小爱记忆词库…"
        Action.IMPORT -> "正在校验并导入…"
        Action.ADD -> "正在新增小爱词条…"
        Action.DELETE -> "正在删除小爱词条…"
    }

    private fun wakeIme() {
        val state = MigrationMailbox.status() ?: return
        if (state.request.id != hostRequest || state.claimed || state.error != null || shownKeyboardForRequest ||
            !search.isShown || !hasWindowFocus()) return
        shownKeyboardForRequest = true
        shownKeyboard = !search.hasFocus()
        search.requestFocus()
        WindowInsetsControllerCompat(window, search).show(WindowInsetsCompat.Type.ime())
        notice = "正在连接小爱，请保持键盘开启"
        renderStatus()
    }

    private fun candidates(): Sequence<MigrationSourceWord> {
        val current = target.orEmpty()
        return preview?.candidates.orEmpty().asSequence().filter { it.text !in current }
    }

    private fun confirmationLimit(): Int = DictionaryMigration.remainingCapacity(target?.size ?: 0)

    private fun confirmImport() {
        val current = target ?: return
        val words = candidates().take(confirmationLimit()).map { it.text }.toList()
        if (words.isEmpty()) return
        val digest = DictionaryMigration.digest(current)
        confirmAction("导入 ${words.size} 个词条",
            "小爱词库现有 ${current.size} 个词条。写入前会重新核对，写入后会验证新增词条和原有词条。迁移导入词条文本，读音由小爱生成。",
            "确认导入") { requestHost(Action.IMPORT, words, digest) }
    }

    private fun confirmAction(title: String, message: String, action: String, confirm: () -> Unit) {
        lateinit var sheet: Dialog
        sheet = InfoSheet.withAction(this, title, kit.label(message, 15f, R.color.text_primary), action, "取消") {
            sheet.dismiss()
            confirm()
        }
    }

    private fun promptNewWord() {
        if (target == null || hostRequest != null || sourceBusy) return
        val field = inputField("词条").apply {
            filters = arrayOf(InputFilter.LengthFilter(32))
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_DONE
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(field, LinearLayout.LayoutParams(-1, -2))
            addView(kit.label("支持 1–16 个汉字或 1–32 个英文字母。", 14f, R.color.text_secondary),
                withTopMargin())
        }
        lateinit var sheet: Dialog
        fun submit() {
            val word = field.text.toString().trim()
            if (!DictionaryMigration.isValidNewWord(word)) {
                field.error = "请输入 1–16 个汉字，或 1–32 个英文字母"
                return
            }
            sheet.dismiss()
            requestHost(Action.ADD, listOf(word))
        }
        sheet = InfoSheet.withAction(this, "新增小爱词条", content, "新增", "取消") { submit() }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        field.requestFocus()
        sheet.window?.let { WindowInsetsControllerCompat(it, field).show(WindowInsetsCompat.Type.ime()) }
    }

    private fun canDelete(word: String) =
        page == Page.XIAO_AI && hostRequest == null && !sourceBusy && word in target.orEmpty()

    private fun verification(result: DictionaryMigration.Result): String =
        if (result.planned == 0) "" else
            "导入前 ${result.before} → 校验后 ${result.words.size} · 新增 ${result.added}/${result.planned} · 未写入 ${result.missing} · 原词缺失 ${result.lost}"

    private fun render() {
        val busy = sourceBusy || hostRequest != null
        val sourceName = page.sourceName
        selectedDictionary.text = page.tabLabel
        search.hint = when (page) {
            Page.WECHAT, Page.DOUBAO, Page.PALM -> "搜索词条或拼音"
            else -> "搜索词条"
        }
        val candidateCount = candidates().count()
        val limit = confirmationLimit()
        val writeLabel = when {
            page == Page.XIAO_AI -> "新增词条"
            target == null -> "导入候选"
            limit == 0 -> "容量已满"
            else -> "导入 ${minOf(candidateCount, limit)} 词"
        }
        val canWrite = !busy && target != null && (page == Page.XIAO_AI || (candidateCount > 0 && limit > 0))
        actionsState = Actions(page, !busy, writeLabel, canWrite)
        summary.text = if (sourceName != null) {
            val source = preview
            if (source == null && page == Page.FILE) "UTF-8 文本，每行一个词条"
            else if (source == null && (page == Page.SOGOU || page == Page.BAIDU)) "从${sourceName}普通版或小米版读取本地记忆词，读取需 Root。"
            else if (source == null) "从本机${sourceName}读取已学习的用户词，读取需 Root。"
            else buildString {
                selectedEditions[page]?.let { append("来源 · ${it.label}\n") }
                append("源词条 ${source.sourceCount}")
                if (page != Page.FILE) append(" · 常用词 ${source.commonCount}")
                append(" · 格式不支持 ${source.unsupportedCount}")
                append("\n重复 ${source.duplicateCount} · 小爱已收录 ")
                append(if (target == null) "待核对" else (source.candidates.size - candidateCount).toString())
                append(" · 候选 $candidateCount")
                if (target != null && candidateCount > limit) append("\n当前容量允许导入 $limit 个，优先选择源词库中靠前的候选。")
            }
        } else target?.let {
            "当前记忆词库 ${it.size} 个词条" + if (it.isEmpty()) "" else " · 长按词条，再点按垃圾桶删除"
        } ?: "从超级小爱拼音引擎读取当前用户词。"
        renderStatus()
        refreshRows()
    }

    private fun renderStatus() {
        val busy = sourceBusy || hostRequest != null
        val progress = hostProgress
        val determinate = progress != null && progress.total > 0 &&
            progress.stage != DictionaryMigration.Stage.RESTORING
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        progressBar.isIndeterminate = !determinate
        if (determinate) {
            progressBar.max = progress.total
            progressBar.setProgress(progress.done, true)
        }
        val phase = when (progress?.stage) {
            DictionaryMigration.Stage.CHECKING -> "正在校验小爱词库和可用容量…"
            DictionaryMigration.Stage.IMPORTING -> "正在导入 · 已写入并读回 ${progress.done} / ${progress.total} 词"
            DictionaryMigration.Stage.RESTORING -> "正在恢复原有词条…"
            DictionaryMigration.Stage.SAVING -> "正在保存词库…"
            DictionaryMigration.Stage.VERIFYING -> "正在核对新增词条和原有词条…"
            null -> when {
                hostRequest != null -> notice
                saving != null -> "正在${saving}词库…"
                scanningSourceName != null -> "正在读取${scanningSourceName}的本地词库…"
                notice.isNotBlank() && (noticePage == page || noticePage == null) -> notice
                else -> sourceNotices[page].orEmpty()
            }
        }
        progressBar.contentDescription = phase
        val verification = if (page == Page.XIAO_AI) lastVerification else ""
        status.text = listOf(phase, verification).filter(String::isNotBlank).joinToString("\n")
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun refreshRows() {
        if (!::list.isInitialized) return
        rows.clearDeleteSelection()
        updateColumns()
        val generation = listGeneration.incrementAndGet()
        val selectedPage = page
        val query = search.text.toString().trim()
        val source = preview?.candidates.orEmpty()
        val current = target.orEmpty()
        if (renderedPage != selectedPage) {
            rows.replace(emptyList())
            empty.visibility = View.VISIBLE
            empty.text = "正在准备词条列表…"
        }
        listWorker.execute {
            if (generation != listGeneration.get()) return@execute
            val visible = if (selectedPage.sourceName != null) {
                source.asSequence().filter {
                    it.text !in current && (query.isEmpty() || it.text.contains(query, ignoreCase = true) ||
                        it.pinyin.contains(query, ignoreCase = true) ||
                        it.pinyin.replace(" ", "").contains(query, ignoreCase = true))
                }.map {
                    Row(it.text, listOfNotNull(it.pinyin.takeIf(String::isNotEmpty),
                        it.count?.let { count -> "源计数 $count" }).joinToString("  ·  "))
                }.toList()
            } else {
                if (sortedTargetSource !== current) {
                    sortedTarget = current.sorted()
                    sortedTargetSource = current
                }
                sortedTarget.asSequence().filter { it.contains(query, ignoreCase = true) }
                    .map { Row(it, editable = true) }.toList()
            }
            runOnUiThread {
                if (isDestroyed || generation != listGeneration.get()) return@runOnUiThread
                rows.replace(visible)
                if (renderedPage != selectedPage) list.scrollToPosition(0)
                renderedPage = selectedPage
                renderEmpty(visible.isEmpty(), query)
            }
        }
    }

    private fun renderEmpty(isEmpty: Boolean, query: String) {
        empty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        empty.text = when {
            sourceBusy || hostRequest != null -> "正在读取或校验词库"
            query.isNotEmpty() -> "没有匹配的词条"
            preview?.sourceCount == 0 -> "本地词库暂时没有已学习的词条"
            preview != null -> "没有符合条件的词条"
            page == Page.XIAO_AI && target != null -> "小爱词库暂时没有用户词"
            else -> "读取词库后可查看和搜索词条"
        }
    }

    private fun updateColumns() {
        val grid = list.layoutManager as GridLayoutManager
        val source = page.sourceName != null
        val minWidth = kit.dimen(if (source) R.dimen.migration_source_column_min_width
            else R.dimen.migration_target_column_min_width)
        val scaledWidth = (minWidth * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt()
        val availableWidth = list.width - list.paddingStart - list.paddingEnd
        val columns = (availableWidth / scaledWidth).coerceIn(1, if (source) 4 else 6)
        if (grid.spanCount != columns) grid.spanCount = columns
    }

    private class ControlsHolder(view: View) : RecyclerView.ViewHolder(view)

    private class ControlsAdapter(private val controls: View) : RecyclerView.Adapter<ControlsHolder>() {
        override fun getItemCount() = 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ControlsHolder(controls)
        override fun onBindViewHolder(holder: ControlsHolder, position: Int) = Unit
    }

    private inner class Rows : RecyclerView.Adapter<Holder>() {
        private var items = emptyList<Row>()

        private var deletePosition = RecyclerView.NO_POSITION

        fun clearDeleteSelection() {
            val previous = deletePosition
            if (previous == RecyclerView.NO_POSITION) return
            deletePosition = RecyclerView.NO_POSITION
            notifyItemChanged(previous)
        }

        // Switching dictionaries can move thousands of shared words. Swap the snapshot in one update.
        fun replace(next: List<Row>) {
            deletePosition = RecyclerView.NO_POSITION
            items = next
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val cell = kit.card().apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = kit.dimen(R.dimen.settings_touch_height)
                val inset = kit.dimen(R.dimen.space_sm)
                setPadding(inset, inset, inset, inset)
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    val gutter = kit.dimen(R.dimen.space_xs)
                    setMargins(gutter, gutter, gutter, gutter)
                }
            }
            val title = kit.label("", 16f, R.color.text_primary)
            val detail = kit.label("", 13f, R.color.text_secondary)
            val deleteIcon = ImageView(parent.context).apply {
                setImageResource(R.drawable.ic_scheme_delete)
                imageTintList = ColorStateList.valueOf(kit.color(R.color.scheme_delete_text))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            cell.addView(FrameLayout(parent.context).apply {
                addView(title, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                val size = kit.dp(24)
                addView(deleteIcon, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, -2))
            cell.addView(detail, LinearLayout.LayoutParams(-1, -2))
            ViewCompat.setScreenReaderFocusable(cell, true)
            return Holder(cell, title, detail, deleteIcon)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = items[position]
            holder.title.text = row.word
            holder.detail.text = row.detail
            holder.detail.visibility = if (row.detail.isEmpty()) View.GONE else View.VISIBLE
            val editable = row.editable && canDelete(row.word)
            val armed = editable && position == deletePosition
            holder.title.visibility = if (armed) View.INVISIBLE else View.VISIBLE
            holder.deleteIcon.visibility = if (armed) View.VISIBLE else View.GONE
            holder.itemView.apply {
                setOnLongClickListener(if (editable) View.OnLongClickListener {
                    val index = holder.bindingAdapterPosition
                    if (index == RecyclerView.NO_POSITION || !canDelete(row.word)) return@OnLongClickListener false
                    val alreadyArmed = index == deletePosition
                    clearDeleteSelection()
                    if (!alreadyArmed) {
                        deletePosition = index
                        notifyItemChanged(index)
                    }
                    true
                } else null)
                setOnClickListener(if (armed) View.OnClickListener {
                    if (deletePosition == RecyclerView.NO_POSITION ||
                        holder.bindingAdapterPosition != deletePosition || !canDelete(row.word)) return@OnClickListener
                    clearDeleteSelection()
                    requestHost(Action.DELETE, listOf(row.word))
                } else null)
                isClickable = armed
                isLongClickable = editable
                isFocusable = editable
                contentDescription = when {
                    armed -> "删除「${row.word}」"
                    editable -> "${row.word}，长按显示删除按钮"
                    else -> null
                }
            }
        }
    }

    private class Holder(view: View, val title: TextView, val detail: TextView, val deleteIcon: ImageView) :
        RecyclerView.ViewHolder(view)
}
