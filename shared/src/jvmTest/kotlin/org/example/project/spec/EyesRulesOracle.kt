package org.example.project.spec

/**
 * **An independent reading of `docs/scheduler/default_scheduler_rules_english.md` as the user rewrote it on 2026-12-23**: a
 * judge of a line, with no code of the app's scheduler in it. The breaks' rules are a procedure, so it is run to the letter,
 * the chip moved from one position where something changes to the next ([plan]), and the line is held against what comes out.
 *
 * It judges what is ahead of the chip; what is behind only gives the anchors (`consequences.md`: an interval in the past
 * always satisfies the constraints). [Line] must reach back past the last night, or the anchors are missing.
 *
 * Readings, so the user can overrule them:
 *  - **What is drawn ahead is what the chip will leave as it moves on**, a device unlocked and nobody acting: `t = max(i + d,
 *    now)` read at each of its positions. So a break that cannot be where it is due is at the first position it can.
 *  - **`i` is the latest one**, a piece of a break as good as a whole one (*"i … has "20s break" or "sleep""*): every older one
 *    has it behind it, and would ask for a break for ever.
 *  - **Resting** (no "exhausting the eyes") is where "sleep", "1h before bed", a break, a lock or [Line.resting] is, less the
 *    points of [Line.actions]: an action cuts the stretch it is in.
 *  - **Rolled back, "once per break to check"**: due in or right after a rest, a break starts where the rest started or at the
 *    chip. A 20s break due later in a rest that has had one is that one: the next is at the rest's end.
 *  - **"[0, d] at l where it is possible"** is asked at each position: a break is cut where something refuses it.
 *  - **"placed as close as possible to l at least d after it"** ([owed]): what a piece is owed is at the first position, from where
 *    it stops, that nothing refuses — from the chip on where that one is behind it (the past stays as it is), unless what the
 *    rule is for was had since.
 *  - **"If a “15min break” ends up at a “5min break”, the “5min break” is removed"**, whichever of its five minutes the 15min one
 *    begins in: none of it is there, and it is owed none. The 15min one alone finds it there, to roll back ([Line.walk]).
 *  - **Where no device is unlocked (mode "rest") none of those "placed at t" starts**: the chip is excluded from them, and
 *    pushes them on ([live]). That is said of these alone: what a piece is owed starts there too. Nobody knows of a lock before
 *    it: a break is not rolled back into one still ahead.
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
        /** The breaks the user placed, ahead or behind: given, not judged. */
        val placed: List<Break> = emptyList(),
        /** Where no device was unlocked, or the app was asleep (mode "rest"): behind the chip. */
        val locks: List<Span> = emptyList(),
    ) {
        /** [actions] in order. */
        internal val points by lazy { actions.distinct().sorted() }
    }

    data class Violation(val rule: String, val at: Long, val kind: Kind? = null)

    /** 15 minutes, less the two positions of a millisecond an open interval of that length does not hold. */
    private const val LONG_REST = 15 * MIN - 2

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
        val first = points.binarySearch(s.start).let { if (it < 0) -it - 1 else it }
        if (first >= points.size || points[first] >= s.end) return@flatMap listOf(s)
        val points = points.subList(first, points.size).takeWhile { it < s.end }
        val out = ArrayList<Span>()
        var from = s.start
        for (p in points) { out += Span(from, p); from = p + 1 }
        out += Span(from, s.end)
        out.filter { it.length > 0 }
    }

    /** The rests with the breaks [of] on the line. */
    private fun Line.restsWith(of: List<Break>) = cut(sleeps + beforeBeds + resting + locks + of.map { it.span })

    private fun Line.refusedAt(kind: Kind, x: Long) = refused.any { (label, s) -> label == kind.label && s.start <= x && x < s.end }

    /** `[0, d] at l where it is possible`: where a break of [kind] from [x] on, meant to end at [end], is cut. */
    private fun Line.lastsTo(kind: Kind, x: Long, end: Long) =
        minOf(end, refused.filter { (label, s) -> label == kind.label && s.start > x }.minOfOrNull { it.second.start } ?: Long.MAX_VALUE)

    /** The stretches the rule of [kind] counts from, with the breaks [of] on the line: each of their positions is an `i`. */
    private fun Line.counted(kind: Kind, of: List<Break>, rests: List<Span>): List<Span> = when (kind) {
        Kind.B20 -> cut(of.filter { it.kind == Kind.B20 }.map { it.span } + sleeps)
        Kind.B5 -> cut(of.filter { it.kind == Kind.B5 }.map { it.span }) + rests.filter { it.length >= LONG_REST }
        Kind.B15 -> rests.filter { it.length >= LONG_REST }
    }

    /** The first position from [x] on that neither an edit nor an action refuses to [kind]. */
    private fun Line.free(kind: Kind, x: Long): Long {
        var y = x
        while (true) {
            y = refused.filter { (label, s) -> label == kind.label && s.start <= y && y < s.end }.maxOfOrNull { it.second.end }
                ?: if (points.binarySearch(y) >= 0) y + 1 else return y
        }
    }

    /** Is what the rule of [kind] is for behind the chip, after [x]? */
    private fun Line.hadSince(kind: Kind, x: Long, there: List<Break>): Boolean {
        val had = if (kind == Kind.B20) counted(kind, there, emptyList()) to S20 else restsWith(there) to LONG_REST
        return had.first.any { it.end > x && minOf(it.end, now + 1) - it.start >= had.second }
    }

    /**
     * *"a "5min break" → "5min break" [0, 5min] at l where it is possible …; if there is a a where there is not "5min break" for every
     * b such as a ≤ b < l + 5min, then a "5min break" is placed as close as possible to l at least 5min after it"*: what the pieces
     * of [there] lead to from [from] on, with the 15min breaks of [known] to come.
     */
    private fun Line.owed(from: Long, there: List<Break>, known: List<Break>): List<Break> {
        val out = ArrayList<Break>()
        for (kind in Kind.entries.reversed()) while (true) {
            fun removed(x: Long) = kind == Kind.B5 && removedAt(x, there + known + out)
            val pieces = cut((there + out).filter { it.kind == kind }.map { it.span })
            out += pieces.withIndex().firstNotNullOfOrNull { (k, p) ->
                if (p.length >= kind.length || removed(p.start)) return@firstNotNullOfOrNull null
                // (one that goes on right at its end began where it did)
                fun start(x: Long) = if (x == p.end) p.start else x
                val place = free(kind, p.end)
                if (removed(start(place))) return@firstNotNullOfOrNull null
                val at = if (place > now) place else free(kind, now + 1)
                if (at < from || removed(start(at)) || pieces.getOrNull(k + 1)?.let { it.start <= at } == true || place <= now && hadSince(kind, p.end, there)) null
                else Break(kind, Span(at, lastsTo(kind, at, start(at) + kind.length)))
            } ?: break
        }
        return out
    }

    /** Is a 15min break of [of] at a 5min one from [x] on? */
    private fun removedAt(x: Long, of: List<Break>) = of.any { it.kind == Kind.B15 && it.span.start < x + Kind.B5.length && x < it.span.end }

    private fun every(kind: Kind) = when (kind) { Kind.B20 -> 20 * MIN; Kind.B5 -> HOUR; Kind.B15 -> 2 * HOUR }

    /**
     * Does the rule of [kind] put its break at the chip [c], the breaks [of] on the line? The `t` it gives it, or null. [of]
     * holds those begun before [c], those found to begin at it, the user's, and those known to come — but the ones this very
     * rule asks for: that is what it is looking for the place of.
     */
    private fun Line.dueAt(kind: Kind, c: Long, of: List<Break>, rests: List<Span>): Long? {
        if (refusedAt(kind, c) || of.any { it.kind == kind && it.span.start <= c && c < it.span.end }) return null
        if (kind == Kind.B5 && of.any { it.kind == Kind.B15 && it.span.start <= c && c < it.span.end }) return null
        val counted = counted(kind, of, rests)
        val i = counted.filter { it.start <= c }.maxOfOrNull { it.end } ?: if (kind == Kind.B20) FAR else return null
        val due = i + every(kind)
        if (counted.any { it.start > c && it.start <= due }) return null
        val rest = rests.firstOrNull { it.start <= c && c < it.end }
        if (kind == Kind.B20 && rest != null && i > rest.start) return null
        return if (due <= c) c else due.takeIf { rest != null && it <= rest.end }
    }

    /**
     * What begins at the chip [c]: in the order it was due, each reading what the ones before it put there. [removed]: the 5min
     * breaks that would have, but for a 15min one that the rules put in them.
     */
    private fun Line.beginsAt(c: Long, begun: List<Break>, known: List<Break>, removed: MutableList<Break>): List<Break> {
        val out = ArrayList(owed(c, begun, known).filter { it.span.start == c })
        fun remove(five: Break) { if (!removedAt(c, placed) && removed.none { it.span.start <= c && c < it.span.end }) removed += five }
        owed(c, begun, known.filter { it.kind != Kind.B15 }).filter { it.kind == Kind.B5 && it.span.start == c && it !in out }.forEach(::remove)
        val gone = HashSet<Kind>()
        val later = known.filter { it.span.start > c }
        while (true) {
            // What a piece is owed is there as soon as the piece is: the 15min break that will take its place finds it there.
            fun with(others: List<Break>) = begun + out + owed(c + 1, begun + out, others).let { it + (others - it.toSet()) }
            val all = with(later)
            val rests = restsWith(all)
            val (kind, _) = Kind.entries.filter { k -> k !in gone && out.none { it.kind == k } }
                .mapNotNull { k ->
                    // (one after the longest a rule waits is in no rest that holds now)
                    val others = later.filter { it.kind != k || it.span.start > c + every(k) }
                    val of = if (others.size == later.size) all else with(others)
                    dueAt(k, c, of, if (k == Kind.B15 && removed.isNotEmpty()) restsWith(of + removed) else if (of === all) rests else restsWith(of))?.let { k to it }
                }
                .minWithOrNull(compareBy({ it.second }, { -it.first.length })) ?: return out
            if (kind == Kind.B5 && removedAt(c, all)) {
                remove(Break(kind, Span(c, lastsTo(kind, c, c + kind.length))))
                gone += kind
                continue
            }
            out += Break(kind, Span(c, lastsTo(kind, c, c + kind.length)))
            if (kind == Kind.B15) { out.removeAll { it.kind == Kind.B5 }; gone += Kind.B5 }
        }
    }

    /** The breaks from right of the chip on, as it will leave them: [Line.breaks] behind it and [Line.placed] are read. */
    fun plan(line: Line): List<Break> = plans(line).first()

    /**
     * One, but where a break is due in a rest only because of another that is there only if the first is not: each of them is
     * then what the rules give, read after the other.
     */
    private fun plans(line: Line): List<List<Break>> {
        // (a break to come can be what a rest goes on through: read again until they agree)
        val read = arrayListOf(emptyList<Break>())
        while (true) {
            val again = line.walk(read.last())
            val i = read.indexOf(again)
            if (i >= 0) return read.drop(i)
            read += again
        }
    }

    private fun Line.walk(known: List<Break>): List<Break> {
        val behind = breaks.filter { it.span.start <= now } + placed
        val out = ArrayList<Break>()
        val removed = ArrayList<Break>()
        val still = sleeps + beforeBeds + resting + locks + refused.map { it.second }
        var c = now + 1
        while (c < until) {
            // (a 5min break the chip is in ends where a 15min one begins, the user's too: read again, it is not there)
            val new = beginsAt(c, behind + out, known, removed)
            if ((new + placed).any { it.kind == Kind.B15 && it.span.start == c }) for ((n, b) in out.withIndex()) if (b.kind == Kind.B5 && b.span.end > c) out[n] = Break(b.kind, Span(b.span.start, c))
            out += new
            val on = behind + out + owed(c + 1, behind + out, known) + known.filter { it.span.start > c }
            val rests = restsWith(on)
            c = (
                still.flatMap { listOf(it.start, it.end) } + on.flatMap { listOf(it.span.start, it.span.end) } +
                    Kind.entries.flatMap { k -> counted(k, on, rests).map { it.end + every(k) } }
                ).filter { it > c }.minOrNull() ?: return out
        }
        return out
    }

    /**
     * **The line lived from its chip to [to]**: the user acting at [acts], no device unlocked over [locked], the app asleep there or
     * not. What is there when the chip comes is what [plan] says right of it, but that in a lock only what a piece is owed begins.
     */
    fun live(line: Line, to: Long, acts: List<Long> = emptyList(), locked: List<Span> = emptyList()): Line {
        var l = line
        while (l.now < to) {
            val c = l.now + 1
            val act = acts.filter { it >= c }.minOrNull() ?: Long.MAX_VALUE
            val lock = locked.firstOrNull { it.start <= c && c < it.end }
            val stop = minOf(if (lock != null) lock.end - 1 else (locked.filter { it.start > c }.minOfOrNull { it.start } ?: Long.MAX_VALUE) - 1, act, to)
            // (read past [stop]: a rest now can go on to where the longest cadence falls)
            val next = (if (lock != null) l.owed(c, l.breaks + l.placed, emptyList()) else plan(l.copy(until = stop + 2 * HOUR + 20 * MIN))).filter { it.span.start <= stop }
            val fifteens = (next + l.placed).filter { it.kind == Kind.B15 && it.span.start in c..stop }.map { it.span.start }
            val before = l.breaks.map { b ->
                val at = if (b.kind == Kind.B5) fifteens.filter { b.span.start < it && it < b.span.end }.minOrNull() else null
                if (at == null) b else Break(b.kind, Span(b.span.start, at))
            }
            l = l.copy(now = stop, breaks = before + next, locks = if (lock != null) merge(l.locks + Span(c, stop + 1)) else l.locks)
            if (l.now == act) {
                l = l.copy(
                    actions = l.actions + act,
                    breaks = l.breaks.map { b -> if (b.span.start <= act && act < b.span.end) Break(b.kind, Span(b.span.start, act)) else b }.filter { it.span.length > 0 },
                )
            }
        }
        return l
    }

    private fun same(a: Break, b: Break) = a.kind == b.kind && near(a.span.start, b.span.start) && near(a.span.end, b.span.end)

    fun check(line: Line): List<Violation> {
        val out = ArrayList<Violation>()
        val drawn = line.breaks.filter { it.span.start > line.now }
        // (one due past the window can roll back into it)
        out += plans(line.copy(until = line.until + 20 * MIN)).map { wanted ->
            wanted.filter { w -> w.span.end <= line.until && drawn.none { same(it, w) } }.map { Violation("${it.kind.label} due", it.span.start, it.kind) } +
                drawn.filter { d -> d.span.end <= line.until && wanted.none { same(it, d) } }.map { Violation("${it.kind.label} placed by no rule (reserved)", it.span.start, it.kind) }
        }.minBy { it.size }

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
        for ((_, s) in line.eyeTasks) for (r in line.restsWith(line.breaks + line.placed)) {
            val a = maxOf(s.start, r.start, line.now + 1)
            if (minOf(s.end, r.end, line.until) - a > TOLERANCE) out += Violation("a task needing the eyes where they rest", a)
        }
        return out.sortedBy { it.at }
    }
}
