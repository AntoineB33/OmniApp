package org.example.project.spec

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.ruleline.Claim
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.IntervalSet
import org.example.project.scheduler.ruleline.Places
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.RAnd
import org.example.project.scheduler.ruleline.ROr
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.Rhs
import org.example.project.scheduler.ruleline.TimedItem
import org.example.project.scheduler.ruleline.TimedRule
import org.example.project.scheduler.ruleline.atOnePosition
import org.example.project.scheduler.ruleline.evaluateTimed
import org.example.project.scheduler.ruleline.lineOf
import org.example.project.scheduler.ruleline.parseFormal
import org.example.project.scheduler.ruleline.toDoubleValue
import org.example.project.spec.EyesRulesOracle.AtChip
import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Mode
import org.example.project.spec.EyesRulesOracle.Span

/**
 * **`docs/scheduler/default_scheduler_rules.md` says what the user's English says** (`default_scheduler_rules_english.md`): run
 * by the rule engine as it is written, it places the breaks [EyesRulesOracle], which reads the English, places, and its modes ask
 * of the chip what the English ones do.
 */
class FormalDefaultRulesTest {
    private val text by lazy {
        val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "docs/scheduler").isDirectory }
        File(System.getProperty("omniapp.rulesDocument") ?: "$repo/docs/scheduler/default_scheduler_rules.md").readText()
    }

    /**
     * The document, "exhausting the eyes" told by its absence ("resting"): the engine places what a rule asks for, and takes
     * away nothing that is there, which a whole day of "exhausting the eyes" would be.
     */
    private val rules by lazy {
        val no = "no \"exhausting the eyes\""
        check(no in text)
        parseFormal(text.replace(no, "\"resting\"").replace("\"exhausting the eyes\"", "no \"resting\""))
    }

    private val hundred = Rational.of(100)
    private fun at(h: Int, m: Int = 0, s: Int = 0) = ((h * 60L + m) * 60 + s) * 1000
    private val min = 60_000L
    private fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) }
    private fun pos(x: Long) = Pos(Rational.of(x) / 1000L)
    private fun set(spans: List<Span>) = spans.fold(IntervalSet.EMPTY) { on, s -> on or IntervalSet.of(Interval.of(pos(s.start), pos(s.end), true, false)) }

    /** What is on the line for [l] ("user action" and the breaks where they are, "resting" where nothing uses the eyes), and the user's edits. */
    private fun line(l: Line): Pair<List<TimedItem>, List<Claim>> {
        // An action is a point, and a mode the chip is in is there up to the chip, held.
        val points = l.actions.fold(IntervalSet.EMPTY) { on, a -> on or IntervalSet.of(Interval.point(pos(a))) }
        fun modes(of: List<AtChip>) = of.fold(IntervalSet.EMPTY) { on, m ->
            on or if (m.span.end > l.now) IntervalSet.of(Interval.of(pos(m.span.start), pos(l.now), true, true)) else set(listOf(m.span))
        }
        val eyes = points or modes(l.modes.filter { it.eyes == true })
        val behind = IntervalSet.upTo(pos(l.now))
        val on = Kind.entries.associate { k -> k.label to (set((l.breaks + l.begun).filter { it.kind == k }.map { it.span }) or (set(l.placed.filter { it.kind == k }.map { it.span }) - points)) } +
            mapOf(
                "sleep" to set(l.sleeps), "1h before bed" to set(l.beforeBeds) - eyes, "user action" to points,
                // (the rules place nothing behind the chip: what the nights brought there is on the line)
                "looking 20 feet away" to (((set(l.sleeps) and behind) or set(l.looking) or modes(l.modes.filter { it.looking })) - eyes),
                "resting" to ((set(l.resting) or modes(l.modes.filter { it.eyes == false })) - eyes),
            )
        val items = on.flatMap { (kind, where) -> where.intervals.map { TimedItem(kind, it.lo, if (it.hi.isFinite) it.hi + Pos.EPS else it.hi, hundred) } }
        val claims = l.refused.map { (k, s) -> Claim(k, set(listOf(s))) } +
            l.modes.flatMap { m -> m.refuses.map { Claim(it.label, modes(listOf(m))) } } +
            l.placed.map { Claim(it.kind.label, set(listOf(it.span)) - points, hundred) }
        return items to claims
    }

    /** The breaks the document places right of the chip, those that begin before [Line.until]. */
    private fun formal(l: Line): List<Break> {
        val (items, claims) = line(l)
        // (the engine places right of its chip alone, and a break can begin where the chip is: it is read from just before)
        val out = evaluateTimed(rules, lineOf(items), claims, pos(l.now) - Rational.of(1, 2000), pos(l.until))
        if (System.getProperty("omniapp.specSeed") != null) {
            rules.rules.forEach { println("${it.label} ${it.text}") }
            items.forEach { println("   there ${it.kind} [${it.lo}, ${it.hi})") }
            claims.forEach { println("   stated ${it.kind} ${it.value} ${it.region}") }
            out.decisions.forEach { println("   decided ${it.label} [${it.l}, ${it.r}) due ${it.due}") }
            out.placed.forEach { println("   placed ${it.label} ${it.kind} ${it.where}") }
        }
        return beside(l, Kind.entries.associateWith { k -> out.line[k.label].orEmpty().values.fold(IntervalSet.EMPTY) { a, b -> a or b } })
    }

    /** What [on] holds right of the chip beside the breaks that were there, those that begin before [Line.until]. */
    private fun beside(l: Line, on: Map<Kind, IntervalSet>): List<Break> = on.flatMap { (k, where) ->
        val there = set((l.breaks + l.begun + l.placed).filter { it.kind == k }.map { it.span })
        (where - there).intervals.map { Break(k, Span((it.lo.x.toDoubleValue() * 1000).toLong(), (it.hi.x.toDoubleValue() * 1000).toLong())) }
    }.filter { it.span.length > 1000 && it.span.start >= l.now - 1 && it.span.start < l.until }.sortedBy { it.span.start }

    private fun show(b: List<Break>) = b.map { "${it.kind.label} ${clock(it.span.start)}-${clock(it.span.end)}" }

    /** What differs, or null: the last twenty minutes, where a break can roll back to from past the window, are not read. */
    private fun differs(l: Line): String? {
        val mine = formal(l)
        val judged = EyesRulesOracle.plan(l.copy(until = l.until + 20 * min))
        val judge = beside(l, Kind.entries.associateWith { k -> set(judged.filter { it.kind == k }.map { it.span }) })
        fun near(a: Break, b: Break) = a.kind == b.kind && kotlin.math.abs(a.span.start - b.span.start) <= 1000 && kotlin.math.abs(a.span.end - b.span.end) <= 1000
        fun List<Break>.beside(o: List<Break>) = filter { b -> b.span.start < l.until - 20 * min && o.none { near(b, it) } }
        val alone = mine.beside(judge)
        val missing = judge.beside(mine)
        return if (alone.isEmpty() && missing.isEmpty()) null else "the document alone: ${show(alone)}, the judge alone: ${show(missing)}"
    }

    private val night = Span(at(-2), at(7))
    private val nextNight = Span(at(22), at(31))
    private fun day(now: Long, until: Long) = Line(now, until, sleeps = listOf(night, nextNight), beforeBeds = listOf(Span(at(-3), at(-2)), Span(at(21), at(22))))

    @Test
    fun the_document_places_the_breaks_of_the_english_rules() {
        val lived = EyesRulesOracle.live(day(at(7), at(9)), at(8, 2), listOf(at(8, 2)))
        val cases = linkedMapOf(
            "a day of work" to day(at(7), at(12, 30)),
            "a first start" to Line(at(10), at(12, 30), resting = listOf(Span(at(-100), at(10)))),
            "the eyes used since ever" to Line(at(10), at(11, 30)),
            "a rest of 40 minutes" to day(at(11, 50), at(13, 30)).copy(
                breaks = listOf(Break(Kind.B15, Span(at(11, 20), at(11, 35))), Break(Kind.B20, Span(at(11, 44, 40), at(11, 45)))), resting = listOf(Span(at(12), at(12, 40))),
            ),
            "a rest that covers the break" to day(at(7, 30), at(9, 50)).copy(resting = listOf(Span(at(7, 55), at(8, 4))), refused = listOf("15min break" to Span(at(7), at(12)))),
            "a rest that covers it from where it is due" to day(at(7, 30), at(9, 50)).copy(resting = listOf(Span(at(8), at(8, 6))), refused = listOf("15min break" to Span(at(7), at(12)))),
            "a short rest" to day(at(7, 30), at(9)).copy(resting = listOf(Span(at(7, 57), at(8, 1)))),
            "a rest begun behind the chip" to day(at(7, 58), at(8, 30)).copy(resting = listOf(Span(at(7, 55), at(8, 1))), breaks = listOf(Break(Kind.B20, Span(at(7, 40), at(7, 40, 20))))),
            "a break the user cut" to day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(8, 3), at(8, 20)))),
            "a break the user kept out of a rest" to day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(7, 50), at(8, 20))), resting = listOf(Span(at(7, 55), at(8, 26)))),
            "a 15min break placed in a 5min one" to day(at(7, 50), at(9, 50)).copy(placed = listOf(Break(Kind.B15, Span(at(8, 2), at(8, 17))))),
            "an action in a break" to lived.copy(until = at(9)),
            "an action in a break, a rest after it" to lived.copy(until = at(9), resting = listOf(Span(at(8, 2), at(8, 12)))),
            "after a lock" to day(at(9, 9), at(11)).copy(modes = listOf(EyesRulesOracle.locked(Span(at(8, 50), at(9, 9))))),
            "locked" to day(at(9, 9), at(11)).copy(modes = listOf(EyesRulesOracle.locked(Span(at(9), at(9, 9) + 1)))),
        )
        val wrong = cases.mapNotNull { (name, l) -> runCatching { differs(l) }.getOrElse { it.toString() }?.let { "$name: $it" } }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    /** *"If `s`=`p` and `p` is excluded from the continuous `n` stretch, then `s` is excluded."* The other tests don't see one point. */
    @Test
    fun a_break_moved_back_to_where_a_rest_begins_begins_as_that_rest_does() {
        for ((title, length, due) in listOf(Triple("5min break", 5, at(8)), Triple("15min break", 15, at(9)))) for (open in listOf(false, true)) {
            val (items, claims) = line(day(at(7), due + 60 * min).let { if (length == 15) it.copy(refused = listOf("5min break" to Span(at(7), at(12)))) else it })
            val from = pos(due - 4 * min)
            val rest = TimedItem("resting", if (open) from + Pos.EPS else from, pos(due + min / 2), hundred)
            val out = evaluateTimed(rules, lineOf(items + rest), claims, pos(at(7)) - Rational.of(1, 2000), pos(due + 60 * min))
            val put = out.line[title].orEmpty().values.fold(IntervalSet.EMPTY) { a, b -> a or b }
            val told = "$title moved back to a rest ${if (open) "that leaves out its first point" else "with its first point"}: $put"
            assertEquals(!open, put.contains(from), told)
            assertTrue(put.contains(from + Pos.EPS) && put.contains(pos(due + (length - 4) * min)) && !put.contains(pos(due + (length - 4) * min) + Pos.EPS), told)
        }
    }

    /** A line as it was lived up to its chip: actions, locks, the modes the user switched, what they placed and forbade. */
    private fun lived(r: Random): Line {
        fun spans(n: Int, from: Long, to: Long, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong((to - from) / 1000) * 1000; Span(a, a + (1 + r.nextInt(most)) * min) }
        fun kind() = Kind.entries[r.nextInt(3)]
        val now = at(8) + r.nextLong(5 * 3600L) * 1000
        val modes = ArrayList<AtChip>()
        var from = at(7, 30) + r.nextLong(3600) * 1000
        while (from < now && r.nextInt(4) > 0) {
            val to = minOf(from + (10 + r.nextInt(2400)) * 1000L, now + 1)
            // (the default half of the time: locked, and nothing else)
            val on = if (r.nextBoolean()) listOf(Mode.RESTING_WHEN_LOCKED) else Mode.entries.shuffled(r).take(r.nextInt(4))
            modes += EyesRulesOracle.atChip(on, unlocked = r.nextInt(4) == 0, Span(from, to))
            from = to + (60 + r.nextInt(5400)) * 1000L
        }
        val start = day(at(7), at(8)).copy(
            resting = EyesRulesOracle.merge(spans(3, at(7), now + at(2), 40)),
            looking = if (r.nextInt(4) == 0) EyesRulesOracle.merge(spans(2, at(7), now + at(2), 20)) else emptyList(),
            refused = if (r.nextInt(3) == 0) spans(2, at(8), now + at(2), 40).map { kind().label to it } else emptyList(),
            // (where a mode uses the eyes there is none: the engine takes nothing off the line, and "resting" would come with it)
            placed = (if (r.nextInt(3) == 0) spans(2, at(8), now + at(2), 20).map { Break(kind(), it) } else emptyList())
                .filter { b -> modes.none { it.eyes == true && it.span.start < b.span.end && b.span.start < it.span.end } },
        )
        val acts = if (r.nextBoolean()) List(1 + r.nextInt(5)) { at(7, 30) + r.nextLong((now - at(7, 30)) / 1000) * 1000 }.filter { a -> modes.none { it.span.start <= a && a < it.span.end } } else emptyList()
        return EyesRulesOracle.live(start, now, acts.distinct(), modes).copy(until = now + at(2, 30))
    }

    @Test
    fun the_document_places_them_after_any_past() {
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: 1..(System.getProperty("omniapp.specSeeds")?.toInt()?.div(10) ?: 40)
        val wrong = ArrayList<String>()
        for (seed in seeds) {
            val l = lived(Random(seed))
            val not = runCatching { differs(l) }.getOrElse { it.toString() } ?: continue
            wrong += "seed $seed: $not\n   ${EyeBreaksTest.told(l)}"
        }
        println("${seeds.count()} pasts, ${wrong.size} differ")
        wrong.take(8).forEach(::println)
        assertTrue(wrong.isEmpty(), "${wrong.size} of ${seeds.count()} pasts: ${wrong.firstOrNull()}")
    }

    /**
     * **The modes at the chip**, by what can be at one position: what its devices are, then what each mode that is on asks, the one switched
     * on last first, and what "no device is unlocked" says of the eyes. What cannot be there with what those before ask is not.
     */
    @Test
    fun the_modes_ask_of_the_chip_what_the_english_ones_do() {
        val set = parseFormal(text, tasks = listOf("a task"))
        val names = mapOf(
            Mode.NO_BREAK to "no break", Mode.NOT_RESTING_WHEN_UNLOCKED to "not resting when unlocked", Mode.LOOKING_WHEN_LOCKED to "looking 20 feet away when locked",
            Mode.RESTING_WHEN_LOCKED to "resting when locked", Mode.INACTIVITY to "inactivity",
        )
        val eyes = "exhausting the eyes"
        val looking = "looking 20 feet away"
        val elements = listOf(eyes, looking, "no break", "inactivity", "a task")
        val devices = mapOf(
            listOf("no computer is unlocked", "no phone is unlocked", "no device is unlocked") to emptyList(),
            listOf("a computer is unlocked", "no phone is unlocked") to listOf("computer"),
            listOf("no computer is unlocked", "a phone is unlocked") to listOf("phone"),
            listOf("a computer is unlocked", "a phone is unlocked") to listOf("computer", "phone"),
        )
        assertEquals(names.values.toSet() + devices.keys.flatten(), set.modeRules.map { it.mode }.toSet())

        fun Rhs.holds(on: Set<String>): Boolean = when (this) {
            is Places -> items.all { (it.kind in on) == (it.value.sign > 0) }
            is RAnd -> parts.all { it.holds(on) }
            is ROr -> parts.any { it.holds(on) }
            else -> error("$this is not read at one position")
        }
        fun TimedRule.met(on: Set<String>) = !base.holds { if (it in on) hundred else Rational.ZERO } || rhs.holds(on)
        // (one break at a time: whether one can be in another at the chip is not looked at)
        val all = (0 until (1 shl elements.size)).map { n -> elements.filterIndexed { k, _ -> n shr k and 1 == 1 }.toSet() }
            .flatMap { on -> listOf(on) + Kind.entries.map { on + it.label } }
            .filter { on -> set.rules.filter(::atOnePosition).all { it.met(on) } }

        /** What this right side asks, one thing at a time. */
        fun Rhs.asked(): List<Rhs> = when (this) {
            is RAnd -> parts.flatMap { it.asked() }
            is Places -> items.map { copy(items = listOf(it)) }
            else -> listOf(this)
        }

        fun orders(of: List<Mode>): List<List<Mode>> = listOf(emptyList<Mode>()) + of.flatMap { m -> orders(of - m).map { it + m } }
        for ((said, device) in devices) for (on in orders(Mode.entries).distinct()) {
            var left = all.map { it + device }
            for (mode in on.asReversed().map(names::getValue) + said) for (rule in set.modeRules.filter { it.mode == mode }) for (asked in rule.rhs.asked()) {
                left = left.filter { asked.holds(it) }.ifEmpty { left }
            }
            val still = left.filter { at -> Kind.entries.none { it.label in at } }
            // (nothing but a task, "no break" or a mode uses the eyes)
            val used = if (still.all { eyes in it }) true else if (still.none { eyes in it } || still.none { "a task" in it }) false else null
            val read = AtChip(Span(0, 1), used, still.all { looking in it }, Kind.entries.filter { k -> left.none { k.label in it } }.toSet())
            assertEquals(EyesRulesOracle.atChip(on, device.isNotEmpty(), Span(0, 1)), read, "$on, $said")
        }
    }
}
