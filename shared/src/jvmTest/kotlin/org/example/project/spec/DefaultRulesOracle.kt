package org.example.project.spec

/**
 * **An independent reading of `docs/scheduler/default_scheduler_rules.md`**: a judge of a line the app has drawn, never a
 * scheduler. It is fed what the calendar draws (the breaks, the periods, the plan) and checks each rule of the file as
 * written, line by line, with no code of the app's scheduler in it, so a rule the app got wrong cannot be got wrong the
 * same way here.
 *
 * It judges the FUTURE only, `[now, until)`: an interval behind the now line always satisfies the rules (the generated
 * script cannot change it, `consequences.md`). A rule's anchor in the past is not checked (the first break of each kind
 * ahead); each placement the rules derive from an anchor at or after `now` is.
 *
 * The readings the file leaves to interpretation, made explicit so the user can overrule them:
 *  - **Locked ahead**: the generated script places a no-screen period that is not a 20s break as "no computer unlocked"
 *    and "no phone unlocked" (`consequences.md`, and the or tie-breaker's leftmost operand). So a known no-screen period
 *    ahead (sleep, the hour before bed, a "no screen" period, a 5min or 15min break) is Locked; a 20s break is not
 *    (it is "not on computer" and "not on phone").
 *  - **"no screen"** is everything Locked plus the 20s breaks (`"20s break" → "not on computer" and "not on phone"`, which
 *    with the first rule's `↔` is "no screen").
 *  - **The chip at a screen** (`scheduler_requirements.md`, the mode rules): while a device is in use there is neither "no
 *    computer unlocked" nor "not on computer" at the chip — so no "no screen", whatever was laid ahead; only a 20s break
 *    (`"not on computer" … if a 20s break is at the chip`) may be there. So a line still at a screen when it reaches
 *    something Locked ahead is not in it, and `minimize "inactivity"` (the first goal) wants it on a task: the plan must
 *    name one for that line ([Line.lineRuns]) wherever a task can be (the account has one, [Line.anyTask]).
 *  - Positions are milliseconds; two positions within [TOLERANCE_MILLIS] are the same (the app works in whole seconds).
 */
internal object DefaultRulesOracle {
    const val TOLERANCE_MILLIS = 1_000L
    const val S20 = 20_000L
    const val MIN5 = 5 * 60_000L
    const val MIN15 = 15 * 60_000L
    const val MIN20 = 20 * 60_000L
    const val H1 = 60 * 60_000L
    const val H2 = 2 * H1

    /** A half-open stretch `[start, end)` of the line. */
    data class Span(val start: Long, val end: Long) {
        val length get() = end - start
        operator fun contains(x: Long) = start <= x && x < end
    }

    /** What the app draws over `[now, until)`. */
    class Line(
        val now: Long,
        val until: Long,
        val breaks20: List<Span>,
        val breaks5: List<Span>,
        val breaks15: List<Span>,
        /** Every other known no-screen period ahead, sleep and the hour before bed included. */
        val noScreenPeriods: List<Span>,
        val sleeps: List<Span>,
        val beforeBeds: List<Span>,
        /** Each planned run of a task: who, where, and whether the task may be in "no screen" (its tree rules). */
        val tasks: List<TaskRun> = emptyList(),
        /**
         * Where the plan names a task for a line still at a screen: every run drawn, and every stretch a run is held at the
         * line (absent from the drawing until the line gets there). Null: not read (a case about the breaks alone).
         */
        val lineRuns: List<Span>? = null,
        /** Whether the account has a task that could run at a screen at all (else inactivity is the only answer). */
        val anyTask: Boolean = false,
    )

    data class TaskRun(val title: String, val span: Span, val mayBeWithoutScreen: Boolean, val mayBeInSleep: Boolean)

    data class Violation(val rule: String, val atMillis: Long, val detail: String)

    fun merge(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.filter { it.end > it.start }.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && s.start <= last.end) out[out.size - 1] = Span(last.start, maxOf(last.end, s.end)) else out += s
        }
        return out
    }

    private fun near(a: Long, b: Long) = kotlin.math.abs(a - b) <= TOLERANCE_MILLIS

    fun check(line: Line): List<Violation> {
        val out = ArrayList<Violation>()
        val locked = merge(line.noScreenPeriods + line.sleeps + line.beforeBeds + line.breaks5 + line.breaks15)
        val noScreen = merge(locked + line.breaks20)
        // "Locked just before x": Locked on some (y, x).
        fun lockedJustBefore(x: Long) = locked.firstOrNull { it.start < x && x <= it.end }
        // A break the window shows whole: started at or after now, ended before until.
        fun whole(s: Span) = s.start >= line.now && s.end <= line.until

        // ---- `"20s break" → "20s break" on [l, l + 20s]` (and the 5min, 15min ones) --------------------------------
        for ((rule, list, d) in listOf(Triple("20s break lasts 20s", line.breaks20, S20), Triple("5min break lasts 5min", line.breaks5, MIN5), Triple("15min break lasts 15min", line.breaks15, MIN15))) {
            for (b in merge(list).filter(::whole)) if (!near(b.length, d)) out += Violation(rule, b.start, "drawn ${b.length / 1000} s long")
        }

        // ---- the 20s rule ---------------------------------------------------------------------------------------
        // `end of ("20s break" for ≥ 20s) and no ("20s break" for ≥ 20s) on (p, p + 20min] →
        //   let t = first x ≥ p + 20min for "20s break" from x where not Locked at x; "20s break" from t`
        run {
            val runs = merge(line.breaks20).filter { it.length >= S20 - TOLERANCE_MILLIS }
            fun expectedAfter(p: Long): Long {
                var x = p + MIN20
                while (true) x = locked.firstOrNull { x in it }?.end ?: return x
            }
            // The chain from the past: whatever its last anchor p ≤ now (`−∞` included, which places the first one right
            // of the chip, `consequences.md`), the next 20s break starts no later than the first x ≥ now + 20min that is
            // not Locked.
            val latest = expectedAfter(line.now)
            if (latest + S20 <= line.until && runs.none { it.start <= latest + TOLERANCE_MILLIS }) {
                out += Violation("20s break due (chain from the past)", latest, "no 20s break by ${clock(latest)}; first drawn: ${runs.firstOrNull()?.let { clock(it.start) } ?: "none in the window"}")
            }
            for ((k, b) in runs.withIndex()) {
                val p = b.end
                if (p < line.now) continue
                val next = runs.getOrNull(k + 1)
                if (next != null && next.start <= p + MIN20 + TOLERANCE_MILLIS) {
                    if (!near(next.start, expectedAfter(p))) {
                        out += Violation("20s break placed by no rule (reserved)", next.start, "${minutes(next.start - p)} min after the previous 20s break ended; the rule asks ${minutes(expectedAfter(p) - p)} min")
                    }
                    continue
                }
                val t = expectedAfter(p)
                if (t + S20 > line.until) continue
                if (next == null || !near(next.start, t)) {
                    out += Violation("20s break due at t", t, "20s break ended at ${clock(p)}; rule wants the next at ${clock(t)}, drawn ${next?.let { clock(it.start) } ?: "none"}")
                }
            }
        }

        // ---- the 5min rule --------------------------------------------------------------------------------------
        // `(end of ("5min break" for ≥ 5min) or end of ("no screen" for ≥ 15min)) and no (… or …) on (p, p + 1h] →
        //   let t = first x ≥ p + 1h for "5min break" from x;
        //   if Locked just before t then let u = first x ≥ l(Locked, t) …; if "15min break" at u then nothing else "5min break" from u
        //   else "5min break" from t`
        val expected5 = ArrayList<Long>()
        run {
            val qualifying = merge(merge(line.breaks5).filter { it.length >= MIN5 - TOLERANCE_MILLIS } + noScreen.filter { it.length >= MIN15 })
            // (each run of either kind is a stretch: their ends are the anchors)
            val anchors = (merge(line.breaks5).filter { it.length >= MIN5 - TOLERANCE_MILLIS } + noScreen.filter { it.length >= MIN15 }).map { it.end }.distinct().sorted()
            for (p in anchors) {
                if (p < line.now) continue
                // `no (…) on (p, p + 1h]` — a stretch that runs on past p (a 5min break inside a longer no-screen stretch
                // has no end at p) or starts in the window.
                // (A stretch starting AT p + 1h is the one this rule places there: the rule reads the line without it.)
                if (qualifying.any { it.end > p && it.start < p + H1 - TOLERANCE_MILLIS }) continue
                val t = p + H1
                val lock = lockedJustBefore(t)
                val at: Long? =
                    if (lock != null) {
                        val u = maxOf(lock.start, line.now)
                        if (line.breaks15.any { near(it.start, u) || u in it }) null else u
                    } else {
                        t
                    }
                if (at == null) continue
                if (at + MIN5 > line.until) continue
                expected5 += at
                if (line.breaks5.none { near(it.start, at) }) {
                    out += Violation("5min break due", at, "stretch ended at ${clock(p)}; rule wants a 5min break at ${clock(at)}${if (lock != null) " (rolled back to the lock starting ${clock(lock.start)})" else ""}; nearest drawn: ${nearest(line.breaks5, at)}")
                }
            }
            val firstAnchor = anchors.firstOrNull { it >= line.now }
            if (firstAnchor != null) {
                for (b in line.breaks5.filter { it.start > firstAnchor && it.end <= line.until }) {
                    if (expected5.none { near(it, b.start) }) out += Violation("5min break placed by no rule (reserved)", b.start, "drawn at ${clock(b.start)}")
                }
            }
        }

        // ---- the 15min rule -------------------------------------------------------------------------------------
        // `end of ("no screen" for ≥ 15min) and no ("no screen" for ≥ 15min) on (p, p + 2h] →
        //   let t = first x ≥ p + 2h for "15min break" from x;
        //   if Locked just before t then let u = first x ≥ l(Locked, t) …; "15min break" from u else "15min break" from t`
        run {
            val stretches = noScreen.filter { it.length >= MIN15 }
            val expected = ArrayList<Long>()
            for (s in stretches) {
                val p = s.end
                if (p < line.now) continue
                if (stretches.any { it.start > p && it.start < p + H2 - TOLERANCE_MILLIS }) continue
                val t = p + H2
                val lock = lockedJustBefore(t)
                val at = if (lock != null) maxOf(lock.start, line.now) else t
                if (at + MIN15 > line.until) continue
                expected += at
                if (line.breaks15.none { near(it.start, at) }) {
                    out += Violation("15min break due", at, "no-screen stretch ended at ${clock(p)}; rule wants a 15min break at ${clock(at)}${if (lock != null) " (rolled back to the lock starting ${clock(lock.start)})" else ""}; nearest drawn: ${nearest(line.breaks15, at)}")
                }
            }
            val first = stretches.firstOrNull { it.end >= line.now }?.end
            if (first != null) {
                for (b in line.breaks15.filter { it.start > first && it.end <= line.until }) {
                    if (expected.none { near(it, b.start) }) out += Violation("15min break placed by no rule (reserved)", b.start, "drawn at ${clock(b.start)}")
                }
            }
        }

        // ---- `"sleep" → "1h before bed" on [l − 1h, l) where possible`, and "1h before bed" is reserved ------------
        val sleeps = merge(line.sleeps)
        val bed = merge(line.beforeBeds)
        for (s in sleeps) {
            val want = Span(s.start - H1, s.start)
            if (want.start < line.now || s.start > line.until) continue
            val covered = bed.sumOf { maxOf(0L, minOf(it.end, want.end) - maxOf(it.start, want.start)) }
            if (covered < want.length - TOLERANCE_MILLIS) {
                out += Violation("1h before bed before sleep", want.start, "sleep at ${clock(s.start)}: only ${minutes(covered)} of 60 min before it is \"1h before bed\"")
            }
        }
        for (b in bed.filter { it.start >= line.now && it.end <= line.until }) {
            val own = sleeps.any { it.start >= b.end - TOLERANCE_MILLIS && it.start - H1 <= b.start + TOLERANCE_MILLIS }
            if (!own) out += Violation("1h before bed placed by no rule (reserved)", b.start, "${clock(b.start)}..${clock(b.end)} is not the hour before a sleep")
        }

        // ---- the tree rules: a task refused "no screen" (or sleep) is not planned in it ---------------------------
        for (r in line.tasks) {
            if (r.span.end <= line.now || r.span.start >= line.until) continue
            if (!r.mayBeWithoutScreen) {
                for (n in noScreen) {
                    val o = minOf(n.end, r.span.end) - maxOf(n.start, r.span.start)
                    if (o > TOLERANCE_MILLIS) out += Violation("task refused \"no screen\" planned in it", maxOf(n.start, r.span.start), "\"${r.title}\" ${clock(r.span.start)}..${clock(r.span.end)} overlaps no screen ${clock(n.start)}..${clock(n.end)} for ${o / 1000} s")
                }
            }
            if (!r.mayBeInSleep) {
                for (n in sleeps) {
                    val o = minOf(n.end, r.span.end) - maxOf(n.start, r.span.start)
                    if (o > TOLERANCE_MILLIS) out += Violation("task refused sleep planned in it", maxOf(n.start, r.span.start), "\"${r.title}\" overlaps sleep for ${o / 1000} s")
                }
            }
        }
        // ---- the chip at a screen: on a task, never in what was laid Locked ahead ---------------------------------
        val lineRuns = line.lineRuns
        if (lineRuns != null && line.anyTask) {
            val named = merge(lineRuns + line.breaks20)
            for (l in locked) {
                val span = Span(maxOf(l.start, line.now), minOf(l.end, line.until))
                if (span.length <= TOLERANCE_MILLIS) continue
                var x = span.start
                for (r in named) {
                    if (r.end <= x) continue
                    if (r.start >= span.end) break
                    if (r.start - x > TOLERANCE_MILLIS) {
                        out += Violation("a line at a screen with no task (inactivity at the chip)", x, "${clock(x)}..${clock(r.start)}: Locked ahead, and the plan names no task for a line still at a screen")
                    }
                    x = maxOf(x, r.end)
                    if (x >= span.end) break
                }
                if (span.end - x > TOLERANCE_MILLIS) {
                    out += Violation("a line at a screen with no task (inactivity at the chip)", x, "${clock(x)}..${clock(span.end)}: Locked ahead, and the plan names no task for a line still at a screen")
                }
            }
        }
        return out.sortedBy { it.atMillis }
    }

    private fun nearest(list: List<Span>, at: Long) = list.minByOrNull { kotlin.math.abs(it.start - at) }?.let { "${clock(it.start)} (${signedMinutes(it.start - at)} min)" } ?: "none"

    var zone: java.time.ZoneId = java.time.ZoneId.systemDefault()

    fun clock(ms: Long): String = java.time.format.DateTimeFormatter.ofPattern("EEE HH:mm:ss").format(java.time.Instant.ofEpochMilli(ms).atZone(zone))

    private fun minutes(ms: Long) = "%.1f".format(ms / 60_000.0)

    private fun signedMinutes(ms: Long) = "%+.1f".format(ms / 60_000.0)

    fun report(violations: List<Violation>, limitPerRule: Int = 6): String =
        if (violations.isEmpty()) "  every rule checked holds" else
        violations.groupBy { it.rule }.entries.joinToString("\n") { (rule, list) ->
            "  $rule: ${list.size}\n" + list.take(limitPerRule).joinToString("\n") { "    ${clock(it.atMillis)}  ${it.detail}" }
        }
}
