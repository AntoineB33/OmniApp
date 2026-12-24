package org.example.project.spec

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.scheduler.ruleline.Claim
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.IntervalSet
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.TimedItem
import org.example.project.scheduler.ruleline.evaluateTimed
import org.example.project.scheduler.ruleline.lineOf
import org.example.project.scheduler.ruleline.parseFormal
import org.example.project.scheduler.ruleline.toDoubleValue
import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Line
import org.example.project.spec.EyesRulesOracle.Span

/**
 * **`docs/scheduler/default_scheduler_rules.md` says what the user's English says** (`default_scheduler_rules_english.md`): run
 * by the rule engine as it is written, it places the breaks [EyesRulesOracle], which reads the English, places.
 */
class FormalDefaultRulesTest {
    private val text by lazy {
        val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "docs/scheduler").isDirectory }
        File(repo, "docs/scheduler/default_scheduler_rules.md").readText()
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

    private fun at(h: Int, m: Int = 0, s: Int = 0) = ((h * 60L + m) * 60 + s) * 1000
    private val min = 60_000L
    private fun clock(x: Long) = x.floorDiv(1000).let { "%d:%02d:%02d".format(it / 3600, it / 60 % 60, it % 60) }
    private fun pos(x: Long) = Pos(Rational.of(x) / 1000L)
    private fun set(s: Span) = IntervalSet.of(Interval.of(pos(s.start), pos(s.end), true, false))

    /** The breaks the document places right of the chip, those that begin before [Line.until]. */
    private fun formal(l: Line): List<Break> {
        val hundred = Rational.of(100)
        val points = l.actions.sorted()
        // An action cuts the rest it is in.
        fun cut(s: Span): List<Span> = points.filter { it >= s.start && it < s.end }.fold(listOf(s)) { on, p -> on.dropLast(1) + on.last().let { listOf(Span(it.start, p), Span(p + 1, it.end)) } }.filter { it.length > 0 }
        fun items(kind: String, s: Span) = cut(s).map { TimedItem(kind, pos(it.start), pos(it.end), hundred) }
        val line = l.sleeps.flatMap { items("sleep", it) } + l.beforeBeds.flatMap { items("1h before bed", it) } +
            (l.breaks + l.placed).flatMap { items(it.kind.label, it.span) } + l.resting.flatMap { items("resting", it) } +
            l.locks.flatMap { items("rest mode", it) + items("resting", it) } + points.map { TimedItem("user action", pos(it), pos(it + 1), hundred) }
        val claims = l.refused.map { (k, s) -> Claim(k, set(s), null) }
        val out = evaluateTimed(rules, lineOf(line), claims, pos(l.now), pos(l.until))
        if (System.getProperty("omniapp.specSeed") != null) {
            rules.rules.forEach { println("${it.label} ${it.text}") }
            line.forEach { println("   there ${it.kind} [${it.lo}, ${it.hi})") }
            out.decisions.forEach { println("   decided ${it.label} [${it.l}, ${it.r}) due ${it.due}") }
            out.placed.forEach { println("   placed ${it.label} ${it.kind} ${it.where}") }
        }
        return beside(l, Kind.entries.associateWith { k -> out.line[k.label].orEmpty().values.fold(IntervalSet.EMPTY) { a, b -> a or b } })
    }

    /** What [on] holds right of the chip beside the breaks of the user's, those that begin before [Line.until]. */
    private fun beside(l: Line, on: Map<Kind, IntervalSet>): List<Break> = on.flatMap { (k, where) ->
        val there = (l.breaks + l.placed).filter { it.kind == k }.fold(IntervalSet.EMPTY) { a, b -> a or set(b.span) }
        (where - there).intervals.map { Break(k, Span((it.lo.x.toDoubleValue() * 1000).toLong(), (it.hi.x.toDoubleValue() * 1000).toLong())) }
    }.filter { it.span.length > 1000 && it.span.start >= l.now && it.span.start < l.until }.sortedBy { it.span.start }

    private fun show(b: List<Break>) = b.map { "${it.kind.label} ${clock(it.span.start)}-${clock(it.span.end)}" }

    /** What differs, or null: the last twenty minutes, where a break can roll back to from past the window, are not read. */
    private fun differs(l: Line): String? {
        val mine = formal(l)
        val judged = EyesRulesOracle.plan(l.copy(until = l.until + 20 * min))
        val judge = beside(l, Kind.entries.associateWith { k -> judged.filter { it.kind == k }.fold(IntervalSet.EMPTY) { a, b -> a or set(b.span) } })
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
        val cases = linkedMapOf(
            "a day of work" to day(at(7), at(12, 30)),
            "a rest of 40 minutes" to day(at(11, 50), at(13, 30)).copy(
                breaks = listOf(Break(Kind.B15, Span(at(11, 20), at(11, 35))), Break(Kind.B20, Span(at(11, 44, 40), at(11, 45)))), resting = listOf(Span(at(12), at(12, 40))),
            ),
            "a short rest" to day(at(7, 30), at(9)).copy(resting = listOf(Span(at(7, 55), at(8, 4)))),
            "a break the user cut" to day(at(7), at(8, 50)).copy(refused = listOf("5min break" to Span(at(8, 3), at(8, 20)))),
            "a 15min break placed in a 5min one" to day(at(7, 50), at(9, 50)).copy(placed = listOf(Break(Kind.B15, Span(at(8, 2), at(8, 17))))),
            "after a lock" to day(at(9, 9), at(11)).copy(locks = listOf(Span(at(8, 50), at(9, 9)))),
        )
        val wrong = cases.mapNotNull { (name, l) -> differs(l)?.let { "$name: $it" } }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test
    fun the_document_places_them_after_any_past() {
        val seeds = System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it } ?: 1..(System.getProperty("omniapp.specSeeds")?.toInt()?.div(10) ?: 40)
        val wrong = ArrayList<String>()
        for (seed in seeds) {
            val r = Random(seed)
            fun spans(n: Int, from: Long, to: Long, most: Int) = List(r.nextInt(n + 1)) { val a = from + r.nextLong(to - from); Span(a, a + (1 + r.nextInt(most)) * min) }
            val now = at(8) + r.nextLong(at(5))
            fun kind() = Kind.entries[r.nextInt(3)]
            val start = day(at(7), at(8)).copy(
                resting = EyesRulesOracle.merge(spans(3, at(7), now + at(2), 40)),
                refused = if (r.nextInt(3) == 0) spans(2, at(8), now + at(2), 40).map { kind().label to it } else emptyList(),
                // (whole ones: the engine's rules only add, so a shorter one that a break of theirs reaches goes on from its own start)
                placed = if (r.nextInt(3) == 0) spans(2, at(8), now + at(2), 20).map { s -> kind().let { Break(it, Span(s.start, maxOf(s.end, s.start + it.length))) } }.distinctBy { it.kind } else emptyList(),
            )
            val locked = EyesRulesOracle.merge(if (r.nextInt(2) == 0) spans(2, at(7, 30), now, 40) else emptyList()).filter { it.end < now }
            val acts = if (r.nextInt(2) == 0) List(1 + r.nextInt(4)) { at(7, 30) + r.nextLong(now - at(7, 30)) }.filter { a -> locked.none { it.start <= a && a < it.end } } else emptyList()
            val lived = EyesRulesOracle.live(start, now, acts, locked)
            val l = lived.copy(until = now + at(2, 30))
            // (a 15min break the user cut keeps a due 5min one out while it lasts: only the chip's own way tells it comes after)
            val fifteens = (l.breaks + EyesRulesOracle.plan(l)).filter { it.kind == Kind.B15 }
            if (l.refused.any { (k, s) -> k == Kind.B15.label && fifteens.any { it.span.end == s.start } }) continue
            val not = runCatching { differs(l) }.getOrElse { it.toString() } ?: continue
            wrong += "seed $seed now ${clock(now)}: $not\n   behind ${show(l.breaks.takeLast(6))} acts ${l.actions.takeLast(4).map(::clock)} locks ${l.locks.map { clock(it.start) + "-" + clock(it.end) }}\n" +
                "   rests ${l.resting.map { clock(it.start) + "-" + clock(it.end) }} own ${show(l.placed)} refused ${l.refused.map { (k, s) -> k + " " + clock(s.start) + "-" + clock(s.end) }}"
        }
        println("${seeds.count()} pasts, ${wrong.size} differ")
        wrong.take(8).forEach(::println)
        assertTrue(wrong.isEmpty(), "${wrong.size} of ${seeds.count()} pasts: ${wrong.firstOrNull()}")
    }
}
