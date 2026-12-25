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
import org.example.project.spec.EyeBreaksTest.Companion.kinds
import org.example.project.spec.EyeBreaksTest.Companion.modes
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/**
 * **A day lived at random through [BreakMachine]** — the user acting here and there, the devices locked and unlocked, the modes
 * switched — is the day [EyesRulesOracle] lives, and what is ahead at its end is what it gives from there: the machine keeps only
 * what a rule can still read.
 */
class BreakMachineFuzzTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val sleeps = List(6) { Span((it * 24 - 2) * hour, (it * 24 + 7) * hour) }
    private val beds = sleeps.map { Span(it.start - hour, it.start) }

    /** The chip's mode from [start] on, up to the next. */
    private class Turn(val start: Long, val on: List<LineMode>, val unlocked: Boolean)

    private fun live(seed: Int): String? {
        val r = Random(seed)
        val from = 7 * hour
        val to = from + 2 * hour + r.nextLong(18 * hour)
        fun spans(n: Int, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong((to + 2 * hour - from) / 1000) * 1000; Span(a, a + (1 + r.nextInt(most * 60)) * 1000L) }
        fun kind() = Kind.entries[r.nextInt(3)]
        val turns = ArrayList<Turn>()
        var at = from
        while (at < to) {
            // (most of the time a day of the default modes: a device unlocked, then none)
            val usual = r.nextInt(3) > 0
            turns += Turn(at, if (usual) listOf(LineMode.RestingWhenLocked) else LineMode.entries.shuffled(r).take(r.nextInt(4)), if (usual) turns.size % 2 == 0 else r.nextBoolean())
            at += 1 + r.nextLong(if (r.nextInt(3) == 0) 6 * hour else 50 * min)
        }
        val acts = (List(r.nextInt(60)) { from + 1 + r.nextLong(to - from) } + turns.map { it.start }.filter { it > from && r.nextInt(3) == 0 }).filter { it < to }.distinct().sorted()
        val line = Line(
            now = from, until = to, sleeps = sleeps, beforeBeds = beds, resting = spans(3, 40), looking = spans(1, 20),
            refused = if (r.nextInt(3) == 0) spans(2, 40).map { kind().label to it } else emptyList(),
            placed = if (r.nextInt(3) == 0) spans(3, 20).filter { it.start > from }.map { EyesRulesOracle.Break(kind(), it) } else emptyList(),
        )
        val read = EyeBreaksTest.read(line, emptyList())
        val (around, specs) = read.around to read.specs

        var s = BreakMachine.initial(from)
        val events = ArrayList<Event>()
        val steps = (turns.map { it.start to it } + acts.map { it to null } + List(20) { from + r.nextLong(to - from) to Unit } + (to to Unit)).sortedBy { it.first }
        for ((t, what) in steps.sortedWith(compareBy({ it.first }, { if (it.second is Turn) 0 else 1 }))) s = when (what) {
            is Turn -> BreakMachine.switchMode(BreakMachine.advance(s, t, around, specs, events), LineModes.atChip(what.on, what.unlocked), events)
            null -> BreakMachine.act(s, t, around, specs, events)
            else -> BreakMachine.advance(s, t, around, specs, events)
        }
        val lived = LinkedHashMap<Pair<String, Long>, Long>()
        val open = LinkedHashMap<Pair<String, Long>, Long>()
        for (e in events) when (e) {
            is Event.Started -> if (!e.byUser) { lived[e.label to e.startMillis] = e.endMillis; open[e.label to e.startMillis] = e.endMillis }
            is Event.Cut -> { lived[e.label to e.startMillis] = e.atMillis; open.remove(e.label to e.startMillis) ?: return "seed $seed: $e, which was not entered" }
            is Event.Ended -> if (!e.byUser) { val end = open.remove(e.label to e.startMillis); if (end != null && end != e.endMillis) return "seed $seed: $e, but it was to end at $end" }
        }
        val inside = BreakMachine.activesOf(s).filter { !it.byUser }.associate { (it.label to it.startMillis) to it.endMillis }
        if (open != inside) return "seed $seed: what the events say is not what the line is in: ${open - inside.keys} / ${inside - open.keys}"

        val went = turns.mapIndexed { k, t -> EyesRulesOracle.atChip(t.on.map(modes::getValue), t.unlocked, Span(t.start, turns.getOrNull(k + 1)?.start ?: (to + 1))) }
        val judged = EyesRulesOracle.live(line, to, acts, went)
        fun told(k: Kind, a: Long, b: Long) = "${clock(a)}-${clock(b)} $k"
        val given = judged.breaks.filter { it.span.length > 0 }.map { told(it.kind, it.span.start, it.span.end) }.distinct()
        val drawn = lived.filter { (k, end) -> end > k.second && k.second < to }.map { (k, end) -> told(kinds.getValue(k.first), k.second, end) }
        fun said() = "\n   turns " + turns.joinToString { clock(it.start) + " " + it.on.joinToString("+") { m -> m.name } + (if (it.unlocked) " unlocked" else " locked") } + "\n   " + EyeBreaksTest.told(line.copy(actions = acts)) + "\n   to ${clock(to)}"
        if (given.toSet() != drawn.toSet()) return "seed $seed lived: the rules' alone ${(given - drawn.toSet()).take(4)}, the machine's alone ${(drawn - given.toSet()).take(4)}" + said()
        val ahead = judged.copy(until = to + 5 * hour)
        val wanted = (EyesRulesOracle.plan(ahead) + ahead.begun + ahead.breaks.filter { it.span.end > to }).map { told(it.kind, it.span.start, it.span.end) }.toSet()
        val predicted = BreakMachine.predict(s, to + 5 * hour, around, specs).map { told(kinds.getValue(it.label), it.startMillis, it.endMillis) }.toSet()
        if (wanted != predicted) return "seed $seed ahead: the rules' alone ${(wanted - predicted).take(4)}, the machine's alone ${(predicted - wanted).take(4)}" + said()
        return null
    }

    @Test
    fun the_machine_lives_the_day_the_rules_give() {
        val first = System.getProperty("omniapp.specFirst")?.toInt() ?: 1
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: first until first + (System.getProperty("omniapp.specSeeds")?.toInt() ?: 300)
        val failed = seeds.toList().parallelStream().map { live(it).orEmpty() }.filter { it.isNotEmpty() }.toList()
        println("${seeds.count()} days, ${failed.size} differ")
        failed.take(4).forEach(::println)
        assertTrue(failed.isEmpty(), "${failed.size} of ${seeds.count()} days are not lived as the rules give them; ${failed.firstOrNull()}")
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
