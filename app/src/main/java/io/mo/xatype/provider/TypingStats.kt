package io.mo.xatype.provider

import android.content.Context
import java.time.LocalDate

internal object TypingStats {
    const val RECORD = "record_typing_count"

    fun prefs(context: Context) = context.getSharedPreferences("typing_stats", Context.MODE_PRIVATE)

    const val SYNC = "sync_typing_count"

    internal fun increment(previous: String?, id: String, total: Long): Long {
        require(total > 0 && id.length == 36)
        val seen = if (previous?.substringBefore(':') == id) previous.substringAfter(':').toLong() else 0L
        return (total - seen).coerceAtLeast(0)
    }

    @Synchronized
    fun record(context: Context, day: String, count: Long, id: String? = null) {
        require(LocalDate.parse(day).toString() == day && count > 0)
        val store = prefs(context)
        val marker = "last:$day"
        val delta = if (id == null) count else increment(store.getString(marker, null), id, count)
        if (delta == 0L) return
        val edit = store.edit().putLong(day, Math.addExact(store.getLong(day, 0), delta))
        if (id != null) edit.putString(marker, "$id:$count")
        check(edit.commit())
    }

    data class Counts(val day: Long, val week: Long, val month: Long, val total: Long)

    fun counts(date: LocalDate, daily: Map<String, *>): Counts {
        val monday = date.minusDays(date.dayOfWeek.value - 1L)
        val sunday = monday.plusDays(6)
        var week = 0L
        var month = 0L
        var total = 0L
        for ((key, value) in daily) {
            if (value !is Long) continue
            val day = LocalDate.parse(key)
            if (day in monday..sunday) week += value
            if (day.year == date.year && day.month == date.month) month += value
            total += value
        }
        return Counts(daily[date.toString()] as? Long ?: 0L, week, month, total)
    }
}
