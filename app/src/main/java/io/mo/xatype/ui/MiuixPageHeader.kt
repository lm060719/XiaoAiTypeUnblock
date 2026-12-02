package io.mo.xatype.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.core.widget.NestedScrollView
import top.yukonga.miuix.kmp.blur.*
import androidx.appcompat.widget.Toolbar
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.mo.xatype.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.TopAppBar

internal fun miuixPageHeader(toolbar: Toolbar, onBack: () -> Unit, scroll: NestedScrollView?): ComposeView {
    val title = toolbar.title.toString()
    val backLabel = toolbar.navigationContentDescription?.toString()
    // The page still owns its menu, including custom action views and overflow callbacks.
    toolbar.title = null
    toolbar.navigationIcon = null
    toolbar.setContentInsetsRelative(0, 0)
    toolbar.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    val initialTop = scroll?.paddingTop ?: 0
    return ComposeView(toolbar.context).apply {
        setContent {
            ManagerTheme {
                val canvas = Color(SettingsTheme(toolbar.context).canvas)
                val backdrop = if (scroll != null) rememberLayerBackdrop() else null
                Box {
                    if (scroll != null && backdrop != null) {
                        AndroidView(factory = { scroll }, modifier = Modifier.fillMaxSize().layerBackdrop(backdrop).background(canvas))
                    }
                    TopAppBar(
                        title = title,
                        expandable = LocalConfiguration.current.screenHeightDp >= 480,
                        modifier = if (scroll != null && backdrop != null) Modifier.onSizeChanged {
                            scroll.clipToPadding = false
                            scroll.setPadding(scroll.paddingLeft, initialTop + it.height, scroll.paddingRight, scroll.paddingBottom)
                        }.drawBackdrop(backdrop, { RectangleShape }, { blur(12.dp.toPx()) }) else Modifier,
                        color = if (backdrop == null) canvas else canvas.copy(alpha = 0.7f),
                        defaultWindowInsetsPadding = false,
                        navigationIcon = {
                            IconButton(onClick = onBack, minWidth = 48.dp, minHeight = 48.dp) {
                                Icon(painterResource(R.drawable.ic_arrow_back), backLabel, tint = colorResource(R.color.text_primary))
                            }
                        },
                        actions = {
                            if (toolbar.menu.hasVisibleItems()) {
                                AndroidView(factory = { toolbar }, modifier = Modifier.height(48.dp))
                            }
                        }
                    )
                }
            }
        }
    }
}
