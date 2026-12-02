package io.mo.xatype.ui

import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class LabelControl(val title: String, val key: String, val range: IntRange, val initial: Int) {
    FONT("文字大小", ConfigManager.KEY_SHORTCUT_LABEL_SIZE, 8..20, 11),
    X("水平位置", ConfigManager.KEY_SHORTCUT_LABEL_X, -40..40, 0),
    Y("垂直位置", ConfigManager.KEY_SHORTCUT_LABEL_Y, -40..40, -2);

    fun format(value: Int): String {
        if (this == FONT) return "$value sp"
        if (value == 0) return "居中"
        val direction = if (this == X) (if (value < 0) "左" else "右") else (if (value < 0) "上" else "下")
        return "向$direction ${abs(value)} dp"
    }
}

class ShortcutLabelActivity : SettingsActivity() {
    private var changed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        changed = savedInstanceState?.getBoolean("edited") == true
        if (changed) setResult(RESULT_OK)
        val prefs = ConfigManager.getLocalPrefs(this)
        val theme = SettingsTheme(this)
        val host = ComposeView(this)
        host.setContent {
            ManagerTheme {
                val values = remember {
                    mutableStateMapOf(*LabelControl.entries.map {
                        it to prefs.getInt(it.key, it.initial).coerceIn(it.range)
                    }.toTypedArray())
                }
                var fine by remember { mutableStateOf<LabelControl?>(null) }
                Column(Modifier.fillMaxSize().background(Color(theme.canvas))) {
                    TopAppBar(title = "按键文字", color = Color(theme.canvas), defaultWindowInsetsPadding = false,
                        navigationIcon = { IconButton(onClick = ::finish) {
                            Icon(painterResource(R.drawable.ic_arrow_back), "返回", tint = MiuixTheme.colorScheme.onSurface)
                        } })
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)
                        .background(Color(theme.surface), RoundedCornerShape(18.dp)).padding(18.dp)) {
                        val text = MiuixTheme.colorScheme.onSurface
                        val shape = RoundedCornerShape(12.dp)
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)
                            .size(100.dp).background(Color(theme.canvas), shape)
                            .border(1.dp, text.copy(alpha = 0.15f), shape), contentAlignment = Alignment.Center) {
                            Text("A", fontSize = 28.sp, color = text)
                            Text("复制", modifier = Modifier.absoluteOffset(x = values.getValue(LabelControl.X).dp,
                                y = (values.getValue(LabelControl.Y) - 22).dp),
                                fontSize = values.getValue(LabelControl.FONT).sp, color = text)
                        }
                        for (control in LabelControl.entries) {
                            val value = values.getValue(control)
                            fun commit() {
                                val next = values.getValue(control)
                                if (prefs.getInt(control.key, control.initial) != next) {
                                    prefs.edit().putInt(control.key, next).apply()
                                    changed = true
                                    setResult(RESULT_OK)
                                }
                            }
                            SettingsSlider(control.title, control.range, value, control.format(value), fine == control,
                                { fine = if (fine == control) null else control },
                                { values[control] = it }, ::commit, centered = control != LabelControl.FONT, vertical = control == LabelControl.Y)
                        }
                    }
                }
            }
        }
        setContentView(host)
        SettingsWindow.apply(window, host)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("edited", changed)
        super.onSaveInstanceState(outState)
    }
}
