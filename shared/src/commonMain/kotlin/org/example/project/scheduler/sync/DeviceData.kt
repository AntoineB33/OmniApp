package org.example.project.scheduler.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.persistence.PersistedSnapshot
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/invariants/sync-and-accounts.md` § *Signing in from a guest account asks* (user 2026-12-22): **what a guest
 * account holds, and adding it to the account signed in to.**
 *
 * [into] keeps the account as it is — its settings, its app-made categories, every row it has — and adds the guest's
 * tasks, blocks, alarms… beside them. Every id the guest minted is renamed first, by a tag of the guest account: ids are
 * unique within an account only (`alarm-1`, `task/tree/first`), and two different things sharing one would be fused. The
 * new id depends on the old one and the guest alone, so adding the same guest twice adds nothing twice.
 */
object DeviceData {
    private val json = Json { ignoreUnknownKeys = true }

    /** The tree's own rows, the same in every account: merged, never renamed. */
    private val STRUCTURE =
        setOf(
            WellKnownIds.ROOT_TASK.value, WellKnownIds.ROOT_LIST.value, WellKnownIds.ROOT_CELL.value,
            WellKnownIds.ROOT_CELL_LIST.value, "cell/tree/end",
        )
    private val TREE_KINDS = setOf("tasks", "cells", "lists")

    /** The kinds the user makes elements of, in the order the question names them. */
    private val NAMED =
        listOf(
            "tasks" to "task", "panels" to "calendar block", "chores" to "reminder", "alarms" to "alarm", "timers" to "timer",
            "chronos" to "chronometer", "quotas" to "quota", "categories" to "category", "mdElements" to "md element",
            "presenceEvolutions" to "presence evolution", "workplaceSetups" to "workplace setup", "audios" to "audio", "playlists" to "playlist",
        )
    private val RENAMED = NAMED.mapTo(HashSet()) { it.first } + TREE_KINDS + "hiddenPanels"

    /** What the user reads and writes: an id found in it is only words. */
    private val WORDS = setOf("title", "text", "label")

    private fun rowsOf(state: SchedulerState): Map<EntityRows.Key, String> =
        EntityRows.split(SchedulerStateCodec.syncFingerprint(state).statePayload)

    /**
     * What [state] holds that a new account ([fresh]) does not, as the question says it ("3 tasks, 1 alarm"); null when
     * there is nothing to ask about.
     */
    fun summary(state: SchedulerState, fresh: SchedulerState): String? {
        val made = rowsOf(state).keys - rowsOf(fresh).keys
        return NAMED.mapNotNull { (kind, name) ->
            val n = made.count { it.kind == kind && (kind != "tasks" || state.tasks.values.any { t -> t.id.value == it.id && t.title.isNotBlank() }) }
            when (n) {
                0 -> null
                1 -> "1 $name"
                else -> "$n " + if (name.endsWith("y")) name.dropLast(1) + "ies" else name + "s"
            }
        }.joinToString(", ").ifEmpty { null }
    }

    /** [account] with what the guest account [guestId] held ([guestPayload]) added; [fresh] is a new account's state. */
    fun into(account: SchedulerState, guestPayload: String, guestId: String, fresh: SchedulerState, nowMillis: Long? = null): SchedulerState {
        // A device's windows are its own rows, published again by the device to the account it enters.
        var rows = EntityRows.split(guestPayload).filterKeys { it.kind != "deviceWindows" && it.id != "deviceWindows" }
        if (rows.isEmpty()) return account
        val shipped = rowsOf(fresh).keys
        // The tree every account starts with, still empty: nothing to add.
        if (rows.keys.none { it.kind == "tasks" && it !in shipped }) rows = rows.filterKeys { it.kind !in TREE_KINDS }
        val tag = tagOf(guestId)
        val renamed =
            rows.keys
                .filter { it.kind in RENAMED && if (it.kind in TREE_KINDS) it.id !in STRUCTURE else it !in shipped }
                .associate { it.id to if ('.' in it.id.substringAfterLast('/')) it.id + tag else it.id + "." + tag }
        val root = JsonObject(json.parseToJsonElement(EntityRows.join(rows)).let { rename(it, renamed) as JsonObject } + rows.missingTree())
        // The guest's own settings as the ancestor: the account's then stand. Its lists are absent from it: all added.
        val before = JsonObject(root.filterValues { it !is JsonArray } + emptyMap<EntityRows.Key, String>().missingTree())
        val theirs = decode(root) ?: return account
        val base = decode(before) ?: return account
        // Where both have a row (the root, the categories the app makes), the account's stands.
        val accountsStand =
            object : RowNewer {
                override fun localNewer(kind: String, id: String) = true
                override val localIsTheAccount get() = true
            }
        return SnapshotMerge.mergeStates(base, local = account, remote = theirs, newer = accountsStand, nowMillis = nowMillis)
    }

    private fun Map<EntityRows.Key, String>.missingTree(): Map<String, JsonElement> =
        TREE_KINDS.filter { kind -> keys.none { it.kind == kind } }.associateWith { JsonArray(emptyList()) }

    private fun decode(root: JsonObject): SchedulerState? =
        SchedulerStateCodec.decodeSnapshot(PersistedSnapshot(root.toString(), emptyList(), emptyList()))

    private fun rename(element: JsonElement, ids: Map<String, String>): JsonElement =
        when (element) {
            is JsonObject ->
                JsonObject(element.entries.associate { (k, v) -> renameIn(k, ids) to if (k in WORDS && v is JsonPrimitive) v else rename(v, ids) })
            is JsonArray -> JsonArray(element.map { rename(it, ids) })
            is JsonPrimitive -> if (element.isString) JsonPrimitive(renameIn(element.content, ids)) else element
        }

    private fun Char.inId() = isLetterOrDigit() || this == '-' || this == '_' || this == '.'

    /**
     * [text] with every id of [ids] in it renamed: alone, or inside a key made of ids ("Task/task/user/3>Alarm/alarm-1").
     * The longest id wins — a cell's id holds its list's — and an id is never matched inside a longer word (`alarm-1` in
     * `alarm-12`).
     */
    private fun renameIn(text: String, ids: Map<String, String>): String {
        ids[text]?.let { return it }
        if ('/' !in text && '-' !in text) return text
        val out = StringBuilder()
        var at = 0
        while (at < text.length) {
            var next = at + 1
            if (text[at].inId() && (at == 0 || !text[at - 1].inId())) {
                var end = at
                var best = -1
                // The words after [at], joined by single "/": the only shape an id has.
                while (end < text.length) {
                    while (end < text.length && text[end].inId()) end++
                    if (text.substring(at, end) in ids) best = end
                    if (end + 1 < text.length && text[end] == '/' && text[end + 1].inId()) end++ else break
                }
                if (best > 0) {
                    out.append(ids.getValue(text.substring(at, best)))
                    at = best
                    continue
                }
                while (next < text.length && text[next].inId()) next++
            }
            out.append(text, at, next)
            at = next
        }
        return out.toString()
    }

    /** Six base-36 characters of the guest account's id: the same at every addition of it. */
    private fun tagOf(guestId: String): String {
        var hash = 0xcbf29ce484222325uL
        for (c in guestId) hash = (hash xor c.code.toULong()) * 0x100000001b3uL
        return (hash % 2176782336uL).toString(36).padStart(6, '0')
    }
}
