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
import org.example.project.spec.EyesRulesOracle.AtChip
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/** [EyeBreaks] held against [EyesRulesOracle], which shares no code with it, on random lines. */
class EyeBreaksTest {
    companion object {
        private const val MIN = 60_000L
        private const val HOUR = 60 * MIN

        internal fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) } + x.mod(1000L).let { if (it == 0L) "" else ".%03d".format(it) }
        internal val kinds = mapOf(DynamicPeriods.LABEL_20S to Kind.B20, DynamicPeriods.LABEL_5MIN to Kind.B5, DynamicPeriods.LABEL_15MIN to Kind.B15)
        private val labels = kinds.entries.associate { (l, k) -> k to l }
        internal val modes = mapOf(
            LineMode.NoBreak to EyesRulesOracle.Mode.NO_BREAK, LineMode.NotRestingWhenUnlocked to EyesRulesOracle.Mode.NOT_RESTING_WHEN_UNLOCKED,
            LineMode.LookingWhenLocked to EyesRulesOracle.Mode.LOOKING_WHEN_LOCKED, LineMode.RestingWhenLocked to EyesRulesOracle.Mode.RESTING_WHEN_LOCKED,
            LineMode.Inactivity to EyesRulesOracle.Mode.INACTIVITY,
        )

        private fun span(s: Span) = DynamicPeriods.Span(s.start, s.end)
        private fun of(b: EyesRulesOracle.Break) = EyeBreaks.Break(labels.getValue(b.kind), b.span.start, b.span.end)

        /** What the app's code reads of the judge's [line], the modes given as the app writes them. */
        internal fun read(line: Line, passed: List<EyeBreaks.Passed>): EyeBreaks.Line = EyeBreaks.Line(
            around = EyeBreaks.Around(
                rests = EyesRulesOracle.merge(line.resting + line.sleeps + line.beforeBeds).map(::span),
                looking = EyesRulesOracle.merge(line.looking + line.beforeBeds).map(::span),
                sleeps = EyesRulesOracle.merge(line.sleeps).map(::span),
            ),
            breaks = (line.breaks + line.begun).map(::of),
            cancelled = line.cancelled.map(::of),
            actions = line.actions,
            passed = passed,
            refusedAtChip = passed.filter { it.startMillis <= line.now && line.now < it.endMillis }.flatMap { p -> kinds.keys.filter { ChipMode.refuses(p.mode, it) } }.toSet(),
            specs = EyeBreaks.DEFAULT.map { s ->
                s.copy(
                    refused = EyesRulesOracle.merge(line.refused.filter { it.first == kinds.getValue(s.label).label }.map { it.second }).map(::span),
                    placed = line.placed.filter { it.kind == kinds.getValue(s.label) }.map { span(it.span) },
                )
            },
        )

        internal fun told(line: Line): String = listOf(
            "now ${clock(line.now)}", "breaks " + line.breaks.map { it.kind.name + " " + told(it.span) }, "begun " + line.begun.map { it.kind.name + " " + told(it.span) },
            "cancelled " + line.cancelled.map { it.kind.name + " " + told(it.span) }, "resting " + line.resting.map(::told), "looking " + line.looking.map(::told),
            "sleeps " + line.sleeps.map(::told) + " beds " + line.beforeBeds.map(::told), "acts " + line.actions.map(::clock), "refused " + line.refused.map { it.first + " " + told(it.second) },
            "placed " + line.placed.map { it.kind.name + " " + told(it.span) }, "modes " + line.modes.map { told(it.span) + " eyes " + it.eyes + (if (it.looking) " looking" else "") + " refuses " + it.refuses },
        ).joinToString("\n   ")

        private fun told(s: Span) = clock(s.start) + "-" + clock(s.end)
    }

    private val sleeps = List(4) { Span((it * 24 - 2) * HOUR, (it * 24 + 7) * HOUR) }
    private val beds = sleeps.map { Span(it.start - HOUR, it.start) }

    /** What the modes on ask of the chip, as the app codes it and as the rules have it. */
    @Test
    fun the_modes_ask_of_the_chip_what_the_rules_say() {
        fun orders(of: List<LineMode>): List<List<LineMode>> = listOf(emptyList<LineMode>()) + of.flatMap { m -> orders(of - m).map { it + m } }
        for (on in orders(LineMode.entries).distinct()) for (unlocked in listOf(true, false)) {
            val code = LineModes.atChip(on, unlocked)
            val asked = EyesRulesOracle.atChip(on.map(modes::getValue), unlocked, Span(0, 1))
            val said = "$on, unlocked $unlocked: $asked"
            assertEquals(asked.eyes == true, ChipMode.usesEyes(code), said)
            assertEquals(asked.eyes == false, ChipMode.restsEyes(code), said)
            assertEquals(asked.looking, ChipMode.looksAway(code), said)
            assertEquals(asked.refuses, kinds.filter { ChipMode.refuses(code, it.key) }.values.toSet(), said)
            assertEquals(asked.refuses.size == 3, ChipMode.refusesEveryBreak(code), said)
            assertEquals(LineMode.Inactivity in on, ChipMode.noTask(code), said)
        }
    }

    /** A line as it could be: its past, what the user did, what they forbade and placed, the modes the chip went through. */
    private fun random(r: Random): Pair<Line, List<EyeBreaks.Passed>> {
        val now = 7 * HOUR + r.nextLong(30 * HOUR)
        fun spans(n: Int, from: Long, to: Long, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong((to - from) / 1000) * 1000; Span(a, a + (1 + r.nextInt(most * 60)) * 1000L) }
        fun kind() = Kind.entries[r.nextInt(3)]
        val acts = List(r.nextInt(8)) { now - r.nextLong(if (r.nextBoolean()) 20 * MIN else 3 * HOUR) }.distinct().sorted()
        val went = ArrayList<Pair<AtChip, EyeBreaks.Passed>>()
        var from = now - r.nextLong(4 * HOUR)
        while (r.nextInt(3) > 0 && from < now) {
            val on = LineMode.entries.shuffled(r).take(r.nextInt(4))
            val unlocked = r.nextInt(3) == 0
            val to = if (r.nextInt(3) == 0) now + 1 else minOf(now + 1, from + 1 + r.nextLong(50 * MIN))
            went += EyesRulesOracle.atChip(on.map(modes::getValue), unlocked, Span(from, to)) to EyeBreaks.Passed(from, to, LineModes.atChip(on, unlocked))
            from = to + r.nextLong(40 * MIN)
        }
        val behind = List(r.nextInt(5)) { val k = kind(); val a = now - r.nextLong(3 * HOUR); EyesRulesOracle.Break(k, Span(a, a + if (r.nextInt(4) == 0) 1 + r.nextLong(k.length) else k.length)) }
            .map { b -> val cut = acts.firstOrNull { b.span.start < it && it < b.span.end }; if (cut == null) b else b.copy(span = Span(b.span.start, cut)) }
        return Line(
            now = now, until = now + 14 * HOUR,
            breaks = behind.filter { it.span.start <= now }.sortedBy { it.span.start },
            sleeps = sleeps, beforeBeds = beds, actions = acts,
            resting = spans(5, now - 3 * HOUR, now + 12 * HOUR, 40), looking = spans(2, now - 3 * HOUR, now + 12 * HOUR, 20),
            refused = if (r.nextInt(3) == 0) spans(4, now - HOUR, now + 10 * HOUR, 40).map { kind().label to it } else emptyList(),
            placed = if (r.nextInt(3) == 0) spans(3, now - 3 * HOUR, now + 10 * HOUR, 20).map { EyesRulesOracle.Break(kind(), it) } else emptyList(),
            modes = went.map { it.first },
            cancelled = if (r.nextInt(4) == 0) List(1) { val k = Kind.entries[1 + r.nextInt(2)]; val a = now - r.nextLong(2 * HOUR); EyesRulesOracle.Break(k, Span(a, a + k.length)) } else emptyList(),
        ) to went.map { it.second }
    }

    @Test
    fun the_breaks_ahead_are_those_the_procedure_gives() {
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: 1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 2_000)
        val failed = ArrayList<String>()
        for (seed in seeds) {
            val (line, passed) = random(Random(seed))
            fun said(b: EyesRulesOracle.Break) = "${clock(b.span.start)}-${clock(b.span.end)} ${b.kind}"
            val given = EyesRulesOracle.plan(line).map(::said)
            val found = EyeBreaks.ahead(read(line, passed), line.now, line.until).map { said(EyesRulesOracle.Break(kinds.getValue(it.label), Span(it.startMillis, it.endMillis))) }
            if (given.sorted() != found.sorted()) failed += "seed $seed: the rules' alone ${(given - found.toSet()).take(4)}, the app's alone ${(found - given.toSet()).take(4)}\n   ${told(line)}"
        }
        println("${seeds.count()} lines, ${failed.size} differ")
        failed.take(4).forEach(::println)
        assertTrue(failed.isEmpty(), "${failed.size} of ${seeds.count()} lines do not get the breaks the procedure gives; ${failed.firstOrNull()}")
    }

    /**
     * `docs/scheduler/consequences.md`: *"If a "5min break" has to move back to a stretch without "exhausting the eyes" that started left
     * of the chip and reaches it, it isn't cancelled for that: it takes the first position it can right of the chip, and the now line is
     * excluded from it."* — as that stretch leaves out the action it began right after.
     */
    @Test
    fun a_break_moved_back_to_the_chip_begins_right_after_it() {
        val action = 8 * HOUR
        val now = action + 4 * MIN
        // (due at 8:05, an hour after the last one ended)
        fun five(rest: Span, acted: Boolean = true, refused: Span? = null): List<Pair<String, String>> {
            val line = Line(
                now, now + 30 * MIN, sleeps = sleeps, beforeBeds = beds, actions = if (acted) listOf(action) else emptyList(), resting = listOf(rest),
                refused = listOfNotNull(refused?.let { Kind.B5.label to it }),
                breaks = listOf(EyesRulesOracle.Break(Kind.B5, Span(7 * HOUR, 7 * HOUR + 5 * MIN)), EyesRulesOracle.Break(Kind.B20, Span(now - MIN, now - MIN + 20_000))),
            )
            val found = EyeBreaks.ahead(read(line, emptyList()), now, line.until).filter { it.label == DynamicPeriods.LABEL_5MIN }.map { clock(it.startMillis) to clock(it.endMillis) }
            assertEquals(EyesRulesOracle.plan(line).filter { it.kind == Kind.B5 }.map { clock(it.span.start) to clock(it.span.end) }, found)
            return found
        }
        assertEquals(listOf("8:04:00.001" to "8:09:00.001"), five(Span(action, action + 7 * MIN)))
        // A rest that began otherwise has its first position in it.
        assertEquals(listOf("8:04:00" to "8:09:00"), five(Span(action - 2 * MIN, action + 7 * MIN), acted = false))
        // "If the screen break ends up completely covered by this continuous n stretch, the break is canceled."
        assertEquals(emptyList(), five(Span(action, action + 10 * MIN)))
        // Cut by an edit of the user, it is there on both sides of it; not whole, it is asked for again where it ends.
        assertEquals(
            listOf("8:04:00.001" to "8:06:00", "8:07:00" to "8:09:00.001", "8:09:00.001" to "8:14:00.001"),
            five(Span(action, action + 7 * MIN), refused = Span(action + 6 * MIN, action + 7 * MIN)),
        )
    }

    /** Working on through a due 5min break: it starts again after each action, and is taken once left alone. */
    @Test
    fun a_break_is_pushed_on_while_the_user_acts() {
        var line = Line(8 * HOUR, 9 * HOUR, sleeps = sleeps, beforeBeds = beds, breaks = listOf(EyesRulesOracle.Break(Kind.B20, Span(7 * HOUR + 50 * MIN, 7 * HOUR + 50 * MIN + 20_000))))
        fun five() = EyeBreaks.ahead(read(line, emptyList()), line.now, line.now + MIN).filter { it.label == DynamicPeriods.LABEL_5MIN }
        assertEquals("8:00:00", clock(five().single().startMillis))
        for (m in 1..20) {
            val at = 8 * HOUR + m * MIN
            line = line.copy(now = at, actions = line.actions + at, breaks = line.breaks + EyesRulesOracle.Break(Kind.B5, Span(if (m == 1) at - MIN else at - MIN + 1, at)))
            assertEquals(listOf(at + 1), five().map { it.startMillis })
        }
        line = line.copy(now = 8 * HOUR + 26 * MIN, breaks = line.breaks + EyesRulesOracle.Break(Kind.B5, Span(8 * HOUR + 20 * MIN + 1, 8 * HOUR + 25 * MIN + 1)))
        assertEquals(emptyList(), five())
    }
}
