package io.mo.xatype.config

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.keyboard.PredictionMode
import io.mo.xatype.keyboard.PersonalDictionary
import io.mo.xatype.keyboard.ShortcutKeyboard
import io.mo.xatype.keyboard.Sidebar
import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.KeyboardHaptics
import io.mo.xatype.provider.OnlineDictContentProvider
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime

/**
 * Settings as seen by the hooked processes.
 *
 * Values come from the settings app through [io.mo.xatype.provider.LogContentProvider]
 * and are cached here. Types, defaults and ranges are declared in [ConfigSchema].
 */
object ConfigManager {
    const val PREFS_NAME = "settings"

    const val KEY_AI_SAFETY = "pref_ai_safety"
    const val KEY_VOICE_MODERATION = "pref_voice_moderation"
    const val KEY_CLOUD_BLACKLIST = "pref_cloud_blacklist"
    const val KEY_CLIPBOARD_SENSITIVE = "pref_clipboard_sensitive"
    const val KEY_CLIPBOARD_PERMANENT = "pref_clipboard_permanent"
    const val KEY_CLIPBOARD_SOURCE_POSITION = "pref_clipboard_source_position"
    const val KEY_CLIPBOARD_SOURCE = "pref_clipboard_source"
    const val KEY_CLIPBOARD_REMOTE = "pref_clipboard_remote"
    const val KEY_CLIPBOARD_SEARCH = "pref_clipboard_search"
    const val KEY_CLIPBOARD_COMPACT = "pref_clipboard_compact"
    const val KEY_CLIPBOARD_SPLIT = "pref_clipboard_split"
    const val KEY_SCREENSHOT_CLIPBOARD = "pref_screenshot_clipboard"
    val SCREENSHOT_CONFIG_URI: Uri = Uri.parse("content://io.mo.xatype.logprovider/screenshot_config")
    const val KEY_OS_VERSION_UNBLOCK = "pref_os_version_unblock"
    const val KEY_AI_ABILITY_UNLOCK = "pref_ai_ability_unlock"
    const val KEY_TELEMETRY_BLOCK = "pref_telemetry_block"
    const val KEY_LANDSCAPE_SPLIT = "pref_landscape_split"
    const val KEY_TABLET_QWERTY = "pref_tablet_qwerty"
    const val KEY_MINIMAL_QWERTY = "pref_minimal_qwerty"
    const val KEY_WECHAT_QWERTY = "pref_wechat_qwerty"
    const val KEY_HIDE_KEY_HINTS = "pref_hide_key_hints"
    const val KEY_NUMBER_ROW_CORNER_HINTS = "pref_number_row_corner_hints"
    const val KEY_QWERTY_NUMBER_ROW = "pref_qwerty_number_row"
    const val KEY_KEYBOARD_HEIGHT_UNBLOCK = "pref_keyboard_height_unblock"
    const val KEY_ONE_HAND_SIDE = "pref_one_hand_side"
    const val KEY_ONE_HAND_LAST_SIDE = "pref_one_hand_last_side"
    const val KEY_ONE_HAND_WIDTH = "pref_one_hand_width"
    const val KEY_KEYBOARD_SHORTCUTS = "pref_keyboard_shortcuts"
    const val KEY_TEXT_EDIT_PANEL = "pref_text_edit_panel"
    const val KEY_DISABLE_ANTI_MISTOUCH = "pref_disable_anti_mistouch"
    const val KEY_NATIVE_VIBRATION_LIMIT = "pref_native_vibration_limit"
    const val KEY_KEYBOARD_HAPTICS_MODE = "pref_keyboard_haptics_mode"
    const val KEY_HAPTIC_AMPLITUDE = "pref_haptic_amplitude"
    const val KEY_HAPTIC_DURATION = "pref_haptic_duration"
    const val KEY_TOOLBAR_HANDWRITING = "pref_toolbar_handwriting"
    const val KEY_KEYBOARD_HANDWRITING = "pref_keyboard_handwriting"
    /** dp an upward first stroke travels before handwriting claims it; shorter swipes stay the host's symbols. */
    const val KEY_HANDWRITING_UP_DISTANCE = "pref_handwriting_up_distance"
    const val HANDWRITING_UP_DISTANCE_DEFAULT = 150
    val HANDWRITING_UP_DISTANCE_RANGE get() = ConfigSchema.HANDWRITING_UP_DISTANCE_RANGE
    /** dp a leftward or rightward first stroke travels before handwriting claims it. */
    const val KEY_HANDWRITING_SIDE_DISTANCE = "pref_handwriting_side_distance"
    const val HANDWRITING_SIDE_DISTANCE_DEFAULT = 100
    val HANDWRITING_SIDE_DISTANCE_RANGE get() = ConfigSchema.HANDWRITING_SIDE_DISTANCE_RANGE
    const val KEY_T9_SHUANGPIN = "pref_t9_shuangpin"
    const val KEY_DELETE_SPEED = "pref_delete_speed"
    const val KEY_SHIFT_LOCK = "pref_shift_lock"
    const val KEY_DISABLE_BACKSPACE_SWIPE_UP = "pref_disable_backspace_swipe_up"
    const val KEY_SLIDE_DELETE = "pref_slide_delete"
    const val KEY_BACKSPACE_SWIPE_CLEAR = "pref_backspace_swipe_clear"
    const val KEY_DISABLE_ENGLISH_AUTO_SPACE = "pref_disable_english_auto_space"
    const val KEY_DISABLE_ENGLISH_PREDICTION = "pref_disable_english_prediction"
    const val KEY_INLINE_PINYIN = "pref_inline_pinyin"
    const val KEY_FUZZY_PINYIN = "pref_fuzzy_pinyin"
    const val KEY_EMOJI_CANDIDATES = "pref_emoji_candidates"
    const val KEY_MATCH_EXPANDED_CANDIDATE_TEXT_SIZE = "pref_match_expanded_candidate_text_size"
    const val KEY_PERSONAL_DICTIONARY = "pref_personal_dictionary"
    const val KEY_EXTENSION_TABLE = "pref_extension_table"
    const val KEY_EXTENSION_SHUANGPIN = "pref_extension_shuangpin"
    const val KEY_PERSONAL_DICTIONARY_ENTRIES = "pref_personal_dictionary_entries"
    const val KEY_PREDICTION_MODE = "pref_prediction_mode"
    const val KEY_T9_SHUANGPIN_SCHEME = "pref_t9_shuangpin_scheme"
    const val KEY_BOTTOM_SPACING_ENABLED = "pref_bottom_spacing_enabled"
    const val KEY_BOTTOM_SPACING = "pref_bottom_spacing" // 0 to 100 dp; global geometry
    const val KEY_TOOLBAR_HEIGHT_ENABLED = "pref_toolbar_height_enabled"
    const val KEY_TOOLBAR_HEIGHT = "pref_toolbar_height"
    const val TOOLBAR_HEIGHT_DEFAULT = 48
    val TOOLBAR_HEIGHT_RANGE get() = ConfigSchema.TOOLBAR_HEIGHT_RANGE
    // Action text drawn on keys that carry a downward-swipe shortcut.
    const val KEY_SHORTCUT_LABELS = "pref_shortcut_labels"
    const val KEY_SHORTCUT_LABEL_COLOR = "pref_shortcut_label_color" // RGB, -1 follows the key
    const val KEY_SHORTCUT_LABEL_OPACITY = "pref_shortcut_label_opacity"
    const val KEY_SHORTCUT_LABEL_SIZE = "pref_shortcut_label_size" // sp, 8 to 20
    const val KEY_SHORTCUT_LABEL_X = "pref_shortcut_label_x" // dp offset, -40 to 40
    const val KEY_SHORTCUT_LABEL_Y = "pref_shortcut_label_y" // dp offset, -40 to 40
    const val KEY_VERBOSE_LOG = "pref_verbose_log"
    const val KEY_SPLASH_ANIMATION = "pref_splash_animation" // Settings app only; defaults to on

    // Style & Appearance Configs
    const val KEY_STYLE_ENABLED = "pref_style_enabled"
    const val KEY_APPEARANCE_MODE = "pref_appearance_mode"
    const val KEY_CORNER_RADIUS = "pref_corner_radius"
    const val KEY_OPACITY = "pref_opacity" // 0 to 100
    const val KEY_BLUR_RADIUS = "pref_blur_radius" // 20 to 100
    const val KEY_BG_TYPE = "pref_bg_type" // 0: DYNAMIC_GLASS, 1: COLOR, 2: IMAGE
    const val KEY_BG_COLOR = "pref_bg_color"
    const val KEY_TEXT_COLOR = "pref_text_color" // Empty: automatic contrast, otherwise HEX color
    const val KEY_CANDIDATE_TEXT_COLOR = "pref_candidate_text_color"
    // Keep the original preference key so existing users retain the color they
    // selected before this setting was correctly identified as function-key-only.
    const val KEY_FUNCTION_KEYCAP_COLOR = "pref_keycap_color" // Empty: system color
    const val KEY_MENU_CARD_COLOR = "pref_menu_card_color" // Empty: system color
    const val KEY_CLIPBOARD_CARD_COLOR = "pref_clipboard_card_color" // Empty: system color
    const val KEY_LETTER_KEYCAP_COLOR = "pref_letter_keycap_color" // Empty: system color
    const val KEY_KEYCAP_STYLES = "pref_keycap_styles"
    const val KEY_KEY_POPUP_BACKGROUND = "pref_key_popup_background"
    const val KEY_KEY_POPUP_SELECTED = "pref_key_popup_selected"
    const val KEY_KEY_POPUP_TEXT = "pref_key_popup_text"
    const val KEY_FUNCTION_KEYCAP_OPACITY = "pref_function_keycap_opacity" // 0 to 100
    const val KEY_MENU_CARD_OPACITY = "pref_menu_card_opacity" // 0 to 100
    const val KEY_CLIPBOARD_CARD_OPACITY = "pref_clipboard_card_opacity" // 0 to 100
    const val KEY_LETTER_KEYCAP_OPACITY = "pref_letter_keycap_opacity" // 0 to 100
    const val KEY_BG_IMAGE_VERSION = "pref_bg_image_version"
    // Readability scrim: one switch for both profiles, color and opacity per profile.
    const val KEY_SCRIM_ENABLED = "pref_scrim_enabled"
    const val KEY_SCRIM_COLOR = "pref_scrim_color" // Empty: contrast with the label color
    const val KEY_SCRIM_OPACITY = "pref_scrim_opacity" // 0 to 100
    const val DEFAULT_SCRIM_OPACITY = 35
    // Specular rim along the keyboard card edge, per profile. 0 turns it off.
    const val KEY_RIM_HIGHLIGHT = "pref_rim_highlight" // 0 to 100
    const val KEY_RIM_POINT = "pref_rim_point"
    const val KEY_RIM_LIGHT = "pref_rim_light" // Light direction: 0 upper left, 1 top, 2 upper right

    /** The settings app notifies this URI after every write to the settings file. */
    val CONFIG_URI: Uri = Uri.parse("content://io.mo.xatype.logprovider/config")
    private val PROVIDER_URI: Uri = Uri.parse("content://io.mo.xatype.logprovider")
    private const val METHOD_GET_CONFIG = "get_config"
    /** Slider drags write many times in a row; refresh once they settle. */
    private const val CHANGE_DEBOUNCE_MS = 120L

    @Volatile private var module: XposedInterface? = null
    /** Latest local snapshot, overlaid with settings received from the provider. */
    @Volatile private var values: Map<String, Any?>? = null
    /** Dark-mode state [values] were resolved for. */
    @Volatile private var syncedDark: Boolean? = null
    /** Bumped by every change notification; a sync records the generation it started at. */
    @Volatile private var changeGeneration = 0L
    @Volatile private var syncedGeneration = -1L
    @Volatile private var observing = false
    @Volatile private var observerAttempted = false
    @Volatile private var failureLogged = false
    @Volatile private var decodedShortcutMaps: Map<ShortcutKeyboard, Pair<String?, Map<String, String>>> = emptyMap()
    private data class DictionarySnapshot(val stored: String, val pending: PersonalDictionary, val words: PersonalDictionary)
    @Volatile private var decodedPersonalDictionary: DictionarySnapshot? = null
    @Volatile private var additions: PendingDictionary? = null
    private var stopObserver: (() -> Unit)? = null
    private var editorPackage: String? = null
    @Volatile private var themes: ImeThemes? = null
    @Volatile internal var onThemesUpdated: (() -> Unit)? = null

    @Synchronized
    internal fun paletteState() = themes?.paletteState(syncedDark ?: isDarkAppearance(), editorPackage)
        ?.takeIf { isAppearanceEnabled() }
    @Volatile private var restored = false
    @Volatile private var verified = false
    @Volatile private var retryAfter = Long.MAX_VALUE
    private val cacheWorker by lazy { HookLifetime.worker("xatype-config-sync") }
    private val stateWriter by lazy { HookLifetime.worker("xatype-local-state") }
    @Volatile private var pendingSide: ImeRuntimeCache.Side? = null
    private val pendingSync = java.util.concurrent.atomic.AtomicBoolean()
    private val fetchLock = Any()

    @Volatile private var imeProcess = false
    @Volatile internal var systemUiProcess = false
        private set
    @Volatile internal var onScreenshotSettings: (() -> Unit)? = null
    @Volatile private var nextHostAttempt = 0L
    @Volatile private var hostSettings: HostSettingsCache? = null

    @Synchronized
    private fun restoreHost(context: Context) {
        if (hostSettings != null) return
        runCatching {
            val cache = HostSettingsCache.forHost(context, systemUiProcess)
            val saved = cache.read()
            if (values == null && saved != null) values = saved
            hostSettings = cache
            if (systemUiProcess && saved != null) onScreenshotSettings?.invoke()
        }
    }

    internal fun acceptClipboardSettings(context: Context, flags: Bundle): Boolean {
        if (imeProcess || systemUiProcess || !flags.containsKey(KEY_CLIPBOARD_PERMANENT) ||
            !flags.containsKey(KEY_VERBOSE_LOG)) return false
        restoreHost(context)
        val cache = hostSettings ?: return false
        val next = mapOf(KEY_CLIPBOARD_PERMANENT to flags.getBoolean(KEY_CLIPBOARD_PERMANENT),
            KEY_VERBOSE_LOG to flags.getBoolean(KEY_VERBOSE_LOG))
        values = next
        return runCatching { cache.save(next) }.isSuccess
    }

    private val hostRefresh by lazy { SystemUiRefresh(cacheWorker) }

    @Synchronized
    private fun restoreCache(context: Context) {
        if (restored) return
        val cache = runCatching { ImeRuntimeCache.forIme(context) }.getOrNull() ?: return
        if (!context.getSystemService(android.os.UserManager::class.java).isUserUnlocked) return
        val settings = cache.settings()
        pendingSide = cache.pendingSide()
        additions = runCatching { PendingDictionary(cache.root) }.getOrNull()
        val base = current() + settings.orEmpty()
        if (base[KEY_EXTENSION_TABLE] == true) ExtensionRuntime.restore(cache)
        values = pendingSide?.applyTo(base) ?: base
        themes = ImeThemeCache(cache.themeDirectory).restore()
        android.util.Log.i("XiaoAiTypeUnblock", "Private settings restored: ${settings != null}, theme: ${themes != null}")
        restored = true
    }

    @Synchronized
    fun init(module: XposedInterface, ime: Boolean, systemUi: Boolean) {
        if (systemUi) systemUiProcess = true
        if (ime) imeProcess = true
        if (this.module == null) HookLifetime.onWorkerCleanup(::stopObserving)
        this.module = module
    }

    /**
     * Makes sure the cached settings are current. Cheap after the first call: it only
     * calls into the settings app when nothing is cached yet, the dark/light state
     * changed, or a change notification arrived that the background refresh has not
     * handled yet. Without a working change observer it falls back to syncing every time.
     *
     * [force] reads regardless; for callers reacting to their own change signal, which can
     * arrive before this object's observer has counted the change.
     */
    fun syncFromProvider(context: Context, force: Boolean = false) {
        if (HookLifetime.retired) return
        // The standalone phrase provider also services synchronous clipboard calls from the IME.
        if (!imeProcess) {
            val app = context.applicationContext ?: context
            if (!systemUiProcess && hostSettings == null) restoreHost(app)
            if (!force && !systemUiProcess && android.os.SystemClock.elapsedRealtime() < nextHostAttempt) return
            if (force || !isCurrent(isSystemDark(app))) {
                hostRefresh.request {
                    if (hostSettings == null) restoreHost(app)
                    syncNow(app, force)
                }
            }
            return
        }
        syncNow(context, force)
    }

    private fun isCurrent(dark: Boolean) = values != null && syncedDark == dark && observing &&
        syncedGeneration == changeGeneration && android.os.SystemClock.elapsedRealtime() < retryAfter

    private fun syncNow(context: Context, force: Boolean) {
        if (HookLifetime.retired) return
        val dark = isSystemDark(context)
        if (imeProcess && context is android.inputmethodservice.InputMethodService) {
            val name = context.currentInputEditorInfo?.packageName
            synchronized(this) {
                if (editorPackage != name) {
                    editorPackage = name
                    themes?.let { values = current() + it.selected(dark, name) }
                }
            }
        }
        // The clipboard plug-in may supply a package or device-protected context.
        val app = context.applicationContext ?: context
        if (!observerAttempted) registerObserver(app)
        if (!restored && imeProcess) restoreCache(app)
        if (!force && isCurrent(dark)) return
        if (!force && imeProcess) {
            // A suspended provider must not hold the keyboard UI thread on cold start.
            synchronized(this) {
                val local = themes
                if (local != null && syncedDark != dark) {
                    values = current() + local.selected(dark, editorPackage)
                    syncedDark = dark
                }
            }
            if (pendingSync.compareAndSet(false, true)) {
                cacheWorker {
                    try { fetch(app, isSystemDark(app)) } finally { pendingSync.set(false) }
                }
            }
            return
        }
        fetch(app, dark)
    }

    private fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun fetch(context: Context, dark: Boolean) = synchronized(fetchLock) {
        val generation = changeGeneration
        try {
            val ime = imeProcess
            val sent = additions?.pending?.takeIf { ime && it.entries.isNotEmpty() }
            if (sent != null) {
                // Never hold the local writer's lock across a potentially frozen Binder call.
                runCatching {
                    context.contentResolver.call(OnlineDictContentProvider.CONTENT_URI,
                        OnlineDictContentProvider.ADD_ENTRIES, sent.encode(), null)
                }
            }
            val side = if (ime) pendingSide else null
            if (side != null) {
                val update = Bundle().apply {
                    putInt(KEY_ONE_HAND_SIDE, side.side)
                    putInt(KEY_ONE_HAND_LAST_SIDE, side.last)
                }
                checkNotNull(context.contentResolver.call(PROVIDER_URI,
                    io.mo.xatype.provider.LogContentProvider.METHOD_SET_ONE_HAND, null, update))
            }
            val extras = Bundle().apply {
                putBoolean(AppearanceProfiles.EXTRA_DARK, dark)
                if (ime) putBoolean(AppearanceProfiles.OTHER_PROFILE, true)
            }
            val bundle = context.contentResolver.call(PROVIDER_URI, METHOD_GET_CONFIG, null, extras)
                ?: error("provider returned no settings")
            check(bundle.containsKey(KEY_STYLE_ENABLED) && (!ime || bundle.containsKey(KEY_KEYCAP_STYLES)))
            val incoming = ConfigSchema.fromBundle(bundle) +
                (AppearanceProfiles.ACTIVE_DARK to bundle.getBoolean(AppearanceProfiles.ACTIVE_DARK, dark))
            var cached = false
            if (ime && !HookLifetime.retired) {
                io.mo.xatype.hooks.ClipboardPermanentHook.syncSettings(context,
                    incoming[KEY_CLIPBOARD_PERMANENT] == true, incoming[KEY_VERBOSE_LOG] == true)
                bundle.getString(ExtensionRuntime.REVISION)?.let {
                    ExtensionRuntime.sync(context, if (incoming[KEY_EXTENSION_TABLE] == true) it else "")
                }
                val shape = bundle.getBundle(ImeKeyboardCache.SHAPE)
                val grouped = bundle.getBundle(ImeKeyboardCache.GROUPED)
                if (shape != null && grouped != null) {
                    io.mo.xatype.hooks.KeyboardSelectionHook.acceptSettings(shape, grouped)
                    runCatching {
                        ImeKeyboardCache.forIme(context).savePicker(shape, grouped)
                        ImeKeyboardCache.scheduleShape(context, shape)
                        io.mo.xatype.language.LanguageRuntime.sync(context, shape, cached = false)
                    }.onFailure { android.util.Log.w("XiaoAiTypeUnblock", "Picker cache write failed", it) }
                }
                runCatching {
                    val cache = ImeRuntimeCache.forIme(context)
                    cache.saveSettings(incoming)
                    cached = true
                    if (side != null && incoming[KEY_ONE_HAND_SIDE] == side.side) synchronized(this) {
                        if (pendingSide === side) {
                            pendingSide = null
                            stateWriter { if (pendingSide == null) cache.clearSide() }
                        }
                    }
                }.onFailure { android.util.Log.w("XiaoAiTypeUnblock", "Settings cache write failed", it) }
            }
            synchronized(this) {
                val active = themes?.let { incoming + it.selected(dark, editorPackage) } ?: incoming
                values = pendingSide?.applyTo(active) ?: active
                syncedDark = dark
                syncedGeneration = generation
                retryAfter = if (pendingSide != null || sent != null)
                    android.os.SystemClock.elapsedRealtime() + 5_000L else Long.MAX_VALUE
            }
            if (!ime) {
                nextHostAttempt = 0L
                if (systemUiProcess) onScreenshotSettings?.invoke()
                runCatching { hostSettings?.save(incoming) }
                    .onFailure { android.util.Log.w("XiaoAiTypeUnblock", "Host settings cache write failed", it) }
            }
            if (cached && sent != null) {
                additions?.acknowledge(sent, incoming[KEY_PERSONAL_DICTIONARY_ENTRIES] as? String)
            }
            if (ime && bundle.containsKey(KEY_KEYCAP_STYLES)) {
                val active = ImeThemes.profile(incoming)
                val activeDark = active[AppearanceProfiles.ACTIVE_DARK] as Boolean
                val other = bundle.getBundle(AppearanceProfiles.OTHER_PROFILE)?.let {
                    val profile = ConfigSchema.fromBundle(it).filterKeys(ConfigSchema.profileDefaults::containsKey)
                    ImeThemes.profile(incoming + profile + (AppearanceProfiles.ACTIVE_DARK to !activeDark))
                } ?: active
                val manual = AppearanceProfiles.MANUAL_DARK.takeIf { bundle.containsKey(it) }?.let { bundle.getBoolean(it) }
                val modes = AppearanceProfiles.appModes(bundle.getString(AppearanceProfiles.APP_MODES))
                val next = if (activeDark) ImeThemes(other, active, manual, modes)
                    else ImeThemes(active, other, manual, modes)
                if (next != themes || !verified) updateThemes(context.applicationContext ?: context, next, generation)
            }
            if (failureLogged) {
                failureLogged = false
                module?.let { XposedUtils.log(it, "[Config] Settings sync recovered") }
            }
        } catch (t: Throwable) {
            if (imeProcess) retryAfter = android.os.SystemClock.elapsedRealtime() + 5_000L
            else nextHostAttempt = android.os.SystemClock.elapsedRealtime() + 5_000L
            if (!failureLogged) {
                failureLogged = true
                val using = if (values == null) "defaults (all features off)" else "last synced values"
                module?.let { XposedUtils.logWarn(it, "[Config] Settings sync failed, using $using: $t") }
            }
        }
    }

    private fun updateThemes(app: Context, next: ImeThemes, generation: Long) = cacheWorker {
        if (generation != changeGeneration || HookLifetime.retired) return@cacheWorker
        try {
            ImeThemeCache.sync(app, next) { generation == changeGeneration && !HookLifetime.retired }
            synchronized(this) {
                if (generation == changeGeneration && !HookLifetime.retired) {
                    themes = next
                    verified = true
                    values = current() + next.selected(syncedDark ?: isSystemDark(app), editorPackage)
                    onThemesUpdated?.invoke()
                }
            }
        } catch (failure: Exception) {
            module?.let { XposedUtils.logWarn(it, "[Theme] Could not update private cache: $failure") }
            if (generation == changeGeneration) retryAfter = android.os.SystemClock.elapsedRealtime() + 5_000L
        }
    }

    /** One observer per process. Changes are fetched on its own thread, after a short debounce. */
    @Synchronized
    private fun registerObserver(context: Context) {
        if (observerAttempted || HookLifetime.retired) return
        observerAttempted = true
        val app = context.applicationContext ?: context
        val thread = HandlerThread("xatype-config").apply { start() }
        val handler = Handler(thread.looper)
        val refresh = Runnable { fetch(app, isSystemDark(app)) }
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                changeGeneration++
                handler.removeCallbacks(refresh)
                handler.postDelayed(refresh, CHANGE_DEBOUNCE_MS)
            }
        }
        try {
            app.contentResolver.registerContentObserver(CONFIG_URI, false, observer)
            observing = true
            stopObserver = {
                thread.quit()
                app.contentResolver.unregisterContentObserver(observer)
                thread.join(4_000)
                check(!thread.isAlive) { "Config observer is still running" }
            }
        } catch (t: Throwable) {
            thread.quitSafely()
            module?.let { XposedUtils.logWarn(it, "[Config] Change observer unavailable, syncing on every show: $t") }
        }
    }

    private fun stopObserving() {
        val stop = synchronized(this) { stopObserver.also { stopObserver = null } }
        stop?.invoke()
    }

    private fun current(): Map<String, Any?> = values ?: ConfigSchema.defaults
    private fun bool(key: String): Boolean = current()[key] as? Boolean ?: false
    private fun int(key: String): Int = current()[key] as? Int ?: ConfigSchema.defaults[key] as Int
    private fun long(key: String): Long = current()[key] as? Long ?: 0L
    private fun string(key: String): String =
        current()[key] as? String ?: (ConfigSchema.defaults[key] as? String).orEmpty()

    fun isAiSafetyEnabled() = bool(KEY_AI_SAFETY)
    fun isVoiceModerationEnabled() = bool(KEY_VOICE_MODERATION)
    fun isCloudBlacklistEnabled() = bool(KEY_CLOUD_BLACKLIST)
    fun isClipboardSensitiveEnabled() = bool(KEY_CLIPBOARD_SENSITIVE)
    fun isClipboardPermanentEnabled() = bool(KEY_CLIPBOARD_PERMANENT)
    internal fun clipboardSourcePosition() =
        io.mo.xatype.keyboard.ClipboardSourcePosition.resolve(int(KEY_CLIPBOARD_SOURCE_POSITION))
    fun isClipboardSourceEnabled() = bool(KEY_CLIPBOARD_SOURCE)
    fun isClipboardRemoteEnabled() = bool(KEY_CLIPBOARD_REMOTE)
    fun isClipboardSearchEnabled() = bool(KEY_CLIPBOARD_SEARCH)
    fun isClipboardCompactEnabled() = bool(KEY_CLIPBOARD_COMPACT)
    fun isClipboardSplitEnabled() = bool(KEY_CLIPBOARD_SPLIT)
    fun isScreenshotClipboardEnabled() = bool(KEY_SCREENSHOT_CLIPBOARD)
    fun isOsVersionUnblockEnabled() = bool(KEY_OS_VERSION_UNBLOCK)
    fun isAiAbilityUnlockEnabled() = bool(KEY_AI_ABILITY_UNLOCK)
    fun isTelemetryBlockEnabled() = bool(KEY_TELEMETRY_BLOCK)
    fun isVerboseLogEnabled() = bool(KEY_VERBOSE_LOG)

    fun isLandscapeSplitEnabled() = bool(KEY_LANDSCAPE_SPLIT)
    fun isTabletQwertyEnabled() = bool(KEY_TABLET_QWERTY)
    fun isMinimalQwertyEnabled() = bool(KEY_MINIMAL_QWERTY)
    // Older backups could enable both styles. Keep the layout that previously took precedence.
    fun isWechatQwertyEnabled() = bool(KEY_WECHAT_QWERTY) && !isMinimalQwertyEnabled()
    fun hideKeyHints() = bool(KEY_HIDE_KEY_HINTS)
    fun numberRowCornerHints() = bool(KEY_NUMBER_ROW_CORNER_HINTS)
    fun isQwertyNumberRowEnabled() = bool(KEY_QWERTY_NUMBER_ROW)
    fun isKeyboardHeightUnblockEnabled() = bool(KEY_KEYBOARD_HEIGHT_UNBLOCK)
    fun getOneHandSide() = int(KEY_ONE_HAND_SIDE)
    fun getOneHandLastSide() = io.mo.xatype.hooks.OneHandPolicy.rememberedSide(
        getOneHandSide(), int(KEY_ONE_HAND_LAST_SIDE))

    /** Preserve the last active direction even when turning the layout off, including old installs. */
    fun editOneHandSide(prefs: SharedPreferences, side: Int): SharedPreferences.Editor {
        require(side in 0..2)
        val policy = io.mo.xatype.hooks.OneHandPolicy
        val previous = policy.rememberedSide(prefs.getInt(KEY_ONE_HAND_SIDE, policy.OFF),
            prefs.getInt(KEY_ONE_HAND_LAST_SIDE, policy.RIGHT))
        return prefs.edit().putInt(KEY_ONE_HAND_SIDE, side)
            .putInt(KEY_ONE_HAND_LAST_SIDE, policy.rememberedSide(side, previous))
    }
    fun setOneHandSide(context: Context, side: Int) {
        require(side in 0..2)
        val app = context.applicationContext ?: context
        val change = ImeRuntimeCache.Side(side, io.mo.xatype.hooks.OneHandPolicy.rememberedSide(side, getOneHandLastSide()))
        synchronized(this) {
            pendingSide = change
            values = change.applyTo(current())
        }
        // Persist independently of the worker that may already be waiting on the provider.
        stateWriter {
            if (pendingSide !== change) return@stateWriter
            runCatching { ImeRuntimeCache.forIme(app).queueSide(change) }
                .onFailure { android.util.Log.w("XiaoAiTypeUnblock", "Cannot persist one-hand mode", it) }
            cacheWorker { if (pendingSide === change) fetch(app, isSystemDark(app)) }
        }
    }
    fun getOneHandWidth() = int(KEY_ONE_HAND_WIDTH)
    fun isKeyboardShortcutsEnabled() = bool(KEY_KEYBOARD_SHORTCUTS)
    fun isTextEditPanelEnabled() = bool(KEY_TEXT_EDIT_PANEL)
    fun isAntiMistouchDisabled() = bool(KEY_DISABLE_ANTI_MISTOUCH)
    fun keyboardHapticsMode(): KeyboardHaptics.Mode {
        val settings = current()
        return KeyboardHaptics.Mode.resolve(settings[KEY_KEYBOARD_HAPTICS_MODE] as? String,
            settings[KEY_NATIVE_VIBRATION_LIMIT] == true)
    }
    fun keyboardHapticsMode(prefs: SharedPreferences) = KeyboardHaptics.Mode.resolve(
        prefs.getString(KEY_KEYBOARD_HAPTICS_MODE, null), prefs.getBoolean(KEY_NATIVE_VIBRATION_LIMIT, false))
    fun isNativeVibrationLimitEnabled() = keyboardHapticsMode() == KeyboardHaptics.Mode.NATIVE_200
    fun getHapticAmplitude() = int(KEY_HAPTIC_AMPLITUDE)
    fun getHapticDuration() = int(KEY_HAPTIC_DURATION)
    fun isToolbarHandwritingEnabled() = bool(KEY_TOOLBAR_HANDWRITING)
    fun isKeyboardHandwritingEnabled() = bool(KEY_KEYBOARD_HANDWRITING)
    fun getHandwritingUpDistance() = int(KEY_HANDWRITING_UP_DISTANCE)
    fun getHandwritingSideDistance() = int(KEY_HANDWRITING_SIDE_DISTANCE)
    fun isT9ShuangpinEnabled() = bool(KEY_T9_SHUANGPIN)
    fun getT9ShuangpinScheme() = string(KEY_T9_SHUANGPIN_SCHEME)
    fun getDeleteSpeed() = int(KEY_DELETE_SPEED)
    fun isShiftLockEnabled() = bool(KEY_SHIFT_LOCK)
    fun isBackspaceSwipeUpDisabled() = bool(KEY_DISABLE_BACKSPACE_SWIPE_UP)
    fun isSlideDeleteEnabled() = bool(KEY_SLIDE_DELETE)
    fun isBackspaceSwipeClearEnabled() = bool(KEY_BACKSPACE_SWIPE_CLEAR)
    fun isEnglishAutoSpaceDisabled() = bool(KEY_DISABLE_ENGLISH_AUTO_SPACE)
    fun isEnglishPredictionDisabled() = bool(KEY_DISABLE_ENGLISH_PREDICTION)
    fun isInlinePinyinEnabled() = bool(KEY_INLINE_PINYIN)
    fun isFuzzyPinyinEnabled() = bool(KEY_FUZZY_PINYIN)
    fun isEmojiCandidatesEnabled() = bool(KEY_EMOJI_CANDIDATES)
    fun isPersonalDictionaryEnabled() = bool(KEY_PERSONAL_DICTIONARY)
    fun extensionEnabled(doublePinyin: Boolean) = bool(KEY_EXTENSION_TABLE) &&
        (!doublePinyin || bool(KEY_EXTENSION_SHUANGPIN))

    internal fun addDictionaryEntry(context: Context, entry: PersonalDictionary.Entry) {
        val app = context.applicationContext ?: context
        if (!restored) restoreCache(app)
        checkNotNull(additions).add(string(KEY_PERSONAL_DICTIONARY_ENTRIES), entry)
        cacheWorker {
            if (additions?.pending?.entries?.isNotEmpty() == true) fetch(app, isSystemDark(app))
        }
    }

    fun personalDictionary(): PersonalDictionary {
        if (!isPersonalDictionaryEnabled()) return PersonalDictionary.EMPTY
        val pending = additions?.pending ?: PersonalDictionary.EMPTY
        val stored = string(KEY_PERSONAL_DICTIONARY_ENTRIES)
        decodedPersonalDictionary?.takeIf { it.stored == stored && it.pending === pending }?.let { return it.words }
        return PersonalDictionary.decode(stored).including(pending).also {
            decodedPersonalDictionary = DictionarySnapshot(stored, pending, it)
        }
    }

    fun getPredictionMode(): PredictionMode = PredictionMode.resolve(string(KEY_PREDICTION_MODE))
    fun isBottomSpacingEnabled() = bool(KEY_BOTTOM_SPACING_ENABLED)
    fun getBottomSpacing() = int(KEY_BOTTOM_SPACING)
    fun isToolbarHeightEnabled() = bool(KEY_TOOLBAR_HEIGHT_ENABLED)
    fun shouldMatchExpandedCandidateTextSize() = bool(KEY_MATCH_EXPANDED_CANDIDATE_TEXT_SIZE)
    fun getToolbarHeight() = int(KEY_TOOLBAR_HEIGHT)
    fun isShortcutLabelsEnabled() = bool(KEY_SHORTCUT_LABELS)
    fun getShortcutLabelColor() = int(KEY_SHORTCUT_LABEL_COLOR)
    fun getShortcutLabelOpacity() = int(KEY_SHORTCUT_LABEL_OPACITY)
    fun getShortcutLabelSize() = int(KEY_SHORTCUT_LABEL_SIZE)
    fun getShortcutLabelX() = int(KEY_SHORTCUT_LABEL_X)
    fun getShortcutLabelY() = int(KEY_SHORTCUT_LABEL_Y)

    internal fun getKeyboardPositions(keyboard: KeyboardPositions): String? = current()[keyboard.prefKey] as? String
    internal fun getSidebarSymbols(sidebar: Sidebar): String? = current()[sidebar.symbolsKey] as? String
    internal fun getSidebarVisibleCount(sidebar: Sidebar): Int = int(sidebar.countKey)

    /** Key-to-action mapping of [keyboard]'s downward-swipe shortcuts. Called for every rendered key. */
    fun getShortcutMapping(keyboard: ShortcutKeyboard): Map<String, String> {
        val stored = current()[keyboard.prefKey] as? String
        decodedShortcutMaps[keyboard]?.let { (raw, mapping) -> if (raw == stored) return mapping }
        val mapping = keyboard.decode(stored)
        decodedShortcutMaps = decodedShortcutMaps + (keyboard to (stored to mapping))
        return mapping
    }

    /** The master switch also enables geometry-only edits in official mode. */
    fun isAppearanceEnabled() = bool(KEY_STYLE_ENABLED)
    fun isOfficialAppearance() = isAppearanceEnabled() &&
        string(KEY_APPEARANCE_MODE) == AppearancePresetStore.OFFICIAL
    /** Palette, opacity and material overrides are exclusive to custom schemes. */
    fun isStyleEnabled() = isAppearanceEnabled() && !isOfficialAppearance()
    fun getCornerRadius() = int(KEY_CORNER_RADIUS)
    fun getOpacity() = int(KEY_OPACITY)
    fun getBlurRadius() = int(KEY_BLUR_RADIUS)
    fun getBgType() = int(KEY_BG_TYPE)
    fun getBgColor() = string(KEY_BG_COLOR)
    fun getTextColor() = string(KEY_TEXT_COLOR)
    fun getCandidateTextColor() = string(KEY_CANDIDATE_TEXT_COLOR)
    fun getFunctionKeycapColor() = string(KEY_FUNCTION_KEYCAP_COLOR)
    fun getMenuCardColor() = string(KEY_MENU_CARD_COLOR)
    fun getClipboardCardColor() = string(KEY_CLIPBOARD_CARD_COLOR)
    fun getLetterKeycapColor() = string(KEY_LETTER_KEYCAP_COLOR)
    fun getKeycapStyles() = string(KEY_KEYCAP_STYLES)
    @Synchronized
    internal fun appDarkOverride(): Boolean? =
        if (isAppearanceEnabled()) themes?.appModes?.get(editorPackage) else null

    internal fun isDarkAppearance() = bool(AppearanceProfiles.ACTIVE_DARK)
    fun getKeyPopupBackground() = string(KEY_KEY_POPUP_BACKGROUND)
    fun getKeyPopupSelected() = string(KEY_KEY_POPUP_SELECTED)
    fun getKeyPopupText() = string(KEY_KEY_POPUP_TEXT)
    fun getFunctionKeycapOpacity() = int(KEY_FUNCTION_KEYCAP_OPACITY)
    fun getMenuCardOpacity() = int(KEY_MENU_CARD_OPACITY)
    fun getClipboardCardOpacity() = int(KEY_CLIPBOARD_CARD_OPACITY)
    fun getLetterKeycapOpacity() = int(KEY_LETTER_KEYCAP_OPACITY)
    fun getBgImageVersion() = long(KEY_BG_IMAGE_VERSION)
    fun isScrimEnabled() = bool(KEY_SCRIM_ENABLED)
    fun getScrimColor() = string(KEY_SCRIM_COLOR)
    fun getScrimOpacity() = int(KEY_SCRIM_OPACITY)
    fun getRimHighlight() = int(KEY_RIM_HIGHLIGHT)
    fun getRimPoint() = int(KEY_RIM_POINT)
    fun getRimLight() = int(KEY_RIM_LIGHT)

    fun getLocalPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
