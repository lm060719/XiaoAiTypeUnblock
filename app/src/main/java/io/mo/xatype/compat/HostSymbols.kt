package io.mo.xatype.compat

/** Members of the input method (com.xiaomi.type), located by [HostFingerprints]. */
object HostSymbols : SymbolTable(27, HostFingerprints::resolve) {
    const val ONE_HAND_MENU_GRID = "keyboard.oneHandMenuGrid"
    const val ONE_HAND_MENU_CARD = "keyboard.oneHandMenuCard"
    const val ONE_HAND_MENU_PANEL = "keyboard.oneHandMenuPanel"
    const val ONE_HAND_MENU_CHUNK = "keyboard.oneHandMenuChunk"
    const val ONE_HAND_DIMENSIONS = "keyboard.oneHandDimensions"
    const val BACKSPACE_DIRECTION = "keyboard.backspaceDirection"
    const val BACKSPACE_POPUPS = "keyboard.backspacePopups"
    const val KEYBOARD_KEY_PREVIEW = "keyboard.keyPreview"
    const val T9_SIDEBAR_KEY = "keyboard.t9SidebarKey"
    const val T9_SIDEBAR_PANEL = "keyboard.t9SidebarPanel"
    /** The bubble's background color field where it draws from a cached bitmap (0.2.1358); empty before. */
    const val KEYBOARD_KEY_PREVIEW_FILL = "keyboard.keyPreviewFill"
    /** Kotlin's suspend-function coroutine wrapper and Unit, to call host suspend functions. */
    const val KOTLIN_COROUTINES = "kotlin.coroutines"
    /** Status only: the long-press selector binds through the keyboard ABI. */
    const val KEYBOARD_KEY_POPUP = "keyboard.keyPopup"
    const val CLOUD_BLACKLIST = "cloud.blacklistAttach"
    /** The extra-height coroutine body; its owner holds the label and the Animatable. */
    const val PANEL_EXPANSION = "panel.expansion"
    const val PANEL_SNAP = "panel.snapTo"
    const val PANEL_ANIMATE = "panel.animateTo"
    const val PANEL_SPRING = "panel.spring"
    /** The reply panel's close handler; empty where the host animates closing itself. */
    const val PANEL_CLOSE = "panel.close"
    const val UI_MANAGER = "ui.manager"
    const val UI_MODE = "ui.mode"
    const val UI_FLOATING = "ui.floating"
    const val UI_CLOSING = "ui.closing"
    const val UI_CLOSING_STATE = "ui.closingState"
    const val UI_AI_MODE = "ui.aiMode"
    const val T9_SHUANGPIN_INIT = "keyboard.t9ShuangpinInit"
    const val T9_SHUANGPIN_BOOLEAN = "keyboard.t9ShuangpinBoolean"
    const val T9_SHUANGPIN_STRING = "keyboard.t9ShuangpinString"
    const val LEGACY_APPEARANCE = "keyboard.legacyAppearance"
    const val KEYCAP = "keyboard.keycap"
    const val SYMBOL_CELLS = "keyboard.symbolCells"
    const val INLINE_EDITOR = "keyboard.inlineEditor"
    const val HANDWRITING = "keyboard.handwriting"
    const val KEYBOARD_ENGINE = "keyboard.engine"
    /** Status only: emoji candidates bind through [KEYBOARD_ENGINE] and add no scan group. */
    const val KEYBOARD_EMOJI = "keyboard.emoji"
    const val KEYBOARD_PERSONAL_DICTIONARY = "keyboard.personal_dictionary"
    /** Status only: post-commit prediction uses the same native engine ABI. */
    const val KEYBOARD_PREDICTION = "keyboard.prediction"
    /** Status only: bound through the service's named haptic manager getter. */
    const val KEYBOARD_HAPTICS = "keyboard.haptics"
    const val ANTI_MISTOUCH_GATE = "keyboard.antiMistouchGate"
    const val ANTI_MISTOUCH_CALLERS = "keyboard.antiMistouchCallers"
    const val KEYBOARD_HAPTIC_INTENSITY = "keyboard.hapticIntensity"
    const val KEYBOARD_HAPTIC_ENABLED = "keyboard.hapticEnabled"
    const val KEYBOARD_LAYOUT = "keyboard.layout"
    const val KEYBOARD_ACTIONS = "keyboard.actions"
    const val KEYBOARD_PICKER = "keyboard.picker"
    const val KEYBOARD_SETTINGS = "keyboard.settings"
    const val KEYBOARD_SWIPE = "keyboard.swipe"
    const val KEYBOARD_LETTER_APPEARANCE = "keyboard.letterAppearance"
    const val KEYBOARD_SURFACE_TEXT = "keyboard.surfaceText"
    const val KEYBOARD_CANDIDATE_TEXT_SIZE = "keyboard.candidateTextSize"
    const val AI_SAFETY_PARSERS = "aiSafety.parsers"
    const val VOICE_MODERATION = "voice.moderation"
    const val ASR_ERROR_MAPPER = "asr.errorMapper"
    const val ASR_ERROR_CALLBACK = "asr.errorCallback"
    const val OS_VERSION_GATE = "os.versionGate"
    const val HEIGHT_RECT = "height.rect"
    const val HEIGHT_CLAMP = "height.clamp"
    const val HEIGHT_RECT_GETTER = "height.rectGetter"
    const val HEIGHT_LAYOUT = "height.layout"
    const val HEIGHT_DRAG = "height.drag"
    const val HEIGHT_DRAG_KIND = "height.dragKind"
    const val MODERN_KEYBOARD = "keyboard.modern"
    const val BOTTOM_SPACING = "keyboard.bottomSpacing"
    const val BOTTOM_SPACING_CONSUME = "keyboard.bottomSpacingConsume"
    const val BOTTOM_SPACING_CALLERS = "keyboard.bottomSpacingCallers"
    const val TOOLBAR_PAINTER = "keyboard.toolbarPainter"
    const val TOOLBAR_BITMAP = "keyboard.toolbarBitmap"
    const val TOOLBAR_PINS = "keyboard.toolbarPins"
    const val TOOLBAR_PIN_STATE = "keyboard.toolbarPinState"
    const val TOOLBAR_ROWS = "keyboard.toolbarRows"
    const val TOOLBAR_HEIGHT = "keyboard.toolbarHeight"
    const val TOOLBAR_TOTAL_HEIGHT = "keyboard.toolbarTotalHeight"
    const val TOOLBAR_HEIGHT_CONSUME = "keyboard.toolbarHeightConsume"
    const val TOOLBAR_HEIGHT_CALLERS = "keyboard.toolbarHeightCallers"

    override val keys = listOf(
        ONE_HAND_DIMENSIONS, ONE_HAND_MENU_GRID, ONE_HAND_MENU_CARD,
        ONE_HAND_MENU_PANEL, ONE_HAND_MENU_CHUNK, KEYBOARD_HAPTIC_INTENSITY, KEYBOARD_HAPTIC_ENABLED,
        ANTI_MISTOUCH_GATE, ANTI_MISTOUCH_CALLERS,
        BACKSPACE_POPUPS, BACKSPACE_DIRECTION, KEYBOARD_KEY_PREVIEW, KEYBOARD_KEY_PREVIEW_FILL, T9_SIDEBAR_KEY, T9_SIDEBAR_PANEL, KOTLIN_COROUTINES,
        AI_SAFETY_PARSERS, VOICE_MODERATION, ASR_ERROR_MAPPER, ASR_ERROR_CALLBACK,
        OS_VERSION_GATE, HEIGHT_RECT, HEIGHT_CLAMP, HEIGHT_RECT_GETTER, HEIGHT_LAYOUT,
        HEIGHT_DRAG, HEIGHT_DRAG_KIND, MODERN_KEYBOARD, LEGACY_APPEARANCE,
        BOTTOM_SPACING, BOTTOM_SPACING_CONSUME, BOTTOM_SPACING_CALLERS,
        TOOLBAR_PAINTER, TOOLBAR_BITMAP, TOOLBAR_ROWS, TOOLBAR_PINS, TOOLBAR_PIN_STATE,
        TOOLBAR_HEIGHT, TOOLBAR_TOTAL_HEIGHT, TOOLBAR_HEIGHT_CONSUME, TOOLBAR_HEIGHT_CALLERS,
        KEYCAP, SYMBOL_CELLS, INLINE_EDITOR, HANDWRITING,
        KEYBOARD_ENGINE, KEYBOARD_LAYOUT, KEYBOARD_ACTIONS, KEYBOARD_PICKER,
        KEYBOARD_SETTINGS, KEYBOARD_SWIPE, KEYBOARD_LETTER_APPEARANCE, KEYBOARD_SURFACE_TEXT,
        KEYBOARD_CANDIDATE_TEXT_SIZE,
        T9_SHUANGPIN_INIT, T9_SHUANGPIN_BOOLEAN, T9_SHUANGPIN_STRING, CLOUD_BLACKLIST,
        PANEL_EXPANSION, PANEL_SNAP, PANEL_ANIMATE, PANEL_SPRING,
        UI_MANAGER, UI_MODE, UI_FLOATING, UI_CLOSING, UI_CLOSING_STATE, UI_AI_MODE, PANEL_CLOSE
    )

    fun modernKeyboard(): ModernKeyboardProfile? = strings(MODERN_KEYBOARD)?.let {
        runCatching { ModernKeyboardProfile.fromProperties(it) }.getOrNull()
    }

    override fun validateValues(key: String, values: List<String>): Boolean = when {
        key == LEGACY_APPEARANCE -> if (values.isEmpty()) TargetCompatibility.detect(checkNotNull(currentLoader())) != TargetGeneration.LEGACY
            else KeyboardAbi.validate(key, values, checkNotNull(currentLoader()))
        key == MODERN_KEYBOARD && values.isEmpty() -> TargetCompatibility.detect(checkNotNull(currentLoader())) == TargetGeneration.LEGACY
        key in KeyboardAbi.featureGroups && values.isEmpty() -> {
            val generation = TargetCompatibility.detect(checkNotNull(currentLoader()))
            when (key) {
                KEYCAP, SYMBOL_CELLS -> generation == TargetGeneration.LEGACY
                else -> generation != TargetGeneration.V21788
            }
        }
        key in KeyboardAbi.groups -> KeyboardAbi.validate(key, values, checkNotNull(currentLoader()))
        key == MODERN_KEYBOARD -> runCatching {
            ModernKeyboardProfile.fromProperties(values).validate(checkNotNull(currentLoader()))
        }.getOrDefault(false)
        key == AI_SAFETY_PARSERS -> values.size >= 2 && super.validateValues(key, values)
        key == BOTTOM_SPACING_CALLERS -> super.validateValues(key, values)
        key == TOOLBAR_PINS -> values.size >= 4 && super.validateValues(key, values)
        key == TOOLBAR_ROWS || key == TOOLBAR_HEIGHT_CALLERS || key == ANTI_MISTOUCH_CALLERS -> values.isNotEmpty() && super.validateValues(key, values)
        key == PANEL_CLOSE || key == KEYBOARD_KEY_PREVIEW_FILL ->
            values.isEmpty() || (values.size == 1 && super.validateValues(key, values))
        key == KOTLIN_COROUTINES -> values.size == 3 && super.validateValues(key, values)
        key == KEYBOARD_CANDIDATE_TEXT_SIZE -> values.size in setOf(1, 3, 5) && super.validateValues(key, values)
        else -> values.size == 1 && super.validateValues(key, values)
    }
}
