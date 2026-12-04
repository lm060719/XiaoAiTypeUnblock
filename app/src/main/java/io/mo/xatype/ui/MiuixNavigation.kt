package io.mo.xatype.ui

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MiuixNavigation(
    pages: FrameLayout,
    destinations: List<Pair<String, Int>>,
    selectedIndex: Int,
    showNavigation: Boolean,
    bottomMargin: Int,
    swipePosition: Float?,
    onHeightChanged: (Int) -> Unit,
    onSelect: (Int) -> Unit
) {
    ManagerTheme {
        val theme = remember(pages) { SettingsTheme(pages.context) }
        val floating = theme[ThemeOption.FLOAT]
        val glass = floating && theme[ThemeOption.GLASS]
        val blurred = theme[ThemeOption.BLUR]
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
                val items = destinations.map { (label, icon) ->
                    GlassNavigationItem(ImageVector.vectorResource(icon), label, label)
                }
                if (glass) {
                    GlassNavigation(
                        items = items,
                        selectedIndex = selectedIndex,
                        swipePosition = swipePosition,
                        onSelect = onSelect,
                        backdrop = backdrop,
                        blurred = blurred,
                        modifier = placement,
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
                                selected = index == selectedIndex, onClick = { onSelect(index) })
                        }
                    }
                }
            }
        }
    }
}
