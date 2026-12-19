package io.mo.xatype.ui

import android.os.Bundle
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ThemeStoreActivity : SettingsActivity() {
    private lateinit var kit: SettingsKit
    private lateinit var body: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var search: AppCompatEditText
    private val client by lazy { ThemeStoreClient(this) }
    private var query = ""
    private var cursor: String? = null
    private var selected: String? = null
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
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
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
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestFocus()
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::back)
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
                        AppearancePresetStore.importScheme(ConfigManager.getLocalPrefs(this), result.document)
                            ?: error("无法保存配置")
                    }
                    imported.onSuccess { toast("已导入「${it.name}」，可在我的外观配置中应用") }
                        .onFailure { toast("导入失败：${it.message}") }
                }
                is AppearanceSchemeTransfer.Result.Failed -> toast("${result.action}失败：${result.message}")
                else -> Unit
            }
            selected?.let { showDetail(it) } ?: showList()
        }
        query = savedInstanceState?.getString("query").orEmpty()
        sort = savedInstanceState?.getString("sort") ?: "hot"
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
        super.onSaveInstanceState(outState)
    }

    private val gap get() = kit.dimen(R.dimen.space_sm)
    private val inset get() = kit.dimen(R.dimen.space_lg)
    private val touch get() = kit.dimen(R.dimen.settings_touch_height)
    private lateinit var scroll: NestedScrollView
    private var sort = "hot"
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
            if (childCount > 0) marginStart = gap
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
            composing || selected != null -> showList()
            sort == "mine" -> { sort = "hot"; showList() }
            else -> finish()
        }
    }

    private fun reset(id: String? = null) {
        selected = id
        composing = false
        loadJob?.cancel()
        body.removeAllViews()
        content = column()
        scroll.scrollTo(0, 0)
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(body.windowToken, 0)
    }

    private fun search() {
        query = search.text.toString().trim()
        showList()
    }

    private fun showList(append: Boolean = false) {
        if (downloading || draft.busy) return
        if (!append) {
            reset()
            cursor = null
            val user = client.user
            val tools = row()
            tools.item(action(user?.optString("nickname") ?: "登录 / 注册") { account() }.apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, 1f)
            tools.item(action("网页版") {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ThemeStoreClient.SITE))) }
                    .onFailure { toast("无法打开浏览器") }
            })
            tools.item(action("＋ 投稿", true) { signedIn { showSubmission() } }, 0.8f)
            body.addView(tools)
            search = field("搜索主题或标签", 100, query).apply {
                background = kit.rounded(R.color.surface_light, R.dimen.radius_lg)
                imeOptions = EditorInfo.IME_ACTION_SEARCH
                setOnEditorActionListener { _, code, _ ->
                    if (code == EditorInfo.IME_ACTION_SEARCH) { search(); true } else false
                }
            }
            body.addView(row().apply {
                setPadding(0, inset, 0, gap)
                item(search, 1f)
                item(action("搜索") { search() })
            })
            val tabs = row()
            for ((key, title) in mapOf("hot" to "热门", "latest" to "最新", "likes" to "高赞", "mine" to "我的投稿")) {
                tabs.item(action(title, sort == key) {
                    val select = {
                        SettingsKit.tickHaptic(body)
                        sort = key
                        search()
                    }
                    if (key == "mine") signedIn(select) else select()
                }.apply { if (sort != key) background = kit.selectableBackground() }, if (key == "mine") 1.6f else 1f)
            }
            body.addView(tabs)
            body.addView(content)
        } else content.removeViewAt(content.childCount - 1)
        val progress = kit.sectionHeader("正在加载…")
        content.addView(progress)
        val next = cursor
        val filter = sort
        val keyword = query
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.list(keyword, next, filter) } }
            content.removeView(progress)
            result.onSuccess { page ->
                cursor = page.nextCursor
                if (!append && page.themes.isEmpty()) {
                    panel(content).addView(action(when {
                        query.isNotEmpty() -> "没有匹配的主题，清空搜索"
                        sort == "mine" -> "还没有投稿，去投稿"
                        else -> "暂无主题，点此刷新"
                    }) {
                        if (query.isEmpty() && sort == "mine") showSubmission()
                        else { query = ""; showList() }
                    })
                }
                page.themes.forEach { theme ->
                    val card = panel(content)
                    addPreview(card, theme.previews.firstOrNull())
                    metadata(card, theme)
                    card.foreground = kit.selectableBackground()
                    card.setOnClickListener { showDetail(theme.id) }
                }
                if (cursor != null) content.addView(action("加载更多") { showList(true) })
            }.onFailure { failure(content, it) { showList(append) } }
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

    private fun showDetail(id: String) {
        if (downloading) return
        reset(id)
        body.addView(content)
        val progress = kit.sectionHeader("正在加载…")
        content.addView(progress)
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.detail(id) } }
            content.removeView(progress)
            result.onSuccess { theme ->
                val card = panel(content)
                theme.previews.forEach { addPreview(card, it) }
                val metadataSummary = metadata(card, theme)
                if (theme.description.isNotBlank()) card.addView(kit.label(theme.description, 16f, R.color.text_primary)
                    .apply { setPadding(0, inset, 0, 0) })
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
            addView(password, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
        }
        val label = if (register) "注册" else "登录"
        val dialog = EditorDialog(kit, "商店$label", form, confirm = label, cancel = "取消")
        form.addView(action(if (register) "已有账号，去登录" else "注册商店账号") {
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
        val loading = kit.sectionHeader("正在加载评论…", true)
        parent.addView(loading)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.comments(id, cursor) } }
            if (selected != id || parent.parent !== content) return@launch
            parent.removeView(loading)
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
                parent.addView(retry)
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

    private fun showSubmission() {
        reset()
        composing = true
        body.addView(kit.label("投稿", 22f, R.color.text_primary, true))
        val source = panel(body)
        source.addView(kit.rowTitle(draft.scheme?.name ?: draft.filename.ifBlank { "主题包" }))
        source.addView(row().apply {
            item(action("我的外观配置") {
                val saved = AppearancePresetStore.saved(ConfigManager.getLocalPrefs(this@ThemeStoreActivity))
                if (saved.isEmpty()) toast("暂无已保存的外观配置")
                else {
                    val list = column()
                    val dialog = EditorDialog(kit, "选择外观配置", list, confirm = "取消")
                    saved.forEach { scheme ->
                        list.addView(action(scheme.name) {
                            dialog.dismiss()
                            draft.file = null
                            draft.scheme = scheme
                            if (draft.title.isBlank()) draft.title = scheme.name
                            showSubmission()
                        })
                    }
                    dialog.show()
                }
            }, 1f)
            item(action("选择文件") { chooseFile.launch(arrayOf("*/*")) }, 1f)
        })
        val images = panel(body)
        images.addView(kit.rowTitle("预览图  ${draft.pictures.size} / 4"))
        val strip = row()
        images.addView(strip)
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
        if (draft.pictures.size < 4) images.addView(action("＋ 添加预览图") { choosePictures.launch(arrayOf("image/*")) })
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
                    EditorDialog(kit, "确认投稿？", message = "主题包和预览图上架后将公开。", confirm = "上传", cancel = "取消") {
                        draft.submit(this, client)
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
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) { runCatching { client.preview(path) }.getOrNull() }
            if (bitmap != null && image.isAttachedToWindow) {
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
