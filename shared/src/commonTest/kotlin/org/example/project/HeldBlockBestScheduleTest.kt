package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: *"Let's say there are only tasks A and B, both with
 * a presence ratio target evolution of 50%, and a minimum time target evolution of 1h. The line is initially empty, then gets
 * filled by the best schedule, and the user is dragging a 1h block of A."* — and, of such a drag, *"it already knows what is
 * the best schedule as the block moves"*.
 *
 * What is judged is the schedule, never the form of the script: at each position of the block, its cost against the best
 * one's ([best]). The cost is `docs/scheduler_score.md`'s two criteria at their default weights, the targets being the 50%
 * the example says, constant ([cost]).
 */
class HeldBlockBestScheduleTest : HeldBlockExample() {

    @AfterTest
    fun closeTheCalendar() = CalendarHorizonFixture.close()

    /** The least cost of every filled schedule whose runs start and end on a grid of 3 minutes, the block at [x] cells. */
    private fun leastOnGrid(x: Int): Double {
        val n = 20
        val h = 1.0 / n
        val reach = 5 * n / 2
        val zs = 2 * reach + 1
        val lengths = n + 1
        fun at(z: Int, task: Int, length: Int) = (z * 2 + task) * lengths + length
        fun short(length: Int): Double = (1 - length * h).let { s -> if (length >= n) 0.0 else 2 * s * (2 + s) }
        var costs = DoubleArray(zs * 2 * lengths) { Double.POSITIVE_INFINITY }
        for (z in 0 until zs) for (task in 0..1) costs[at(z, task, 0)] = 0.0
        var least = Double.POSITIVE_INFINITY
        for (t in 0 until x + 5 * n) {
            val next = DoubleArray(costs.size) { Double.POSITIVE_INFINITY }
            for (z in 0 until zs) for (task in 0..1) for (length in 0..n) {
                val c = costs[at(z, task, length)]
                if (c == Double.POSITIVE_INFINITY) continue
                for (then in 0..1) {
                    if (then != 0 && t in x until x + n) continue // (the block: A is there)
                    if (length == 0 && then != task) continue
                    val to = z + (if (then == 0) 1 else -1)
                    if (to !in 0 until zs) continue
                    val z0 = (z - reach) * h
                    val z1 = (to - reach) * h
                    val sum = c + (if (then != task) short(length) else 0.0) + h * (z0 * z0 + z0 * z1 + z1 * z1) / 6 - h / 24
                    val k = at(to, then, if (then != task) 1 else minOf(n, length + 1))
                    if (sum < next[k]) next[k] = sum
                }
            }
            costs = next
            if (t + 1 >= x + n) least = minOf(least, costs[at(reach + n / 2, 0, n)], costs[at(reach - n / 2, 1, n)])
        }
        return least
    }

    @Test
    fun no_filled_schedule_beats_the_best_one() {
        for (x in 0..80 step 3) {
            val b = cost(best(x / 20.0))
            val grid = leastOnGrid(x)
            assertTrue(b <= grid + 1e-4, "block at ${x * 3} min: ${best(x / 20.0)} costs $b, a schedule of the grid $grid")
            assertTrue(grid <= b + 2e-3, "block at ${x * 3} min: the grid, 3 min apart, comes near $b: $grid")
        }
    }

    /** With no block held, the example is an endless 1h/1h alternation. */
    @Test
    fun the_plan_with_no_block_is_the_best_one() {
        val s = account(NOW).let { s -> s.copy(panels = s.panels.filter { it.auto }) }
        val until = NOW + 12 * HOUR
        val runs = runsOf(s, SchedulerDomain.fillSchedule(s, NOW, TimeZone.UTC, until), NOW, until, "no block")
        println("no block: +${cost(runs)} $runs")
        assertTrue(cost(runs) <= VERY_GOOD, "costs ${cost(runs)} more than 1h each: $runs")
    }

    /** What the plan costs over the best one at each of [positions], in minutes, planned to eight hours past the block. */
    private fun planned(positions: List<Long>): List<Judged> {
        val s = account(NOW)
        return positions.map { x ->
            val held = heldAt(s, NOW, x)
            val until = NOW + (x + 9 * 60) * MIN
            judge(x, runsOf(held, SchedulerDomain.fillSchedule(held, NOW, TimeZone.UTC, until), NOW, until, "block at $x min"))
        }
    }

    /**
     * Every minute: the best schedule has one run more just before each whole hour, where a search that lays its runs from the line
     * is the furthest from it — the block's own run is cut short there, and every run between the two would have to move for it.
     */
    @Test
    fun the_plan_at_each_minute_of_six_hours_is_the_best_one() {
        assertWithin(BEST, "a plan from scratch", planned((0L..360L).toList()))
    }

    /** The further the block, the more runs share the difference: a day and a half away, still the best. */
    @Test
    fun the_plan_is_the_best_one_however_far_the_block() {
        val aroundTheHours = (7L..36L).flatMap { h -> listOf(h * 60 - 1, h * 60) }
        assertWithin(BEST, "a plan from scratch, far", planned((aroundTheHours + (360L..2_160L step 37)).sorted()))
    }

    /** The drag itself, through the engine: the press [pressed] minutes ahead, its run let to plan its whole reach, then the hand moves. */
    private fun drag(anticipating: Boolean, pressed: Long = 150, calculated: Boolean = false): List<Judged> {
        val judged = ArrayList<Judged>()
        CalendarHorizonFixture.show(12 * HOUR)
        runTest {
            val clock = testScheduler
            fun now() = NOW + clock.currentTime
            val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
            val engine =
                SchedulerEngine(
                    vm = vm, clock = object : AppClock { override fun nowMillis(): Long = now() }, scope = backgroundScope,
                    tz = TimeZone.UTC, deviceKind = DeviceKind.Desktop, screenActive = { true }, runReachMillis = 12 * HOUR,
                )
            engine.anticipates = { _, _, _ -> anticipating }
            engine.calculatesHeld = calculated
            val s = account(NOW)
            engine.planHeld(heldAt(s, NOW, pressed))
            settle(this)
            for (x in listOf(150L, 130, 110, 90, 70, 50, 30, 0, 60, 120, 180, 210, 240)) {
                val from = now()
                val held = heldAt(s, from, x)
                engine.planHeld(held)
                runCurrent()
                if (!anticipating) settle(this)
                val shown = engine.heldPlan.value
                assertTrue(shown != null && shown.source === held, "block at $x min: its position is the one answered")
                val until = from + (x + 60 + 180) * MIN
                judged += judge(x, runsOf(held, shown.planned.panels, from, until, "block at $x min"))
            }
            engine.planHeld(null)
        }
        return judged
    }

    /** Lets a run plan its whole reach, ten minutes of the line every ten seconds. */
    private fun settle(scope: TestScope) {
        scope.advanceTimeBy(15 * MIN)
        scope.runCurrent()
    }

    @Test
    fun a_drag_that_anticipates_shows_the_best_schedule_as_the_block_moves() {
        // (pressed at 50 min, the block's panel is stretched to 110 min: moved to the line, the block lies inside it)
        for (pressed in listOf(150L, 50, 100)) assertWithin(BEST, "pressed at $pressed min, then moved", drag(anticipating = true, pressed))
    }

    /** As in the app, where the example's schedule is calculated ([org.example.project.scheduler.domain.EqualTasks]). */
    @Test
    fun a_drag_that_is_calculated_shows_the_best_schedule_as_the_block_moves() {
        for (pressed in listOf(150L, 50, 100)) assertWithin(0.0005, "pressed at $pressed min, calculated", drag(anticipating = false, pressed, calculated = true))
    }

    @Test
    fun a_drag_that_starts_over_shows_the_best_schedule_where_the_block_rests() {
        // (its first minutes are definitive before the rest is planned: very good, not the best)
        assertWithin(VERY_GOOD, "a run at each position", drag(anticipating = false))
    }
}
