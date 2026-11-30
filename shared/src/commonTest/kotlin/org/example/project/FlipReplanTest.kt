package org.example.project

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.DEFAULT_PLAN_RESOURCES
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerRunEntry
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * `docs/scheduler_score.md` § *After a mode flip* (user, 2026-11-30: *"there can't be any issues where the generated
 * script never starts the big scheduler again"*): a lock flips the mode class, the flip LAYS the instant schedule's
 * policy at once, and the big scheduler runs again [SchedulerDomain.flipReplanDelayMillis] later. Until then a flip
 * left the policy standing over the whole plan until the next rule change.
 */
class FlipReplanTest {
    private val start = 5L * 24 * 60 * 60 * 1_000

    @Test
    fun a_lock_lays_the_policy_then_the_big_scheduler_runs_again() = runTest {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        listOf("Daily", "Other").forEach { title ->
            val cell = assertNotNull(vm.state.value.lists[vm.state.value.rootListId]!!.cellIds.firstOrNull { vm.state.value.cells[it]?.taskId == null })
            vm.dispatch(SchedulerIntent.SetCellTitle(cell, title))
        }
        vm.dispatch(SchedulerIntent.SetSleepSchedule(SleepSchedule(sleepDurationMinutes = 0), todayEpochDay = 5L))
        val runs = mutableListOf<Pair<Long, SchedulerRunEntry.Kind>>()
        SchedulerReducer.recordSchedulerRun = { runs += scheduler.currentTime to it.kind }
        try {
            var unlocked = true
            val engine = SchedulerEngine(
                vm = vm,
                clock = object : AppClock { override fun nowMillis(): Long = start + scheduler.currentTime },
                scope = backgroundScope,
                deviceKind = DeviceKind.Desktop,
                screenActive = { unlocked },
                speak = {},
            )
            engine.start()
            advanceTimeBy(5_000)
            runCurrent()

            unlocked = false
            advanceTimeBy(2 * 60_000L)
            runCurrent()
            val flip = runs.firstOrNull { it.second == SchedulerRunEntry.Kind.ModeSwitch }
            assertNotNull(flip, "the lock laid no policy: ${runs.map { it.second }}")
            assertTrue(runs.none { it.first > flip.first && it.second == SchedulerRunEntry.Kind.Replan }, "re-planned at once")

            advanceTimeBy(SchedulerDomain.flipReplanDelayMillis(DEFAULT_PLAN_RESOURCES) + 60_000L)
            runCurrent()
            val again = runs.firstOrNull { it.first > flip.first && it.second == SchedulerRunEntry.Kind.Replan }
            assertNotNull(again, "the big scheduler never ran again after the flip: ${runs.map { it.second }}")
            assertTrue(
                again.first - flip.first >= SchedulerDomain.flipReplanDelayMillis(DEFAULT_PLAN_RESOURCES) - 1_000L,
                "it ran before q's wait was over",
            )
            // The reducer reads the line's mode through the last engine's seam: hand the next test an unlocked one.
            unlocked = true
            advanceTimeBy(2 * 60_000L)
            runCurrent()
        } finally {
            SchedulerReducer.recordSchedulerRun = {}
        }
    }

    @Test
    fun a_flapping_line_keeps_the_big_scheduler_busy_at_most_q_of_the_time_and_never_waits_forever() {
        val min = 60_000L
        val flip = 100 * min
        // No run measured yet: the flip's own wait.
        assertEquals(flip + SchedulerDomain.flipReplanDelayMillis(0.35), SchedulerDomain.flipReplanDueMillis(flip, 0.35, null, 0L))
        // A cheap last run: the flip's wait binds.
        assertEquals(flip + SchedulerDomain.flipReplanDelayMillis(0.35), SchedulerDomain.flipReplanDueMillis(flip, 0.35, flip - min, 10_000L))
        // A run that cost 20 min of work and ended at the flip, at q = 0.5: 20 more minutes of rest before the next.
        assertEquals(flip + 20 * min, SchedulerDomain.flipReplanDueMillis(flip, 0.5, flip, 20 * min))
        // However costly the last run and however low q, the script asks again within the ceiling.
        assertEquals(flip + SchedulerDomain.FLIP_REPLAN_MAX_MILLIS, SchedulerDomain.flipReplanDueMillis(flip, 0.0, flip, 600 * min))
        assertEquals(flip + SchedulerDomain.FLIP_REPLAN_MAX_MILLIS, SchedulerDomain.flipReplanDueMillis(flip, 0.01, flip, 600 * min))
    }
}
