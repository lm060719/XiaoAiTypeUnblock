package io.mo.xatype.ui

import android.content.Intent
import android.content.SharedPreferences
import android.util.LruCache
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import io.mo.xatype.config.AppearanceProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchClearButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import java.text.Collator

internal class AppAppearanceDialog(
    private val activity: AppCompatActivity,
    private val prefs: SharedPreferences
) {
    private val modes = AppearanceProfiles.appModes(prefs.getString(AppearanceProfiles.APP_MODES, null))
        .toList().toMutableStateMap()
    private val choices = listOf("跟随全局", "浅色", "深色")
    private data class App(val name: String, val pkg: String)
    private val icons = LruCache<String, ImageBitmap>(64)
    private val iconSize = SettingsKit(activity).dp(36)

    fun show() {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val host = ComposeView(activity)
        host.setContent {
            ManagerTheme {
                var open by remember { mutableStateOf(true) }
                WindowBottomSheet(
                    show = open,
                    title = "按应用设置",
                    defaultWindowInsetsPadding = false,
                    onDismissRequest = { open = false },
                    onDismissFinished = { root.removeView(host) },
                ) {
                    AppList { open = false }
                }
            }
        }
        root.addView(host, 1, 1)
    }

    @Composable
    private fun AppList(close: () -> Unit) {
        var query by remember { mutableStateOf("") }
        var searching by remember { mutableStateOf(false) }
        var apps by remember { mutableStateOf<List<App>?>(null) }
        var failed by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        fun finishSearch() {
            searching = false
            focus.clearFocus()
        }
        val scroll = rememberLazyListState()
        LaunchedEffect(Unit) {
            val configured = modes.keys.toSet()
            val result = withContext(Dispatchers.IO) { runCatching { loadApps(configured) } }
            failed = result.isFailure
            apps = result.getOrElse { configured.map { App(it, it) } }
        }
        val visible = remember(apps, query) {
            val term = query.trim()
            apps.orEmpty().filter { it.name.contains(term, true) || it.pkg.contains(term, true) }
        }
        LaunchedEffect(query) { scroll.scrollToItem(0) }
        Column(Modifier.fillMaxWidth().fillMaxHeight(.74f).navigationBarsPadding().padding(bottom = 12.dp)) {
            CompositionLocalProvider(LocalContentColor provides MiuixTheme.colorScheme.onSurface) {
                InputField(
                    modifier = Modifier.fillMaxWidth(),
                    color = MiuixTheme.colorScheme.surfaceContainerHighest,
                    query = query, onQueryChange = { query = it },
                    onSearch = { finishSearch() },
                    expanded = searching || query.isNotEmpty(), onExpandedChange = { searching = it },
                    label = "搜索应用或包名",
                    trailingIcon = { if (query.isNotEmpty()) SearchClearButton(onClick = { query = "" }) },
                )
            }
            // Only shrink the results viewport. The footer stays behind the keyboard.
            Box(
                Modifier.weight(1f).fillMaxWidth().recalculateWindowInsets().imePadding(),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    apps == null -> CircularProgressIndicator()
                    visible.isEmpty() -> Text(if (failed) "应用列表加载失败" else "未找到应用",
                        color = MiuixTheme.colorScheme.onSurfaceVariantActions)
                    else -> LazyColumn(state = scroll) {
                        items(visible, key = { it.pkg }) { app ->
                            AppRow(app, ::finishSearch)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            TextButton(text = "完成", modifier = Modifier.fillMaxWidth(), onClick = close)
        }
    }

    @Composable
    private fun AppRow(app: App, clearFocus: () -> Unit) {
        val current = when (modes[app.pkg]) {
            null -> 0
            false -> 1
            true -> 2
        }
        val colors = MiuixTheme.colorScheme
        val action = if (current == 0) colors.onSurfaceVariantSummary else colors.primary
        val haptics = LocalHapticFeedback.current
        var expanded by remember { mutableStateOf(false) }
        val icon by produceState(icons.get(app.pkg), app.pkg) {
            if (value == null) value = withContext(Dispatchers.IO) {
                val pm = activity.packageManager
                val drawable = runCatching { pm.getApplicationIcon(app.pkg) }.getOrElse { pm.defaultActivityIcon }
                drawable.toBitmap(iconSize, iconSize).asImageBitmap().also { icons.put(app.pkg, it) }
            }
        }
        BasicComponent(
            title = app.name,
            role = Role.DropdownList,
            startAction = {
                Box(Modifier.padding(end = 12.dp).size(36.dp)) {
                    icon?.let { Image(it, null, Modifier.fillMaxSize()) }
                }
            },
            onClick = {
                clearFocus()
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                expanded = true
            },
            endActions = {
                Text(choices[current], Modifier.padding(end = 8.dp),
                    fontSize = MiuixTheme.textStyles.body2.fontSize, color = action)
                DropdownArrowEndAction(actionColor = action)
                SettingsChoicePopup(choices, current, expanded, { expanded = false }) { choice ->
                    if (choice != null && choice != current) {
                        if (choice == 0) modes.remove(app.pkg) else modes[app.pkg] = choice == 2
                        prefs.edit {
                            putString(AppearanceProfiles.APP_MODES,
                                if (modes.isEmpty()) null else JSONObject(modes).toString())
                        }
                    }
                }
            },
        )
    }

    private fun loadApps(configured: Set<String>): List<App> {
        val pm = activity.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val labels = pm.queryIntentActivities(intent, 0).associate { info ->
            val pkg = info.activityInfo.packageName
            pkg to runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
        }
        val collator = Collator.getInstance()
        return (labels.keys + configured).map { App(labels[it] ?: it, it) }
            .sortedWith(compareByDescending<App> { it.pkg in configured }.thenBy(collator) { it.name })
    }
}
