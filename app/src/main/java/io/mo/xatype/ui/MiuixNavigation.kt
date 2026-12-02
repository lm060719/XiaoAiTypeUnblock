package io.mo.xatype.ui

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.mo.xatype.R
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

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
    MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        val backdrop = if (isRuntimeShaderSupported()) rememberLayerBackdrop() else null
        Box(Modifier.fillMaxSize()) {
            // Record the page and its canvas color together. The bar is a sibling outside the capture.
            Box(
                Modifier.fillMaxSize()
                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .background(colorResource(R.color.miui_canvas))
            ) {
                AndroidView(factory = { pages }, modifier = Modifier.fillMaxSize())
            }
            if (showNavigation) {
                GlassNavigationBar(
                    items = destinations.map { (label, icon) ->
                        GlassNavigationItem(ImageVector.vectorResource(icon), label, label)
                    },
                    selectedIndex = selectedIndex,
                    onSelect = onSelect,
                    backdrop = backdrop,
                    height = 64.dp,
                    material = GlassMaterial(
                        blurRadius = 4.dp,
                        first = GlassColorLayer(
                            colorResource(R.color.miui_surface).copy(alpha = 0.4f),
                            GlassColorBlendMode.SrcOver
                        )
                    ),
                    selectedColor = colorResource(R.color.miui_accent),
                    defaultWindowInsetsPadding = false,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = 28.dp)
                        .padding(bottom = with(LocalDensity.current) { bottomMargin.toDp() })
                        .widthIn(max = 312.dp)
                        .fillMaxWidth()
                        .onSizeChanged { onHeightChanged(it.height) }
                )
            }
        }
    }
}
