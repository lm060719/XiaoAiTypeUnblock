package io.mo.xatype.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun settingsSliderView(
    context: Context, title: String, range: IntRange, initial: Int, format: (Int) -> String,
    description: String = title, onFinished: () -> Unit = {}, onChange: (Int) -> Unit
): ComposeView {
    val value = mutableIntStateOf(initial.coerceIn(range))
    return settingsSliderView(context, title, range, value, format, description, onFinished, onChange)
}

internal fun settingsSliderView(
    context: Context, title: String, range: IntRange, value: MutableIntState, format: (Int) -> String,
    description: String = title, onFinished: () -> Unit = {}, onChange: (Int) -> Unit
) = ComposeView(context).apply {
    setContent {
        ManagerTheme {
            var fine by remember { mutableStateOf(false) }
            Column {
                SettingsSlider(title, range, value.intValue, format(value.intValue), fine, { fine = !fine },
                    { next ->
                        if (next != value.intValue) {
                            value.intValue = next
                            onChange(next)
                        }
                    }, onFinished, description = description)
            }
        }
    }
}

@Composable
internal fun SettingsSlider(
    title: String, range: IntRange, value: Int, readout: String, fine: Boolean, toggleFine: () -> Unit,
    update: (Int) -> Unit, commit: () -> Unit, centered: Boolean = false, vertical: Boolean = false,
    description: String = title
) {
    val colors = MiuixTheme.colorScheme
    val view = LocalView.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 17.sp, color = colors.onSurface)
        Box(Modifier.clickable(onClickLabel = "精调" + title, onClick = toggleFine)
            .heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            Text(readout, color = colors.onSurfaceVariantSummary, fontSize = 15.sp)
        }
    }
    // Offsets are physical left/right coordinates, including on RTL devices.
    CompositionLocalProvider(LocalLayoutDirection provides if (centered) LayoutDirection.Ltr else LocalLayoutDirection.current) {
        Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
            if (centered) {
                Canvas(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(50))) {
                    val center = size.width / 2
                    val x = center + value.toFloat() / range.last * (center - size.height / 2)
                    drawRect(colors.onSurface.copy(alpha = 0.10f))
                    drawRect(colors.primary, Offset(minOf(center, x), 0f), Size(abs(center - x), size.height))
                    drawLine(colors.onSurface.copy(alpha = 0.30f), Offset(center, 0f), Offset(center, size.height), 1.dp.toPx())
                    drawRoundRect(colors.primary, Offset(x - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), CornerRadius(1.dp.toPx()))
                }
            }
            val sliderColors = if (!centered)
                SliderDefaults.sliderColors(foregroundColor = colors.primary, backgroundColor = colors.onSurface.copy(alpha = 0.10f))
            else SliderDefaults.sliderColors(foregroundColor = Color.Transparent, backgroundColor = Color.Transparent, thumbColor = Color.Transparent)
            Slider(value = value.toFloat(), onValueChange = {
                val next = it.roundToInt()
                if (centered && next == 0 && value != 0) SettingsKit.tickHaptic(view)
                update(next)
            }, modifier = Modifier.fillMaxSize().semantics { contentDescription = description; stateDescription = readout },
                steps = range.last - range.first - 1, valueRange = range.first.toFloat()..range.last.toFloat(),
                onValueChangeFinished = commit, height = 12.dp, colors = sliderColors,
                hapticEffect = SliderDefaults.SliderHapticEffect.None)
        }
        if (vertical) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("上", color = colors.onSurfaceVariantSummary, fontSize = 12.sp)
            Text("下", color = colors.onSurfaceVariantSummary, fontSize = 12.sp)
        }
    }
    if (fine) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        fun set(next: Int) { update(next); commit() }
        IconButton(onClick = { set(value - 1) }, enabled = value > range.first,
            modifier = Modifier.semantics { contentDescription = "减小" + title }) { Text("−") }
        if (centered) IconButton(onClick = { set(0) }) { Text("居中") }
        IconButton(onClick = { set(value + 1) }, enabled = value < range.last,
            modifier = Modifier.semantics { contentDescription = "增大" + title }) { Text("＋") }
    }
}
