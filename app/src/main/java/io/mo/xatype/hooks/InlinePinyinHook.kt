package io.mo.xatype.hooks

import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.BoringLayout
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristic
import android.text.TextPaint
import android.text.style.UnderlineSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.InlinePinyinLogic
import io.mo.xatype.keyboard.InlinePinyinRelay
import io.mo.xatype.util.XposedUtils
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicLong

/**
 * iPhone-style inline pinyin composing for the Super XiaoAi IME, ported from
 * xiaoai-inline-pinyin (InlineModule.java).
 *
 * Mechanism: the candidate strip shows the raw pinyin; Compose still measures
 * and lays it out through Paint/Layout before drawing. When that text is
 * recognised as a continuous pinyin string, it is mirrored into the target
 * editor via InputConnection.setComposingText(), so it shows underlined in
 * the input box and is replaced by the committed hanzi. If the host ever
 * composes by itself, this hook stands down for the session instead of
 * fighting it.
 *
 * Safety: every hook is installed and executed inside try-catch with
 * protective exception mode, and the feature is inert unless
 * [ConfigManager.isInlinePinyinEnabled] is on.
 */
object InlinePinyinHook {
    private const val TARGET_PACKAGE = "com.xiaomi.type"
    private const val CH_DRAW = 0
    private const val CH_MEASURE = 1
    private const val CH_LAYOUT = 2

    private val INT = Int::class.javaPrimitiveType!!
    private val FLOAT = Float::class.javaPrimitiveType!!
    private val BOOLEAN = Boolean::class.javaPrimitiveType!!

    private val LOCK = Any()
    private val syncSeq = AtomicLong()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ourCall = ThreadLocal<Boolean>()
    private val hookedIcClasses = HashSet<Class<*>>()
    private val hookStatus = StringBuilder()
    private val tracker = InlinePinyinLogic.SequenceTracker()

    @Volatile private var module: XposedInterface? = null
    @Volatile private var appContext: Application? = null
    @Volatile private var serviceRef: WeakReference<InputMethodService>? = null
    @Volatile private var sessionEligible = false
    @Volatile private var hostComposing = false
    @Volatile private var sessionGen = 0L
    @Volatile private var observerRegistered = false
    @Volatile private var diagSubtype = "?"

    // Guarded by LOCK.
    private var lastEditorPkg: String? = null
    private var lastInputType = 0
    private var ourComposing = ""
    private var lastPinyin = ""
    private var lastPinyinAt = 0L
    private var lastCommitAt = 0L
    private var commitSeq = 0L
    private var clearToken = 0
    private var composingViewRef: WeakReference<View>? = null

    fun install(module: XposedInterface, @Suppress("UNUSED_PARAMETER") loader: ClassLoader) {
        this.module = module
        hookApplication(module)
        hookLifecycle(module)
        hookTextView(module)
        hookDrawText(module)
        hookLayoutAndMeasure(module)
        hookInputConnection(module)
        XposedUtils.log(module, "[InlinePinyin] Hooks installed: ${hookStatus.toString().trim()}")
    }

    // ------------------------------------------------------------------
    // Hook installation (each hook independent, fail-open)
    // ------------------------------------------------------------------

    private fun recordHook(name: String, result: String) {
        synchronized(hookStatus) { hookStatus.append(name).append('=').append(result).append(' ') }
    }

    private fun installExecutable(
        module: XposedInterface,
        executable: Executable,
        name: String,
        hooker: XposedInterface.Hooker
    ) {
        try {
            module.hook(executable)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            recordHook(name, "ok")
        } catch (t: Throwable) {
            recordHook(name, "FAIL:${t.javaClass.simpleName}")
            XposedUtils.logWarn(module, "[InlinePinyin] hook skipped $name: ${t.javaClass.simpleName}")
        }
    }

    private fun hookByName(
        module: XposedInterface,
        cls: Class<*>,
        name: String,
        hooker: XposedInterface.Hooker,
        vararg params: Class<*>
    ) {
        val tag = "${cls.simpleName}.$name/${params.size}"
        val method = try { cls.getDeclaredMethod(name, *params) } catch (_: Throwable) { null }
        if (method == null) {
            recordHook(tag, "MISSING")
            return
        }
        installExecutable(module, method, tag, hooker)
    }

    private fun inOurCall(): Boolean = ourCall.get() == true

    private fun debugEvent(message: () -> String) {
        val m = module ?: return
        XposedUtils.logDebug(m, message)
    }

    private fun hookApplication(module: XposedInterface) {
        val onCreate = XposedUtils.findMethodExact(
            Instrumentation::class.java,
            "callApplicationOnCreate",
            Application::class.java
        )
        if (onCreate == null) {
            recordHook("Instrumentation.callApplicationOnCreate", "MISSING")
            return
        }
        installExecutable(module, onCreate, "Instrumentation.callApplicationOnCreate") { chain ->
            val result = chain.proceed()
            try {
                (chain.args.getOrNull(0) as? Application)?.let { app ->
                    appContext = app
                    ConfigManager.syncFromProvider(app)
                }
            } catch (_: Throwable) {
            }
            result
        }
    }

    private fun hookLifecycle(module: XposedInterface) {
        hookByName(module, InputMethodService::class.java, "onStartInput", { chain ->
            val result = chain.proceed()
            try {
                (chain.thisObject as? InputMethodService)?.let { service ->
                    onSessionStart(service, chain.args.getOrNull(0) as? EditorInfo, true)
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, EditorInfo::class.java, BOOLEAN)

        hookByName(module, InputMethodService::class.java, "onStartInputView", { chain ->
            val result = chain.proceed()
            try {
                (chain.thisObject as? InputMethodService)?.let { service ->
                    onSessionStart(service, chain.args.getOrNull(0) as? EditorInfo, false)
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, EditorInfo::class.java, BOOLEAN)

        hookByName(module, InputMethodService::class.java, "onFinishInputView", { chain ->
            try {
                onSessionEnd()
            } catch (_: Throwable) {
            }
            chain.proceed()
        }, BOOLEAN)

        hookByName(module, InputMethodService::class.java, "onFinishInput", { chain ->
            try {
                onSessionEnd()
            } catch (_: Throwable) {
            }
            chain.proceed()
        })

        hookByName(module, InputMethodService::class.java, "onCurrentInputMethodSubtypeChanged", { chain ->
            val result = chain.proceed()
            try {
                (chain.thisObject as? InputMethodService)?.let(::onSubtypeChanged)
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, InputMethodSubtype::class.java)
    }

    private fun hookTextView(module: XposedInterface) {
        hookByName(module, TextView::class.java, "setText", { chain ->
            val result = chain.proceed()
            try {
                val view = chain.thisObject as? TextView
                val text = chain.args.getOrNull(0) as? CharSequence
                // Length pre-check before toString().
                if (view != null && (text == null || text.length <= 80)) {
                    onTextViewText(view, text?.toString() ?: "")
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharSequence::class.java, TextView.BufferType::class.java)

        hookByName(module, TextView::class.java, "append", { chain ->
            val result = chain.proceed()
            try {
                val view = chain.thisObject as? TextView
                val text = chain.args.getOrNull(0) as? CharSequence
                if (view != null && text != null) onTextViewText(view, text.toString())
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharSequence::class.java)
    }

    private fun hookDrawText(module: XposedInterface) {
        hookByName(module, Canvas::class.java, "drawText", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    (chain.args.getOrNull(0) as? String)?.let { onDrawText(it, CH_DRAW) }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, String::class.java, FLOAT, FLOAT, Paint::class.java)

        hookByName(module, Canvas::class.java, "drawText", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    val cs = chain.args.getOrNull(0) as? CharSequence
                    val start = chain.args.getOrNull(1) as? Int
                    val end = chain.args.getOrNull(2) as? Int
                    if (cs != null && start != null && end != null &&
                        end - start in 1..40 && start >= 0 && end <= cs.length
                    ) {
                        onDrawText(cs.subSequence(start, end).toString(), CH_DRAW)
                    }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharSequence::class.java, INT, INT, FLOAT, FLOAT, Paint::class.java)

        hookByName(module, Canvas::class.java, "drawText", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    val chars = chain.args.getOrNull(0) as? CharArray
                    val index = chain.args.getOrNull(1) as? Int
                    val count = chain.args.getOrNull(2) as? Int
                    if (chars != null && index != null && count != null &&
                        count in 2..40 && index >= 0 && index + count <= chars.size
                    ) {
                        onDrawText(String(chars, index, count), CH_DRAW)
                    }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharArray::class.java, INT, INT, FLOAT, FLOAT, Paint::class.java)

        hookByName(module, Canvas::class.java, "drawText", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    val text = chain.args.getOrNull(0) as? String
                    val start = chain.args.getOrNull(1) as? Int
                    val end = chain.args.getOrNull(2) as? Int
                    if (text != null && start != null && end != null &&
                        end - start in 1..40 && start >= 0 && end <= text.length
                    ) {
                        onDrawText(text.substring(start, end), CH_DRAW)
                    }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, String::class.java, INT, INT, FLOAT, FLOAT, Paint::class.java)

        // Layout.draw() (TextView and Compose text) reaches the canvas through
        // the hidden drawTextRun, not the public drawText overloads.
        hookByName(module, Canvas::class.java, "drawTextRun", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    val text = chain.args.getOrNull(0)
                    val index = chain.args.getOrNull(1) as? Int
                    val count = chain.args.getOrNull(2) as? Int
                    if (index != null && count != null && count in 2..40 && index >= 0) {
                        if (text is CharArray && index + count <= text.size) {
                            onDrawText(String(text, index, count), CH_DRAW)
                        } else if (text is CharSequence && index + count <= text.length) {
                            onDrawText(text.subSequence(index, index + count).toString(), CH_DRAW)
                        }
                    }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharArray::class.java, INT, INT, INT, INT, FLOAT, FLOAT, BOOLEAN, Paint::class.java)

        hookByName(module, Canvas::class.java, "drawTextRun", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    val cs = chain.args.getOrNull(0) as? CharSequence
                    val start = chain.args.getOrNull(1) as? Int
                    val end = chain.args.getOrNull(2) as? Int
                    if (cs != null && start != null && end != null &&
                        end - start in 1..40 && start >= 0 && end <= cs.length
                    ) {
                        onDrawText(cs.subSequence(start, end).toString(), CH_DRAW)
                    }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharSequence::class.java, INT, INT, INT, INT, FLOAT, FLOAT, BOOLEAN, Paint::class.java)

        // StaticLayout construction carries the full text once per candidate
        // update (Compose and custom candidate views).
        hookByName(module, StaticLayout.Builder::class.java, "obtain", { chain ->
            val result = chain.proceed()
            try {
                if (!channelClosed()) {
                    val cs = chain.args.getOrNull(0) as? CharSequence
                    val start = chain.args.getOrNull(1) as? Int
                    val end = chain.args.getOrNull(2) as? Int
                    if (cs != null && start != null && end != null &&
                        InlinePinyinLogic.isDrawCandidate(cs, start, end)
                    ) {
                        onDrawText(cs.subSequence(start, end).toString(), CH_LAYOUT)
                    }
                }
            } catch (_: Throwable) {
                safeReset()
            }
            result
        }, CharSequence::class.java, INT, INT, TextPaint::class.java, INT)
    }

    /**
     * Every Layout (Static/Dynamic/Boring, hence TextView and Compose text)
     * carries its full text through this constructor, and any custom-drawn
     * strip measures its pinyin with Paint before drawing.
     */
    private fun hookLayoutAndMeasure(module: XposedInterface) {
        val layoutConstructor: Constructor<*>? = try {
            Layout::class.java.getDeclaredConstructor(
                CharSequence::class.java,
                TextPaint::class.java,
                INT,
                Layout.Alignment::class.java,
                FLOAT,
                FLOAT
            ).apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
        if (layoutConstructor == null) {
            recordHook("Layout.<init>", "MISSING")
        } else {
            installExecutable(module, layoutConstructor, "Layout.<init>") { chain ->
                val result = chain.proceed()
                try {
                    if (!channelClosed()) {
                        val cs = chain.args.getOrNull(0) as? CharSequence
                        if (cs != null && InlinePinyinLogic.isDrawCandidate(cs, 0, cs.length)) {
                            onDrawText(cs.toString(), CH_LAYOUT)
                        }
                    }
                } catch (_: Throwable) {
                    safeReset()
                }
                result
            }
        }
        hookPaintMeasure(module)
        hookBoringLayout(module)
    }

    private fun hookBoringLayout(module: XposedInterface) {
        hookByName(module, BoringLayout::class.java, "isBoring", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0), -1, -1)
            result
        }, CharSequence::class.java, TextPaint::class.java, BoringLayout.Metrics::class.java)

        hookByName(module, BoringLayout::class.java, "isBoring", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0), -1, -1)
            result
        }, CharSequence::class.java, TextPaint::class.java, TextDirectionHeuristic::class.java,
            BOOLEAN, BoringLayout.Metrics::class.java)
    }

    /**
     * Compose text layout measures every run before native Skia draws it, so
     * Paint's text-measure surface sees the composing pinyin even though
     * Canvas.drawText never fires.
     */
    private fun hookPaintMeasure(module: XposedInterface) {
        // measureText: (String) (String,int,int) (CharSequence,int,int) (char[],int,int)
        hookByName(module, Paint::class.java, "measureText", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0), -1, -1)
            result
        }, String::class.java)

        hookByName(module, Paint::class.java, "measureText", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, String::class.java, INT, INT)

        hookByName(module, Paint::class.java, "measureText", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, CharSequence::class.java, INT, INT)

        hookByName(module, Paint::class.java, "measureText", { chain ->
            val result = chain.proceed()
            onMeasureChars(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, CharArray::class.java, INT, INT)

        // breakText: (String,boolean,float,float[])
        //            (CharSequence,int,int,boolean,float,float[])
        //            (char[],int,int,float,float[])
        hookByName(module, Paint::class.java, "breakText", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0), -1, -1)
            result
        }, String::class.java, BOOLEAN, FLOAT, FloatArray::class.java)

        hookByName(module, Paint::class.java, "breakText", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, CharSequence::class.java, INT, INT, BOOLEAN, FLOAT, FloatArray::class.java)

        hookByName(module, Paint::class.java, "breakText", { chain ->
            val result = chain.proceed()
            onMeasureChars(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, CharArray::class.java, INT, INT, FLOAT, FloatArray::class.java)

        // getTextWidths: (String,float[]) (String,int,int,float[])
        //                (CharSequence,int,int,float[])
        //                (char[],int,int,float[])
        hookByName(module, Paint::class.java, "getTextWidths", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0), -1, -1)
            result
        }, String::class.java, FloatArray::class.java)

        hookByName(module, Paint::class.java, "getTextWidths", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, String::class.java, INT, INT, FloatArray::class.java)

        hookByName(module, Paint::class.java, "getTextWidths", { chain ->
            val result = chain.proceed()
            onMeasureArg(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, CharSequence::class.java, INT, INT, FloatArray::class.java)

        hookByName(module, Paint::class.java, "getTextWidths", { chain ->
            val result = chain.proceed()
            onMeasureChars(chain.args.getOrNull(0),
                chain.args.getOrNull(1) as? Int ?: -1, chain.args.getOrNull(2) as? Int ?: -1)
            result
        }, CharArray::class.java, INT, INT, FloatArray::class.java)
    }

    /** True when observation must not run at all (disabled, host composes, our own call, ineligible). */
    private fun channelClosed(): Boolean =
        hostComposing || inOurCall() ||
            (!sessionEligible && serviceRef != null) ||
            !ConfigManager.isInlinePinyinEnabled()

    /** start/end of -1 means the whole string. */
    private fun onMeasureArg(text: Any?, start: Int, end: Int) {
        try {
            if (channelClosed() || text !is CharSequence) return
            val a = if (start < 0) 0 else start
            val b = if (end < 0) text.length else end
            if (InlinePinyinLogic.isDrawCandidate(text, a, b)) {
                onDrawText(text.subSequence(a, b).toString(), CH_MEASURE)
            }
        } catch (_: Throwable) {
            safeReset()
        }
    }

    private fun onMeasureChars(text: Any?, index: Int, count: Int) {
        try {
            if (channelClosed() || text !is CharArray) return
            if (InlinePinyinLogic.isDrawCandidate(text, index, count)) {
                onDrawText(String(text, index, count), CH_MEASURE)
            }
        } catch (_: Throwable) {
            safeReset()
        }
    }

    private fun hookInputConnection(module: XposedInterface) {
        hookIcClass(module, InputConnectionWrapper::class.java, "wrapperIC", reportMissing = true)
    }

    /**
     * Host InputConnection events. When the letters in the editor are ours and
     * the host is not composing, swallow host clears: for the host they are
     * no-ops ("no composing region"), for us they would wipe the letters we
     * just wrote. A non-empty host commit still proceeds and replaces our
     * letters with hanzi, exactly as intended.
     */
    private fun hookIcClass(
        module: XposedInterface,
        cls: Class<*>,
        tag: String,
        reportMissing: Boolean
    ) {
        fun one(name: String, hooker: XposedInterface.Hooker, vararg params: Class<*>) {
            val method = try { cls.getDeclaredMethod(name, *params) } catch (_: Throwable) { null }
            if (method == null) {
                if (reportMissing) recordHook("$tag.$name", "MISSING")
                return
            }
            installExecutable(module, method, "$tag.$name", hooker)
        }

        one("setComposingText", { chain ->
            val text = chain.args.getOrNull(0) as? CharSequence
            val t = text?.toString() ?: ""
            if (!inOurCall()) {
                debugEvent { "[InlinePinyin] hostSetComposing len=${t.length}" }
                if (t.isEmpty() && swallowHostClear()) {
                    debugEvent { "[InlinePinyin] hostSetComposingEmpty swallowed+cleared" }
                    return@one true
                }
                onHostComposing(t)
            }
            chain.proceed()
        }, CharSequence::class.java, INT)

        one("commitText", { chain ->
            val text = chain.args.getOrNull(0) as? CharSequence
            val len = text?.length ?: 0
            if (!inOurCall() && len == 0 && swallowHostClear()) {
                debugEvent { "[InlinePinyin] hostCommitEmpty swallowed+cleared" }
                return@one true
            }
            val result = chain.proceed()
            try {
                if (!inOurCall()) onHostCommit(len)
            } catch (_: Throwable) {
            }
            result
        }, CharSequence::class.java, INT)

        one("finishComposingText", { chain ->
            if (!inOurCall()) {
                debugEvent { "[InlinePinyin] hostFinishComposing" }
                if (swallowHostClear()) {
                    debugEvent { "[InlinePinyin] hostFinish swallowed+cleared" }
                    return@one null
                }
            }
            chain.proceed()
        })

        one("deleteSurroundingText", { chain ->
            if (!inOurCall()) {
                debugEvent {
                    "[InlinePinyin] hostDeleteSurrounding before=${chain.args.getOrNull(0)} " +
                        "after=${chain.args.getOrNull(1)}"
                }
            }
            chain.proceed()
        }, INT, INT)
    }

    /**
     * True when the composing region holds our letters and the host is not
     * composing itself, so a host clear must not reach it directly (finish
     * would commit the letters as permanent text). Clear actively and
     * immediately: backspace must take effect at once.
     */
    private fun swallowHostClear(): Boolean {
        synchronized(LOCK) {
            if (!InlinePinyinLogic.shouldScheduleClearOnHostClear(
                    sessionEligible, hostComposing, ourComposing.length
                )
            ) {
                return false
            }
            scheduleClearLocked()
            return true
        }
    }

    // ------------------------------------------------------------------
    // Session
    // ------------------------------------------------------------------

    private fun onSessionStart(service: InputMethodService, info: EditorInfo?, isStartInput: Boolean) {
        try {
            ConfigManager.syncFromProvider(service)
        } catch (_: Throwable) {
        }
        var clearLetters = false
        synchronized(LOCK) {
            serviceRef = WeakReference(service)
            var eligible = info != null &&
                InlinePinyinLogic.isEligibleInputType(info.inputType) &&
                !isEnglishSubtype(service)
            // Restart/focus transients sometimes arrive with null or TYPE_NULL
            // info while the real editor is unchanged; keep the session only
            // when it still looks like the same editor.
            if (!eligible && sessionEligible &&
                (info == null || info.inputType == 0) &&
                (info == null || info.packageName == null ||
                    info.packageName == lastEditorPkg ||
                    info.packageName == TARGET_PACKAGE)
            ) {
                eligible = true
            }
            val pkg = info?.packageName
            val type = info?.inputType ?: 0
            // onStartInput fires on every focus change, so always reset there.
            if (isStartInput || !eligible || !sessionEligible ||
                type != lastInputType ||
                (if (pkg == null) lastEditorPkg != null else pkg != lastEditorPkg)
            ) {
                clearLetters = ourComposing.isNotEmpty()
                resetLocked()
            }
            sessionEligible = eligible
            lastEditorPkg = pkg
            lastInputType = type
            debugEvent {
                val mode = if (isStartInput) "startInput" else "startInputView"
                "[InlinePinyin] session $mode eligible=$eligible subtype=$diagSubtype " +
                    "inputType=0x${Integer.toHexString(type)}"
            }
        }
        if (clearLetters) requestSync("")
        hookConcreteInputConnection(service)
        registerCandidateObserver(service)
    }

    /**
     * If the keyboard UI lives in another process of com.xiaomi.type, that
     * process sees the pinyin but has no InputConnection. It forwards trusted
     * candidates through the module provider; this process observes and syncs
     * them. In the common single-process case this never fires.
     */
    private fun registerCandidateObserver(service: InputMethodService) {
        if (observerRegistered) return
        observerRegistered = true
        try {
            service.contentResolver.registerContentObserver(
                InlinePinyinRelay.URI, false,
                object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        onRemoteCandidate(service)
                    }
                }
            )
        } catch (_: Throwable) {
            observerRegistered = false
        }
    }

    private fun onRemoteCandidate(service: InputMethodService) {
        try {
            val bundle = service.contentResolver.call(
                InlinePinyinRelay.URI,
                InlinePinyinRelay.METHOD_GET_CANDIDATE,
                null,
                null
            ) ?: return
            val text = bundle.getString(InlinePinyinRelay.EXTRA_TEXT, "")
            val at = bundle.getLong(InlinePinyinRelay.EXTRA_AT, 0L)
            if (text.isEmpty() ||
                System.currentTimeMillis() - at > InlinePinyinRelay.MAX_AGE_MS ||
                !InlinePinyinLogic.isPinyinLike(text)
            ) {
                return
            }
            var shouldSync = false
            synchronized(LOCK) {
                if (!sessionEligible || hostComposing || text == ourComposing) return
                ourComposing = text
                lastPinyin = text
                lastPinyinAt = System.currentTimeMillis()
                shouldSync = true
            }
            if (shouldSync) {
                debugEvent { "[InlinePinyin] remote sync len=${text.length}" }
                requestSync(text)
            }
        } catch (_: Throwable) {
        }
    }

    /** English keyboard subtype: never mirror English typing. */
    private fun isEnglishSubtype(service: InputMethodService): Boolean {
        return try {
            val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            val subtype = imm?.currentInputMethodSubtype ?: return false
            val rawTag: String? = subtype.languageTag
            @Suppress("DEPRECATION")
            val tag: String = if (rawTag.isNullOrEmpty()) subtype.locale else rawTag
            diagSubtype = tag.ifEmpty { "?" }
            tag == "en" || tag.startsWith("en_") || tag.startsWith("en-")
        } catch (_: Throwable) {
            false
        }
    }

    private fun onSubtypeChanged(service: InputMethodService) {
        var clearLetters = false
        synchronized(LOCK) {
            clearLetters = ourComposing.isNotEmpty()
            resetLocked()
            sessionEligible = sessionEligible && !isEnglishSubtype(service)
            debugEvent { "[InlinePinyin] subtype changed eligible=$sessionEligible" }
        }
        if (clearLetters) requestSync("")
    }

    /**
     * The framework normally hands the IME an InputConnectionWrapper, which we
     * already hook. If a host uses a concrete subclass, hook its own overrides
     * too so commit detection cannot be missed.
     */
    private fun hookConcreteInputConnection(service: InputMethodService) {
        try {
            val ic: InputConnection = service.currentInputConnection ?: return
            val cls = ic.javaClass
            if (cls == InputConnectionWrapper::class.java) return
            val m = module ?: return
            synchronized(hookedIcClasses) {
                if (!hookedIcClasses.add(cls)) return
            }
            debugEvent { "[InlinePinyin] hooking concrete InputConnection ${cls.simpleName}" }
            hookIcClass(m, cls, "concreteIC", reportMissing = false)
        } catch (_: Throwable) {
        }
    }

    /** Fail-open: any unexpected error resets to a clean, inert state. */
    private fun safeReset() {
        debugEvent { "[InlinePinyin] safeReset" }
        synchronized(LOCK) { resetLocked() }
    }

    private fun onSessionEnd() {
        val hadLetters: Boolean
        synchronized(LOCK) {
            hadLetters = ourComposing.isNotEmpty()
            resetLocked()
            sessionEligible = false
        }
        if (hadLetters) requestSync("") // never leave raw pinyin behind
    }

    /** Caller holds LOCK. Pinyin vanished / host clear swallowed: remove our letters at once. */
    private fun resetLocked() {
        sessionGen++
        hostComposing = false
        ourComposing = ""
        lastPinyin = ""
        lastPinyinAt = 0L
        lastCommitAt = 0L
        clearToken++
        composingViewRef = null
        tracker.reset()
    }

    // ------------------------------------------------------------------
    // Pinyin detection (TextView + Canvas/measure channels)
    // ------------------------------------------------------------------

    private fun onTextViewText(view: TextView, raw: String) {
        if (!ConfigManager.isInlinePinyinEnabled()) return
        if (hostComposing || inOurCall()) return
        if (!sessionEligible && serviceRef != null) return
        val text = raw.trim()
        if (text.isEmpty() || !InlinePinyinLogic.isPinyinLike(text)) {
            synchronized(LOCK) {
                val composingView = composingViewRef?.get()
                if (view === composingView) scheduleClearLocked()
            }
            return
        }
        if (!view.isShown) return
        onCandidate(text, view, true)
    }

    private fun onDrawText(raw: String, channel: Int) {
        if (channelClosed()) return
        if (!InlinePinyinLogic.isDrawCandidate(raw)) return
        onCandidate(raw, null, channel != CH_DRAW)
    }

    private fun onCandidate(text: String, view: View?, repeatTrust: Boolean) {
        var toSync: String? = null
        var forward = false
        synchronized(LOCK) {
            if (hostComposing) return
            val now = System.currentTimeMillis()
            tracker.feed(text, now, 0, repeatTrust)
            if (view != null) composingViewRef = WeakReference(view)
            clearToken++ // cancel any pending clear
            lastPinyin = text
            lastPinyinAt = now
            if (!sessionEligible) {
                // UI-only process: no InputConnection here. Forward to the
                // service process, which re-checks eligibility before syncing.
                forward = serviceRef == null
            } else if (text != ourComposing) {
                ourComposing = text
                toSync = text
            }
        }
        if (forward) forwardCandidate(text)
        toSync?.let { pinyin ->
            debugEvent {
                "[InlinePinyin] candidate len=${pinyin.length} " +
                    "cat=${InlinePinyinLogic.categorize(pinyin)} sync"
            }
            requestSync(pinyin)
        }
    }

    private fun forwardCandidate(text: String) {
        val ctx: Context? = appContext ?: serviceRef?.get()
        if (ctx == null) return
        try {
            val bundle = Bundle().apply {
                putString(InlinePinyinRelay.EXTRA_TEXT, text)
                putLong(InlinePinyinRelay.EXTRA_AT, System.currentTimeMillis())
            }
            ctx.contentResolver.call(InlinePinyinRelay.URI, InlinePinyinRelay.METHOD_CANDIDATE, null, bundle)
        } catch (_: Throwable) {
        }
    }

    /**
     * Caller holds LOCK. Pinyin vanished / host clear swallowed: remove our
     * letters immediately. If a hanzi commit just consumed the composing
     * region, there is nothing of ours left to remove and committed text is
     * never touched.
     */
    private fun scheduleClearLocked() {
        lastPinyin = ""
        composingViewRef = null
        clearToken++
        if (ourComposing.isEmpty()) return
        ourComposing = ""
        debugEvent { "[InlinePinyin] cancel: removing letters" }
        mainHandler.post { requestSync("") }
    }

    // ------------------------------------------------------------------
    // Host InputConnection events
    // ------------------------------------------------------------------

    private fun onHostComposing(text: String) {
        synchronized(LOCK) {
            if (!sessionEligible || text.isEmpty()) return
            if (!hostComposing) {
                debugEvent { "[InlinePinyin] host composes itself len=${text.length}, standing down this session" }
            }
            hostComposing = true
            ourComposing = ""
            lastPinyin = ""
        }
    }

    private fun onHostCommit(commitLen: Int) {
        debugEvent { "[InlinePinyin] hostCommit len=$commitLen" }
        synchronized(LOCK) {
            lastCommitAt = System.currentTimeMillis()
            commitSeq++
            clearToken++ // pending cancel-clear must not delete hanzi
            if (ourComposing.isNotEmpty()) {
                debugEvent { "[InlinePinyin] commit len=$commitLen replaced composing len=${ourComposing.length}" }
                ourComposing = ""
            }
            // Keep lastPinyin: a following shorter/suffix update is the
            // remaining pinyin after a partial commit and must re-sync.
        }
    }

    // ------------------------------------------------------------------
    // Sync into editor (IPC, never under LOCK, stale requests dropped)
    // ------------------------------------------------------------------

    private fun requestSync(pinyin: String) {
        val seq = syncSeq.incrementAndGet()
        val gen = sessionGen
        // Measure hooks may fire off the IME main thread; always write on the
        // main thread and re-fetch the current connection there.
        val task = Runnable {
            if (seq != syncSeq.get()) return@Runnable // superseded
            if (pinyin.isNotEmpty() && gen != sessionGen) {
                debugEvent { "[InlinePinyin] sync dropped genChanged len=${pinyin.length}" }
                return@Runnable
            }
            try {
                val service = serviceRef?.get()
                if (service == null) {
                    debugEvent { "[InlinePinyin] syncFail service=null len=${pinyin.length}" }
                    onSyncFailed(pinyin)
                    return@Runnable
                }
                val ic = service.currentInputConnection
                if (ic == null) {
                    debugEvent { "[InlinePinyin] syncFail ic=null len=${pinyin.length}" }
                    onSyncFailed(pinyin)
                    return@Runnable
                }
                val ok: Boolean
                ourCall.set(true)
                try {
                    val text: CharSequence = if (pinyin.isEmpty()) "" else SpannableString(pinyin).apply {
                        setSpan(UnderlineSpan(), 0, pinyin.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    ok = ic.setComposingText(text, 1)
                } finally {
                    ourCall.set(false)
                }
                debugEvent {
                    "[InlinePinyin] syncResult ok=$ok len=${pinyin.length} " +
                        "ic=${ic.javaClass.simpleName}"
                }
                if (!ok) onSyncFailed(pinyin)
            } catch (t: Throwable) {
                debugEvent { "[InlinePinyin] syncFail exc=${t.javaClass.simpleName} len=${pinyin.length}" }
                onSyncFailed(pinyin)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run() else mainHandler.post(task)
    }

    /** A failed sync must not leave ourComposing claiming letters are in the editor. */
    private fun onSyncFailed(pinyin: String) {
        if (pinyin.isEmpty()) return
        synchronized(LOCK) {
            if (pinyin == ourComposing) ourComposing = ""
        }
    }
}
