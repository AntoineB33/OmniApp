package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.spec.EyeBreaksTest.Companion.clock
import org.example.project.spec.EyeBreaksTest.Companion.modes
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/**
 * **A day lived at random through [BreakMachine]** — the user acting here and there, screens on and off, the modes switched — and what
 * is ahead at its end, held against [EyesRulesOracle]: the machine keeps only what a goal can still read.
 */
class BreakMachineFuzzTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val sleeps = List(6) { Span((it * 24 - 2) * hour + 50 * min, (it * 24 + 6) * hour + 50 * min) }
    private val beds = sleeps.map { Span(it.start - hour, it.start) }
    private val up = 7 * hour

    /** The chip's mode from [start] on, up to the next. */
    private class Turn(val start: Long, val on: List<LineMode>, val screen: Boolean)

    private fun live(seed: Int, otherGoals: Boolean): String? {
        val r = Random(seed)
        val to = up + 2 * hour + r.nextLong(18 * hour)
        fun spans(n: Int, most: Int) = List(r.nextInt(n + 1)) { val a = up + r.nextLong((to + 2 * hour - up) / 1000) * 1000; Span(a, a + (1 + r.nextInt(most * 60)) * 1000L) }
        val turns = ArrayList<Turn>()
        var at = up
        while (at < to) {
            // (most of the time a day of the default modes: a screen on, then none)
            val usual = r.nextInt(3) > 0
            turns += Turn(at, if (usual) listOf(LineMode.IntensiveWhenScreenOn) else LineMode.entries.shuffled(r).take(r.nextInt(4)), if (usual) turns.size % 2 == 0 else r.nextBoolean())
            at += 1 + r.nextLong(if (r.nextInt(3) == 0) 6 * hour else 50 * min)
        }
        val acts = List(r.nextInt(60)) { up + 1 + r.nextLong(to - up) }.filter { it < to }.distinct().sorted()
        val line = Line(
            now = up, until = to, sleeps = sleeps, beforeBeds = beds, resting = spans(3, 40) + beds, less = spans(2, 200),
            refused = if (r.nextInt(3) == 0) spans(2, 40).map { Kind.B5.label to it } else emptyList(),
            placed = if (r.nextInt(3) == 0) spans(3, 20).filter { it.start > up }.map { EyesRulesOracle.Break(Kind.B5, it) } else emptyList(),
        ).let { if (otherGoals) it.copy(goals = EyeBreaksTest.goals(r)) else it }
        val read = EyeBreaksTest.read(line)
        val (around, specs) = read.around to read.specs

        var s = BreakMachine.initial(up)
        val events = ArrayList<Event>()
        val steps = turns.map { it.start to it } + acts.map { it to null } + List(20) { up + r.nextLong(to - up) to Unit } + (to to Unit)
        for ((t, what) in steps.sortedWith(compareBy({ it.first }, { if (it.second is Turn) 0 else 1 }))) s = when (what) {
            is Turn -> BreakMachine.switchMode(BreakMachine.advance(s, t, around, specs, events), LineModes.atChip(what.on, what.screen), events)
            null -> BreakMachine.act(s, t, around, specs, events)
            else -> BreakMachine.advance(s, t, around, specs, events)
        }
        val lived = LinkedHashMap<Long, Long>()
        val open = LinkedHashMap<Long, Long>()
        for (e in events) when (e) {
            is Event.Started -> if (!e.byUser) { lived[e.startMillis] = e.endMillis; open[e.startMillis] = e.endMillis }
            is Event.Cut -> { lived[e.startMillis] = e.atMillis; open.remove(e.startMillis) ?: return "seed $seed: $e, which was not entered" }
            is Event.Ended -> if (!e.byUser) { val end = open.remove(e.startMillis); if (end != null && end != e.endMillis) return "seed $seed: $e, but it was to end at $end" }
            is Event.Due -> return "seed $seed: $e is the engine's to say"
        }
        val inside = BreakMachine.activesOf(s).filter { !it.byUser }.associate { it.startMillis to it.endMillis }
        if (open != inside) return "seed $seed: what the events say is not what the line is in: ${open - inside.keys} / ${inside - open.keys}"

        val went = turns.mapIndexed { k, t -> EyesRulesOracle.atChip(t.on.map(modes::getValue), t.screen, Span(t.start, turns.getOrNull(k + 1)?.start ?: (to + 1))) }
        fun breaks(l: Map<Long, Long>) = l.filter { it.value > it.key }.map { EyesRulesOracle.Break(Kind.B5, Span(it.key, it.value)) }
        fun said(d: Line) = "\n   turns " + turns.joinToString { clock(it.start) + " " + it.on.joinToString("+") { m -> m.name } + (if (it.screen) " on" else " off") } + "\n   " + EyeBreaksTest.told(d)
        // Entered where no mode, nor any action, was.
        val behind = line.copy(now = to, until = to + (if (otherGoals) 20 else 14) * hour, breaks = breaks(lived), actions = acts, modes = went)
        for (b in behind.breaks) {
            went.firstOrNull { it.eyes && it.span.start < b.span.end && b.span.start < minOf(it.span.end, to) }?.let { return "seed $seed: in the break of ${clock(b.span.start)} a mode refuses it" + said(behind) }
            acts.firstOrNull { b.span.start <= it && it < b.span.end }?.let { return "seed $seed: an action in the break of ${clock(b.span.start)}" + said(behind) }
        }
        val ahead = BreakMachine.predict(s, behind.until, around, specs).filter { it.startMillis !in lived }.associate { it.startMillis to it.endMillis }
        val drawn = behind.copy(breaks = behind.breaks + breaks(ahead))
        val wrong = EyesRulesOracle.check(drawn)
        return if (wrong.isEmpty()) null else "seed $seed ahead: ${wrong.take(3).map { it.rule + " " + clock(it.at) }}" + said(drawn)
    }

    @Test
    fun the_machine_lives_a_day_that_keeps_the_goals() = anyDay(otherGoals = false)

    @Test
    fun and_that_keeps_any_other_goals() = anyDay(otherGoals = true)

    private fun anyDay(otherGoals: Boolean) {
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: 1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 300)
        val failed = seeds.toList().parallelStream().map { live(it, otherGoals).orEmpty() }.filter { it.isNotEmpty() }.toList()
        println("${seeds.count()} days, ${failed.size} wrong")
        failed.take(4).forEach(::println)
        assertTrue(failed.isEmpty(), "${failed.size} of ${seeds.count()} days; ${failed.firstOrNull()}")
    }

    /** However far the line goes in one step, and wherever it stops on the way, it lives the same. */
    @Test
    fun the_line_lives_the_same_in_any_steps() {
        for (seed in 1..200) {
            val r = Random(seed)
            val read = EyeBreaksTest.read(Line(7 * hour, 7 * hour, sleeps = sleeps, beforeBeds = beds, resting = List(2) { val a = 7 * hour + r.nextLong(9 * hour); Span(a, a + (1 + r.nextInt(40)) * min) }), emptyList())
            val mode = LineModes.atChip(LineMode.entries.shuffled(r).take(r.nextInt(4)), r.nextBoolean())
            val start = BreakMachine.switchMode(BreakMachine.initial(7 * hour), mode)
            val to = 7 * hour + r.nextLong(12 * hour)
            fun lived(stops: List<Long>): Pair<BreakMachine.State, Set<Event>> {
                val events = ArrayList<Event>()
                return stops.fold(start) { s, t -> BreakMachine.advance(s, t, read.around, read.specs, events) } to events.toSet()
            }
            val (whole, atOnce) = lived(listOf(to))
            val (steps, inSteps) = lived((List(1 + r.nextInt(30)) { 7 * hour + r.nextLong(to - 7 * hour + 1) } + to).sorted())
            assertEquals(atOnce, inSteps, "seed $seed, mode $mode to ${clock(to)}")
            assertEquals(whole, steps, "seed $seed, mode $mode to ${clock(to)}")
        }
    }
}
