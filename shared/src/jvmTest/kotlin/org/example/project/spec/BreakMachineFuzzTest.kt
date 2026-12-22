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
 * **The line lived through at random** — moved by seconds, minutes or hours, the user acting here and there — and what
 * [BreakMachine] carries held against the whole past: it keeps only what a rule can still read (the last breaks, the
 * actions thinned), and the breaks ahead must be the ones the past whole gives ([EyeBreaks], judged by [EyeBreaksTest]).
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
            s = if (acts) BreakMachine.act(s, to, rests, specs, events) else BreakMachine.advance(s, to, rests, specs, events)
            for (e in events) when (e) {
                is Event.Started -> {
                    open[e.label to e.startMillis] = e.endMillis
                    whole = whole.copy(breaks = whole.breaks + EyeBreaks.Break(e.label, e.startMillis, e.endMillis))
                }
                is Event.Ended -> assertEquals(e.endMillis, open.remove(e.label to e.startMillis), "seed $seed step $step: $e")
                is Event.Cut -> open.remove(e.label to e.startMillis) ?: error("seed $seed step $step: $e was not entered")
            }
            if (acts) whole = whole.copy(breaks = EyeBreaks.cut(whole.breaks, to), actions = whole.actions + to)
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
}
