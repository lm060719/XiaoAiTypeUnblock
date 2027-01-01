package io.mo.xatype.hooks

import io.mo.xatype.keyboard.BarColor
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import io.mo.xatype.config.ImeThemeCache
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.ModernKeyboardProfile
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardArtworkColors
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime
import java.util.IdentityHashMap
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

object KeyboardStyleV209Hook
{
    private lateinit var profile: ModernKeyboardProfile
    private val originalPaletteColors = IdentityHashMap<Any, Map<String, Long>>()
    private val originalAppsPanelColors = IdentityHashMap<Any, Map<String, Long>>()
    private val clipboardAdapterHooks = ConcurrentHashMap.newKeySet<Class<*>>()
    private val clipboardSwipeHooks = ConcurrentHashMap.newKeySet<Class<*>>()
    private val clipboardAppliedBackgrounds = WeakHashMap<View, AppliedClipboardBackground>()
    private val preserveDynamicGlassCleanup = ThreadLocal<Boolean>()
    private val hiddenGlassRetention = HiddenGlassRetention()
    private val compositorGlass by lazy { CompositorGlassSurface(profile.helperMaterialField) }
    private val floatingGlass by lazy {
        CompositorGlassSurface(profile.helperMaterialField, popupWindow = true)
    }
    private val clipboardGlass = WeakHashMap<View, CompositorGlassSurface>()
    private data class ClipboardPopupState(val nightMode: Int, val nativeColors: Boolean)
    private val activeClipboardPopups = WeakHashMap<PopupWindow, ClipboardPopupState>()
    private val popupMaterialListeners = WeakHashMap<View, View.OnAttachStateChangeListener>()
    private val clipboardDetachListeners = WeakHashMap<View, View.OnAttachStateChangeListener>()
    private val pendingMaterialSize = WeakHashMap<View, ViewTreeObserver.OnPreDrawListener>()
    private val hiddenServices = WeakHashMap<android.inputmethodservice.InputMethodService, Boolean>()
    // Materials painted with a custom color or image background.
    private val customBackgroundMaterials = WeakHashMap<View, Boolean>()

    @Volatile
    private var activePalette: Any? = null
    private var minimalMaterial = java.lang.ref.WeakReference<View>(null)
    private val minimalBackdrop = ColorDrawable(0xff212121.toInt())
    private val resizeBackdrop = View.OnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        minimalBackdrop.setBounds(0, 0, view.width, view.height)
    }

    private fun updateMinimalBackdrop(view: View?) {
        val previous = minimalMaterial.get()
        if (previous !== view) {
            previous?.removeOnLayoutChangeListener(resizeBackdrop)
            previous?.overlay?.remove(minimalBackdrop)
            minimalMaterial = java.lang.ref.WeakReference(view)
        }
        if (view == null) return
        view.removeOnLayoutChangeListener(resizeBackdrop)
        if (KeyboardPositionsHook.minimalDark) {
            view.addOnLayoutChangeListener(resizeBackdrop)
            minimalBackdrop.setBounds(0, 0, view.width, view.height)
            view.overlay.add(minimalBackdrop)
        } else view.overlay.remove(minimalBackdrop)
    }

    /** The palette's text color and its optional replacement on the collapsed candidate bar. */
    private class SurfaceText(val keyText: Long, val surfaceText: Long)
    private class SurfaceTextScope(val colors: List<SurfaceText>, val firstCandidateColor: Long?, val nativeKeyText: Long?)

    // Guarded by originalPaletteColors, like the palette patches they describe.
    private val surfaceTexts = IdentityHashMap<Any, SurfaceText>()
    private val surfaceTextScope = ThreadLocal<SurfaceTextScope?>()

    @Volatile
    private var cachedBitmap: Bitmap? = null

    @Volatile
    private var cachedImageVersion: Long = -1L

    fun install(module: XposedModule, classLoader: ClassLoader)
    {
        profile = TargetCompatibility.modernKeyboardProfile(classLoader) ?: return
        val serviceClass = XposedUtils.findClass("com.mi.ime.MiInputMethodService", classLoader)

        if (serviceClass == null)
        {
            XposedUtils.logError(module, "KeyboardStyleV209Hook: MiInputMethodService not found", null)
            return
        }

        SystemBottomBar.installModern(module)
        HookLifetime.onMainCleanup {
            hiddenGlassRetention.release()
            removeKeyboardGlass()
            clipboardGlass.values.toList().forEach { it.remove() }
            clipboardGlass.clear()
            clipboardDetachListeners.toList().forEach { (view, listener) ->
                view.removeOnAttachStateChangeListener(listener)
            }
            clipboardDetachListeners.clear()
            popupMaterialListeners.toList().forEach { (view, listener) -> listener.onViewDetachedFromWindow(view) }
            pendingMaterialSize.forEach { (view, listener) ->
                view.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
            }
            pendingMaterialSize.clear()
            hiddenServices.clear()
            KeyboardPaletteState.onMinimalChanged = null
            updateMinimalBackdrop(null)
            clipboardAppliedBackgrounds.keys.toList().forEach(::clearClipboardBackground)
        }
        installLifecycleHooks(module, serviceClass)
        AppearanceConfigurationHook.install(module, serviceClass,
            onConfigurationApplied = { service -> refreshClipboardPopups(module, service) },
            onConfigurationChanging = { hiddenGlassRetention.release() }
        ) { service, root ->
            applyStyle(module, service, root)
        }
        installWindowTransitionHooks(module)
        installHyperMaterialHooks(module, classLoader)
        installPaletteHook(module, classLoader)
        KeyPopupColorHook.install(module, classLoader, profile.paletteClassName)
        try
        {
            installSurfaceTextHooks(module, classLoader)
        }
        catch (t: Throwable)
        {
            HostSymbols.markUnavailable(HostSymbols.KEYBOARD_SURFACE_TEXT, t)
            XposedUtils.logError(module, "KeyboardStyleV209Hook: candidate text colors unavailable for this host ABI", t)
        }
        PanelExpansionAnimationHook.install(module)
        installClipboardPopupHook(module)

        XposedUtils.log(module, "KeyboardStyleV209Hook: modern appearance hooks installed (helper ${profile.helperClassName})")
    }

    // Compose, the native material outline and the shadow shader each read this
    // dimension independently. Clipping the material alone leaves the stock arc.
    @Volatile private var dockedRadiusId = 0

    @android.annotation.SuppressLint("DiscouragedApi")
    private fun resolveDockedRadius(service: android.inputmethodservice.InputMethodService) {
        if (dockedRadiusId == 0) {
            dockedRadiusId = service.resources.getIdentifier(
                "keyboard_container_corner_radius", "dimen", service.packageName
            )
        }
    }

    private fun installLifecycleHooks(module: XposedModule, serviceClass: Class<*>)
    {
        val dimension = Resources::class.java.getMethod("getDimension", Int::class.javaPrimitiveType)
        module.hook(dimension).intercept { chain ->
            val id = dockedRadiusId
            if (id != 0 && chain.getArg(0) == id && ConfigManager.isOfficialAppearance()) {
                KeyboardSurfaceOutline.radius(chain.thisObject as Resources)
            } else {
                chain.proceed()
            }
        }

        XposedUtils.findMethodExact(serviceClass, "onCreateInputView")?.let { method ->
            module.hook(method).intercept { chain ->
                hiddenGlassRetention.release()
                val service = chain.thisObject as? android.inputmethodservice.InputMethodService
                service?.let(::resolveDockedRadius)
                service?.let(ConfigManager::syncFromProvider)

                val result = chain.proceed() as? View

                if (service != null && result != null && ConfigManager.isAppearanceEnabled())
                {
                    applyStyle(module, service, result)
                }

                result
            }
        }

        XposedUtils.findMethodExact(
            serviceClass,
            "onStartInputView",
            EditorInfo::class.java,
            Boolean::class.javaPrimitiveType ?: java.lang.Boolean.TYPE
        )?.let { method ->
            module.hook(method).intercept { chain ->
                hiddenGlassRetention.release()
                val service = chain.thisObject as? android.inputmethodservice.InputMethodService
                if (service != null) hiddenServices.remove(service)
                service?.let(::resolveDockedRadius)
                service?.let(ConfigManager::syncFromProvider)
                if (service != null) KeyboardPaletteState.sync()
                val result = chain.proceed()

                if (service != null && ConfigManager.isAppearanceEnabled())
                {
                    val root = XposedUtils.getObjectField(service, "currentImeRootView") as? View
                    if (root != null)
                    {
                        applyStyle(module, service, root)
                    }
                }

                result
            }
        }

        XposedUtils.findMethodExact(serviceClass, "onWindowShown")?.let { method ->
            module.hook(method).intercept { chain ->
                hiddenGlassRetention.release()
                val service = chain.thisObject as? android.inputmethodservice.InputMethodService
                if (service != null) hiddenServices.remove(service)
                service?.let(ConfigManager::syncFromProvider)
                if (service != null) KeyboardPaletteState.sync()
                val result = chain.proceed()

                if (service != null && ConfigManager.isAppearanceEnabled())
                {
                    val root = XposedUtils.getObjectField(service, "currentImeRootView") as? View
                    if (root != null)
                    {
                        applyStyle(module, service, root)
                    }
                }

                result
            }
        }

        XposedUtils.findMethodExact(serviceClass, "onWindowHidden")?.let { method ->
            module.hook(method).intercept { chain ->
                val service = chain.thisObject as? android.inputmethodservice.InputMethodService
                if (service != null) hiddenServices[service] = true
                cancelPendingMaterialSizes()
                service?.let(ConfigManager::syncFromProvider)

                val helper = service?.let { XposedUtils.getObjectField(it, "hyperMaterialHelper") }
                val material = helper?.let {
                    XposedUtils.getObjectField(it, profile.helperMaterialField) as? View
                }
                val popupMaterial = service != null && material != null && isPopupMaterial(service, material)
                val usesCompositor = usesKeyboardCompositorGlass()

                // 0.2.1363 posts f()/p()/q(false) 48 ms after onWindowHidden.
                // The ThreadLocal below expires before that callback runs. Retain
                // only the attached, compositor-owned main material across calls.
                hiddenGlassRetention.release()
                var retained = false
                if (service != null && usesCompositor && helper != null && material != null &&
                    material.isAttachedToWindow && compositorGlass.owns(material) && !popupMaterial) {
                    hiddenGlassRetention.retain(helper, material)
                    retained = true
                    XposedUtils.logDebug(module) { "[AppearanceDiag] retaining docked glass after hide" }
                }
                if (popupMaterial) {
                    floatingGlass.remove()
                }

                val preserve = GlassTransitionPolicy.preserveOnHide(
                    styleEnabled = ConfigManager.isStyleEnabled(),
                    backgroundType = ConfigManager.getBgType(),
                    hasArtwork = KeyboardThemeRuntime.artwork() != null,
                    popupMaterial = popupMaterial,
                    usesCompositor = usesCompositor,
                    compositorRetained = retained
                )

                if (preserve)
                {
                    preserveDynamicGlassCleanup.set(true)
                }

                try
                {
                    chain.proceed()
                }
                finally
                {
                    if (preserve)
                    {
                        preserveDynamicGlassCleanup.remove()
                    }
                }
            }
        }

        // Release before the host's own onDestroy, which may detach the helper
        // before reaching InputMethodService.onDestroy.
        XposedUtils.findMethodExact(serviceClass, "onDestroy")?.let { method ->
            module.hook(method).intercept { chain ->
                (chain.thisObject as? android.inputmethodservice.InputMethodService)?.let(hiddenServices::remove)
                cancelPendingMaterialSizes()
                hiddenGlassRetention.release()
                chain.proceed()
            }
        }
    }

    private fun preserveHiddenGlass(helper: Any): Boolean {
        if (preserveDynamicGlassCleanup.get() == true) return true
        val material = XposedUtils.getObjectField(helper, profile.helperMaterialField) as? View
        return hiddenGlassRetention.shouldPreserve(helper, material, usesKeyboardCompositorGlass(),
            material?.isAttachedToWindow == true, compositorGlass.owns(material))
    }

    private fun installHyperMaterialHooks(module: XposedModule, classLoader: ClassLoader)
    {
        val helperClass = XposedUtils.findClass(profile.helperClassName, classLoader) ?: return XposedUtils.logWarn(module, "KeyboardStyleV209Hook: ${profile.helperClassName} not found; hyper material hooks skipped")

        listOf(profile.helperDetachMethod, profile.materialCleanupMethod).forEach { methodName ->
            helperClass.declaredMethods.firstOrNull {
                it.name == methodName &&
                    it.parameterTypes.isEmpty()
            }?.let { method ->
                method.isAccessible = true

                module.hook(method).intercept { chain ->
                    if (preserveHiddenGlass(chain.thisObject))
                    {
                        XposedUtils.logDebug(module) { "[AppearanceDiag] retained glass: skipped ${method.name}" }
                        null
                    }
                    else
                    {
                        if (methodName == profile.helperDetachMethod) removeKeyboardGlass()
                        chain.proceed()
                    }
                }
                XposedUtils.log(module, "KeyboardStyleV209Hook: Hooked ${profile.helperClassName}.$methodName material teardown")
            }
        }

        // Clipboard and floating materials use separate surfaces; they must
        // never take ownership of the main IME window's retained blur layer.
        XposedUtils.findMethodExact(helperClass, profile.helperApplyMethod, View::class.java)?.let { method ->
            module.hook(method).intercept { chain ->
                val popupMaterial = chain.getArg(0) as? View
                val popupSurface = clipboardGlass[popupMaterial]
                val popupService = XposedUtils.getObjectField(chain.thisObject, profile.helperServiceField) as?
                    android.inputmethodservice.InputMethodService
                if (popupMaterial != null && popupSurface != null && popupService != null &&
                    usesCompositorGlass() && popupSurface.ensure(module, popupService, popupMaterial)) {
                    clearPopupNativeMaterial(module, popupService, popupMaterial)
                    return@intercept true
                }
                val result = chain.proceed()
                val helper = chain.thisObject
                val material = chain.getArg(0) as? View
                if (material != null && XposedUtils.getObjectField(helper, profile.helperMaterialField) === material) {
                    val service = XposedUtils.getObjectField(helper, profile.helperServiceField) as?
                        android.inputmethodservice.InputMethodService
                    if (service != null && ConfigManager.isOfficialAppearance()) {
                        OfficialAppearance.apply(material, isPopupMaterial(service, material))
                    }
                    if (service != null) useCompositorGlass(module, service, helper, material)
                    updateMinimalBackdrop(material)
                    if (ConfigManager.isStyleEnabled() && ConfigManager.getBgType() == 0) {
                        if (service != null) applyGlassOverlay(service, material)
                    }
                }
                result
            }
        }

        // Without advanced visual release 6, b(View) posts setBackgroundColor(0)
        // 20ms later, wiping a custom color or image applied to the material.
        XposedUtils.findMethodExact(
            View::class.java,
            "setBackgroundColor",
            Int::class.javaPrimitiveType ?: Integer.TYPE
        )?.let { method ->
            module.hook(method).intercept { chain ->
                val view = chain.thisObject as? View
                if (chain.getArg(0) == Color.TRANSPARENT && view != null && ownsCustomBackground(view)) {
                    null
                } else {
                    chain.proceed()
                }
            }
        }

        // k() and the shadow view's layout listener can recreate the shader
        // after b(View) returns. Suppress that overlay while compositor blur owns it.
        XposedUtils.findClass(profile.rendererClassName, classLoader)?.let { rendererClass ->
            XposedUtils.findMethodExact(rendererClass, profile.rendererUpdateMethod)?.let { method ->
                module.hook(method).intercept { chain ->
                    val renderer = chain.thisObject
                    val service = XposedUtils.getObjectField(renderer, profile.rendererServiceField) as?
                        android.inputmethodservice.InputMethodService
                    val helper = service?.let { XposedUtils.getObjectField(it, "hyperMaterialHelper") }
                    val material = helper?.let { XposedUtils.getObjectField(it, profile.helperMaterialField) as? View }
                    if (Build.VERSION.SDK_INT >= 31 && usesKeyboardCompositorGlass() && ownsKeyboardGlass(material)) {
                        (XposedUtils.getObjectField(renderer, profile.rendererViewField) as? View)?.setRenderEffect(null)
                        XposedUtils.setObjectField(renderer, profile.rendererEffectField, null)
                        null
                    } else {
                        val result = chain.proceed()
                        if (service != null && material != null && ConfigManager.isAppearanceEnabled() &&
                            !isPopupMaterial(service, material)) {
                            val edge = XposedUtils.getObjectField(renderer, profile.rendererViewField) as? View
                            if (edge != null && edge.parent === material.parent) {
                                OfficialAppearance.clipDockedEdge(edge, material)
                            }
                        }
                        result
                    }
                }
            }
        }

        helperClass.declaredMethods.firstOrNull {
            it.name == profile.materialVisibilityMethod &&
                it.parameterTypes.contentEquals(
                    arrayOf(
                        Boolean::class.javaPrimitiveType
                            ?: java.lang.Boolean.TYPE
                    )
                )
        }?.let { method ->
            method.isAccessible = true

            module.hook(method).intercept { chain ->
                val hideRequested = chain.getArg(0) == false

                if (
                    hideRequested && preserveHiddenGlass(chain.thisObject)
                )
                {
                    null
                }
                else
                {
                    chain.proceed()
                }
            }
        }

        helperClass.declaredMethods.firstOrNull {
            it.name == profile.materialSupportMethod &&
                it.parameterTypes.isEmpty() &&
                it.returnType == Boolean::class.javaPrimitiveType
        }?.let { method ->
            method.isAccessible = true

            module.hook(method).intercept { chain ->
                if (ConfigManager.isStyleEnabled())
                {
                    true
                }
                else
                {
                    chain.proceed()
                }
            }

            XposedUtils.log(module, "KeyboardStyleV209Hook: Hooked ${profile.helperClassName}.${profile.materialSupportMethod} material support")
        }

        helperClass.declaredMethods.firstOrNull {
            it.name == profile.materialUpdateMethod && it.parameterTypes.isEmpty()
        }?.let { method ->
            method.isAccessible = true

            module.hook(method).intercept { chain ->
                val result = chain.proceed()

                if (ConfigManager.isStyleEnabled())
                {
                    forceMaterialStateEnabled(chain.thisObject)
                }

                result
            }
        }

        helperClass.declaredMethods
            .filter {
                (it.name == profile.helperAttachMethod && it.parameterTypes.size == 3) ||
                    (it.name == profile.materialRefreshMethod && it.parameterTypes.isEmpty())
            }
            .forEach { method ->
                method.isAccessible = true

                module.hook(method).intercept { chain ->
                    if (method.name == profile.helperAttachMethod) hiddenGlassRetention.release()
                    val result = chain.proceed()
                    val helper = chain.thisObject
                    val service = XposedUtils.getObjectField(helper, profile.helperServiceField) as?
                        android.inputmethodservice.InputMethodService
                    val material = XposedUtils.getObjectField(helper, profile.helperMaterialField) as? View

                    if (ConfigManager.isAppearanceEnabled() && service != null && material != null)
                    {
                        applyMaterialStyle(module, service, helper, material)
                        material.post {
                            applyMaterialStyle(module, service, helper, material)
                        }
                    }

                    result
                }
            }
    }

    private fun installPaletteHook(module: XposedModule, classLoader: ClassLoader)
    {
        val paletteFactory = XposedUtils.findClass(profile.paletteFactoryClassName, classLoader) ?: return XposedUtils.logWarn(module, "KeyboardStyleV209Hook: ${profile.paletteFactoryClassName} not found; palette hook skipped")
        val method = paletteFactory.declaredMethods.firstOrNull {
            it.name == profile.paletteFactoryMethod &&
                it.parameterTypes.size == 1 &&
                it.returnType.name == profile.paletteClassName
        } ?: return XposedUtils.logWarn(module, "KeyboardStyleV209Hook: palette factory method not found; palette hook skipped")

        method.isAccessible = true
        val symbols = runCatching { SymbolPanelHook.install(module, classLoader, profile, method.returnType) }
            .onFailure { XposedUtils.logWarn(module, "Symbol panel unavailable: $it") }.getOrNull()

        KeyboardPaletteState.install(module, classLoader, modern = true)
        KeyboardPaletteState.onMinimalChanged = { updateMinimalBackdrop(minimalMaterial.get()) }
        val lightPalette by lazy { staticNativePalette(classLoader, false) }
        val darkPalette by lazy { staticNativePalette(classLoader, true) }
        module.hook(method).intercept { chain ->
            KeyboardPaletteState.observe()
            val native = chain.proceed()
            KeyboardPaletteState.observeMinimal()
            val minimal = KeyboardPositionsHook.minimalDark
            val palette = (if (minimal) true else ConfigManager.appDarkOverride())?.let { dark ->
                (if (dark) darkPalette else lightPalette)?.takeIf { method.returnType.isInstance(it) }
            } ?: native

            if (palette != null)
            {
                synchronized(originalPaletteColors)
                {
                    rememberPalette(palette)
                    restorePalette(palette)
                    surfaceTexts.remove(palette)

                    if (minimal) {
                        for (name in listOf("keyboardBackground", "keyboardBackgroundTop", "toolbarBackground"))
                            writeLongField(palette, profile.palette(name), composeColor(Color.TRANSPARENT))
                    } else if (ConfigManager.isStyleEnabled())
                    {
                        patchPalette(palette)
                    }

                    activePalette = palette
                    symbols?.palette(chain.getArg(0), palette)?.let { return@intercept it }
                }
            }

            palette
        }

        XposedUtils.log(module, "KeyboardStyleV209Hook: Hooked ${profile.paletteFactoryClassName}.${profile.paletteFactoryMethod} Compose palette")
    }

    /**
     * The palette has a single keyTextColor for keycap labels and for the text in
     * the candidate bar: candidates, the composing pinyin, the quick-insert
     * (clipboard) strip and its chips. Inside those composables, swap that color
     * for the background's text color as it reaches the Text composables.
     */
    private fun installSurfaceTextHooks(module: XposedModule, classLoader: ClassLoader)
    {
        val abi = KeyboardAbi.require(classLoader, HostSymbols.KEYBOARD_SURFACE_TEXT)
        val candidateBar = abi.type("z9.u7")
        val candidateItem = abi.namedMethods(candidateBar, "n").single {
            it.parameterTypes.getOrNull(1) == Int::class.javaPrimitiveType &&
                abi.type("ma.k") in it.parameterTypes
        }
        // The expanded candidate page and its pinyin column draw on keycap-colored
        // cards, so they keep keyTextColor.
        val scopes = listOf(
            candidateItem,
            abi.namedMethods(if (abi.hasType("surface.Display")) "surface.Display" else "z9.u7", "S").single(),
            abi.namedMethods(candidateBar, "i0").single(),
            abi.namedMethods(if (abi.hasType("surface.Action")) "surface.Action" else "z9.u7", "t0").single(),
            abi.namedMethods(abi.type("z9.q1"), "b").single { it.parameterTypes[0] == String::class.java },
            abi.namedMethods(if (abi.hasType("qh.c")) "qh.c" else "z9.u7", "h").single()
        )
        val textType = abi.type("p0.n")
        val long = Long::class.javaPrimitiveType
        // Text(String) and Text(AnnotatedString): color is parameter 2 in both. The first
        // $changed int follows the Composer, the last non-int parameter (0.2.1358 added three
        // parameters to the AnnotatedString overload).
        fun changedIndex(method: java.lang.reflect.Method) =
            method.parameterTypes.indexOfLast { it != Int::class.javaPrimitiveType } + 1
        val texts = listOf(
            abi.namedMethods(textType, "a").single {
                it.parameterCount == 19 && it.parameterTypes[0] == String::class.java && it.parameterTypes[2] == long
            },
            abi.namedMethods(textType, "b").single {
                it.parameterCount >= 14 && it.parameterTypes[0] != String::class.java && it.parameterTypes[2] == long
            }
        ).map { it to changedIndex(it) }

        scopes.forEach { method ->
            module.hook(method).intercept { chain ->
                val firstCandidateColor = if (method == candidateItem && chain.getArg(1) == 0 &&
                    ConfigManager.isStyleEnabled()) {
                    val custom = parseOptionalColor(ConfigManager.getCandidateTextColor())
                    (KeyboardThemeRuntime.styles().barColors[BarColor.FIRST] ?: custom?.let {
                        if (KeyboardThemeRuntime.artwork() == null) it else KeyboardThemeRuntime.colors().surfaceInk(it)
                    })
                        ?.let(::composeColor)
                } else null
                val scope = synchronized(originalPaletteColors) {
                    val nativeKeyText = firstCandidateColor?.let {
                        activePalette?.let { palette -> readLongField(palette, profile.palette("keyTextColor")) }
                    }
                    SurfaceTextScope(surfaceTexts.values.toList(), firstCandidateColor, nativeKeyText)
                }
                val previous = surfaceTextScope.get()
                if (previous == null && scope.colors.isEmpty() && scope.firstCandidateColor == null) {
                    return@intercept chain.proceed()
                }
                surfaceTextScope.set(scope)
                try
                {
                    chain.proceed()
                }
                finally
                {
                    if (previous == null) surfaceTextScope.remove() else surfaceTextScope.set(previous)
                }
            }
            module.deoptimize(method)
        }
        texts.forEach { (method, changedIndex) ->
            module.hook(method).intercept { chain ->
                val scope = surfaceTextScope.get() ?: return@intercept chain.proceed()
                val color = chain.getArg(2) as Long
                val standard = scope.colors.firstOrNull { it.keyText == color }
                val highlight = scope.firstCandidateColor?.takeIf { color == scope.nativeKeyText || standard != null }
                val replacement = highlight ?: standard?.surfaceText ?: return@intercept chain.proceed()
                if (replacement == color) return@intercept chain.proceed()
                val args = chain.args.toTypedArray()
                args[2] = replacement
                args[changedIndex] = (args[changedIndex] as Int) and 0x380.inv() // Re-compare the color.
                chain.proceed(args)
            }
            module.deoptimize(method)
        }

        XposedUtils.log(module, "KeyboardStyleV209Hook: Hooked candidate bar text colors")
    }

    private fun rememberPalette(palette: Any)
    {
        if (!originalPaletteColors.containsKey(palette))
        {
            originalPaletteColors[palette] = snapshotLongFields(palette)
        }

        val appsPanel = XposedUtils.getObjectField(palette, profile.palette("appsPanel"))

        if (appsPanel != null && !originalAppsPanelColors.containsKey(appsPanel))
        {
            originalAppsPanelColors[appsPanel] = snapshotLongFields(appsPanel)
        }
    }

    internal fun originalKeycapColor(palette: Any, field: String): Long? =
        synchronized(originalPaletteColors) { originalPaletteColors[palette]?.get(field) }

    private fun restorePalette(palette: Any)
    {
        originalPaletteColors[palette]?.forEach { (name, value) ->
            writeLongField(palette, name, value)
        }

        val appsPanel = XposedUtils.getObjectField(palette, profile.palette("appsPanel"))
        if (appsPanel != null)
        {
            originalAppsPanelColors[appsPanel]?.forEach { (name, value) ->
                writeLongField(appsPanel, name, value)
            }
        }
    }

    private fun patchPalette(palette: Any)
    {
        val backgroundType = ConfigManager.getBgType()
        val transparent = composeColor(Color.TRANSPARENT)
        val artworkColors = KeyboardThemeRuntime.artwork()?.let { KeyboardThemeRuntime.colors() }
        // Read before anything below overwrites them; restorePalette() just reset these.
        val nativeLetter = argbColor(readLongField(palette, profile.palette("keyBackgroundDefault")))
        val nativeSpecial = argbColor(readLongField(palette, profile.palette("keyBackgroundSpecial")))

        // The v209 palette exposes separate keyboard, top and toolbar surfaces.
        // Custom backgrounds are drawn by the retained HyperMaterial view, so
        // these Compose surfaces must stay transparent instead of painting over it.
        listOf("keyboardBackground", "keyboardBackgroundTop", "toolbarBackground").forEach { label ->
            writeLongField(palette, profile.palette(label), transparent)
        }

        val appsPanel = XposedUtils.getObjectField(palette, profile.palette("appsPanel"))
        if (appsPanel != null)
        {
            writeLongField(appsPanel, profile.appsPanel("background"), transparent)
        }

        val solidBackground =
            if (backgroundType == 1)
            {
                parseOptionalColor(ConfigManager.getBgColor())
            }
            else
            {
                null
            }

        val surfaceDark =
            solidBackground?.let(::isDarkColor)
                ?: readBooleanField(palette, profile.palette("isDark"))
                ?: false

        val letterColor = parseOptionalColor(
            ConfigManager.getLetterKeycapColor(),
            ConfigManager.getLetterKeycapOpacity()
        )

        if (letterColor != null)
        {
            writeLongField(palette, profile.palette("keyBackgroundDefault"), composeColor(letterColor))
            writeLongField(
                palette,
                profile.palette("keyBackgroundPressed"),
                composeColor(
                    resolvePressedColor(
                        letterColor,
                        isDarkColor(letterColor)
                    )
                )
            )
        }

        val functionColor = parseOptionalColor(
            ConfigManager.getFunctionKeycapColor(),
            ConfigManager.getFunctionKeycapOpacity()
        )

        if (functionColor != null)
        {
            val value = composeColor(functionColor)
            listOf(
                "keyBackgroundSpecial",
                "keyBackgroundEnter",
                "keyBackgroundEnterGradientEnd"
            ).forEach { label ->
                writeLongField(palette, profile.palette(label), value)
            }
        }

        val customText = parseOptionalColor(ConfigManager.getTextColor())

        val shouldAdaptKeyText =
            backgroundType == 1 ||
                customText != null ||
                letterColor != null ||
                functionColor != null

        if (shouldAdaptKeyText)
        {
            // Toolbar icons sit on the keyboard background; key labels sit on keycaps.
            // Native keycaps are translucent, so judge each surface as composited.
            val backdrop = solidBackground?.let { opaqueOver(it, Color.BLACK) }
                ?: if (surfaceDark) Color.BLACK else Color.WHITE
            val letterSurface = opaqueOver(letterColor ?: nativeLetter ?: backdrop, backdrop)
            val keySurfaceDark = isDarkColor(letterSurface)

            // Function and letter labels share keyTextColor. Keep native function
            // keycaps on the letter keycap's side of light/dark, the way native
            // gray specials sit next to white letters.
            if (functionColor == null && nativeSpecial != null &&
                isDarkColor(opaqueOver(nativeSpecial, backdrop)) != keySurfaceDark)
            {
                writeLongField(
                    palette,
                    profile.palette("keyBackgroundSpecial"),
                    composeColor(opaqueOver(nativeSpecial, letterSurface))
                )
            }

            fun primaryOn(dark: Boolean) = KeyboardContrast.textOn(dark, customText)

            val secondary =
                customText?.let {
                    withAlpha(
                        it,
                        (Color.alpha(it) * 0.82f).toInt()
                    )
                } ?: if (keySurfaceDark)
                {
                    Color.argb(217, 255, 255, 255)
                }
                else
                {
                    Color.argb(178, 0, 0, 0)
                }

            val keyText = primaryOn(keySurfaceDark)
            writeLongField(palette, profile.palette("keyTextColor"), composeColor(keyText))

            // Enter keeps its native label unless its keycap or the text color is custom.
            if (customText != null || functionColor != null)
            {
                val enterDark = functionColor?.let { isDarkColor(opaqueOver(it, backdrop)) } ?: keySurfaceDark
                writeLongField(palette, profile.palette("keyTextColorEnter"), composeColor(primaryOn(enterDark)))
            }

            val surfaceTextColor = primaryOn(isDarkColor(backdrop))
            val surfaceText = composeColor(surfaceTextColor)

            // Candidate bar text draws keyTextColor on the background; installSurfaceTextHooks()
            // swaps it there. The candidate chips follow the background too.
            if (surfaceTextColor != keyText)
            {
                surfaceTexts[palette] = SurfaceText(composeColor(keyText), surfaceText)
            }
            listOf("candidateSelectedBackground", "candidatePressedBackground").forEach { label ->
                argbColor(readLongField(palette, profile.palette(label)))
                    ?.let { KeyboardContrast.chipOn(it, backdrop) }
                    ?.let { writeLongField(palette, profile.palette(label), composeColor(it)) }
            }
            listOf(
                "modeSelectorTitleColor",
                "navBackIconColor",
                "toolbarIconColor",
                "toolbarIconColorCollapse",
                "bottomBarIconColor",
                "candidateExpandIconColor",
                "modeSelectorUnselectedIconColor",
                "modeSelectorUnselectedTextColor"
            ).forEach { label ->
                writeLongField(palette, profile.palette(label), surfaceText)
            }

            val secondaryCompose = composeColor(secondary)
            listOf(
                "keyTextColorSecondary",
                "keyHintColor",
                "symbolLockIndicatorInactive"
            ).forEach { label ->
                writeLongField(
                    palette,
                    profile.palette(label),
                    secondaryCompose
                )
            }
        }

        val menuCardColor = parseOptionalColor(
            ConfigManager.getMenuCardColor(),
            ConfigManager.getMenuCardOpacity()
        )

        if (appsPanel != null)
        {
            val menuSurfaceDark =
                menuCardColor
                    ?.let(::isDarkColor)
                    ?: surfaceDark

            val menuPrimary =
                customText
                    ?: if (menuSurfaceDark)
                    {
                        Color.argb(242, 255, 255, 255)
                    }
                    else
                    {
                        Color.argb(230, 0, 0, 0)
                    }

            val menuSecondary =
                customText?.let {
                    withAlpha(
                        it,
                        (Color.alpha(it) * 0.82f).toInt()
                    )
                } ?: if (menuSurfaceDark)
                {
                    Color.argb(217, 255, 255, 255)
                }
                else
                {
                    Color.argb(178, 0, 0, 0)
                }

            if (
                backgroundType == 1 ||
                customText != null ||
                menuCardColor != null
            )
            {
                val primaryCompose = composeColor(menuPrimary)
                val secondaryCompose = composeColor(menuSecondary)

                listOf(
                    "cardIconColor",
                    "cardTextColor",
                    "backArrowColor",
                    "tooltipTextColor"
                ).forEach { label ->
                    profile.appsPanelOrNull(label)?.let { field ->
                        writeLongField(appsPanel, field, primaryCompose)
                    }
                }

                writeLongField(
                    appsPanel,
                    profile.appsPanel("toggleActiveColor"),
                    secondaryCompose
                )
            }

            val resolvedCard =
                menuCardColor
                    ?: if (backgroundType == 1)
                    {
                        if (surfaceDark)
                        {
                            Color.argb(46, 255, 255, 255)
                        }
                        else
                        {
                            Color.argb(105, 255, 255, 255)
                        }
                    }
                    else
                    {
                        null
                    }

            if (resolvedCard != null)
            {
                val value = composeColor(resolvedCard)
                writeLongField(appsPanel, profile.appsPanel("cardBackground"), value)
                profile.appsPanelOrNull("tooltipBackground")?.let { writeLongField(appsPanel, it, value) }
            }
        }
        if (artworkColors != null) patchArtworkPalette(palette, artworkColors, customText)
        val theme = KeyboardThemeRuntime.styles()
        val bar = theme.barColors
        if (bar.isEmpty()) return
        fun applyColor(key: BarColor, vararg names: String) {
            val color = bar[key]?.let(::composeColor) ?: return
            for (name in names) writeLongField(palette, profile.palette(name), color)
        }
        // A rectangular Compose fill would cover the rounded material layer.
        if (!theme.toolbar.enabled) {
            applyColor(BarColor.BAR, "toolbarBackground")
            applyColor(BarColor.TOP, "keyboardBackgroundTop")
        }
        applyColor(BarColor.ICON, "toolbarIconColor", "toolbarIconColorCollapse", "candidateExpandIconColor")
        applyColor(BarColor.SELECTED, "candidateSelectedBackground")
        applyColor(BarColor.PRESSED, "candidatePressedBackground")
        bar[BarColor.WORD]?.let { color ->
            readLongField(palette, profile.palette("keyTextColor"))?.let { original ->
                surfaceTexts[palette] = SurfaceText(original, composeColor(color))
            }
        }
    }

    private fun patchArtworkPalette(palette: Any, colors: KeyboardArtworkColors, customText: Int?) {
        val text = composeColor(colors.surfaceInk(customText))
        val keyText = readLongField(palette, profile.palette("keyTextColor"))
        if (keyText != null) surfaceTexts[palette] = SurfaceText(keyText, text)
        for (name in listOf("toolbarIconColor", "toolbarIconColorCollapse", "bottomBarIconColor",
            "navBackIconColor", "candidateExpandIconColor", "modeSelectorTitleColor", "modeSelectorUnselectedIconColor",
            "modeSelectorUnselectedTextColor")) {
            writeLongField(palette, profile.palette(name), text)
        }
        for (name in listOf("candidateSelectedBackground", "candidatePressedBackground")) {
            writeLongField(palette, profile.palette(name), composeColor(colors.candidateChip))
        }
        val keyInk = if (keyText == null) colors.ink else (argbColor(keyText) ?: colors.ink) or 0xff000000.toInt()
        for (name in listOf("keyHintColor", "keyTextColorSecondary")) {
            writeLongField(palette, profile.palette(name), composeColor(keyInk))
        }
    }

    private fun installClipboardPopupHook(module: XposedModule)
    {
        PopupWindow::class.java.declaredMethods
            .filter {
                it.name == "showAtLocation" &&
                    it.parameterTypes.size == 4
            }
            .forEach { method ->
                method.isAccessible = true

                module.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val popup = chain.thisObject as? PopupWindow

                    if (popup?.javaClass?.name == CLIPBOARD_POPUP_CLASS)
                    {
                        applyClipboardPopupStyle(module, popup)
                    }

                    result
                }
            }

        XposedUtils.log(
            module,
            "KeyboardStyleV209Hook: Hooked clipboard popup styling"
        )
    }

    private fun applyClipboardPopupStyle(
        module: XposedModule,
        popup: PopupWindow
    )
    {
        val service = XposedUtils.getObjectField(
            popup,
            "mInputMethodService"
        ) as? android.inputmethodservice.InputMethodService ?: return

        ConfigManager.syncFromProvider(service)
        if (ConfigManager.isOfficialAppearance()) {
            val root = popup.contentView ?: return
            OfficialAppearance.apply(findViewByResourceName(root, "inside_view") ?: root,
                roundBottom = popup.width > 0)
            return
        }
        if (!ConfigManager.isStyleEnabled()) return

        val root = popup.contentView ?: return
        val inside = findViewByResourceName(root, "inside_view") ?: root
        activeClipboardPopups[popup] = ClipboardPopupState(
            service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK,
            usesNativeClipboardColors()
        )
        // Native docked mode uses MATCH_PARENT; floating modes specify a
        // finite width. Window size is reliable even in a narrow split screen.
        val roundBottom = popup.width > 0
        val surface = clipboardGlass.getOrPut(inside) {
            CompositorGlassSurface(null, popupWindow = true,
                roundBottom = roundBottom).also { retained ->
                val listener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view: View) = Unit
                    override fun onViewDetachedFromWindow(view: View) {
                        retained.remove()
                        clipboardGlass.remove(view)
                        clipboardDetachListeners.remove(view)
                        activeClipboardPopups.remove(popup)
                        view.removeOnAttachStateChangeListener(this)
                    }
                }
                clipboardDetachListeners[inside] = listener
                inside.addOnAttachStateChangeListener(listener)
            }
        }
        surface.setRoundBottomCorners(roundBottom)

        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        root.background = null
        findViewByResourceName(root, "outside_view")?.background = null

        popup.javaClass.classLoader?.let { loader ->
            installClipboardAdapterHooks(module, loader)
        }

        inside.post {
            if (HookLifetime.retired || !ConfigManager.isStyleEnabled() || !popup.isShowing || !inside.isAttachedToWindow) {
                surface.remove()
                return@post
            }
            try
            {
                when (ConfigManager.getBgType())
                {
                    0 ->
                    {
                        val helper = XposedUtils.getObjectField(
                            service,
                            "hyperMaterialHelper"
                        )

                        if (helper != null)
                        {
                            updateCachedGlassTokens(
                                helper,
                                ConfigManager.getBlurRadius()
                            )

                            inside.background = ColorDrawable(
                                nativeBackgroundColor(
                                    service,
                                    ConfigManager.getOpacity()
                                )
                            )

                            if (usesCompositorGlass() && surface.ensure(module, service, inside)) {
                                clearPopupNativeMaterial(module, service, inside)
                            } else {
                                surface.remove()
                                invokeHelper(helper, profile.helperApplyMethod, inside)
                            }
                        }
                    }

                    1 ->
                    {
                        surface.remove()
                        inside.background = ColorDrawable(
                            ReadabilityScrim.apply(
                                service,
                                resolveSolidColor(
                                    ConfigManager.getBgColor(),
                                    ConfigManager.getOpacity()
                                )
                            )
                        )
                    }

                    2 ->
                    {
                        surface.remove()
                        val bitmap = getOrLoadBitmap(service)

                        if (bitmap != null && !bitmap.isRecycled)
                        {
                            inside.background = ReadabilityScrim.behind(
                                service,
                                BitmapDrawable(
                                    service.resources,
                                    bitmap
                                ).apply {
                                    alpha =
                                        ConfigManager.getOpacity()
                                            .coerceIn(0, 100) *
                                            255 /
                                            100
                                }
                            )
                        }
                    }
                }

                inside.foreground = null
                KeyboardSurfaceOutline.apply(inside, KeyboardSurfaceOutline.radius(inside), roundBottom)

                styleClipboardViewTree(root)
                AppearanceDiagnostics.record(module, service, "clipboard-popup", inside, surface.owns(inside))

                XposedUtils.logDebug(module) { "KeyboardStyleV209Hook: clipboard panel synchronized" }
            }
            catch (t: Throwable)
            {
                XposedUtils.logError(
                    module,
                    "KeyboardStyleV209Hook: clipboard styling failed",
                    t
                )
            }
        }
    }

    private fun refreshClipboardPopups(module: XposedModule,
        service: android.inputmethodservice.InputMethodService) {
        activeClipboardPopups.keys.toList().forEach { popup ->
            if (popup.isShowing && XposedUtils.getObjectField(popup, "mInputMethodService") === service) {
                val previous = activeClipboardPopups[popup]
                val nativeColors = usesNativeClipboardColors()
                val nightMode = service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                if (!ConfigManager.isStyleEnabled() || previous?.nativeColors != nativeColors ||
                    (nativeColors && previous.nightMode != nightMode)) {
                    // Native cards, text and icons are styled during inflation.
                    // Reopen with a fresh native tree instead of retaining old
                    // custom colors or stale light/dark resource drawables.
                    popup.dismiss()
                } else {
                    applyClipboardPopupStyle(module, popup)
                }
            }
        }
    }

    private fun installClipboardAdapterHooks(
        module: XposedModule,
        classLoader: ClassLoader
    )
    {
        installClipboardSwipeBackgroundHooks(
            module,
            classLoader
        )

        CLIPBOARD_ADAPTER_CLASSES.forEach { className ->
            val adapterClass =
                XposedUtils.findClass(className, classLoader)
                    ?: return@forEach

            if (!clipboardAdapterHooks.add(adapterClass))
            {
                return@forEach
            }

            adapterClass.declaredMethods
                .filter {
                    !it.isBridge &&
                        !it.isSynthetic &&
                        (
                            (
                                it.name == "onBindViewHolder" &&
                                    it.parameterTypes.size >= 2
                                ) ||
                                (
                                    it.name == "onCreateViewHolder" &&
                                        it.parameterTypes.size >= 2
                                    )
                            )
                }
                .forEach { method ->
                    method.isAccessible = true

                    module.hook(method).intercept { chain ->
                        val result = chain.proceed()

                        if (ConfigManager.isStyleEnabled())
                        {
                            val holder =
                                if (method.name == "onCreateViewHolder")
                                {
                                    result
                                }
                                else
                                {
                                    chain.getArg(0)
                                }

                            val itemView = holder?.let {
                                XposedUtils.getObjectField(
                                    it,
                                    "itemView"
                                ) as? View
                            }

                            itemView?.let(::styleClipboardViewTree)
                        }

                        result
                    }
                }
        }
    }

    private fun installClipboardSwipeBackgroundHooks(
        module: XposedModule,
        classLoader: ClassLoader
    )
    {
        ClipboardSwipeListeners.find(classLoader).forEach { listenerClass ->
            if (!clipboardSwipeHooks.add(listenerClass))
            {
                return@forEach
            }

            listenerClass.declaredMethods
                .filter { it.name in ClipboardSwipeListeners.CALLBACKS }
                .forEach { method ->
                    method.isAccessible = true

                    module.hook(method).intercept { chain ->
                        val result = chain.proceed()

                        if (
                            ConfigManager.isStyleEnabled() &&
                            !usesNativeClipboardColors()
                        )
                        {
                            val holder =
                                XposedUtils.getObjectField(
                                    chain.thisObject,
                                    "this\$0"
                                )
                            val itemLayout = holder?.let {
                                XposedUtils.getObjectField(
                                    it,
                                    "itemLayout"
                                ) as? View
                            }

                            itemLayout?.let(
                                ::styleClipboardViewTree
                            )
                        }

                        result
                    }
                }
        }
    }

    private fun styleClipboardViewTree(view: View)
    {
        if (usesNativeClipboardColors()) return

        val palette = clipboardPalette(view)
        styleClipboardViewTree(view, palette)
    }

    private fun usesNativeClipboardColors(): Boolean
    {
        return ConfigManager.getBgType() == 0 &&
            parseOptionalColor(ConfigManager.getTextColor()) == null &&
            parseOptionalColor(ConfigManager.getClipboardCardColor()) == null
    }

    private fun styleClipboardViewTree(
        view: View,
        palette: ClipboardPalette
    )
    {
        val name = resourceEntryName(view)
        val density = view.resources.displayMetrics.density
        val itemRadius = 18f * density
        val smallRadius = 12f * density

        when (name)
        {
            "outside_view",
            "clipboard_title_bar",
            "list_view_layout",
            "recycler_view" ->
            {
                clearClipboardBackground(view)
            }

            "clipboard_item_layout",
            "phrase_item_layout" ->
            {
                applyClipboardBackground(
                    view,
                    clipboardBackgroundSignature(
                        STYLE_ITEM_CARD,
                        palette.card,
                        palette.cardPressed,
                        itemRadius
                    )
                ) {
                    statefulRoundedBackground(
                        palette.card,
                        palette.cardPressed,
                        itemRadius
                    )
                }

                view.elevation = 0f
            }

            "clipboard_loading" ->
            {
                applyClipboardBackground(
                    view,
                    clipboardBackgroundSignature(
                        STYLE_LOADING_CARD,
                        palette.card,
                        itemRadius
                    )
                ) {
                    roundedBackground(
                        palette.card,
                        itemRadius
                    )
                }
            }

            "clipboard_text",
            "phrase_text" ->
            {
                applyClipboardBackground(
                    view,
                    clipboardBackgroundSignature(
                        STYLE_TAB,
                        palette.tabSelected,
                        Color.TRANSPARENT,
                        smallRadius
                    )
                ) {
                    selectedRoundedBackground(
                        palette.tabSelected,
                        Color.TRANSPARENT,
                        smallRadius
                    )
                }

                if (view is TextView)
                {
                    view.setTextColor(
                        ColorStateList(
                            arrayOf(
                                intArrayOf(android.R.attr.state_selected),
                                intArrayOf()
                            ),
                            intArrayOf(
                                palette.primaryText,
                                palette.secondaryText
                            )
                        )
                    )
                }
            }

            "clipboard_text_item_top",
            "clipboard_text_item_bottom",
            "image_end_show",
            "phrase_text_item",
            "text_view" ->
            {
                (view as? TextView)?.setTextColor(
                    palette.primaryText
                )
            }

            "clipboard_no_items",
            "loading_text",
            "clipboard_across_devices_tip_text" ->
            {
                (view as? TextView)?.setTextColor(
                    palette.secondaryText
                )
            }

            "pack_up_view",
            "delete_and_add_action_button" ->
            {
                (view as? ImageView)?.setColorFilter(
                    palette.primaryText
                )
            }
        }

        if (view is ViewGroup)
        {
            if (
                containsNamedChildren(
                    view,
                    "clipboard_text",
                    "phrase_text"
                )
            )
            {
                applyClipboardBackground(
                    view,
                    clipboardBackgroundSignature(
                        STYLE_TAB_TRACK,
                        palette.tabTrack,
                        smallRadius
                    )
                ) {
                    roundedBackground(
                        palette.tabTrack,
                        smallRadius
                    )
                }
            }

            if (
                name == "clipboard_tip_view" &&
                view.childCount > 0
            )
            {
                val tipCard = view.getChildAt(0)

                applyClipboardBackground(
                    tipCard,
                    clipboardBackgroundSignature(
                        STYLE_TIP_CARD,
                        palette.card,
                        itemRadius
                    )
                ) {
                    roundedBackground(
                        palette.card,
                        itemRadius
                    )
                }
            }

            for (index in 0 until view.childCount)
            {
                styleClipboardViewTree(
                    view.getChildAt(index),
                    palette
                )
            }
        }
    }

    internal fun clipboardPalette(view: View): ClipboardPalette
    {
        val strength =
            ConfigManager.getOpacity()
                .coerceIn(0, 100) /
                100f

        val customCard = parseOptionalColor(
            ConfigManager.getClipboardCardColor(),
            ConfigManager.getClipboardCardOpacity()
        )

        val dark = when (ConfigManager.getBgType())
        {
            1 ->
            {
                isDarkColor(
                    parseOptionalColor(
                        ConfigManager.getBgColor()
                    ) ?: Color.WHITE
                )
            }

            else ->
            {
                ConfigManager.appDarkOverride() ?: view.resources.configuration.isNightMode()
            }
        }

        val customText =
            parseOptionalColor(
                ConfigManager.getTextColor()
            )

        val primary =
            customText
                ?: if (dark)
                {
                    Color.rgb(245, 247, 252)
                }
                else
                {
                    Color.rgb(20, 22, 27)
                }

        val secondary =
            withAlpha(
                primary,
                if (dark) 178 else 150
            )

        val card =
            customCard
                ?: if (dark)
                {
                    Color.argb(
                        (92 * strength).toInt(),
                        255,
                        255,
                        255
                    )
                }
                else
                {
                    Color.argb(
                        (145 * strength).toInt(),
                        255,
                        255,
                        255
                    )
                }

        val pressed =
            customCard?.let {
                resolvePressedColor(
                    it,
                    dark
                )
            } ?: if (dark)
            {
                Color.argb(
                    (135 * strength).toInt(),
                    255,
                    255,
                    255
                )
            }
            else
            {
                Color.argb(
                    (190 * strength).toInt(),
                    255,
                    255,
                    255
                )
            }

        val tabTrack =
            if (dark)
            {
                Color.argb(
                    (62 * strength).toInt(),
                    255,
                    255,
                    255
                )
            }
            else
            {
                Color.argb(
                    (105 * strength).toInt(),
                    255,
                    255,
                    255
                )
            }

        val tabSelected =
            customCard
                ?: if (dark)
                {
                    Color.argb(
                        (118 * strength).toInt(),
                        255,
                        255,
                        255
                    )
                }
                else
                {
                    Color.argb(
                        (205 * strength).toInt(),
                        255,
                        255,
                        255
                    )
                }

        return ClipboardPalette(
            card,
            pressed,
            tabTrack,
            tabSelected,
            primary,
            secondary
        )
    }

    private fun roundedBackground(
        color: Int,
        radius: Float
    ): Drawable
    {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radius
        }
    }

    private fun statefulRoundedBackground(
        normal: Int,
        pressed: Int,
        radius: Float
    ): Drawable
    {
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_pressed),
                roundedBackground(
                    pressed,
                    radius
                )
            )
            addState(
                intArrayOf(),
                roundedBackground(
                    normal,
                    radius
                )
            )
        }
    }

    private fun selectedRoundedBackground(
        selected: Int,
        normal: Int,
        radius: Float
    ): Drawable
    {
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_selected),
                roundedBackground(
                    selected,
                    radius
                )
            )
            addState(
                intArrayOf(),
                roundedBackground(
                    normal,
                    radius
                )
            )
        }
    }

    private fun applyClipboardBackground(
        view: View,
        signature: Int,
        create: () -> Drawable
    )
    {
        val cached = clipboardAppliedBackgrounds[view]

        if (cached?.signature == signature)
        {
            if (view.background !== cached.drawable)
            {
                view.background = cached.drawable
            }
            return
        }

        val drawable = create()
        view.background = drawable

        clipboardAppliedBackgrounds[view] =
            AppliedClipboardBackground(
                signature,
                drawable
            )
    }

    private fun clearClipboardBackground(view: View)
    {
        clipboardAppliedBackgrounds.remove(view)

        if (view.background != null)
        {
            view.background = null
        }
    }

    private fun clipboardBackgroundSignature(
        kind: Int,
        vararg values: Any
    ): Int
    {
        var result = kind

        values.forEach { value ->
            result =
                31 *
                    result +
                    value.hashCode()
        }

        return result
    }

    private fun containsNamedChildren(
        group: ViewGroup,
        vararg names: String
    ): Boolean
    {
        val found = mutableSetOf<String>()

        for (index in 0 until group.childCount)
        {
            resourceEntryName(
                group.getChildAt(index)
            )?.let(found::add)
        }

        return names.all(found::contains)
    }

    private fun findViewByResourceName(
        view: View,
        name: String
    ): View?
    {
        if (resourceEntryName(view) == name)
        {
            return view
        }

        if (view is ViewGroup)
        {
            for (index in 0 until view.childCount)
            {
                val found = findViewByResourceName(
                    view.getChildAt(index),
                    name
                )

                if (found != null)
                {
                    return found
                }
            }
        }

        return null
    }

    private fun resourceEntryName(view: View): String?
    {
        if (view.id == View.NO_ID)
        {
            return null
        }

        return try
        {
            view.resources.getResourceEntryName(view.id)
        }
        catch (_: Throwable)
        {
            null
        }
    }

    internal data class ClipboardPalette(
        val card: Int,
        val cardPressed: Int,
        val tabTrack: Int,
        val tabSelected: Int,
        val primaryText: Int,
        val secondaryText: Int
    )

    private data class AppliedClipboardBackground(
        val signature: Int,
        val drawable: Drawable
    )

    private const val CLIPBOARD_POPUP_CLASS =
        "com.miui.inputmethod.InputMethodClipboardPhrasePopupView"

    private val CLIPBOARD_ADAPTER_CLASSES = arrayOf(
        "com.miui.inputmethod.InputMethodClipboardAdapter",
        "com.miui.inputmethod.InputMethodClipboardHeaderAdapter",
        "com.miui.inputmethod.InputMethodPhraseAdapter"
    )

    private const val STYLE_ITEM_CARD = 1
    private const val STYLE_LOADING_CARD = 2
    private const val STYLE_TAB = 3
    private const val STYLE_TAB_TRACK = 4
    private const val STYLE_TIP_CARD = 5

    private fun applyStyle(
        module: XposedModule,
        service: android.inputmethodservice.InputMethodService,
        rootView: View
    )
    {
        ConfigManager.syncFromProvider(service)
        if (ConfigManager.isOfficialAppearance()) {
            service.window?.window?.decorView?.let(ImeWindowCornerGuard::track)
            val helper = XposedUtils.getObjectField(service, "hyperMaterialHelper") ?: return
            val material = XposedUtils.getObjectField(helper, profile.helperMaterialField) as? View ?: return
            service.window?.window?.decorView?.let { ImeWindowCornerGuard.track(it, material) }
            OfficialAppearance.apply(material, isPopupMaterial(service, material))
            return
        }
        if (!ConfigManager.isStyleEnabled()) return

        service.window?.window?.decorView?.let(ImeWindowCornerGuard::track)
        applyWindowStyle(service)
        rootView.background = null

        val target = if (rootView is ViewGroup && rootView.childCount > 0)
        {
            rootView.getChildAt(0)
        }
        else
        {
            rootView
        }

        target.background = null

        val helper = XposedUtils.getObjectField(service, "hyperMaterialHelper") ?: return
        forceMaterialStateEnabled(helper)

        val material = XposedUtils.getObjectField(helper, profile.helperMaterialField) as? View ?: return

        applyMaterialStyle(module, service, helper, material)
        material.post {
            applyMaterialStyle(module, service, helper, material)
        }
    }

    private fun usesCompositorGlass(): Boolean = GlassTransitionPolicy.usesCompositor(
        ConfigManager.isStyleEnabled(), ConfigManager.getBgType(),
        ConfigManager.getOpacity(), ConfigManager.getBlurRadius()
    )

    private fun usesKeyboardCompositorGlass() = KeyboardThemeRuntime.artwork() == null && usesCompositorGlass()

    private fun ownsKeyboardGlass(material: Any?): Boolean =
        compositorGlass.owns(material) || floatingGlass.owns(material)

    private fun removeKeyboardGlass() {
        compositorGlass.remove()
        floatingGlass.remove()
    }

    private fun cancelPendingMaterialSizes() {
        pendingMaterialSize.toList().forEach { (view, listener) ->
            view.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }
        pendingMaterialSize.clear()
    }

    private fun isWindowHidden(service: android.inputmethodservice.InputMethodService): Boolean =
        hiddenServices[service] == true

    private fun isPopupMaterial(service: android.inputmethodservice.InputMethodService, material: View): Boolean =
        material.rootView !== service.window?.window?.decorView

    // Cleanup on helper.i would clear the keyboard, not the clipboard panel.
    // Invoke the verified material API on this popup view only.
    private fun clearPopupNativeMaterial(
        module: XposedModule,
        service: android.inputmethodservice.InputMethodService,
        material: View
    ) {
        try {
            val api = Class.forName(profile.materialApiClassName, false, service.classLoader)
            val clear = api.declaredMethods.first {
                it.name == profile.materialApiClearMethod && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == View::class.java
            }
            clear.isAccessible = true
            clear.invoke(null, material, null)
            View::class.java.getMethod("setPassWindowBlurEnabled", java.lang.Boolean.TYPE)
                .invoke(material, false)
        } catch (t: Throwable) {
            XposedUtils.logError(module, "KeyboardStyleV209Hook: popup native cleanup failed", t)
        }
    }

    private fun useCompositorGlass(
        module: XposedModule,
        service: android.inputmethodservice.InputMethodService,
        helper: Any,
        material: View,
        syncWithDraw: Boolean = false
    ): Boolean {
        if (!usesKeyboardCompositorGlass()) {
            removeKeyboardGlass()
            return false
        }
        if (material.width <= 0 || material.height <= 0 || !material.isAttachedToWindow) {
            if (!isWindowHidden(service)) awaitMaterialSize(module, service, helper, material)
            return false
        }
        val popup = isPopupMaterial(service, material)
        val surface = if (popup) floatingGlass else compositorGlass
        val ensured = surface.ensure(module, service, material, syncWithDraw)
        if (ensured) {
            if (popup) compositorGlass.remove() else floatingGlass.remove()
            // Clear both pass-window blur and the inner-shadow shader only
            // after the replacement is ready; retain native rendering on failure.
            invokeHelper(helper, profile.materialCleanupMethod)
        }
        if (popup) AppearanceDiagnostics.record(module, service, "floating-keyboard", material, surface.owns(material))
        return ensured
    }

    // After a cold start the Compose material is still 0px tall at showWindow
    // and b(View). Without a retry the whole first show uses Xiaomi's pass-window
    // blur, whose dark edge sweeps up with the IME. Attach on the first sized draw.
    private fun awaitMaterialSize(
        module: XposedModule,
        service: android.inputmethodservice.InputMethodService,
        helper: Any,
        material: View
    ) {
        if (pendingMaterialSize.containsKey(material)) return
        val observer = material.viewTreeObserver
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (isWindowHidden(service)) {
                    pendingMaterialSize.remove(material)
                    material.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                    return true
                }
                val current = XposedUtils.getObjectField(helper, profile.helperMaterialField) === material
                if (current && (material.width <= 0 || material.height <= 0 || !material.isAttachedToWindow)) {
                    return true
                }
                pendingMaterialSize.remove(material)
                material.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
                if (current) useCompositorGlass(module, service, helper, material, syncWithDraw = true)
                return true
            }
        }
        pendingMaterialSize[material] = listener
        observer.addOnPreDrawListener(listener)
    }

    private fun installWindowTransitionHooks(module: XposedModule) {
        val serviceClass = android.inputmethodservice.InputMethodService::class.java
        listOfNotNull(
            XposedUtils.findMethodExact(serviceClass, "showWindow", java.lang.Boolean.TYPE),
            XposedUtils.findMethodExact(serviceClass, "hideWindow")
        ).forEach { method ->
            module.hook(method).intercept { chain ->
                val service = chain.thisObject as? android.inputmethodservice.InputMethodService
                val isShow = method.name == "showWindow"
                if (isShow) {
                    hiddenGlassRetention.release()
                    if (service != null) hiddenServices.remove(service)
                }
                fun prepare(hiding: Boolean) {
                    if (service == null) return
                    ConfigManager.syncFromProvider(service)
                    if (!ConfigManager.isStyleEnabled()) {
                        removeKeyboardGlass()
                        clipboardGlass.values.toList().forEach { it.remove() }
                        return
                    }
                    applyWindowStyle(service)
                    val helper = XposedUtils.getObjectField(service, "hyperMaterialHelper") ?: return
                    val material = XposedUtils.getObjectField(helper, profile.helperMaterialField) as? View ?: return
                    if (hiding && isPopupMaterial(service, material)) {
                        floatingGlass.remove()
                        return
                    }
                    useCompositorGlass(module, service, helper, material)
                }
                // Insets animation is submitted before onWindowShown/Hidden.
                prepare(hiding = !isShow)
                val result = chain.proceed()
                if (isShow) prepare(hiding = false)
                result
            }
        }
        XposedUtils.findMethodExact(serviceClass, "onDestroy")?.let { method ->
            module.hook(method).intercept { chain ->
                hiddenGlassRetention.release()
                removeKeyboardGlass()
                clipboardGlass.values.toList().forEach { it.remove() }
                clipboardGlass.clear()
                activeClipboardPopups.clear()
                chain.proceed()
            }
        }
        XposedUtils.log(module, "KeyboardStyleV209Hook: compositor show/hide protection installed")
    }

    private fun applyWindowStyle(service: android.inputmethodservice.InputMethodService)
    {
        try
        {
            val window = service.window?.window ?: return
            val artwork = KeyboardThemeRuntime.artwork()
            val undocked = hasUndockedKeyboard(service)
            val color = if (undocked || artwork != null) Color.TRANSPARENT
            else when (ConfigManager.getBgType())
            {
                0 -> nativeBackgroundColor(service, ConfigManager.getOpacity())
                1 -> ReadabilityScrim.apply(
                    service,
                    resolveSolidColor(ConfigManager.getBgColor(), ConfigManager.getOpacity())
                )
                else -> Color.TRANSPARENT
            }

            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setDimAmount(0f)
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window.decorView.setBackgroundColor(Color.TRANSPARENT)
            window.setNavigationBarColor(color)
            if (undocked) {
                SystemBottomBar.clear()
            } else if (ConfigManager.isStyleEnabled()) {
                val text = parseOptionalColor(ConfigManager.getTextColor())
                val preferred = if (artwork != null) KeyboardThemeRuntime.colors().surfaceInk(text) else text
                val icons = BottomIcons.resolve(color, ConfigManager.isDarkAppearance(), preferred)
                SystemBottomBar.apply(modernBottomBarOverlay(color), icons)
            }
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            if (Build.VERSION.SDK_INT >= 28) window.navigationBarDividerColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 30 && (usesKeyboardCompositorGlass() || artwork != null)) {
                window.clearNavigationBarBackgroundAppearance()
            }
        }
        catch (_: Throwable)
        {
        }
    }

    private fun ownsCustomBackground(view: View): Boolean =
        ConfigManager.isStyleEnabled() && (ConfigManager.getBgType() != 0 || KeyboardThemeRuntime.artwork() != null) &&
            synchronized(customBackgroundMaterials) { customBackgroundMaterials.containsKey(view) }

    private fun hasUndockedKeyboard(service: android.inputmethodservice.InputMethodService): Boolean {
        val material = XposedUtils.getObjectField(service, "hyperMaterialHelper")?.let {
            XposedUtils.getObjectField(it, profile.helperMaterialField) as? View
        }
        if (material != null && isPopupMaterial(service, material)) return true
        // A floating keyboard, or the EXTERNAL_HW mode's compact hardware-keyboard
        // toolbar, draws no docked background.
        val getters = uiStateGetters ?: return false
        return runCatching {
            val manager = getters.manager.invoke(service) ?: return false
            getters.floating.invoke(manager) == true ||
                (getters.mode.invoke(manager) as? Enum<*>)?.name == "EXTERNAL_HW"
        }.getOrDefault(false)
    }

    private class UiStateGetters(val manager: java.lang.reflect.Method, val mode: java.lang.reflect.Method,
        val floating: java.lang.reflect.Method)

    private val uiStateGetters: UiStateGetters? by lazy {
        val manager = HostSymbols.method(HostSymbols.UI_MANAGER)
        val mode = HostSymbols.method(HostSymbols.UI_MODE)
        val floating = HostSymbols.method(HostSymbols.UI_FLOATING)
        if (manager == null || mode == null || floating == null) null else UiStateGetters(manager, mode, floating)
    }

    private fun applyMaterialStyle(
        module: XposedModule,
        service: android.inputmethodservice.InputMethodService,
        helper: Any,
        material: View
    )
    {
        if (HookLifetime.retired) return
        updateMinimalBackdrop(material)
        if (ConfigManager.isAppearanceEnabled() &&
            XposedUtils.getObjectField(helper, profile.helperMaterialField) === material) {
            service.window?.window?.decorView?.let { ImeWindowCornerGuard.track(it, material) }
        }
        if (ConfigManager.isOfficialAppearance()) {
            if (XposedUtils.getObjectField(helper, profile.helperMaterialField) === material) {
                KeyboardThemeRuntime.updateStickers(material, emptyList())
                OfficialAppearance.apply(material, isPopupMaterial(service, material))
            }
            return
        }
        if (!ConfigManager.isStyleEnabled() || XposedUtils.getObjectField(helper, profile.helperMaterialField) !== material) return
        if (!GlassTransitionPolicy.shouldRefreshMaterial(
                isWindowHidden(service), material.isAttachedToWindow, service.isInputViewShown
            )) return
        try
        {
            if (isPopupMaterial(service, material)) watchPopupMaterial(module, service, helper, material)
            applyWindowStyle(service)
            val artwork = KeyboardThemeRuntime.artwork()
            KeyboardThemeRuntime.updateStickers(material, KeyboardThemeRuntime.styles().stickers)
            synchronized(customBackgroundMaterials) {
                if (ConfigManager.getBgType() == 0 && artwork == null) customBackgroundMaterials.remove(material)
                else customBackgroundMaterials[material] = true
            }
            if (artwork != null) {
                if (!KeyboardThemeRuntime.owns(material)) {
                    removeKeyboardGlass()
                    invokeHelper(helper, profile.materialCleanupMethod)
                }
                KeyboardThemeRuntime.apply(material, artwork, ConfigManager.isDarkAppearance())
                material.alpha = 1f
            } else when (ConfigManager.getBgType())
            {
                0 ->
                {
                    updateCachedGlassTokens(helper, ConfigManager.getBlurRadius())
                    // Native b(View) clears this background again after 20 ms.
                    // The complete tint lives in foreground, alongside the rim.
                    material.background = null
                    material.alpha = 1f
                    if (!usesKeyboardCompositorGlass() || !ownsKeyboardGlass(material) ||
                        !useCompositorGlass(module, service, helper, material)) {
                        invokeHelper(helper, profile.helperApplyMethod, material)
                    }
                }

                1 ->
                {
                    removeKeyboardGlass()
                    invokeHelper(helper, profile.materialCleanupMethod)
                    material.background = ColorDrawable(
                        ReadabilityScrim.apply(
                            service,
                            resolveSolidColor(
                                ConfigManager.getBgColor(),
                                ConfigManager.getOpacity()
                            )
                        )
                    )
                    material.alpha = 1f
                }

                2 ->
                {
                    removeKeyboardGlass()
                    invokeHelper(helper, profile.materialCleanupMethod)
                    val bitmap = getOrLoadBitmap(service)

                    if (bitmap != null && !bitmap.isRecycled)
                    {
                        material.background = ReadabilityScrim.behind(
                            service,
                            BitmapDrawable(service.resources, bitmap).apply {
                                alpha = ConfigManager.getOpacity().coerceIn(0, 100) * 255 / 100
                            }
                        )
                    }

                    material.alpha = 1f
                }
            }

            material.elevation = 0f
            material.translationZ = 0f
            material.visibility = View.VISIBLE

            val floating = isPopupMaterial(service, material)
            KeyboardSurfaceOutline.apply(material, KeyboardSurfaceOutline.radius(material), roundBottom = floating)
            // Glass scrim (dynamic glass only) and edge highlight. Also clears
            // a glass scrim left behind after switching to a solid or image background.
            applyGlassOverlay(service, material)

            AppearanceDiagnostics.record(module, service, "material-style", material, ownsKeyboardGlass(material))

            XposedUtils.logDebug(module) {
                "KeyboardStyleV209Hook: material refreshed, type=" +
                    ConfigManager.getBgType() +
                    ", opacity=" +
                    ConfigManager.getOpacity() +
                    ", blur=" +
                    ConfigManager.getBlurRadius()
            }
        }
        catch (t: Throwable)
        {
            XposedUtils.logError(
                module,
                "KeyboardStyleV209Hook: failed to refresh material",
                t
            )
        }
    }

    private fun watchPopupMaterial(
        module: XposedModule,
        service: android.inputmethodservice.InputMethodService,
        helper: Any,
        material: View
    ) {
        if (popupMaterialListeners.containsKey(material)) return
        val layoutListener = View.OnLayoutChangeListener { view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applyMaterialStyle(module, service, helper, view)
            }
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.post { applyMaterialStyle(module, service, helper, view) }
            }
            override fun onViewDetachedFromWindow(view: View) {
                view.removeOnLayoutChangeListener(layoutListener)
                popupMaterialListeners.remove(view)
                view.removeOnAttachStateChangeListener(this)
            }
        }
        popupMaterialListeners[material] = attachListener
        material.addOnLayoutChangeListener(layoutListener)
        material.addOnAttachStateChangeListener(attachListener)
    }

    private fun forceMaterialStateEnabled(helper: Any)
    {
        try
        {
            val state = XposedUtils.getObjectField(helper, profile.helperStateField) ?: return
            val setValue = state.javaClass.methods.firstOrNull {
                it.name == "setValue" && it.parameterTypes.size == 1
            } ?: return

            setValue.invoke(state, true)
        }
        catch (_: Throwable)
        {
        }
    }

    private fun updateCachedGlassTokens(helper: Any, blurRadiusDp: Int): Boolean
    {
        var updated = false

        profile.helperTokenFields.forEach { fieldName ->
            try
            {
                val lazyValue = XposedUtils.getObjectField(helper, fieldName) ?: return@forEach
                val getValue = lazyValue.javaClass.methods.firstOrNull {
                    it.name == "getValue" && it.parameterTypes.isEmpty()
                } ?: return@forEach
                val token = getValue.invoke(lazyValue) ?: return@forEach

                XposedUtils.setObjectField(
                    token,
                    profile.tokenBlurField,
                    blurRadiusDp.coerceIn(0, 400)
                )

                val blends = XposedUtils.getObjectField(token, profile.tokenBlendField) as? IntArray
                if (blends != null)
                {
                    XposedUtils.setObjectField(token, profile.tokenBlendField, IntArray(blends.size))
                }

                updated = true
            }
            catch (_: Throwable)
            {
            }
        }

        return updated
    }

    private fun applyGlassOverlay(
        service: android.inputmethodservice.InputMethodService,
        material: View
    ) {
        ReadabilityScrim.overlay(material, roundBottom = isPopupMaterial(service, material),
            includeTint = { KeyboardThemeRuntime.artwork() == null },
            glassBase = { nativeBackgroundColor(service, ConfigManager.getOpacity(), includeScrim = false) })
    }

    private fun nativeBackgroundColor(
        service: android.inputmethodservice.InputMethodService,
        opacity: Int,
        includeScrim: Boolean = true
    ): Int
    {
        val dark = ConfigManager.appDarkOverride() ?: service.resources.configuration.isNightMode()
        val palette = activePalette?.takeIf { readBooleanField(it, profile.palette("isDark")) == dark }
            ?: staticNativePalette(service.classLoader, dark)
        val originalColor = palette?.let { current ->
            synchronized(originalPaletteColors)
            {
                val background = profile.palette("keyboardBackground")
                originalPaletteColors[current]?.get(background)
                    ?: readLongField(current, background)
            }
        }
        val color = originalColor
            ?.let { (it ushr 32).toInt() }
            ?: Color.TRANSPARENT

        val base = BackgroundOpacity.argb(color, opacity)
        return if (includeScrim) ReadabilityScrim.glassColor(base, ReadabilityScrim.current(service)) else base
    }

    private fun Configuration.isNightMode() = (uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    private fun staticNativePalette(classLoader: ClassLoader, dark: Boolean): Any?
    {
        return try
        {
            val holder = Class.forName(profile.paletteHolderClassName, false, classLoader)

            profile.paletteHolderFields
                .map { holder.getDeclaredField(it).apply { isAccessible = true }.get(null) }
                .firstOrNull { readBooleanField(it, profile.palette("isDark")) == dark }
        }
        catch (_: Throwable)
        {
            null
        }
    }

    private fun getOrLoadBitmap(context: android.content.Context): Bitmap?
    {
        val version = ConfigManager.getBgImageVersion()
        val current = cachedBitmap

        if (current != null && !current.isRecycled && cachedImageVersion == version)
        {
            return current
        }

        return try
        {
            ImeThemeCache.openBackground(context, version)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }?.also { bitmap ->
                cachedBitmap?.takeIf { !it.isRecycled }?.recycle()
                cachedBitmap = bitmap
                cachedImageVersion = version
            }
        }
        catch (_: Throwable)
        {
            null
        }
    }

    private fun snapshotLongFields(instance: Any): Map<String, Long>
    {
        val result = LinkedHashMap<String, Long>()

        instance.javaClass.declaredFields
            .filter { it.type == Long::class.javaPrimitiveType }
            .forEach { field ->
                try
                {
                    field.isAccessible = true
                    result[field.name] = field.getLong(instance)
                }
                catch (_: Throwable)
                {
                }
            }

        return result
    }

    private fun readBooleanField(instance: Any, fieldName: String): Boolean?
    {
        return try
        {
            instance.javaClass.getDeclaredField(fieldName).apply {
                isAccessible = true
            }.getBoolean(instance)
        }
        catch (_: Throwable)
        {
            null
        }
    }

    private fun readLongField(instance: Any, fieldName: String): Long?
    {
        return try
        {
            instance.javaClass.getDeclaredField(fieldName).apply {
                isAccessible = true
            }.getLong(instance)
        }
        catch (_: Throwable)
        {
            null
        }
    }

    private fun writeLongField(instance: Any, fieldName: String, value: Long)
    {
        try
        {
            instance.javaClass.getDeclaredField(fieldName).apply {
                isAccessible = true
            }.setLong(instance, value)
        }
        catch (_: Throwable)
        {
        }
    }

    private fun invokeHelper(helper: Any, methodName: String, vararg args: Any?): Any?
    {
        val method = helper.javaClass.declaredMethods.firstOrNull {
            it.name == methodName && it.parameterTypes.size == args.size
        } ?: return null

        method.isAccessible = true
        return method.invoke(helper, *args)
    }

    private fun resolveSolidColor(value: String, opacity: Int): Int
    {
        val parsed = try
        {
            Color.parseColor(value)
        }
        catch (_: Throwable)
        {
            Color.parseColor("#1E1E2E")
        }

        return BackgroundOpacity.argb(parsed, opacity)
    }

    private fun parseOptionalColor(value: String, opacity: Int = 100): Int?
    {
        if (value.isBlank()) return null

        return try
        {
            BackgroundOpacity.argb(Color.parseColor(value), opacity)
        }
        catch (_: Throwable)
        {
            null
        }
    }

    private fun resolvePressedColor(color: Int, dark: Boolean): Int
    {
        val target = if (dark) 255 else 0
        val amount = if (dark) 0.18f else 0.14f

        fun blend(channel: Int): Int
        {
            return (channel + (target - channel) * amount)
                .toInt()
                .coerceIn(0, 255)
        }

        return Color.argb(
            Color.alpha(color),
            blend(Color.red(color)),
            blend(Color.green(color)),
            blend(Color.blue(color))
        )
    }

    private fun isDarkColor(color: Int): Boolean = KeyboardContrast.isDark(color)

    private fun withAlpha(color: Int, alpha: Int): Int
    {
        return Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }

    private fun composeColor(color: Int): Long
    {
        return (color.toLong() and 0xffffffffL) shl 32
    }

    /** Inverse of [composeColor]; null for colors outside sRGB (low bits carry the color space). */
    private fun argbColor(value: Long?): Int? =
        value?.takeIf { it and 0x3fL == 0L }?.let { (it ushr 32).toInt() }

    private fun opaqueOver(color: Int, base: Int): Int = KeyboardContrast.opaqueOver(color, base)
}
