package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.Edited
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * **When the generator runs is what the generated script in force says** (`docs/scheduler/scheduler requirements.md`):
 * *"When q is lower, then a rules generator run will be faster and use less CPU resources to solve the optimization
 * problems, and the current generated script will trigger less frequently a new rules generator run"*.
 *
 * The engine waits for the instant the script names and runs the generator, whose own last script names the next one.
 * That closes a loop, so a script has a hard obligation: **it must ask for its next run in the future.** It once did not
 * — the due instant was read off the plan, which a refill could not always move past the line, every refill triggered
 * the next with no delay, and the desktop app came up as a tray icon whose window never presented a frame (2026-07-28).
 */
class NextRunRuleTest {
    private val HOUR = 60 * 60_000L
    private val T0 = 1_700_000_000_000L
    private val RUN_REACH_MILLIS = 6 * HOUR

    @Test
    fun the_lower_q_is_the_less_often_a_script_asks_for_a_run() {
        val covered = 28 * HOUR
        assertEquals(
            listOf(1L, 2L, 4L, 10L, 12L, 12L),
            listOf(1.0, 0.5, 0.25, 0.1, 0.05, 0.0).map { SchedulerDomain.nextRunAfterMillis(covered, it) / HOUR },
        )
        assertEquals(12 * HOUR, SchedulerDomain.nextRunAfterMillis(covered, Double.NaN))
    }

    @Test
    fun a_script_never_asks_for_its_next_run_at_once_nor_once_what_it_placed_is_used_up() {
        for (q in listOf(0.0, 0.25, 1.0)) for (covered in listOf(0L, 1L, 20_000L, 10 * 60_000L, HOUR, 3 * HOUR, 24 * HOUR, 365 * 24 * HOUR)) {
            val after = SchedulerDomain.nextRunAfterMillis(covered, q)
            assertTrue(after >= SchedulerDomain.FIRST_DEFINITIVE_MILLIS, "q $q, covering $covered: asked again $after ms after")
            if (covered >= 2 * SchedulerDomain.FIRST_DEFINITIVE_MILLIS) assertTrue(after <= covered / 2, "q $q, covering $covered: half of it is left when the next run comes")
        }
    }

    // ----- in the running engine -------------------------------------------------------------------

    private class Harness(val engine: SchedulerEngine, val vm: TaskSchedulerViewModel, val stages: MutableList<Long>, val scope: CoroutineScope)

    private fun TestScope.harness(initial: SchedulerState): Harness {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(initial = initial, store = null, saveDispatcher = Dispatchers.Default)
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val engine = SchedulerEngine(
            vm = vm,
            clock = object : AppClock { override fun nowMillis(): Long = T0 + scheduler.currentTime },
            scope = scope,
            deviceKind = DeviceKind.Desktop,
            screenActive = { true },
            runReachMillis = RUN_REACH_MILLIS,
        )
        val stages = ArrayList<Long>()
        engine.stageSink = { stages += it }
        engine.start()
        advanceTimeBy(1_001)
        runCurrent()
        return Harness(engine, vm, stages, scope)
    }

    /** (the default mode is off: with a screen on, a break due an hour in is pushed ahead of the chip, and the plan laid again around it) */
    private fun withATask(): SchedulerState {
        val empty = SchedulerState.empty().copy(
            sleep = SleepSchedule(sleepDurationMinutes = 0),
            modeSwitches = org.example.project.scheduler.domain.LineModes.switched(emptyList(), org.example.project.scheduler.domain.LineMode.IntensiveWhenScreenOn, false, 0L),
        )
        return SchedulerReducer.reduce(empty, SchedulerIntent.SetCellTitle(empty.lists[empty.rootListId]!!.cellIds[0], "A"))
    }

    @Test
    fun the_generator_runs_when_the_script_in_force_asks_for_it_and_not_before() = runTest {
        val h = harness(withATask())
        val first = h.vm.state.value.script
        val asked = assertNotNull(first.nextRunAtMillis(T0 + testScheduler.currentTime))
        assertTrue(asked > T0 + HOUR, "not at once: ${(asked - T0) / 60_000} min")
        h.stages.clear()
        advanceTimeBy(asked - (T0 + testScheduler.currentTime) - 1)
        runCurrent()
        assertEquals(emptyList(), h.stages, "nothing runs before the script asks for it")
        assertEquals(first, h.vm.state.value.script, "and the script in force stays the one published")
        advanceTimeBy(2)
        runCurrent()
        assertTrue(h.stages.isNotEmpty(), "the generator runs when it does")
        val second = h.vm.state.value.script
        assertEquals(GeneratedScript.By.Big, second.by)
        assertTrue(second.untilMillis > first.untilMillis, "it places further")
        assertEquals(first.plannedFromMillis, second.plannedFromMillis, "going on with the same plan")
        assertTrue(second.nextRunAtMillis(T0 + testScheduler.currentTime)!! > T0 + testScheduler.currentTime + HOUR, "and names its own next run")
    }

    @Test
    fun an_account_with_nothing_to_place_is_not_run_again_and_again() = runTest {
        // Nothing to place: what a run placed ends at the line whatever it does, which was read as "short" at every look.
        val h = harness(SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0)))
        h.stages.clear()
        advanceTimeBy(HOUR)
        runCurrent()
        assertEquals(emptyList(), h.stages, "an hour of the line with nothing to place and nothing asked")
    }

    @Test
    fun a_script_that_says_nothing_of_an_edit_is_not_replaced_for_one() = runTest {
        // The user may edit the script: without the lines that ask for the generator, nothing runs the big scheduler.
        val planned = harness(withATask()).also { it.scope.cancel() }.vm.state.value
        val silent = planned.copy(script = planned.script.copy(waiting = planned.script.waiting.filterNot { it.trigger is ChipIn || it.trigger is Edited }))
        assertNull(silent.script.nextRunAtMillis(T0))
        assertFalse(silent.script.runsAgainOnEdit)
        val h = harness(silent)
        val end = silent.script.untilMillis - SchedulerDomain.FIRST_DEFINITIVE_MILLIS
        advanceTimeBy(end - (T0 + testScheduler.currentTime) - 1)
        runCurrent()
        assertEquals(emptyList(), h.stages, "no instruction asks for the generator, so it does not run")
        assertEquals(silent.script, h.vm.state.value.script)
        assertNull(h.engine.lastRescheduleMillis)
        // "As soon as i_c has a schedule that is obviously wrong …, the instantaneous scheduler starts": what the script
        // placed is used up, and the next ten seconds would be empty.
        advanceTimeBy(2)
        runCurrent()
        assertEquals(silent.script.untilMillis, h.stages.first().let { it - it % 1000 }, "ten seconds, whatever the script says")
        // …and its script asks for the big scheduler, at once.
        assertTrue(h.stages.size > 1)
        assertEquals(GeneratedScript.By.Big, h.vm.state.value.script.by)
        assertTrue(h.vm.state.value.script.runsAgainOnEdit, "what stands now is a generator's script")
        assertTrue(SchedulerDomain.firstFreeMoment(h.vm.state.value.panels, end + 1) > silent.script.untilMillis + HOUR, "the line goes on being planned")
    }
}
