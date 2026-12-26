package io.mo.xatype.provider

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate

internal object TypingStats {
    const val RECORD = "record_typing_count"

    fun prefs(context: Context) = context.getSharedPreferences("typing_stats", Context.MODE_PRIVATE)

    @Synchronized
    fun record(context: Context, day: String, count: Long) {
        require(LocalDate.parse(day).toString() == day && count > 0)
        val store = prefs(context)
        store.edit { putLong(day, Math.addExact(store.getLong(day, 0), count)) }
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
