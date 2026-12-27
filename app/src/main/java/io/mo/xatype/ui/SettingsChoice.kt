package io.mo.xatype.ui

import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.mo.xatype.R
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowListPopup

internal fun SettingsKit.choiceRow(
    title: String,
    iconRes: Int,
    summary: String?,
    options: List<String>,
    selected: () -> Int,
    enabled: Boolean = true,
    detail: SettingsKit.Detail? = null,
    emptyLabel: String = "未选择",
    onChoose: (Int) -> Unit,
) = ComposeView(context).apply {
    setContent {
        ManagerTheme {
            var current by remember { mutableIntStateOf(selected()) }
            var expanded by remember { mutableStateOf(false) }
            var held by remember { mutableStateOf(false) }
            val haptics = LocalHapticFeedback.current
            val colors = MiuixTheme.colorScheme
            val actionColor = if (enabled) colors.onSurfaceVariantActions else colors.disabledOnSecondaryVariant
            BasicComponent(
                title = title,
                summary = (summary ?: detail?.about?.toString()).takeIf { miuiX },
                startAction = {
                    Icon(painterResource(iconRes), null, Modifier.padding(end = 6.dp).size(24.dp), tint = colors.onSurface)
                },
                enabled = enabled,
                role = Role.DropdownList,
                holdDownState = held,
                onClick = {
                    held = true
                    expanded = true
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                },
                endActions = {
                    if (detail != null) {
                        IconButton(onClick = { InfoSheet.show(context, title, detail) }) {
                            Icon(painterResource(R.drawable.ic_info), "$title 说明", tint = actionColor)
                        }
                    }
                    Text(options.getOrNull(current) ?: emptyLabel, Modifier.padding(end = 8.dp),
                        fontSize = MiuixTheme.textStyles.body2.fontSize, color = actionColor)
                    DropdownArrowEndAction(actionColor = actionColor)
                    SettingsChoicePopup(options, current, expanded, { expanded = false }) { choice ->
                        held = false
                        if (choice != null) {
                            onChoose(choice)
                            current = selected()
                        }
                    }
                },
            )
        }
    }
}

// Keyboard preview keys already have their own labels. Mount the popup anchor only for the active key.
internal fun FrameLayout.showChoicePopup(options: List<String>, selected: Int, onChoose: (Int) -> Unit) {
    val host = ComposeView(context)
    host.setContent {
        ManagerTheme {
            var expanded by remember { mutableStateOf(true) }
            Box(Modifier.fillMaxSize()) {
                SettingsChoicePopup(options, selected, expanded, { expanded = false }) { choice ->
                    removeView(host)
                    choice?.let(onChoose)
                }
            }
        }
    }
    addView(host, FrameLayout.LayoutParams(-1, -1))
}

@Composable
internal fun SettingsChoicePopup(options: List<String>, current: Int, expanded: Boolean,
                                dismiss: () -> Unit, onClosed: (Int?) -> Unit) {
    var pending by remember { mutableStateOf<Int?>(null) }
    val haptics = LocalHapticFeedback.current
    WindowListPopup(
        show = expanded,
        alignment = PopupPositionProvider.Align.End,
        onDismissRequest = dismiss,
        onDismissFinished = {
            val choice = pending
            pending = null
            onClosed(choice)
        },
    ) {
        ListPopupColumn {
            options.forEachIndexed { index, label ->
                DropdownImpl(text = label, optionSize = options.size, isSelected = current == index,
                    index = index) { choice ->
                    if (expanded) {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        pending = choice
                        dismiss()
                    }
                }
            }
        }
    }
}
