package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/` (2026-12-04): behind the chip the line changes only by the user's edit and what it contradicts. So
 * the place a period, a Sleep window, an hour before bed or a screen break was dragged away from is left as it is —
 * the hole rule of 2026-10-07 that filled it from its edges ([SchedulerDomain] `vacatedPastFill`) is gone — and work
 * the dragged thing hid comes back there, since what contradicted it left.
 */
class VacatedPeriodFillTest {
    private val HOUR = 3_600_000L
    // Well behind the real clock, which is the reducer's line.
    private val DAY = 1_700_000_000_000L / (24 * HOUR) * (24 * HOUR)

    private fun at(hour: Double) = DAY + (hour * HOUR).toLong()
    private fun span(from: Double, to: Double) = TaskTimeRange(at(from), at(to))

    private fun oneTask(): Pair<SchedulerState, TaskId> {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false)
        return s to s.tasks.values.single { it.title == "Work" }.id
    }

    private fun withRecord(s: SchedulerState, id: TaskId, vararg ranges: TaskTimeRange) =
        s.copy(tasks = s.tasks + (id to s.tasks.getValue(id).copy(record = ranges.toList())))

    private fun withPeriod(s: SchedulerState, kind: String, from: Double, to: Double): Pair<SchedulerState, TaskPanel> {
        val next = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(kind, at(from), at(to)))
        return next to next.panels.single { it.restrictiveKind == kind && it.startEpochMillis == at(from) }
    }

    private fun move(s: SchedulerState, panel: TaskPanel, from: Double, to: Double) =
        SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel(panel.id, null, panel.title, at(from), at(to), PanelPins(existence = true)),
        )

    private fun inactivity(s: SchedulerState) = s.panels.filter { it.restrictiveKind == PeriodKinds.INACTIVITY }

    @Test
    fun a_period_dragged_away_gives_back_the_work_it_hid_and_fills_nothing() {
        val (s0, work) = oneTask()
        // The period was laid over the work: 10–11 is hidden under it.
        val (s1, period) = withPeriod(withRecord(s0, work, span(8.0, 12.0)), PeriodKinds.NO_SCREEN, 10.0, 11.0)
        assertEquals(listOf(span(8.0, 10.0), span(11.0, 12.0)), s1.tasks.getValue(work).record.sortedBy { it.startEpochMillis })
        val s2 = move(s1, period, 14.0, 15.0)
        assertEquals(listOf(span(8.0, 12.0)), s2.tasks.getValue(work).record, "what it hid is back, and nothing else")
        assertTrue(inactivity(s2).isEmpty())
        val undone = SchedulerReducer.reduce(SchedulerReducer.reduce(s2, SchedulerIntent.SetCalendarFocus(true)), SchedulerIntent.Undo)
        assertTrue(undone.panels.any { it.restrictiveKind == PeriodKinds.NO_SCREEN && it.startEpochMillis == at(10.0) }, "one undo puts it back")
    }

    @Test
    fun the_place_a_period_left_is_not_filled_whatever_its_edges() {
        val (s0, work) = oneTask()
        // Laid between two stretches of work, over nothing: it hid nothing.
        val (s1, period) = withPeriod(withRecord(s0, work, span(8.0, 10.0), span(11.0, 12.0)), PeriodKinds.NO_SCREEN, 10.0, 11.0)
        val s2 = move(s1, period, 14.0, 15.0)
        assertEquals(listOf(span(8.0, 10.0), span(11.0, 12.0)), s2.tasks.getValue(work).record.sortedBy { it.startEpochMillis }, "the same task on both sides gets nothing")
        assertTrue(inactivity(s2).isEmpty())
        val (s3, other) = withPeriod(withRecord(s0, work, span(8.0, 10.0)), PeriodKinds.NO_SCREEN, 10.0, 11.0)
        assertTrue(inactivity(move(s3, other, 14.0, 15.0)).isEmpty(), "different edges: no inactivity laid either")
    }

    /** A banked screen break dragged on the calendar from [from] to [to] (`calendarMoveOf`: the user's period of its kind). */
    private fun dragBreak(s: SchedulerState, from: TaskTimeRange, to: TaskTimeRange) =
        SchedulerReducer.reduce(
            s,
            SchedulerIntent.DragBlock(
                SchedulerIntent.AddRestrictivePeriod(PeriodKinds.BREAK_15MIN, to.startEpochMillis, to.endEpochMillis),
                listOf(from, TaskTimeRange(minOf(from.startEpochMillis, to.startEpochMillis), maxOf(from.endEpochMillis, to.endEpochMillis))),
            ),
        )

    /**
     * `docs/scheduler/` (2026-12-04): the place a dragged screen break left is NOT filled — the engine may not write behind
     * the chip; the user's removal "no <break>" is all that stands there.
     */
    @Test
    fun the_hole_a_dragged_break_leaves_is_not_filled() {
        val (s0, work) = oneTask()
        val s1 = withRecord(s0, work, span(8.0, 10.0), span(10.25, 12.0))
        val s2 = dragBreak(s1, span(10.0, 10.25), span(14.0, 14.25))
        assertTrue(inactivity(s2).isEmpty(), "no period chosen for it")
        assertEquals(listOf(span(8.0, 10.0), span(10.25, 12.0)), s2.tasks.getValue(work).record.sortedBy { it.startEpochMillis })
        assertEquals(
            listOf(span(10.0, 14.0)),
            s2.panels.filter { it.restrictiveKind == PeriodKinds.noPeriodKind(PeriodKinds.BREAK_15MIN) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
        )
    }

    /**
     * `docs/scheduler/`: a break the user drags over recorded work takes it away where the break refuses the task, in the
     * drag's own unit: one Ctrl+Z gives it back.
     */
    @Test
    fun a_break_dragged_over_work_takes_it_and_undo_gives_it_back() {
        val (s0, work) = oneTask()
        val s1 = withRecord(s0, work, span(8.0, 12.0)).copy(focusedWindow = org.example.project.scheduler.state.HistoryWindow.Calendar)
        val s2 = dragBreak(s1, span(14.0, 14.25), span(10.0, 10.25))
        assertEquals(listOf(span(8.0, 10.0), span(10.25, 12.0)), s2.tasks.getValue(work).record.sortedBy { it.startEpochMillis })
        val s3 = SchedulerReducer.reduce(s2, SchedulerIntent.Undo)
        assertEquals(listOf(span(8.0, 12.0)), s3.tasks.getValue(work).record, "given back, joined to what it was cut from")
        assertTrue(s3.panels.none { it.restrictiveKind == PeriodKinds.BREAK_15MIN })
    }

}
