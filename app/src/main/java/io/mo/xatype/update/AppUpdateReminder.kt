package io.mo.xatype.update

internal const val UPDATE_SNOOZE_MS = 24 * 60 * 60 * 1000L

internal fun shouldShowUpdateReminder(tag: String, ignoredTags: Set<String>, snoozedUntil: Long, now: Long): Boolean =
    tag !in ignoredTags && now >= snoozedUntil
