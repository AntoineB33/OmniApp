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
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"The rules generator must be able to resume its run after a program
 * sleep."* With *"A generated script must never change the left side of the chip"* and *"If the program gets
 * interrupted, this pace can be adjusted."*
 *
 * The program sleeps while a step of a run is in flight: that step's answer was asked for a line the chip has since
 * left, so it is dropped (nothing behind the chip moves), and the run goes on from the landing — no run from scratch
 * (whose first act would be the instantaneous scheduler's ten seconds at the landing).
 */
class RunResumesAfterSleepTest {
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
    fun a_run_the_program_slept_in_resumes_at_the_landing_and_its_stale_step_writes_nothing() = runTest {
        val scheduler = testScheduler
        var leap = 0L
        fun now() = T0 + scheduler.currentTime + leap
        val plan = HoldingDispatcher(StandardTestDispatcher(scheduler))
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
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
                // (a run to six hours ahead: enough steps to sleep in the middle of one, and a light test)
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

        // A rule change starts a run; three of its stages are published, and the program sleeps in the fourth.
        stages.clear()
        engine.stageSink = { stages += it; if (stages.size == 3) plan.hold = true }
        val task = vm.state.value.tasks.values.first { it.title == "Task A" }
        vm.dispatch(SchedulerIntent.SetTaskMinimumTime(task.id, 25))
        repeat(20) { runCurrent() }
        assertTrue(plan.held.isNotEmpty(), "a step is in flight when the program sleeps (stages ${stages.size})")
        val before = stages.size

        val sleepStart = now()
        leap += 2 * HOUR
        val landing = now()
        engine.reportTimeGap(sleepStart, landing)
        // (what a plan says of the breaks ahead of it is not on the line: those behind the chip are the record's)
        fun behind() = vm.state.value.panels.filter { it.startEpochMillis < landing && !it.screenBreak }.sortedBy { it.id }.map { Triple(it.id, it.startEpochMillis, it.endEpochMillis) } to
            engine.frozenBreaks.value?.breaks.orEmpty().filter { it.startMillis < landing }
        val afterWake = behind()

        // The step that slept is answered now, and the run goes on.
        plan.release()
        repeat(40) { runCurrent() }

        assertEquals(
            afterWake,
            behind(),
            "the step asked before the sleep changed nothing behind the chip",
        )
        val resumed = stages.drop(before)
        assertTrue(resumed.isNotEmpty(), "the run resumed after the landing")
        assertTrue(
            resumed.none { it == landing + SchedulerDomain.FIRST_DEFINITIVE_MILLIS },
            "no run from scratch at the landing (its ten seconds): ${resumed.map { (it - landing) / MIN }}",
        )
        assertTrue(resumed.first() >= landing + 10 * MIN, "it steps on from the line, at least ten minutes: ${(resumed.first() - landing) / MIN} min")
    }
}
