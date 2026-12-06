package org.example.project.spec

/**
 * **An independent reading of `docs/scheduler/default_scheduler_rules.md`**: a judge of a line the app has drawn, never a
 * scheduler. It is fed what the calendar draws (the breaks, the periods, the plan) and checks each rule of the file as
 * written, line by line, with no code of the app's scheduler in it, so a rule the app got wrong cannot be got wrong the
 * same way here.
 *
 * It judges the FUTURE only, `[now, until)`: an interval behind the now line always satisfies the rules (the generated
 * script cannot change it, `consequences.md`). Given the lived past ([Line.past]), a rule anchored behind the chip is
 * checked too — the first break of each kind ahead; without it, only the placements derived from anchors at or after
 * `now` are.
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
 *  - **A 5min or 15min break owed at a chip at a screen** (its t behind the chip, no break taken since): the chip at a
 *    screen has no "no screen", so the break is held at the line and taken where the line next leaves the screen — the
 *    first Locked stretch ahead (a 5min break owed with a 15min break there gives way to it).
 *  - **A rule reads the line without its own placement** (*"… without what is there only because of its own right side
 *    for this p, directly or through other rules"*): a left side is read without the break its anchor places, and a
 *    5min break is not cancelled by a 15min break that was rolled back into that very 5min break.
 *  - **The windows are closed at their right end**, `(p, p + 1h]`: a stretch of 15 minutes of "no screen" starting
 *    exactly at t (the night at 22:00 for a due at 22:00) is in the window, so nothing is due.
 *  - **The chip at a screen is not Locked**, whatever was laid around it: the lived stretch of "no screen" ends at the
 *    chip, unless a break running at the chip carries it on into what is laid ahead.
 *  - **A due behind the chip** was answered in the lived past (not judged) when, since its anchor, a break of its kind
 *    started (or a 15min one, for a 5min due) or a stretch ended or lived 15 minutes; otherwise it is owed (above).
 *  - **A break running at the chip is on the line whole** (the line runs from −∞, its past included): a 20s break
 *    started 6 s before the chip is one 20 s break, so its end anchors the next due — not now ([DrawnLine] hands it in
 *    with its real start; 2026-12-06, `specCheck` judged the next 20s break 14 s late against now + 20 min).
 *  - **"can be chosen" against the user's edits** (R42: *"first x … for R"* takes only an R that *"can be chosen"*,
 *    *"without removing what a generated script must not remove"*, R78: what the user added): a break of a label cannot
 *    start where it would overlap a run the user placed of a task whose tree rules refuse that break
 *    ([TaskRun.refuses]: `task >0% → no "no screen"`, or no break of that kind); the first x moves past the run. The
 *    app's own "no task in a 5min break's first minute" is not in `docs/scheduler/` and is not read here.
 *  - **A 15min break moved to p removes any 5min break at p** (C13): where a 5min break moved past a block the user
 *    placed lands on a 15min break moved there — past that block too, or rolled back to the lock that starts at its end —
 *    the 5min rule's `"5min break" from t` gives way to it, as its Locked branch does.
 *  - **"where possible" against the user's edits** (same sentences): `"sleep" → "1h before bed" on [l − 1h, l) where
 *    possible` asks the hour only where no run the user placed refuses it ([TaskRun.mayBeBeforeBed], or "no screen",
 *    which the hour implies). A night a user's run is placed in gives way to it (R96: *"edits from the user win over
 *    what is on the line"*; `task >0% → no "no screen"` and `"sleep" → "no screen"`): each stretch of "sleep" is read
 *    as it is drawn, so where a night resumes after the run is a left edge `l` with its own hour before it.
 *  - **A period removed** (`calendar_requirements.md`: removing B places "x -> no B", which the generated script can't
 *    remove) is a user's edit like a run refusing B: nothing of B's kind is laid in x, nor, where B is "no screen",
 *    anything implying it (the 20s break is "not on computer", not "no screen": a "no screen" removal does not refuse
 *    it). A break that cannot be chosen there moves past x, and its rule, fired at its own p, still places it there
 *    even if a later stretch ends inside x — each p is read on its own.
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
        /**
         * The line behind the chip, when it is known (a lived case): the anchors of the first break of each kind ahead.
         * Null: only the anchors at or after `now` are read.
         */
        val past: Past? = null,
        /**
         * `calendar_requirements.md`: the periods "x -> no B" the user's removals placed, each with the task B it refuses
         * (its id, as [TaskRun.taskId]).
         */
        val removals: List<Pair<String, Span>> = emptyList(),
        /**
         * Where no task of the plan may run at all (a removal "x -> no B" of the one task there is): `minimize
         * "inactivity"` is reached as much as possible, and there it cannot be — no task is asked of the line there.
         */
        val nobody: List<Span> = emptyList(),
        /**
         * `calendar_requirements.md` for a PERIOD B removed: the periods "x -> no B", each with the kind B it refuses
         * ("no screen", "sleep", "1h before bed" — the app's `before bed` —, or a break's kind: "20s break", "5min
         * break", "15min break").
         */
        val periodRemovals: List<Pair<String, Span>> = emptyList(),
    )

    /**
     * What the line held behind the chip from [from]: the stretches Locked by the mode rules (every device locked) and the
     * breaks taken. Before [from] is the start state, Locked on (−∞, [from]) — so give it as one span in [locked].
     */
    class Past(val from: Long, val locked: List<Span>, val breaks20: List<Span>, val breaks5: List<Span>, val breaks15: List<Span>)

    /**
     * A run of a task: who, where, its task's tree rules ([mayBeWithoutScreen], [mayBeInSleep], the break labels it
     * [refuses]), and whether the user placed it ([byUser]) — what a generated script must not remove (R78).
     */
    data class TaskRun(
        val title: String,
        val span: Span,
        val mayBeWithoutScreen: Boolean,
        val mayBeInSleep: Boolean,
        val byUser: Boolean = false,
        val taskId: String = "",
        val mayBeBeforeBed: Boolean = mayBeWithoutScreen,
        val refuses: Set<String> = emptySet(),
    )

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
        val past = line.past
        // Ahead of the chip: what the calendar draws (every known no-screen period is Locked, the header's reading).
        val locked = merge(line.noScreenPeriods + line.sleeps + line.beforeBeds + line.breaks5 + line.breaks15)
        val noScreen = merge(locked + line.breaks20)
        // The whole line the rules read: the lived past (when given) and the drawing ahead.
        val all20 = merge((past?.breaks20 ?: emptyList()) + line.breaks20)
        val all5 = merge((past?.breaks5 ?: emptyList()) + line.breaks5)
        val all15 = merge((past?.breaks15 ?: emptyList()) + line.breaks15)
        // The chip is at a screen ([DrawnLine]): a period laid around it is Locked only right of it, so the stretch lived
        // behind the chip ends there.
        // (a period laid from the chip's own instant too; a break drawn from it is the chip's — the line enters it there)
        fun clipped(spans: List<Span>) = spans.mapNotNull { if (it.start > line.now) it else Span(line.now + 1, it.end).takeIf { s -> s.end > s.start } }
        fun clippedPeriods(breaks: List<Span>) =
            merge(clipped(merge(line.noScreenPeriods + line.sleeps + line.beforeBeds)) + breaks)
        val lockedAll = merge(clippedPeriods(line.breaks5 + line.breaks15) + (past?.let { it.locked + it.breaks5 + it.breaks15 } ?: emptyList()))
        val noScreenAll = merge(lockedAll + all20)
        // `"The rules hold all at once: a rule reads the line … without what is there only because of its own right side
        // for this p"`: "no screen" without the break [own] drawn ahead (the one a rule places for the anchor it reads).
        fun noScreenWithout(own: Span?, vararg also: Span): List<Span> =
            if (own == null) noScreenAll else
            merge(
                clippedPeriods((line.breaks5 + line.breaks15).filter { it != own && it !in also }) +
                    (past?.let { it.locked + it.breaks5 + it.breaks15 } ?: emptyList()) + all20,
            )
        // "Locked just before x": Locked on some (y, x).
        fun lockedJustBefore(x: Long) = lockedAll.firstOrNull { it.start < x && x <= it.end }
        // Where a line at a screen at the chip next leaves it (the first Locked stretch ahead): a 5min or 15min break owed
        // at the chip is held at the line until there (the header's reading of the mode rules at the chip).
        fun leavesTheScreen() = locked.firstOrNull { it.end > line.now }?.let { maxOf(it.start, line.now) }
        // A stretch after the anchor [p] that has answered a due behind the chip: ended there, or lived 15 minutes there.
        fun answers(s: Span, p: Long) = s.end > p && s.start < line.now && (s.end <= line.now || line.now - maxOf(s.start, p) >= MIN15)
        // A break the window shows whole: started at or after now, ended before until.
        fun whole(s: Span) = s.start >= line.now && s.end <= line.until
        // R42's "can be chosen", against the user's edits (the header): the first y ≥ x where a break of [label], [d] long,
        // overlaps no run the user placed of a task refusing it.
        // A removal "x -> no B" of a period of a break's kind, or of "no screen" (which the 5min and 15min breaks imply),
        // is a user's edit the break cannot be chosen in either: read as a run the user placed refusing those labels.
        val removalRuns = line.periodRemovals.mapNotNull { (refused, x) ->
            val labels = listOf("20s", "5min", "15min").filter { refused == "$it break" || (refused == "no screen" && it != "20s") }.toSet()
            labels.takeIf { it.isNotEmpty() }?.let { TaskRun("no $refused", x, mayBeWithoutScreen = true, mayBeInSleep = true, byUser = true, refuses = it) }
        }
        val userRuns = line.tasks.filter { it.byUser && it.refuses.isNotEmpty() } + removalRuns
        fun chosenFrom(label: String, d: Long, x: Long): Long {
            var y = x
            while (true) y = userRuns.firstOrNull { label in it.refuses && it.span.start < y + d && y < it.span.end }?.span?.end ?: return y
        }

        // ---- `"20s break" → "20s break" on [l, l + 20s]` (and the 5min, 15min ones) --------------------------------
        for ((rule, list, d) in listOf(Triple("20s break lasts 20s", line.breaks20, S20), Triple("5min break lasts 5min", line.breaks5, MIN5), Triple("15min break lasts 15min", line.breaks15, MIN15))) {
            for (b in merge(list).filter(::whole)) if (!near(b.length, d)) out += Violation(rule, b.start, "drawn ${b.length / 1000} s long")
        }

        // ---- the 20s rule ---------------------------------------------------------------------------------------
        // `(−∞ or end of ("20s break" for ≥ 20s)) and no ("20s break" for ≥ 20s) on (p, p + 20min] →
        //   let t = first x ≥ p + 20min for "20s break" from x where not Locked at x; "20s break" from t`
        run {
            val runs = all20.filter { it.length >= S20 - TOLERANCE_MILLIS }
            fun expectedAfter(p: Long): Long {
                var x = p + MIN20
                // (the chip is at a screen: not Locked, whatever was laid around it — the header's reading), and where the
                // break can be chosen (R42)
                while (true) {
                    val y = chosenFrom("20s", S20, lockedAll.firstOrNull { x in it && x != line.now }?.end ?: x)
                    if (y == x) return x
                    x = y
                }
            }
            // The chain from the past: whatever its last anchor p ≤ now (`−∞` included, which places the first one right
            // of the chip, `consequences.md`), the next 20s break starts no later than the first x ≥ now + 20min that is
            // not Locked.
            val latest = expectedAfter(line.now)
            if (latest + S20 <= line.until && runs.none { it.end > line.now && it.start <= latest + TOLERANCE_MILLIS }) {
                out += Violation("20s break due (chain from the past)", latest, "no 20s break by ${clock(latest)}; first drawn: ${line.breaks20.firstOrNull()?.let { clock(it.start) } ?: "none in the window"}")
            }
            // With the past known, the first anchor is the last 20s break behind the chip, or −∞ before the lived past.
            val anchors: List<Long?> = (if (past != null) listOf<Long?>(null) else emptyList()) + runs.map { it.end }
            for (p in anchors) {
                if (p != null && p < line.now && runs.any { it.end > p && it.end <= line.now }) continue
                val next = runs.firstOrNull { p == null || it.start >= p }
                if (next != null && next.end <= line.now) continue // placed in the lived past: it answered for itself
                // (−∞: the first x not Locked, from the start of the lived past)
                val due = if (p == null) expectedAfter(past!!.from - MIN20) else expectedAfter(p)
                // A due behind the chip is placed at its right (`consequences.md`): the chip is not Locked, it is at a screen.
                val t = if (next != null && next.start < line.now) due else maxOf(due, line.now)
                if (p != null && next != null && next.start <= p + MIN20 + TOLERANCE_MILLIS) {
                    if (!near(next.start, t)) {
                        out += Violation("20s break placed by no rule (reserved)", next.start, "${minutes(next.start - p)} min after the previous 20s break ended; the rule asks ${minutes(t - p)} min")
                    }
                    continue
                }
                if (t + S20 > line.until) continue
                if (next == null || !near(next.start, t)) {
                    out += Violation("20s break due at t", t, "${p?.let { "20s break ended at ${clock(it)}" } ?: "i = −∞"}; rule wants the next at ${clock(t)}, drawn ${next?.let { clock(it.start) } ?: "none"}")
                }
            }
        }

        // (the 15min rule first: the 5min rule's `if "15min break" at u` reads what it places)
        val throughFive = ArrayList<Long>()
        // C13: *"A 15min break moved to p removes any 5min break at p"* — the 15min breaks a user's block moved to its end.
        val moved15 = ArrayList<Long>()
        val judged15 = ArrayList<Long>()
        // ---- the 15min rule -------------------------------------------------------------------------------------
        // `end of ("no screen" for ≥ 15min) and no ("no screen" for ≥ 15min) on (p, p + 2h] →
        //   let t = first x ≥ p + 2h for "15min break" from x;
        //   if Locked just before t then let u = first x ≥ l(Locked, t) …; "15min break" from u else "15min break" from t`
        run {
            val stretches = noScreenAll.filter { it.length >= MIN15 }
            val expected = ArrayList<Long>()
            for (s in stretches) {
                val p = s.end
                if (p < line.now && past == null) continue
                val t = if (p + H2 < line.now) p + H2 else chosenFrom("15min", MIN15, p + H2)
                val lock = if (t < line.now) null else lockedJustBefore(t)
                val at = chosenFrom("15min", MIN15, if (t < line.now) leavesTheScreen() ?: continue else if (lock != null) maxOf(lock.start, line.now) else t)
                // The left side, read without the break this anchor places ([noScreenWithout]).
                val own = line.breaks15.firstOrNull { near(it.start, at) }
                val sw = if (own == null) stretches else noScreenWithout(own).filter { it.length >= MIN15 }
                if (sw.any { it.start > p && it.start <= p + H2 }) continue
                if (t < line.now && (sw.any { answers(it, p) } || all15.any { it.start > p && it.start < line.now })) continue
                if (at + MIN15 > line.until) continue
                expected += at
                judged15 += at
                // A 15min break rolled back into a 5min break is there through that 5min break: the 5min rule reads the line
                // without it (`… without what is there only because of its own right side …, directly or through other rules`).
                if (lock != null && line.breaks5.any { near(it.start, lock.start) }) throughFive += at
                // C13 reads any move: past a user's run that refuses it, or rolled back to a lock (not one into a 5min break,
                // which is there through that very break).
                else if (t >= line.now && !near(at, p + H2)) moved15 += at
                if (line.breaks15.none { near(it.start, at) }) {
                    out += Violation("15min break due", at, "no-screen stretch ended at ${clock(p)}; rule wants a 15min break at ${clock(at)}${if (t < line.now) " (owed since ${clock(t)}, held at the line)" else if (lock != null) " (rolled back to the lock starting ${clock(lock.start)})" else ""}; nearest drawn: ${nearest(line.breaks15, at)}")
                }
            }
            val first = if (past != null) stretches.lastOrNull { it.end <= line.now }?.end ?: past.from else stretches.firstOrNull { it.end >= line.now }?.end
            if (first != null) {
                for (b in line.breaks15.filter { it.start > first && it.start >= line.now && it.end <= line.until }) {
                    if (expected.none { near(it, b.start) }) out += Violation("15min break placed by no rule (reserved)", b.start, "drawn at ${clock(b.start)}")
                }
            }
        }
        // ---- the 5min rule --------------------------------------------------------------------------------------
        // `(end of ("5min break" for ≥ 5min) or end of ("no screen" for ≥ 15min)) and no (… or …) on (p, p + 1h] →
        //   let t = first x ≥ p + 1h for "5min break" from x;
        //   if Locked just before t then let u = first x ≥ l(Locked, t) …; if "15min break" at u then nothing else "5min break" from u
        //   else "5min break" from t`
        val expected5 = ArrayList<Long>()
        // `if "15min break" at u then nothing` — one there through the 5min break at u itself is not read.
        fun cancels(u: Long) = all15.any { (near(it.start, u) || u in it) && throughFive.none { x -> near(x, it.start) && near(x, u) } }
        run {
            val runs5 = all5.filter { it.length >= MIN5 - TOLERANCE_MILLIS }
            val qualifying = merge(runs5 + noScreenAll.filter { it.length >= MIN15 })
            // (each run of either kind is a stretch: their ends are the anchors)
            val anchors = (runs5 + noScreenAll.filter { it.length >= MIN15 }).map { it.end }.distinct().sorted()
            for (p in anchors) {
                if (p < line.now && past == null) continue
                val t = if (p + H1 < line.now) p + H1 else chosenFrom("5min", MIN5, p + H1)
                val at: Long? =
                    if (t < line.now) {
                        // Owed at a chip at a screen since t: held at the line, taken where the line leaves the screen.
                        val u = chosenFrom("5min", MIN5, leavesTheScreen() ?: continue)
                        if (cancels(u)) null else u
                    } else {
                        val lock = lockedJustBefore(t)
                        if (lock != null) {
                            val u = chosenFrom("5min", MIN5, maxOf(lock.start, line.now))
                            if (cancels(u)) null else u
                        } else {
                            // C13: a 5min break moved to t gives way to a 15min break moved there (a 15min break moved to
                            // p removes any 5min break at p).
                            // (one whose anchor is behind the window the line starts at is not judged here: a drawn one
                            // starting where a run that refuses it ends was moved there all the same)
                            val moved = !near(t, p + H1)
                            val fifteen = moved15.any { m -> near(m, t) } ||
                                (line.breaks15.any { near(it.start, t) } && judged15.none { near(it, t) } &&
                                    userRuns.any { "15min" in it.refuses && near(it.span.end, t) })
                            t.takeUnless { moved && fifteen }
                        }
                    }
                if (at == null) continue
                // The left side, read without the break this anchor places ([noScreenWithout]):
                val own = line.breaks5.firstOrNull { near(it.start, at) }
                // (and without a 15min break rolled back into this very 5min break: it is there only because of it)
                val through = line.breaks15.filter { b -> near(b.start, at) && throughFive.any { near(it, b.start) } }.toTypedArray()
                val q = if (own == null) qualifying else merge(runs5.filter { it != own } + noScreenWithout(own, *through).filter { it.length >= MIN15 })
                // `no (…) on (p, p + 1h]` — a stretch that runs on past p (a 5min break inside a longer no-screen stretch
                // has no end at p) or starts in the window.
                if (q.any { it.end > p && it.start <= p + H1 }) continue
                // A due behind the chip that a stretch after it answered (a held break taken, a lock: its end is a later
                // anchor, or one that has lived 15 minutes behind the chip) was met in the lived past, which is not judged;
                // only one nothing has answered since is owed.
                // (a 5min break taken since, or a 15min one, which a 5min break gives way to, answers it too)
                if (t < line.now && (q.any { answers(it, p) } || (all5 + all15).any { it.start > p && it.start < line.now })) continue
                if (at + MIN5 > line.until) continue
                expected5 += at
                if (line.breaks5.none { near(it.start, at) }) {
                    out += Violation("5min break due", at, "stretch ended at ${clock(p)}; rule wants a 5min break at ${clock(at)}${if (t < line.now) " (owed since ${clock(t)}, held at the line)" else if (lockedJustBefore(t) != null) " (rolled back to the lock starting ${clock(lockedJustBefore(t)!!.start)})" else ""}; nearest drawn: ${nearest(line.breaks5, at)}")
                }
            }
            val firstAnchor = if (past != null) anchors.lastOrNull { it <= line.now } ?: past.from else anchors.firstOrNull { it >= line.now }
            if (firstAnchor != null) {
                for (b in line.breaks5.filter { it.start > firstAnchor && it.start >= line.now && it.end <= line.until }) {
                    if (expected5.none { near(it, b.start) }) out += Violation("5min break placed by no rule (reserved)", b.start, "drawn at ${clock(b.start)}")
                }
            }
        }

        // ---- `"sleep" → "1h before bed" on [l − 1h, l) where possible`, and "1h before bed" is reserved ------------
        val sleeps = merge(line.sleeps)
        val bed = merge(line.beforeBeds)
        // Where the hour cannot be chosen: a run the user placed that refuses it.
        val noHour = merge(
            line.tasks.filter { it.byUser && (!it.mayBeBeforeBed || !it.mayBeWithoutScreen) }.map { it.span } +
                line.periodRemovals.filter { it.first == "before bed" || it.first == "no screen" }.map { it.second },
        )
        for (s in sleeps) {
            val want = Span(s.start - H1, s.start)
            if (want.start < line.now || s.start > line.until) continue
            val covered = bed.sumOf { maxOf(0L, minOf(it.end, want.end) - maxOf(it.start, want.start)) }
            val impossible = noHour.sumOf { maxOf(0L, minOf(it.end, want.end) - maxOf(it.start, want.start)) }
            if (covered < want.length - impossible - TOLERANCE_MILLIS) {
                out += Violation("1h before bed before sleep", want.start, "sleep at ${clock(s.start)}: only ${minutes(covered)} of 60 min before it is \"1h before bed\"")
            }
        }
        // (one ending at the window's end: its sleep, if any, is beyond the window)
        // (the hours of two stretches of one night — before it, and before where it resumes after a user's run — may
        // touch: each part of a drawn hour must be the hour before some stretch's start)
        val hours = merge(sleeps.map { Span(it.start - H1, it.start) })
        for (b in bed.filter { it.start >= line.now && it.end < line.until - TOLERANCE_MILLIS }) {
            val own = hours.any { it.start <= b.start + TOLERANCE_MILLIS && b.end <= it.end + TOLERANCE_MILLIS }
            if (!own) out += Violation("1h before bed placed by no rule (reserved)", b.start, "${clock(b.start)}..${clock(b.end)} is not the hour before a sleep")
        }

        // ---- `calendar_requirements.md`: "x -> no B" — B is nowhere in a period the user's removal placed ----------
        for ((refused, x) in line.removals) {
            for (r in line.tasks.filter { it.taskId == refused }) {
                val o = minOf(x.end, r.span.end, line.until) - maxOf(x.start, r.span.start, line.now)
                if (o > TOLERANCE_MILLIS) out += Violation("a removed task laid again (x -> no B)", maxOf(x.start, r.span.start), "\"${r.title}\" ${clock(r.span.start)}..${clock(r.span.end)} overlaps its removal ${clock(x.start)}..${clock(x.end)}")
            }
        }

        // ---- `calendar_requirements.md` for a period: "x -> no B" — nothing of B's kind is laid in x, and where B is
        // "no screen", nothing that implies it either ("sleep", "1h before bed", "5min break", "15min break" → "no screen").
        for ((refused, x) in line.periodRemovals) {
            val laid = buildList {
                if (refused == "sleep" || refused == "no screen") addAll(sleeps.map { "sleep" to it })
                if (refused == "before bed" || refused == "no screen") addAll(merge(line.beforeBeds).map { "1h before bed" to it })
                if (refused == "5min break" || refused == "no screen") addAll(merge(line.breaks5).map { "5min break" to it })
                if (refused == "15min break" || refused == "no screen") addAll(merge(line.breaks15).map { "15min break" to it })
                if (refused == "20s break") addAll(merge(line.breaks20).map { "20s break" to it })
            }
            for ((what, b) in laid) {
                val o = minOf(x.end, b.end, line.until) - maxOf(x.start, b.start, line.now)
                if (o > TOLERANCE_MILLIS) out += Violation("a removed period laid again (x -> no B)", maxOf(x.start, b.start), "$what ${clock(b.start)}..${clock(b.end)} overlaps the removal of \"$refused\" ${clock(x.start)}..${clock(x.end)}")
            }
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
            val named = merge(lineRuns + all20 + line.nobody)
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
