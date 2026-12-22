package org.example.project.spec

/**
 * **An independent reading of `docs/scheduler/default_scheduler_rules.md` as rewritten on 2026-12-12** ("exhausting the
 * eyes", "user action"): a judge of a line, never a scheduler, with no code of the app's scheduler in it. It replaces
 * the judge of the former rules (removed 2026-12-12, when the breaks were switched: ADR 0018, stages A–C).
 *
 * It judges what is ahead of the chip; what is behind only gives the anchors (`consequences.md`: an interval in the past
 * always satisfies the constraints). [Line] must reach back past the last night, or the anchors are missing.
 *
 * Readings, so the user can overrule them:
 *  - **Resting** (no "exhausting the eyes") is where "sleep", "1h before bed", a break or [Line.resting] is, less the
 *    points of [Line.actions]: an action cuts the stretch it is in, and a break so cut is no longer a whole one.
 *  - **A rule reads the line without its own placement**: a break is justified by an anchor when the rule, read on the
 *    line without that break (nor those there only through it), asks for a break exactly where it is.
 *  - **A due behind the chip** is met if a whole break of its kind (or 15 min of rest, for the two long ones)
 *    started behind the chip since the due; otherwise the break is wanted right of the chip.
 *  - **"can be chosen"**: a break is not placed over what the user's edits refuse ([Line.refused]).
 *  - **"sleep" and the 20s break are one element to the 20s rule** (2026-12-22): a stretch of the two together anchors and
 *    answers it. The break is wanted at its due, the eyes at rest there or not.
 *  - The goals (least "inactivity" first) are not judged here: only the constraints are.
 */
internal object EyesRulesOracle {
    const val TOLERANCE = 1_000L
    const val S20 = 20_000L
    const val MIN = 60_000L
    const val HOUR = 60 * MIN
    private const val FAR = Long.MIN_VALUE / 4

    enum class Kind(val label: String, val length: Long) { B20("20s break", S20), B5("5min break", 5 * MIN), B15("15min break", 15 * MIN) }

    /** A half-open stretch `[start, end)`. */
    data class Span(val start: Long, val end: Long) {
        val length get() = end - start
    }

    data class Break(val kind: Kind, val span: Span)

    data class Line(
        val now: Long,
        val until: Long,
        val breaks: List<Break> = emptyList(),
        val sleeps: List<Span> = emptyList(),
        val beforeBeds: List<Span> = emptyList(),
        /** The "user action" points, at or behind the chip. */
        val actions: List<Long> = emptyList(),
        /** Where the user took "exhausting the eyes" away otherwise. */
        val resting: List<Span> = emptyList(),
        /** What the user's edits refuse: the label of a break, or "1h before bed", and where. */
        val refused: List<Pair<String, Span>> = emptyList(),
        /** `kept: "sleep"`: the nights as the first startup and the user's edits left them. Null: not judged. */
        val nights: List<Span>? = null,
        /** The runs of the tasks whose tree rules require "exhausting the eyes". */
        val eyeTasks: List<Pair<String, Span>> = emptyList(),
    )

    data class Violation(val rule: String, val at: Long, val kind: Kind? = null)

    fun merge(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.filter { it.length > 0 }.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && s.start <= last.end) out[out.size - 1] = Span(last.start, maxOf(last.end, s.end)) else out += s
        }
        return out
    }

    private fun near(a: Long, b: Long) = kotlin.math.abs(a - b) <= TOLERANCE

    /** The stretches of [spans] with the user's actions taken out of them. */
    private fun Line.cut(spans: List<Span>): List<Span> = merge(spans).flatMap { s ->
        val points = actions.filter { it >= s.start && it < s.end }.distinct().sorted()
        val out = ArrayList<Span>()
        var from = s.start
        for (p in points) { out += Span(from, p); from = p + 1 }
        out += Span(from, s.end)
        out.filter { it.length > 0 }
    }

    private fun Line.restingStretches() = cut(sleeps + beforeBeds + resting + breaks.map { it.span })

    /** (exactly: a 20s break an action cut at 19.5 s is not a continuous stretch of 20 seconds) */
    private fun Line.whole(kind: Kind) = cut(breaks.filter { it.kind == kind }.map { it.span }).filter { it.length >= kind.length }

    /** "can be chosen": the first position from [x], right of the chip, where [kind] overlaps nothing refusing it. */
    private fun Line.chosenFrom(kind: Kind, x: Long): Long {
        var y = maxOf(x, now + 1)
        while (true) y = refused.firstOrNull { (label, s) -> label == kind.label && s.start < y + kind.length && y < s.end }?.second?.end ?: return y
    }

    /** The stretches that answer an anchor of [kind]: what its window must not hold. */
    private fun Line.answers(kind: Kind): List<Span> = when (kind) {
        Kind.B20 -> cut(breaks.filter { it.kind == Kind.B20 }.map { it.span } + sleeps).filter { it.length >= S20 }
        Kind.B5 -> whole(Kind.B5) + restingStretches().filter { it.length >= 15 * MIN }
        Kind.B15 -> restingStretches().filter { it.length >= 15 * MIN }
    }

    private fun every(kind: Kind) = when (kind) { Kind.B20 -> 20 * MIN; Kind.B5 -> HOUR; Kind.B15 -> 2 * HOUR }

    /** Where the rule of [kind] wants its break for the anchor [p] on this line; null: nowhere. */
    private fun Line.wanted(kind: Kind, p: Long): Long? {
        val answers = answers(kind)
        val due = p + every(kind)
        if (p != FAR && answers.any { it.end > p && it.start <= due && it.start != it.end }) return null
        if (due <= now && (answers + if (kind == Kind.B5) whole(Kind.B15) else emptyList()).any { it.start >= due && it.start <= now && it.end > p }) return null
        val t = chosenFrom(kind, due)
        if (kind == Kind.B20) return t
        val before = restingStretches().firstOrNull { it.start < t && t <= it.end }
        val u = if (before != null) chosenFrom(kind, before.start) else t
        if (kind == Kind.B5 && breaks.any { it.kind == Kind.B15 && near(it.span.start, u) }) return null
        return u
    }

    private fun Line.without(gone: List<Break>) = copy(breaks = breaks.filter { b -> gone.none { it === b } })

    /**
     * The line [b]'s own rule reads: without [b], nor what is there only through it, "directly or through other rules" — a
     * 5min break rolled back into the 20s break it fell due in, a 15min break rolled back into a 5min one and the 20s break
     * that follows it. Followed until nothing more goes, among the breaks touching one already gone: the others are there by
     * their own anchors.
     */
    private fun Line.readBy(b: Break): Line {
        // Whether a rule asks for [c] where it is, on the line without [gone]. (One starting with [b] is compared exactly:
        // within the tolerance it would hide that it was moved.)
        fun stands(c: Break, gone: List<Break>): Boolean = without(gone + c).let { l ->
            l.anchors(c.kind).any { p ->
                val w = l.wanted(c.kind, p)
                w != null && if (near(c.span.start, b.span.start)) w == c.span.start else near(w, c.span.start)
            }
        }
        val gone = arrayListOf(b)
        while (true) {
            gone += breaks.firstOrNull { c ->
                c.span.start > now && gone.none { it === c } &&
                    gone.any { it.span.start <= c.span.end && c.span.start <= it.span.end } && !stands(c, gone)
            } ?: break
        }
        // One taken away while another, gone since, hid its place ("if "15min break" at u then nothing") comes back.
        for (c in gone.drop(1)) if (stands(c, gone)) gone.removeAll { it === c }
        return without(gone)
    }

    private fun Line.anchors(kind: Kind): List<Long> = (if (kind == Kind.B20) listOf(FAR) else emptyList()) + answers(kind).map { it.end }.distinct().sorted()

    fun check(line: Line): List<Violation> {
        val out = ArrayList<Violation>()
        val ahead = line.breaks.filter { it.span.start > line.now }
        for (b in ahead) if (!near(b.span.length, b.kind.length)) out += Violation("${b.kind.label} lasts its duration", b.span.start, b.kind)

        for (kind in Kind.entries) {
            val drawn = ahead.filter { it.kind == kind }
            val justified = HashSet<Break>()
            // (the anchors each break's own rule reads: a break inside a stretch can be what makes it long)
            val met = HashSet<Long>()
            for (b in drawn) {
                val read = line.readBy(b)
                for (p in read.anchors(kind)) {
                    if (read.wanted(kind, p)?.let { near(it, b.span.start) } == true) { justified += b; met += p }
                }
            }
            for (b in drawn) if (b !in justified && b.span.end <= line.until) out += Violation("${b.kind.label} placed by no rule (reserved)", b.span.start, kind)
            for (p in line.anchors(kind)) {
                if (p in met) continue
                val at = line.wanted(kind, p) ?: continue
                if (at + kind.length <= line.until) out += Violation("${kind.label} due", at, kind)
            }
        }

        // `"sleep" → "1h before bed" on [l − 1h, l) where possible`, "1h before bed" reserved
        val bed = merge(line.beforeBeds)
        val hours = merge(merge(line.sleeps).map { Span(it.start - HOUR, it.start) })
        fun covered(by: List<Span>, s: Span) = by.sumOf { maxOf(0L, minOf(it.end, s.end) - maxOf(it.start, s.start)) }
        val noHour = merge(line.refused.filter { it.first == "1h before bed" }.map { it.second })
        for (h in hours) {
            val want = Span(maxOf(h.start, line.now), minOf(h.end, line.until))
            if (want.length > 0 && covered(bed, want) < want.length - covered(noHour, want) - TOLERANCE) out += Violation("1h before bed before sleep", want.start)
        }
        for (b in bed) {
            val s = Span(maxOf(b.start, line.now), b.end)
            // (an hour whose sleep is beyond the window is not judged)
            if (s.length > 0 && s.end < line.until && covered(hours, s) < s.length - TOLERANCE) out += Violation("1h before bed placed by no rule (reserved)", s.start)
        }

        // `kept: "sleep"`, and "sleep" reserved with no rule requiring it: the nights are exactly those given.
        line.nights?.let { given ->
            val sleeps = merge(line.sleeps)
            for (n in merge(given)) {
                val s = Span(maxOf(n.start, line.now), minOf(n.end, line.until))
                if (s.length > 0 && covered(sleeps, s) < s.length - TOLERANCE) out += Violation("sleep removed (kept)", s.start)
            }
            for (n in sleeps) {
                val s = Span(maxOf(n.start, line.now), minOf(n.end, line.until))
                if (s.length > 0 && covered(merge(given), s) < s.length - TOLERANCE) out += Violation("sleep placed by no rule (reserved)", s.start)
            }
        }

        // `task >0% → "exhausting the eyes"`
        for ((_, s) in line.eyeTasks) for (r in line.restingStretches()) {
            val a = maxOf(s.start, r.start, line.now + 1)
            if (minOf(s.end, r.end, line.until) - a > TOLERANCE) out += Violation("a task needing the eyes where they rest", a)
        }
        return out.sortedBy { it.at }
    }
}
