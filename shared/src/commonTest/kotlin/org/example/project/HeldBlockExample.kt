package org.example.project

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.test.assertTrue
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*: *"Let's say there are only tasks A and B, both with
 * a presence ratio target evolution of 50%, and a minimum time target evolution of 1h. The line is initially empty, then gets
 * filled by the best schedule, and the user is dragging a 1h block of A."* — **the example's account, and what its schedules
 * cost over the best one**, for the plans the app finds ([HeldBlockBestScheduleTest]) and for what its script says
 * (`HeldScriptTest`).
 */
abstract class HeldBlockExample {

    protected val MIN = 60_000L
    protected val HOUR = 60 * MIN

    /**
     * What a schedule may cost over the best one, in [cost]'s unit, and still be "very good": what one run 45 seconds short
     * of its minimum costs.
     */
    protected val VERY_GOOD = 0.05

    /** And to be the best one as far as the calendar shows it: what one run 9 seconds short of its minimum costs. */
    protected val BEST = 0.01

    /** Wednesday 2026-09-02, 10:00 UTC. */
    protected val NOW = 1_788_343_200_000L

    /** A run of A ([a]) or of B, in hours. */
    protected data class Run(val a: Boolean, val hours: Double) {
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
    protected fun cost(runs: List<Run>): Double {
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
    protected fun around(x: Double, before: Int, length: Double, after: Double): List<Run> =
        List(before) { Run(a = (before - it) % 2 == 0, length) } + Run(a = true, x + 1 - before * length) + Run(a = false, after)

    /**
     * **The best schedule with the block of A at [x] hours after the now line.** Either as many runs as whole hours before
     * the block, stretched alike — the block's own run starting before it — or, just before a whole hour, one more run and
     * each a little under its minimum. [HeldBlockBestScheduleTest] holds it against every filled schedule.
     */
    protected fun best(x: Double): List<Run> {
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

    // ----- the app's -------------------------------------------------------------------------------

    /** The example's account: A and B, 1h each, no night, no break; and A's block of 1h, pinned by the hand, 2h30 ahead of [now]. */
    protected fun account(now: Long): SchedulerState {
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

    protected fun id(s: SchedulerState, title: String): TaskId = s.tasks.values.first { it.title == title }.id

    /** [s] with the hand holding the block [minutes] after [now]. */
    protected fun heldAt(s: SchedulerState, now: Long, minutes: Long): SchedulerState = heldAt(s, now + minutes * MIN)

    /** [s] with the hand holding the block at [at]: the release's own move, on a copy (`calendarMovePreview`). */
    protected fun heldAt(s: SchedulerState, at: Long): SchedulerState {
        val block = s.panels.single { !it.auto && it.taskId == id(s, "A") }
        return SchedulerReducer.reduce(
            s.copy(automaticSchedule = false),
            SchedulerIntent.UpdateTaskPanel(block.id, block.taskId, block.title, at, at + HOUR, PanelPins(existence = true)),
        ).copy(automaticSchedule = true)
    }

    /** The runs [panels] draw from [now] to [until], whole ones only: the last, cut by [until], is left out. */
    protected fun runsOf(s: SchedulerState, panels: List<TaskPanel>, now: Long, until: Long, what: String): List<Run> {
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

    protected class Judged(val minutes: Long, val runs: List<Run>, val best: List<Run>, val over: Double)

    protected fun judge(minutes: Long, runs: List<Run>): Judged =
        best(minutes / 60.0).let { Judged(minutes, runs, it, cost(runs) - cost(it)) }

    protected fun assertWithin(most: Double, what: String, judged: List<Judged>) {
        fun text(v: Double) = ((v * 10_000).roundToLong() / 10_000.0).toString()
        fun lines(of: List<Judged>) = of.joinToString("\n") { "  block at ${it.minutes} min: +${text(it.over)}  ${it.runs}, best ${it.best} then 1h each" }
        println("$what: ${judged.size} positions, worst +${text(judged.maxOf { it.over })}, mean +${text(judged.map { it.over }.average())}\n${lines(judged.sortedByDescending { it.over }.take(3))}")
        val missed = judged.filter { it.over > most }
        assertTrue(missed.isEmpty(), "$what: ${missed.size} of ${judged.size} positions cost over $most more than the best schedule\n${lines(missed.take(20))}")
    }
}
