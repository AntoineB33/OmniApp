package org.example.project

import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKinds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/** PRD §9: what of a run the line has passed is recorded. */
class RecordedWorkTest {

    private val HOUR = 3_600_000L
    private val NOW = 1_000_000_000_000L

    /** A single on-screen task "Solo". */
    private fun oneTask(): Pair<SchedulerState, TaskId> {
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "Solo"))
        val solo = s.tasks.keys.first { s.tasks[it]!!.title == "Solo" }
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(solo, 45))
        return s to solo
    }

    /** An elapsed 3-hour auto panel, the shape the advance tick banks. */
    private fun elapsedPanel(state: SchedulerState, taskId: TaskId) =
        state.copy(
            panels = state.panels + TaskPanel(
                id = "auto/0",
                taskId = taskId,
                title = "Solo",
                startEpochMillis = NOW - 3 * HOUR,
                endEpochMillis = NOW,
                auto = true,
            ),
        )

    private fun sortedRecord(state: SchedulerState, taskId: TaskId) =
        state.tasks[taskId]!!.record.sortedBy { it.startEpochMillis }

    @Test
    fun an_elapsed_run_is_recorded_whole() {
        val (s0, solo) = oneTask()
        val s = elapsedPanel(s0, solo)
        val advanced = SchedulerReducer.reduce(s, SchedulerIntent.AdvanceSchedule(NOW))
        val record = advanced.tasks[solo]!!.record
        assertEquals(1, record.size)
        assertEquals(NOW - 3 * HOUR to NOW, record[0].startEpochMillis to record[0].endEpochMillis)
        assertTrue(advanced.panels.none { it.inactivity }, "nothing is materialized")
    }

    /** Anomaly 2026-12-22: a lock known when the run ends is not worked over by a task that needs a screen. */
    @Test
    fun nothing_that_needs_a_screen_is_recorded_where_no_device_was_unlocked() {
        val (s0, solo) = oneTask()
        val away = listOf(TaskTimeRange(NOW - 2 * HOUR, NOW - HOUR))
        val locked = away.map { BreakMachine.Rest(it.startEpochMillis, it.endEpochMillis, ChipMode.RESTING) }
        SchedulerReducer.frozenScreenBreaks = { FrozenScreenBreaks(emptyList(), NOW, away = away, passed = locked) }
        try {
            fun banked(s: SchedulerState) =
                sortedRecord(SchedulerReducer.reduce(elapsedPanel(s, solo), SchedulerIntent.AdvanceSchedule(NOW)), solo)
            assertEquals(listOf(TaskTimeRange(NOW - 3 * HOUR, NOW - 2 * HOUR), TaskTimeRange(NOW - HOUR, NOW)), banked(s0))
            val offScreen = s0.copy(tasks = s0.tasks + (solo to s0.tasks.getValue(solo).withResilience(PeriodKinds.NO_SCREEN, 1.0)))
            assertEquals(listOf(TaskTimeRange(NOW - 3 * HOUR, NOW)), banked(offScreen))
        } finally {
            SchedulerReducer.frozenScreenBreaks = { null }
        }
    }

    /** No task is in a "sleep": a stored run over one is recorded outside it alone. */
    @Test
    fun nothing_is_recorded_over_a_sleep() {
        val (s0, solo) = oneTask()
        val night = TaskPanel("sleep/1", null, "Sleep", NOW - 4 * HOUR, NOW - HOUR, sleep = true)
        val s = elapsedPanel(s0, solo).let { it.copy(panels = it.panels + night) }
        val record = sortedRecord(SchedulerReducer.reduce(s, SchedulerIntent.AdvanceSchedule(NOW)), solo)
        assertEquals(listOf(NOW - HOUR to NOW), record.map { it.startEpochMillis to it.endEpochMillis })
    }
}
