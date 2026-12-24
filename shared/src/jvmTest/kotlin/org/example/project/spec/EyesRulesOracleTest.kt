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

    private fun complete(line: Line): Line = line.copy(breaks = line.breaks.filter { it.span.start <= line.now } + EyesRulesOracle.plan(line))

    private fun Line.starts(kind: Kind) = breaks.filter { it.kind == kind && it.span.start > now }.map { it.span.start }.sorted().map(::clock)

    private fun List<Break>.of(kind: Kind) = filter { it.kind == kind }.sortedBy { it.span.start }.map { clock(it.span.start) + "-" + clock(it.span.end) }

    /** From up at 7:00 to 7:50, as it is lived: 20s breaks at 7:20 and 7:40:20. */
    private val untilTen = EyesRulesOracle.live(day(at(7)), at(7, 50))

    /**
     * Up at 7:00: 20 s after 20 min, the night standing for a 20s break; 5 min after 1 h, 15 min after 2 h, which stands
     * for the 5 min due at 9:05. A 20s break due in one of the two starts with it: 8:00:40 at 8:00, 9:01:00 at 9:00.
     */
    @Test
    fun a_morning() {
        val l = complete(day(at(7), at(12)))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
        assertEquals(listOf("8:00:00", "10:15:00"), l.starts(Kind.B5))
        assertEquals(listOf("9:00:00", "11:15:00"), l.starts(Kind.B15))
        assertEquals(
            listOf("7:20:00", "7:40:20", "8:00:00", "8:20:20", "8:40:40", "9:00:00", "9:20:20", "9:40:40", "10:01:00", "10:21:20", "10:41:40", "11:02:00", "11:15:00", "11:35:20", "11:55:40"),
            l.starts(Kind.B20),
        )
    }

    /** An action two minutes into a 5min break: it is cut, and wanted again right after the action, for its whole length. */
    @Test
    fun an_action_in_a_break_starts_it_again() {
        val once = EyesRulesOracle.live(untilTen, at(8, 2), listOf(at(8, 2)))
        assertEquals(listOf("8:00:00-8:02:00"), once.breaks.of(Kind.B5))
        assertEquals(listOf("8:02:00-8:07:00"), EyesRulesOracle.plan(once.copy(until = at(9))).of(Kind.B5))
        // Acting again a minute later moves it again; left alone for 5 minutes, it is taken.
        val twice = EyesRulesOracle.live(untilTen, at(8, 9), listOf(at(8, 2), at(8, 3)))
        assertEquals(listOf("8:00:00-8:02:00", "8:02:00-8:03:00", "8:03:00-8:08:00"), twice.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.plan(twice.copy(until = at(9))).of(Kind.B5))
        // The 20s break of 8:00 was whole before the first action: the next one is 20 minutes after it.
        assertEquals(listOf("8:20:20"), EyesRulesOracle.plan(twice.copy(until = at(8, 30))).of(Kind.B20).map { it.substringBefore('-') })
    }

    /** Due inside a rest that began 5 minutes earlier: the break goes back to where the rest began. */
    @Test
    fun a_break_due_in_a_rest_rolls_back() {
        val l = complete(day(at(7, 30), at(8, 30)).copy(resting = listOf(Span(at(7, 55), at(8, 4)))))
        assertEquals(listOf("7:55:00"), l.starts(Kind.B5))
    }

    /** The same rest begun behind the chip: the break starts at the chip, `max(p, now)`. */
    @Test
    fun a_rest_begun_behind_the_chip_has_it_at_the_chip() {
        val l = complete(day(at(7, 58), at(8, 30)).copy(resting = listOf(Span(at(7, 55), at(8, 4)))))
        assertEquals(listOf("7:58:00"), l.starts(Kind.B5))
        assertTrue(l.breaks.single { it.kind == Kind.B5 }.span.start > l.now)
    }

    /** A 5min break falling due inside a 20s break goes back to its start. */
    @Test
    fun a_5min_break_due_inside_a_20s_break_starts_with_it() {
        val twenty = Break(Kind.B20, Span(at(7, 39, 30), at(7, 39, 50)))
        val l = complete(day(at(7, 45), at(8, 10)).copy(breaks = listOf(twenty)))
        assertEquals(listOf("7:59:50"), l.starts(Kind.B20))
        assertEquals(listOf("7:59:50"), l.starts(Kind.B5))
    }

    /** "the 3 screen breaks placed at t must do the roll back" (2026-12-23): the 20s one too. */
    @Test
    fun a_20s_break_due_in_a_rest_rolls_back() {
        val l = complete(day(at(7, 10), at(7, 50)).copy(resting = listOf(Span(at(7, 15), at(7, 25)))))
        assertEquals(listOf("7:15:00", "7:35:20"), l.starts(Kind.B20))
    }

    private val afterLunchBreak = day(at(11, 50), at(13, 10)).copy(
        breaks = listOf(Break(Kind.B15, Span(at(11, 20), at(11, 35))), Break(Kind.B20, Span(at(11, 44, 40), at(11, 45)))),
        resting = listOf(Span(at(12), at(12, 40))),
    )

    /** A rest has one 20s break, where it starts; more than 20 minutes after it when the rest ends, the next is there. */
    @Test
    fun a_long_rest_has_one_20s_break_and_one_comes_at_its_end() {
        val l = complete(afterLunchBreak)
        assertEquals(listOf("12:00:00", "12:40:00", "13:00:20"), l.starts(Kind.B20))
        assertEquals(emptyList(), l.starts(Kind.B5) + l.starts(Kind.B15))
    }

    /** Acting in it cuts the rest: what is left of it is one more, and the 20s break due in it starts with it. */
    @Test
    fun an_action_in_a_long_rest_starts_a_20s_break() {
        val l = EyesRulesOracle.live(afterLunchBreak, at(13), listOf(at(12, 10)))
        assertEquals(listOf("12:00:00-12:00:20", "12:10:00-12:10:20", "12:40:00-12:40:20"), l.breaks.of(Kind.B20).drop(1))
    }

    /** "sleep" stands for a 20s break: its end is the next one's anchor. */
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

    /** `[0, 5min] at l where it is possible`: cut where the edit begins, and no whole one: it is wanted again after it. */
    @Test
    fun a_break_is_cut_where_an_edit_refuses_it() {
        val l = complete(day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(8, 3), at(8, 40)))))
        assertEquals(listOf("8:00:00-8:03:00", "8:40:00-8:45:00"), l.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
    }

    /** `"5min break" → "5min break" [0, 5min] at l`: one the user placed shorter goes on to its five minutes. */
    @Test
    fun a_users_short_break_goes_on() {
        val l = complete(day(at(7, 10), at(8, 50)).copy(placed = listOf(Break(Kind.B5, Span(at(8, 20), at(8, 23))))))
        assertEquals(listOf("8:00:00-8:05:00", "8:23:00-8:25:00"), l.breaks.of(Kind.B5))
    }

    /**
     * "if there is a a where there is not "5min break" for every b such as a ≤ b < l + 5min, then a "5min break" is placed as close as
     * possible to l at least 5min after it" (2026-12-23): the user's short one an edit stops is made up where the edit ends — not an
     * hour after the last whole one, 9:05 —, and the next is an hour after that.
     */
    @Test
    fun a_break_cut_short_is_made_up_as_soon_as_it_can_be() {
        val l = complete(
            day(at(7, 10), at(9, 50)).copy(
                placed = listOf(Break(Kind.B5, Span(at(8, 20), at(8, 23)))), refused = listOf("5min break" to Span(at(8, 23), at(8, 40)), "15min break" to Span(at(7), at(11))),
            ),
        )
        assertEquals(listOf("8:00:00-8:05:00", "8:40:00-8:45:00", "9:45:00-9:50:00"), l.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
    }

    /** It is asked for by the letter: a rest of 15 minutes on the way there changes nothing. */
    @Test
    fun a_break_cut_short_is_made_up_past_a_long_rest_too() {
        val l = complete(day(at(7, 10), at(9, 30)).copy(refused = listOf("5min break" to Span(at(8, 2), at(9))), resting = listOf(Span(at(8, 20), at(8, 40)))))
        assertEquals(listOf("8:00:00-8:02:00", "9:00:00-9:05:00"), l.breaks.of(Kind.B5))
    }

    /** The place it should have had is behind the chip, which changes nothing there: at the chip, but where the eyes had their 15 minutes since. */
    @Test
    fun a_break_not_made_up_behind_the_chip_is_at_the_chip() {
        val cut = day(at(8, 35), at(9, 50)).copy(breaks = listOf(Break(Kind.B5, Span(at(8), at(8, 2))), Break(Kind.B20, Span(at(8, 34), at(8, 34, 20)))))
        assertEquals("8:35:00", complete(cut).starts(Kind.B5).first())
        assertEquals("9:30:00", complete(cut.copy(resting = listOf(Span(at(8, 10), at(8, 30))))).starts(Kind.B5).first())
    }

    /** "If a “15min break” ends up at a “5min break”, the “5min break” is removed": the user's own, two minutes after the 5min one is due, leaves none of it. */
    @Test
    fun a_5min_break_a_15min_one_begins_in_is_removed() {
        val l = complete(day(at(7, 50), at(9, 30)).copy(placed = listOf(Break(Kind.B15, Span(at(8, 2), at(8, 17))))))
        assertEquals(listOf("9:17:00-9:22:00"), l.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
        // The user's own stays as they placed it, and does not go on.
        val own = complete(l.copy(placed = l.placed + Break(Kind.B5, Span(at(8), at(8, 1)))))
        assertEquals(listOf("9:17:00-9:22:00"), own.breaks.of(Kind.B5))
        // Begun in a 15min one the rules placed, at 9:00, and lasting past its end: neither does it.
        val inside = complete(day(at(7, 50), at(10, 30)).copy(breaks = listOf(Break(Kind.B5, Span(at(7, 40), at(7, 45)))), placed = listOf(Break(Kind.B5, Span(at(9, 12), at(9, 16))))))
        assertEquals(listOf("9:00:00-9:15:00"), inside.breaks.of(Kind.B15))
        assertEquals(listOf("7:40:00-7:45:00", "8:45:00-8:50:00", "10:16:00-10:21:00"), inside.breaks.of(Kind.B5))
    }

    /** The 15min one, due at 9:00 and refused at 8:57 where the 5min one begins, goes back to the first position it can take in it. */
    @Test
    fun a_5min_break_is_removed_for_a_15min_one_an_edit_pushes_into_it() {
        val l = complete(
            day(at(8), at(10, 30)).copy(breaks = listOf(Break(Kind.B5, Span(at(7, 52), at(7, 57))), Break(Kind.B20, Span(at(7, 57, 40), at(7, 58)))), refused = listOf("15min break" to Span(at(8, 50), at(8, 59)))),
        )
        assertEquals(listOf("8:59:00-9:14:00"), l.breaks.of(Kind.B15))
        assertEquals(listOf("10:14:00-10:19:00"), l.breaks.of(Kind.B5).drop(1))
        // (due at 8:58:40, and no rest to go back to: the 5min break is not there)
        assertEquals(listOf("8:18:00", "8:38:20", "8:58:40", "9:19:00"), l.starts(Kind.B20).take(4))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
    }

    /** The 15 min due at 9:00 falls in the 5 min due at 8:57, goes back to its start and takes its place. */
    @Test
    fun a_15min_break_that_ends_up_at_a_5min_one_removes_it() {
        val l = complete(day(at(8), at(10, 30)).copy(breaks = listOf(Break(Kind.B5, Span(at(7, 52), at(7, 57))))))
        assertEquals(listOf("8:57:00"), l.starts(Kind.B15))
        assertEquals(listOf("10:12:00"), l.starts(Kind.B5))
    }

    /** "the start of the break is max(p, now) …, with p the start of this no "exhausting the eyes" period": what the user's short 5min break goes on with is in it, before the 15min one takes its place. */
    @Test
    fun a_15min_break_rolls_back_into_a_5min_one_of_the_users() {
        val l = complete(day(at(8, 30), at(10, 30)).copy(breaks = listOf(Break(Kind.B5, Span(at(8), at(8, 5)))), placed = listOf(Break(Kind.B5, Span(at(8, 55), at(8, 59))))))
        assertEquals(listOf("8:55:00-9:10:00"), l.breaks.of(Kind.B15))
        assertEquals(listOf("8:00:00-8:05:00", "10:10:00-10:15:00"), l.breaks.of(Kind.B5))
    }

    /** "The chip is excluded if in mode "rest"": due while every device is locked, a break waits for the return. */
    @Test
    fun a_break_due_in_a_lock_comes_at_the_return() {
        val l = EyesRulesOracle.live(untilTen, at(8, 15), locked = listOf(Span(at(7, 57), at(8, 6))))
        assertEquals(listOf("8:06:00-8:11:00"), l.breaks.of(Kind.B5))
        assertEquals("8:06:00-8:06:20", l.breaks.of(Kind.B20).last(), "the 20s break due at 8:00:40, at once too")
    }

    /** The lock lasted 15 minutes: it is the rest the 5min break was for. */
    @Test
    fun a_long_lock_stands_for_the_5min_break() {
        val l = EyesRulesOracle.live(untilTen, at(8, 30), locked = listOf(Span(at(7, 57), at(8, 20))))
        assertEquals(emptyList(), l.breaks.of(Kind.B5))
        assertEquals("8:20:00-8:20:20", l.breaks.of(Kind.B20).last(), "only a 20s break or a night stands for a 20s one")
        assertEquals(listOf("9:20:20"), complete(l.copy(until = at(9, 40))).starts(Kind.B5), "an hour after the eyes are used again")
        // Unlocking is an action: the rest ends there, and the 20s break after it is one of its own.
        val acted = EyesRulesOracle.live(untilTen, at(8, 30), listOf(at(8, 20)), listOf(Span(at(7, 57), at(8, 20))))
        assertEquals(listOf("9:20:00"), complete(acted.copy(until = at(9, 40))).starts(Kind.B5))
    }

    /** A break begun before the lock goes on to its end. */
    @Test
    fun a_break_begun_goes_on_through_a_lock() {
        val l = EyesRulesOracle.live(untilTen, at(8, 30), locked = listOf(Span(at(8, 0, 5), at(8, 12))))
        assertEquals(listOf("8:00:00-8:05:00"), l.breaks.of(Kind.B5))
    }

    /** The lock keeps the chip out of the breaks "placed at t", and out of those alone: a break cut in it, or before it, is made up there. */
    @Test
    fun a_break_cut_short_is_made_up_in_a_lock() {
        val acted = EyesRulesOracle.live(untilTen, at(8, 30), listOf(at(8, 2)), listOf(Span(at(8, 2) + 1, at(8, 20))))
        assertEquals(listOf("8:00:00-8:02:00", "8:02:00-8:07:00"), acted.breaks.of(Kind.B5))
        val edited = EyesRulesOracle.live(untilTen.copy(refused = listOf("5min break" to Span(at(8, 3), at(8, 10)))), at(8, 30), locked = listOf(Span(at(8, 5), at(8, 20))))
        assertEquals(listOf("8:00:00-8:03:00", "8:10:00-8:15:00"), edited.breaks.of(Kind.B5))
    }

    /** Nobody knew of the lock before it: the 5min break due in it is not where it started. */
    @Test
    fun no_break_is_rolled_back_into_a_lock_still_ahead() {
        val lock = listOf(Span(at(7, 58), at(8, 6)))
        val l = EyesRulesOracle.live(untilTen, at(7, 59), locked = lock)
        assertEquals(emptyList(), l.breaks.of(Kind.B5))
        assertEquals("8:00:00", complete(l).starts(Kind.B5).first(), "ahead, a device is taken to be unlocked")
        assertEquals("8:02:00", complete(EyesRulesOracle.live(untilTen, at(8, 2), locked = lock)).starts(Kind.B5).first(), "right of the chip, which pushes it on")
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
            val short = Break(b.kind, Span(b.span.start, b.span.end - 5_000))
            assertTrue(rules(good.copy(breaks = good.breaks - b + short)).isNotEmpty(), "${b.kind} short at ${clock(b.span.start)}")
        }
        assertTrue("sleep removed (kept)" in rules(good.copy(sleeps = listOf(night))))
        assertTrue("1h before bed before sleep" in rules(good.copy(beforeBeds = hours.take(1))))
        assertTrue("1h before bed placed by no rule (reserved)" in rules(good.copy(beforeBeds = hours + Span(at(12), at(13)))))
        assertTrue("a task needing the eyes where they rest" in rules(good.copy(eyeTasks = listOf("Read" to Span(at(7), at(9))))))
    }

    /** After any past, the breaks drawn ahead are the ones the chip leaves as it moves on: random actions, rests and refusals. */
    @Test
    fun what_is_drawn_ahead_is_what_is_lived() {
        for (seed in 1..100) {
            val r = Random(seed)
            val now = at(8) + r.nextLong(at(10))
            fun spans(n: Int, from: Long, to: Long) = List(r.nextInt(n + 1)) { val a = from + r.nextLong(to - from); Span(a, a + (1 + r.nextInt(40)) * 60_000L) }
            val start = day(now, now + at(6)).copy(
                actions = List(r.nextInt(30)) { at(7) + r.nextLong(now - at(7) + 1) },
                resting = spans(4, at(7), now + at(5)),
                refused = spans(3, now, now + at(5)).map { Kind.entries[r.nextInt(3)].label to it },
                locks = spans(2, at(7), now - at(1)).map { Span(it.start, minOf(it.end, now + 1)) },
            )
            val plan = EyesRulesOracle.plan(start).filter { it.span.start <= now + at(5) }
            // (the chip stopped here and there, what is ahead read again from each place)
            var at = start
            for (stop in List(12) { now + r.nextLong(at(5)) }.sorted() + (now + at(5))) at = EyesRulesOracle.live(at, stop)
            val lived = at.breaks
            assertEquals(plan.map { "${it.kind} ${clock(it.span.start)}-${clock(it.span.end)}" }, lived.map { "${it.kind} ${clock(it.span.start)}-${clock(it.span.end)}" }, "seed $seed")
        }
    }
}
