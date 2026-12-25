package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.LivedLine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **The breaks drawn ahead are a generated script** (`docs/scheduler/scheduler_requirements.md` R75/R76, R79: *"The
 * generated script is changed only when the generator finds a new one or the user edits it"*; the ledger's stability
 * property): what the calendar draws at t₁ is a script the line will follow. So when the line LIVES exactly what was drawn up to t₂, the drawing made again at
 * t₂ is the same after t₂. A drawing that moved would be a script changed with no new run and no edit.
 *
 * Random pasts (one task that needs the eyes, at work wherever it may be, the devices locked and unlocked, the user acting now
 * and then), then t₂ a few minutes to a day after t₁.
 */
class DrawnFutureIsStableTest {
    private val sec = 1_000L
    private val min = 60_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    private var compared = 0

    private class Drift(val seed: Int, val t1: Long, val t2: Long, val first: List<String>, val again: List<String>)

    private fun breaks(line: DrawnLine, after: Long, before: Long): List<String> =
        (line.breaks20.map { "20s" to it } + line.breaks5.map { "5min" to it } + line.breaks15.map { "15min" to it })
            .filter { it.second.start >= after && it.second.start < before }
            .sortedBy { it.second.start }
            .map { (k, s) -> "$k ${DrawnLine.clock(s.start)}..${DrawnLine.clock(s.end)}" }

    private fun live(seed: Int): Drift? {
        val random = Random(seed)
        val t0 = 1_900_800_000_000L / day * day
        val account = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
            .let { SchedulerReducer.reduce(it, SchedulerIntent.SetCellTitle(it.lists[it.rootListId]!!.cellIds[0], "Work")) }
        val line = LivedLine(account, work = account.tasks.entries.first { it.value.title == "Work" }.key)
        fun step(now: Long, mode: Int) = line.to(now, mode)
        // The past: screen sessions and locks, as the fuzz lives them.
        var t = t0 + day + random.nextLong(day) / min * min
        val end = t + random.nextLong(30 * hour) / sec * sec
        var mode = DynamicPeriods.MODE_AT_SCREEN
        step(t, mode)
        while (t < end) {
            val stay =
                if (mode == DynamicPeriods.MODE_AT_SCREEN) (1 + random.nextInt(90)) * min
                else when (random.nextInt(3)) { 0 -> (1 + random.nextInt(120)) * sec; 1 -> (1 + random.nextInt(30)) * min; else -> (1 + random.nextInt(8)) * hour }
            val until = minOf(end, t + stay)
            while (t < until) {
                t = minOf(until, t + (1 + random.nextInt(60)) * sec)
                step(t, mode)
                if (random.nextInt(12) == 0) line.act(t, mode)
            }
            mode = if (mode == DynamicPeriods.MODE_AT_SCREEN) DynamicPeriods.MODE_AWAY else DynamicPeriods.MODE_AT_SCREEN
            step(t, mode)
        }
        if (mode != DynamicPeriods.MODE_AT_SCREEN) step(t, DynamicPeriods.MODE_AT_SCREEN)
        val t1 = t
        val window = 2 * day
        val first = DrawnLine.of(line.state, t1, t1 + window, TimeZone.UTC, line.record)
        // R51: the same input, the same logic: the same drawing (the default rules use no randomness).
        val twice = DrawnLine.of(line.state, t1, t1 + window, TimeZone.UTC, line.record)
        if (breaks(first, t1, t1 + window) != breaks(twice, t1, t1 + window)) return Drift(seed, t1, t1, breaks(first, t1, t1 + window), breaks(twice, t1, t1 + window))
        // What is drawn is what a chip at a screen leaves: in the modes on by default a lock ends the break it finds the chip in,
        // so the devices are locked well inside the nights, where none is.
        val drawn = (first.breaks5 + first.breaks15 + first.sleeps).filter { it.end > t1 }
        val resting = EyesRulesOracle.merge(drawn)
        val away = first.sleeps.filter { it.end > t1 }.map { EyesRulesOracle.Span(it.start + sec, it.end - sec) }.filter { it.end > it.start }
        fun awayAt(x: Long) = away.any { it.start <= x && x < it.end }
        var t2 = t1 + (5 + random.nextInt(24 * 60)) * min
        resting.firstOrNull { it.start <= t2 && t2 < it.end }?.let { t2 = it.end }
        if (t2 >= t1 + window - 12 * hour) return null
        // Live it: a step at every edge the drawing has and at most a minute apart between them.
        val edges = (away + drawn + first.breaks20).flatMap { listOf(it.start, it.end) }
            .filter { it in (t1 + 1) until t2 }.toCollection(java.util.TreeSet())
        var x = t1
        while (x < t2) {
            val next = minOf(t2, x + (1 + random.nextInt(60)) * sec, edges.ceiling(x + 1) ?: Long.MAX_VALUE)
            x = next
            step(x, if (awayAt(x)) DynamicPeriods.MODE_AWAY else DynamicPeriods.MODE_AT_SCREEN)
        }
        val again = DrawnLine.of(line.state, t2, t1 + window, TimeZone.UTC, line.record)
        // Compared on what both drawings reach with the past of the first behind them: the next half day.
        val a = breaks(first, t2, t2 + 12 * hour)
        val b = breaks(again, t2, t2 + 12 * hour)
        compared += a.size
        return if (a == b) null else Drift(seed, t1, t2, a, b)
    }

    @Test
    fun a_line_that_lives_what_was_drawn_draws_the_same_future() {
        DrawnLine.zone = java.time.ZoneOffset.UTC
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        val drifts =
            try {
                SEEDS.mapNotNull(::live)
            } finally {
                java.util.TimeZone.setDefault(zone)
            }
        println("${SEEDS.count()} drawings lived, $compared breaks compared, ${drifts.size} drawn again differently")
        assertTrue(compared > 10 * SEEDS.count(), "too few breaks compared ($compared): the check would pass on nothing")
        for (d in drifts.take(3)) {
            println("\nseed ${d.seed}: drawn at ${DrawnLine.clock(d.t1)}, lived to ${DrawnLine.clock(d.t2)}")
            val n = maxOf(d.first.size, d.again.size)
            for (i in 0 until minOf(n, 12)) println("  %-40s %s".format(d.first.getOrNull(i) ?: "—", d.again.getOrNull(i) ?: "—"))
        }
        assertTrue(drifts.isEmpty(), "${drifts.size} of ${SEEDS.count()} drawings changed once lived (printed above)")
    }

    private companion object {
        val SEEDS = (System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it }) ?: (1..150)
    }
}
