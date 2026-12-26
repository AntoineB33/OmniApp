package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Mode
import org.example.project.spec.EyesRulesOracle.Span

/** [EyesRulesOracle] against lines worked out by hand from the rules, and lines broken on purpose. */
class EyesRulesOracleTest {
    private fun at(h: Int, m: Int = 0, s: Int = 0) = ((h * 60L + m) * 60 + s) * 1000
    private fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) }
    private val night = Span(at(-2), at(7))
    private val nextNight = Span(at(22), at(31))
    private val hours = listOf(Span(at(-3), at(-2)), Span(at(21), at(22)))
    private fun day(now: Long, until: Long = at(21)) = Line(now, until, sleeps = listOf(night, nextNight), beforeBeds = hours, nights = listOf(night, nextNight))

    private fun complete(line: Line): Line = line.copy(breaks = line.breaks.filter { it.span.start < line.now } + EyesRulesOracle.plan(line))

    private fun Line.starts(kind: Kind) = breaks.filter { it.kind == kind && it.span.start >= now }.map { it.span.start }.sorted().map(::clock)

    private fun List<Break>.of(kind: Kind) = filter { it.kind == kind }.sortedBy { it.span.start }.map { clock(it.span.start) + "-" + clock(it.span.end) }

    /** From up at 7:00 to 7:50, as it is lived: 20s breaks at 7:20 and 7:40:20. */
    private val untilTen = EyesRulesOracle.live(day(at(7)), at(7, 50))

    /**
     * Up at 7:00: 20 s after 20 min, the night standing for a 20s break; 5 min after 1 h, 15 min after 2 h. A longer break is
     * "looking 20 feet away": the 20s one due in it is not there, and the next is 20 min after it.
     */
    @Test
    fun a_morning() {
        val l = complete(day(at(7), at(12)))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
        assertEquals(listOf("8:00:00", "10:15:00"), l.starts(Kind.B5))
        assertEquals(listOf("9:00:00", "11:15:00"), l.starts(Kind.B15))
        assertEquals(listOf("7:20:00", "7:40:20", "8:25:00", "8:45:20", "9:35:00", "9:55:20", "10:40:00", "11:00:20", "11:50:00"), l.starts(Kind.B20))
    }

    /** `i = -infinity`: at the first startup nothing is on the line but the nights: the first 20s break is at the chip, and the past is one long rest, which that break ends. */
    @Test
    fun a_first_start() {
        val l = complete(Line(at(10), at(12, 30), resting = listOf(Span(at(-100), at(10)))))
        assertEquals(listOf("10:00:00", "10:20:20", "10:40:40", "11:25:20", "11:45:40"), l.starts(Kind.B20))
        assertEquals(listOf("11:00:20"), l.starts(Kind.B5))
        assertEquals(listOf("12:00:20"), l.starts(Kind.B15))
        // The eyes used since ever: every break is due at once, the longest first, and the others are 20 min and 1 h after it.
        val tired = complete(Line(at(10), at(11, 30)))
        assertEquals(listOf("10:00:00"), tired.starts(Kind.B15))
        assertEquals(listOf("11:15:00"), tired.starts(Kind.B5))
        assertEquals(listOf("10:35:00", "10:55:20"), tired.starts(Kind.B20))
    }

    /** An action two minutes into a 5min break: it is cut, and wanted again right after the action, for its whole length. */
    @Test
    fun an_action_in_a_break_starts_it_again() {
        val once = EyesRulesOracle.live(untilTen, at(8, 2), listOf(at(8, 2)))
        assertEquals(listOf("8:00:00-8:02:00"), once.breaks.of(Kind.B5))
        assertEquals(at(8, 2) + 1, EyesRulesOracle.plan(once.copy(until = at(9))).first { it.kind == Kind.B5 }.span.start, "the action's own position is excluded")
        assertEquals(listOf("8:02:00-8:07:00"), EyesRulesOracle.plan(once.copy(until = at(9))).of(Kind.B5))
        // Acting again a minute later moves it again; left alone for 5 minutes, it is taken.
        val twice = EyesRulesOracle.live(untilTen, at(8, 9), listOf(at(8, 2), at(8, 3)))
        assertEquals(listOf("8:00:00-8:02:00", "8:02:00-8:03:00", "8:03:00-8:08:00"), twice.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.plan(twice.copy(until = at(9))).of(Kind.B5))
        // "The scheduler will harass the user with a screen break until it is done completely."
        val busy = EyesRulesOracle.live(untilTen, at(8, 40), List(30) { at(8) + it * 60_000L })
        assertEquals("8:29:00-8:34:00", busy.breaks.of(Kind.B5).last())
        assertEquals(30, busy.breaks.count { it.kind == Kind.B5 })
    }

    /** Due inside a rest that began 5 minutes earlier: moved to where the rest began, it is all in it, and is there. */
    @Test
    fun a_break_a_rest_covers_is_where_the_rest_begins() {
        val rest = listOf(Span(at(7, 55), at(8, 4)))
        val l = complete(day(at(7, 30), at(10, 30)).copy(resting = rest))
        assertEquals(listOf("9:00:00"), l.starts(Kind.B15))
        assertEquals(listOf("7:55:00", "10:15:00"), l.starts(Kind.B5))
        // With no 15min break to come, the next is an hour after its end.
        assertEquals(listOf("7:55:00", "9:00:00"), complete(day(at(7, 30), at(9, 50)).copy(resting = rest, refused = listOf("15min break" to Span(at(7), at(12))))).starts(Kind.B5))
        // One that begins where the break is due covers it too.
        assertEquals(listOf("8:00:00", "10:15:00"), complete(day(at(7, 30), at(10, 30)).copy(resting = listOf(Span(at(8), at(8, 6))))).starts(Kind.B5))
    }

    /**
     * *"If this is the i with the final lowest $s$"*: a 15min break due at 9:03, a 5min one due at 9:00 and a 20s one due at 8:59:30, in a rest begun
     * at 8:58, are read at 8:58 but for the last: *"longest $d$ first"*, which leaves nothing to the others.
     */
    @Test
    fun the_lowest_is_read_once_each_is_moved_back() {
        val l = complete(
            Line(
                at(8, 45), at(9, 40), resting = listOf(Span(at(6, 40), at(7, 3)), Span(at(8, 58), at(9, 6))),
                breaks = listOf(Break(Kind.B5, Span(at(7, 55), at(8))), Break(Kind.B20, Span(at(8, 39, 10), at(8, 39, 30)))),
            ),
        )
        assertEquals(listOf("8:58:00-9:13:00"), l.breaks.filter { it.span.start > at(8, 45) }.of(Kind.B15))
        assertEquals(emptyList(), l.breaks.filter { it.span.start > at(8, 45) }.of(Kind.B5))
        assertEquals("9:33:00", l.starts(Kind.B20).first())
    }

    /** The rest is too short for it: the break is moved to where the rest began, and goes on after it. */
    @Test
    fun a_break_due_in_a_short_rest_rolls_back() {
        val l = complete(day(at(7, 30), at(8, 30)).copy(resting = listOf(Span(at(7, 57), at(8, 1)))))
        assertEquals(listOf("7:57:00-8:02:00"), l.breaks.of(Kind.B5))
        // Due right where the rest ends, too: `a ≤ b < s`.
        assertEquals(listOf("7:57:00-8:02:00"), complete(day(at(7, 30), at(8, 30)).copy(resting = listOf(Span(at(7, 57), at(8))))).breaks.of(Kind.B5))
        // Over a minute before: no rest holds up to it.
        assertEquals(listOf("8:00:00-8:05:00"), complete(day(at(7, 30), at(8, 30)).copy(resting = listOf(Span(at(7, 57), at(7, 59))))).breaks.of(Kind.B5))
    }

    /** The same rest begun behind the chip: the break starts at the chip, `max(p, now)`. */
    @Test
    fun a_rest_begun_behind_the_chip_has_it_at_the_chip() {
        val l = complete(day(at(7, 58), at(8, 30)).copy(resting = listOf(Span(at(7, 55), at(8, 1))), breaks = listOf(Break(Kind.B20, Span(at(7, 40), at(7, 40, 20))))))
        assertEquals(listOf("7:58:00"), l.starts(Kind.B5))
    }

    /** "$break title$ is not "20s break"": it is not moved, and is there in a rest. */
    @Test
    fun a_20s_break_is_not_rolled_back() {
        val l = complete(day(at(7, 10), at(7, 50)).copy(resting = listOf(Span(at(7, 15), at(7, 25)))))
        assertEquals(listOf("7:20:00", "7:40:20"), l.starts(Kind.B20))
    }

    /** 15 minutes without the eyes count for both longer breaks, and not for the 20s one: nobody looked away. */
    @Test
    fun a_long_rest_counts() {
        val l = complete(day(at(7), at(11)).copy(resting = listOf(Span(at(7, 30), at(7, 50)))))
        assertEquals(listOf("8:50:00"), l.starts(Kind.B5))
        assertEquals(listOf("9:50:00"), l.starts(Kind.B15))
        assertEquals(listOf("7:20:00", "7:40:20", "8:00:40", "8:21:00", "8:41:20"), l.starts(Kind.B20).take(5))
        // Of 14 minutes, it does not.
        assertEquals(listOf("9:00:00"), complete(day(at(7), at(11)).copy(resting = listOf(Span(at(7, 30), at(7, 44))))).starts(Kind.B15))
    }

    /** "sleep" stands for the three of them, and so does "1h before bed", which is "looking 20 feet away". */
    @Test
    fun a_night_stands_for_every_break() {
        val l = complete(day(at(20, 50), at(33)).copy(breaks = listOf(Break(Kind.B15, Span(at(20, 15), at(20, 30))))))
        assertEquals(listOf("20:50:00", "31:20:00"), l.starts(Kind.B20).take(2))
        assertEquals(listOf("32:00:00"), l.starts(Kind.B5))
        assertEquals(emptyList(), l.starts(Kind.B15))
    }

    /** What the user's edit refuses moves a break past it. */
    @Test
    fun a_refused_break_moves_past_the_edit() {
        val l = complete(day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(7, 50), at(8, 20)))))
        assertEquals(listOf("8:20:00"), l.starts(Kind.B5))
        // A rest right there is one it can be in, wherever it was due.
        assertEquals(listOf("8:20:00"), complete(day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(7, 50), at(8, 20))), resting = listOf(Span(at(8, 20), at(8, 26))))).starts(Kind.B5))
    }

    /** "From s to s+d $break title$ appears everywhere it is allowed", and not being whole, it is wanted again: "Small fragmented screen breaks can get scheduled." */
    @Test
    fun a_break_is_in_pieces_where_an_edit_refuses_it() {
        val l = complete(day(at(7), at(8, 55)).copy(refused = listOf("5min break" to Span(at(8, 3), at(8, 40)))))
        assertEquals(listOf("8:00:00-8:03:00", "8:40:00-8:45:00"), l.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.check(l))
        val holed = complete(day(at(7), at(8, 55)).copy(refused = listOf("5min break" to Span(at(8, 2), at(8, 3)))))
        assertEquals(listOf("8:00:00-8:02:00", "8:03:00-8:05:00", "8:05:00-8:10:00"), holed.breaks.of(Kind.B5))
    }

    /** One the user placed is a break like another once it is whole, and does not count when it is shorter. */
    @Test
    fun a_users_break_counts_when_it_is_whole() {
        assertEquals(listOf("8:00:00"), complete(day(at(7, 10), at(8, 50)).copy(placed = listOf(Break(Kind.B5, Span(at(7, 30), at(7, 33)))))).starts(Kind.B5))
        assertEquals(listOf("8:35:00"), complete(day(at(7, 10), at(8, 50)).copy(placed = listOf(Break(Kind.B5, Span(at(7, 30), at(7, 35)))))).starts(Kind.B5))
        // Due in it, a break is moved to where it starts: no rule placed it, so it is a rest like another.
        assertEquals(listOf("7:58:00-8:03:00"), complete(day(at(7, 10), at(8, 50)).copy(placed = listOf(Break(Kind.B5, Span(at(7, 58), at(8, 1)))))).breaks.of(Kind.B5))
    }

    /** The 15 min due at 9:00 falls in the 5 min due at 8:57: both are there, and what comes next is counted from the end of the two. */
    @Test
    fun a_15min_break_due_in_a_5min_one() {
        val l = complete(day(at(8), at(11)).copy(breaks = listOf(Break(Kind.B5, Span(at(7, 52), at(7, 57))))))
        assertEquals(listOf("8:57:00-9:02:00"), l.breaks.of(Kind.B5).drop(1).take(1))
        assertEquals(listOf("9:00:00-9:15:00"), l.breaks.of(Kind.B15))
        assertEquals("10:15:00", l.starts(Kind.B5).last())
        assertEquals(listOf("8:17:00", "8:37:20", "9:35:00"), l.starts(Kind.B20).take(3))
    }

    /** A 20s break due after where a longer one, due later, is moved back to: that one is the lowest, and stands for it. */
    @Test
    fun a_20s_break_due_in_a_rest_another_break_is_moved_to() {
        val start = day(at(7, 50), at(8, 30)).copy(breaks = listOf(Break(Kind.B20, Span(at(7, 37, 40), at(7, 38)))), resting = listOf(Span(at(7, 57), at(8, 1))))
        val l = complete(start)
        assertEquals(listOf("8:22:00"), l.starts(Kind.B20))
        assertEquals(listOf("7:57:00-8:02:00"), l.breaks.of(Kind.B5))
        assertEquals(emptyList(), EyesRulesOracle.live(start, at(7, 57, 30)).begun.of(Kind.B20))
    }

    /** In mode "resting when locked" a lock is no "looking 20 feet away": no break is at the chip, and it waits for the return. */
    @Test
    fun a_break_due_in_a_lock_comes_at_the_return() {
        val l = EyesRulesOracle.live(untilTen, at(8, 15), modes = listOf(EyesRulesOracle.locked(Span(at(7, 57), at(8, 6)))))
        assertEquals(listOf("8:06:00-8:11:00"), l.breaks.of(Kind.B5))
        assertEquals(listOf("7:20:00", "7:40:20"), l.breaks.of(Kind.B20).map { it.substringBefore('-') }, "the longest first: the 20s break due at 8:00:40 is 20 minutes after it")
        assertEquals("8:31:00", clock(EyesRulesOracle.plan(l.copy(until = at(9))).first { it.kind == Kind.B20 }.span.start))
    }

    /** While it lasts, the break is right of the chip, which pushes it on. */
    @Test
    fun a_break_due_in_a_lock_is_pushed_on() {
        val l = EyesRulesOracle.live(untilTen, at(8, 2), modes = listOf(EyesRulesOracle.locked(Span(at(7, 58), at(8, 6)))))
        assertEquals(emptyList(), l.breaks.of(Kind.B5))
        assertEquals(at(8, 2) + 1, EyesRulesOracle.plan(l).first { it.kind == Kind.B5 }.span.start)
        val before = EyesRulesOracle.live(untilTen, at(7, 59), modes = listOf(EyesRulesOracle.locked(Span(at(7, 58), at(8, 6)))))
        assertEquals("8:00:00", clock(EyesRulesOracle.plan(before).first { it.kind == Kind.B5 }.span.start), "ahead, a device is taken to be unlocked")
    }

    /** A lock of 15 minutes is a rest of 15 minutes; not a 20s break, which is due at the return. */
    @Test
    fun a_long_lock_stands_for_the_longer_breaks() {
        val l = EyesRulesOracle.live(untilTen, at(8, 30), modes = listOf(EyesRulesOracle.locked(Span(at(7, 57), at(8, 20)))))
        assertEquals(emptyList(), l.breaks.of(Kind.B5))
        assertEquals("8:20:00-8:20:20", l.breaks.of(Kind.B20).last())
        assertEquals(listOf("9:20:20"), complete(l.copy(until = at(9, 40))).starts(Kind.B5), "an hour after the eyes are used again")
        assertEquals("10:20:20", complete(l.copy(until = at(10, 40))).starts(Kind.B15).single())
        // Unlocking is an action, where the rest ends: the 20s break after it is one of its own.
        val acted = EyesRulesOracle.live(untilTen, at(8, 30), listOf(at(8, 20)), listOf(EyesRulesOracle.locked(Span(at(7, 57), at(8, 20)))))
        assertEquals(listOf("9:20:00"), complete(acted.copy(until = at(9, 40))).starts(Kind.B5))
    }

    /** Locking in a break stops it: the eyes rest, and are not on something 20 feet away. It is wanted again at the return. */
    @Test
    fun a_lock_in_a_break_stops_it() {
        val l = EyesRulesOracle.live(untilTen, at(8, 30), modes = listOf(EyesRulesOracle.locked(Span(at(8, 0, 5), at(8, 12)))))
        assertEquals(listOf("8:00:00-8:00:05", "8:12:00-8:17:00"), l.breaks.of(Kind.B5))
        // From 8:00 to 8:15 without the eyes, the break's start included: 15 minutes.
        val longer = EyesRulesOracle.live(untilTen, at(8, 30), modes = listOf(EyesRulesOracle.locked(Span(at(8, 0, 5), at(8, 15)))))
        assertEquals(listOf("8:00:00-8:00:05"), longer.breaks.of(Kind.B5))
    }

    /** In mode "looking 20 feet away when locked", a lock is what a break is for. */
    @Test
    fun looking_away_when_locked() {
        val looking = EyesRulesOracle.atChip(listOf(Mode.RESTING_WHEN_LOCKED, Mode.LOOKING_WHEN_LOCKED), false, Span(at(7, 57), at(8, 6)))
        val l = EyesRulesOracle.live(untilTen, at(8, 30), modes = listOf(looking))
        assertEquals(listOf("8:00:00-8:05:00"), l.breaks.of(Kind.B5), "due while it lasts: at the chip, and taken")
        assertEquals("8:26:00-8:26:20", l.breaks.of(Kind.B20).last(), "20 minutes after the look away ended")
        // A lock in a break changes nothing to it.
        assertEquals(listOf("8:00:00-8:05:00"), EyesRulesOracle.live(untilTen, at(8, 30), modes = listOf(looking.copy(span = Span(at(8, 2), at(8, 10))))).breaks.of(Kind.B5))
    }

    /** Mode "no break": the eyes work, whatever is due; it all comes when the mode ends. */
    @Test
    fun no_break() {
        val none = EyesRulesOracle.atChip(listOf(Mode.RESTING_WHEN_LOCKED, Mode.NO_BREAK), true, Span(at(7, 55), at(8, 30)))
        val l = EyesRulesOracle.live(untilTen, at(8, 40), modes = listOf(none))
        assertEquals(listOf("8:30:00-8:35:00"), l.breaks.of(Kind.B5))
        assertEquals(2, l.breaks.count { it.kind == Kind.B20 })
        // Even in a rest of the plan, which is none any more.
        val rest = EyesRulesOracle.live(untilTen.copy(resting = listOf(Span(at(7, 55), at(8, 20)))), at(8, 40), modes = listOf(none))
        assertEquals(listOf("8:30:00-8:35:00"), rest.breaks.of(Kind.B5))
    }

    /** Mode "unlocked so not resting" → "20s break" or "exhausting the eyes". */
    @Test
    fun not_resting_when_unlocked() {
        val on = EyesRulesOracle.atChip(listOf(Mode.RESTING_WHEN_LOCKED, Mode.NOT_RESTING_WHEN_UNLOCKED), true, Span(at(7, 50, 30), at(8, 30)))
        val l = EyesRulesOracle.live(untilTen.copy(resting = listOf(Span(at(7, 55), at(8, 20)))), at(8, 40), modes = listOf(on))
        assertEquals(listOf("8:30:00-8:35:00"), l.breaks.of(Kind.B5))
        assertEquals(listOf("7:20:00", "7:40:20", "8:00:40", "8:21:00"), l.breaks.of(Kind.B20).map { it.substringBefore('-') })
    }

    /** The modes hold together, and where two can't, the one switched on last does. */
    @Test
    fun the_modes_at_the_chip() {
        fun asked(vararg on: Mode, unlocked: Boolean) = EyesRulesOracle.atChip(on.toList(), unlocked, Span(0, 1)).let { a ->
            listOfNotNull(a.eyes?.let { if (it) "eyes" else "no eyes" }, "looking".takeIf { a.looking }, a.refuses.map { it.length / 1000 }.sorted().toString().takeIf { a.refuses.isNotEmpty() }).joinToString()
        }
        val every = "[20, 300, 900]"
        assertEquals("", asked(Mode.RESTING_WHEN_LOCKED, unlocked = true))
        assertEquals("no eyes, $every", asked(Mode.RESTING_WHEN_LOCKED, unlocked = false))
        assertEquals("no eyes, looking", asked(Mode.RESTING_WHEN_LOCKED, Mode.LOOKING_WHEN_LOCKED, unlocked = false))
        assertEquals("no eyes, $every", asked(Mode.LOOKING_WHEN_LOCKED, Mode.RESTING_WHEN_LOCKED, unlocked = false))
        assertEquals("eyes, [300, 900]", asked(Mode.NOT_RESTING_WHEN_UNLOCKED, unlocked = true))
        assertEquals("no eyes", asked(Mode.NOT_RESTING_WHEN_UNLOCKED, unlocked = false))
        assertEquals("eyes, $every", asked(Mode.RESTING_WHEN_LOCKED, Mode.NO_BREAK, unlocked = false))
        assertEquals("no eyes, $every", asked(Mode.NO_BREAK, Mode.RESTING_WHEN_LOCKED, unlocked = false))
        assertEquals("eyes, $every", asked(Mode.NO_BREAK, Mode.NOT_RESTING_WHEN_UNLOCKED, unlocked = true))
        // (the records of locks say so by themselves, and no task is there in mode "inactivity")
        assertEquals("no eyes", asked(unlocked = false))
        assertEquals("no eyes", asked(Mode.INACTIVITY, unlocked = true))
        assertEquals("eyes, $every", asked(Mode.NO_BREAK, Mode.INACTIVITY, unlocked = true))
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

    /** After any past, the breaks drawn ahead are the ones the chip leaves as it moves on: random actions, rests, locks and refusals. */
    @Test
    fun what_is_drawn_ahead_is_what_is_lived() {
        for (seed in 1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 150)) {
            val r = Random(seed)
            val now = at(8) + r.nextLong(at(10))
            fun spans(n: Int, from: Long, to: Long) = List(r.nextInt(n + 1)) { val a = from + r.nextLong(to - from); Span(a, a + (1 + r.nextInt(40)) * 60_000L) }
            val start = day(now, now + at(6)).copy(
                actions = List(r.nextInt(30)) { at(7) + r.nextLong(now - at(7) + 1) },
                resting = spans(8, at(7), now + at(5)),
                looking = spans(1, at(7), now + at(5)),
                refused = spans(3, now, now + at(5)).map { Kind.entries[r.nextInt(3)].label to it },
                placed = if (r.nextInt(3) == 0) spans(2, now, now + at(5)).map { Break(Kind.entries[r.nextInt(3)], it) } else emptyList(),
                modes = spans(2, at(7), now - at(1)).map { EyesRulesOracle.locked(Span(it.start, minOf(it.end, now))) },
            )
            fun told(l: List<Break>) = l.filter { it.span.start in now..now + at(5) }.map { "${it.kind} ${clock(it.span.start)}-${clock(it.span.end)}" }.sorted()
            val plan = EyesRulesOracle.plan(start)
            // (the chip stopped here and there, what is ahead read again from each place)
            var l = start
            for (stop in List(12) { now + r.nextLong(at(5)) }.sorted() + (now + at(5))) l = EyesRulesOracle.live(l, stop)
            assertEquals(told(plan.filter { it.span.start < now + at(5) }), told(l.breaks), "seed $seed")
        }
    }

    /** A mode in force does to what is lived what it says at each position of the chip, however often it is read. */
    @Test
    fun a_mode_is_lived_the_same_however_often_it_is_read() {
        for (seed in 1..60) {
            val r = Random(seed)
            fun spans(n: Int) = List(r.nextInt(n + 1)) { val a = at(7) + r.nextLong(at(5)); Span(a, a + (1 + r.nextInt(50)) * 60_000L) }
            val start = day(at(7), at(13)).copy(resting = spans(5))
            val modes = EyesRulesOracle.merge(spans(4)).map { s -> EyesRulesOracle.atChip(Mode.entries.shuffled(r).take(1 + r.nextInt(3)), r.nextBoolean(), s) }
            val acts = List(r.nextInt(12)) { at(7) + r.nextLong(at(5)) }.distinct().sorted().filter { a -> modes.none { it.eyes == false && it.span.start <= a && a < it.span.end } }
            fun lived(stops: List<Long>): List<String> {
                var l = start
                for (stop in stops + at(12)) l = EyesRulesOracle.live(l, stop, acts, modes)
                return l.breaks.map { "${it.kind} ${clock(it.span.start)}-${clock(it.span.end)}" }.sorted()
            }
            val once = lived(emptyList())
            assertEquals(once, lived(List(25) { at(7) + 1 + r.nextLong(at(5)) }.sorted()), "seed $seed: ${modes.map { clock(it.span.start) + "-" + clock(it.span.end) + " " + it.eyes + " " + it.refuses.size }}")
        }
    }

}
