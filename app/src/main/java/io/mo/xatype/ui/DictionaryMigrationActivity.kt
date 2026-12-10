package io.mo.xatype.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.mo.xatype.R
import io.mo.xatype.dict.BaiduMigrationSource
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
        BAIDU("百度候选", "读取百度词库", "百度输入法", BaiduMigrationSource::read),
        PALM("手心候选", "读取手心词库", "手心输入法", PalmMigrationSource::read),
        XIAO_AI("小爱词库", "读取小爱词库"),
    }
    private data class Row(val word: String, val detail: String = "", val editable: Boolean = false)
    private lateinit var kit: SettingsKit
    private lateinit var tabs: Map<Page, Button>
    private lateinit var refreshButton: Button
    private lateinit var importButton: Button
    private lateinit var addButton: Button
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
    private var sogouEdition: SogouMigrationSource.Edition? = null
    private val preview get() = previews[page]
    private var target: Set<String>? = null
    private var hostRequest: String? = null
    private var hostProgress: DictionaryMigration.Progress? = null
    private var scanningSourceName: String? = null
    private val sourceBusy get() = scanningSourceName != null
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
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, kit.dimen(R.dimen.space_xs), side, kit.dimen(R.dimen.space_sm))
        }
        tabs = Page.entries.associateWith { tab ->
            button(tab.tabLabel) { show(tab) }.apply {
                val inset = kit.dimen(R.dimen.space_xs)
                setPaddingRelative(inset, paddingTop, inset, paddingBottom)
            }
        }
        controls.addView(buttonBar(*tabs.values.take(3).toTypedArray()))
        controls.addView(buttonBar(*tabs.values.drop(3).toTypedArray()), withTopMargin())
        summary = kit.label("", 14f, R.color.text_secondary)
        controls.addView(summary, withTopMargin())
        refreshButton = button("") {
            when (val source = page) {
                Page.XIAO_AI -> requestHost()
                Page.SOGOU -> chooseSogouEdition()
                else -> scan(source, checkNotNull(source.sourceName), checkNotNull(source.readSource))
            }
        }
        importButton = button("导入候选") { confirmImport() }
        addButton = button("新增词条") { promptNewWord() }
        controls.addView(buttonBar(refreshButton, importButton, addButton), withTopMargin())
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(kit.color(R.color.primary))
            indeterminateTintList = progressTintList
            progressBackgroundTintList = ColorStateList.valueOf(kit.color(R.color.card_stroke))
            visibility = View.GONE
        }
        controls.addView(progressBar, withTopMargin().apply { height = kit.dimen(R.dimen.space_sm) })
        status = kit.label("", 14f, R.color.text_secondary)
        status.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        controls.addView(status, withTopMargin())
        search = AppCompatEditText(this).apply {
            hint = "搜索词条或拼音"
            isSingleLine = true
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_SEARCH
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setTextColor(kit.color(R.color.text_primary))
            setHintTextColor(kit.color(R.color.text_secondary))
            setText(savedInstanceState?.getString("query").orEmpty())
            doAfterTextChanged { refreshRows() }
        }
        controls.addView(search, withTopMargin())
        root.addView(controls)
        val frame = FrameLayout(this)
        list = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@DictionaryMigrationActivity, 1)
            adapter = rows
            itemAnimator = null
            val side = kit.dimen(R.dimen.space_lg)
            val gutter = kit.dimen(R.dimen.space_xs)
            setPadding(side - gutter, 0, side - gutter, side)
            clipToPadding = false
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) updateColumns()
            }
        }
        empty = kit.label("", 15f, R.color.text_secondary).apply {
            gravity = Gravity.CENTER
            val inset = kit.dimen(R.dimen.space_lg)
            setPadding(inset, inset, inset, inset)
        }
        frame.addView(list, FrameLayout.LayoutParams(-1, -1))
        frame.addView(empty, FrameLayout.LayoutParams(-1, -1))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestFocus()
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::finish)
        MigrationMailbox.status()?.let { stored ->
            if (stored.result != null) {
                target = stored.result.words
                notice = stored.result.message
                lastVerification = verification(stored.result)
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

    private fun button(text: String, action: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        minHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnClickListener { action() }
    }

    private fun styleButton(button: Button, highlighted: Boolean) {
        val accent = kit.color(R.color.primary)
        val fill = if (highlighted) accent else kit.color(R.color.surface_light)
        val surface = GradientDrawable().apply {
            cornerRadius = kit.dimen(R.dimen.radius_md).toFloat()
            setColor(fill)
        }
        button.background = RippleDrawable(ColorStateList.valueOf((accent and 0x00ffffff) or 0x33000000), surface, null)
        button.backgroundTintList = null
        button.stateListAnimator = null
        button.setTextColor(kit.color(if (highlighted) R.color.on_primary else R.color.text_primary))
        button.alpha = if (button.isEnabled) 1f else 0.55f
    }

    private fun buttonBar(vararg buttons: Button) = LinearLayout(this).apply {
        buttons.forEachIndexed { index, button ->
            addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index > 0) marginStart = kit.dimen(R.dimen.space_sm)
            })
        }
    }

    private fun withTopMargin() = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = kit.dimen(R.dimen.space_xs)
    }

    private fun show(next: Page) {
        if (page == next) return
        SettingsKit.tickHaptic(tabs.getValue(next))
        page = next
        render()
    }

    private fun chooseSogouEdition() {
        val editions = SogouMigrationSource.installedEditions(this)
        when (editions.size) {
            0 -> {
                previews.remove(Page.SOGOU)
                sogouEdition = null
                if (noticePage == null || noticePage == Page.SOGOU) notice = ""
                sourceNotices[Page.SOGOU] = "当前 Android 用户未安装搜狗输入法普通版或小米版"
                render()
            }
            1 -> scanSogou(editions.single())
            else -> AlertDialog.Builder(this)
                .setTitle("选择搜狗词库来源")
                .setItems(editions.map { it.label }.toTypedArray()) { _, index -> scanSogou(editions[index]) }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun scanSogou(edition: SogouMigrationSource.Edition) {
        sogouEdition = edition
        scan(Page.SOGOU, edition.label) { context -> SogouMigrationSource.read(context, edition) }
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
                if (result.getOrNull()?.candidates?.isNotEmpty() == true && target == null && page == source) {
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
                    if (result.ok) SettingsKit.confirmHaptic(tabs.getValue(Page.XIAO_AI))
                }
            } else {
                if (state?.request?.action != Action.READ) target = null
                notice = state?.error ?: "小爱连接已结束，请重新读取词库"
            }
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
        AlertDialog.Builder(this).setTitle("导入 ${words.size} 个词条")
            .setMessage("小爱词库现有 ${current.size} 个词条。写入前会重新核对，写入后会验证新增词条和原有词条。迁移导入词条文本，读音由小爱生成。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认导入") { _, _ -> requestHost(Action.IMPORT, words, digest) }
            .show()
    }

    private fun promptNewWord() {
        if (target == null || hostRequest != null || sourceBusy) return
        val field = AppCompatEditText(this).apply {
            hint = "词条"
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(32))
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_DONE
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setTextColor(kit.color(R.color.text_primary))
            setHintTextColor(kit.color(R.color.text_secondary))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_xl)
            setPadding(side, kit.dimen(R.dimen.space_sm), side, 0)
            addView(field, LinearLayout.LayoutParams(-1, -2))
            addView(kit.label("支持 1–16 个汉字或 1–32 个英文字母。", 14f, R.color.text_secondary),
                withTopMargin())
        }
        val dialog = AlertDialog.Builder(this).setTitle("新增小爱词条")
            .setView(content).setNegativeButton("取消", null).setPositiveButton("新增", null).create()
        dialog.setOnShowListener {
            fun submit() {
                val word = field.text.toString().trim()
                if (!DictionaryMigration.isValidNewWord(word)) {
                    field.error = "请输入 1–16 个汉字，或 1–32 个英文字母"
                    return
                }
                dialog.dismiss()
                requestHost(Action.ADD, listOf(word))
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
            field.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
            }
            field.requestFocus()
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun confirmDelete(word: String) {
        if (page != Page.XIAO_AI || hostRequest != null || sourceBusy || word !in target.orEmpty()) return
        AlertDialog.Builder(this).setTitle("删除小爱词条")
            .setMessage("从小爱记忆词库中删除「$word」？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ -> requestHost(Action.DELETE, listOf(word)) }
            .show()
    }

    private fun verification(result: DictionaryMigration.Result): String =
        if (result.planned == 0) "" else
            "导入前 ${result.before} → 校验后 ${result.words.size} · 新增 ${result.added}/${result.planned} · 未写入 ${result.missing} · 原词缺失 ${result.lost}"

    private fun render() {
        val busy = sourceBusy || hostRequest != null
        val sourceName = page.sourceName
        tabs.forEach { (tab, button) ->
            button.isSelected = page == tab
            styleButton(button, button.isSelected)
        }
        refreshButton.text = page.refreshLabel
        search.hint = when (page) {
            Page.WECHAT, Page.DOUBAO, Page.PALM -> "搜索词条或拼音"
            else -> "搜索词条"
        }
        refreshButton.isEnabled = !busy
        val candidateCount = candidates().count()
        val limit = confirmationLimit()
        importButton.isEnabled = !busy && target != null && candidateCount > 0 && limit > 0
        importButton.visibility = if (sourceName != null) View.VISIBLE else View.GONE
        addButton.isEnabled = !busy && target != null
        addButton.visibility = if (page == Page.XIAO_AI) View.VISIBLE else View.GONE
        importButton.text = when {
            target == null -> "导入候选"
            limit == 0 -> "容量已满"
            else -> "导入 ${minOf(candidateCount, limit)} 词"
        }
        styleButton(refreshButton, false)
        styleButton(importButton, importButton.isEnabled)
        styleButton(addButton, addButton.isEnabled)
        summary.text = if (sourceName != null) {
            val source = preview
            if (source == null && page == Page.SOGOU) "从搜狗输入法普通版或小米版读取本地记忆词，读取需 Root。"
            else if (source == null) "从本机${sourceName}读取已学习的用户词，读取需 Root。"
            else buildString {
                if (page == Page.SOGOU) sogouEdition?.let { append("来源 · ${it.label}\n") }
                append("源词条 ${source.sourceCount} · 常用词 ${source.commonCount} · 格式不支持 ${source.unsupportedCount}")
                append("\n重复 ${source.duplicateCount} · 小爱已收录 ")
                append(if (target == null) "待核对" else (source.candidates.size - candidateCount).toString())
                append(" · 候选 $candidateCount")
                if (target != null && candidateCount > limit) append("\n当前容量允许导入 $limit 个，优先选择源词库中靠前的候选。")
            }
        } else target?.let {
            "当前记忆词库 ${it.size} 个词条" + if (it.isEmpty()) "" else " · 点按词条可删除"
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

    private inner class Rows : RecyclerView.Adapter<Holder>() {
        private var items = emptyList<Row>()

        // Switching dictionaries can move thousands of shared words. Swap the snapshot in one update.
        fun replace(next: List<Row>) {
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
            cell.addView(title, LinearLayout.LayoutParams(-1, -2))
            cell.addView(detail, LinearLayout.LayoutParams(-1, -2))
            ViewCompat.setScreenReaderFocusable(cell, true)
            return Holder(cell, title, detail)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = items[position]
            holder.title.text = row.word
            holder.detail.text = row.detail
            holder.detail.visibility = if (row.detail.isEmpty()) View.GONE else View.VISIBLE
            holder.itemView.apply {
                setOnClickListener(if (row.editable) View.OnClickListener { confirmDelete(row.word) } else null)
                isClickable = row.editable
                isFocusable = row.editable
                contentDescription = if (row.editable) "${row.word}，点按删除" else null
            }
        }
    }

    private class Holder(view: View, val title: TextView, val detail: TextView) : RecyclerView.ViewHolder(view)
}
