package io.mo.xatype.ui

import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.keyboard.ShortcutKeyboard
import io.mo.xatype.ui.SettingsKit.Detail

internal class Feature(val key: String, val title: String, val detail: Detail? = null)

/** Every feature's wording, used by the settings tabs. */
internal object FeatureCatalog {

    val purifyGroups = listOf(
        "内容与隐私净化" to listOf(
            Feature(ConfigManager.KEY_AI_SAFETY, "解除 AI 表达拦截"),
            Feature(ConfigManager.KEY_VOICE_MODERATION, "解除语音转写审查"),
            Feature(ConfigManager.KEY_CLOUD_BLACKLIST, "拦截云端黑名单下发"),
            Feature(ConfigManager.KEY_TELEMETRY_BLOCK, "拦截小米遥测与埋点")
        ),
        "系统与机型解锁" to listOf(
            Feature(ConfigManager.KEY_OS_VERSION_UNBLOCK, "解除澎湃 OS 4+ 限制"),
            Feature(ConfigManager.KEY_AI_ABILITY_UNLOCK, "解除 AI 功能机型限制")
        )
    )

    val clipboardFeatures = listOf(
        Feature(ConfigManager.KEY_CLIPBOARD_SENSITIVE, "保存剪贴板敏感内容"),
        Feature(ConfigManager.KEY_CLIPBOARD_PERMANENT, "剪贴板永久保存"),
        Feature(
            ConfigManager.KEY_CLIPBOARD_COMPACT,
            "紧凑剪贴板",
            Detail("缩小卡片留白和图片缩略图，文字只预览一行，让一屏显示更多记录。点按仍会粘贴完整内容。")
        ),
        Feature(
            ConfigManager.KEY_CLIPBOARD_SEARCH,
            "剪贴板搜索",
            Detail("点「搜索剪贴板」，用原生键盘输入中文、拼音、首字母、英文或数字查找文字记录。点选结果输入原文。")
        ),
        Feature(
            ConfigManager.KEY_CLIPBOARD_SOURCE,
            "剪贴板来源与筛选",
            Detail("在输入法本地记录新复制条目的时间和来源应用。系统未提供来源时，显示复制时的前台应用，分屏或后台复制时可能不准确。在剪贴板顶部点「全部来源」即可筛选，无需开启搜索。")
        ),
        Feature(
            ConfigManager.KEY_CLIPBOARD_REMOTE,
            "保存跨设备文字",
            Detail("将小米互联送到本机剪贴板的跨设备文字保存到历史记录。图片和文件仍由系统同步。")
        ),
        Feature(ConfigManager.KEY_SCREENSHOT_CLIPBOARD, "自动复制截图"),
        Feature(
            ConfigManager.KEY_CLIPBOARD_SPLIT,
            "剪贴板词组拆分",
            Detail("长按剪贴板中的文本卡片打开拆分面板，点选或长按拖动连续选择词块，右滑即可按原文顺序输入。")
        )
    )

    val disableAntiMistouch = Feature(ConfigManager.KEY_DISABLE_ANTI_MISTOUCH, "关闭防误触")

    val keyboardShortcuts = Feature(ConfigManager.KEY_KEYBOARD_SHORTCUTS, "按键下滑快捷操作",
        Detail(
            "按住对应按键向下滑，字母会随距离渐变为功能图标；轻震后松手执行，往回滑可取消。可在「下滑快捷操作」中把操作改到任意字母键。",
            notes = listOf("适用于拼音九键、18 键、14 键、拼音/英文 26 键与虎码/五笔。18/14 键切到英文、虎码/五笔均使用 26 键快捷操作。",
                "复制、剪切优先处理已选文字；没有选区时先全选。剪切使用系统编辑操作。",
                "方向键先将组词上屏，再移动文本光标。Esc、撤销、恢复及对应组合键在组词时仅取消组词，再次操作才发送给应用。",
                "可设置 Ctrl、Alt、Shift 组合键，每次下滑发送完整组合；撤销、恢复和按键行为由目标应用决定。"),
            extra = ::shortcutTable
        ))

    /** Hint text drawn on the same keys that carry the swipe action. */
    val shortcutLabels = Feature(ConfigManager.KEY_SHORTCUT_LABELS, "在按键上显示操作文字")

    val shiftLock = Feature(ConfigManager.KEY_SHIFT_LOCK, "键盘单击锁定大写")
    val disableBackspaceSwipeUp = Feature(ConfigManager.KEY_DISABLE_BACKSPACE_SWIPE_UP, "禁用退格键上滑清空")
    val slideDelete = Feature(ConfigManager.KEY_SLIDE_DELETE, "退格键滑动删除与恢复")
    val backspaceSwipeClear = Feature(
        ConfigManager.KEY_BACKSPACE_SWIPE_CLEAR,
        "左滑退格键清空输入",
        Detail("组词状态下按住退格键向左滑动，轻震后松手直接清空当前候选区域的全部未上屏输入；滑回可取消清除。")
    )

    val textEditPanel = Feature(
        ConfigManager.KEY_TEXT_EDIT_PANEL,
        "文字编辑面板",
        Detail("在键盘功能菜单中添加「文字编辑」入口，提供方向键移动光标、开始/结束选择、移至行首/行尾、全选、退格以及复制、剪切、粘贴操作；也可在「下滑快捷操作」中绑定到按键下滑。")
    )

    val toolbarHandwriting = Feature(ConfigManager.KEY_TOOLBAR_HANDWRITING, "顶部功能栏单字手写")
    val keyboardHandwriting = Feature(ConfigManager.KEY_KEYBOARD_HANDWRITING, "键盘区域手写")

    val tabletQwerty = Feature(ConfigManager.KEY_TABLET_QWERTY, "平板使用手机 26 键布局")

    val landscapeSplit = Feature(ConfigManager.KEY_LANDSCAPE_SPLIT, "横屏 26 键分离布局")

    val minimalQwerty = Feature(ConfigManager.KEY_MINIMAL_QWERTY, "26键极简圆角样式",
        Detail("隐藏字母角标和快捷提示，保留滑动操作。点空格右端的「拼／英」切换语言。开启后自动关闭微信输入法样式。横屏分离布局不使用极简样式。"))
    val wechatQwerty = Feature(ConfigManager.KEY_WECHAT_QWERTY, "26键微信输入法样式",
        Detail("开启后自动关闭极简圆角样式。"))

    val hideKeyHints = Feature(ConfigManager.KEY_HIDE_KEY_HINTS, "隐藏副字标")

    val numberRowCornerHints = Feature(ConfigManager.KEY_NUMBER_ROW_CORNER_HINTS, "副字标靠左上")

    val qwertyNumberRow = Feature(
        ConfigManager.KEY_QWERTY_NUMBER_ROW,
        "26 键顶部数字行",
        Detail("在 26 键全键盘顶部增加独立的 1–0 数字行，无需上滑或切换数字面板即可直接输入数字。")
    )

    val keyboardHeight = Feature(ConfigManager.KEY_KEYBOARD_HEIGHT_UNBLOCK, "解除键盘高度上限")

    val t9Shuangpin = Feature(ConfigManager.KEY_T9_SHUANGPIN, "九键双拼")

    val disableEnglishAutoSpace = Feature(
        ConfigManager.KEY_DISABLE_ENGLISH_AUTO_SPACE, "关闭英文自动补空格"
    )
    val disableEnglishPrediction = Feature(
        ConfigManager.KEY_DISABLE_ENGLISH_PREDICTION, "关闭英文联想预测"
    )
    val inlinePinyin = Feature(
        ConfigManager.KEY_INLINE_PINYIN, "内联拼音",
        Detail(
            "打拼音时把字母以下划线组词的形式直接显示在输入框里，选词后替换为汉字，效果类似 iPhone 自带拼音输入法。",
            notes = listOf(
                "适用于中文拼音输入和普通文本框；密码框、数字/电话等非文本输入框以及英文键盘不会同步字母。",
                "仅支持能识别主键盘候选回调的输入法版本。",
                "输入法自行组词时，本功能在当次输入会话中自动停用，避免与宿主冲突。",
                "修改后请重启输入法。"
            )
        )
    )
    val fuzzyPinyin = Feature(ConfigManager.KEY_FUZZY_PINYIN, "模糊拼音增强")
    val emojiCandidates = Feature(ConfigManager.KEY_EMOJI_CANDIDATES, "显示 Emoji 候选")

    val bottomSpacing = Feature(ConfigManager.KEY_BOTTOM_SPACING_ENABLED, "自定义键盘底部间距")

    val toolbarHeight = Feature(ConfigManager.KEY_TOOLBAR_HEIGHT_ENABLED, "自定义顶部功能栏高度")

    val matchExpandedCandidateTextSize = Feature(ConfigManager.KEY_MATCH_EXPANDED_CANDIDATE_TEXT_SIZE,
        "统一候选词字号")

    val keyboardShortcutFeatures = listOf(
        keyboardShortcuts, shortcutLabels, shiftLock, disableBackspaceSwipeUp, slideDelete, backspaceSwipeClear, textEditPanel, disableAntiMistouch
    )

    val keyboardBehaviorFeatures = listOf(
        inlinePinyin, fuzzyPinyin, emojiCandidates, matchExpandedCandidateTextSize,
        disableEnglishAutoSpace, disableEnglishPrediction
    )

    val keyboardLayoutFeatures = listOf(minimalQwerty, wechatQwerty, qwertyNumberRow, numberRowCornerHints, tabletQwerty, landscapeSplit)
    val heightFeatures = listOf(keyboardHeight, toolbarHeight, bottomSpacing)

    val keyboardSwitchFeatures = keyboardShortcutFeatures + keyboardBehaviorFeatures +
        keyboardLayoutFeatures + heightFeatures + clipboardFeatures + listOf(t9Shuangpin, keyboardHandwriting, toolbarHandwriting)

    fun enabledCount(prefs: SharedPreferences, features: List<Feature>): Int = features.count {
        prefs.getBoolean(it.key, false) &&
            (it != numberRowCornerHints || prefs.getBoolean(qwertyNumberRow.key, false)) &&
            (it != shortcutLabels || prefs.getBoolean(keyboardShortcuts.key, false))
    }

    private fun shortcutTable(kit: SettingsKit): View {
        val context = kit.context
        val table = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun line(cells: List<String>, header: Boolean) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            cells.forEachIndexed { index, text ->
                val cell = when {
                    header -> kit.label(text, 12f, R.color.text_secondary).apply { if (index > 0) gravity = Gravity.CENTER }
                    index == 0 -> kit.label(text, 14f, R.color.text_primary)
                    else -> kit.label(text, 14f, R.color.primary, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = kit.dp(32)
                        val pad = kit.dp(2)
                        setPadding(pad, pad, pad, pad)
                        setBackgroundResource(R.drawable.bg_key_chip)
                    }
                }
                addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = kit.dimen(R.dimen.space_sm)
                })
            }
        }
        table.addView(line(listOf("操作") + ShortcutKeyboard.entries.map { it.title }, header = true))
        // The user's current assignment; see ShortcutKeysActivity.
        val custom = ShortcutKeyboard.entries.flatMap { ShortcutMappings.load(context, it).values }
        val rows = (KeyboardShortcuts.actionOrder + custom).distinct().map { action ->
            listOf(KeyboardShortcuts.label(action)) + ShortcutKeyboard.entries.map { ShortcutMappings.keysFor(context, it, action) }
        }
        rows.forEach { cells ->
            table.addView(line(cells, header = false), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = kit.dimen(R.dimen.space_sm) })
        }
        return table
    }
}
