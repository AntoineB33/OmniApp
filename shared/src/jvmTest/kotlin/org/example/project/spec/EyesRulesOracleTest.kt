package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/** [EyesRulesOracle] against lines worked out by hand from the rules, and lines broken on purpose. */
class EyesRulesOracleTest {
    private fun at(h: Int, m: Int = 0, s: Int = 0) = ((h * 60L + m) * 60 + s) * 1000
    private fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) }
    private val night = Span(at(-2), at(7))
    private val nextNight = Span(at(22), at(31))
    private val hours = listOf(Span(at(-3), at(-2)), Span(at(21), at(22)))
    private fun day(now: Long, until: Long = at(21)) = Line(now, until, sleeps = listOf(night, nextNight), beforeBeds = hours, nights = listOf(night, nextNight))

    /** The rules applied one due at a time, the earliest first, and what no rule asks for any more taken away. */
    private fun complete(line: Line): Line {
        var l = line
        repeat(2000) {
            val v = EyesRulesOracle.check(l).firstOrNull { it.kind != null } ?: return l
            l = if (v.rule.endsWith(" due")) l.copy(breaks = l.breaks + Break(v.kind!!, Span(v.at, v.at + v.kind.length)))
            else l.copy(breaks = l.breaks.filterNot { it.kind == v.kind && it.span.start == v.at })
        }
        error("no line keeps the rules: ${EyesRulesOracle.check(l)}")
    }

    private fun Line.starts(kind: Kind) = breaks.filter { it.kind == kind && it.span.start > now }.map { clock(it.span.start) }.sorted()

    /**
     * Up at 7:00: 20 s after 20 min, the night standing for a 20s break; 5 min after 1 h, 15 min after 2 h, which stands
     * for the 5 min due at 9:05. The 20s break due during the 15 min is taken in it, at 9:01:40, and moves nothing.
     */
    @Test
    fun a_morning() {
        val l = complete(day(at(7), at(12)))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
        assertEquals(listOf("10:15:00", "8:00:00"), l.starts(Kind.B5))
        assertEquals(listOf("11:15:00", "9:00:00"), l.starts(Kind.B15))
        assertEquals(listOf("7:20:00", "7:40:20", "8:00:40"), l.breaks.filter { it.kind == Kind.B20 }.map { it.span.start }.sorted().take(3).map(::clock))
        assertTrue(l.breaks.any { it.kind == Kind.B20 && clock(it.span.start) == "9:01:40" })
    }

    /** An action two minutes into a 5min break: it is cut, and wanted again right after the action. */
    @Test
    fun an_action_in_a_break_starts_it_again() {
        val due = Break(Kind.B5, Span(at(8), at(8, 5)))
        val twenty = Break(Kind.B20, Span(at(7, 45), at(7, 45, 20)))
        val quiet = day(at(8, 2), at(8, 30)).copy(breaks = listOf(twenty, due))
        assertEquals(emptyList(), EyesRulesOracle.check(quiet).filter { it.kind == Kind.B5 })
        val acted = quiet.copy(actions = listOf(at(8, 2)))
        val v = EyesRulesOracle.check(acted).filter { it.kind == Kind.B5 }
        assertEquals(listOf("5min break due 8:02:00"), v.map { "${it.rule} ${clock(it.at)}" })
        // Acting again a minute later moves it again; left alone for 5 minutes, it is taken.
        val pushed = acted.copy(now = at(8, 3), actions = listOf(at(8, 2), at(8, 3)), breaks = listOf(twenty, Break(Kind.B5, Span(at(8), at(8, 7)))))
        assertEquals(listOf("8:03:00"), EyesRulesOracle.check(pushed).filter { it.kind == Kind.B5 }.map { clock(it.at) })
        val taken = pushed.copy(now = at(8, 9), breaks = listOf(twenty, Break(Kind.B5, Span(at(8), at(8, 8) + 1))))
        assertEquals(emptyList(), EyesRulesOracle.check(taken).filter { it.kind == Kind.B5 })
    }

    /** Due inside a rest that began 5 minutes earlier: the break goes back to where the rest began. */
    @Test
    fun a_break_due_in_a_rest_rolls_back() {
        val l = complete(day(at(7, 30), at(8, 30)).copy(resting = listOf(Span(at(7, 55), at(8, 4)))))
        assertEquals(listOf("7:55:00"), l.starts(Kind.B5))
    }

    /** The same rest begun behind the chip: the break starts right of the chip. */
    @Test
    fun a_rest_begun_behind_the_chip_excludes_the_now_line() {
        val l = complete(day(at(7, 58), at(8, 30)).copy(resting = listOf(Span(at(7, 55), at(8, 4)))))
        assertEquals(listOf("7:58:00"), l.starts(Kind.B5))
        assertTrue(l.breaks.single { it.kind == Kind.B5 }.span.start > l.now)
    }

    /**
     * A 5min break falling due inside a 20s break goes back to its start, and the 20s break stays: each rule reads the line
     * without what is there only because of its own placement, directly or through the other rule.
     */
    @Test
    fun a_5min_break_due_inside_a_20s_break_starts_with_it() {
        val twenty = Break(Kind.B20, Span(at(7, 39, 30), at(7, 39, 50)))
        val l = complete(day(at(7, 45), at(8, 10)).copy(breaks = listOf(twenty)))
        assertEquals(listOf("7:59:50"), l.starts(Kind.B20))
        assertEquals(listOf("7:59:50"), l.starts(Kind.B5))
    }

    /** A 20s break falls where it is due, the eyes at rest there or not (2026-12-22). */
    @Test
    fun a_20s_break_falls_inside_a_rest() {
        val l = complete(day(at(7, 10), at(7, 50)).copy(resting = listOf(Span(at(7, 15), at(7, 25)))))
        assertEquals(listOf("7:20:00", "7:40:20"), l.starts(Kind.B20))
    }

    /** "sleep" starting within 20 minutes of the last 20s break answers it, and its end is the next anchor (2026-12-22). */
    @Test
    fun a_night_stands_for_a_20s_break() {
        val l = complete(day(at(21, 45), at(31, 50)).copy(breaks = listOf(Break(Kind.B20, Span(at(21, 44, 40), at(21, 45))))))
        assertEquals(listOf("31:20:00", "31:40:20"), l.starts(Kind.B20))
    }

    /** What the user's edit refuses moves a break past it. */
    @Test
    fun a_refused_break_moves_past_the_edit() {
        val l = complete(day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(7, 50), at(8, 20)))))
        assertEquals(listOf("8:20:00"), l.starts(Kind.B5))
    }

    @Test
    fun a_broken_line_is_caught() {
        val good = complete(day(at(7), at(31)))
        fun rules(l: Line) = EyesRulesOracle.check(l).map { it.rule }
        assertEquals(emptyList(), rules(good))
        for (b in good.breaks.filter { it.span.start < at(20) }) {
            assertTrue("${b.kind.label} due" in rules(good.copy(breaks = good.breaks - b)), "${b.kind} removed at ${clock(b.span.start)}")
            val late = Break(b.kind, Span(b.span.start + 120_000, b.span.end + 120_000))
            assertTrue(rules(good.copy(breaks = good.breaks - b + late)).isNotEmpty(), "${b.kind} late at ${clock(b.span.start)}")
        }
        assertTrue("sleep removed (kept)" in rules(good.copy(sleeps = listOf(night))))
        assertTrue("1h before bed before sleep" in rules(good.copy(beforeBeds = hours.take(1))))
        assertTrue("1h before bed placed by no rule (reserved)" in rules(good.copy(beforeBeds = hours + Span(at(12), at(13)))))
        assertTrue("a task needing the eyes where they rest" in rules(good.copy(eyeTasks = listOf("Read" to Span(at(7), at(9))))))
    }

    /** After any past, some line keeps the rules: random actions, rests and refusals. */
    @Test
    fun some_line_keeps_the_rules_after_any_past() {
        for (seed in 1..1000) {
            val r = Random(seed)
            val now = at(8) + r.nextLong(at(10))
            fun spans(n: Int, from: Long, to: Long) = List(r.nextInt(n + 1)) { val a = from + r.nextLong(to - from); Span(a, a + (1 + r.nextInt(40)) * 60_000L) }
            val start = day(now, now + at(6)).copy(
                actions = List(r.nextInt(30)) { at(7) + r.nextLong(now - at(7) + 1) },
                resting = spans(4, at(7), now + at(5)),
                refused = spans(2, now, now + at(5)).map { Kind.entries[r.nextInt(3)].label to it },
            )
            val l = try { complete(start) } catch (e: IllegalStateException) { throw AssertionError("seed $seed: ${e.message?.take(600)} now=${clock(now)} rest=${start.resting.map { clock(it.start) + ".." + clock(it.end) }} refused=${start.refused.map { it.first + clock(it.second.start) + ".." + clock(it.second.end) }}") }
            assertEquals(emptyList(), EyesRulesOracle.check(l), "seed $seed")
        }
    }
}
