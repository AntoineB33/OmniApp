package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.EyeBreaks
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.model.EyeGoal
import org.example.project.scheduler.model.EyeRest
import org.example.project.spec.EyesRulesOracle.AtChip
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/** [EyeBreaks] held against [EyesRulesOracle], which shares no code with it: on lines worked out by hand, and on random ones. */
class EyeBreaksTest {
    companion object {
        private const val MIN = 60_000L
        private const val HOUR = 60 * MIN

        internal fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) } + x.mod(1000L).let { if (it == 0L) "" else ".%03d".format(it) }
        internal val modes = mapOf(
            LineMode.IntensiveWhenScreenOn to EyesRulesOracle.Mode.INTENSIVE_WHEN_SCREEN_ON, LineMode.ReadingABook to EyesRulesOracle.Mode.READING_A_BOOK,
            LineMode.LessIntensiveWhenScreenOn to EyesRulesOracle.Mode.LESS_INTENSIVE_WHEN_SCREEN_ON, LineMode.LessIntensive to EyesRulesOracle.Mode.LESS_INTENSIVE,
            LineMode.Inactivity to EyesRulesOracle.Mode.INACTIVITY,
        )

        private fun span(s: Span) = DynamicPeriods.Span(s.start, s.end)

        /** What the app's code reads of the judge's [line], the modes given as the app writes them. */
        internal fun read(line: Line, passed: List<EyeBreaks.Passed> = emptyList()): EyeBreaks.Line = EyeBreaks.Line(
            around = EyeBreaks.Around(
                rests = EyesRulesOracle.merge(line.resting + line.sleeps + line.beforeBeds).map(::span),
                sleeps = EyesRulesOracle.merge(line.sleeps).map(::span),
                less = EyesRulesOracle.merge(line.less).map(::span),
            ),
            breaks = line.breaks.map { EyeBreaks.Break(DynamicPeriods.LABEL_5MIN, it.span.start, it.span.end) },
            actions = line.actions,
            passed = passed,
            refusedAtChip = if (passed.any { it.startMillis <= line.now && line.now < it.endMillis && ChipMode.refusesEveryBreak(it.mode) }) setOf(DynamicPeriods.LABEL_5MIN) else emptySet(),
            specs = EyeBreaks.DEFAULT.map { s -> s.copy(refused = EyesRulesOracle.merge(line.refused.filter { it.first == Kind.B5.label }.map { it.second }).map(::span), placed = line.placed.map { span(it.span) }, goals = line.goals.map { g -> EyeGoal(g.less, g.within, g.ways.map { (n, l) -> EyeRest(n, l) }) }) },
        )

        /** Goals as a user could write them: one of either kind, each with a way or two to have them; [several], more of both that may contradict each other. */
        internal fun goals(r: Random, several: Boolean = false): List<EyesRulesOracle.Goal> = List(1 + r.nextInt(if (several) 3 else 2)) { k ->
            val within = (20 + r.nextInt(220)) * MIN
            val ways = List(1 + r.nextInt(2)) { (1 + r.nextInt(if (several) 3 else 2)) to (1 + r.nextInt(18)) * MIN }.filter { (n, l) -> within + l >= n * (l + 5 * MIN) }.ifEmpty { listOf(1 to 5 * MIN) }
            EyesRulesOracle.Goal(if (k < 2) k == 1 else r.nextBoolean(), within, ways)
        }

        internal fun told(line: Line): String = listOf(
            "goals " + line.goals.map { g -> (if (g.less) "light" else "high") + " " + g.within / MIN + "min: " + g.ways.joinToString(" or ") { (n, l) -> "$n x ${l / MIN}min" } },
            "now ${clock(line.now)}", "breaks " + line.breaks.map { told(it.span) }, "resting " + line.resting.map(::told), "less " + line.less.map(::told),
            "sleeps " + line.sleeps.map(::told) + " beds " + line.beforeBeds.map(::told), "acts " + line.actions.map(::clock), "refused " + line.refused.map { it.first + " " + told(it.second) },
            "placed " + line.placed.map { told(it.span) }, "modes " + line.modes.map { told(it.span) + " eyes " + it.eyes + " less " + it.less },
        ).joinToString("\n   ")

        internal fun told(s: Span) = clock(s.start) + "-" + clock(s.end)

        /** [line] with the breaks the app puts ahead on it. */
        internal fun drawn(line: Line, passed: List<EyeBreaks.Passed> = emptyList()): Line =
            line.copy(breaks = line.breaks + EyeBreaks.ahead(read(line, passed), line.now, line.until).map { EyesRulesOracle.Break(Kind.B5, Span(it.startMillis, it.endMillis)) })
    }

    // (22:50 to 6:50, and the hour before)
    private val sleeps = List(4) { Span((it * 24 - 2) * HOUR + 50 * MIN, (it * 24 + 6) * HOUR + 50 * MIN) }
    private val beds = sleeps.map { Span(it.start - HOUR, it.start) }
    private val up = 6 * HOUR + 50 * MIN

    private fun ahead(line: Line, passed: List<EyeBreaks.Passed> = emptyList()): List<String> {
        val d = drawn(line, passed)
        assertEquals(emptyList(), EyesRulesOracle.check(d), told(d))
        return d.breaks.filter { it.span.start >= line.now }.map { told(it.span) }
    }

    /** What the modes on ask of the chip, as the app codes it and as the text has it. */
    @Test
    fun the_modes_ask_of_the_chip_what_the_rules_say() {
        fun orders(of: List<LineMode>): List<List<LineMode>> = listOf(emptyList<LineMode>()) + of.flatMap { m -> orders(of - m).map { it + m } }
        for (on in orders(LineMode.entries).distinct()) for (screen in listOf(true, false)) {
            val code = LineModes.atChip(on, screen)
            val asked = EyesRulesOracle.atChip(on.map(modes::getValue), screen, Span(0, 1))
            val said = "$on, a screen on $screen: $asked"
            assertEquals(asked.eyes, ChipMode.usesEyes(code), said)
            assertEquals(asked.less, ChipMode.lessIntensive(code), said)
            // "eye rest and moving" → no screen task of either kind
            assertEquals(asked.eyes, ChipMode.refusesEveryBreak(code), said)
            assertEquals(LineMode.Inactivity in on, ChipMode.noTask(code), said)
            assertEquals(!screen, ChipMode.locked(code), said)
        }
    }

    /** *"User action on a device of the account → "high eye-strain" (but a mode rule wins over it)"*. */
    @Test
    fun a_mode_wins_over_a_user_action() {
        fun line(mode: Int?, less: Boolean, acts: List<Long>): List<String> {
            val on = Span(up, up + 30 * MIN)
            val rest = Span(on.end, 11 * HOUR)
            return ahead(
                Line(
                    on.end, 11 * HOUR, sleeps = sleeps, beforeBeds = beds, actions = acts, resting = if (mode == null) listOf(Span(on.start, rest.end)) else listOf(rest),
                    modes = if (mode == null) emptyList() else listOf(AtChip(on, eyes = true, less = less)),
                ),
                if (mode == null) emptyList() else listOf(EyeBreaks.Passed(on.start, on.end, mode)),
            )
        }
        val act = listOf(up + 10 * MIN)
        assertEquals(line(ChipMode.LESS_INTENSIVE, true, emptyList()), line(ChipMode.LESS_INTENSIVE, true, act))
        assertEquals(line(ChipMode.INTENSIVE, false, emptyList()), line(ChipMode.INTENSIVE, false, act))
        // With no mode there, the action is high eye-strain: its hour asks for a break.
        assertEquals(emptyList(), line(null, false, emptyList()))
        assertEquals(1, line(null, false, act).size)
    }

    /** Intensive work: 5 minutes an hour after the last ones. */
    @Test
    fun a_morning_at_a_screen() {
        assertEquals(listOf("7:50:00-7:55:00", "8:55:00-9:00:00", "10:00:00-10:05:00"), ahead(Line(up, 11 * HOUR, sleeps = sleeps, beforeBeds = beds)).take(3))
    }

    /** Less intensive work: two breaks in every two hours, evenly. */
    @Test
    fun a_morning_of_less_intensive_work() {
        val l = Line(up, 13 * HOUR, sleeps = sleeps, beforeBeds = beds, less = listOf(Span(0, 24 * HOUR)))
        assertEquals(listOf("7:47:30-7:52:30", "8:50:00-8:55:00", "9:52:30-9:57:30"), ahead(l).take(3))
    }

    /** Nobody needs a screen from 7:20 to 7:40: a break there costs nothing, the latest that does. */
    @Test
    fun a_break_goes_where_it_takes_no_time_from_a_task() {
        assertEquals("7:35:00-7:40:00", ahead(Line(up, 11 * HOUR, sleeps = sleeps, beforeBeds = beds, resting = listOf(Span(7 * HOUR + 20 * MIN, 7 * HOUR + 40 * MIN)))).first())
        // Four minutes of the five are spared too; one is not worth having all that follow half an hour sooner.
        assertEquals("7:20:00-7:25:00", ahead(Line(up, 11 * HOUR, sleeps = sleeps, beforeBeds = beds, resting = listOf(Span(7 * HOUR + 20 * MIN, 7 * HOUR + 24 * MIN)))).first())
        assertEquals("7:50:00-7:55:00", ahead(Line(up, 11 * HOUR, sleeps = sleeps, beforeBeds = beds, resting = listOf(Span(7 * HOUR + 20 * MIN, 7 * HOUR + 21 * MIN)))).first())
    }

    /** With no screen task ahead there is nothing to rest from. */
    @Test
    fun no_break_where_nothing_needs_one() {
        assertEquals(emptyList(), ahead(Line(up, 20 * HOUR, sleeps = sleeps, beforeBeds = beds, resting = listOf(Span(-HOUR, 40 * HOUR)))))
    }

    /** An hour without one already: at once, and after the chip where the mode refuses it there. */
    @Test
    fun one_that_is_overdue_is_as_soon_as_it_can_be() {
        val l = Line(9 * HOUR, 12 * HOUR, sleeps = sleeps, beforeBeds = beds)
        assertEquals("9:00:00-9:05:00", ahead(l).first())
        val on = LineModes.atChip(listOf(LineMode.IntensiveWhenScreenOn), unlocked = true)
        val at = AtChip(Span(up, 9 * HOUR + 1), eyes = true)
        assertEquals("9:00:00.001-9:05:00.001", ahead(l.copy(modes = listOf(at)), listOf(EyeBreaks.Passed(up, 9 * HOUR + 1, on))).first())
        // The user forbade it for half an hour.
        assertEquals("9:30:00-9:35:00", ahead(l.copy(refused = listOf(Kind.B5.label to Span(9 * HOUR, 9 * HOUR + 30 * MIN)))).first())
    }

    /** A line as it could be: its past, what the user did, what they forbade and placed, the modes the chip went through. */
    private fun random(r: Random): Pair<Line, List<EyeBreaks.Passed>> {
        val now = 7 * HOUR + r.nextLong(30 * HOUR)
        fun spans(n: Int, from: Long, to: Long, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong((to - from) / 1000) * 1000; Span(a, a + (1 + r.nextInt(most * 60)) * 1000L) }
        val acts = List(r.nextInt(8)) { now - r.nextLong(if (r.nextBoolean()) 20 * MIN else 3 * HOUR) }.distinct().sorted()
        val went = ArrayList<Pair<AtChip, EyeBreaks.Passed>>()
        var from = now - r.nextLong(4 * HOUR)
        while (r.nextInt(3) > 0 && from < now) {
            val on = LineMode.entries.shuffled(r).take(r.nextInt(4))
            val screen = r.nextInt(3) == 0
            val to = if (r.nextInt(3) == 0) now + 1 else minOf(now + 1, from + 1 + r.nextLong(50 * MIN))
            went += EyesRulesOracle.atChip(on.map(modes::getValue), screen, Span(from, to)) to EyeBreaks.Passed(from, to, LineModes.atChip(on, screen))
            from = to + r.nextLong(40 * MIN)
        }
        val behind = List(r.nextInt(5)) { val a = now - 5 * MIN - r.nextLong(3 * HOUR); Span(a, a + if (r.nextInt(4) == 0) 1 + r.nextLong(5 * MIN) else 5 * MIN) }
            .filter { b -> acts.none { b.start <= it && it < b.end } && went.none { (m, _) -> m.eyes && m.span.start < b.end && b.start < m.span.end } }
        return Line(
            now = now, until = now + 14 * HOUR, breaks = behind.map { EyesRulesOracle.Break(Kind.B5, it) }.sortedBy { it.span.start },
            sleeps = sleeps, beforeBeds = beds, actions = acts,
            resting = spans(5, now - 3 * HOUR, now + 12 * HOUR, 40) + beds, less = spans(4, now - 3 * HOUR, now + 12 * HOUR, 200),
            refused = if (r.nextInt(3) == 0) spans(4, now - HOUR, now + 10 * HOUR, 40).map { Kind.B5.label to it } else emptyList(),
            placed = if (r.nextInt(3) == 0) spans(3, now - 3 * HOUR, now + 10 * HOUR, 20).map { EyesRulesOracle.Break(Kind.B5, it) } else emptyList(),
            modes = went.map { it.first },
        ) to went.map { it.second }
    }

    @Test
    fun the_breaks_ahead_of_any_line_keep_the_goals() = ofAnyLine { line, _ -> line }

    /** *"Any change of those set of rules and goals from real life contexts must naturally be included in what the two schedulers are able to solve"*. */
    @Test
    fun and_any_other_goals_of_that_form() = ofAnyLine { line, r -> goals(r).let { g -> line.copy(goals = g, until = line.now + 20 * HOUR) } }

    /** Several of a kind can ask for more than there is place for, and the judge reads each alone: few lines lack a break one of them could have. */
    @Test
    fun and_nearly_all_that_several_goals_of_a_kind_ask_for() {
        val lacking = (1..1_000).toList().parallelStream().map { seed ->
            val r = Random(seed)
            val (drawn, passed) = random(r)
            val line = drawn.copy(goals = goals(r, several = true), until = drawn.now + 20 * HOUR)
            EyesRulesOracle.check(drawn(line, passed)).any { it.rule == "a break in the hour from there" }
        }.toList().count { it }
        println("$lacking of 1000 lines lack a break")
        assertTrue(lacking <= 15, "$lacking of 1000 lines")
    }

    private fun ofAnyLine(goals: (Line, Random) -> Line) {
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: 1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 1_000)
        val failed = seeds.toList().parallelStream().map { seed ->
            val r = Random(seed)
            val (drawn, passed) = random(r)
            val line = goals(drawn, r)
            val d = drawn(line, passed)
            val wrong = EyesRulesOracle.check(d)
            if (wrong.isEmpty()) "" else "seed $seed: ${wrong.take(3).map { it.rule + " " + clock(it.at) }}\n   ${told(d)}"
        }.toList().filter { it.isNotEmpty() }
        println("${seeds.count()} lines, ${failed.size} wrong")
        failed.take(3).forEach(::println)
        assertTrue(failed.isEmpty(), "${failed.size} of ${seeds.count()} lines; ${failed.joinToString("\n") { it.substringBefore("\n") }}\n${failed.joinToString("\n")}")
    }

    /** At a screen all day but here and there: no way to put them lacks fewer hours, nor, lacking as few, takes less from the tasks. */
    @Test
    fun no_other_way_to_put_them_is_better() {
        var over = 0
        var of = 0
        var short = 0
        var shortest = 0
        for (seed in 1..300) {
            val r = Random(seed)
            val until = 330
            fun some(n: Int, most: Int) = List(r.nextInt(n + 1)) { val a = 1 + r.nextInt(until); a until a + 1 + r.nextInt(most) }.flatten().toSet()
            val resting = some(4, 25)
            val refused = if (r.nextBoolean()) some(2, 80) else emptySet()
            fun spans(of: Set<Int>) = EyesRulesOracle.merge(of.map { Span(it * MIN, (it + 1) * MIN) })
            val line = Line(0, (until + 200) * MIN, sleeps = listOf(Span(-8 * HOUR, 0)), resting = spans(resting), refused = spans(refused).map { Kind.B5.label to it })
            val starts = EyeBreaks.ahead(read(line), 0, (until + 1) * MIN).map { (it.startMillis / MIN).toInt() }
            fun lacking(of: List<Int>): Int = (listOf(-5) + of).zip(of + (until + 1000)).sumOf { (a, b) -> (a + 5 until minOf(b, until - 60)).count { it !in resting && it + 60 < b } }
            fun taken(of: List<Int>): Int = of.sumOf { s -> (s until s + 5).count { it !in resting } }
            // (what is for the hours past the window is not of it)
            val needed = starts.indices.map { starts.take(it) }.plusElement(starts).first { lacking(it) == lacking(starts) }
            val (fewest, least) = EyesRulesOracle.least(until, resting, refused)
            val lost = lacking(starts) - fewest
            assertTrue(lost <= 5, "seed $seed: $lost more minutes whose hour has no break, at $starts, resting $resting, refused $refused")
            val more = taken(needed) - least
            assertTrue(more <= 5, "seed $seed: ${taken(needed)} minutes taken and not $least, at $needed, resting $resting, refused $refused")
            over += more
            short += lost
            shortest += fewest
            of += least
        }
        println("$over minutes more than the best there is, of $of; $short more whose hour has no break, of $shortest")
        // (what the user forbade hours ahead would have the breaks before it a little sooner, one after the other: it is not looked for)
        assertTrue(short * 100 <= shortest, "$short more minutes whose hour has no break, of $shortest")
        // (each is put for what comes after it on average: a hundredth or so is what knowing the whole day would spare)
        assertTrue(over * 50 <= of, "$over minutes more than the best there is, of $of")
    }
}
