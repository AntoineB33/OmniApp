package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.EyeBreaks
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/** [EyeBreaks] judged by [EyesRulesOracle], which shares no code with it, after random days lived through it. */
class EyeBreaksTest {
    private val min = 60_000L
    private val hour = 60 * min
    private fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) }
    private fun span(s: Span) = DynamicPeriods.Span(s.start, s.end)
    private val kinds = mapOf(DynamicPeriods.LABEL_20S to Kind.B20, DynamicPeriods.LABEL_5MIN to Kind.B5, DynamicPeriods.LABEL_15MIN to Kind.B15)
    private val sleeps = List(4) { Span((it * 24 - 2) * hour, (it * 24 + 7) * hour) }
    private val beds = sleeps.map { Span(it.start - hour, it.start) }
    private val specs = EyeBreaks.DEFAULT.map { if (it.label == DynamicPeriods.LABEL_20S) it.copy(sameAs = sleeps.map(::span)) else it }

    private fun judged(b: EyeBreaks.Behind, now: Long, until: Long, resting: List<Span>): List<EyesRulesOracle.Violation> {
        val all = b.breaks + EyeBreaks.ahead(b, now, until)
        val line = Line(
            now, until, all.map { EyesRulesOracle.Break(kinds.getValue(it.label), Span(it.startMillis, it.endMillis)) },
            sleeps, beds, b.actions, resting, b.refused.flatMap { (l, s) -> s.map { kinds.getValue(l).label to Span(it.startMillis, it.endMillis) } }, sleeps,
        )
        return EyesRulesOracle.check(line)
    }

    /** A day lived from 7:00: the breaks entered where they fall, the user acting in some of them. Judged all along. */
    @Test
    fun the_breaks_keep_the_rules_after_any_past() {
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: 1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 1000)
        val failed = ArrayList<String>()
        for (seed in seeds) {
            val r = Random(seed)
            fun spans(n: Int, from: Long, to: Long, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong(to - from); Span(a, a + (1 + r.nextInt(most)) * min) }
            val end = 8 * hour + r.nextLong(30 * hour)
            val resting = spans(4, 7 * hour, end + 5 * hour, 40)
            val refused = if (r.nextInt(3) == 0) spans(2, 8 * hour, end + 5 * hour, 40).groupBy({ kinds.keys.toList()[r.nextInt(3)] }, ::span) else emptyMap()
            var behind = EyeBreaks.Behind(rests = (sleeps + beds + resting).map(::span), refused = refused, specs = specs)
            val busy = r.nextInt(4) // how often the user goes on acting through a break
            var now = 7 * hour
            var rounds = 0
            while (now < end) {
                check(rounds++ < 2000) { "seed $seed creeps at ${clock(now)}: ${behind.breaks.takeLast(5)} acts ${behind.actions.takeLast(3)}" }
                // Up to the next break, then into it.
                val next = EyeBreaks.ahead(behind, now, end + hour).firstOrNull() ?: break
                if (next.startMillis > end) { now = end; break }
                now = next.startMillis
                behind = behind.copy(breaks = behind.breaks + EyeBreaks.ahead(behind, now - 1, now + 1).filter { b -> b !in behind.breaks })
                var acts = if (r.nextInt(4) < busy) 1 + r.nextInt(6) else 0
                while (acts-- > 0) {
                    val inside = behind.breaks.filter { it.startMillis <= now && now < it.endMillis }.maxOfOrNull { it.endMillis } ?: break
                    val at = now + 1 + r.nextLong(inside - now)
                    if (at >= inside) break
                    // (what falls on the way there is entered first)
                    while (true) {
                        val b = EyeBreaks.ahead(behind, now, at + 1).firstOrNull() ?: break
                        now = b.startMillis
                        behind = behind.copy(breaks = behind.breaks + b)
                    }
                    now = at
                    behind = behind.copy(breaks = EyeBreaks.cut(behind.breaks, now), actions = behind.actions + now)
                }
            }
            val v = judged(behind, now, now + 14 * hour, resting)
            if (v.isNotEmpty()) failed += "seed $seed now ${clock(now)}: ${v.take(3).map { it.rule + " " + clock(it.at) }}\n   behind ${behind.breaks.takeLast(6).map { it.label + " " + clock(it.startMillis) + "-" + clock(it.endMillis) }} acts ${behind.actions.takeLast(4).map(::clock)}\n   rests ${resting.map { clock(it.start) + "-" + clock(it.end) }} refused ${refused.map { (l, s) -> l + s.map { clock(it.startMillis) + "-" + clock(it.endMillis) } }}\n   ahead ${EyeBreaks.ahead(behind, now, v.first().at + hour).takeLast(9).map { it.label + " " + clock(it.startMillis) }}"
        }
        println("${seeds.count()} pasts, ${failed.size} break a rule")
        failed.take(6).forEach(::println)
        assertTrue(failed.isEmpty(), "${failed.size} of ${seeds.count()} pasts are followed by breaks that keep no rule; ${failed.firstOrNull()}")
    }

    /** Working on through a due 5min break: it starts again after each action, and is taken once left alone. */
    @Test
    fun a_break_is_pushed_on_while_the_user_acts() {
        var b = EyeBreaks.Behind(rests = (sleeps + beds).map(::span), specs = specs)
        val five = EyeBreaks.ahead(b, 7 * hour + 30 * min, 9 * hour).first { it.label == DynamicPeriods.LABEL_5MIN }
        assertEquals("8:00:00", clock(five.startMillis))
        b = b.copy(breaks = listOf(EyeBreaks.Break(DynamicPeriods.LABEL_20S, 7 * hour + 50 * min, 7 * hour + 50 * min + 20_000), five))
        for (m in 1..20) {
            val at = 8 * hour + m * min
            b = b.copy(breaks = EyeBreaks.cut(b.breaks, at), actions = b.actions + at)
            val again = EyeBreaks.ahead(b, at, at + min).single { it.label == DynamicPeriods.LABEL_5MIN }
            assertEquals(at + 1, again.startMillis)
            b = b.copy(breaks = b.breaks + again)
        }
        assertEquals(emptyList(), EyeBreaks.ahead(b, 8 * hour + 26 * min, 9 * hour).filter { it.label == DynamicPeriods.LABEL_5MIN })
    }
}
