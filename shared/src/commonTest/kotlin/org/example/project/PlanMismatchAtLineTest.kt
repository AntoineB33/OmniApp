package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * The plan checked at the line ([SchedulerDomain.planMismatchAtLine]): the rules place the three dynamic periods as
 * a function of the line, so a plan built around one placement can be left, as the line advances, either empty
 * where somebody may run or running a task inside a break. The engine re-plans from the line on either, once per
 * mismatch. `docs/scheduler/scheduler requirements.md` requires no task anywhere, so an empty line the plan itself DECIDED
 * ([SchedulerState.plannedIdle]) is the plan, not a mismatch.
 */
class PlanMismatchAtLineTest {
    private val MIN = 60_000L
    private val NOW = 1_700_000_000_000L
    private val tz = TimeZone.UTC

    private fun account(panels: List<TaskPanel>): SchedulerState {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        val work = s.tasks.values.single { it.title == "Work" }.id
        // (no night: [NOW] is 22:13)
        return s.copy(sleep = org.example.project.scheduler.model.SleepSchedule(sleepDurationMinutes = 0, beforeBedMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, panels = panels.map { if (it.taskId != null) it.copy(taskId = work) else it })
    }

    private fun auto(id: String, start: Long, end: Long) =
        TaskPanel(id, org.example.project.scheduler.model.TaskId("placeholder"), "Work", start, end, auto = true)

    /** Twenty-five minutes away from the screen: what the next break is counted from. */
    private fun rest(endMillis: Long) = TaskPanel("rest/0", null, "away from screen and moving", endMillis - 25 * MIN, endMillis, periodKind = PeriodKinds.BREAK_5MIN)

    /** ([sinceBreak]: a break was taken, up to then) */
    private fun mismatch(s: SchedulerState, mode: Int = DynamicPeriods.MODE_AT_SCREEN, sinceBreak: Long = NOW - 5 * MIN) =
        SchedulerDomain.planMismatchAtLine(s, NOW, mode, SchedulerDomain.breakEnvironment(s, NOW, NOW + 1, tz, mode = mode, frozen = anchoredRecord(sinceBreak).copy(untilMillis = NOW, lineMillis = NOW)), tz)

    @Test
    fun a_plan_with_a_task_at_the_line_and_no_break_there_matches() {
        val s = account(listOf(auto("auto/0", NOW - 10 * MIN, NOW + 30 * MIN)))
        assertNull(mismatch(s))
    }

    @Test
    fun a_hole_at_the_line_where_somebody_may_run_is_a_mismatch() {
        // The plan left the line empty for a break that is not there (the mode keeps it ahead of the line): somebody may run, so
        // the line is idle.
        val s = account(listOf(auto("auto/0", NOW - 10 * MIN, NOW), auto("auto/1", NOW + 5 * MIN, NOW + 40 * MIN)))
        assertEquals("idle", mismatch(s, ChipMode.INTENSIVE)?.first())
    }

    @Test
    fun a_hole_the_plan_chose_to_leave_to_nobody_is_not_a_mismatch() {
        // The same hole, but the fill reported it as time it decided to leave to nobody: re-planning here would only
        // ask the question again, with time passing and nothing changed.
        val hole = org.example.project.scheduler.model.TaskTimeRange(NOW, NOW + 5 * MIN)
        val s = account(listOf(auto("auto/0", NOW - 10 * MIN, NOW), auto("auto/1", NOW + 5 * MIN, NOW + 40 * MIN)))
            .copy(plannedIdle = listOf(hole))
        assertNull(mismatch(s, ChipMode.INTENSIVE))
        // A planned hole elsewhere says nothing about this one.
        assertEquals("idle", mismatch(s.copy(plannedIdle = listOf(org.example.project.scheduler.model.TaskTimeRange(NOW + MIN, NOW + 5 * MIN))), ChipMode.INTENSIVE)?.first())
    }

    @Test
    fun a_task_inside_a_break_the_line_is_in_is_a_mismatch() {
        // The line entered the break five seconds ago, and the plan still has the on-screen task there.
        val s = account(listOf(auto("auto/0", NOW - 10 * MIN, NOW + 30 * MIN)))
        val lived = LivedLine(s, anchoredRecord(NOW - 60 * MIN - 5_000L), work = s.tasks.values.single { it.title == "Work" }.id)
        for (t in listOf(NOW - 5_001L, NOW)) lived.to(t)
        val env = SchedulerDomain.breakEnvironment(lived.state, NOW, NOW + 1, tz, frozen = lived.record)
        assertEquals("task inside a break", SchedulerDomain.planMismatchAtLine(s, NOW, DynamicPeriods.MODE_AT_SCREEN, env, tz)?.first())
    }

    @Test
    fun a_stretch_nobody_may_run_in_is_not_idle() {
        // A rest the user drew is over the line, and the only task is on screen: nobody may run.
        val s = account(listOf(rest(NOW + 5 * MIN), auto("auto/0", NOW - 10 * MIN, NOW), auto("auto/1", NOW + 5 * MIN, NOW + 40 * MIN)))
        assertNull(mismatch(s))
    }
}
