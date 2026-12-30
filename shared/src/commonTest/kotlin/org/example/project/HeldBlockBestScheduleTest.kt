package org.example.project

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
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
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: *"Let's say there are only tasks A and B, both with
 * a presence ratio target evolution of 50%, and a minimum time target evolution of 1h. The line was empty, then gets
 * filled, and the user is dragging a 1h block of A."* — and, of such a drag, *"it already knows what is the best schedule
 * as the block moves"*.
 *
 * What is judged is the schedule, never the form of the script: at each position of the block, its cost against the best
 * one's ([best]). The cost is `docs/scheduler_score.md`'s two criteria at their default weights, the targets being the 50%
 * the example says, constant ([cost]).
 */
class HeldBlockBestScheduleTest {

    private val MIN = 60_000L
    private val HOUR = 60 * MIN

    /**
     * What a schedule may cost over the best one, in [cost]'s unit, and still be "very good": what one run 45 seconds short
     * of its minimum costs.
     */
    private val VERY_GOOD = 0.05

    /** And to be the best one as far as the calendar shows it: what one run 9 seconds short of its minimum costs. */
    private val BEST = 0.01

    @AfterTest
    fun closeTheCalendar() = CalendarHorizonFixture.close()

    /** Wednesday 2026-09-02, 10:00 UTC. */
    private val NOW = 1_788_343_200_000L

    /** A run of A ([a]) or of B, in hours. */
    private data class Run(val a: Boolean, val hours: Double) {
        override fun toString(): String = (if (a) "A" else "B") + "${(hours * 60).roundToInt()}min"
    }

    // ----- the best schedule -----------------------------------------------------------------------

    /**
     * What [runs], from the now line on, cost more than an endless 1h/1h alternation, which goes on after them.
     *
     * With `z` the time of A less the time of B, off its long-run mean, criterion 1 over a long time `T` is `T · ½∫z²` and
     * criterion 2 `T · Σ 2s(2 + s)` over the runs short of 1h by `s`; the alternation costs `1/24` an hour, `z` between -½
     * and ½. The alternation after the last run is what fixes `z` there: ½ after A, -½ after B.
     */
    private fun cost(runs: List<Run>): Double {
        var z = if (runs.last().a) 0.5 else -0.5
        var sum = 0.0
        for (r in runs.asReversed()) {
            val before = z - (if (r.a) r.hours else -r.hours)
            sum += r.hours * (z * z + z * before + before * before) / 6 - r.hours / 24
            val short = max(0.0, 1 - r.hours)
            sum += 2 * short * (2 + short)
            z = before
        }
        return sum
    }

    /** [before] runs of [length] ending with B where the block's run of A starts, that run to the block's end, then B for [after]. */
    private fun around(x: Double, before: Int, length: Double, after: Double): List<Run> =
        List(before) { Run(a = (before - it) % 2 == 0, length) } + Run(a = true, x + 1 - before * length) + Run(a = false, after)

    /**
     * **The best schedule with the block of A at [x] hours after the now line.** Either as many runs as whole hours before
     * the block, stretched alike — the block's own run starting before it — or, just before a whole hour, one more run and
     * each a little under its minimum. [no_filled_schedule_beats_the_best_one] holds it against every filled schedule.
     */
    private fun best(x: Double): List<Run> {
        val whole = floor(x + 1e-9).toInt()
        val d = 2.0 * whole + 1
        val t = x + 1
        val peak = max(0.5, (d * sqrt(2 * t * t + (2 * d * d - 1) / 12) - t) / (2 * d * d - 1))
        val stretched = around(x, whole, 2 * (t - peak) / d, peak + 0.5)
        val more = ceil(x - 1e-9).toInt()
        if (more == whole) return stretched
        val shortened = around(x, more, x / more, 1.0)
        return if (cost(shortened) < cost(stretched)) shortened else stretched
    }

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

    // ----- the app's -------------------------------------------------------------------------------

    /** The example's account: A and B, 1h each, no night, no break; and A's block of 1h, pinned by the hand, 2h30 ahead of [now]. */
    private fun account(now: Long): SchedulerState {
        var s = SchedulerState.empty()
        for (title in listOf("A", "B")) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), title))
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id(s, title), 60))
        }
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = emptyList(), automaticSchedule = false)
        val at = now + 150 * MIN
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(id(s, "A"), "A", at, at + HOUR, PanelPins(existence = true)))
        return s.copy(automaticSchedule = true)
    }

    private fun id(s: SchedulerState, title: String): TaskId = s.tasks.values.first { it.title == title }.id

    /** [s] with the hand holding the block [minutes] after [now]: the release's own move, on a copy (`calendarMovePreview`). */
    private fun heldAt(s: SchedulerState, now: Long, minutes: Long): SchedulerState {
        val block = s.panels.single { !it.auto && it.taskId == id(s, "A") }
        val at = now + minutes * MIN
        return SchedulerReducer.reduce(
            s.copy(automaticSchedule = false),
            SchedulerIntent.UpdateTaskPanel(block.id, block.taskId, block.title, at, at + HOUR, PanelPins(existence = true)),
        ).copy(automaticSchedule = true)
    }

    /** The runs [panels] draw from [now] to [until], whole ones only: the last, cut by [until], is left out. */
    private fun runsOf(s: SchedulerState, panels: List<TaskPanel>, now: Long, until: Long, what: String): List<Run> {
        val a = id(s, "A")
        val b = id(s, "B")
        val out = ArrayList<Run>()
        var at = now
        for (p in panels.filter { it.taskId == a || it.taskId == b }.sortedBy { it.startEpochMillis }) {
            if (p.endEpochMillis <= at || at >= until) continue
            assertTrue(p.startEpochMillis - at <= 1_000, "$what: nobody from ${(at - now) / MIN} to ${(p.startEpochMillis - now) / MIN} min")
            val hours = (p.endEpochMillis - at).toDouble() / HOUR
            val last = out.lastOrNull()
            if (last != null && last.a == (p.taskId == a)) out[out.size - 1] = last.copy(hours = last.hours + hours) else out += Run(p.taskId == a, hours)
            at = p.endEpochMillis
        }
        assertTrue(at >= until, "$what: planned to ${(at - now) / MIN} min only")
        return out.dropLast(1)
    }

    private class Judged(val minutes: Long, val runs: List<Run>, val best: List<Run>, val over: Double)

    private fun judge(minutes: Long, runs: List<Run>): Judged =
        best(minutes / 60.0).let { Judged(minutes, runs, it, cost(runs) - cost(it)) }

    private fun assertWithin(most: Double, what: String, judged: List<Judged>) {
        fun text(v: Double) = ((v * 10_000).roundToLong() / 10_000.0).toString()
        fun lines(of: List<Judged>) = of.joinToString("\n") { "  block at ${it.minutes} min: +${text(it.over)}  ${it.runs}, best ${it.best} then 1h each" }
        println("$what: ${judged.size} positions, worst +${text(judged.maxOf { it.over })}, mean +${text(judged.map { it.over }.average())}\n${lines(judged.sortedByDescending { it.over }.take(3))}")
        val missed = judged.filter { it.over > most }
        assertTrue(missed.isEmpty(), "$what: ${missed.size} of ${judged.size} positions cost over $most more than the best schedule\n${lines(missed.take(20))}")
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
    private fun drag(anticipating: Boolean, pressed: Long = 150): List<Judged> {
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

    @Test
    fun a_drag_that_starts_over_shows_the_best_schedule_where_the_block_rests() {
        // (its first minutes are definitive before the rest is planned: very good, not the best)
        assertWithin(VERY_GOOD, "a run at each position", drag(anticipating = false))
    }
}
