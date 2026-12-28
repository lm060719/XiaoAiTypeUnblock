package io.mo.xatype.hooks

import android.text.InputType
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.BuildConfig
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.EmojiCandidates
import io.mo.xatype.keyboard.EmojiHostBridge
import io.mo.xatype.keyboard.ExtensionTable
import io.mo.xatype.keyboard.ShortcutText
import io.mo.xatype.provider.ShapeContentProvider
import io.mo.xatype.keyboard.HostEngine
import io.mo.xatype.keyboard.HostEngineFactory
import io.mo.xatype.keyboard.PredictionMode
import io.mo.xatype.keyboard.PersonalDictionary
import io.mo.xatype.keyboard.ShuangpinScheme
import io.mo.xatype.util.XposedUtils
import java.util.concurrent.CompletableFuture

object EmojiCandidateHook {
    fun install(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_ENGINE)
        val bridge = EmojiHostBridge(loader, abi)
        val engines = HostEngineFactory(abi, HostEngine(abi))
        val factory = engines.method
        // These existing fingerprints resolve the same preferences used by both native layouts.
        val nativeBoolean = HostSymbols.method(HostSymbols.T9_SHUANGPIN_BOOLEAN)
        val nativeString = HostSymbols.method(HostSymbols.T9_SHUANGPIN_STRING)
        val dictionary by lazy {
            CompletableFuture.supplyAsync {
                runCatching {
                    checkNotNull(javaClass.getResourceAsStream("/xatype/emoji.tsv")) { "Emoji table missing" }
                        .reader(Charsets.UTF_8).use(EmojiCandidates::read)
                }.onSuccess { XposedUtils.log(module, "Emoji dictionary loaded") }
                    .onFailure { XposedUtils.logError(module, "Emoji dictionary unavailable", it) }.getOrNull()
            }
        }
        var extension: CompletableFuture<ExtensionTable?>? = null
        val extensionLock = Any()
        module.hook(factory).intercept { chain ->
            val invocation = engines.invocation(chain) ?: return@intercept chain.proceed()
            val original = chain.proceed() ?: return@intercept null
            val kind = (invocation.type as? Enum<*>)?.name
            if (BuildConfig.DEBUG) XposedUtils.log(module,
                "[Emoji] factory mode=$kind engine=${original.javaClass.name} supported=${bridge.supports(original)}")
            if (kind !in setOf("PINYIN", "T9", "SHUANGPIN", "ENGLISH") || !bridge.supports(original)) return@intercept original
            runCatching {
                val service = invocation.service
                // Disabled users keep the unwrapped native engine; enabling takes effect after an IME restart.
                ConfigManager.syncFromProvider(service)
                if (kind == "ENGLISH") {
                    if (!ConfigManager.isEnglishPredictionDisabled()) return@intercept original
                    return@runCatching bridge.createEnglish(original, ConfigManager::isEnglishPredictionDisabled) { failure ->
                        XposedUtils.logError(module, "English candidate filtering unavailable", failure)
                    }
                }
                val useExtension = (kind == "PINYIN" || kind == "SHUANGPIN") &&
                    ConfigManager.extensionEnabled(kind == "SHUANGPIN")
                if (!useExtension && !(kind == "PINYIN" && ConfigManager.isFuzzyPinyinEnabled()) &&
                    !ConfigManager.isEmojiCandidatesEnabled() && !ConfigManager.isPersonalDictionaryEnabled() &&
                    ConfigManager.getPredictionMode() == PredictionMode.KEEP)
                    return@intercept original
                if (ConfigManager.isEmojiCandidatesEnabled()) dictionary.getNow(null) // Load only for emoji enhancement.
                val table = if (!useExtension) null else synchronized(extensionLock) {
                    val resolver = service.contentResolver
                    extension ?: CompletableFuture.supplyAsync {
                        runCatching {
                            checkNotNull(resolver.openInputStream(ShapeContentProvider.EXTENSION_URI)).use {
                                ExtensionTable(ShortcutText.parse(it).rows)
                            }
                        }.onFailure { XposedUtils.logError(module, "Extension table unavailable", it) }.getOrNull()
                    }.also { extension = it }
                }
                fun textEditor(): Boolean {
                    val inputType = service.currentInputEditorInfo?.inputType ?: InputType.TYPE_NULL
                    val variation = inputType and InputType.TYPE_MASK_VARIATION
                    return (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
                        variation !in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                }
                bridge.create(original, { dictionary.getNow(null) }, {
                    ConfigManager.isEmojiCandidatesEnabled() && textEditor()
                }, scheme = {
                    if (kind == "T9" && ConfigManager.isT9ShuangpinEnabled()) {
                        ShuangpinScheme.resolve(ConfigManager.getT9ShuangpinScheme())
                    } else if (nativeBoolean?.invoke(null, "shuangpin_enabled", false) == true) {
                        ShuangpinScheme.resolve(nativeString?.invoke(null, "shuangpin_scheme", "XIAOHE") as? String)
                    } else null
                }, prediction = ConfigManager::getPredictionMode, predictionFailed = { failure ->
                    HostSymbols.markUnavailable(HostSymbols.KEYBOARD_PREDICTION, failure)
                    XposedUtils.logError(module, "Post-commit prediction control disabled for this session", failure)
                }, observe = { message ->
                    if (BuildConfig.DEBUG) XposedUtils.log(module, "[Emoji] $message")
                }, fuzzy = {
                    kind == "PINYIN" && ConfigManager.isFuzzyPinyinEnabled() && textEditor()
                }, personal = {
                    if (textEditor()) ConfigManager.personalDictionary() else PersonalDictionary.EMPTY
                }, extension = { doublePinyin ->
                    if (table != null && ConfigManager.extensionEnabled(doublePinyin) && textEditor())
                        table.getNow(null) else null
                }, personalFailed = { failure ->
                    HostSymbols.markUnavailable(HostSymbols.KEYBOARD_PERSONAL_DICTIONARY, failure)
                    XposedUtils.logError(module, "Personal dictionary disabled for this session", failure)
                }, failed = { failure ->
                    HostSymbols.markUnavailable(HostSymbols.KEYBOARD_EMOJI, failure)
                    XposedUtils.logError(module, "Emoji candidates disabled for this session", failure)
                })
            }.onFailure {
                HostSymbols.markUnavailable(HostSymbols.KEYBOARD_EMOJI, it)
                HostSymbols.markUnavailable(HostSymbols.KEYBOARD_PREDICTION, it)
                HostSymbols.markUnavailable(HostSymbols.KEYBOARD_PERSONAL_DICTIONARY, it)
                XposedUtils.logError(module, "Emoji bridge unavailable; keeping native engine", it)
            }.getOrDefault(original)
        }
        module.deoptimize(factory)
        XposedUtils.log(module, "Native candidate enhancements ready (opt-in, resolved ABI)")
    }
}
