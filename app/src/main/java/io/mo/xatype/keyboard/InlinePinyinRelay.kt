package io.mo.xatype.keyboard

import android.net.Uri

/**
 * Cross-process channel for inline pinyin. When the host keyboard UI and the
 * InputMethodService live in separate processes of com.xiaomi.type, the UI
 * process sees the candidate pinyin but has no InputConnection; it hands the
 * transient string to the module provider through [LogContentProvider] and
 * the service process picks it up through a ContentObserver.
 *
 * Only pinyin-shaped, length-bounded strings are accepted; the relay entry is
 * removed on read and expires after [MAX_AGE_MS].
 */
object InlinePinyinRelay {
    const val URI_STRING = "content://io.mo.xatype.logprovider/inline_pinyin"
    val URI: Uri = Uri.parse(URI_STRING)
    const val METHOD_CANDIDATE = "inline_pinyin_candidate"
    const val METHOD_GET_CANDIDATE = "inline_pinyin_get_candidate"
    const val EXTRA_TEXT = "text"
    const val EXTRA_AT = "at"
    const val MAX_TEXT_LENGTH = 128
    const val MAX_AGE_MS = 3000L

    fun sanitize(text: String?): String? =
        text?.takeIf { it.length in 1..MAX_TEXT_LENGTH && InlinePinyinLogic.isPinyinLike(it) }
}
