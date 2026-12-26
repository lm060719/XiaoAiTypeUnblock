package io.mo.xatype.ui

import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.doOnNextLayout
import androidx.core.view.isNotEmpty
import androidx.core.widget.doAfterTextChanged
import org.json.JSONObject
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.Toolbar
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import io.mo.xatype.R
import io.mo.xatype.config.AppearancePresetStore
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.config.AppearancePresetStore.ForkSource
import io.mo.xatype.config.AppearancePresetStore.Scheme
import io.mo.xatype.config.AppearanceSchemeFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ThemeStoreActivity : SettingsActivity() {
    private lateinit var kit: SettingsKit
    private lateinit var body: LinearLayout
    private lateinit var content: LinearLayout
    private var signedInUser by mutableStateOf(false)
    private var search by mutableStateOf<AppCompatEditText?>(null)
    private lateinit var pageHeader: View
    private val client by lazy { ThemeStoreClient(this) }
    private var query = ""
    private data class Listing(val query: String, val sort: String)
    private data class Position(val pages: Int, val y: Int)
    private val positions = object : LinkedHashMap<Listing, Position>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Listing, Position>?) = size > 8
    }
    private var listingKey: Listing? = null
    private var pageCount = 0
    private var shelfIds = emptySet<String>()
    private var cursor: String? = null
    private var selected: String? = null
    private val detailHistory = arrayListOf<String>()
    private var loadJob: Job? = null
    private val transfer by lazy { ViewModelProvider(this)[AppearanceSchemeTransfer::class.java] }
    private var downloadDialog: AlertDialog? = null
    private val downloading get() = transfer.busy

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = SettingsKit(this)
        val style = ShapeUiStyle(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.color(R.color.background_light))
            isFocusableInTouchMode = true
        }
        val toolbar = Toolbar(this).apply {
            title = "主题商店"
            setTitleTextColor(style.primary)
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(style.primary)
            setNavigationContentDescription("返回")
            setNavigationOnClickListener { back() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, style.dp(ShapeUiStyle.BUTTON)))
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, side, side, side)
        }
        scroll = NestedScrollView(this).apply { addView(body) }
        val stage = ComposeView(this).apply {
            setContent {
                StoreStage(scroll, search, sort, signedInUser, ::onBarHeight,
                    ::back, ::submitSearch, ::chooseSort, ::navigate)
            }
        }
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestFocus()
        if (kit.miuiX) SettingsWindow.applyPage(window, root, toolbar, onBack = ::back)
        else SettingsWindow.apply(window, root)
        pageHeader = root.getChildAt(0)
        onBackPressedDispatcher.addCallback(this) { back() }
        draft.result.observe(this) { outcome ->
            if (outcome == null) return@observe
            draft.result.value = null
            outcome.onSuccess {
                SettingsKit.confirmHaptic(body)
                toast(if (it == "approved") "主题已上架" else "已投稿，等待审核")
                draft.clearDraft()
                sort = "mine"
                query = ""
                showList()
            }.onFailure {
                toast(it.message ?: "上传失败")
                showSubmission()
            }
        }
        transfer.result.observe(this) { result ->
            if (result == null) return@observe
            transfer.consumeResult()
            downloadDialog?.dismiss()
            downloadDialog = null
            when (result) {
                is AppearanceSchemeTransfer.Result.Imported -> {
                    val imported = runCatching {
                        AppearancePresetStore.importScheme(ConfigManager.getLocalPrefs(this), result.document, result.source)
                            ?: error("无法保存配置")
                    }
                    imported.onSuccess {
                        if (it.source == null) toast("已导入「${it.name}」，可在我的外观配置中应用")
                        else EditorDialog(kit, "已创建「${it.name}」", message =
                            "在「我的外观配置」中应用副本，修改后覆盖保存。回到商店「投稿」选择该副本即可发布分支。").show()
                    }
                        .onFailure { toast("导入失败：${it.message}") }
                }
                is AppearanceSchemeTransfer.Result.Failed -> toast("${result.action}失败：${result.message}")
                else -> Unit
            }
            selected?.let { showDetail(it) } ?: showList()
        }
        query = savedInstanceState?.getString("query").orEmpty()
        sort = savedInstanceState?.getString("sort") ?: "hot"
        savedInstanceState?.getStringArrayList("detailHistory")?.let { detailHistory.addAll(it) }
        val incoming = ThemeStoreClient.installId(intent.data)
        val initial = if (savedInstanceState == null) incoming else savedInstanceState.getString("selected")
        if (downloading) {
            selected = initial
            showDownloadDialog()
        } else if (draft.busy || savedInstanceState?.getBoolean("composing") == true) showSubmission()
        else if (initial != null) showDetail(initial)
        else {
            if (intent.data != null && savedInstanceState == null) toast("主题链接无效")
            showList()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", query)
        outState.putString("sort", sort)
        outState.putBoolean("composing", composing)
        outState.putString("selected", selected)
        outState.putStringArrayList("detailHistory", ArrayList(detailHistory))
        super.onSaveInstanceState(outState)
    }

    private val gap get() = kit.dimen(R.dimen.space_sm)
    private val inset get() = kit.dimen(R.dimen.space_lg)
    private val touch get() = kit.dimen(R.dimen.settings_touch_height)
    private lateinit var scroll: NestedScrollView
    private var sort by mutableStateOf("hot")
    private var composing = false
    private val draft by lazy { ViewModelProvider(this)[ThemeSubmission::class.java] }
    private val chooseFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && composing && !draft.busy) {
            val name = runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment.orEmpty()
            if (name.substringAfterLast('.').lowercase() !in listOf("zip", "json")) toast("请选择 JSON 或 ZIP 主题包")
            else {
                draft.file = uri
                draft.filename = name
                draft.scheme = null
                showSubmission()
            }
        }
    }
    private val choosePictures = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty() && composing && !draft.busy) {
            val all = (draft.pictures + uris).distinct()
            if (all.size > 4) toast("最多选择 4 张预览图")
            else {
                draft.pictures = all
                showSubmission()
            }
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun LinearLayout.item(view: View, weight: Float = 0f) {
        addView(view, LinearLayout.LayoutParams(if (weight > 0) 0 else -2, -2, weight).apply {
            if (isNotEmpty()) marginStart = gap
        })
    }

    private fun LinearLayout.addControl(view: View) {
        addView(view, LinearLayout.LayoutParams(-1, -2).apply {
            if (isNotEmpty()) topMargin = gap
        })
    }

    private fun panel(parent: LinearLayout) = kit.card().apply {
        setPadding(inset, inset, inset, inset)
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = inset })
    }

    private fun action(label: String, primary: Boolean = false, click: () -> Unit) =
        kit.label(label, 15f, if (primary) R.color.on_primary else R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            minimumHeight = touch
            minimumWidth = touch
            setPadding(gap, gap, gap, gap)
            background = kit.pressable(if (primary) R.color.primary else R.color.surface_light, R.dimen.radius_lg)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.Button"
                }
            }
            setOnClickListener { click() }
        }

    private fun field(label: String, limit: Int, value: String = "", multi: Boolean = false) =
        kit.editorInput().apply {
            hint = label
            setSingleLine(!multi)
            if (multi) minLines = 3
            filters = arrayOf(InputFilter.LengthFilter(limit))
            setText(value)
            textSize = 16f
        }

    private fun back() {
        when {
            draft.busy -> toast("正在上传，请稍候")
            selected != null && detailHistory.isNotEmpty() -> showDetail(detailHistory.removeAt(detailHistory.lastIndex))
            composing || selected != null -> showList()
            sort == "mine" -> { sort = "hot"; showList() }
            else -> finish()
        }
    }

    private var listTop = 0
    private var listBottom = 0

    // Compose measures the bars after the AndroidView. Apply changes outside that
    // measure pass and reuse the last insets before laying out a cached list.
    private fun onBarHeight(top: Boolean, height: Int) {
        if (top) listTop = height else listBottom = height
        body.post {
            if (listingKey != null) body.setPadding(inset, listTop, inset, listBottom)
        }
    }

    private fun reset(id: String? = null, listing: Boolean = false) {
        listingKey?.let { key ->
            if (pageCount > 0) positions[key] = Position(pageCount, scroll.scrollY)
        }
        listingKey = null
        pageCount = 0
        pageHeader.visibility = if (listing) View.GONE else View.VISIBLE
        search = null
        if (listing) body.setPadding(inset, listTop, inset, listBottom)
        else body.setPadding(inset, inset, inset, inset)
        if (id == null) detailHistory.clear()
        selected = id
        composing = false
        loadJob?.cancel()
        body.removeAllViews()
        content = column()
        scroll.scrollTo(0, 0)
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(body.windowToken, 0)
    }

    private fun submitSearch() {
        query = search?.text?.toString()?.trim().orEmpty()
        showList()
    }

    private fun chooseSort(value: String) {
        SettingsKit.tickHaptic(body)
        if (sort == value) client.refreshList(query, sort)
        sort = value
        submitSearch()
    }

    private fun navigate(index: Int) {
        when (index) {
            0 -> { query = ""; sort = "hot"; showList() }
            1 -> signedIn { query = ""; sort = "mine"; showList() }
            2 -> signedIn { showSubmission() }
            3 -> account()
            4 -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ThemeStoreClient.SITE))) }
                .onFailure { toast("无法打开浏览器") }
        }
    }

    private fun showList(append: Boolean = false) {
        if (downloading || draft.busy) return
        if (!append) {
            reset(listing = true)
            listingKey = Listing(query, sort)
            cursor = null
            shelfIds = emptySet()
            signedInUser = client.user != null
            search = field("搜索主题或标签", 100, query).apply {
                background = null
                setPadding(0, 0, 0, 0)
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setOnEditorActionListener { _, code, _ ->
                    if (code == EditorInfo.IME_ACTION_SEARCH) { submitSearch(); true } else false
                }
            }
            body.addView(content)
        } else content.removeViewAt(content.childCount - 1)
        val next = cursor
        val filter = sort
        val keyword = query
        val cached = client.cachedList(keyword, next, filter)
        val position = if (!append && cached != null) positions[listingKey] else null
        val progress = if (cached == null) kit.sectionHeader("正在加载…").also { content.addView(it) } else null
        loadJob = lifecycleScope.launch {
            val result = if (cached != null) Result.success(cached) else withContext(Dispatchers.IO) {
                runCatching { client.list(keyword, next, filter) }
            }
            if (progress != null) content.removeView(progress)
            result.onSuccess { page ->
                cursor = page.nextCursor
                if (!append && page.themes.isEmpty()) {
                    panel(content).addView(action(when {
                        query.isNotEmpty() -> "没有匹配的主题，清空搜索"
                        sort == "mine" -> "还没有投稿，去投稿"
                        else -> "暂无主题，点此刷新"
                    }) {
                        if (query.isEmpty() && sort == "mine") showSubmission()
                        else { client.refreshList(query, sort); query = ""; showList() }
                    })
                }
                if (!append && filter == "hot" && keyword.isEmpty() && page.themes.size > 6) {
                    showRecommendations(page.themes)
                } else {
                    showGallery(page.themes.filterNot { it.id in shelfIds },
                        single = !append && cursor == null && page.themes.size == 1)
                }
                pageCount++
                if (position != null) {
                    while (pageCount < position.pages) {
                        val more = client.cachedList(keyword, cursor ?: break, filter) ?: break
                        showGallery(more.themes.filterNot { it.id in shelfIds })
                        cursor = more.nextCursor
                        pageCount++
                    }
                    val restored = content
                    scroll.doOnNextLayout {
                        if (content === restored) scroll.scrollTo(0, position.y)
                    }
                }
                if (cursor != null) content.addView(action("加载更多") { showList(true) })
            }.onFailure { failure(content, it) { showList(append) } }
        }
    }

    private suspend fun showRecommendations(themes: List<ThemeStoreClient.Theme>) {
        val top = themes.take(6)
        showGallery(top)
        val latest = (client.cachedList("", null, "latest")?.themes ?: withContext(Dispatchers.IO) {
            runCatching { client.list("", null, "latest").themes }.getOrDefault(emptyList())
        }).filterNot { item -> top.any { it.id == item.id } }.take(6)
        shelfIds = latest.map { it.id }.toSet()
        val remaining = themes.drop(6).filterNot { it.id in shelfIds }
        if (latest.isNotEmpty()) {
            content.addView(row().apply {
                item(kit.label("上新专区", 18f, R.color.text_primary, true), 1f)
                item(action("查看更多  ›") { chooseSort("latest") }.apply {
                    background = kit.selectableBackground()
                    setTextColor(kit.color(R.color.text_secondary))
                })
            })
            showGallery(latest)
            if (remaining.isNotEmpty() || cursor != null) {
                content.addView(kit.label("更多主题", 18f, R.color.text_primary, true).apply {
                    setPadding(0, gap, 0, inset)
                })
            }
        }
        showGallery(remaining)
    }

    private fun showGallery(themes: List<ThemeStoreClient.Theme>, single: Boolean = false) {
        val columns = when {
            single -> 1
            resources.configuration.screenWidthDp >= 720 -> 6
            else -> 3
        }
        themes.chunked(columns).forEach { group ->
            val line = row().apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
            content.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = inset })
            group.forEach { theme ->
                val tile = column()
                if (single) line.addView(tile, LinearLayout.LayoutParams(
                    minOf(kit.dp(420), resources.displayMetrics.widthPixels - 2 * inset), -2))
                else line.item(tile, 1f)
                val preview = object : androidx.appcompat.widget.AppCompatImageView(this) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val w = MeasureSpec.getSize(widthMeasureSpec)
                        setMeasuredDimension(w, if (single) w else w * 4 / 3)
                    }
                }.apply {
                    background = kit.rounded(R.color.surface_light, R.dimen.radius_lg)
                    clipToOutline = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(R.drawable.ic_shape_keyboard)
                }
                tile.addView(preview, LinearLayout.LayoutParams(-1, -2))
                theme.previews.firstOrNull()?.let { loadPreview(preview, it, !single) }
                tile.addView(kit.label(if (theme.isFork) "分支 · ${theme.title}" else theme.title, 15f, R.color.text_primary).apply {
                    setPadding(gap, gap, gap, 0)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (theme.status != "approved") {
                    val status = when (theme.status) {
                        "pending" -> "审核中"
                        "rejected" -> "已退回  ${theme.reason}"
                        else -> "已下架"
                    }
                    tile.addView(kit.label(status, 13f, R.color.text_secondary))
                }
                tile.foreground = kit.selectableBackground()
                tile.setOnClickListener { showDetail(theme.id) }
            }
            repeat(columns - group.size) { line.item(View(this), 1f) }
        }
    }

    private fun metadata(card: LinearLayout, theme: ThemeStoreClient.Theme): android.widget.TextView {
        card.addView(kit.label(theme.title, 21f, R.color.text_primary, true).apply { setPadding(0, gap, 0, 0) })
        card.addView(kit.label(theme.author, 15f, R.color.text_secondary))
        if (theme.tags.isNotBlank()) card.addView(kit.label(theme.tags, 14f, R.color.primary_variant, true))
        val summary = when (theme.status) {
            "approved" -> "${theme.downloads} 下载    ·    ${theme.likes} 赞    ·    ${theme.comments} 评论"
            "pending" -> "审核中"
            "rejected" -> "已退回  ${theme.reason}"
            else -> "已下架"
        }
        return kit.label(summary, 14f, R.color.text_secondary).apply { setPadding(0, gap, 0, 0); card.addView(this) }
    }

    private fun failure(parent: LinearLayout, error: Throwable, retry: () -> Unit) {
        parent.addView(action("${error.message ?: "加载失败"} · 点击重试") {
            if (sort == "mine" && client.user == null) account() else retry()
        })
    }

    private fun openRelated(id: String) {
        val previous = detailHistory.indexOf(id)
        if (previous >= 0) detailHistory.subList(previous, detailHistory.size).clear()
        else selected?.let { detailHistory.add(it) }
        showDetail(id)
    }

    private fun showDetail(id: String) {
        if (downloading) return
        reset(id)
        body.addView(content)
        val cached = client.cachedDetail(id)
        val progress = if (cached == null) kit.sectionHeader("正在加载…").also { content.addView(it) } else null
        loadJob = lifecycleScope.launch {
            val result = if (cached != null) Result.success(cached) else withContext(Dispatchers.IO) {
                runCatching { client.detail(id) }
            }
            if (progress != null) content.removeView(progress)
            result.onSuccess { theme ->
                val card = panel(content)
                theme.previews.forEach { addPreview(card, it) }
                val metadataSummary = metadata(card, theme)
                if (theme.description.isNotBlank()) card.addView(kit.label(theme.description, 16f, R.color.text_primary)
                    .apply { setPadding(0, inset, 0, 0) })
                val source = theme.source
                if (source != null) {
                    card.addControl(action("源自 ${source.title} v${source.version} · ${source.nickname}  ›") { openRelated(source.id) })
                } else if (theme.isFork) card.addView(kit.rowTitle("原主题已不可用"))
                if (theme.forks.isNotEmpty()) {
                    val forks = panel(content)
                    forks.addView(kit.rowTitle("最新分支"))
                    theme.forks.forEach {
                        forks.addControl(action("${it.title} · ${it.nickname}  ›") { openRelated(it.id) })
                    }
                }
                if (theme.status != "approved") return@onSuccess
                val actions = row().apply { setPadding(0, inset, 0, 0) }
                fun likeLabel(liked: Boolean, count: Int) = if (liked) "♥ 已赞  $count" else "♡ 点赞  $count"
                val like = action(likeLabel(theme.liked, theme.likes)) {}
                like.setOnClickListener {
                    signedIn {
                        mutate(like, { client.like(id) }) {
                            like.text = likeLabel(it.getBoolean("liked"), it.getInt("likeCount"))
                            if (like.isAttachedToWindow) metadataSummary.text =
                                "${theme.downloads} 下载    ·    ${it.getInt("likeCount")} 赞    ·    ${theme.comments} 评论"
                        }
                    }
                }
                actions.item(like, 1f)
                actions.item(action("下载并导入", true) { confirmImport(theme) }, 1.4f)
                content.addView(actions)
                if (theme.version > 0) content.addControl(action("创建分支") { createFork(theme) })
                val comments = panel(content)
                val heading = row()
                heading.item(kit.rowTitle("评论"), 1f)
                heading.item(action("写评论") { signedIn { writeComment(id) } })
                comments.addView(heading)
                loadComments(id, comments, null)
            }.onFailure { failure(content, it) { showDetail(id) } }
        }
    }
    private fun <T> mutate(button: View, work: () -> T, success: (T) -> Unit) {
        if (!button.isEnabled) return
        button.isEnabled = false
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching(work) }
            button.isEnabled = true
            result.onSuccess {
                SettingsKit.confirmHaptic(body)
                success(it)
            }.onFailure { toast(it.message ?: "操作失败") }
        }
    }

    private fun signedIn(next: () -> Unit) {
        if (client.user == null) account(afterLogin = next) else next()
    }

    private fun account(register: Boolean = false, afterLogin: (() -> Unit)? = null) {
        val current = client.user
        if (current != null) {
            EditorDialog(kit, current.getString("username"), confirm = "退出登录", cancel = "取消") {
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { client.logout() } }
                    if (result.isFailure) toast("已退出本机，服务器会话注销失败")
                    draft.clearDraft()
                    sort = "hot"
                    showList()
                }
            }.show()
            return
        }
        val name = field("用户名", 64)
        val password = field(if (register) "密码（至少 8 位）" else "密码", 128).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
        }
        val form = column().apply {
            setPadding(inset, 0, inset, 0)
            addView(name)
            addControl(password)
        }
        val label = if (register) "注册" else "登录"
        val dialog = EditorDialog(kit, "商店$label", form, confirm = label, cancel = "取消")
        form.addControl(action(if (register) "已有账号，去登录" else "注册商店账号") {
            dialog.dismiss()
            account(!register, afterLogin)
        })
        dialog.positive.setOnClickListener {
            val username = name.text.toString().trim()
            val secret = password.text.toString()
            if (username.isEmpty() || secret.isEmpty()) return@setOnClickListener toast("请输入用户名和密码")
            mutate(it, { client.authenticate(username, secret, register) }) {
                dialog.dismiss()
                if (afterLogin != null) afterLogin() else selected?.let(::showDetail) ?: showList()
            }
        }
        dialog.show()
    }

    private fun loadComments(id: String, parent: LinearLayout, cursor: String?) {
        val cached = client.cachedComments(id, cursor)
        val loading = if (cached == null) kit.sectionHeader("正在加载评论…", true).also { parent.addView(it) } else null
        lifecycleScope.launch {
            val result = if (cached != null) Result.success(cached) else withContext(Dispatchers.IO) {
                runCatching { client.comments(id, cursor) }
            }
            if (selected != id || parent.parent !== content) return@launch
            if (loading != null) parent.removeView(loading)
            result.onSuccess { page ->
                val items = page.getJSONArray("items")
                if (cursor == null && items.length() == 0) parent.addView(kit.sectionHeader("暂无评论", true))
                for (i in 0 until items.length()) {
                    val comment = items.getJSONObject(i)
                    parent.addView(kit.divider())
                    renderComment(id, parent, comment, false)
                    val replies = comment.getJSONArray("replies")
                    for (j in 0 until replies.length()) renderComment(id, parent, replies.getJSONObject(j), true)
                }
                if (!page.isNull("nextCursor")) {
                    val more = action("更多评论") {}
                    more.setOnClickListener {
                        parent.removeView(more)
                        loadComments(id, parent, page.getString("nextCursor"))
                    }
                    parent.addView(more)
                }
            }.onFailure { err ->
                val retry = action("${err.message} · 重试") {}
                retry.setOnClickListener { parent.removeView(retry); loadComments(id, parent, cursor) }
                parent.addControl(retry)
            }
        }
    }

    private fun renderComment(id: String, parent: LinearLayout, item: JSONObject, reply: Boolean) {
        val author = item.getJSONObject("author")
        val name = author.getString("nickname").ifBlank { author.getString("username") }
        val key = item.getString("id")
        val block = column().apply { setPadding(if (reply) inset else 0, gap, 0, gap) }
        val header = row()
        val date = android.text.format.DateUtils.getRelativeTimeSpanString(item.getLong("createdAt"))
        header.item(kit.label("$name · $date", 14f, R.color.text_secondary, true), 1f)
        if (!reply) header.item(action("回复") { signedIn { writeComment(id, key, name) } })
        if (client.user?.optString("id") == author.getString("id")) {
            header.item(action("删除") {
                EditorDialog(kit, "删除这条评论？", confirm = "删除", cancel = "取消", destructive = true) {
                    mutate(header, { client.deleteComment(key) }) { if (selected == id) showDetail(id) }
                }.show()
            })
        }
        block.addView(header)
        block.addView(kit.label(item.getString("content"), 16f, R.color.text_primary))
        parent.addView(block)
    }

    private fun writeComment(id: String, parent: String? = null, name: String = "") {
        val input = field("写下你的想法", 300, multi = true)
        val dialog = EditorDialog(kit, if (parent == null) "写评论" else "回复 $name", input,
            confirm = "发布", cancel = "取消")
        dialog.positive.setOnClickListener {
            val message = input.text.toString().trim()
            if (message.isBlank()) return@setOnClickListener toast("请输入评论内容")
            mutate(it, { client.comment(id, message, parent) }) {
                dialog.dismiss()
                toast("已发布")
                if (selected == id) showDetail(id)
            }
        }
        dialog.show()
    }

    private fun createFork(theme: ThemeStoreClient.Theme) {
        val origin = ForkSource(theme.id, theme.title, theme.version)
        val choices = column()
        val dialog = EditorDialog(kit, "创建分支 · ${theme.title} v${theme.version}", choices, confirm = "取消")
        choices.addControl(action("下载为可编辑副本", true) {
            dialog.dismiss()
            transfer.importTheme(this, theme.id, origin, theme.sha256)
            showDownloadDialog()
        })
        choices.addControl(action("使用已修改的本地方案") {
            dialog.dismiss()
            signedIn { chooseScheme(origin) }
        })
        dialog.show()
    }

    private fun chooseScheme(origin: ForkSource? = null) {
        val prefs = ConfigManager.getLocalPrefs(this)
        val saved = AppearancePresetStore.saved(prefs).filter { origin == null || it.source == null || it.source == origin }
        if (saved.isEmpty()) return toast("暂无可用的外观配置")
        val list = column()
        val dialog = EditorDialog(kit, "选择外观配置", list, confirm = "取消")
        saved.forEach { scheme ->
            val label = scheme.source?.let { "${scheme.name} · 源自 ${it.title} v${it.version}" } ?: scheme.name
            list.addControl(action(label) {
                dialog.dismiss()
                if (origin == null || scheme.source != null) selectScheme(scheme)
                else EditorDialog(kit, "创建分支副本？",
                    message = "确认「${scheme.name}」基于「${origin.title}」v${origin.version} 修改。原方案会保留。",
                    confirm = "创建", cancel = "取消") {
                    val document = AppearanceSchemeFile.Document(scheme.name, scheme.snapshot)
                    runCatching {
                        AppearancePresetStore.importScheme(prefs, document, origin, modified = true)
                            ?: error("无法保存配置")
                    }.onSuccess(::selectScheme).onFailure { toast(it.message ?: "创建失败") }
                }.show()
            })
        }
        dialog.show()
    }

    private fun selectScheme(scheme: Scheme) {
        if (draft.title.isBlank() || draft.title == draft.scheme?.name) draft.title = scheme.name
        draft.file = null
        draft.scheme = scheme
        showSubmission()
    }

    private fun showSubmission() {
        reset()
        composing = true
        val origin = draft.scheme?.source
        body.addView(kit.label(if (origin == null) "投稿" else "投稿分支", 22f, R.color.text_primary, true))
        val source = panel(body)
        source.addView(kit.rowTitle(draft.scheme?.name ?: draft.filename.ifBlank { "主题包" }))
        origin?.let { source.addControl(action("源自 ${it.title} v${it.version}  ›") { showDetail(it.id) }) }
        source.addControl(row().apply {
            item(action("我的外观配置") { chooseScheme() }, 1f)
            item(action("选择文件") { chooseFile.launch(arrayOf("*/*")) }, 1f)
        })
        val images = panel(body)
        images.addView(kit.rowTitle("预览图  ${draft.pictures.size} / 4"))
        val strip = row()
        if (draft.pictures.isNotEmpty()) images.addControl(strip)
        draft.pictures.forEachIndexed { index, uri ->
            val thumbnail = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = kit.rounded(R.color.background_light)
                clipToOutline = true
                contentDescription = "移除预览图 ${index + 1}"
                setOnClickListener { draft.pictures = draft.pictures - uri; showSubmission() }
            }
            strip.item(thumbnail, 1f)
            thumbnail.layoutParams.height = touch * 2
            lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    runCatching {
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        fun decode() = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        decode()
                        options.inJustDecodeBounds = false
                        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 512) options.inSampleSize *= 2
                        decode()
                    }.getOrNull()
                }
                if (bitmap != null) thumbnail.setImageBitmap(bitmap)
                else thumbnail.setImageResource(android.R.drawable.ic_dialog_alert)
            }
        }
        if (draft.pictures.size < 4) images.addControl(action("＋ 添加预览图") { choosePictures.launch(arrayOf("image/*")) })
        val form = panel(body)
        fun entry(hint: String, length: Int, value: String, multi: Boolean = false, changed: (String) -> Unit) {
            val input = field(hint, length, value, multi)
            input.doAfterTextChanged { changed(it.toString()) }
            form.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
        entry("主题名（默认使用包内名称）", 64, draft.title) { draft.title = it }
        entry("简介", 500, draft.description, true) { draft.description = it }
        entry("标签，用逗号分隔", 168, draft.tags) { draft.tags = it }
        body.addView(action(if (draft.busy) "上传中…" else "提交投稿", true) {
            when {
                draft.file == null && draft.scheme == null -> toast("请选择主题包")
                draft.pictures.isEmpty() -> toast("请添加预览图")
                else -> signedIn {
                    val message = if (origin == null) "主题包和预览图上架后将公开。"
                        else "我已获得「${origin.title}」v${origin.version} 的改编和公开发布授权。分支将作为新主题投稿，原主题保持不变。"
                    EditorDialog(kit, if (origin == null) "确认投稿？" else "确认分支授权", message = message,
                        confirm = if (origin == null) "上传" else "已获授权并上传", cancel = "取消") {
                        draft.submit(this, client, reuseConfirmed = origin != null)
                        showSubmission()
                    }.show()
                }
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = inset })
        if (draft.busy) {
            fun disable(view: View) {
                view.isEnabled = false
                if (view is android.view.ViewGroup) for (i in 0 until view.childCount) disable(view.getChildAt(i))
            }
            for (i in 0 until body.childCount) disable(body.getChildAt(i))
        }
    }

    private fun addPreview(parent: LinearLayout, path: String?) {
        if (path == null) return
        val image = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "主题预览"
            visibility = View.GONE
            background = kit.rounded(R.color.background_light)
            clipToOutline = true
        }
        parent.addView(image, LinearLayout.LayoutParams(-1, -2))
        loadPreview(image, path, false)
    }

    private fun loadPreview(image: ImageView, path: String, thumbnail: Boolean) {
        val owner = content
        lifecycleScope.launch {
            val bitmap = client.cachedPreview(path, thumbnail) ?: withContext(Dispatchers.IO) {
                runCatching { client.preview(path, thumbnail) }.getOrNull()
            }
            if (bitmap != null && owner === content) {
                image.setImageBitmap(bitmap)
                image.visibility = View.VISIBLE
            }
        }
    }

    private fun confirmImport(theme: ThemeStoreClient.Theme) {
        if (downloading) return
        AlertDialog.Builder(this).setTitle("导入「${theme.title}」")
            .setNegativeButton("取消", null)
            .setPositiveButton("导入") { _, _ -> download(theme.id) }.show()
    }

    private fun download(id: String) {
        if (downloading) return
        transfer.importTheme(this, id)
        showDownloadDialog()
    }

    private fun showDownloadDialog() {
        downloadDialog = AlertDialog.Builder(this).setMessage("正在下载主题…").setCancelable(false).show()
    }

    override fun onDestroy() {
        downloadDialog?.dismiss()
        super.onDestroy()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
