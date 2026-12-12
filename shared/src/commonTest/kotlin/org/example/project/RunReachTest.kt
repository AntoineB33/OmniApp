package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.BarrenSearchPause
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler_score.md` § *How far a run goes* — requirements § *Two schedulers* (2026-11-30): the big scheduler
 * *"works on the schedule from now to infinity, depending on q"*. A run has no fixed end: it stops at the memory limit
 * on what it stores ([SchedulerDomain.PLAN_RUN_BUDGET] runs ahead of the line), and `q` decides how long its paid
 * search goes on buying nothing ([BarrenSearchPause]).
 */
class RunReachTest {

    @Test
    fun the_patience_grows_with_q_and_never_runs_out_at_one() {
        assertEquals(1, SchedulerDomain.barrenSearchPatienceSteps(0.0))
        assertEquals(2, SchedulerDomain.barrenSearchPatienceSteps(0.25))
        assertEquals(6, SchedulerDomain.barrenSearchPatienceSteps(0.5))
        assertEquals(54, SchedulerDomain.barrenSearchPatienceSteps(0.9))
        assertNull(SchedulerDomain.barrenSearchPatienceSteps(1.0), "q = 1: all the time the pace allows")
        assertEquals(1, SchedulerDomain.barrenSearchPatienceSteps(Double.NaN))
    }

    /** Which of the next [steps] steps are given search time, each one's search finding [gained] (by index). */
    private fun pattern(q: Double, steps: Int, gained: (Int) -> Boolean = { false }): List<Boolean> {
        val pause = BarrenSearchPause()
        return List(steps) { i ->
            val search = pause.searchThisStep()
            if (search) pause.searched(gained(i), q)
            search
        }
    }

    @Test
    fun the_work_budget_grows_with_q_and_is_unbounded_at_one() {
        assertEquals(0L, SchedulerDomain.runWorkBudgetMillis(0.0))
        assertEquals(60_000L, SchedulerDomain.runWorkBudgetMillis(0.25))
        assertEquals(180_000L, SchedulerDomain.runWorkBudgetMillis(0.5))
        assertNull(SchedulerDomain.runWorkBudgetMillis(1.0))
    }

    @Test
    fun a_barren_search_pauses_after_the_patience_and_probes_at_doubling_gaps() {
        // q = 0.25, patience 2: search, search, then 2 skipped, a probe, 4 skipped, a probe, 8 skipped…
        val p = pattern(0.25, 20)
        val searched = p.withIndex().filter { it.value }.map { it.index }
        assertEquals(listOf(0, 1, 4, 9, 18), searched)
    }

    @Test
    fun a_probe_that_gains_resumes_the_search_at_once() {
        // The probe at step 4 lowers the score: every step searches again until the patience runs out once more.
        val p = pattern(0.25, 12) { it == 4 }
        val searched = p.withIndex().filter { it.value }.map { it.index }
        assertEquals(listOf(0, 1, 4, 5, 6, 9), searched)
    }

    @Test
    fun at_q_one_the_search_never_pauses() {
        assertTrue(pattern(1.0, 300).all { it })
    }

    @Test
    fun the_gap_is_capped_at_a_day_of_steps() {
        val p = pattern(0.0, 2_000)
        val searched = p.withIndex().filter { it.value }.map { it.index }
        val gaps = searched.zipWithNext { a, b -> b - a - 1 }
        assertEquals(SchedulerDomain.BARREN_SEARCH_MAX_SKIP_STEPS, gaps.max())
        assertTrue(gaps.takeLast(3).all { it == SchedulerDomain.BARREN_SEARCH_MAX_SKIP_STEPS }, "$gaps")
    }

    /**
     * A run from scratch goes on past the old week until the plan holds the budget's runs ahead of the line — and no
     * further: it does not walk to the year's ceiling. The budget is lowered so the test walks a few steps.
     */
    @Test
    fun a_run_stops_at_the_stored_run_budget_not_at_a_fixed_reach() = runTest {
        val scheduler = testScheduler
        val t0 = 1_700_000_000_000L + 12 * 3_600_000L
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = t0 + scheduler.currentTime
                },
                scope = backgroundScope,
                planRunBudget = 6,
                planReachByWork = true,
                tz = TimeZone.UTC,
                deviceKind = DeviceKind.Desktop,
                screenActive = { true },
            )
        val stages = mutableListOf<Long>()
        engine.stageSink = { stages += it }
        engine.start()
        val root = vm.state.value.rootListId
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task B"))
        advanceTimeBy(5_000L)
        runCurrent()
        val now = t0 + scheduler.currentTime
        // (counted where the run counted: the plan's first ten seconds have passed since)
        val ahead = SchedulerDomain.planRunsAhead(vm.state.value.panels, t0)
        assertTrue(ahead >= 6, "the run went on until the budget: $ahead runs ahead, stages ${stages.map { (it - now) / 60_000 }} min")
        val front = vm.state.value.panels.filter { SchedulerDomain.isPlanRun(it) }.maxOf { it.endEpochMillis }
        assertTrue(front - now < 2 * 24 * 3_600_000L, "and stopped there, not at the ceiling: ${(front - now) / 3_600_000} h ahead")
        assertFalse(stages.isEmpty())
    }

    /** At `q = 0` the work budget is spent at once: a run from scratch stops a day ahead, never short of it. */
    @Test
    fun at_q_zero_a_run_reaches_the_floor_of_a_day() = runTest {
        val scheduler = testScheduler
        val t0 = 1_700_000_000_000L + 12 * 3_600_000L
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = t0 + scheduler.currentTime
                },
                scope = backgroundScope,
                planReachByWork = true,
                tz = TimeZone.UTC,
                deviceKind = DeviceKind.Desktop,
                screenActive = { true },
            )
        engine.start()
        vm.dispatch(SchedulerIntent.SetPlanResources(0.0))
        val root = vm.state.value.rootListId
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task B"))
        advanceTimeBy(5_000L)
        runCurrent()
        val now = t0 + scheduler.currentTime
        val front = vm.state.value.panels.filter { SchedulerDomain.isPlanRun(it) }.maxOf { it.endEpochMillis }
        val day = SchedulerDomain.PLAN_REACH_FLOOR_MILLIS
        assertTrue(front - now >= day - 3_600_000L, "at least a day: ${(front - now) / 60_000} min")
        assertTrue(front - now < 2 * day, "and no further at q = 0: ${(front - now) / 3_600_000} h")
    }
}
