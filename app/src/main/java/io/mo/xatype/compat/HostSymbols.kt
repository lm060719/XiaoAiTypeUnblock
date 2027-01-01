package io.mo.xatype.compat

/**
 * Members of the input method (com.xiaomi.type) that the six retained purify
 * hooks need, located by [HostFingerprints].
 *
 * The schema number is bumped past the keyboard-era value (27) so a symbol
 * cache written by an earlier build is discarded instead of being validated
 * against keys that no longer exist.
 */
object HostSymbols : SymbolTable(28, HostFingerprints::resolve) {
    const val AI_SAFETY_PARSERS = "aiSafety.parsers"
    const val VOICE_MODERATION = "voice.moderation"
    const val ASR_ERROR_MAPPER = "asr.errorMapper"
    const val ASR_ERROR_CALLBACK = "asr.errorCallback"
    const val OS_VERSION_GATE = "os.versionGate"
    const val CLOUD_BLACKLIST = "cloud.blacklistAttach"

    override val keys = listOf(
        AI_SAFETY_PARSERS, VOICE_MODERATION, ASR_ERROR_MAPPER, ASR_ERROR_CALLBACK,
        OS_VERSION_GATE, CLOUD_BLACKLIST
    )

    override fun validateValues(key: String, values: List<String>): Boolean = when {
        // The safety hook needs both JSON parsers of the reply payload.
        key == AI_SAFETY_PARSERS -> values.size >= 2 && super.validateValues(key, values)
        else -> values.size == 1 && super.validateValues(key, values)
    }
}
