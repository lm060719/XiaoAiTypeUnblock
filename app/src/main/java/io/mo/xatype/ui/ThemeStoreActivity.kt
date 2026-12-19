package io.mo.xatype.ui

import android.os.Bundle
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
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, style.dp(ShapeUiStyle.BUTTON)))
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, side, side, side)
        }
        search = AppCompatEditText(this).apply {
            hint = "搜索主题"
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setText(savedInstanceState?.getString("query").orEmpty())
            setOnEditorActionListener { _, action, _ ->
                if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    search()
                    true
                } else false
            }
        }
        body.addView(search)
        body.addView(kit.navRow("搜索", R.drawable.ic_nav_palette) { search() })
        body.addView(kit.navRow("访问网站") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ThemeStoreClient.SITE))) }
                .onFailure { toast("无法打开浏览器") }
        })
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(content)
        root.addView(NestedScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        root.requestFocus()
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::finish)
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
        query = search.text.toString()
        val incoming = ThemeStoreClient.installId(intent.data)
        val initial = savedInstanceState?.getString("selected") ?: incoming
        if (downloading) {
            selected = initial
            showDownloadDialog()
        } else if (initial != null) showDetail(initial)
        else {
            if (intent.data != null) toast("主题链接无效")
            showList()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("query", query)
        outState.putString("selected", selected)
        super.onSaveInstanceState(outState)
    }

    private fun search() {
        query = search.text.toString().trim()
        showList()
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }

    private fun showList(append: Boolean = false) {
        if (downloading) return
        selected = null
        loadJob?.cancel()
        if (!append) {
            cursor = null
            content.removeAllViews()
        } else {
            content.removeViewAt(content.childCount - 1)
        }
        val progress = kit.label("正在加载…", 16f, R.color.text_secondary)
        content.addView(progress)
        val next = cursor
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.list(query, next) } }
            content.removeView(progress)
            result.onSuccess { page ->
                cursor = page.nextCursor
                if (!append && page.themes.isEmpty()) content.addView(kit.label("暂无主题", 16f, R.color.text_secondary))
                page.themes.forEach { theme ->
                    val card = kit.group(content, null, listOf(kit.navRow(theme.title,
                        value = kit.rowValue(theme.author)) { showDetail(theme.id) }))
                    card.layoutParams = (card.layoutParams as LinearLayout.LayoutParams).apply {
                        topMargin = kit.dimen(R.dimen.space_sm)
                    }
                    addPreview(card, theme.previews.firstOrNull()) { showDetail(theme.id) }
                }
                if (cursor != null) content.addView(kit.navRow("加载更多") { showList(true) })
            }.onFailure {
                content.addView(kit.navRow(it.message ?: "加载失败，点击重试") { showList(append) })
            }
        }
    }

    private fun showDetail(id: String) {
        if (downloading) return
        selected = id
        loadJob?.cancel()
        content.removeAllViews()
        content.addView(kit.navRow("返回主题列表") { showList() })
        val progress = kit.label("正在加载…", 16f, R.color.text_secondary)
        content.addView(progress)
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { client.detail(id) } }
            content.removeView(progress)
            result.onSuccess { theme ->
                val card = kit.card().apply {
                    val padding = kit.dimen(R.dimen.space_lg)
                    setPadding(padding, padding, padding, padding)
                    addView(kit.label(theme.title, 22f, R.color.text_primary, bold = true))
                    addView(kit.label(theme.author, 15f, R.color.text_secondary))
                    addView(kit.label("下载 ${theme.downloads} · 点赞 ${theme.likes}", 14f, R.color.text_secondary))
                    if (theme.description.isNotBlank()) addView(kit.label(theme.description, 15f, R.color.text_primary))
                }
                content.addView(card)
                theme.previews.forEach { path -> addPreview(card, path) }
                content.addView(kit.navRow("下载并导入", R.drawable.ic_shape_import) { confirmImport(theme) })
            }.onFailure {
                content.addView(kit.navRow(it.message ?: "加载失败，点击重试") { showDetail(id) })
            }
        }
    }

    private fun addPreview(parent: LinearLayout, path: String?, onClick: (() -> Unit)? = null) {
        if (path == null) return
        val image = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "主题预览"
            visibility = View.GONE
            onClick?.let { setOnClickListener { it() } }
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
