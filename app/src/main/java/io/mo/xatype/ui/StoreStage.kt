package io.mo.xatype.ui

import androidx.appcompat.widget.AppCompatEditText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.NestedScrollView
import io.mo.xatype.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.*
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

@Composable
internal fun StoreStage(
    scroll: NestedScrollView,
    search: AppCompatEditText?,
    sort: String,
    signedIn: Boolean,
    onBarHeight: (top: Boolean, height: Int) -> Unit,
    back: () -> Unit,
    submit: () -> Unit,
    chooseSort: (String) -> Unit,
    navigate: (Int) -> Unit
) = ManagerTheme {
    val kit = remember { SettingsKit(scroll.context) }
    val theme = remember { SettingsTheme(scroll.context) }
    val ink = Color(kit.color(R.color.text_primary))
    val canvas = Color(theme.canvas)
    val backdrop = if (theme[ThemeOption.BLUR] && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
    val glass = Color(theme.surface).copy(alpha = if (backdrop == null) .96f else .78f)
    val compact = LocalWindowInfo.current.containerSize.height < with(LocalDensity.current) { 480.dp.roundToPx() }
    fun Modifier.pill(active: Boolean = false) = clip(CircleShape)
        .then(if (!active && backdrop != null) Modifier.drawBackdrop(
            backdrop, { CircleShape }, { blur(14.dp.toPx()) }
        ) else Modifier)
        .background(if (active) ink else glass)
        .border(1.dp, ink.copy(alpha = .12f), CircleShape)

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { scroll }, modifier = Modifier.fillMaxSize()
            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
            .background(canvas))
        if (search != null) {
            Column(Modifier.align(Alignment.TopCenter).widthIn(max = 620.dp).fillMaxWidth()
                .onSizeChanged { onBarHeight(true, it.height) }
                .padding(horizontal = 12.dp, vertical = if (compact) 4.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp)) {
                Row(Modifier.fillMaxWidth().pill(), verticalAlignment = Alignment.CenterVertically) {
                    StoreIcon(R.drawable.ic_arrow_back, "返回", ink, back)
                    key(search) {
                        AndroidView(factory = { search }, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
                    }
                    StoreIcon(R.drawable.ic_store_search, "搜索", ink, submit)
                    StoreIcon(R.drawable.ic_store_web, "网页版", ink) { navigate(4) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("hot" to "推荐", "latest" to "最新", "likes" to "高赞", "featured" to "精选")
                        .forEach { (value, label) ->
                            val active = value == sort
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).pill(active)
                                .semantics { selected = active }
                                .clickable(role = Role.Tab) { chooseSort(value) },
                                contentAlignment = Alignment.Center) {
                                BasicText(label, style = TextStyle(color = if (active) canvas else ink,
                                    fontSize = 15.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal))
                            }
                        }
                }
            }
            val destinations = listOf(
                "首页" to R.drawable.ic_miuix_home, "我的投稿" to R.drawable.ic_nav_palette,
                "投稿" to R.drawable.ic_scheme_edit, (if (signedIn) "账号" else "登录") to R.drawable.ic_store_user
            )
            GlassNavigation(
                items = destinations.map { (title, icon) -> GlassNavigationItem(ImageVector.vectorResource(icon), title, title) },
                selectedIndex = if (sort == "mine") 1 else 0,
                swipePosition = null, onSelect = navigate, backdrop = backdrop, blurred = backdrop != null,
                modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 460.dp).fillMaxWidth()
                    .onSizeChanged { onBarHeight(false, it.height) }
                    .padding(horizontal = 18.dp, vertical = if (compact) 4.dp else 12.dp)
            )
        }
    }
}

@Composable
private fun StoreIcon(icon: Int, label: String, tint: Color, click: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        Icon(ImageVector.vectorResource(icon), label, tint = tint, modifier = Modifier.size(22.dp))
    }
}