package org.example.project.scheduler.domain

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerState

/** Which devices say it is sleep time and close the app ([Bedtime]). */
enum class BedtimeDevices(val label: String) {
    Every("Every device"),
    Phone("Phone only"),
    Off("Off"),
}

/**
 * User 2027-01-01: *"By default, 2 minutes before the sleep interval, it says it is sleep time and closes the app, and what
 * the app is able to stop to save battery during sleep like Bluetooth and Wifi"* — *"In the calendar two minutes before a
 * 'sleep' block."*
 */
object Bedtime {
    const val LEAD_MILLIS: Long = 2L * 60_000L
    const val TITLE: String = "Sleep time"
    const val MESSAGE: String = "It is sleep time."

    private const val DAY_MILLIS: Long = 24L * 60L * 60_000L

    /**
     * The first "sleep" block of the calendar whose [LEAD_MILLIS] is after [nowMillis], within two days: the sleep schedule's
     * nights, those dragged included, and the "sleep" periods the user placed. Blocks that touch are one: nobody is told to go
     * to sleep in the middle of a night. Asked when the state changes or a night is reached, never per tick.
     */
    fun nextSleep(state: SchedulerState, nowMillis: Long, timeZone: TimeZone): TaskTimeRange? {
        val from = nowMillis - DAY_MILLIS
        val until = nowMillis + 2 * DAY_MILLIS
        val nights = SchedulerDomain.projectedSleepPeriods(state, from, until, timeZone)
            .filter { it.kind == PeriodKinds.SLEEP }.map { TaskTimeRange(it.startMillis, it.endMillis) }
        // The fill's own copy of a night ("sleep/<day>") is the projection's, as of the last plan: the projection is the current one.
        val placed = PanelRepeats.expand(state, from, until, timeZone)
            .filter { it.restrictiveKind == PeriodKinds.SLEEP && !it.id.startsWith("sleep/") }
            .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        val merged = ArrayList<TaskTimeRange>()
        for (block in (nights + placed).filter { it.endEpochMillis > it.startEpochMillis }.sortedBy { it.startEpochMillis }) {
            val last = merged.lastOrNull()
            if (last != null && block.startEpochMillis <= last.endEpochMillis) {
                merged[merged.lastIndex] = last.copy(endEpochMillis = maxOf(last.endEpochMillis, block.endEpochMillis))
            } else {
                merged += block
            }
        }
        return merged.firstOrNull { it.startEpochMillis - LEAD_MILLIS > nowMillis }
    }
}
