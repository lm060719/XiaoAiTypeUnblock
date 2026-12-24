package io.mo.xatype.ui

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import android.widget.ImageButton
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import io.mo.xatype.BuildConfig
import io.mo.xatype.R
import io.mo.xatype.compat.AdaptationStatus
import io.mo.xatype.compat.RepairRequest
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardHaptics
import io.mo.xatype.keyboard.T9ShuangpinScheme
import io.mo.xatype.keyboard.PredictionMode
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

class MainActivity : SettingsActivity() {

    private class Tab(val label: String, val icon: Int, val page: View)

    private class NavItem(val root: View, val icon: ImageView, val label: TextView)

    private lateinit var kit: SettingsKit
    private lateinit var prefs: SharedPreferences
    private lateinit var appearancePage: AppearancePage
    private lateinit var tabs: List<Tab>
    private val navItems = mutableListOf<NavItem>()
    private lateinit var navIndicator: View
    private var indicatorTarget = Float.NaN
    private val indicatorSpring = SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING) {
        navIndicator.translationX = it
    }
    private lateinit var testRow: View
    private var testOpen = false
    private var testProgress = 0f
    private var testFullHeight = 0
    private val testSpring = SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING, precision = 0.001f) { progress ->
        testProgress = progress.coerceIn(0f, 1f)
        testRow.alpha = testProgress
        testRow.layoutParams = testRow.layoutParams.apply { height = (testFullHeight * testProgress).toInt() }
    }
    private lateinit var pageContents: List<LinearLayout>
    private var currentTab by mutableIntStateOf(TAB_HOME)
    private var tabSwipePosition by mutableStateOf<Float?>(null)

    private lateinit var restartBar: View
    private lateinit var btnRestartBar: Button
    private var restartButtons = mutableListOf<View>()
    private var restartPending = false

    private var overviewStatus by mutableStateOf(OverviewStatus())
    private val reports by lazy { getSharedPreferences(AdaptationStatus.PREFS_NAME, Context.MODE_PRIVATE) }
    private val reportListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshStatus() }
    private var reloadJob: Job? = null
    private var reloadMessage: String? = null
    private lateinit var statusCard: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusDesc: TextView
    private lateinit var updater: AppUpdater
    private lateinit var updateValue: TextView
    private var splashShowing = false

    private val backToHome = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = selectTab(TAB_HOME)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        kit = SettingsKit(this)
        val root = findViewById<LinearLayout>(R.id.settingsRoot)
        val toolbar = findViewById<View>(R.id.toolbar)
        val navBar = findViewById<FrameLayout>(R.id.navBar)
        val testInput = findViewById<AppCompatEditText>(R.id.keyboardTestInput)
        testRow = testInput.parent as View
        if (kit.miuiX) {
            root.setBackgroundColor(SettingsTheme(this).canvas)
            findViewById<View>(R.id.pageAppearance).setBackgroundColor(SettingsTheme(this).canvas)
            toolbar.visibility = View.GONE
            navBar.visibility = View.GONE
            findViewById<View>(R.id.toolbarDivider).visibility = View.GONE
            findViewById<View>(R.id.navigationDivider).visibility = View.GONE
            testRow.background = MiuiXStyle.surface(this)
            testOpen = savedInstanceState?.getBoolean(STATE_TEST_OPEN) == true
            testRow.visibility = if (testOpen) View.VISIBLE else View.GONE
            testProgress = if (testOpen) 1f else 0f
            SettingsWindow.apply(window, root, insetIme = false, insetNavigation = false)
        } else {
            SettingsWindow.apply(window, root, topBar = toolbar, bottomBar = navBar, insetIme = false)
        }
        prefs = ConfigManager.getLocalPrefs(this)
        val clearTest = findViewById<Button>(R.id.clearKeyboardTest)
        clearTest.isEnabled = !testInput.text.isNullOrEmpty()
        testInput.doAfterTextChanged { clearTest.isEnabled = !it.isNullOrEmpty() }
        clearTest.setOnClickListener { testInput.text?.clear() }
        updater = AppUpdater(this, ::refreshUpdate) { !splashShowing }

        initRestartBar()
        // Registered first so the appearance panel's own back handling wins while it is open.
        onBackPressedDispatcher.addCallback(this, backToHome)
        appearancePage = AppearancePage(this, findViewById(R.id.pageAppearance), savedInstanceState, ::markRestartNeeded)

        buildHome(findViewById(R.id.homeContent))
        buildPurify(findViewById(R.id.purifyContent))
        buildKeyboard(findViewById(R.id.keyboardContent))

        tabs = listOf(
            Tab("概览", R.drawable.ic_nav_home, findViewById(R.id.pageHome)),
            Tab("净化", R.drawable.ic_nav_shield, findViewById(R.id.pagePurify)),
            Tab("键盘", R.drawable.ic_nav_keyboard_outline, findViewById(R.id.pageKeyboard)),
            Tab("外观", R.drawable.ic_nav_palette, findViewById(R.id.pageAppearance))
        )
        if (kit.miuiX) buildGlassNavigation() else {
            findViewById<TabSwipeLayout>(R.id.pageHost).apply {
                pages = { tabs.map { it.page } }
                selectedIndex = { currentTab }
                onSelect = { selectTab(it, animate = false) }
                canSwipe = { findViewById<View>(R.id.overlayPanel).visibility != View.VISIBLE }
            }
            buildNavigation(navBar)
        }

        if (savedInstanceState?.getBoolean(STATE_RESTART_PENDING) == true) markRestartNeeded()
        selectTab(savedInstanceState?.getInt(STATE_TAB, TAB_HOME) ?: TAB_HOME, animate = false)
        refreshUpdate()
        // Only on a fresh launch: rotation and process restore go straight to the page.
        if (savedInstanceState == null && prefs.getBoolean(ConfigManager.KEY_SPLASH_ANIMATION, true) &&
            ValueAnimator.areAnimatorsEnabled()
        ) {
            showSplash()
        }
    }

    override fun onResume() {
        super.onResume()
        // Reports arrive whenever the input method restarts.
        reports.registerOnSharedPreferenceChangeListener(reportListener)
        checkModuleUpdate()
        updater.onResume()
    }

    override fun onPause() {
        RepairRequest.cancel()
        reports.unregisterOnSharedPreferenceChangeListener(reportListener)
        reloadJob?.cancel()
        updater.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_TEST_OPEN, testOpen && kit.miuiX)
        outState.putInt(STATE_TAB, currentTab)
        outState.putBoolean(STATE_RESTART_PENDING, restartPending)
        appearancePage.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        indicatorSpring.stop()
        testSpring.stop()
        appearancePage.destroy()
        updater.destroy()
        super.onDestroy()
    }

    // ------------------------------------------------------------ chrome

    private fun showSplash() {
        splashShowing = true
        val content = findViewById<ViewGroup>(android.R.id.content)
        val main = content.getChildAt(0)
        main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val pageHost = findViewById<View>(R.id.pageHost)
        val splash = SplashView(this)
        splash.onExitStart = {
            main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            // The page rises into place as the splash fades away.
            val rise = kit.dimen(R.dimen.space_lg).toFloat()
            SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING) {
                pageHost.translationY = it
            }.start(rise, 0f)
        }
        splash.onFinished = {
            content.removeView(splash)
            splashShowing = false
            updater.maybeShowAvailable()
        }
        content.addView(splash, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun initRestartBar() {
        restartBar = findViewById(R.id.restartBar)
        btnRestartBar = findViewById(R.id.btnRestartBar)
        btnRestartBar.setOnClickListener { restartInputMethod() }
        restartButtons += btnRestartBar
    }

    private fun markRestartNeeded() {
        if (restartPending) return
        restartPending = true
        restartBar.visibility = View.VISIBLE
        restartBar.alpha = 0f
        restartBar.animate().alpha(1f).setDuration(160).start()
    }

    private fun restartInputMethod() {
        restartButtons.forEach { it.isEnabled = false }
        ImeRestarter.restart(this) { success ->
            if (isDestroyed) return@restart
            restartButtons.forEach { it.isEnabled = true }
            if (success) {
                restartPending = false
                restartBar.visibility = View.GONE
            }
        }
    }

    private fun buildGlassNavigation() {
        val host = findViewById<FrameLayout>(R.id.pageHost)
        pageContents = listOf(R.id.homeContent, R.id.purifyContent, R.id.keyboardContent, R.id.layoutOptions)
            .map { findViewById(it) }
        tabs.forEachIndexed { index, tab ->
            val content = pageContents[index]
            val side = kit.dp(12)
            content.setPadding(side, kit.dp(8), side, content.paddingBottom)
            val header = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = kit.dp(108)
                setPadding(kit.dp(16), kit.dp(28), 0, 0)
            }
            val title = kit.label(if (index == TAB_HOME) getString(R.string.app_name) else tab.label,
                if (index == TAB_HOME) 29f else 32f, R.color.text_primary)
            ViewCompat.setAccessibilityHeading(title, true)
            header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            header.addView(ImageButton(this).apply {
                setImageResource(R.drawable.ic_nav_keyboard_outline)
                imageTintList = ColorStateList.valueOf(getColor(R.color.text_secondary))
                background = kit.selectableBackground()
                contentDescription = "显示或收起键盘测试框"
                setOnClickListener { toggleKeyboardTest() }
            }, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
            content.addView(header, 0)
        }
        val scrolls = listOf(R.id.pageHome, R.id.pagePurify, R.id.pageKeyboard, R.id.appearanceScroll)
            .map { findViewById<ViewGroup>(it) }
        val root = findViewById<LinearLayout>(R.id.settingsRoot)
        root.removeView(restartBar)
        root.addView(restartBar, root.indexOfChild(host))
        val panel = findViewById<View>(R.id.overlayPanel)
        val preview = findViewById<FloatingPreviewCard>(R.id.floatingPreview)
        val pages = TabSwipeLayout(this).apply {
            pages = { tabs.map { it.page } }
            selectedIndex = { currentTab }
            onSelect = { selectTab(it, animate = false) }
            onProgress = { tabSwipePosition = it }
            canSwipe = { panel.visibility != View.VISIBLE }
        }
        tabs.forEach { tab ->
            host.removeView(tab.page)
            pages.addView(tab.page)
        }
        val destinations = listOf(
            tabs[TAB_HOME].label to R.drawable.ic_miuix_home,
            tabs[TAB_PURIFY].label to R.drawable.ic_miuix_shield,
            tabs[TAB_KEYBOARD].label to R.drawable.ic_nav_keyboard,
            tabs[TAB_APPEARANCE].label to R.drawable.ic_miuix_palette
        )
        val theme = SettingsTheme(this)
        var showNavigation by mutableStateOf(true)
        var navigationHeight = 0
        var bottomMargin by mutableIntStateOf(kit.dp(28))
        val imeType = WindowInsetsCompat.Type.ime()
        val imeAnimations = mutableSetOf<WindowInsetsAnimationCompat>()
        var appliedInsets: WindowInsetsCompat? = null
        var animatedImeBottom: Int? = null
        fun updateClearance() {
            val insets = appliedInsets ?: ViewCompat.getRootWindowInsets(host)
            val navigation = insets?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            val systemBottom = insets?.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )?.bottom ?: 0
            val imeBottom = animatedImeBottom ?: insets?.getInsets(imeType)?.bottom ?: 0
            val pageBottom = if (imeBottom > systemBottom) imeBottom else 0
            // Keep the navigation anchored to the full window while the IME overlaps it.
            if (pages.paddingBottom != pageBottom) {
                pages.setPadding(0, 0, 0, pageBottom)
            }
            val editing = currentTab == TAB_APPEARANCE && panel.visibility == View.VISIBLE
            showNavigation = !editing
            bottomMargin = if (!theme[ThemeOption.FLOAT]) navigation else if (navigation > 0) navigation + kit.dp(8) else kit.dp(28)
            val clearance = when {
                pageBottom > 0 -> 0
                editing -> navigation
                else -> navigationHeight + bottomMargin
            }
            preview.bottomClearance = clearance
            scrolls.forEach {
                if (it.paddingBottom != clearance) {
                    it.clipToPadding = false
                    it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, clearance)
                }
            }
        }
        host.addView(ComposeView(this).apply {
            id = R.id.miuixNavigationHost
            setContent {
                MiuixNavigation(pages, destinations, currentTab, showNavigation, bottomMargin, tabSwipePosition,
                    onHeightChanged = {
                        navigationHeight = it
                        updateClearance()
                    },
                    onSelect = { selectTab(it) })
            }
        }, FrameLayout.LayoutParams(-1, -1))
        ViewCompat.setWindowInsetsAnimationCallback(host, object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                if (animation.typeMask and imeType != 0) {
                    imeAnimations.add(animation)
                    // The regular insets listener receives the end state before the IME moves.
                    animatedImeBottom = animatedImeBottom ?: pages.paddingBottom
                }
            }

            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat {
                if (imeAnimations.isNotEmpty()) {
                    animatedImeBottom = insets.getInsets(imeType).bottom
                    updateClearance()
                }
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (imeAnimations.remove(animation) && imeAnimations.isEmpty()) {
                    animatedImeBottom = null
                    updateClearance()
                }
            }
        })
        ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets ->
            appliedInsets = insets
            updateClearance()
            insets
        }
        host.viewTreeObserver.addOnGlobalLayoutListener { updateClearance() }
    }

    private fun toggleKeyboardTest() {
        // Resolve from the activity, not the ImageButton's apply receiver.
        val input = findViewById<AppCompatEditText>(R.id.keyboardTestInput)
        val ime = getSystemService(InputMethodManager::class.java)
        if (!testSpring.isRunning && testRow.visibility == View.VISIBLE) testFullHeight = testRow.height
        testSpring.stop()
        testOpen = !testOpen
        if (testOpen) {
            if (testRow.visibility != View.VISIBLE) {
                testRow.layoutParams = testRow.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
                val width = (testRow.parent as View).width - (testRow.layoutParams as ViewGroup.MarginLayoutParams).let { it.leftMargin + it.rightMargin }
                testRow.measure(
                    View.MeasureSpec.makeMeasureSpec(width.coerceAtLeast(0), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                testFullHeight = testRow.measuredHeight
                testRow.layoutParams = testRow.layoutParams.apply { height = 0 }
                testRow.alpha = 0f
                testRow.visibility = View.VISIBLE
            } else if (testFullHeight == 0) {
                testFullHeight = testRow.height
            }
            input.requestFocus()
            input.post {
                if (testOpen && input.isShown && input.hasFocus()) {
                    ime?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        } else {
            if (testFullHeight == 0) testFullHeight = testRow.height
            ime?.hideSoftInputFromWindow(input.windowToken, 0)
            input.clearFocus()
        }
        testSpring.onEnd = {
            if (testOpen) {
                testRow.layoutParams = testRow.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            } else {
                testRow.visibility = View.GONE
                testRow.layoutParams = testRow.layoutParams.apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
            }
        }
        testSpring.start(testProgress, if (testOpen) 1f else 0f)
    }

    private fun buildNavigation(bar: FrameLayout) {
        val row = bar.findViewById<LinearLayout>(R.id.navTabs)
        navIndicator = bar.findViewById(R.id.navIndicator)
        val iconSize = kit.dimen(R.dimen.nav_icon_size)
        val verticalPadding = kit.dimen(R.dimen.space_sm)
        tabs.forEachIndexed { index, tab ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = kit.dimen(R.dimen.nav_min_height)
                setPadding(0, verticalPadding, 0, verticalPadding)
                isClickable = true
                isFocusable = true
                contentDescription = tab.label
                background = kit.selectableBackground()
                setOnClickListener {
                    if (currentTab != index) SettingsKit.tickHaptic(it)
                    selectTab(index)
                }
            }
            val icon = ImageView(this).apply {
                setImageResource(tab.icon)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            item.addView(icon, LinearLayout.LayoutParams(iconSize, iconSize))
            val label = kit.resourceLabel(tab.label, R.dimen.nav_label_size, R.color.text_secondary).apply {
                setPadding(0, kit.dimen(R.dimen.space_xs), 0, 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            item.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            navItems += NavItem(item, icon, label)
        }
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionNavIndicator(animate = false) }
    }

    private fun positionNavIndicator(animate: Boolean) {
        val tab = navItems[currentTab].root
        if (tab.width == 0 || navIndicator.width == 0) return
        val target = tab.left + (tab.width - navIndicator.width) / 2f - navIndicator.left
        if (target == indicatorTarget) return
        indicatorTarget = target
        if (animate) {
            indicatorSpring.start(navIndicator.translationX, target)
        } else {
            indicatorSpring.stop()
            navIndicator.translationX = target
        }
    }

    private fun selectTab(index: Int, animate: Boolean = true) {
        val previous = currentTab
        currentTab = index.coerceIn(0, tabs.lastIndex)
        if (kit.miuiX && testRow.parent !== pageContents[currentTab]) {
            (testRow.parent as ViewGroup).removeView(testRow)
            pageContents[currentTab].addView(testRow, 1, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = kit.dimen(R.dimen.space_md)
            })
        }
        if (currentTab != TAB_APPEARANCE) appearancePage.closePanel()
        tabs.forEachIndexed { i, tab ->
            val show = i == currentTab
            tab.page.visibility = if (show) View.VISIBLE else View.GONE
            if (show && animate && previous != currentTab && ValueAnimator.areAnimatorsEnabled()) {
                tab.page.animate().cancel()
                tab.page.alpha = 0f
                if (kit.miuiX) {
                    val direction = if (currentTab > previous) 1 else -1
                    tab.page.translationX = kit.dp(12).toFloat() * direction
                }
                tab.page.animate().alpha(1f).translationX(0f).setDuration(if (kit.miuiX) 210L else 150L).start()
            }
        }
        navItems.forEachIndexed { i, item ->
            val selected = i == currentTab
            val tint = getColor(if (selected) R.color.primary else R.color.text_secondary)
            item.icon.imageTintList = ColorStateList.valueOf(tint)
            item.label.setTextColor(tint)
            item.label.typeface = if (selected) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.DEFAULT
            item.root.isSelected = selected
        }
        if (!kit.miuiX) positionNavIndicator(animate && previous != currentTab)
        backToHome.isEnabled = currentTab != TAB_HOME
    }

    // ------------------------------------------------------------- home

    private fun buildHome(root: LinearLayout) {
        if (kit.miuiX) {
            root.addView(ComposeView(this).apply {
                setContent { ManagerTheme { OverviewDashboard(overviewStatus, prefs, ::selectOverviewTab) } }
            })
        } else buildClassicStatus(root)
        buildHomeSettings(root)
    }

    private fun selectOverviewTab(index: Int) = selectTab(index)

    private fun buildClassicStatus(root: LinearLayout) {
        statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = kit.dimen(R.dimen.space_lg)
            setPadding(pad, pad + kit.dp(4), pad, pad)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this)
        titleRow.addView(statusDot, LinearLayout.LayoutParams(kit.dp(12), kit.dp(12)))
        statusTitle = kit.label("", if (kit.miuiX) 22f else 17f, R.color.text_primary, bold = true).apply {
            setPadding(kit.dimen(R.dimen.space_sm), 0, 0, 0)
            ViewCompat.setAccessibilityHeading(this, true)
        }
        titleRow.addView(statusTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        statusCard.addView(titleRow)
        statusDesc = kit.label("", 13f, R.color.text_secondary).apply {
            setPadding(0, kit.dp(6), 0, 0)
            setLineSpacing(kit.dp(2).toFloat(), 1f)
        }
        statusCard.addView(statusDesc)
        val restart = Button(this).apply {
            text = "重启输入法"
            textSize = 14f
            isAllCaps = false
            setTextColor(getColor(R.color.on_primary))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setBackgroundResource(R.drawable.bg_button_primary)
            stateListAnimator = null
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnClickListener { restartInputMethod() }
        }
        restartButtons += restart
        statusCard.addView(restart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = kit.dimen(R.dimen.space_lg)
        })
        root.addView(statusCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = kit.dimen(R.dimen.space_sm)
        })

    }

    private fun buildHomeSettings(root: LinearLayout) {
        val launcherAlias = ComponentName(this, "$packageName.ui.LauncherAlias")
        kit.group(root, "模块设置", listOfNotNull(
            if (kit.miuiX) kit.navRow("重启输入法", R.drawable.ic_restart) { restartInputMethod() }
                .also { restartButtons += it } else null,
            kit.switchRow("自动修复旧版模块缓存", prefs.getBoolean(ModuleReload.KEY, false),
                iconRes = if (kit.miuiX) R.drawable.ic_restart else null,
                summary = "优先使用 Root，框架拒绝时使用本机无线调试。修复后重启输入法和剪贴板") { enabled ->
                prefs.edit().putBoolean(ModuleReload.KEY, enabled).apply()
                checkModuleUpdate()
            }.view,
            if (Build.VERSION.SDK_INT >= 30) kit.navRow("本机无线调试配对", R.drawable.ic_restart,
                summary = if (LocalDebug.paired(this)) "已配对 · 管理连接端口或删除密钥" else "使用手机系统配对码，无需电脑") {
                showLocalPairing(kit)
            } else null,
            kit.choiceRow("界面风格", R.drawable.ic_nav_palette, "选择应用的界面风格",
                listOf("Miuix", "原版"), { if (MiuiXStyle.enabled(this)) 0 else 1 }) { index ->
                if ((index == 0) != kit.miuiX) {
                    MiuiXStyle.setEnabled(this, index == 0)
                    recreate()
                }
            },
            if (kit.miuiX) kit.navRow("主题设置", R.drawable.ic_nav_palette, summary = "颜色、导航栏和返回手势") {
                startActivity(Intent(this, ManagerThemeActivity::class.java))
            } else null,
            kit.switchRow("启动动画", prefs.getBoolean(ConfigManager.KEY_SPLASH_ANIMATION, true),
                iconRes = if (kit.miuiX) R.drawable.ic_open_in_full else null, summary = "打开设置时播放启动动画") { checked ->
                prefs.edit().putBoolean(ConfigManager.KEY_SPLASH_ANIMATION, checked).apply()
            }.view,
            // Component state, not a preference: the launcher reads it directly.
            kit.switchRow("隐藏桌面图标",
                packageManager.getComponentEnabledSetting(launcherAlias) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                iconRes = if (kit.miuiX) R.drawable.ic_nav_home else null,
                detail = SettingsKit.Detail("隐藏后，可从 LSPosed 管理器的模块列表打开设置。")
            ) { hide ->
                packageManager.setComponentEnabledSetting(
                    launcherAlias,
                    if (hide) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                Toast.makeText(
                    this,
                    if (hide) "已隐藏桌面图标，可在 LSPosed 管理器的模块列表中进入" else "已恢复桌面图标",
                    Toast.LENGTH_SHORT
                ).show()
            }.view,
            kit.navRow("输入法与外观诊断", R.drawable.ic_bug) {
                startActivity(Intent(this, io.mo.xatype.diagnostics.DiagnosticsActivity::class.java))
            }
        ))

        updateValue = kit.rowValue("")
        kit.group(root, "版本更新", listOf(
            kit.navRow("检查更新", if (kit.miuiX) R.drawable.ic_shape_import else null, value = updateValue) {
                val available = updater.available()
                if (available != null) updater.show(available) else updater.check(manual = true)
            },
            kit.switchRow("打开设置时自动检查更新", updater.autoCheck,
                iconRes = if (kit.miuiX) R.drawable.ic_shape_restore else null, summary = "在应用启动后检查是否有新版本") { checked ->
                updater.autoCheck = checked
                if (checked) updater.maybeAutoCheck()
            }.view
        ))
    }

    private fun refreshUpdate() {
        if (!::updateValue.isInitialized) return
        updateValue.text = updater.available()?.let { "可更新至 ${it.tag}" } ?: BuildConfig.VERSION_NAME
    }

    private fun checkModuleUpdate() {
        RepairRequest.cancel()
        reloadJob?.cancel()
        reloadMessage = null
        refreshStatus()
        if (!prefs.getBoolean(ModuleReload.KEY, false) || !needsReload) return
        reloadJob = lifecycleScope.launch {
            reloadMessage = "正在检查 LSPosed 加载的模块版本…"
            refreshStatus()
            reloadMessage = ModuleReload.retry(applicationContext) {
                // HyperOS can reuse the same IME window token on recreate(). Open a
                // fresh settings window so it binds the force-stopped input service.
                if (!isFinishing && !isDestroyed && hasWindowFocus()) {
                    startActivity(Intent(this@MainActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
            }
            refreshStatus()
        }
    }

    private var needsReload = false

    private fun refreshStatus() {
        needsReload = false
        val targetPkg = "com.xiaomi.type"
        val status: OverviewStatus
        try {
            val pkgInfo = packageManager.getPackageInfo(targetPkg, 0)
            val versionName = pkgInfo.versionName ?: "Unknown"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val adaptation = adaptationSummary(versionCode)
            if (!needsReload) RepairRequest.cancel()
            val detail = if (needsReload) reloadMessage ?: adaptation.first else adaptation.first
            status = OverviewStatus(adaptation.second, "$versionName ($versionCode)", detail)
        } catch (_: PackageManager.NameNotFoundException) {
            val missing = OverviewStatus(false, null, "请安装超级小爱输入法（com.xiaomi.type）")
            displayStatus(missing)
            return
        }
        displayStatus(status)
    }

    private fun displayStatus(status: OverviewStatus) {
        if (kit.miuiX) {
            overviewStatus = status
            return
        }
        val ready = status.ready
        statusTitle.text = when {
            ready -> "模块已生效"
            status.inputVersion != null -> "小爱输入法已安装"
            else -> "未检测到超级小爱输入法"
        }
        statusDesc.text = listOfNotNull(status.inputVersion?.let { "输入法 $it" }, status.detail).joinToString("\n")
        statusDot.setBackgroundResource(if (ready) R.drawable.dot_active else R.drawable.dot_inactive)
        statusCard.background = GradientDrawable().apply {
            cornerRadius = resources.getDimension(R.dimen.radius_card)
            setColor(getColor(if (ready) R.color.status_active_container else R.color.status_inactive_container))
        }
    }

    /** Returns any outstanding adaptation issue and whether the module is ready. */
    private fun adaptationSummary(imeVersionCode: Long): Pair<String?, Boolean> {
        fun report(pkg: String) = reports.getString(pkg, null)
            ?.let { runCatching { JSONObject(it) }.getOrNull() }

        val stamp = AdaptationStatus.moduleStamp(BuildConfig.VERSION_CODE, applicationInfo.sourceDir)
        fun pending(label: String, json: JSONObject?): Pair<String, Boolean> {
            needsReload = true
            return AdaptationStatus.pendingMessage(label, json?.optString(AdaptationStatus.EXTRA_MODULE_STAMP),
                BuildConfig.VERSION_CODE) to false
        }
        val ime = report(AdaptationStatus.IME_PACKAGE)
        if (ime == null || ime.optString(AdaptationStatus.EXTRA_MODULE_STAMP) != stamp) {
            return pending("输入法", ime)
        }
        if (ime.optLong(AdaptationStatus.EXTRA_VERSION_CODE) != imeVersionCode) {
            return "输入法已更新，重启输入法后重新适配" to false
        }

        val phrase = report(AdaptationStatus.PHRASE_PACKAGE)
        val phraseVersion = runCatching {
            @Suppress("DEPRECATION")
            val info = packageManager.getPackageInfo(AdaptationStatus.PHRASE_PACKAGE, 0)
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        }.getOrNull()
        if (phraseVersion != null) {
            if (phrase == null || phrase.optString(AdaptationStatus.EXTRA_MODULE_STAMP) != stamp) {
                return pending("剪贴板", phrase)
            }
            if (phrase.optLong(AdaptationStatus.EXTRA_VERSION_CODE) != phraseVersion) {
                return "剪贴板已更新，重启输入法后重新适配" to false
            }
        }
        val reports = listOfNotNull(ime, phrase.takeIf { phraseVersion != null })
        if (reports.any { it.optString(AdaptationStatus.EXTRA_SOURCE) == "UNAVAILABLE" }) {
            return "自适配未能运行，已回退到内置适配" to false
        }
        val missing = reports.flatMap { json ->
            val keys = json.optJSONArray(AdaptationStatus.EXTRA_MISSING) ?: JSONArray()
            List(keys.length()) { keys.getString(it) }
        }
        return if (missing.isEmpty()) {
            null to true
        } else {
            "尚未适配或安装失败：" + AdaptationStatus.featureNames(missing).joinToString("、") to false
        }
    }

    // ----------------------------------------------------------- purify

    private fun buildPurify(root: LinearLayout) {
        FeatureCatalog.purifyGroups.forEachIndexed { index, (title, features) ->
            kit.group(root, title, features.map { featureSwitch(it).view }, first = index == 0)
        }
    }

    // --------------------------------------------------------- keyboard

    private fun buildKeyboard(root: LinearLayout) {
        // Key shortcuts are independent of experimental keyboards and appearance.
        kit.group(root, "输入增强", listOf(
            featureSwitch(FeatureCatalog.keyboardShortcuts).view,
            kit.choiceRow("长按删除速度", R.drawable.ic_nav_keyboard, null,
                listOf("慢", "默认", "快"), { prefs.getInt(ConfigManager.KEY_DELETE_SPEED, 1).coerceIn(0, 2) }) {
                prefs.edit().putInt(ConfigManager.KEY_DELETE_SPEED, it).apply()
            },
            featureSwitch(FeatureCatalog.backspaceSwipeClear).view,
            featureSwitch(FeatureCatalog.textEditPanel).view,
            kit.navRow("自定义快捷键", R.drawable.ic_nav_keyboard) {
                startActivity(Intent(this, ShortcutKeysActivity::class.java))
            },
            shortcutLabelRow(),
            kit.navRow("个人字典", R.drawable.ic_text_fields) {
                startActivity(Intent(this, PersonalDictionaryActivity::class.java))
            },
            handwritingRow(),
            featureSwitch(FeatureCatalog.disableEnglishAutoSpace).view,
            featureSwitch(FeatureCatalog.disableEnglishPrediction).view,
            featureSwitch(FeatureCatalog.inlinePinyin).view,
            featureSwitch(FeatureCatalog.fuzzyPinyin).view,
            featureSwitch(FeatureCatalog.emojiCandidates).view,
            predictionModeRow()
        ), first = true)

        kit.group(root, "按键反馈", listOf(keyboardHapticsRow()))

        kit.group(root, "尺寸与布局", listOf(
            kit.navRow(getString(R.string.key_positions_title), R.drawable.ic_nav_keyboard) {
                startActivity(Intent(this, KeyboardPositionsActivity::class.java))
            },
            featureSwitch(FeatureCatalog.hideKeyHints).view,
            featureSwitch(FeatureCatalog.wechatQwerty).view,
            featureSwitch(FeatureCatalog.qwertyNumberRow).view,
            featureSwitch(FeatureCatalog.tabletQwerty).view,
            featureSwitch(FeatureCatalog.landscapeSplit).view,
            featureSwitch(FeatureCatalog.keyboardHeight).view,
            featureSwitch(FeatureCatalog.matchExpandedCandidateTextSize).view,
            toolbarHeightRow(),
            bottomSpacingRow()
        ))

        kit.group(root, "输入方案", listOf(
            featureSwitch(FeatureCatalog.t9Shuangpin).view,
            t9ShuangpinSchemeRow(),
            kit.navRow("形码输入", R.drawable.ic_text_fields) {
                startActivity(Intent(this, ShapeInputActivity::class.java))
            },
            kit.navRow("18 键键盘", R.drawable.ic_nav_keyboard) {
                startActivity(Intent(this, Keyboard18Activity::class.java))
            },
            kit.navRow("14 键键盘", R.drawable.ic_nav_keyboard) {
                startActivity(Intent(this, Keyboard18Activity::class.java)
                    .putExtra(Keyboard18Activity.EXTRA_LAYOUT, Keyboard18Activity.LAYOUT_14))
            },
            kit.navRow("在线词库", R.drawable.ic_shape_import) {
                startActivity(Intent(this, OnlineDictActivity::class.java))
            },
            kit.navRow("记忆词库迁移", R.drawable.ic_shape_import, summary = "查看小爱词库，或从微信、搜狗、豆包、百度、讯飞和手心导入") {
                startActivity(Intent(this, DictionaryMigrationActivity::class.java))
            }
        ))
    }

    private fun keyboardHapticsRow(): View {
        val modes = KeyboardHaptics.Mode.entries
        fun selected() = ConfigManager.keyboardHapticsMode(prefs)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(settingSlider("振动强度", KeyboardHaptics.AMPLITUDE_RANGE,
                prefs.getInt(ConfigManager.KEY_HAPTIC_AMPLITUDE, KeyboardHaptics.DEFAULT_AMPLITUDE),
                "单次按键振动的马达振幅", { "${(it * 100 + 127) / 255}%" }, tickStep = 51,
                onCommit = { previewKeyboardHaptics() }) {
                prefs.edit().putInt(ConfigManager.KEY_HAPTIC_AMPLITUDE, it).apply()
            })
            addView(settingSlider("振动时长", KeyboardHaptics.DURATION_RANGE_MS,
                prefs.getInt(ConfigManager.KEY_HAPTIC_DURATION, KeyboardHaptics.DEFAULT_DURATION_MS),
                "单次按键振动的持续时间", { "$it ms" }, tickStep = 5,
                onCommit = { previewKeyboardHaptics() }) {
                prefs.edit().putInt(ConfigManager.KEY_HAPTIC_DURATION, it).apply()
            })
            addView(kit.navRow("试振", R.drawable.ic_nav_keyboard) { previewKeyboardHaptics(showUnavailable = true) })
        }
        val panel = HapticControlsPanel(this, selected() == KeyboardHaptics.Mode.ONE_SHOT).apply {
            addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val choice = kit.choiceRow("振动加强", R.drawable.ic_nav_keyboard, null,
            modes.map { it.title }, { selected().ordinal }) { index ->
            val previous = selected()
            val next = modes[index]
            if (next != previous) {
                prefs.edit().putString(ConfigManager.KEY_KEYBOARD_HAPTICS_MODE, next.name).apply()
                panel.setExpanded(next == KeyboardHaptics.Mode.ONE_SHOT)
                if (previous == KeyboardHaptics.Mode.NATIVE_200 || next == KeyboardHaptics.Mode.NATIVE_200) {
                    markRestartNeeded()
                }
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(choice)
            addView(panel)
        }
    }

    /** The controls keep their natural height while their visible area expands. */
    private class HapticControlsPanel(context: Context, private var expanded: Boolean) : FrameLayout(context) {
        private var progress = if (expanded) 1f else 0f
        private val spring = SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING,
            precision = 0.005f, onUpdate = ::showProgress).apply {
            onEnd = { if (!expanded) visibility = View.GONE }
        }

        init {
            visibility = if (expanded) View.VISIBLE else View.GONE
        }

        fun setExpanded(next: Boolean) {
            if (expanded == next) return
            expanded = next
            if (next) {
                alpha = progress
                visibility = View.VISIBLE
            }
            importantForAccessibility = if (next) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            spring.start(progress, if (next) 1f else 0f)
        }

        private fun showProgress(value: Float) {
            progress = value.coerceIn(0f, 1f)
            alpha = progress
            requestLayout()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (progress < 1f) {
                setMeasuredDimension(measuredWidthAndState,
                    resolveSize((measuredHeight * progress).roundToInt(), heightMeasureSpec))
            }
        }

        override fun onDetachedFromWindow() {
            spring.stop()
            showProgress(if (expanded) 1f else 0f)
            visibility = if (expanded) View.VISIBLE else View.GONE
            super.onDetachedFromWindow()
        }
    }

    private fun previewKeyboardHaptics(showUnavailable: Boolean = false) {
        val played = runCatching {
            KeyboardHaptics.playOneShot(this,
                prefs.getInt(ConfigManager.KEY_HAPTIC_AMPLITUDE, KeyboardHaptics.DEFAULT_AMPLITUDE),
                prefs.getInt(ConfigManager.KEY_HAPTIC_DURATION, KeyboardHaptics.DEFAULT_DURATION_MS))
        }.getOrDefault(false)
        if (!played && showUnavailable) Toast.makeText(this, "当前设备无法试振", Toast.LENGTH_SHORT).show()
    }

    private fun predictionModeRow(): View {
        val modes = PredictionMode.entries
        fun selected() = PredictionMode.resolve(prefs.getString(ConfigManager.KEY_PREDICTION_MODE, null))
        return kit.choiceRow("上屏后联想", R.drawable.ic_text_fields, "选择文字上屏后的联想方式",
            modes.map { it.title }, { selected().ordinal }) { index ->
            if (modes[index] != selected()) {
                prefs.edit().putString(ConfigManager.KEY_PREDICTION_MODE, modes[index].name).apply()
                markRestartNeeded()
            }
        }
    }

    private fun t9ShuangpinSchemeRow(): View {
        val schemes = T9ShuangpinScheme.entries
        fun selected() = T9ShuangpinScheme.resolve(
            prefs.getString(ConfigManager.KEY_T9_SHUANGPIN_SCHEME, null))
        return kit.choiceRow("九键双拼方案", R.drawable.ic_nav_keyboard, "选择九键键盘使用的双拼方案",
            schemes.map { it.title }, { schemes.indexOf(selected()) }) { index ->
            val scheme = schemes[index]
            if (scheme != selected()) {
                prefs.edit().putString(ConfigManager.KEY_T9_SHUANGPIN_SCHEME, scheme.name).apply()
                markRestartNeeded()
            }
        }
    }

    private fun toolbarHeightRow(): View {
        val range = ConfigManager.TOOLBAR_HEIGHT_RANGE
        return featureControls(FeatureCatalog.toolbarHeight,
            settingSlider("高度", range,
                prefs.getInt(ConfigManager.KEY_TOOLBAR_HEIGHT, ConfigManager.TOOLBAR_HEIGHT_DEFAULT),
                "顶部功能栏高度（dp）", { "$it dp" }, tickStep = 4) {
                prefs.edit().putInt(ConfigManager.KEY_TOOLBAR_HEIGHT, it).apply()
            }
        )
    }

    private fun bottomSpacingRow(): View =
        featureControls(FeatureCatalog.bottomSpacing,
            settingSlider("间距", 0..100, prefs.getInt(ConfigManager.KEY_BOTTOM_SPACING, 0),
                "键盘底部间距（dp）", { "$it dp" }, tickStep = 10) {
                prefs.edit().putInt(ConfigManager.KEY_BOTTOM_SPACING, it).apply()
            }
        )

    private fun featureSwitch(feature: Feature, onChange: ((Boolean) -> Unit)? = null) =
        prefSwitch(feature.key, feature.title, feature.detail, onChange = onChange)

    private fun featureControls(feature: Feature, vararg controls: View): View {
        val children = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            controls.forEach { addView(it) }
        }
        val toggle = featureSwitch(feature) { checked ->
            children.visibility = if (checked) View.VISIBLE else View.GONE
        }
        children.visibility = if (toggle.switch.isChecked) View.VISIBLE else View.GONE
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toggle.view)
            addView(children)
        }
    }

    private val editShortcutLabel = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) markRestartNeeded()
    }

    private fun shortcutLabelRow(): View = if (kit.miuiX) {
        featureControls(FeatureCatalog.shortcutLabels, kit.navRow("按键文字", R.drawable.ic_text_fields,
            summary = "预览文字大小和位置") {
            editShortcutLabel.launch(Intent(this, ShortcutLabelActivity::class.java))
        })
    } else featureControls(FeatureCatalog.shortcutLabels,
        settingSlider("文字大小", 8..20,
            prefs.getInt(ConfigManager.KEY_SHORTCUT_LABEL_SIZE, 11),
            "快捷操作文字大小（sp）", { "$it sp" }) { size ->
            prefs.edit().putInt(ConfigManager.KEY_SHORTCUT_LABEL_SIZE, size).apply()
        },
        settingSlider("水平位置", -40..40,
            prefs.getInt(ConfigManager.KEY_SHORTCUT_LABEL_X, 0),
            "快捷操作文字水平位置，负值向左", ::labelOffset) { x ->
            prefs.edit().putInt(ConfigManager.KEY_SHORTCUT_LABEL_X, x).apply()
        },
        settingSlider("垂直位置", -40..40,
            prefs.getInt(ConfigManager.KEY_SHORTCUT_LABEL_Y, -2),
            "快捷操作文字垂直位置，负值向上", ::labelOffset) { y ->
            prefs.edit().putInt(ConfigManager.KEY_SHORTCUT_LABEL_Y, y).apply()
        }
    )

    private fun handwritingRow(): View = featureControls(FeatureCatalog.keyboardHandwriting,
        settingSlider("上滑起笔距离", ConfigManager.HANDWRITING_UP_DISTANCE_RANGE,
            prefs.getInt(ConfigManager.KEY_HANDWRITING_UP_DISTANCE, ConfigManager.HANDWRITING_UP_DISTANCE_DEFAULT),
            "上滑起笔距离（dp）", { "$it dp" }) { distance ->
            prefs.edit().putInt(ConfigManager.KEY_HANDWRITING_UP_DISTANCE, distance).apply()
        },
        settingSlider("左右起笔距离", ConfigManager.HANDWRITING_SIDE_DISTANCE_RANGE,
            prefs.getInt(ConfigManager.KEY_HANDWRITING_SIDE_DISTANCE, ConfigManager.HANDWRITING_SIDE_DISTANCE_DEFAULT),
            "左右起笔距离（dp）", { "$it dp" }) { distance ->
            prefs.edit().putInt(ConfigManager.KEY_HANDWRITING_SIDE_DISTANCE, distance).apply()
        }
    )

    private fun labelOffset(value: Int) = when {
        value == 0 -> "居中"
        value > 0 -> "+$value dp"
        else -> "$value dp"
    }

    private fun settingSlider(
        title: String,
        range: IntRange,
        initial: Int,
        description: String,
        format: (Int) -> String,
        tickStep: Int = 8,
        onCommit: () -> Unit = ::markRestartNeeded,
        save: (Int) -> Unit
    ): View {
        if (kit.miuiX) {
            var lastTick = (initial.coerceIn(range) - range.first) / tickStep
            return settingsSliderView(this, title, range, initial, format, description, onCommit) { value ->
                save(value)
                val tick = (value - range.first) / tickStep
                if (tick != lastTick) SettingsKit.tickHaptic(window.decorView)
                lastTick = tick
            }.apply {
                val side = kit.dimen(R.dimen.settings_row_padding)
                setPadding(side, 0, side, 0)
            }
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = kit.dimen(R.dimen.settings_row_padding)
            setPadding(pad, kit.dimen(R.dimen.space_sm), pad, 0)
        }
        head.addView(kit.label(title, 14f, R.color.text_primary),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val currentValue = format(initial.coerceIn(range))
        val value = kit.rowValue(currentValue)
        head.addView(value)
        column.addView(head)
        val seek = kit.seekBar(range.last - range.first,
            (initial - range.first).coerceIn(0, range.last - range.first), description)
        ViewCompat.setStateDescription(seek, currentValue)
        head.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pad = kit.dimen(R.dimen.settings_row_padding)
            setPadding(pad - kit.dp(8), 0, pad, 0)
        }
        body.addView(seek, LinearLayout.LayoutParams(0, kit.dimen(R.dimen.settings_touch_height), 1f))
        column.addView(body)
        var lastTick = seek.progress / tickStep
        var trackingTouch = false
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                val current = range.first + progress
                val formatted = format(current)
                value.text = formatted
                ViewCompat.setStateDescription(seekBar, formatted)
                if (!fromUser) return
                save(current)
                if (!trackingTouch) onCommit()
                if (progress / tickStep != lastTick) {
                    lastTick = progress / tickStep
                    SettingsKit.tickHaptic(seekBar)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                trackingTouch = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                trackingTouch = false
                onCommit()
            }
        })
        return column
    }

    /** A switch bound to a boolean preference that defaults to off. */
    private fun prefSwitch(
        key: String,
        title: String,
        detail: SettingsKit.Detail? = null,
        needsRestart: Boolean = true,
        icon: Int? = null,
        onChange: ((Boolean) -> Unit)? = null
    ): SettingsKit.SwitchRow = kit.switchRow(title, prefs.getBoolean(key, false),
        iconRes = if (kit.miuiX) icon else null, detail = detail) { checked ->
        prefs.edit().putBoolean(key, checked).apply()
        if (key == ConfigManager.KEY_SCREENSHOT_CLIPBOARD) {
            contentResolver.notifyChange(ConfigManager.SCREENSHOT_CONFIG_URI, null)
        }
        onChange?.invoke(checked)
        if (needsRestart && key != ConfigManager.KEY_SCREENSHOT_CLIPBOARD) markRestartNeeded()
    }

    private companion object {
        const val STATE_TEST_OPEN = "miui_keyboard_test_open"
        const val STATE_TAB = "main_tab"
        const val STATE_RESTART_PENDING = "restart_pending"
        const val TAB_HOME = 0
        const val TAB_PURIFY = 1
        const val TAB_KEYBOARD = 2
        const val TAB_APPEARANCE = 3
    }
}
