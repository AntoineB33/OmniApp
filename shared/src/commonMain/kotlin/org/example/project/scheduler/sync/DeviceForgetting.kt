package org.example.project.scheduler.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * `docs/scheduler/scheduler_requirements.md`: *"To not hit memory limits, information gets deteriorated or removed,
 * starting from the most useless data."* — **this device's own memory limit manager**, the device half of
 * `server-quota.md` § *Near the limit, the server forgets* (*"A device's own limit forgets on its own side the same
 * way"*).
 *
 * The same rule as the server's `forget_old_history`, read on this device's database against its own limit
 * ([org.example.project.scheduler.state.SchedulerState.deviceDatabaseLimitBytes]):
 * - from [START] of the limit, it forgets down to [TARGET] (never at the edge: SQLite reuses the space a delete frees);
 * - what it forgets is **history**, and the one predicate both sides use says what that is ([ForgottenRows.coveredKeys]):
 *   a calendar block that ended before the cut, a task no cell holds and its sub-tree;
 * - only what is about a time before the cut ([UNTOUCHED_MILLIS] ago) and was not edited since — oldest first, by the
 *   time a row is about: a block's end, a task's latest work, and the date this device last edited the row.
 *
 * What it forgets is not a deletion: the sync base forgets it too, so nothing is sent ([SchedulerSyncEngine.forgetLocally]).
 */
object DeviceForgetting {
    /** The share of the limit the forgetting starts at. */
    const val START: Double = 0.9

    /** The share of the limit it forgets down to. */
    const val TARGET: Double = 0.7

    /** How long a row must have been left alone before it is history: the server's 30 days. */
    const val UNTOUCHED_MILLIS: Long = 30L * 86_400_000L

    /** The kinds a forget removes rows of: the ones [ForgottenRows.coveredKeys] can name. */
    val KINDS: Set<String> = setOf("tasks", "lists", "cells", "panels")

    /** How long a full database with nothing old enough to forget waits before it is looked at again. */
    const val RETRY_MILLIS: Long = 3_600_000L

    /** Whether a database holding [usedBytes] of [limitBytes] is to forget: from [START] of the limit. */
    fun due(usedBytes: Long, limitBytes: Long): Boolean = limitBytes > 0L && usedBytes >= limitBytes * START

    /** What to forget: [keys], about the time before [untilMillis], [bytes] of payload. */
    data class Plan(val keys: Set<EntityRows.Key>, val untilMillis: Long, val bytes: Long)

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * What this device forgets, or null when it is under [START] of [limitBytes] or nothing is history yet.
     *
     * [payload] is the state's payload (`SchedulerStateCodec.encodeSnapshot(...).statePayload`); [usedBytes] what the
     * database holds now; [editedAt] the instant this device last edited a row, where it knows one.
     */
    fun plan(
        payload: String,
        usedBytes: Long,
        limitBytes: Long,
        nowMillis: Long,
        editedAt: (EntityRows.Key) -> Long? = { null },
    ): Plan? {
        if (!due(usedBytes, limitBytes)) return null
        val toFree = usedBytes - (limitBytes * TARGET).toLong()
        val rows = EntityRows.split(payload)
        val cut = nowMillis - UNTOUCHED_MILLIS
        val covered = ForgottenRows.coveredKeys(rows, ForgottenRows.Marker(untilMillis = cut))
        if (covered.isEmpty()) return null
        // The latest instant each task's work is about: its records, and the blocks of it on the calendar.
        val workEnd = HashMap<String, Long>()
        fun noteWork(taskId: String?, end: Long?) {
            if (taskId == null || end == null) return
            workEnd[taskId] = maxOf(workEnd[taskId] ?: Long.MIN_VALUE, end)
        }
        for ((key, text) in rows) {
            if (key.kind != "panels" && key.kind != "tasks") continue
            val row = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: continue
            if (key.kind == "panels") {
                noteWork((row["taskId"] as? JsonPrimitive)?.contentOrNull, (row["end"] as? JsonPrimitive)?.longOrNull)
            } else {
                for (range in (row["record"] as? JsonArray).orEmpty()) {
                    noteWork(key.id, ((range as? JsonObject)?.get("end") as? JsonPrimitive)?.longOrNull)
                }
            }
        }
        fun about(key: EntityRows.Key): Long {
            val own =
                when (key.kind) {
                    "panels" ->
                        runCatching { json.parseToJsonElement(rows.getValue(key)) as? JsonObject }.getOrNull()
                            ?.let { (it["end"] as? JsonPrimitive)?.longOrNull } ?: Long.MIN_VALUE
                    "tasks" -> workEnd[key.id] ?: Long.MIN_VALUE
                    else -> Long.MIN_VALUE
                }
            return maxOf(own, editedAt(key) ?: Long.MIN_VALUE)
        }
        // Oldest first; at one instant a block before its task, so a task never goes while a block of it stays.
        val order = listOf("panels", "cells", "lists", "tasks")
        val candidates =
            covered.map { it to about(it) }.filter { it.second < cut }
                .sortedWith(compareBy<Pair<EntityRows.Key, Long>> { it.second }.thenBy { order.indexOf(it.first.kind) })
        val keys = LinkedHashSet<EntityRows.Key>()
        var bytes = 0L
        for ((key, _) in candidates) {
            if (bytes >= toFree) break
            keys += key
            bytes += rows.getValue(key).length.toLong()
        }
        return if (keys.isEmpty()) null else Plan(keys, cut, bytes)
    }

    /**
     * [payload] without the rows [keys] name — every other field as it was, so it decodes like any payload this
     * device saved (the histories, which ride their own table, included).
     */
    fun without(payload: String, keys: Set<EntityRows.Key>): String {
        if (keys.isEmpty()) return payload
        val root = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return payload
        val gone = keys.groupBy({ it.kind }, { it.id }).mapValues { it.value.toHashSet() }
        val out = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        for ((field, value) in root) {
            val ids = gone[field]
            out[field] =
                if (ids == null || value !is JsonArray) value
                else JsonArray(value.filterNot { (((it as? JsonObject)?.get("id")) as? JsonPrimitive)?.contentOrNull in ids })
        }
        return JsonObject(out).toString()
    }
}
