package io.mo.xatype.ui

import android.content.SharedPreferences
import android.widget.FrameLayout
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import io.mo.xatype.config.ConfigManager
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MiuixNavigation(
    pages: FrameLayout,
    destinations: List<Pair<String, Int>>,
    selectedIndex: Int,
    showNavigation: Boolean,
    bottomMargin: Int,
    onHeightChanged: (Int) -> Unit,
    onSelect: (Int) -> Unit
) {
    ManagerTheme {
        val theme = remember(pages) { SettingsTheme(pages.context) }
        val floating = theme[ThemeOption.FLOAT]
        val glass = floating && theme[ThemeOption.GLASS]
        val blurred = theme[ThemeOption.BLUR]
        val prefs = remember(pages) { ConfigManager.getLocalPrefs(pages.context) }
        val badges = if (theme[ThemeOption.BADGES]) enabledCounts(prefs) else emptyMap()
        val backdrop = if ((glass || blurred) && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
        Box(Modifier.fillMaxSize()) {
            // Record the page and its canvas color together. The bar is a sibling outside the capture.
            Box(
                Modifier.fillMaxSize()
                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .background(Color(theme.canvas))
            ) {
                AndroidView(factory = { pages }, modifier = Modifier.fillMaxSize())
            }
            if (showNavigation) {
                val placement = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = with(LocalDensity.current) { bottomMargin.toDp() })
                    .then(if (floating) Modifier.padding(horizontal = 28.dp).widthIn(max = 312.dp) else Modifier)
                    .fillMaxWidth()
                    .onSizeChanged { onHeightChanged(it.height) }
                val items = destinations.mapIndexed { index, (label, icon) ->
                    val count = badges[index] ?: 0
                    GlassNavigationItem(ImageVector.vectorResource(icon), label, label,
                        badge = if (count > 0) { { Badge { Text(count.toString()) } } } else null)
                }
                if (glass) {
                    GlassNavigationBar(
                        items = items, selectedIndex = selectedIndex, onSelect = onSelect,
                        backdrop = backdrop, height = 64.dp, modifier = placement,
                        material = GlassMaterial(
                            blurRadius = if (blurred) 4.dp else 0.dp,
                            first = GlassColorLayer(Color(theme.surface).copy(alpha = 0.4f), GlassColorBlendMode.SrcOver)
                        ),
                        selectedColor = MiuixTheme.colorScheme.primary,
                        defaultWindowInsetsPadding = false
                    )
                } else {
                    val shape = if (floating) CircleShape else RectangleShape
                    val frosted = blurred && backdrop != null
                    NavigationBar(
                        modifier = placement.clip(shape).then(if (frosted) Modifier.drawBackdrop(
                            backdrop = requireNotNull(backdrop), shape = { shape }, effects = { blur(12.dp.toPx()) }
                        ) else Modifier),
                        color = Color(theme.surface).copy(alpha = if (frosted) 0.68f else 1f),
                        defaultWindowInsetsPadding = false, showDivider = !floating
                    ) {
                        items.forEachIndexed { index, item ->
                            NavigationBarItem(icon = item.icon, label = destinations[index].first,
                                colors = NavigationBarDefaults.navigationBarItemColors(selectedContentColor = MiuixTheme.colorScheme.primary),
                                selected = index == selectedIndex, onClick = { onSelect(index) }, badge = item.badge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun enabledCounts(prefs: SharedPreferences): Map<Int, Int> {
    fun read(): Map<Int, Int> {
        val purify = FeatureCatalog.purifyGroups.sumOf { (_, features) -> features.count { prefs.getBoolean(it.key, false) } }
        val keyboard = listOf(FeatureCatalog.keyboardShortcuts, FeatureCatalog.shortcutLabels,
            FeatureCatalog.keyboardHandwriting, FeatureCatalog.emojiCandidates, FeatureCatalog.keyboardHaptics,
            FeatureCatalog.keyboardHeight, FeatureCatalog.matchExpandedCandidateTextSize, FeatureCatalog.toolbarHeight,
            FeatureCatalog.bottomSpacing, FeatureCatalog.t9Shuangpin).count { prefs.getBoolean(it.key, false) }
        return mapOf(1 to purify, 2 to keyboard)
    }
    var counts by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> counts = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        counts = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return counts
}
