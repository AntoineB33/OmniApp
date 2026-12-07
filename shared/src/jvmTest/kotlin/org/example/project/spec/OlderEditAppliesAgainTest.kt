package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md`: *"Where edits contradict each other, directly or through the rules, the
 * newer one wins. An older edit gives way only where, and as long as, it contradicts newer ones: when that contradiction
 * disappears, it applies again."* With `calendar_requirements.md`: removing B places "x -> no B".
 *
 * The case: a block of a task that refuses "no screen" (older), a "no screen" period drawn inside it (newer: the block
 * gives way there), then the period removed (its "x" is newer still, so the period gives way, and the block applies
 * again over the whole of its span).
 */
class OlderEditAppliesAgainTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 9 * h

    private fun covered(state: SchedulerState, task: Any, from: Long, to: Long) =
        state.panels.filter { it.taskId == task }.any { it.startEpochMillis <= from && it.endEpochMillis >= to }

    @Test
    fun a_block_cut_by_a_newer_period_applies_again_when_that_period_is_removed() {
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        assertEquals(0.0, state.tasks.getValue(work).resilienceFor(PeriodKinds.NO_SCREEN), "the case needs a task that refuses no screen")

        state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", now + 2 * h, now + 4 * h, PanelPins(existence = true)))
        val from = now + 2 * h + h / 2
        val to = now + 3 * h
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, from, to))
        assertTrue(state.panels.none { it.taskId == work && it.endEpochMillis > from && it.startEpochMillis < to }, "the newer period did not win")

        val period = state.panels.single { it.isRestrictivePeriod && it.restrictiveKind == PeriodKinds.NO_SCREEN }
        state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(period.id))
        assertTrue(covered(state, work, now + 2 * h, now + 4 * h), "the older block did not apply again: ${state.panels.filter { it.taskId == work }.map { it.startEpochMillis to it.endEpochMillis }}")
    }
}
