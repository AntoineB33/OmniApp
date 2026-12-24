package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * **Waking from device sleep is a JOURNEY of the now-line, never a landing** (`docs/scheduler/scheduler_requirements.md`):
 * the line moves over the stretch step by step, through the plan and the breaks the rules place there — the same it would
 * have met with the program awake.
 */
class NowLineSweepTest {

    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val NOW = 1_000_000_000_000L

    private val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
    private val lookAway = breaks.first { it.durationMillis == 20 * SEC }.title
    private val pose15 = breaks.first { it.durationMillis == 15 * MIN }.title

    @AfterTest
    fun resetSeams() {
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
    }

    // ----- the step ------------------------------------------------------------------------------

    /** One schedulable task with a [minutes] minimum execution time. */
    private fun oneTask(minutes: Int, title: String = "Solo"): SchedulerState {
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, title))
        val id = s.tasks.keys.first { s.tasks[it]!!.title == title }
        return SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id, minutes))
    }

    @Test
    fun the_step_is_the_smallest_minimum_execution_time_in_force_at_the_line() {
        // `side-dev/scheduler.py`'s `Walk._sweep_step`: the finest thing the walk can place is one task's
        // minimum, so a line that never skips a whole minimum never skips a placement it should have entered.
        assertEquals(45 * MIN, SchedulerDomain.sweepStepMillis(oneTask(45), NOW))

        // The SMALLEST of them, not the one that happens to sort first: a 5-minute task is a placement the
        // line would step over if it moved by the 45-minute one.
        var two = oneTask(45)
        two = SchedulerReducer.reduce(
            two,
            SchedulerIntent.SetCellTitle(two.lists[two.rootListId]!!.cellIds[1], "Quick"),
        )
        val quick = two.tasks.keys.first { two.tasks[it]!!.title == "Quick" }
        two = SchedulerReducer.reduce(two, SchedulerIntent.SetTaskMinimumTime(quick, 5))
        assertEquals(5 * MIN, SchedulerDomain.sweepStepMillis(two, NOW))

        // No minimum anywhere is no bound on the step: the journey is one commit, which is what an empty
        // account (and every `min_time == 0` task in the reference) asks for.
        assertNull(SchedulerDomain.sweepStepMillis(oneTask(0), NOW))
        assertNull(SchedulerDomain.sweepStepMillis(SchedulerState.empty(), NOW))
    }

    // ----- the journey ---------------------------------------------------------------------------

    private class Harness(var now: Long, initial: SchedulerState = SchedulerState.empty()) {
        val vm = TaskSchedulerViewModel(initial = initial, store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock { override fun nowMillis(): Long = now },
                scope = CoroutineScope(Dispatchers.Unconfined),
                // Awake and unlocked, which is what a machine that has just woken up reports — and what made
                // reading the mode at the arrival answer mode 1 for the whole night.
                screenActive = { true },
                speak = {},
            )

        /** Every position the line was seen at, with the mode it was asked in there. */
        fun walk(fromMillis: Long, toMillis: Long): List<Pair<Long, Int>> {
            val seen = mutableListOf<Pair<Long, Int>>()
            val job =
                CoroutineScope(Dispatchers.Unconfined).launch {
                    engine.nowMillis.collect { seen += it to engine.tpModeNow(it) }
                }
            engine.reportTimeGap(fromMillis, toMillis)
            job.cancel()
            // The flow replays its current value to a fresh collector, so the first entry is where the line
            // already was; the journey is everything after it.
            return seen.drop(1)
        }
    }

    @Test
    fun a_wake_walks_the_line_step_by_step_and_lands_on_the_wake_instant() {
        // Eight hours asleep, a 45-minute minimum: the line has ground to cover, so the journey is more than
        // one commit — and every one of its positions is a value the line really took.
        val h = Harness(now = NOW, initial = oneTask(45))
        val sleepStart = NOW - 8 * HOUR

        val walk = h.walk(sleepStart, NOW)
        assertTrue(walk.size > 1, "the line teleported: one commit for eight hours of ground ($walk)")
        assertEquals(NOW, walk.last().first, "the journey must end at the wake instant")
        assertEquals(setOf(DynamicPeriods.MODE_AWAY), walk.map { it.second }.toSet(), "caught up in mode \"rest\", a device unlocked at the arrival or not")
        assertEquals(DynamicPeriods.MODE_AT_SCREEN, h.engine.tpModeNow(NOW), "and out of it once there")
        assertEquals(NOW, h.engine.nowMillis.value)

        // Monotone, and no step wider than the minimum execution time in force — the line skipped no slot.
        var previous = sleepStart
        for ((at, _) in walk) {
            assertTrue(at > previous, "the line only ever moves forward: $previous then $at")
            assertTrue(
                at - previous <= 45 * MIN,
                "a step of ${(at - previous) / MIN}min steps over a 45-minute placement",
            )
            previous = at
        }
    }

    @Test
    fun an_ordinary_tick_is_still_one_commit() {
        // The step is a bound on the journey, not a cadence: a tick of thirty seconds is far inside the first
        // step, so nothing here costs more than it did — which is what keeps the sweep off ADR 0009's budget.
        val state = oneTask(45)
        val step = SchedulerDomain.sweepStepMillis(state, NOW)!!
        assertTrue(ADVANCE_TICK_SECONDS * SEC < step, "the production tick must be inside one step")

        // The line is seeded an hour back so the single commit is a value it had not already taken (a
        // StateFlow publishes no event for a value it is already at).
        val h = Harness(now = NOW - HOUR, initial = state)
        assertEquals(1, h.walk(NOW - 30 * SEC, NOW).size, "a 30-second gap is one commit")
    }

    private companion object {
        /** `SchedulerEngine`'s production advance cadence, in seconds. */
        const val ADVANCE_TICK_SECONDS = 30L
    }

    /** A ScreenBreak fixture guard: the three the README names are what the bars above are written against. */
    @Test
    fun the_fixture_is_the_three_the_readme_names() {
        assertEquals(3, breaks.size)
        assertTrue(breaks.any { it.durationMillis == 20 * SEC && it.intervalMillis == 20 * MIN })
        assertTrue(breaks.any { it.durationMillis == 5 * MIN && it.intervalMillis == HOUR })
        assertTrue(breaks.any { it.durationMillis == 15 * MIN && it.intervalMillis == 2 * HOUR })
    }
}
