package io.mo.xatype.ui

import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.mo.xatype.BuildConfig
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardHaptics
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class OverviewStatus(val ready: Boolean = false, val inputVersion: String? = null, val detail: String? = null)

@Composable
internal fun OverviewDashboard(status: OverviewStatus, prefs: SharedPreferences, selectTab: (Int) -> Unit) {
    val surface = Color(SettingsTheme(LocalContext.current).surface)
    val shape = RoundedCornerShape(16.dp)
    val dark = isSystemInDarkTheme()
    val colors = MiuixTheme.colorScheme
    val tint = if (status.ready) {
        if (dark) Color(0xff203c2b) else Color(0xffdef8e6)
    } else {
        if (dark) Color(0xff413525) else Color(0xffffefd5)
    }
    val ink = if (status.ready) {
        if (dark) Color(0xff84d898) else Color(0xff27834a)
    } else {
        if (dark) Color(0xffefbf72) else Color(0xffa36b21)
    }
    val counts = enabledCounts(prefs)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(shape).background(tint)) {
                Canvas(Modifier.align(Alignment.BottomEnd).offset(14.dp, 16.dp).size(82.dp)) {
                    val r = size.minDimension
                    drawCircle(ink.copy(alpha = .55f), radius = r * .44f, style = Stroke(r * .085f))
                    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(ink, Offset(r*x1,r*y1), Offset(r*x2,r*y2), r*.07f, StrokeCap.Round)
                    if (status.ready) {
                        line(.27f,.50f,.43f,.65f)
                        line(.43f,.65f,.72f,.36f)
                    } else {
                        line(.5f,.29f,.5f,.53f)
                        drawCircle(ink, r*.042f, Offset(r*.5f,r*.67f))
                    }
                }
                Column(Modifier.padding(16.dp)) {
                    Text(if (status.ready) "模块已生效" else if (status.inputVersion == null) "未检测到输入法" else "等待适配",
                        fontSize = 20.sp, color = colors.onSurface)
                    Text("模块版本  ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 4.dp), fontSize = 13.sp, color = colors.onSurface)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((index, label) in listOf(1 to "已启用净化功能", 2 to "已启用键盘功能")) {
                    Column(Modifier.fillMaxWidth().clip(shape).background(surface)
                        .clickable(role = Role.Button) { selectTab(index) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(label, fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
                        Text((counts[index] ?: 0).toString(), fontSize = 26.sp, color = colors.onSurface)
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(surface, shape).padding(horizontal = 16.dp, vertical = 6.dp)) {
            InfoLine("系统版本", "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
            InfoLine("应用版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            InfoLine("输入法版本", status.inputVersion ?: "未安装")
            InfoLine("设备型号", listOf(Build.MANUFACTURER, Build.MODEL).distinct().joinToString(" "))
            status.detail?.let { InfoLine("适配状态", it) }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(label, fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurface)
        Text(value, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun enabledCounts(prefs: SharedPreferences): Map<Int, Int> {
    fun read(): Map<Int, Int> {
        val purify = FeatureCatalog.purifyGroups.sumOf { (_, features) -> features.count { prefs.getBoolean(it.key, false) } }
        val keyboard = listOf(FeatureCatalog.keyboardShortcuts, FeatureCatalog.textEditPanel, FeatureCatalog.shortcutLabels,
            FeatureCatalog.disableEnglishAutoSpace,
            FeatureCatalog.disableEnglishPrediction, FeatureCatalog.inlinePinyin,
            FeatureCatalog.keyboardHandwriting, FeatureCatalog.fuzzyPinyin, FeatureCatalog.emojiCandidates,
            FeatureCatalog.hideKeyHints, FeatureCatalog.wechatQwerty, FeatureCatalog.qwertyNumberRow, FeatureCatalog.tabletQwerty, FeatureCatalog.landscapeSplit, FeatureCatalog.keyboardHeight, FeatureCatalog.matchExpandedCandidateTextSize, FeatureCatalog.toolbarHeight,
            FeatureCatalog.bottomSpacing, FeatureCatalog.t9Shuangpin).count { prefs.getBoolean(it.key, false) }
        val haptics = if (ConfigManager.keyboardHapticsMode(prefs) == KeyboardHaptics.Mode.OFF) 0 else 1
        return mapOf(1 to purify, 2 to keyboard + haptics)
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
