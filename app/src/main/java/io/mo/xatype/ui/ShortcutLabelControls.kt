package io.mo.xatype.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.mo.xatype.keyboard.ShortcutLabelColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.mo.xatype.config.ConfigManager
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

private enum class LabelControl(val title: String, val key: String, val range: IntRange, val initial: Int) {
    FONT("文字大小", ConfigManager.KEY_SHORTCUT_LABEL_SIZE, 8..20, 11),
    OPACITY("文字不透明度", ConfigManager.KEY_SHORTCUT_LABEL_OPACITY, 0..100, 100),
    X("水平位置", ConfigManager.KEY_SHORTCUT_LABEL_X, -40..40, 0),
    Y("垂直位置", ConfigManager.KEY_SHORTCUT_LABEL_Y, -40..40, -2);

    fun format(value: Int): String {
        if (this == OPACITY) return "$value%"
        if (this == FONT) return "$value sp"
        if (value == 0) return "居中"
        val direction = if (this == X) (if (value < 0) "左" else "右") else (if (value < 0) "上" else "下")
        return "向$direction ${abs(value)} dp"
    }
}

internal fun SettingsKit.shortcutLabelControls(onChanged: () -> Unit): ComposeView {
    val prefs = ConfigManager.getLocalPrefs(context)
    val theme = SettingsTheme(context)
    return ComposeView(context).apply {
        setContent {
            ManagerTheme {
                val values = remember {
                    mutableStateMapOf(*LabelControl.entries.map {
                        it to prefs.getInt(it.key, it.initial).coerceIn(it.range)
                    }.toTypedArray())
                }
                var rgb by remember { mutableIntStateOf(prefs.getInt(ConfigManager.KEY_SHORTCUT_LABEL_COLOR, -1)) }
                fun saveColor(next: Int) {
                    if (rgb == next) return
                    rgb = next
                    prefs.edit().putInt(ConfigManager.KEY_SHORTCUT_LABEL_COLOR, next).apply()
                    onChanged()
                }
                var fine by remember { mutableStateOf<LabelControl?>(null) }
                Column(Modifier.fillMaxWidth().padding(18.dp)) {
                    val text = MiuixTheme.colorScheme.onSurface
                    val base = ShortcutLabelColor.resolve(text.toArgb(), rgb, 100)
                    val preview = ShortcutLabelColor.resolve(text.toArgb(), rgb, values.getValue(LabelControl.OPACITY))
                    val shape = RoundedCornerShape(12.dp)
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)
                        .size(100.dp).background(Color(theme.canvas), shape)
                        .border(1.dp, text.copy(alpha = 0.15f), shape), contentAlignment = Alignment.Center) {
                        Text("C", fontSize = 28.sp, color = text)
                        Text("复制", modifier = Modifier.align(Alignment.BottomCenter).absoluteOffset(
                            x = values.getValue(LabelControl.X).dp,
                            y = (values.getValue(LabelControl.Y) - 4).coerceAtMost(-1).dp),
                            fontSize = values.getValue(LabelControl.FONT).sp, color = Color(preview))
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clickable {
                            this@shortcutLabelControls.chooseColor(base) { saveColor(it and 0xffffff) }
                        }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("文字颜色", modifier = Modifier.weight(1f))
                            Box(Modifier.size(20.dp).background(Color(base), shape)
                                .border(1.dp, text.copy(alpha = 0.15f), shape))
                            Spacer(Modifier.width(8.dp))
                            Text(if (rgb < 0) "跟随按键" else rgbHex(rgb))
                        }
                        if (rgb >= 0) Text("跟随按键", color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.clickable { saveColor(-1) }.padding(start = 12.dp, top = 14.dp, bottom = 14.dp))
                    }
                    for (control in LabelControl.entries) {
                        val value = values.getValue(control)
                        fun commit() {
                            val next = values.getValue(control)
                            if (prefs.getInt(control.key, control.initial) != next) {
                                prefs.edit().putInt(control.key, next).apply()
                                onChanged()
                            }
                        }
                        SettingsSlider(control.title, control.range, value, control.format(value), fine == control,
                            { fine = if (fine == control) null else control },
                            { values[control] = it }, ::commit, centered = control == LabelControl.X || control == LabelControl.Y, vertical = control == LabelControl.Y)
                    }
                }
            }
        }
    }
}
