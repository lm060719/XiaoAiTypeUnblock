package io.mo.xatype.ui

import android.graphics.Color
import androidx.appcompat.widget.Toolbar
import androidx.compose.foundation.isSystemInDarkTheme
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
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

internal fun miuixPageHeader(toolbar: Toolbar, onBack: () -> Unit): ComposeView {
    val title = toolbar.title.toString()
    val backLabel = toolbar.navigationContentDescription?.toString()
    // The page still owns its menu, including custom action views and overflow callbacks.
    toolbar.title = null
    toolbar.navigationIcon = null
    toolbar.setContentInsetsRelative(0, 0)
    toolbar.setBackgroundColor(Color.TRANSPARENT)
    return ComposeView(toolbar.context).apply {
        setContent {
            MiuixTheme(colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                TopAppBar(
                    title = title,
                    expandable = LocalConfiguration.current.screenHeightDp >= 480,
                    color = colorResource(R.color.miui_canvas),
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
