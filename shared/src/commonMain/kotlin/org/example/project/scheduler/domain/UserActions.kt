package org.example.project.scheduler.domain

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.ui.SecondsByDay

/**
 * **The "user actions" of a device as rows of the account** (`docs/scheduler/calendar_requirements.md` § *User actions on
 * devices*, `scheduler_requirements.md`: one line per account): the seconds the user acted in, up to [ROW_SPAN_SECONDS]
 * of them a row, kept beside the device's activity sessions under [DeviceAssociation.actionsDeviceId] and travelling with
 * them. A row starts and ends at its first second, so nothing that reads sessions takes it for a stretch of activity; its
 * seconds are in [ActiveSessionRecord.kind], one bit each. Never which key, never where the pointer was.
 */
@OptIn(ExperimentalEncodingApi::class)
object UserActions {
    /** The stretch a row covers at most. Only a row past it is sent, so each is sent once ([isClosed]). */
    const val ROW_SPAN_SECONDS: Long = 20 * 60L

    /** How long a device keeps the account's actions; the server keeps them [SERVER_KEPT_MILLIS]. */
    const val KEPT_MILLIS: Long = 90L * 24 * 60 * 60_000
    const val SERVER_KEPT_MILLIS: Long = 7L * 24 * 60 * 60_000

    private const val PREFIX = "a1:"

    fun rowOf(actionsDeviceId: String, seconds: List<Long>, updatedAtMillis: Long): ActiveSessionRecord {
        val first = seconds.min()
        val bytes = ByteArray(((seconds.max() - first) / 8 + 1).toInt())
        for (s in seconds) {
            val i = (s - first).toInt()
            bytes[i ushr 3] = (bytes[i ushr 3].toInt() or (1 shl (i and 7))).toByte()
        }
        return ActiveSessionRecord(actionsDeviceId, first * 1000, first * 1000, updatedAtMillis, PREFIX + Base64.encode(bytes))
    }

    /** The seconds of a row, in order; none where it is not one, or cannot be read. */
    fun secondsOf(row: ActiveSessionRecord): List<Long> {
        if (!row.kind.startsWith(PREFIX)) return emptyList()
        val bytes = runCatching { Base64.decode(row.kind.removePrefix(PREFIX)) }.getOrNull() ?: return emptyList()
        val first = row.startMillis / 1000
        return (0 until bytes.size * 8).filter { bytes[it ushr 3].toInt() shr (it and 7) and 1 == 1 }.map { first + it }
    }

    /** Whether no second can be added to a row starting at [startMillis] any more. */
    fun isClosed(startMillis: Long, nowMillis: Long): Boolean = nowMillis >= startMillis + ROW_SPAN_SECONDS * 1000

    /** [open] (the device's last row) with [seconds] added, and the rows they start: what is to be written. */
    fun grown(open: ActiveSessionRecord?, actionsDeviceId: String, seconds: List<Long>, updatedAtMillis: Long): List<ActiveSessionRecord> {
        val rows = ArrayList<List<Long>>()
        var row = open?.let(::secondsOf).orEmpty()
        for (s in seconds.distinct().sorted()) {
            if (row.isNotEmpty() && s - row.first() !in 0 until ROW_SPAN_SECONDS) {
                rows += row
                row = emptyList()
            }
            row = row + s
        }
        if (row.isNotEmpty()) rows += row
        return rows.map { rowOf(actionsDeviceId, it, updatedAtMillis) }.filterNot { it.startMillis == open?.startMillis && it.kind == open.kind }
    }
}

/**
 * **Where the user acted on the devices of the account**, one bit a second by UTC day: this device's as they happen, the
 * others' as they arrive. Any thread adds and reads (a day is replaced, never changed in place).
 */
class AccountActions {
    private val days = MutableStateFlow<Map<Long, LongArray>>(emptyMap())

    /** Moves on at each change: what a drawing of them reads, to draw again. */
    val changes: StateFlow<Map<Long, LongArray>> = days.asStateFlow()

    /** Adds [seconds] (epoch seconds). Those that were not there. */
    fun add(seconds: List<Long>): List<Long> {
        if (seconds.isEmpty()) return emptyList()
        while (true) {
            val held = days.value
            val changed = HashMap<Long, LongArray>()
            val new = seconds.filter { s ->
                val day = s.floorDiv(SecondsByDay.SECONDS_PER_DAY)
                SecondsByDay.mark(changed.getOrPut(day) { held[day]?.copyOf() ?: SecondsByDay.emptyDay() }, s)
            }
            if (new.isEmpty() || days.compareAndSet(held, held + changed)) return new
        }
    }

    operator fun contains(second: Long): Boolean {
        var found = false
        forEachSecond(second, second + 1) { found = true }
        return found
    }

    fun forEachSecond(fromSecond: Long, untilSecond: Long, each: (Long) -> Unit) {
        val held = days.value
        SecondsByDay.forEachIn({ held[it] }, fromSecond, untilSecond, each)
    }

    fun clear() {
        days.value = emptyMap()
    }
}
