package io.mo.xatype.compat

import java.io.File

/** Fingerprint results reported by hooked processes and shown in the module UI. */
object AdaptationStatus {
    const val METHOD_REPORT = "report_adaptation"
    const val EXTRA_PACKAGE = "package"
    const val EXTRA_VERSION_CODE = "version_code"
    const val EXTRA_MODULE_STAMP = "module_stamp"
    const val EXTRA_SOURCE = "source"
    const val EXTRA_MISSING = "missing"
    const val PREFS_NAME = "adaptation_status"

    const val IME_PACKAGE = "com.xiaomi.type"
    const val PHRASE_PACKAGE = "com.miui.phrase"

    /** User-facing feature behind each symbol key. */
    private val FEATURES = mapOf(
        HostSymbols.ONE_HAND_DIMENSIONS to "单手模式",
        HostSymbols.ONE_HAND_MENU_GRID to "模块设置与单手模式菜单入口",
        HostSymbols.ONE_HAND_MENU_CARD to "模块设置与单手模式菜单入口",
        HostSymbols.ONE_HAND_MENU_PANEL to "模块设置与单手模式菜单入口",
        HostSymbols.ONE_HAND_MENU_CHUNK to "模块设置与单手模式菜单入口",
        HostSymbols.T9_SHUANGPIN_INIT to "九键双拼",
        HostSymbols.T9_SHUANGPIN_BOOLEAN to "九键双拼",
        HostSymbols.T9_SHUANGPIN_STRING to "九键双拼",
        HostSymbols.LEGACY_APPEARANCE to "旧版键盘外观",
        HostSymbols.KEYCAP to "键帽自定义",
        HostSymbols.SYMBOL_CELLS to "符号栏样式",
        HostSymbols.INLINE_EDITOR to "AI 表达行内拼音",
        HostSymbols.HANDWRITING to "手写原生候选栏",
        HostSymbols.KEYBOARD_ENGINE to "虎码/五笔与18/14键引擎",
        HostSymbols.KEYBOARD_EMOJI to "Emoji 候选增强",
        HostSymbols.KEYBOARD_PERSONAL_DICTIONARY to "个人字典",
        HostSymbols.KEYBOARD_PREDICTION to "上屏后联想",
        HostSymbols.ANTI_MISTOUCH_GATE to "关闭防误触",
        HostSymbols.ANTI_MISTOUCH_CALLERS to "关闭防误触",
        HostSymbols.KEYBOARD_HAPTICS to "原生振动强度上限",
        HostSymbols.KEYBOARD_HAPTIC_INTENSITY to "原生振动强度上限",
        HostSymbols.KEYBOARD_HAPTIC_ENABLED to "自定义按键振动",
        HostSymbols.KEYBOARD_LAYOUT to "18/14键布局",
        HostSymbols.KEYBOARD_ACTIONS to "快捷操作输入收尾",
        HostSymbols.KEYBOARD_PICKER to "独立键盘选择",
        HostSymbols.KEYBOARD_SETTINGS to "原生键盘设置入口",
        HostSymbols.BACKSPACE_DIRECTION to "禁用退格键上滑清空提示",
        HostSymbols.BACKSPACE_POPUPS to "禁用退格键上滑清空提示",
        HostSymbols.KEYBOARD_SWIPE to "字母下滑快捷操作",
        HostSymbols.KEYBOARD_LETTER_APPEARANCE to "18/14键字母排版",
        HostSymbols.KEYBOARD_SURFACE_TEXT to "候选栏与剪贴板条字色",
        HostSymbols.KEYBOARD_CANDIDATE_TEXT_SIZE to "统一候选词字号",
        HostSymbols.KEYBOARD_KEY_PREVIEW to "单点字母提示框配色",
        HostSymbols.KEYBOARD_KEY_PREVIEW_FILL to "单点字母提示框配色",
        HostSymbols.KOTLIN_COROUTINES to "虎码/五笔与18/14键引擎",
        HostSymbols.KEYBOARD_KEY_POPUP to "长按选择框配色",
        HostSymbols.CLOUD_BLACKLIST to "云端黑名单词库下发拦截",
        HostSymbols.PANEL_EXPANSION to "AI 面板展开收起动画",
        HostSymbols.PANEL_SNAP to "AI 面板展开收起动画",
        HostSymbols.PANEL_ANIMATE to "AI 面板展开收起动画",
        HostSymbols.PANEL_SPRING to "AI 面板展开收起动画",
        HostSymbols.PANEL_CLOSE to "AI 面板展开收起动画",
        HostSymbols.UI_CLOSING to "AI 面板展开收起动画",
        HostSymbols.UI_CLOSING_STATE to "AI 面板展开收起动画",
        HostSymbols.UI_AI_MODE to "AI 面板展开收起动画",
        HostSymbols.UI_MANAGER to "悬浮与外接键盘外观识别",
        HostSymbols.UI_MODE to "悬浮与外接键盘外观识别",
        HostSymbols.UI_FLOATING to "悬浮与外接键盘外观识别",
        HostSymbols.AI_SAFETY_PARSERS to "AI 表达安全拦截解除",
        HostSymbols.VOICE_MODERATION to "语音转写风控解除",
        HostSymbols.ASR_ERROR_MAPPER to "语音转写风控解除",
        HostSymbols.ASR_ERROR_CALLBACK to "语音转写风控解除",
        HostSymbols.OS_VERSION_GATE to "系统版本限制解除",
        HostSymbols.HEIGHT_RECT to "键盘高度上限解除",
        HostSymbols.HEIGHT_CLAMP to "键盘高度上限解除",
        HostSymbols.HEIGHT_RECT_GETTER to "键盘高度上限解除",
        HostSymbols.HEIGHT_LAYOUT to "键盘高度上限解除",
        HostSymbols.HEIGHT_DRAG to "键盘高度上限解除",
        HostSymbols.HEIGHT_DRAG_KIND to "键盘高度上限解除",
        HostSymbols.MODERN_KEYBOARD to "键盘外观美化",
        HostSymbols.BOTTOM_SPACING to "键盘底部间距",
        HostSymbols.BOTTOM_SPACING_CONSUME to "键盘底部间距",
        HostSymbols.BOTTOM_SPACING_CALLERS to "键盘底部间距",
        HostSymbols.TOOLBAR_PAINTER to "自定义工具栏图标",
        HostSymbols.TOOLBAR_BITMAP to "自定义工具栏图标",
        HostSymbols.TOOLBAR_PINS to "工具栏固定图标",
        HostSymbols.TOOLBAR_PIN_STATE to "工具栏固定图标",
        HostSymbols.TOOLBAR_ROWS to "自定义工具栏图标",
        HostSymbols.TOOLBAR_HEIGHT to "顶部功能栏高度",
        HostSymbols.TOOLBAR_TOTAL_HEIGHT to "顶部功能栏高度",
        HostSymbols.TOOLBAR_HEIGHT_CONSUME to "顶部功能栏高度",
        HostSymbols.TOOLBAR_HEIGHT_CALLERS to "顶部功能栏高度",
        PhraseSymbols.SWIPE_LISTENERS to "剪贴板与常用语滑动样式",
        PhraseSymbols.STORAGE_WRITE to "剪贴板永久保存",
        PhraseSymbols.STORAGE_ENTRY to "剪贴板永久保存",
        PhraseSymbols.POPUP_UPDATE_LAMBDA to "剪贴板永久保存",
        PhraseSymbols.POPUP_REMOTE_LAMBDA to "剪贴板永久保存",
        PhraseSymbols.POPUP_INIT_TASK to "剪贴板永久保存",
        PhraseSymbols.MANAGER_RUNNABLES to "剪贴板永久保存"
    )

    fun featureNames(keys: Collection<String>): List<String> =
        keys.map { FEATURES[it] ?: it }.distinct()

    fun pendingMessage(label: String, previous: String?, current: Int): String {
        val old = previous?.substringBefore(':')?.toIntOrNull()
            ?: return "$label 尚未上报，请检查 LSPosed 作用域并打开输入法"
        if (old != current && previous.endsWith(":0:0")) {
            return "${label}上次上报的模块为构建 $old，当前为 $current。旧 APK 无法访问，请在 LSPosed 重新启用模块后重启输入法"
        }
        return "${label}尚未上报当前模块的适配结果，请重启输入法"
    }

    /** Version code plus the module APK's size and mtime; changes on every reinstall. */
    fun moduleStamp(versionCode: Int, moduleApk: String?): String {
        val apk = moduleApk?.let(::File)
        return "$versionCode:${apk?.length() ?: 0}:${apk?.lastModified() ?: 0}"
    }
}
