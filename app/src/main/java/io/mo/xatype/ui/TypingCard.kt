package io.mo.xatype.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.SharedPreferences
import android.widget.LinearLayout
import android.widget.TextView
import io.mo.xatype.R
import io.mo.xatype.provider.TypingStats
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal class TypingCard(context: Context, kit: SettingsKit, root: LinearLayout) {
    private val store = TypingStats.prefs(context)
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private val dateValue = kit.rowValue("")
    private val labels = mutableListOf<TextView>()
    private val values = mutableListOf<TextView>()
    private var selected: LocalDate? = null
    private val midnight = Runnable { startDay() }

    init {
        val padding = kit.dimen(R.dimen.settings_row_padding)
        val gap = kit.dimen(R.dimen.space_md)
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, 0)
        }
        repeat(2) {
            val row = LinearLayout(context)
            repeat(2) {
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 0, 0, gap)
                    addView(kit.resourceLabel("", R.dimen.settings_description_size, R.color.text_primary)
                        .also { labels += it })
                    addView(kit.resourceLabel("", R.dimen.settings_chord_preview_size, R.color.text_primary, true)
                        .also { values += it })
                }
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            grid.addView(row)
        }
        val picker = kit.navRow("统计日期", value = dateValue) {
            val date = selected ?: LocalDate.now()
            DatePickerDialog(context, { _, y, m, d ->
                selected = LocalDate.of(y, m + 1, d).takeUnless { it == LocalDate.now() }
                refresh()
            }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
                setButton(DatePickerDialog.BUTTON_NEUTRAL, "今天") { _, _ ->
                    selected = null
                    refresh()
                }
                show()
            }
        }
        kit.group(root, "打字统计", listOf(grid, picker))
    }

    fun start() {
        store.registerOnSharedPreferenceChangeListener(listener)
        startDay()
    }

    fun stop() {
        store.unregisterOnSharedPreferenceChangeListener(listener)
        dateValue.removeCallbacks(midnight)
    }

    private fun startDay() {
        refresh()
        val now = ZonedDateTime.now()
        val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        dateValue.postDelayed(midnight, ChronoUnit.MILLIS.between(now, next) + 1)
    }

    private fun refresh() {
        val date = selected ?: LocalDate.now()
        dateValue.text = date.toString()
        val titles = if (selected == null) listOf("今日", "本周", "本月", "累计")
            else listOf("当日", "当周", "当月", "累计")
        val counts = TypingStats.counts(date, store.all)
        val format = NumberFormat.getIntegerInstance()
        listOf(counts.day, counts.week, counts.month, counts.total).forEachIndexed { i, count ->
            labels[i].text = titles[i]
            values[i].text = dateValue.context.getString(R.string.typing_count, format.format(count))
        }
    }
}
