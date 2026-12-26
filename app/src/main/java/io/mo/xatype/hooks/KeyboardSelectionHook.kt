package io.mo.xatype.hooks

import io.mo.xatype.compat.imeMethod

import android.content.Context
import androidx.core.content.edit
import android.graphics.drawable.Drawable
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Looper
import android.util.TypedValue
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostCoroutines
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiField
import io.mo.xatype.compat.abiMethod
import io.mo.xatype.language.LanguageRuntime
import io.mo.xatype.keyboard.KeyboardChoice
import io.mo.xatype.keyboard.LanguageCycle
import io.mo.xatype.keyboard.KeyboardPickerBridge
import io.mo.xatype.keyboard18.Keyboard18Store
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.config.ImeKeyboardCache
import io.mo.xatype.shape.ShapeStore
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Add choices to the host's own picker. The host still owns rendering and switching. */
object KeyboardSelectionHook {
    private const val PREFS = "xatype_keyboard_choice"
    private const val SELECTED = "selected"
    private data class Visibility(val shape: Boolean, val keyboard18: Boolean,
                                  val legacyShape: Boolean, val legacy18: Boolean, val keyboard14: Boolean,
                                  val groupedSettings: Bundle)
    @Volatile private var visibility: Visibility? = null
    private val languages get() = if (HostSymbols.has(HostSymbols.KEYBOARD_ENGINE) &&
        HostSymbols.KEYBOARD_ENGINE !in HostSymbols.missing) LanguageRuntime.available() else emptyMap()
    private val restored = AtomicBoolean()
    private val firstRead = CountDownLatch(1)
    private val waited = AtomicBoolean()
    @Volatile private var context: Context? = null
    @Volatile private var ready = false
    private var selectionRequest: Any? = null
    private var engineSwitcher: EngineSwitcher? = null

    @Synchronized
    internal fun acceptSettings(shape: Bundle, keyboard18: Bundle) {
        // Pin the scheme for the lifetime of any active grouped engine.
        if (!ready || visibility != null) return
        val engineReady = HostSymbols.has(HostSymbols.KEYBOARD_ENGINE) && HostSymbols.KEYBOARD_ENGINE !in HostSymbols.missing
        val layoutReady = HostSymbols.has(HostSymbols.KEYBOARD_LAYOUT) && HostSymbols.KEYBOARD_LAYOUT !in HostSymbols.missing
        visibility = Visibility(shape.getBoolean(ShapeStore.SHOW_IN_PICKER) && engineReady,
            keyboard18.getBoolean(Keyboard18Store.SHOW_IN_PICKER) && engineReady && layoutReady,
            shape.getBoolean(ShapeStore.ENABLED), keyboard18.getBoolean(Keyboard18Store.ENABLED),
            keyboard18.getBoolean(Keyboard18Store.SHOW14_IN_PICKER) && engineReady && layoutReady,
            keyboard18)
        firstRead.countDown()
    }

    // Do not hold a monitor across Binder calls. A frozen module must not block native pinyin.
    private fun resolveVisibility(ctx: Context, saved: String?): Visibility? {
        visibility?.let { return it }
        val app = ctx.applicationContext ?: ctx
        if (!restored.get() && app.getSystemService(android.os.UserManager::class.java).isUserUnlocked &&
            restored.compareAndSet(false, true)) {
            runCatching { ImeKeyboardCache.forIme(app).readPicker() }.getOrNull()
                ?.let { (shape, grouped) ->
                    runCatching { LanguageRuntime.sync(app, shape, cached = true) }
                    acceptSettings(shape, grouped)
                }
        }
        ConfigManager.syncFromProvider(app)
        visibility?.let { return it }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            firstRead.await(2, TimeUnit.SECONDS)
        } else if (saved != KeyboardChoice.PINYIN.id && waited.compareAndSet(false, true)) {
            firstRead.await(60, TimeUnit.MILLISECONDS)
        }
        return visibility
    }

    // Visibility and double-pinyin settings take effect together on IME restart.
    internal fun groupedSettings(): Bundle = checkNotNull(visibility).groupedSettings

    fun selected(ctx: Context): KeyboardChoice {
        if (!ready) return KeyboardChoice.PINYIN
        context = ctx.applicationContext ?: ctx
        return runCatching {
            val sp = ctx.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val saved = sp.getString(SELECTED, null)
            val visible = resolveVisibility(ctx, saved) ?: return KeyboardChoice.PINYIN
            KeyboardChoice.resolve(saved, visible.shape, visible.keyboard18, visible.legacyShape, visible.legacy18,
                visible.keyboard14, languages.keys).also {
                // Store migration/fallback so a hidden choice cannot unexpectedly reactivate later.
                if (saved != it.id && !LanguageRuntime.pending(saved)) check(sp.edit().putString(SELECTED, it.id).commit())
            }
        }.getOrDefault(KeyboardChoice.PINYIN)
    }

    fun install(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_PICKER)
        val picker = KeyboardPickerBridge(loader, abi)
        val callback = abi.type("bd.b")
        val invoke = callback.abiMethod(abi, "g", Any::class.java)
        val compose = abi.type("s0.p")
        val screen = abi.type("z9.u7").abiMethod(abi, "a0", String::class.java,
            callback, abi.type("kotlin.jvm.functions.Function0"), Set::class.java,
            compose, Int::class.javaPrimitiveType)
        val rows = abi.namedMethods("oc.m", "T0").single()
        val hostService = abi.type("com.mi.ime.MiInputMethodService")
        // onModeSelected is a synthetic lambda capturing the service; 0.2.1246 moved it to another
        // lambda class (qb.z0), so read the captured service instead of matching one class.
        fun hostContext(callback: Any): Context? = callback.javaClass.declaredFields
            .firstOrNull { hostService.isAssignableFrom(it.type) }
            ?.apply { isAccessible = true }?.get(callback) as? Context

        // Add mode items at the selector's row grouping boundary. Avoid hooking listOf,
        // which is called throughout ordinary keyboard composition and input handling.
        module.hook(rows).intercept { chain ->
            val ctx = context
            val visible = visibility
            val items = chain.getArg(0) as? List<*>
            if (!ready || ctx == null || visible == null || items == null || items.size !in 1..4) chain.proceed()
            else {
                val extended = picker.extend(items.toTypedArray(), visible.shape, visible.keyboard18, visible.keyboard14, languages)
                if (extended == null) chain.proceed() else chain.proceed(arrayOf(extended, chain.getArg(1)))
            }
        }
        module.deoptimize(rows)
        // ART may have inlined row grouping into this composable before hook installation.
        module.deoptimize(abi.type("z9.c3").abiMethod(abi, "m", Any::class.java, Any::class.java))
        module.hook(screen).intercept { chain ->
            val original = chain.getArg(1)!!
            val previous = if (Proxy.isProxyClass(original.javaClass)) Proxy.getInvocationHandler(original) as? SelectionCallback else null
            val ctx = previous?.context ?: hostContext(original)
            if (ctx == null) chain.proceed() else {
                val choice = selected(ctx)
                val visible = visibility
                if (visible == null) chain.proceed() else {
                    val handler = previous ?: SelectionCallback(module, ctx, original) { target, id -> invoke.invoke(target, id) }
                    val wrapped = if (previous != null) original else Proxy.newProxyInstance(loader, arrayOf(callback), handler)
                    val args = chain.args.toTypedArray()
                    if (args[0] == KeyboardChoice.PINYIN.id) args[0] = choice.id
                    args[1] = wrapped
                    args[3] = (args[3] as? Set<*>)?.let {
                        KeyboardPickerBridge.modes(it, choice, visible.shape, visible.keyboard18, visible.keyboard14, languages)
                    }
                    chain.proceed(args)
                }
            }
        }
        module.deoptimize(screen)
        ready = true
        runCatching { installSettings(module, loader, callback) }.onFailure {
            HostSymbols.markUnavailable(HostSymbols.KEYBOARD_SETTINGS, it)
            XposedUtils.logError(module, "Native keyboard settings entries unavailable; keyboard panel remains available", it)
        }
        XposedUtils.log(module, "Independent keyboard picker ready (resolved ABI)")
    }

    /** The native Settings > Keyboard type page uses preferences rather than Compose. */
    private fun installSettings(module: XposedInterface, loader: ClassLoader, callback: Class<*>) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_SETTINGS)
        engineSwitcher = EngineSwitcher(loader, abi)
        val fragment = abi.type("db.l")
        val base = abi.type("dg.u")
        val preference = abi.type("androidx.preference.Preference")
        val single = abi.type("miuix.preference.SingleChoicePreference")
        val group = abi.type("androidx.preference.PreferenceGroup")
        val constructor = single.getConstructor(Context::class.java)
        val find = abi.namedMethods(fragment, "f").single()
        val requireContext = fragment.abiMethod(abi, "requireContext")
        val setKey = preference.abiMethod(abi, "D", String::class.java)
        val setTitle = abi.namedMethods(preference, "G").single()
        val value = single.abiField(abi, "n0").apply { isAccessible = true }
        val add = group.abiMethod(abi, "L", preference)
        val icon = preference.abiField(abi, "j").apply { isAccessible = true }
        // The loaded icon; the page tints its own rows' icons after loading them.
        val iconDrawable = preference.declaredFields.single {
            it.type == Drawable::class.java && !java.lang.reflect.Modifier.isStatic(it.modifiers)
        }.apply { isAccessible = true }
        val bind = abi.method("qh.y", "y", base, String::class.java,
            Map::class.java, String::class.java, callback)
        val invoke = callback.abiMethod(abi, "g", Any::class.java)
        module.hook(bind).intercept { chain ->
            val page = chain.getArg(0)!!
            if (!fragment.isInstance(page) || chain.getArg(1) != "keyboard_type_group") chain.proceed() else {
                val ctx = requireContext.invoke(page) as Context
                val choice = selected(ctx)
                val visible = visibility
                val category = find.invoke(page, "keyboard_type_group")
                if (visible == null || category == null) chain.proceed() else {
                    @Suppress("UNCHECKED_CAST")
                    val mapping = LinkedHashMap(chain.getArg(2) as Map<String, String>)
                    val native = find.invoke(page, "kbd_type_pinyin")
                    fun entry(choice: KeyboardChoice, label: String) {
                        if (find.invoke(page, choice.id) == null) {
                            val row = constructor.newInstance(ctx)
                            setKey.invoke(row, choice.id)
                            setTitle.invoke(row, label)
                            value.set(row, choice.id)
                            if (native != null) {
                                val resource = icon.getInt(native)
                                icon.setInt(row, resource)
                                // Without the page's tint the icon draws untinted, invisible on the card.
                                if (resource != 0) runCatching { iconDrawable.set(row, tintedIcon(ctx, resource)) }
                                    .onFailure { XposedUtils.logError(module, "Keyboard type icon unavailable", it) }
                            }
                            check(add.invoke(category, row) == true)
                        }
                        mapping[choice.id] = choice.id
                    }
                    languages.forEach { (choice, label) -> entry(choice, label) }
                    if (visible.shape) entry(KeyboardChoice.SHAPE, "虎码/五笔")
                    if (visible.keyboard18) entry(KeyboardChoice.KEYBOARD18, "18键")
                    if (visible.keyboard14) entry(KeyboardChoice.KEYBOARD14, "14键")
                    val original = chain.getArg(4)!!
                    val handler = SelectionCallback(module, ctx, original, "PINYIN") { target, id ->
                        val result = invoke.invoke(target, id)
                        // Native preference sync compares engine enums, so PINYIN -> PINYIN
                        // would otherwise leave a previous custom proxy alive.
                        refreshEngine(module, null, id)
                        result
                    }
                    val args = chain.args.toTypedArray()
                    args[2] = mapping
                    if (args[3] == "PINYIN" && choice != KeyboardChoice.PINYIN) args[3] = choice.id
                    args[4] = Proxy.newProxyInstance(loader, arrayOf(callback), handler)
                    chain.proceed(args)
                }
            }
        }
        module.deoptimize(bind)
        module.deoptimize(abi.namedMethods(fragment, "h").single())
    }

    private const val LAST_CHINESE = "last_chinese"
    private const val LAST_MODE = "last_chinese_mode"

    internal fun hasExtraLanguages() = ready && engineSwitcher != null && languages.isNotEmpty()

    internal fun languageCycle(ime: InputMethodService): LanguageCycle? {
        if (!ready || engineSwitcher == null) return null
        val packs = languages
        if (packs.isEmpty()) return null
        val current = selected(ime)
        val visible = visibility ?: return null
        val prefs = ime.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = KeyboardChoice.resolve(prefs.getString(LAST_CHINESE, null), visible.shape,
            visible.keyboard18, show14 = visible.keyboard14)
        val mode = prefs.getString(LAST_MODE, null)?.takeIf { it in LanguageCycle.chineseModes } ?: "PINYIN"
        return LanguageCycle.create(KeyboardShortcutsHook.languageMode(), current, mode, previous, packs)
    }

    internal fun switchLanguage(module: XposedInterface, ime: InputMethodService,
                                cycle: LanguageCycle, target: LanguageCycle.Option) {
        if (target == cycle.options[cycle.current] || cycle != languageCycle(ime)) return
        val request = Any()
        selectionRequest = request
        val editor = ime.currentInputEditorInfo
        fun applyChoice() {
            if (selectionRequest !== request || editor !== ime.currentInputEditorInfo ||
                (target.choice.languageTag != null && target.choice !in languages)) return
            val prefs = ime.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit {
                putString(LAST_CHINESE, cycle.options.first().choice.id)
                putString(LAST_MODE, cycle.options.first().mode)
                putString(SELECTED, target.choice.id)
            }
            refreshEngine(module, ime, target.mode)
        }
        if (target.mode == "PINYIN" && target.choice.grouped && !Keyboard18Hook.isPrepared(target.choice)) {
            Keyboard18Hook.prepare(ime, target.choice) { if (ime.isInputViewShown) applyChoice() }
        } else applyChoice()
    }

    internal fun returnToPinyin(module: XposedInterface, ime: InputMethodService): Boolean {
        if (engineSwitcher == null) return false
        val prefs = ime.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit { putString(SELECTED, KeyboardChoice.PINYIN.id) }
        refreshEngine(module, ime, "PINYIN")
        return true
    }

    internal fun refreshEngine(module: XposedInterface, expectedService: InputMethodService?, id: String) {
        fun failed(failure: Throwable) = XposedUtils.logError(module, "Unable to refresh keyboard engine", failure)
        runCatching { engineSwitcher?.switch(expectedService, id, ::failed) }.onFailure(::failed)
    }

    private class EngineSwitcher(loader: ClassLoader, abi: KeyboardAbi) {
        private val service = abi.type("com.mi.ime.MiInputMethodService")
        private val instance = service.abiField(abi, "instance").apply { isAccessible = true }
        private val engineReady = service.abiMethod(abi, "isEngineManagerReady\$app_iflytekFullRelease")
        private val engineType = abi.type("z8.g")
        // 0.2.1358 made switchEngine a suspend function; it then runs in the service scope.
        private val switch = abi.namedMethods(service, "switchEngine\$app_iflytekFullRelease").single()
        private val coroutines = if (switch.parameterCount == 2) HostCoroutines(loader) else null
        private val scope = if (coroutines != null) service.imeMethod("getServiceScope") else null

        fun switch(expectedService: InputMethodService?, id: String, failed: (Throwable) -> Unit) {
            val running = instance.get(null) ?: return
            if ((expectedService != null && running !== expectedService) || engineReady.invoke(running) != true) return
            val type = checkNotNull(engineType.enumConstants).single { (it as Enum<*>).name == id }
            if (coroutines == null) switch.invoke(running, type)
            else coroutines.start(coroutines.scopeContext(scope!!.invoke(running)!!),
                { switch.invoke(running, type, it) }) { result -> result.exceptionOrNull()?.let(failed) }
        }
    }

    /** As the host's keyboard type page does: the icon tinted with the theme's primary text color. */
    private fun tintedIcon(context: Context, resource: Int): Drawable? {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.textColorPrimary, value, true)
        val color = if (value.resourceId != 0) context.getColor(value.resourceId) else value.data
        return context.getDrawable(resource)?.mutate()?.apply { setTint(color) }
    }

    private class SelectionCallback(private val module: XposedInterface, val context: Context, val original: Any,
                                    val pinyinId: String = KeyboardChoice.PINYIN.id,
                                    val abi: KeyboardAbi = KeyboardAbi.require(context.classLoader, HostSymbols.KEYBOARD_PICKER),
                                    val invoke: (Any, String) -> Any?) : InvocationHandler {
        private val hostUnit by lazy { runCatching { HostCoroutines(context.classLoader).unit }.getOrNull() }

        override fun invoke(proxy: Any, method: java.lang.reflect.Method, args: Array<out Any?>?): Any? = when (abi.canonical(method)) {
            "equals" -> proxy === args?.get(0)
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "XatypeKeyboardSelection"
            "g" -> {
                val id = args!![0] as String
                val visible = checkNotNull(visibility)
                val choice = KeyboardChoice.resolve(id, visible.shape, visible.keyboard18, show14 = visible.keyboard14, languages = languages.keys)
                val request = Any()
                selectionRequest = request
                if (choice.grouped && !Keyboard18Hook.isPrepared(choice)) {
                    val service = context as? InputMethodService
                    val editor = service?.currentInputEditorInfo
                    Keyboard18Hook.prepare(context, choice) {
                        if (selectionRequest === request && (service == null ||
                                (service.isInputViewShown && service.currentInputEditorInfo === editor))) {
                            runCatching { select(choice, id) }.onFailure {
                                XposedUtils.logError(module, "Unable to select ${choice.id}", it)
                            }
                        }
                    }
                    hostUnit
                } else select(choice, id)
            }
            else -> method.invoke(original, *(args ?: emptyArray()))
        }

        private fun select(choice: KeyboardChoice, id: String): Any? {
            val sp = context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val before = sp.getString(SELECTED, null)
            val edit = sp.edit().putString(SELECTED, choice.id)
            if (choice.languageTag != null && KeyboardChoice.entries.none { it.id == before && it.languageTag != null }) {
                edit.putString(LAST_CHINESE, before)
                edit.putString(LAST_MODE, KeyboardShortcutsHook.languageMode().takeIf { it in LanguageCycle.chineseModes } ?: "PINYIN")
            }
            check(edit.commit())
            return try {
                // Even PINYIN -> PINYIN recreates the engine through the normal host lifecycle.
                invoke(original, if (KeyboardChoice.entries.any { it != KeyboardChoice.PINYIN && it.id == id }) pinyinId else id)
            } catch (failure: Throwable) {
                sp.edit().putString(SELECTED, before).commit()
                throw failure
            }
        }
    }
}
