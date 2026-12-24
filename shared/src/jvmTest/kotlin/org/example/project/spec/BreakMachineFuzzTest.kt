package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.EyeBreaks

/**
 * **The line lived through at random** — moved by seconds, minutes or hours, the user acting here and there, every device
 * locked now and then — and what [BreakMachine] carries held against the whole past: it keeps only what a rule can still
 * read (the last breaks and rests, the actions thinned), and the breaks ahead must be the ones the past whole gives
 * ([EyeBreaks], judged by [EyeBreaksTest]). What it lives is what [EyesRulesOracle] lives.
 */
class BreakMachineFuzzTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val rests = List(6) { Span((it * 24 - 3) * hour, (it * 24 + 7) * hour) }
    private val specs = EyeBreaks.DEFAULT.map { s ->
        if (s.label == DynamicPeriods.LABEL_20S) s.copy(sameAs = List(6) { Span((it * 24 - 2) * hour, (it * 24 + 7) * hour) }) else s
    }

    private fun live(seed: Int) {
        val r = Random(seed)
        var s = BreakMachine.initial(7 * hour)
        var whole = EyeBreaks.Behind(rests = rests, specs = specs)
        val open = LinkedHashMap<Pair<String, Long>, Long>()
        repeat(120) { step ->
            val events = ArrayList<Event>()
            val dt = when (r.nextInt(5)) {
                0 -> 1L + r.nextLong(30_000)
                1 -> 1L + r.nextLong(25 * min)
                2 -> 1L + r.nextLong(3 * hour)
                else -> 1L + r.nextLong(4 * min)
            }
            val to = s.atMillis + dt
            val acts = r.nextInt(3) == 0
            if (r.nextInt(6) == 0) s = BreakMachine.switchMode(s, if (s.baseMode == DynamicPeriods.MODE_AWAY) DynamicPeriods.MODE_AT_SCREEN else DynamicPeriods.MODE_AWAY)
            val resting = s.baseMode == DynamicPeriods.MODE_AWAY
            if (resting) whole = whole.copy(rests = whole.rests + Span(s.atMillis + 1, to + 1))
            s = if (acts) BreakMachine.act(s, to, rests, specs, events) else BreakMachine.advance(s, to, rests, specs, events)
            for (e in events) when (e) {
                is Event.Started -> {
                    open[e.label to e.startMillis] = e.endMillis
                    whole = whole.copy(breaks = whole.breaks + EyeBreaks.Break(e.label, e.startMillis, e.endMillis))
                }
                is Event.Ended -> assertEquals(e.endMillis, open.remove(e.label to e.startMillis), "seed $seed step $step: $e")
                is Event.Cut -> {
                    open.remove(e.label to e.startMillis) ?: error("seed $seed step $step: $e was not entered")
                    whole = whole.copy(breaks = whole.breaks.map { if (it.label == e.label && it.startMillis == e.startMillis) it.copy(endMillis = e.atMillis) else it })
                }
            }
            // (one an action cut goes on right of it, a device unlocked or not)
            if (resting && events.any { it is Event.Started && !it.again }) error("seed $seed step $step: a break fell due with every device locked: $events")
            if (acts) whole = whole.copy(actions = whole.actions + to)
            assertEquals(open, BreakMachine.activesOf(s).associate { (it.label to it.startMillis) to it.endMillis }, "seed $seed step $step: what the events say is what the line is in")
            val inside = open.map { (k, end) -> BreakMachine.Placed(k.first, k.second, end) }
            val expected = (inside + EyeBreaks.ahead(whole, to, to + 5 * hour).map { BreakMachine.Placed(it.label, it.startMillis, it.endMillis) })
                .distinct().sortedWith(compareBy({ it.startMillis }, { it.label }))
            assertEquals(expected, BreakMachine.predict(s, to + 5 * hour, rests, specs), "seed $seed step $step at $to: the past whole gives the same breaks")
        }
    }

    @Test
    fun what_the_machine_carries_gives_the_breaks_the_whole_past_gives() {
        for (seed in 1..300) live(seed)
    }

    private val kinds = mapOf(DynamicPeriods.LABEL_20S to EyesRulesOracle.Kind.B20, DynamicPeriods.LABEL_5MIN to EyesRulesOracle.Kind.B5, DynamicPeriods.LABEL_15MIN to EyesRulesOracle.Kind.B15)

    /** A day of the machine, from up at 7:00, and the same day by the rules as the user wrote them, run to the letter. */
    @Test
    fun the_machine_lives_the_day_the_rules_give() {
        // (`-PspecSeeds=<n>` for more)
        for (seed in 1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 60)) {
            val r = Random(seed)
            val from = 7 * hour
            val to = from + 2 * hour + r.nextLong(18 * hour)
            fun spans(n: Int, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong(to + 2 * hour - from); Span(a, a + (1 + r.nextInt(most)) * min) }
            val locked = BreakMachine.chainsOfSpans(spans(6, 40)).filter { it.endMillis < to }
            val acts = (List(r.nextInt(60)) { from + 1 + r.nextLong(to - from) } + locked.map { it.endMillis }.filter { r.nextBoolean() }).distinct().sorted()
            val resting = spans(3, 40)
            val labels = kinds.keys.toList()
            val refused = if (r.nextInt(3) == 0) spans(2, 40).groupBy { labels[r.nextInt(3)] } else emptyMap()
            val placed = if (r.nextInt(3) == 0) spans(3, 20).filter { it.startMillis > from }.groupBy { labels[r.nextInt(3)] } else emptyMap()
            val mine = specs.map { it.copy(refused = refused[it.label].orEmpty(), placed = placed[it.label].orEmpty().sortedBy { p -> p.startMillis }) }
            val chains = BreakMachine.chainsOfSpans(rests + resting)

            // The devices lock and unlock at the edges of [locked], the user acts at [acts].
            var s = BreakMachine.initial(from)
            val events = ArrayList<Event>()
            val steps = (acts.map { it to 1 } + locked.flatMap { listOf(it.startMillis - 1 to 2, it.endMillis - 1 to 3) } + (to to 4) + List(20) { from + r.nextLong(to - from) to 4 })
                .filter { it.first in from..to }.sortedWith(compareBy({ it.first }, { it.second }))
            for ((at, what) in steps) s = when (what) {
                1 -> BreakMachine.act(s, at, chains, mine, events)
                2 -> BreakMachine.switchMode(BreakMachine.advance(s, at, chains, mine, events), DynamicPeriods.MODE_AWAY)
                3 -> BreakMachine.switchMode(BreakMachine.advance(s, at, chains, mine, events), DynamicPeriods.MODE_AT_SCREEN)
                else -> BreakMachine.advance(s, at, chains, mine, events)
            }
            val lived = LinkedHashMap<Pair<String, Long>, Long>()
            for (e in events) when (e) {
                is Event.Started -> if (!e.byUser) lived[e.label to e.startMillis] = e.endMillis
                is Event.Cut -> lived[e.label to e.startMillis] = e.atMillis
                is Event.Ended -> {}
            }
            fun judge(l: Span) = EyesRulesOracle.Span(l.startMillis, l.endMillis)
            val line = EyesRulesOracle.live(
                EyesRulesOracle.Line(
                    now = from, until = to, sleeps = rests.map { EyesRulesOracle.Span(it.startMillis + hour, it.endMillis) }, beforeBeds = rests.map { EyesRulesOracle.Span(it.startMillis, it.startMillis + hour) },
                    resting = resting.map(::judge), refused = refused.flatMap { (l, all) -> all.map { kinds.getValue(l).label to judge(it) } },
                    placed = placed.flatMap { (l, all) -> all.map { EyesRulesOracle.Break(kinds.getValue(l), judge(it)) } },
                ),
                to, acts, locked.map(::judge),
            )
            fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) } + ".%03d".format(x.mod(1000L))
            fun told(kind: EyesRulesOracle.Kind, a: Long, b: Long) = "${clock(a)}-${clock(b)} ${kind.label}"
            val given = line.breaks.filter { it.span.length > 0 }.map { told(it.kind, it.span.start, it.span.end) }.sorted()
            val drawn = lived.filter { (k, end) -> end > k.second }.map { (k, end) -> told(kinds.getValue(k.first), k.second, end) }.sorted()
            assertEquals(
                given - drawn.toSet() to drawn - given.toSet(), emptyList<String>() to emptyList(),
                "(the rules' alone, the machine's alone) seed $seed: locked ${locked.map { clock(it.startMillis) + "-" + clock(it.endMillis) }}\nacts ${acts.map(::clock)}\nresting ${resting.map { clock(it.startMillis) + "-" + clock(it.endMillis) }}\nrefused $refused\nplaced $placed\n",
            )
        }
    }
}
