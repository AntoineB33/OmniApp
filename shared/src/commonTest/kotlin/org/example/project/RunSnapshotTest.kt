package org.example.project

import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerRunEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"For the rules generator however, when a new generated script is
 * published, it is applied and doesn't revert the display. When the rules generator starts, it takes a snapshot of the
 * current state of the line and the chip's position, and uses it to compute the generated script."*
 * (`docs/invariants/scheduler.md` § *The run's snapshot*.)
 */
class RunSnapshotTest {
    private val T0 = 1_700_000_000_000L + 12 * 3_600_000L
    private val MIN = 60_000L
    private val HOUR = 60 * MIN

    /** Runs what it is given on [inner], or keeps it while [hold] is set: a step whose answer is still to come. */
    private class HoldingDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
        var hold = false
        val held = ArrayList<Pair<CoroutineContext, Runnable>>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (hold) held += context to block else inner.dispatch(context, block)
        }

        fun release() {
            hold = false
            held.forEach { (c, b) -> inner.dispatch(c, b) }
            held.clear()
        }
    }

    @Test
    fun every_step_of_a_run_is_asked_at_the_chip_of_its_snapshot_and_its_publish_keeps_what_the_line_lived() = runTest {
        val scheduler = testScheduler
        fun now() = T0 + scheduler.currentTime
        val plan = HoldingDispatcher(StandardTestDispatcher(scheduler))
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val previousSink = SchedulerReducer.recordSchedulerRun
        val runs = ArrayList<SchedulerRunEntry>()
        SchedulerReducer.recordSchedulerRun = { runs += it }
        try {
            val engine =
                SchedulerEngine(
                    vm = vm,
                    clock = object : AppClock {
                        override fun nowMillis(): Long = now()
                    },
                    scope = backgroundScope,
                    tz = TimeZone.UTC,
                    deviceKind = DeviceKind.Desktop,
                    screenActive = { true },
                    planDispatcher = plan,
                    runReachMillis = 6 * HOUR,
                )
            val stages = mutableListOf<Long>()
            engine.stageSink = { stages += it }
            engine.start()
            val root = vm.state.value.rootListId
            vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
            vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task B"))
            advanceTimeBy(MIN)
            runCurrent()

            // A rule change starts a run (after the change's own ten seconds and the debounce); it is held in its third
            // step while the line lives on for five minutes.
            stages.clear()
            val task = vm.state.value.tasks.values.first { it.title == "Task A" }
            val changedAt = now()
            var late = 0
            engine.stageSink = { stages += it; if (now() > changedAt && ++late == 3) plan.hold = true }
            vm.dispatch(SchedulerIntent.SetTaskMinimumTime(task.id, 25))
            runCurrent()
            runs.clear()
            advanceTimeBy(5_000)
            repeat(20) { runCurrent() }
            assertTrue(plan.held.isNotEmpty(), "a step is in flight (stages ${stages.size}, late $late)")
            advanceTimeBy(5 * MIN)
            runCurrent()
            val lived = now()
            vm.dispatch(SchedulerIntent.AdvanceSchedule(lived))
            val behind = vm.state.value.panels.filter { it.endEpochMillis <= lived }.map { Triple(it.id, it.startEpochMillis, it.endEpochMillis) }.toSet()

            plan.release()
            repeat(40) { runCurrent() }

            // The run's steps: those after its instant ten seconds (a Replan), up to the next run's.
            val start = runs.indexOfFirst { it.kind == SchedulerRunEntry.Kind.Replan }
            assertTrue(start >= 0, "the run started: ${runs.map { it.kind }}")
            val steps = runs.drop(start + 1).takeWhile { it.kind == SchedulerRunEntry.Kind.Extension }
            assertTrue(steps.size >= 4, "the run went on past the hold: ${steps.size} steps")
            assertEquals(
                listOf(steps.first().nowMillis), steps.map { it.nowMillis }.distinct(),
                "every step asked at the snapshot's chip, the line five minutes on notwithstanding",
            )
            assertTrue(steps.first().nowMillis < lived - 4 * MIN, "the snapshot was taken before the line lived on")
            val after = vm.state.value.panels.filter { it.endEpochMillis <= lived }.map { Triple(it.id, it.startEpochMillis, it.endEpochMillis) }.toSet()
            assertTrue(behind.all { it in after }, "nothing the line lived was reverted: ${behind - after}")
            val runsAhead = vm.state.value.panels.filter { SchedulerDomain.isPlanRun(it) && it.endEpochMillis > lived }.sortedBy { it.startEpochMillis }
            assertTrue(runsAhead.zipWithNext().all { (a, b) -> a.endEpochMillis <= b.startEpochMillis }, "no two runs ahead overlap")
        } finally {
            SchedulerReducer.recordSchedulerRun = previousSink
        }
    }

    private fun run(id: String, task: TaskId, from: Long, to: Long) = TaskPanel(id, task, "A", from, to, auto = true)

    @Test
    fun a_published_step_lays_only_what_it_changed_from_the_chip_on_and_never_over_the_live_line() {
        val a = TaskId("a")
        val now = T0 + HOUR
        val straddler = run("auto/0", a, T0 + 30 * MIN, T0 + 90 * MIN)
        val untouched = run("auto/1", a, T0 + 2 * HOUR, T0 + 3 * HOUR)
        val before = SchedulerState.empty().copy(panels = listOf(straddler, untouched))
        // The step moved the straddler's end and added a run at 4 h; the live line laid its own run at 4:30 meanwhile.
        val after = before.copy(panels = listOf(straddler.copy(endEpochMillis = T0 + 80 * MIN), untouched, run("auto/2", a, T0 + 4 * HOUR, T0 + 5 * HOUR)))
        val live = before.copy(panels = listOf(straddler, untouched, run("auto/2", a, T0 + 270 * MIN, T0 + 300 * MIN)))
        val published = SchedulerReducer.reduce(live, SchedulerIntent.PublishPlanStep(before, after, now)).panels.sortedBy { it.startEpochMillis }
        assertEquals(
            listOf(
                T0 + 30 * MIN to now, // what the chip lived of the panel the step took away
                now to T0 + 80 * MIN, // the step's, from the chip on
                T0 + 2 * HOUR to T0 + 3 * HOUR,
                T0 + 4 * HOUR to T0 + 270 * MIN, // the step's run, cut around the live line's own
                T0 + 270 * MIN to T0 + 300 * MIN,
            ),
            published.map { it.startEpochMillis to it.endEpochMillis },
        )
        assertEquals(published.size, published.map { it.id }.toSet().size, "ids stay unique")
    }
}
