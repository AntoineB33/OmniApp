package org.example.project.spec

/**
 * **An independent reading of `docs/scheduler/default constraints and optimization goals.md`** (the user's, 2026-12-27): a judge of a
 * line, with no code of the app's scheduler in it. The text gives no procedure any more but goals, so what is drawn is held against
 * them ([check]), hour by hour; [least] searches the best there is, on a line of whole minutes.
 *
 * It judges what is ahead of the chip; what is behind only says which hours are open. A position is a millisecond, a stretch `[start, end)`.
 *
 * Readings, so the user can overrule them:
 *  - **`i` is an hour after an intensive `s`, two after a less intensive one** ("an hour" below is either).
 *  - **`i` is closed**: a break that begins right at `s + 1h`, or ended right at `s`, overlaps it.
 *  - **A stretch** is one of 5 minutes on end, of the breaks, the user's own included, and "sleep" together. "relaxing without screen" is none.
 *  - **A place that is refused** (a mode at the chip, a "user action", what the user put or forbade there) is none a break could have.
 *  - **A break is not made longer** to reach an hour it does not touch: another one has to have its place beside it.
 *  - **An hour that cannot be had any more** wants the break at the first place there is (*"the necessary distance to extend i must be as low
 *    as possible"*).
 *  - **Other goals of that form** ([Goal], *"Any change of those set of rules and goals"*) are judged the same; of the ways one leaves, the one that
 *    takes the least of the time is the one to have.
 *  - **A break no hour needs is a fault** (*"Minimize periods with no task"*).
 */
internal object EyesRulesOracle {
    const val TOLERANCE = 1_000L
    const val MIN = 60_000L
    const val HOUR = 60 * MIN

    /** "eye rest and moving". */
    enum class Kind(val label: String, val length: Long) { B5("eye rest and moving", 5 * MIN) }

    data class Span(val start: Long, val end: Long) {
        val length get() = end - start
    }

    data class Break(val kind: Kind, val span: Span)

    /** What the modes put where the chip is, over [span]: a screen task ([less]: a less intensive one), which refuses the break. */
    data class AtChip(val span: Span, val eyes: Boolean = false, val less: Boolean = false)

    enum class Mode { INTENSIVE_WHEN_SCREEN_ON, READING_A_BOOK, LESS_INTENSIVE_WHEN_SCREEN_ON, LESS_INTENSIVE, INACTIVITY }

    /** What the modes [on], in the order they were switched on, ask of the chip: of two that cannot both be, the last one's. */
    fun atChip(on: List<Mode>, screenOn: Boolean, span: Span): AtChip {
        for (mode in on.asReversed()) when (mode) {
            Mode.INTENSIVE_WHEN_SCREEN_ON -> if (screenOn) return AtChip(span, eyes = true)
            Mode.READING_A_BOOK -> return AtChip(span, eyes = true)
            Mode.LESS_INTENSIVE_WHEN_SCREEN_ON -> if (screenOn) return AtChip(span, eyes = true, less = true)
            Mode.LESS_INTENSIVE -> return AtChip(span, eyes = true, less = true)
            Mode.INACTIVITY -> Unit
        }
        return AtChip(span)
    }

    /** In every `[s, s + within]`, one of [ways]: so many stretches of so long. */
    data class Goal(val less: Boolean, val within: Long, val ways: List<Pair<Int, Long>>) {
        /** One stretch as long as the way takes evenly spread, the work between its rests included, is all of them. */
        fun has(way: Pair<Int, Long>, t: List<Span>): Boolean =
            t.count { it.length >= way.second - 2 } >= way.first || t.any { it.length >= (way.first - 1) * ((within + way.second) / way.first) + way.second - 2 }

        /** The way that takes the least of the time, [have] being there already. */
        fun cheapest(have: List<Span>): Pair<Int, Long> =
            ways.minByOrNull { (n, l) -> (n - have.count { it.length >= l - 2 }) * l.toDouble() / (within + l) }!!
    }

    val DEFAULT = listOf(Goal(false, HOUR, listOf(1 to 5 * MIN)), Goal(true, 2 * HOUR, listOf(1 to 15 * MIN, 2 to 5 * MIN)))

    data class Line(
        val now: Long,
        val until: Long,
        /** Behind the chip and ahead of it, to where they were put. */
        val breaks: List<Break> = emptyList(),
        val sleeps: List<Span> = emptyList(),
        val beforeBeds: List<Span> = emptyList(),
        val actions: List<Long> = emptyList(),
        /** Where there is no screen task of either kind, these breaks left aside. */
        val resting: List<Span> = emptyList(),
        /** Where a screen task is a less intensive one. */
        val less: List<Span> = emptyList(),
        /** What the user's edits and rules refuse: the label of a break, or [BED], and where. */
        val refused: List<Pair<String, Span>> = emptyList(),
        /** Where a break cannot begin, for what the user's rules would then ask because of it. */
        val notFrom: List<Pair<Kind, Span>> = emptyList(),
        val apart: List<Apart> = emptyList(),
        /** What a break keeps out of where it asks for a task, once it is there. */
        val keeps: List<Apart> = emptyList(),
        /** The nights as the first startup and the user's edits left them. Null: not judged. */
        val nights: List<Span>? = null,
        /** The runs of the tasks that need a screen. */
        val eyeTasks: List<Pair<String, Span>> = emptyList(),
        /** The breaks the user placed: given, not judged. */
        val placed: List<Break> = emptyList(),
        /** What the modes put behind the chip, and at it (a stretch ending at `now + 1`). */
        val modes: List<AtChip> = emptyList(),
        val goals: List<Goal> = DEFAULT,
    )

    const val BED = "relaxing without screen"

    /** A [kind] asks for a task over `[its start + from, its start + to)`, and that task cannot be in a break [of] these. */
    data class Apart(val kind: Kind, val of: Set<Kind>, val from: Long, val to: Long)

    data class Violation(val rule: String, val at: Long, val kind: Kind? = null)

    fun merge(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.filter { it.length > 0 }.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && s.start <= last.end) out[out.size - 1] = Span(last.start, maxOf(last.end, s.end)) else out += s
        }
        return out
    }

    /** [spans] without what [holes] cover. */
    fun minus(spans: List<Span>, holes: List<Span>): List<Span> {
        val cut = merge(holes)
        val out = ArrayList<Span>()
        var k = 0
        for (s in merge(spans)) {
            while (k < cut.size && cut[k].end <= s.start) k++
            var from = s.start
            var j = k
            while (j < cut.size && cut[j].start < s.end) {
                if (cut[j].start > from) out += Span(from, cut[j].start)
                from = maxOf(from, cut[j].end)
                j++
            }
            if (from < s.end) out += Span(from, s.end)
        }
        return out
    }

    /** The hours of a line whose breaks are [breaks]. */
    private class Hours(val line: Line, breaks: List<Break>) {
        private val points = line.actions.map { Span(it, it + 1) }
        private val withEyes = points + line.modes.filter { it.eyes }.map { it.span }
        private val shortest = line.goals.flatMap { g -> g.ways.map { it.second } }.minOrNull() ?: (5 * MIN)
        val stretches = merge(minus(line.placed.map { it.span }, withEyes) + breaks.map { it.span } + line.sleeps).filter { it.length >= shortest - 2 }

        /** Where there is a screen task, and of it the less intensive. */
        private val eyes = minus(
            listOf(Span(line.now - maxOf(3 * HOUR, HOUR + (line.goals.maxOfOrNull { it.within } ?: 0L)), line.until)),
            minus(line.resting + line.placed.map { it.span }, withEyes) + breaks.map { it.span } + line.sleeps,
        )
        private val less = merge(minus(line.less, points + line.modes.filter { it.eyes && !it.less }.map { it.span }) + line.modes.filter { it.less }.map { it.span })
        private val refused = merge(
            points + line.refused.filter { it.first == Kind.B5.label }.map { it.second } + line.modes.filter { it.eyes }.map { it.span } +
                line.keeps.flatMap { k -> breaks.map { Span(it.span.start + k.from, it.span.start + k.to) } },
        )
        private val notFrom = merge(line.notFrom.map { it.second } + line.apart.flatMap { a -> (breaks + line.placed).map { Span(it.span.start - a.to + 1, it.span.end - a.from) } })

        /** The first place from [x] on where a whole break of [length] can be, beside those there are. */
        fun room(x: Long, length: Long): Long {
            var y = maxOf(x, line.now)
            while (true) {
                y = refused.firstOrNull { it.start < y + length && it.end > y }?.end ?: notFrom.firstOrNull { it.start <= y && y < it.end }?.end ?: return y
            }
        }

        /** Every `s` where the answer can change: where a screen task begins, every minute of it, and where the last stretch is out of reach. */
        private val hours: List<Long> = eyes.flatMap { e ->
            generateSequence(e.start) { x -> (x + MIN).takeIf { it < e.end } }.toList() + (e.end - 1) + (stretches.map { it.end + TOLERANCE + 1 } + line.actions).filter { e.start <= it && it < e.end }
        }
            .distinct().sorted()

        fun isLess(s: Long) = less.any { it.start <= s && s < it.end }

        fun touching(s: Long, g: Goal) = stretches.filter { it.start <= s + g.within + TOLERANCE && it.end >= s - TOLERANCE }
        fun kept(s: Long, g: Goal): Boolean = touching(s, g).let { t -> g.ways.any { g.has(it, t) } }

        /** The `s` whose hour lacks what it needs, and by which goal. */
        val broken: List<Pair<Long, Goal>> = hours.flatMap { s -> line.goals.filter { it.less == isLess(s) && s + it.within <= line.until && !kept(s, it) }.map { s to it } }

        /** Of those, the ones that could have it: by a break where there is none, begun at the chip or after it. */
        fun avoidable(): List<Violation> = broken.mapNotNull { (s, g) ->
            val last = s + g.within
            val length = g.cheapest(touching(s, g)).second
            if (last < line.now) {
                // It cannot any more: the break is at the first place there is.
                // (one of the two it wanted is all it had: it is lost, and one more after it would be for nothing)
                if (touching(s, g).isNotEmpty()) return@mapNotNull null
                val first = room(line.now, length)
                val next = stretches.firstOrNull { it.end > line.now }
                val after = stretches.any { it.start > last && it.end <= line.now }
                return@mapNotNull if (after || next != null && next.start <= first + TOLERANCE) null else Violation("a break as soon as it can be", first, Kind.B5)
            }
            // (one the text leaves to be longer or not is none: two apart are asked for)
            var x = room(maxOf(line.now, s - length), length)
            while (x <= last - TOLERANCE) {
                val hit = stretches.firstOrNull { it.start <= x + length && it.end >= x } ?: return@mapNotNull Violation("a break in the hour from there", s, Kind.B5)
                x = room(maxOf(hit.end + 1, x + 1), length)
            }
            null
        }
    }

    /** The minutes a line's hours lack, and what its breaks take from the tasks: what the first goals count. */
    fun broken(line: Line, breaks: List<Break>): List<Long> = Hours(line, breaks).broken.map { it.first }.distinct()

    fun check(line: Line): List<Violation> {
        val out = ArrayList<Violation>()
        val hours = Hours(line, line.breaks)
        out += hours.avoidable()
        val short = hours.broken.toSet()
        for (b in line.breaks.filter { it.span.start > line.now && it.span.end <= line.until - (line.goals.maxOfOrNull { g -> g.within } ?: 0L) && it !in line.placed }) {
            if (line.goals.none { g -> g.ways.any { kotlin.math.abs(b.span.length - it.second) <= 2 } } && (line.sleeps + line.placed.map { it.span }).none { it.start == b.span.end }) out += Violation("a break as long as a goal asks for", b.span.start, b.kind)
            val without = Hours(line, line.breaks - b)
            // (what the break itself is in place of is work too, without it)
            if (without.broken.none { it !in short } && without.broken.none { (s, g) -> s + g.within < line.now }) out += Violation("a break no hour needs", b.span.start, b.kind)
        }

        // `"sleep" → "relaxing without screen" [-1h, 0] at l where it is possible`
        val bed = merge(line.beforeBeds)
        val before = merge(merge(line.sleeps).map { Span(it.start - HOUR, it.start) })
        fun covered(by: List<Span>, s: Span) = by.sumOf { maxOf(0L, minOf(it.end, s.end) - maxOf(it.start, s.start)) }
        val noHour = merge(line.refused.filter { it.first == BED }.map { it.second })
        for (h in before) {
            val want = Span(maxOf(h.start, line.now), minOf(h.end, line.until))
            if (want.length > 0 && covered(bed, want) < want.length - covered(noHour, want) - TOLERANCE) out += Violation("relaxing before sleep", want.start)
        }
        for (b in bed) {
            val s = Span(maxOf(b.start, line.now), b.end)
            // (an hour whose sleep is beyond the window is not judged)
            if (s.length > 0 && s.end < line.until && covered(before, s) < s.length - TOLERANCE) out += Violation("relaxing placed by no rule", s.start)
        }

        // `"sleep" where time is in [22:50, 6:50]`, moved by the user's edits: the nights are exactly those given.
        line.nights?.let { given ->
            val sleeps = merge(line.sleeps)
            for (n in merge(given)) {
                val s = Span(maxOf(n.start, line.now), minOf(n.end, line.until))
                if (s.length > 0 && covered(sleeps, s) < s.length - TOLERANCE) out += Violation("sleep removed (kept)", s.start)
            }
            for (n in sleeps) {
                val s = Span(maxOf(n.start, line.now), minOf(n.end, line.until))
                if (s.length > 0 && covered(merge(given), s) < s.length - TOLERANCE) out += Violation("sleep placed by no rule", s.start)
            }
        }

        // `"eye rest and moving" → no ("high eye-strain" or …)`, `"sleep" → no task`
        val away = merge(line.sleeps + line.beforeBeds + (line.breaks + line.placed).map { it.span })
        for ((_, s) in line.eyeTasks) for (r in away) {
            val a = maxOf(s.start, r.start, line.now + 1)
            if (minOf(s.end, r.end, line.until) - a > TOLERANCE) out += Violation("a screen task where there is none", a)
        }
        return out.sortedBy { it.at }
    }

    /**
     * On a line of whole minutes from 0 (the eyes just rested) to [until], work all along but in [resting]: the fewest `s` without their
     * break, then the fewest minutes the breaks take from the tasks, over every way to put them. The state is where the last one ended.
     */
    fun least(until: Int, resting: Set<Int>, refused: Set<Int>): Pair<Int, Int> {
        // best[e]: the breaks up to one that ends at e
        val best = HashMap<Int, Pair<Int, Int>>().apply { put(0, 0 to 0) }
        fun order(a: Pair<Int, Int>, b: Pair<Int, Int>) = compareValuesBy(a, b, { it.first }, { it.second })
        /** The `s` in `[from, to)`, no break before [next], whose hour ends before it. */
        fun lacking(from: Int, to: Int, next: Int) = (from until to).count { it !in resting && it + 60 < next }
        var out: Pair<Int, Int>? = null
        for (e in 0..until + 5) {
            val b = best[e] ?: continue
            val end = (b.first + lacking(e, until - 60, until + 1000).let { n -> if (e >= until - 60) 0 else n }) to b.second
            if (out == null || order(end, out) < 0) out = end
            for (s in e + 1..until) {
                if ((s until s + 5).any { it in refused }) continue
                val c = (b.first + lacking(e, minOf(s, until - 60), s)) to (b.second + (s until s + 5).count { it !in resting })
                val old = best[s + 5]
                if (old == null || order(c, old) < 0) best[s + 5] = c
            }
        }
        return out!!
    }
}
