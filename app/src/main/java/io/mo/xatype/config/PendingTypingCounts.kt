package io.mo.xatype.config

import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** Accessed only by the IME's statistics writer. A blocked upload never owns the file. */
internal class PendingTypingCounts(root: File) {
    data class Batch(val day: String, val id: String, val count: Long)
    private val file = File(root, "typing-pending.json")
    private val data = ImeRuntimeCache.readJson(file) ?: JSONObject()

    fun first(): Batch? = data.keys().asSequence().minOrNull()?.let { day ->
        val row = data.getJSONObject(day)
        Batch(day, row.getString("id"), row.getLong("count"))
    }

    fun add(day: String, amount: Long) {
        require(amount > 0 && LocalDate.parse(day).toString() == day)
        val prior = data.optJSONObject(day)
        val row = JSONObject().put("id", prior?.getString("id") ?: UUID.randomUUID().toString())
            .put("count", Math.addExact(prior?.getLong("count") ?: 0L, amount))
        data.put(day, row)
        ImeRuntimeCache.saveJson(file, data)
    }

    fun acknowledge(batch: Batch) {
        if (first() != batch) return // Newer count includes this batch. Receiver only adds the difference.
        data.remove(batch.day)
        ImeRuntimeCache.saveJson(file, data)
    }
}
