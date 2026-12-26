package org.example.project.spec

/**
 * **An independent reading of `docs/scheduler/default_scheduler_rules_english.md` as the user rewrote it on 2026-12-25**: a judge
 * of a line, with no code of the app's scheduler in it. The breaks are given there by a procedure, so it is run to the letter
 * ([puts]: find each `s`, roll it back, put the break of the lowest, start again) and the line is held against what comes out ([check]).
 *
 * It judges what is ahead of the chip; what is behind only gives the `i`s (`consequences.md`: a generated script can't correct a
 * constraint broken on the left of the now line). A position is a millisecond, and a stretch `[start, end)`.
 *
 * Readings, so the user can overrule them:
 *  - **"exhausting the eyes" is where something puts it** — a task that needs it, a "user action", a mode, the user —, and is
 *    nowhere else: every other place is a rest ([Line.resting]).
 *  - **`s` excluded** is the position right after the one that refuses the break: `(now, now + 5min]` begins a millisecond after
 *    the action. An edit refuses `[a, b)`, so nothing is excluded at `b`. Moved back to a stretch that began left of the chip, right
 *    after an action (`p` is excluded from it), the break is `(now, now + 5min]` too.
 *  - **The rest that begins at `s` itself** is one the break can be in, like one begun before it.
 *  - **A break the chip entered is on the line, for its whole length**, and what was put in it before it was moved over it with it,
 *    until an action, a mode or an edit refuses it where the chip is: then what is ahead is read again from the chip ([live]).
 *  - **What a mode does ends at the chip**: nobody knows ahead of a lock.
 *  - **Less than a second is no place** for a break to begin, nor a piece of one: the line is seen in discrete points.
 *  - **A mode wins over a break the user placed** (*"Mode rules win over user edits"*): where one refused it, it was not there.
 *  - **A break no rule puts is a fault here**, though the text no longer reserves them (`consequences.md`: the scheduler doesn't add
 *    more screen breaks than necessary).
 *  - The goals (least "inactivity" first) are not judged here: only the constraints are.
 */
internal object EyesRulesOracle {
    const val TOLERANCE = 1_000L
    const val S20 = 20_000L
    const val MIN = 60_000L
    const val HOUR = 60 * MIN
    private const val FAR = Long.MIN_VALUE / 4

    /** "[break title]", "$d$" and "$spacing$" of the three cases. */
    enum class Kind(val label: String, val length: Long, val spacing: Long) {
        B20("20s break", S20, 20 * MIN),
        B5("5min break", 5 * MIN, HOUR),
        B15("15min break", 15 * MIN, 2 * HOUR),
    }

    /** A half-open stretch `[start, end)`. */
    data class Span(val start: Long, val end: Long) {
        val length get() = end - start
    }

    data class Break(val kind: Kind, val span: Span)

    /** What the modes put where the chip is, over [span]: "exhausting the eyes" (false: none), "looking 20 feet away", and the breaks they refuse. */
    data class AtChip(val span: Span, val eyes: Boolean? = null, val looking: Boolean = false, val refuses: Set<Kind> = emptySet())

    enum class Mode { NO_BREAK, NOT_RESTING_WHEN_UNLOCKED, LOOKING_WHEN_LOCKED, RESTING_WHEN_LOCKED, INACTIVITY }

    /**
     * What the modes [on], in the order they were switched on, ask of the chip over [span], a device [unlocked] or none: each what
     * those switched on after it leave possible. In mode "not resting when unlocked", a 20s break may be there, no longer one. "no break"
     * is "exhausting the eyes": where those after it have the eyes rest, it is not there.
     *
     * Where they leave the eyes unsaid there is no "exhausting the eyes" with no device unlocked (`scheduler_requirements.md`: *"for
     * each period no device … was unlocked, there is a no "exhausting the eyes" period"*), nor in mode "inactivity" (no task is there).
     */
    fun atChip(on: List<Mode>, unlocked: Boolean, span: Span): AtChip {
        var eyes: Boolean? = null
        var looking: Boolean? = null
        val refuses = HashSet<Kind>()
        fun eyes(there: Boolean, but: Set<Kind> = emptySet()) {
            if (eyes != null || there && looking == true) return
            eyes = there
            if (there) { looking = false; refuses += Kind.entries - but }
        }
        fun looking() {
            if (looking != null || eyes == true) return
            looking = true
            eyes = false
        }
        for (mode in on.asReversed()) when (mode) {
            Mode.NO_BREAK -> { eyes(true); if (eyes == true) refuses += Kind.entries }
            Mode.NOT_RESTING_WHEN_UNLOCKED -> if (unlocked) eyes(true, but = setOf(Kind.B20))
            Mode.LOOKING_WHEN_LOCKED -> if (!unlocked) looking()
            Mode.RESTING_WHEN_LOCKED -> if (!unlocked) eyes(false)
            Mode.INACTIVITY -> Unit
        }
        if (!unlocked || Mode.INACTIVITY in on) eyes(false)
        return AtChip(span, eyes, looking == true, refuses)
    }

    /** No device unlocked in the default modes: the eyes rest. Nothing says they are 20 feet away, but a break may be there. */
    fun locked(span: Span) = AtChip(span, eyes = false)

    data class Line(
        val now: Long,
        val until: Long,
        /** The breaks the chip left or is in, to where they were put; for [check], those drawn ahead of it too. */
        val breaks: List<Break> = emptyList(),
        val sleeps: List<Span> = emptyList(),
        val beforeBeds: List<Span> = emptyList(),
        /** The "user action" points, at or behind the chip. */
        val actions: List<Long> = emptyList(),
        /** Where nothing puts "exhausting the eyes", the breaks of these rules left aside. */
        val resting: List<Span> = emptyList(),
        /** Where "looking 20 feet away" is by something else than these rules. */
        val looking: List<Span> = emptyList(),
        /** What the user's edits and rules refuse: the label of a break, or "1h before bed", and where. */
        val refused: List<Pair<String, Span>> = emptyList(),
        /** Where a break cannot begin, for what the user's rules would then ask because of it. */
        val notFrom: List<Pair<Kind, Span>> = emptyList(),
        /** The same because of a break that is there already: see [Apart]. */
        val apart: List<Apart> = emptyList(),
        /** What a break keeps out of where it asks for a task, once it is there. */
        val keeps: List<Apart> = emptyList(),
        /** The nights as the first startup and the user's edits left them. Null: not judged. */
        val nights: List<Span>? = null,
        /** The runs of the tasks whose tree rules require "exhausting the eyes". */
        val eyeTasks: List<Pair<String, Span>> = emptyList(),
        /** The breaks the user placed, ahead or behind: given, not judged. */
        val placed: List<Break> = emptyList(),
        /** What the modes put behind the chip, and at it (a stretch ending at `now + 1`). */
        val modes: List<AtChip> = emptyList(),
        /** What a break the chip is in goes on with: its other pieces, and what was put in it before it was moved over it. */
        val begun: List<Break> = emptyList(),
    )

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

    private fun near(a: Long, b: Long) = kotlin.math.abs(a - b) <= TOLERANCE

    /**
     * What the procedure put: [span] is `[s, s + d)`, whatever refuses it there; [afterChip]: right
     * after the chip, whose own position is excluded from it (an action, or it was moved back to there).
     */
    data class Put(val kind: Kind, val span: Span, val afterChip: Boolean = false)

    /** Where [put] appears: "everywhere it is allowed". */
    fun pieces(line: Line, put: Put): List<Span> = Reading(line).pieces(put)

    /** An open stretch holds a millisecond or two less than its length. */
    private fun Span.lasts(length: Long) = this.length >= length - 2

    private class Reading(val line: Line) {
        private val points = line.actions.map { Span(it, it + 1) }
        private val withEyes = points + line.modes.filter { it.eyes == true }.map { it.span }
        private val placed = line.placed.map { it.span }

        private val refusedByOthers: Map<Kind, List<Span>> = Kind.entries.associateWith { kind ->
            merge(points + line.refused.filter { it.first == kind.label }.map { it.second } + line.modes.filter { kind in it.refuses }.map { it.span })
        }

        fun refused(kind: Kind): List<Span> {
            val keeps = line.keeps.filter { kind in it.of }.ifEmpty { return refusedByOthers.getValue(kind) }
            return merge(refusedByOthers.getValue(kind) + keeps.flatMap { k -> (onLine.filter { it.kind == k.kind }.map { it.span.start } + puts.filter { it.kind == k.kind }.map { it.span.start }).map { Span(it + k.from, it + k.to) } })
        }

        /** No "exhausting the eyes", the breaks of these rules ignored. */
        val rests: List<Span> =
            minus(line.resting + line.looking + line.sleeps + line.beforeBeds + placed + line.modes.filter { it.eyes == false || it.looking }.map { it.span }, withEyes)

        /** "looking 20 feet away" or "sleep", the breaks of these rules left aside. */
        private val away: List<Span> =
            merge(minus(line.looking + line.beforeBeds + placed + line.modes.filter { it.looking }.map { it.span }, withEyes) + line.sleeps)

        private val onLine = line.breaks + line.begun
        val puts = ArrayList<Put>()

        fun pieces(put: Put): List<Span> =
            minus(listOf(put.span), refused(put.kind)).filter { it.length >= TOLERANCE || it.start == put.span.start }

        private fun there(): List<Span> = onLine.map { it.span } + puts.flatMap(::pieces)

        private fun titles(kind: Kind): List<Span> =
            merge(
                onLine.filter { it.kind == kind }.map { it.span } + minus(line.placed.filter { it.kind == kind }.map { it.span }, points + line.modes.filter { it.eyes == true && kind in it.refuses }.map { it.span }) +
                    puts.filter { it.kind == kind }.flatMap(::pieces),
            )

        /** The stretches of "$triggers$" and "$obstacles$": the same in the three cases. */
        private fun stretches(kind: Kind): List<Span> {
            fun rests() = merge(rests + there()).filter { it.lasts(15 * MIN) }
            return when (kind) {
                Kind.B20 -> merge(away + there()).filter { it.lasts(S20) }
                Kind.B5 -> titles(Kind.B5).filter { it.lasts(5 * MIN) } + rests()
                Kind.B15 -> rests()
            }
        }

        /**
         * The first position from [x] on where a [kind] may begin: *"R can be chosen when R, together with everything the rules then require because of
         * it, can be on the line"*.
         */
        private fun from(kind: Kind, x: Long): Long {
            val not = line.notFrom.filter { it.first == kind }.map { it.second } +
                line.apart.filter { it.kind == kind }.flatMap { a -> (onLine + puts.flatMap { p -> pieces(p).map { Break(p.kind, it) } }).filter { it.kind in a.of }.map { Span(it.span.start - a.to + 1, it.span.end - a.from) } }
            var y = x
            while (true) y = not.filter { it.start <= y && y < it.end }.maxOfOrNull { it.end } ?: return y
        }

        /** The smallest position from [x] on where there is no [kind] and one is allowed; one a [kind] begins right after (that position excluded from it) is none. */
        private fun free(kind: Kind, x: Long): Long {
            val refused = refused(kind)
            val titles = titles(kind)
            var y = x
            while (true) {
                y = (refused + titles).filter { it.start <= y && y < it.end }.maxOfOrNull { it.end }
                    ?: (refused + titles).filter { it.start > y && it.start - y < TOLERANCE }.maxOfOrNull { it.end }
                    ?: from(kind, y).takeIf { it > y } ?: return y
            }
        }

        /** *"Roll back check"* of a [kind] due at [s] ([exclusion]: that one is excluded): the first position the break has, and `$exclusion$`. */
        private fun rolledBack(kind: Kind, s: Long, exclusion: Boolean): Pair<Long, Boolean> {
            if (kind == Kind.B20 || exclusion) return s to exclusion
            val n = minus(rests, refused(kind))
            // (what a mode leaves at the chip is at that point alone: it does not reach what is due right after it)
            val point = s == line.now + 1 && line.modes.any { (it.eyes == false || it.looking) && line.now in it.span.start until it.span.end }
            val p = (n.firstOrNull { it.start < s && (s < it.end || s == it.end && !point) } ?: return s to false).start
            // "If $s=p$ and $p$ is excluded from the continuous $n$ stretch, then $s$ is excluded" (that `p` is p - 1 here)
            val at = from(kind, maxOf(p, line.now))
            return at to (at == p && p - 1 >= line.now && excluded(kind, p - 1))
        }

        /** Does the position [x] refuse [kind] all by itself: an action, or a mode where the chip is? */
        private fun excluded(kind: Kind, x: Long) =
            x in line.actions || x == line.now && line.modes.any { kind in it.refuses && it.span.start <= x && x < it.span.end }

        private class Found(val kind: Kind, val start: Long, val exclusion: Boolean) {
            /** `s`: where the break begins, or the position right before, that is excluded from it. */
            val s get() = if (exclusion) start - 1 else start
        }

        /** *"Choosing i"*, each `s` it gives, *"Roll back check"* of each, and the lowest. Null: none before [until]. */
        fun next(until: Long): Put? {
            val found = ArrayList<Found>()
            for (k in Kind.entries) {
                val stretches = stretches(k)
                for (i in (listOf(FAR) + stretches.map { it.end }).distinct()) {
                    fun overlapped(to: Long) = stretches.any { it.end > i && it.start <= to }
                    if (overlapped(i + k.spacing)) continue
                    val from = maxOf(i + k.spacing, line.now)
                    // "with (no $break title$) true starting from $s$, $s$ excluded", and one allowed from there
                    val at = free(k, from)
                    if (overlapped(at)) continue
                    val (start, exclusion) = rolledBack(k, at, exclusion = at > from && excluded(k, at - 1))
                    found += Found(k, start, exclusion)
                }
            }
            // "Tie-breakers: $exclusion$ = FALSE first, then longest $d$ first"
            val first = found.minWithOrNull(compareBy({ it.s }, { it.exclusion }, { -it.kind.length })) ?: return null
            if (first.s >= until) return null
            return Put(first.kind, Span(first.start, first.start + first.kind.length), afterChip = first.exclusion && first.start == line.now + 1)
        }
    }

    /** What the procedure gives from the chip on, in its order: [Line.breaks] and [Line.begun] are what is on the line already. */
    fun puts(line: Line): List<Put> {
        val reading = Reading(line)
        // (one due past the window can be moved back into it, less than a long rest)
        while (true) reading.puts += reading.next(line.until + 15 * MIN) ?: return reading.puts.filter { it.span.start < line.until }
    }

    /** The breaks from the chip on, as it will leave them. */
    fun plan(line: Line): List<Break> {
        val reading = Reading(line)
        return puts(line).flatMap { put -> reading.pieces(put).map { Break(put.kind, it) } }.sortedWith(compareBy({ it.span.start }, { it.kind }))
    }

    /** [spans] up to [at], which is in none of them any more. */
    private fun cutAt(breaks: List<Break>, at: Long, of: Set<Kind>) =
        breaks.map { if (it.kind in of && it.span.end > at) Break(it.kind, Span(it.span.start, at)) else it }.filter { it.span.length > 0 }

    /**
     * **The line lived from its chip to [to]**: the user acting at [acts], the modes putting [modes] where the chip is. What is ahead
     * is read again wherever something happens, and wherever what a mode leaves behind the chip can change it.
     */
    fun live(line: Line, to: Long, acts: List<Long> = emptyList(), modes: List<AtChip> = emptyList()): Line {
        var l = line
        fun inForce(at: Long) = modes.filter { it.span.start <= at && at < it.span.end }
        fun Line.with(at: Long): Line {
            val known = modes.filter { it.span.start <= at }.map { it.copy(span = Span(it.span.start, minOf(it.span.end, at + 1))) }
            return copy(modes = line.modes.filter { m -> modes.none { it.span.start == m.span.start } } + known)
        }
        l = l.with(l.now)
        while (l.now < to) {
            val mode = inForce(l.now)
            val stops = ArrayList(acts + modes.flatMap { listOf(it.span.start, it.span.end) } + to)
            if (mode.isNotEmpty()) {
                val edges = (l.resting + l.looking + l.sleeps + l.beforeBeds + (line.modes + modes).map { it.span } + l.breaks.map { it.span } + l.begun.map { it.span } + l.placed.map { it.span } + l.refused.map { it.second })
                    .flatMap { listOf(it.start, it.end) } + l.actions
                // (what the mode leaves goes on with the chip: nothing is due by where it ends now)
                stops += l.now + 20 * MIN
                if (l.now in l.actions && mode.any { it.eyes == true }) stops += l.now + 1
                for (e in edges) stops += listOf(e - 15 * MIN + 2, e - S20 + 2, e, e + S20 - 2, e + S20, e + 15 * MIN - 2, e + 15 * MIN, e + 20 * MIN, e + HOUR, e + 2 * HOUR)
            }
            val at = stops.filter { it > l.now }.min()
            // (a mode refuses a break wherever the chip goes on in it)
            val going = l.copy(until = at + 15 * MIN, modes = l.modes + mode.map { AtChip(Span(l.now, at), refuses = it.refuses) })
            val put = puts(going)
            // (what is right after the chip is there as soon as the chip goes on)
            val begun = put.filter { it.span.start < at || it.afterChip }
            val within = put.filter { p -> p.span.start >= at && begun.any { p.span.start < it.span.end } && begun.any { b -> put.indexOf(b) > put.indexOf(p) } }
            val pieces = begun.flatMap { p -> pieces(going, p).map { Break(p.kind, it) } } + within.flatMap { p -> pieces(going, p).map { Break(p.kind, it) } }
            val all = l.breaks + l.begun + pieces
            l = l.copy(
                now = at,
                breaks = all.filter { it.span.start < at },
                begun = all.filter { it.span.start >= at },
            )
            // Something the breaks could not know of: what the chip is in and may not be there any more ends, and what it was to go on with goes.
            val stopped = HashSet<Kind>()
            if (at in acts) {
                stopped += Kind.entries
                l = l.copy(actions = l.actions + at)
            }
            for (m in inForce(at)) stopped += m.refuses
            if (stopped.isNotEmpty()) {
                l = l.copy(
                    breaks = cutAt(l.breaks, at, stopped),
                    begun = l.begun.filter { it.kind !in stopped },
                )
            }
            l = l.with(at)
        }
        return l
    }

    private fun same(a: Break, b: Break) = a.kind == b.kind && near(a.span.start, b.span.start) && near(a.span.end, b.span.end)

    fun check(line: Line): List<Violation> {
        val out = ArrayList<Violation>()
        val (behind, drawn) = line.breaks.partition { it.span.start <= line.now }
        val wanted = plan(line.copy(breaks = behind)).filter { it.span.start > line.now || it.span.length > TOLERANCE } + line.begun
        out += wanted.filter { w -> w.span.end <= line.until && w.span.length > TOLERANCE && drawn.none { same(it, w) } }.map { Violation("${it.kind.label} due", it.span.start, it.kind) }
        out += drawn.filter { d -> d.span.end <= line.until && d.span.length > TOLERANCE && wanted.none { same(it, d) } }
            .map { Violation("${it.kind.label} placed by no rule", it.span.start, it.kind) }

        // `"sleep" → "1h before bed" [-1h, 0] at l where it is possible`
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
            if (s.length > 0 && s.end < line.until && covered(hours, s) < s.length - TOLERANCE) out += Violation("1h before bed placed by no rule", s.start)
        }

        // No rule requires "sleep", and the app's scheduler places none: the nights are exactly those given.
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

        // `task >0% → "exhausting the eyes"`, and none of it where the eyes are 20 feet away
        val away = merge(line.sleeps + line.beforeBeds + line.looking + (line.breaks + line.begun + line.placed).map { it.span })
        for ((_, s) in line.eyeTasks) for (r in away) {
            val a = maxOf(s.start, r.start, line.now + 1)
            if (minOf(s.end, r.end, line.until) - a > TOLERANCE) out += Violation("a task needing the eyes where they rest", a)
        }
        return out.sortedBy { it.at }
    }
}
