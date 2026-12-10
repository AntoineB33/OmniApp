package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md` R106–R111: *"When a change on the line is due to element rules triggered by
 * a user edit and has no other reasons to be there, then when this reason disappears, the change is removed"* — its
 * example: `"A → B"`, add A, remove A, *"Now the line is empty again"*. Here A is a "no screen" period the user draws:
 * through the default rules it moves every 5min and 15min break after it (a stretch of 15 minutes of "no screen" ends
 * their windows). The edit taken back (Ctrl+Z: the edit no longer exists, not a "x -> no …" placed over it), the
 * drawing is the one before it, to the minute.
 */
class ConsequenceLeavesWithItsReasonTest {
    private val day = 86_400_000L
    private val h = 3_600_000L

    private fun breaks(line: DefaultRulesOracle.Line) =
        (line.breaks20.map { "20s" to it } + line.breaks5.map { "5min" to it } + line.breaks15.map { "15min" to it })
            .sortedBy { it.second.start }.map { (k, s) -> "$k ${s.start}..${s.end}" }

    @Test
    fun a_no_screen_period_drawn_then_taken_back_leaves_the_breaks_as_they_were() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            val t0 = 1_900_800_000_000L / day * day
            val now = t0 + 9 * h
            val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, focusedWindow = org.example.project.scheduler.state.HistoryWindow.Calendar)
            fun drawn(s: SchedulerState) = breaks(DrawnLine.of(s, now, now + day, TimeZone.UTC))
            val before = drawn(state)
            val edited = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, now + 2 * h, now + 2 * h + 30 * 60_000L))
            assertNotEquals(before, drawn(edited), "the edit must have consequences for the check to mean anything")
            val back = SchedulerReducer.reduce(edited, SchedulerIntent.Undo)
            assertEquals(state.panels, back.panels, "Ctrl+Z took the period back")
            assertEquals(before, drawn(back))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }
}
