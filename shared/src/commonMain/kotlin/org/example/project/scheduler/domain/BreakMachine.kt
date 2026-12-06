package org.example.project.scheduler.domain

import kotlinx.serialization.Serializable
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec

/**
 * `docs/scheduler/default_scheduler_rules.md` § *screen break constraints* — **the three screen breaks as a forward state
 * machine**, the ONE place their rules are applied. The runtime drives it with the now-line (and the mode edges and the
 * history rewrites); every question about where the breaks fall AHEAD of the line — the plan's obstacles, the calendar,
 * the pause cue's published windows — runs the same step function forward from the state the line is in ([predict]).
 * Nothing here walks the timeline from an origin; every transition is armed at an instant the state already names
 * ([nextEventMillis]).
 *
 * ### The rules, as the machine applies them (rewritten 2026-11-29 to the rules file, word for word)
 * - *"The three screen breaks induce 'no screen'"*: a break the line is in is part of the line's stretch of "no screen"
 *   ([State.stretchStart]); a line at a screen inside one is covered ([effectiveMode]).
 * - **A break comes after its intervals `i`, and after nothing else** (*"the three screen breaks … can't be placed by
 *   the scheduler outside of those rules"*). The `i` of each label:
 *   - of the 20s break: every 20s break — 20 minutes after it ([Spec.cadenceMillis] of the 20s break);
 *   - of the 5min break: every 5min break, and every 15 minutes of continuous "no screen" — an hour after it;
 *   - of the 15min break: every 15 minutes of continuous "no screen" — two hours after it.
 *   A stretch of "no screen" is an `i` once it has ended ([endStretch]); a 15min break is one by itself.
 *   **ONE break for all the past `i`** (user, 2026-11-29: *"there is only one 5min break added by the scheduler for all
 *   the past anchors, and the next one has this added 5min break as the anchor"*): t is at least the gap after every
 *   one of them, so after the latest — each label holds ONE due ([State.dues]), the latest `i` plus its gap. Read as
 *   one break per `i`, the 5min breaks multiply until they fill most of the day (measured: 155 a day at a screen).
 *   The 20s break's `i` is also −∞ (*"i is -infinity or …"*): with no 20s break known, one is due at the line
 *   (`historyDues`). And the start state is every device locked on (−∞, +∞): with no record at all, the line before
 *   its first moment is one stretch of "no screen" from −∞ ([START_OF_LINE], `SchedulerDomain.startedMachine`).
 * - *"t is from the right as close as possible to i … and to the 'now line' chip"*: a due is taken at `max(due, line)`.
 *   Breaks of different labels may overlap (an element type cannot be present twice at one position, two types can):
 *   there is no chain rule any more, a 5min and a 15min break due at one instant both start there. A due falling while
 *   a break of its own label is running, or at its very end, is met by that break — the same element at the same
 *   positions, it cannot appear there twice.
 * - The 20s break *"verifies not ('all computer shut' and 'all phone shut')"*: mode 2 is every device locked, so a 20s
 *   break due there is held at the line ([State.drag], `]line; line + 20s]`) and taken where the mode leaves 2. A 5min or
 *   a 15min break is Locked too (user 2026-12-05): a 20s break due inside one falls due where it ends ([decide]).
 * - *"Check to roll back"* (5 and 15 minute breaks, once, [decide]): if L ("no computer unlocked" and "no phone
 *   unlocked") is just before t (a lock starting exactly at t leaves the break at t), the break's first position p is
 *   `max(start of that period, line)`, and nothing is checked again there. A 5min break is then cancelled only if a
 *   15min break is at p ([fifteenAt]); one that is still locked just before p (the lock started behind the chip: a 5min
 *   break falling due while already locked) is NOT cancelled — it starts at the line, the now line excluded from it
 *   (`"5min break" from u and no "5min break" at chip`). The periods are the known
 *   no-screen periods ahead ([chainsOf]) and a mode-2 stretch of the line; one a line at a screen is inside gave way
 *   ([lockAt]). Every due of the label falling in one period is met by the period's one break of it ([State.taken]).
 * - The left side, `no ("no screen" for ≥ 15min) on (i, i + gap)`: a pose due in a lock of 15 minutes or more that
 *   started inside the window is not placed — its own end anchors the next due.
 * - A 5min or 15min break falling due at a line at a screen is held at the line ([Event.Owed], [State.moreDrags]): the
 *   mode rules at the chip win, and in mode 1 the chip has no "no screen". Where the line leaves the screen it is taken
 *   there ([takeHeldPoses]); a held 5min break is cancelled by a held 15min one. Only under [Policy.HOLD] (the line's
 *   walk); the plan's probable path ([Policy.TAKE_POSES]) takes each pose where it falls.
 *
 * - *"first x … for R"* takes only an R that **can be chosen** (`scheduler_requirements.md` R42, written 2026-12-03:
 *   *"without removing what a generated script must not remove"*, R78: what the user added): a break never starts where
 *   it would overlap a block the user placed of a task that refuses it ([Spec.refused], [chosenFrom]) — t, the 20s
 *   break's skip past the breaks it is in, the roll back's `u` and a held break taken at the line all move past the
 *   block. A 5min break cancelled by a 15min break AHEAD of the line stays pending until the line gets there: that 15min
 *   break may still place nothing ([decide]).
 *
 * ### What it is not
 * It reads no task the plan laid and no emptiness. The environment it reads is the no-screen periods ([chainsOf]), for
 * the pull, and the blocks the user placed that refuse a break ([Spec.refused]); the line's own cover is the state.
 */
object BreakMachine {

    /** −∞ on the line, kept far enough from [Long.MIN_VALUE] that a length or a gap added to it cannot overflow. */
    const val START_OF_LINE: Long = Long.MIN_VALUE / 4

    /** Runaway guard for [fire], whose every transition consumes a due or an end at one instant. */
    private const val MAX_STEPS = 100_000

    /** A break the line is inside: banked the moment it starts, ended at [endMillis]. */
    @Serializable
    data class Active(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        /** Kept for rows an older build wrote (its chain rule); always `[label]` now. */
        val members: List<String> = listOf(label),
        /** Entered by a line at a screen: the line is in mode 3 until it ends. */
        val held: Boolean = false,
        /** A "Look away now" the app is conducting: recorded as its own panel, so it is never banked. */
        val conducted: Boolean = false,
        /** One the user placed ([Spec.placed]): their period, drawn and synced as such, so it is never banked. */
        val byUser: Boolean = false,
    )

    /** The 20s break a mode-2 line holds at itself: `]now line; now line + d]`, due since [dueMillis]. */
    @Serializable
    data class Drag(val label: String, val dueMillis: Long, val members: List<String> = listOf(label))

    /**
     * A break the user dragged ahead of the line, as builds before 2026-12-06 kept it on this device's machine. Read no
     * more — a dragged break is now the user's synced period of its kind ([Spec.placed]); kept so an older row decodes.
     */
    @Serializable
    data class HandPlaced(val label: String, val fromMillis: Long, val toMillis: Long)

    /**
     * The machine at the instant [atMillis] of the line. Persisted with the banked record ([FrozenScreenBreaks.machine]),
     * so a restart continues from it.
     */
    @Serializable
    data class State(
        val atMillis: Long,
        /** The mode the devices report ([effectiveMode] adds the break the line is in). */
        val baseMode: Int,
        /**
         * Per label: the earliest pending due ([dues]'s first), written for the diagnostics. A row written before
         * [dues] existed holds its single bar here, read as that label's one due ([duesOf]).
         */
        val bars: Map<String, Long> = emptyMap(),
        /** The first of the breaks the line is in ([others] holds the rest: breaks of different labels may overlap). */
        val active: Active? = null,
        val drag: Drag? = null,
        /** Start of the stretch of "no screen" the line is in, or null while the line is at a screen. */
        val stretchStart: Long? = null,
        /** Per label: the start of the all-shut period that has its break of that label. */
        val taken: Map<String, Long> = emptyMap(),
        /** The last stretch the line was covered for: a stretch resumed at its end is the same one. */
        val lastStretchStart: Long? = null,
        val lastStretchEnd: Long? = null,
        /** Read no more ([HandPlaced]); kept so an older row decodes. */
        val placed: List<HandPlaced> = emptyList(),
        /** Per label: its one due — the latest `i` plus its gap — while no break has met it. Null in a row an older build wrote. */
        val dues: Map<String, List<Long>>? = null,
        /** The breaks the line is in besides [active]. */
        val others: List<Active> = emptyList(),
        /** The breaks held at the line besides [drag] (a line at a screen may owe a 5min and a 15min break at once). */
        val moreDrags: List<Drag> = emptyList(),
    )

    /** What happened as the line moved: the runtime banks and announces from these. */
    sealed interface Event {
        val atMillis: Long

        /** A break started at the line: banked whole, from its start. */
        data class Started(
            val label: String,
            val startMillis: Long,
            val endMillis: Long,
            val conducted: Boolean = false,
            /** It was held at the line ([Owed]) until the line left the screen: it was announced when it fell due. */
            val fromDrag: Boolean = false,
            /** The user placed it ([Spec.placed]): their period, never banked nor drawn as the machine's. */
            val byUser: Boolean = false,
        ) : Event {
            override val atMillis: Long get() = startMillis
        }

        /**
         * A 5min or a 15min break fell due at a line at a screen: it is held at the line (`]line; line + d]`) — the mode
         * rules put no "no screen" at the chip while a device is in use — until the line leaves the screen.
         */
        data class Owed(val label: String, val dueMillis: Long) : Event {
            override val atMillis: Long get() = dueMillis
        }

        /** A break the line was in ended. */
        data class Ended(val label: String, val startMillis: Long, val endMillis: Long, val conducted: Boolean = false) : Event {
            override val atMillis: Long get() = endMillis
        }
    }

    /**
     * How a pose (a 5min or a 15min break) falling due at a line at a screen is met: [HOLD] — the line itself — holds it
     * at the line ([Event.Owed]: the mode rules put no "no screen" at the chip while a device is in use); [TAKE_POSES] —
     * the PROBABLE path the plan is built around ([predictExpected]) — takes it where it falls, the user expected to.
     */
    enum class Policy { HOLD, TAKE_POSES }

    /** Every break held at the line: [State.drag] and [State.moreDrags]. */
    fun dragsOf(state: State): List<Drag> = if (state.moreDrags.isEmpty()) listOfNotNull(state.drag) else listOfNotNull(state.drag) + state.moreDrags

    private fun State.withDrags(drags: List<Drag>): State = copy(drag = drags.firstOrNull(), moreDrags = drags.drop(1))

    /** Whether [label] is held at the line. */
    private fun dragged(state: State, label: String): Boolean = state.drag?.label == label || state.moreDrags.any { it.label == label }

    /** The pending dues of each label ([State.dues], or an older row's single bar). */
    fun duesOf(state: State): Map<String, List<Long>> =
        (state.dues ?: state.bars.filterValues { it != Long.MIN_VALUE && it != Long.MAX_VALUE }.mapValues { listOf(it.value) })
            .mapValues { (_, v) -> listOfNotNull(v.maxOrNull()) }.filterValues { it.isNotEmpty() }

    /** Every break the line is in. */
    fun activesOf(state: State): List<Active> = if (state.active == null) state.others else listOf(state.active) + state.others

    private fun State.withActives(list: List<Active>): State {
        val sorted = list.sortedWith(compareBy<Active>({ it.startMillis }, { it.label }))
        return copy(active = sorted.firstOrNull(), others = sorted.drop(1))
    }

    private fun State.withDues(d: Map<String, List<Long>>): State {
        // One break for all the past `i`: the latest one's due (a list for the persisted shape, never longer than one).
        val clean = d.mapValues { (_, v) -> listOfNotNull(v.maxOrNull()) }.filterValues { it.isNotEmpty() }
        return copy(dues = clean, bars = clean.mapValues { it.value.first() })
    }

    private fun State.addDue(label: String, at: Long, byLabel: Map<String, Spec>): State {
        if (label !in byLabel) return this
        val d = duesOf(this)
        return withDues(d + (label to (d[label].orEmpty() + at)))
    }

    /** The machine at a line with no history and no anchor: the caller adds what history and the start state make. */
    fun initial(atMillis: Long, specs: List<Spec>, baseMode: Int = MODE_AT_SCREEN): State =
        State(
            atMillis = atMillis,
            baseMode = baseMode,
            stretchStart = atMillis.takeIf { baseMode != MODE_AT_SCREEN },
            dues = emptyMap(),
        )

    /** The mode at the line: [State.baseMode], except that a line at a screen inside a break is covered (mode 3). */
    fun effectiveMode(state: State): Int =
        if (state.baseMode == MODE_AT_SCREEN && activesOf(state).isNotEmpty()) MODE_ON_BREAK else state.baseMode

    /** The merged, sorted stretches of the timeline a period covered by "no screen" makes — what the pull reads. */
    fun chainsOf(periods: List<RestrictivePeriod>): List<Span> =
        chainsOfSpans(periods.filter { PeriodKinds.coversNoScreen(it.kind) }.map { Span(it.startMillis, it.endMillis) })

    // ---- The next armed trigger -------------------------------------------------------------------------------------

    /** **The next instant the machine changes at**, with the mode held; null when nothing will happen. */
    fun nextEventMillis(state: State, chains: List<Span>, specs: List<Spec>, policy: Policy = Policy.HOLD): Long? {
        var next: Long? = activesOf(state).minOfOrNull { it.endMillis }
        for (spec in specs) {
            // A break the user placed ahead: the line enters it at its start ([placedAt]).
            spec.placed.firstOrNull { it.startMillis > state.atMillis }?.let { if (next == null || it.startMillis < next!!) next = it.startMillis }
        }
        for (spec in specs) {
            // A due that places nothing is still armed where it falls, so the line drops it there ([prune]) — not later,
            // under a mode that would have placed it.
            val due = dueOf(state, spec.label, chains, specs)
                ?: duesOf(state)[spec.label]?.firstOrNull()?.takeIf { it > state.atMillis && !dragged(state, spec.label) }
                ?: continue
            if (next == null || due < next) next = due
        }
        return next
    }

    /**
     * Where [label]'s next break starts at this state of the line, or null while none is pending (or the 20s one is held
     * at the line, [State.drag]).
     */
    fun dueOf(state: State, label: String, chains: List<Span>, specs: List<Spec>): Long? {
        if (dragged(state, label)) return null
        for (d in duesOf(state)[label].orEmpty()) {
            placeOf(state, label, d, chains, specs)?.let { return it }
        }
        return null
    }

    /**
     * What the rules make of the due [d] of [label]: where its break starts ([start], null for none), and whether that
     * "none" is final ([spent]: the due leaves the state, [prune]) — the check to roll back decided at the line.
     */
    private class Decision(
        val start: Long?,
        val spent: Boolean = false,
        /** No break now, but the due stays though it is behind the line: what decides it may still give way ([decide]). */
        val pending: Boolean = false,
    )

    /** Where the due [d] of [label] starts, or null where a break already meets it or the rules place none. */
    private fun placeOf(state: State, label: String, d: Long, chains: List<Span>, specs: List<Spec>): Long? =
        decide(state, label, d, chains, specs).start

    private fun decide(state: State, label: String, d: Long, chains: List<Span>, specs: List<Spec>): Decision {
        // Met by a break of its label the line is in (the same element, at the same positions).
        if (activesOf(state).any { it.label == label && d <= it.endMillis }) return Decision(null)
        val at = state.atMillis
        // The left side again: a due inside the line's stretch of breaks once it lasts 15 minutes (a 15min break running)
        // has that "no screen" in its window — nothing is placed, the stretch's end anchors the next due.
        if (label != LABEL_20S) {
            val ss = state.stretchStart
            val end = activesOf(state).maxOfOrNull { it.endMillis }
            if (ss != null && end != null && end - ss >= DynamicPeriods.STRETCH_LONG_MILLIS && d > ss && d <= end) return Decision(null)
        }
        // The left side once more, on a line back at a screen inside a break that runs into a known no-screen period ahead
        // (a 20s break taken at the return, the night laid after it): the line's stretch goes on through the break into
        // that period, so it is 15 minutes or more — nothing is placed while the break lasts. Not spent: where the break
        // ends at a screen the stretch has ended short and the due stands again (2026-12-05, `DefaultRulesFuzzTest`).
        if (label != LABEL_20S && state.baseMode == MODE_AT_SCREEN) {
            val ss = state.stretchStart
            val end = activesOf(state).maxOfOrNull { it.endMillis }
            val ahead = end?.let { chainAt(chains, it) }
            if (ss != null && ss < d && ahead != null && ahead.startMillis <= end && ahead.endMillis - ss >= DynamicPeriods.STRETCH_LONG_MILLIS) {
                return Decision(null, pending = true)
            }
        }
        // t: *"from the right as close as possible to i at least <gap> after it"* — and never behind the chip, and where the
        // break can be chosen ([chosenFrom]: past a block the user placed that refuses it).
        val spec = specs.firstOrNull { it.label == label }
        val q = chosenFrom(spec, maxOf(d, at))
        // Its `where not Locked at x`: mode 2 is the hold ([fallDue]); a 5min or a 15min break the line is in is Locked
        // too (the generated script lays a no-screen period that is not a 20s break as "no computer unlocked" and "no
        // phone unlocked", the or tie-breaker's leftmost operand — user 2026-12-05), so t is where the last of them ends.
        if (label == LABEL_20S) {
            var y = q
            while (true) {
                val z = chosenFrom(spec, lockedByBreakUntil(state, y) ?: y)
                if (z == y) return Decision(y)
                y = z
            }
        }
        // A due behind the chip: t is at the right of the chip, its first position now + ε (`consequences.md`), so its
        // t − ε is the chip itself.
        val behind = d < at && q == at
        // *"Check to roll back"*: `if Locked just before t` — a lock that starts exactly at t leaves the break at t.
        // The left side's window is closed at t, `(i, i + gap]`: a lock of 15 minutes or more starting exactly at t is in it,
        // so nothing is placed (the roll back's *"a lock starting exactly at t leaves the break at t"* is read only once
        // the left side holds — 2026-12-05, `DefaultRulesFuzzTest`). Decided where the line gets there, as below.
        if (!behind && q == d && q <= at && state.baseMode != MODE_AT_SCREEN) {
            val fromT = lockAt(state, q, chains)?.takeIf { it.startMillis == q && it.endMillis - q >= DynamicPeriods.STRETCH_LONG_MILLIS }
            if (fromT != null) {
                val lived = at - q >= DynamicPeriods.STRETCH_LONG_MILLIS
                return Decision(null, spent = lived, pending = !lived)
            }
        }
        // (a 5min or 15min break the line is in is Locked too, as for the 20s break: a pose due inside one rolls back to it)
        val period =
            (if (behind) lockAt(state, at, chains) else lockAt(state, q - 1, chains))
                ?: activesOf(state).firstOrNull { (it.label == LABEL_5MIN || it.label == LABEL_15MIN) && it.startMillis <= q - 1 && q - 1 < it.endMillis }
                    ?.let { Span(it.startMillis, it.endMillis) }
                ?: return if (label == LABEL_5MIN && d < q && spec?.refused.orEmpty().any { it.endMillis == q } && fifteenMovedTo(state, q, chains, specs)) {
                    // `consequences.md`: *"A 15min break moved to p removes any 5min break at p"* — a block the user placed
                    // moved both to its end. Spent only once that 15min break has started: until then it may still give
                    // way (a night resuming at p is in its window, read where the line leaves the screen), and the 5min
                    // break stands (2026-12-06, `DefaultRulesFuzzTest` seed 297).
                    val started = activesOf(state).any { it.label == LABEL_15MIN && it.startMillis == q }
                    Decision(null, spent = started, pending = !started)
                } else {
                    Decision(q)
                }
        val start = period.startMillis
        // The left side, `no ("no screen" for ≥ 15min) on (i, i + gap)`: a lock of 15 minutes or more that started
        // inside the window places nothing — its own end anchors the next due. Decided where the line gets there
        // ([nextEventMillis] arms `q`): a line still at a screen there has the period given way, and the break falls at
        // `q` (account 3, 2026-11-30: never pulled back to the period's start, which the line left at a screen).
        // Spent only once the line has LIVED the 15 minutes: a period laid ahead of it may still give way to a return to a
        // screen, and the rules then read a shorter lock — the due stands again, behind the chip (2026-12-05).
        if (start <= d && period.endMillis - start >= DynamicPeriods.STRETCH_LONG_MILLIS) {
            val lived = at - start >= DynamicPeriods.STRETCH_LONG_MILLIS
            return if (start <= at && state.baseMode != MODE_AT_SCREEN) Decision(null, spent = q <= at && lived, pending = !lived) else Decision(q)
        }
        // The period's one break of this label meets every due of it falling there.
        if (state.taken[label] == start) return Decision(null)
        // *"the first position p of the break is from the right as close as possible to the start of this period"* — where
        // it can be chosen (`let u = first x ≥ l(Locked, t) for "5min break" from x`).
        val p = chosenFrom(spec, maxOf(at, start))
        // `if "15min break" at u then nothing`: the 5min break is cancelled.
        // One ahead of the line is decided where the line gets there, as the left side is: the 15min break there may still
        // place nothing (its own left side, read on arrival), and then the 5min break stands (2026-12-06: a block the user
        // placed into the night moved both to its end, and the 5min break was dropped for a 15min break that never came).
        // Spent only once that 15min break has started: at the line, before the mode there is read, it may still give
        // way (the line leaving the screen into a night that resumes at p has it in its window — 2026-12-06, seed 297).
        if (label == LABEL_5MIN && fifteenAt(state, p, chains, specs)) {
            val started = activesOf(state).any { it.label == LABEL_15MIN && p in it.startMillis..it.endMillis }
            return Decision(null, spent = q <= at && p <= at && started, pending = !(q <= at && p <= at && started))
        }
        // `else if Locked just before u then "5min break" from u and no "5min break" at chip` (the lock started behind
        // the chip, or the due is behind it): not cancelled — it starts at the line, which is excluded from it. And
        // nothing is checked again there.
        return Decision(p)
    }

    /**
     * **R42's "can be chosen"** (`scheduler_requirements.md`: *"first x … for R"* takes only an R that *"can be chosen"*,
     * *"without removing what a generated script must not remove"*): the first y ≥ [x] where a break of [spec], its whole
     * duration, overlaps none of the spans it cannot be chosen in ([Spec.refused]: a block the user placed of a task that
     * refuses it, `SchedulerDomain.breakRefusals`). [x] itself where nothing refuses it.
     */
    fun chosenFrom(spec: Spec?, x: Long): Long {
        if (spec == null || spec.refused.isEmpty()) return x
        var y = x
        while (true) {
            val r = spec.refused.firstOrNull { it.startMillis < y + spec.durationMillis && y < it.endMillis } ?: return y
            y = r.endMillis
        }
    }

    /**
     * The end of the run of 5min and 15min breaks the line is in that covers [q] (half-open, as a break's end is the first
     * position after it), or null when none does.
     */
    private fun lockedByBreakUntil(state: State, q: Long): Long? {
        var end: Long? = null
        var x = q
        while (true) {
            val e = activesOf(state).filter { (it.label == LABEL_5MIN || it.label == LABEL_15MIN) && it.startMillis <= x && x < it.endMillis }
                .maxOfOrNull { it.endMillis } ?: return end
            end = e
            x = e
        }
    }

    /**
     * A 15min break is at [p] (*"ends up at p"*, user 2026-12-02: one already running there counts): one the line is in,
     * or the next one the rules put on `[start, start + 15min]` (closed: *"a '15min break' lasts 15 minutes"*).
     */
    private fun fifteenMovedTo(state: State, p: Long, chains: List<Span>, specs: List<Spec>): Boolean {
        if (activesOf(state).any { it.label == LABEL_15MIN && it.startMillis == p }) return true
        val spec = specs.firstOrNull { it.label == LABEL_15MIN } ?: return false
        // Moved there: its due is before p, and a span refusing it ends at p ([chosenFrom] put it there).
        val due = duesOf(state)[LABEL_15MIN].orEmpty().firstOrNull { placeOf(state, LABEL_15MIN, it, chains, specs) != null } ?: return false
        val start = placeOf(state, LABEL_15MIN, due, chains, specs) ?: return false
        return start == p && maxOf(due, state.atMillis) < p && spec.refused.any { it.endMillis == p }
    }

    private fun fifteenAt(state: State, p: Long, chains: List<Span>, specs: List<Spec>): Boolean {
        if (activesOf(state).any { it.label == LABEL_15MIN && p in it.startMillis..it.endMillis }) return true
        val spec = specs.firstOrNull { it.label == LABEL_15MIN } ?: return false
        val start = dueOf(state, LABEL_15MIN, chains, specs) ?: return false
        return p in start..(start + spec.durationMillis)
    }

    /**
     * The lock (L) containing [t] ([periodAt]) — except one a line at a screen is inside: that period's "no screen" gave
     * way to the line (`]line; t2]`, `docs/invariants/scheduler.md` § *A period the user stated gives way*).
     */
    private fun lockAt(state: State, t: Long, chains: List<Span>): Span? {
        val p = periodAt(state, t, chains) ?: return null
        val at = state.atMillis
        return if (state.baseMode == MODE_AT_SCREEN && p.startMillis < at && at <= p.endMillis) null else p
    }

    /**
     * The all-shut period containing [t]: a known one ahead ([chains], half-open), grown by the line's own stretch while
     * the line is in mode 2 (every device shut), or by the last stretch it continues. Null outside every one.
     */
    private fun periodAt(state: State, t: Long, chains: List<Span>): Span? {
        val at = state.atMillis
        val ss = state.stretchStart?.takeIf { state.baseMode == MODE_AWAY }
        val chain = chainAt(chains, t)
        // The line's own stretch starts at [ss]: what a known period laid before it gave way to the line at a screen there
        // (2026-12-05, `DefaultRulesFuzzTest`: a 12-minute lock in the night read as the night from its start).
        if (ss != null && t in ss..at) {
            val here = chainAt(chains, at)
            return Span(ss, maxOf(at, here?.endMillis ?: at))
        }
        if (chain == null) return null
        if (ss != null && chain.startMillis <= at) return Span(ss, chain.endMillis)
        val ls = state.lastStretchStart
        val le = state.lastStretchEnd
        if (ls != null && le != null && chain.startMillis <= le && chain.endMillis >= ls) {
            return Span(minOf(ls, chain.startMillis), chain.endMillis)
        }
        return chain
    }

    /** The one of the sorted, disjoint [chains] containing [t] (half-open), by bisection. */
    private fun chainAt(chains: List<Span>, t: Long): Span? {
        var lo = 0
        var hi = chains.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = chains[mid]
            when {
                t < c.startMillis -> hi = mid - 1
                t >= c.endMillis -> lo = mid + 1
                else -> return c
            }
        }
        return null
    }

    // ---- Moving the line ------------------------------------------------------------------------------------------

    /** **The line moves to [toMillis] with the mode held**, applying every transition armed on the way, in order. */
    fun advance(
        state: State,
        toMillis: Long,
        chains: List<Span>,
        specs: List<Spec>,
        events: MutableList<Event>? = null,
        policy: Policy = Policy.HOLD,
    ): State {
        var s = state
        while (true) {
            s = fire(s, chains, specs, events, policy)
            val next = nextEventMillis(s, chains, specs) ?: break
            if (next > toMillis) break
            if (next <= s.atMillis) break
            s = s.copy(atMillis = next)
        }
        // The dues the line has lived out on the way leave at its end too, where no event fired: a due left pending by a
        // lock is spent once the lock has lasted 15 minutes ([decide]), and a device asleep through the lock steps once.
        return if (toMillis > s.atMillis) prune(s.copy(atMillis = toMillis), chains, specs) else s
    }

    /** Everything due at the line's own instant, applied until nothing more is. */
    private fun fire(state: State, chains: List<Span>, specs: List<Spec>, events: MutableList<Event>?, policy: Policy = Policy.HOLD): State {
        val byLabel = specs.associateBy { it.label }
        var s = prune(state, chains, specs)
        var steps = 0
        while (++steps < MAX_STEPS) {
            val x = s.atMillis
            val ending = activesOf(s).filter { it.endMillis <= x }.minWithOrNull(compareBy({ it.endMillis }, { it.label }))
            if (ending != null) {
                s = prune(endOne(s, ending, byLabel, chains, events), chains, specs)
                continue
            }
            // A break the user placed is there whatever the rules say: the line enters it, and it meets its label's due
            // (`no "5min break" … on (p, p + 1h]`) — before a due falling at the same instant is asked of.
            val placed = specs.firstNotNullOfOrNull { spec -> placedAt(s, spec)?.let { spec to it } }
            if (placed != null) {
                s = prune(enter(s, placed.first, placed.second.startMillis, chains, events, conducted = false, byLabel = byLabel, until = placed.second.endMillis), chains, specs)
                continue
            }
            // Due now, longest first (each starts here; the order only decides which is banked first).
            val first =
                specs.filter { spec -> dueOf(s, spec.label, chains, specs)?.let { it <= x } == true }
                    .maxByOrNull { it.durationMillis } ?: break
            s = prune(fallDue(s, first, chains, events, byLabel, policy), chains, specs)
        }
        return s
    }

    /**
     * The dues at or behind the line that a break already meets ([placeOf] null) leave the state, and so do those the
     * check to roll back cancelled at the line ([Decision.spent]).
     */
    private fun prune(state: State, chains: List<Span>, specs: List<Spec>): State {
        val all = duesOf(state)
        var changed = false
        val out = all.mapValues { (label, list) ->
            list.filter { d ->
                val decision = decide(state, label, d, chains, specs)
                !decision.spent && (d > state.atMillis || decision.start != null || decision.pending)
            }.also { if (it.size != list.size) changed = true }
        }
        return if (changed || state.dues == null) state.withDues(out) else state
    }

    private fun fallDue(
        state: State,
        spec: Spec,
        chains: List<Span>,
        events: MutableList<Event>?,
        byLabel: Map<String, Spec>,
        policy: Policy = Policy.HOLD,
    ): State {
        val x = state.atMillis
        if (spec.label == LABEL_20S && effectiveMode(state) == MODE_AWAY) {
            // *"verifies not ('all computer shut' and 'all phone shut')"*: held at the line until the mode leaves 2.
            return state.withDrags(dragsOf(state) + Drag(spec.label, x))
        }
        if (spec.label != LABEL_20S && state.baseMode == MODE_AT_SCREEN && policy == Policy.HOLD) {
            // The mode rules at the chip (`scheduler_requirements.md`): with a device in use there is neither "no computer
            // unlocked" nor "not on computer" at the chip — so no "no screen", and no pose, which carries it. Mode rules
            // win over what is on the line: the pose gives way at the chip and, `"15min break" on [l, l + 15min]` from
            // what is left of it, stands at `]line; line + d]` — held at the line until the line leaves the screen.
            events?.add(Event.Owed(spec.label, x))
            return state.withDrags(dragsOf(state) + Drag(spec.label, x))
        }
        return enter(state, spec, x, chains, events, conducted = false, byLabel = byLabel)
    }

    /**
     * The break of [spec] the user placed that the line is in and has not entered yet, or null: `[start, end)` holding the
     * line, with no break of the label the line is in started there.
     */
    private fun placedAt(state: State, spec: Spec): Span? {
        if (spec.placed.isEmpty()) return null
        val x = state.atMillis
        val u = spec.placed.firstOrNull { it.startMillis <= x && x < it.endMillis } ?: return null
        return u.takeIf { activesOf(state).none { a -> a.label == spec.label && a.startMillis == u.startMillis } }
    }

    /**
     * The line enters a break at its own instant: banked, and the line is covered while it lasts. [until] is the end of one
     * the user placed ([Spec.placed]), which lasts as they placed it.
     */
    private fun enter(
        state: State,
        spec: Spec,
        start: Long,
        chains: List<Span>,
        events: MutableList<Event>?,
        conducted: Boolean,
        byLabel: Map<String, Spec>,
        until: Long? = null,
    ): State {
        val active =
            Active(
                spec.label, start, until ?: (start + spec.durationMillis), listOf(spec.label), held = state.baseMode == MODE_AT_SCREEN,
                conducted = conducted, byUser = until != null,
            )
        // A break is "no screen": it starts the line's stretch — or CONTINUES the last one, when it starts where that one
        // ended (the 20s break taken on return from a night). Then the anchors that stretch's end made are withdrawn: the
        // stretch had not ended, it ends with this break.
        var s = state
        val resumed = state.stretchStart == null && state.lastStretchStart != null && (state.lastStretchEnd ?: Long.MIN_VALUE) >= start
        val stretch = state.stretchStart ?: (if (resumed) state.lastStretchStart else null) ?: start
        if (resumed) {
            val end = state.lastStretchEnd!!
            if (end - state.lastStretchStart!! >= DynamicPeriods.STRETCH_LONG_MILLIS) {
                val d = duesOf(s)
                s = s.withDues(d.mapValues { (label, list) -> val made = byLabel[label]?.let { end + it.cadenceMillis }; if ((label == LABEL_5MIN || label == LABEL_15MIN) && made != null) list - made else list })
            }
        }
        s = s
            .withDrags(dragsOf(state).filter { it.label != spec.label })
            .copy(stretchStart = stretch)
            .withActives(activesOf(state) + active)
        val d = duesOf(s)
        // The break meets its label's due — the one that placed it, wherever the pull moved it from.
        s = s.withDues(d - spec.label)
        val key = periodAt(s, s.atMillis, chains)?.startMillis ?: stretch
        s = s.copy(taken = s.taken + (spec.label to key))
        events?.add(
            Event.Started(
                spec.label, active.startMillis, active.endMillis, conducted,
                fromDrag = spec.label != LABEL_20S && dragged(state, spec.label), byUser = active.byUser,
            ),
        )
        return s
    }

    /**
     * A break the line was in ends: a 20s or a 5min break anchors the next of its label ([Spec.cadenceMillis] on); with
     * no break left and the line at a screen, the stretch of "no screen" ends ([endStretch]).
     */
    private fun endOne(state: State, a: Active, byLabel: Map<String, Spec>, chains: List<Span>, events: MutableList<Event>?): State {
        events?.add(Event.Ended(a.label, a.startMillis, a.endMillis, a.conducted))
        var s = state.withActives(activesOf(state) - a)
        val d = duesOf(s)
        s = s.withDues(d + (a.label to d[a.label].orEmpty().filter { it > a.endMillis }))
        if (a.label == LABEL_20S || a.label == LABEL_5MIN) {
            byLabel[a.label]?.let { s = s.addDue(a.label, a.endMillis + it.cadenceMillis, byLabel) }
        }
        if (effectiveMode(s) == MODE_AT_SCREEN) s = endStretch(s, byLabel)
        return s
    }

    /**
     * The line's stretch of "no screen" ends at the line: if it lasted 15 minutes, it anchors a 5min and a 15min break,
     * each its cadence (an hour) after its end ([stretchDues]).
     */
    private fun endStretch(state: State, byLabel: Map<String, Spec>): State {
        val ss = state.stretchStart ?: return state
        val x = state.atMillis
        val s = state.withDues(stretchDues(duesOf(state), ss, x, byLabel)).copy(stretchStart = null, lastStretchStart = ss, lastStretchEnd = x)
        return s
    }

    /**
     * `docs/scheduler/default_scheduler_rules.md`: a stretch of "no screen" `[a, b)` of at least 15 minutes is an anchor of
     * the 5min and of the 15min break — each due its cadence after `b`. A shorter one anchors nothing.
     */
    fun stretchDues(dues: Map<String, List<Long>>, a: Long, b: Long, byLabel: Map<String, Spec>): Map<String, List<Long>> {
        if (b - a < DynamicPeriods.STRETCH_LONG_MILLIS) return dues
        val out = dues.toMutableMap()
        for (label in listOf(LABEL_5MIN, LABEL_15MIN)) {
            val spec = byLabel[label] ?: continue
            // A due that fell before this stretch began ([a] outside its window `(p, p + gap]`, so its rule fired) and is
            // still owed because it could not be chosen there ([chosenFrom]: a period the user removed, a block that
            // refuses it) keeps its break: the rule places it at the first x past what refuses it, and the newer anchor
            // does not move it later. Its break then meets this anchor's due too (`no (…) on (b, b + gap]`), or falls at
            // the same x. (2026-12-06, `DefaultRulesFuzzTest`: a 15min break inside a removed 5min-break period.)
            val owed = out[label]?.maxOrNull()
            out[label] = if (owed != null && owed < a && chosenFrom(spec, owed) > owed) listOf(owed) else out[label].orEmpty() + (b + spec.cadenceMillis)
        }
        return out
    }

    /**
     * **The mode changes at the line** (a trigger of its own). Everything due before the change must already have been
     * applied ([advance] to the instant first).
     */
    fun switchMode(
        state: State,
        newBaseMode: Int,
        chains: List<Span>,
        specs: List<Spec>,
        events: MutableList<Event>? = null,
        policy: Policy = Policy.HOLD,
    ): State {
        if (newBaseMode == state.baseMode) return state
        val byLabel = specs.associateBy { it.label }
        val before = effectiveMode(state)
        var s = state.copy(baseMode = newBaseMode)
        val after = effectiveMode(s)
        val x = s.atMillis
        // The line leaves the screen: the poses it held are taken here, where "no screen" starts — the first position the
        // check to roll back gives them (the period starts at the line). A 5min break with a 15min break at that
        // position is cancelled (`if "15min break" at u then nothing`).
        if (state.baseMode == MODE_AT_SCREEN && newBaseMode != MODE_AT_SCREEN) s = takeHeldPoses(s, chains, byLabel, events)
        val held20 = s.drag?.takeIf { it.label == LABEL_20S } ?: s.moreDrags.firstOrNull { it.label == LABEL_20S }
        val others = dragsOf(s).filter { it.label != LABEL_20S }
        if (after == MODE_AT_SCREEN && before != MODE_AT_SCREEN) {
            // The 20s break mode 2 was holding is taken here: the line never left "no screen", the stretch goes on into it.
            val spec20 = byLabel[LABEL_20S]
            s = if (held20 != null && spec20 != null && chosenFrom(spec20, x) == x) {
                enter(s.withDrags(others + held20), spec20, x, chains, events, conducted = false, byLabel = byLabel)
            } else {
                // (one a block the user placed refuses here falls due again at the line: [decide] starts it past the block)
                endStretch(s.withDrags(others), byLabel).let { if (held20 != null) it.addDue(LABEL_20S, x, byLabel) else it }
            }
        } else {
            if (after != MODE_AT_SCREEN && before == MODE_AT_SCREEN) s = s.copy(stretchStart = s.stretchStart ?: x)
            // Out of mode 2, the 20s break it held is taken.
            val spec20 = byLabel[LABEL_20S]
            if (held20 != null && effectiveMode(s) != MODE_AWAY && spec20 != null) {
                s = if (chosenFrom(spec20, x) == x) enter(s, spec20, x, chains, events, false, byLabel)
                else s.withDrags(dragsOf(s).filter { it.label != LABEL_20S }).addDue(LABEL_20S, x, byLabel)
            }
        }
        return fire(s, chains, specs, events, policy)
    }

    /**
     * The poses held at the line ([Event.Owed]) are taken at its instant — the 15min one if it is held, the 5min one then
     * cancelled (`if "15min break" at u then nothing`), else the 5min one.
     */
    private fun takeHeldPoses(state: State, chains: List<Span>, byLabel: Map<String, Spec>, events: MutableList<Event>?): State {
        val poses = dragsOf(state).filter { it.label != LABEL_20S }
        if (poses.isEmpty()) return state
        val x = state.atMillis
        var s = state.copy(stretchStart = state.stretchStart ?: x)
        // A held pose that cannot be chosen here (a block the user placed refuses it, [chosenFrom]) is not taken: it falls
        // due again at the line, and [decide] starts it where it can be chosen.
        fun deferred(st: State, label: String): State = st.withDrags(dragsOf(st).filter { it.label != label }).addDue(label, x, byLabel)
        val fifteen = byLabel[LABEL_15MIN]?.takeIf { poses.any { it.label == LABEL_15MIN } }
        if (fifteen != null && chosenFrom(fifteen, x) == x) {
            s = enter(s, fifteen, x, chains, events, false, byLabel)
            s = s.withDrags(dragsOf(s).filter { it.label != LABEL_5MIN }).let { it.withDues(duesOf(it) - LABEL_5MIN) }
            return s
        }
        if (fifteen != null) s = deferred(s, LABEL_15MIN)
        val five = byLabel[LABEL_5MIN]?.takeIf { poses.any { it.label == LABEL_5MIN } } ?: return s
        s = if (chosenFrom(five, x) == x) enter(s, five, x, chains, events, false, byLabel) else deferred(s, LABEL_5MIN)
        return s
    }

    /**
     * PRD §15 **"Look away now"**: the app conducts a 20 s break from the line — a 20s break, so it anchors the next. Inside
     * a 20s break already, it is that break. It is never banked: it is recorded as the conducted panel once it completes.
     */
    fun conduct(state: State, chains: List<Span>, specs: List<Spec>, events: MutableList<Event>? = null): State {
        val spec = specs.firstOrNull { it.label == LABEL_20S } ?: return state
        if (activesOf(state).any { it.label == LABEL_20S }) return state
        return enter(state, spec, state.atMillis, chains, events, conducted = true, byLabel = specs.associateBy { it.label })
    }

    /**
     * The dues history makes: every anchor behind the line ([banked] breaks, [dynamic] = conducted 20s breaks, [stretches]
     * of "no screen", breaks included), each due its cadence after it, minus those a break of the label in history has met
     * — a due at or before the end of the label's last break ([lastEnds]).
     */
    private fun historyDues(
        x: Long,
        byLabel: Map<String, Spec>,
        banked: List<BankedBreak>,
        dynamic: List<Span>,
        stretches: List<Span>,
        chains: List<Span>,
        /** The start of the stretch of "no screen" the line is still in: what runs into it has not ended, it is no `i` yet. */
        ongoingFrom: Long?,
        /** The runtime's own line ([absorbHistory]'s `minusInfinity`): a 20s break of i = −∞ is due when none is known. */
        minusInfinity: Boolean = true,
    ): Map<String, List<Long>> {
        val out = HashMap<String, MutableList<Long>>()
        fun add(label: String, at: Long) {
            if (label in byLabel) out.getOrPut(label) { ArrayList() }.add(at)
        }
        for (b in banked) {
            if (b.endMillis > x || b.endMillis <= b.startMillis) continue
            if (b.label == LABEL_20S || b.label == LABEL_5MIN) byLabel[b.label]?.let { add(b.label, b.endMillis + it.cadenceMillis) }
        }
        byLabel[LABEL_20S]?.let { spec -> for (d in dynamic) if (d.endMillis <= x && d.endMillis > d.startMillis) add(LABEL_20S, d.endMillis + spec.cadenceMillis) }
        // *"i is -infinity or …"*: with no 20s break known, the 20s break's `i` is −∞ — it is due at the line, taken at
        // the first position not all locked (`consequences.md`: i = −∞ places the first one at the chip).
        if (minusInfinity && out[LABEL_20S].isNullOrEmpty() && banked.none { it.label == LABEL_20S && it.startMillis <= x } && dynamic.none { it.startMillis <= x }) {
            add(LABEL_20S, x)
        }
        val rests = chainsOfSpans(stretches + banked.map { Span(it.startMillis, it.endMillis) } + dynamic)
        var dues: Map<String, List<Long>> = out
        for (r in rests) {
            if (r.endMillis > x || (ongoingFrom != null && r.endMillis >= ongoingFrom)) continue
            dues = stretchDues(dues, r.startMillis, r.endMillis, byLabel)
        }
        val last = lastEnds(x, banked, dynamic)
        // A due inside an all-shut period (known, or observed behind the line) is met by a break of its label that
        // started in that period: the pull put it at the period's start.
        // (the line's own stretch included: what fell due in it was met by the break the line took there)
        val shut = chainsOfSpans(chains + stretches + listOfNotNull(ongoingFrom?.let { Span(it, x + 1) }))
        fun metInPeriod(label: String, d: Long): Boolean {
            val p = chainAt(shut, d) ?: return false
            return banked.any { it.label == label && it.startMillis >= p.startMillis && it.startMillis < p.endMillis && it.startMillis <= x }
        }
        // The left side: a pose due inside 15 minutes of observed "no screen" had it in its window — it placed nothing.
        // A pose due inside a shorter one was rolled back to the line and taken there (the 5min break included since
        // 2026-12-04: locked just before u, it is not cancelled, the now line is excluded from it), banked, and met by
        // [lastEnds]; one history did not bank stays due and starts at the line ([decide]).
        val observed = chainsOfSpans(stretches + listOfNotNull(ongoingFrom?.let { Span(it, x) }))
        fun inLongRest(label: String, d: Long): Boolean =
            chainAt(observed, d - 1)?.let { it.endMillis - it.startMillis >= DynamicPeriods.STRETCH_LONG_MILLIS } == true
        return dues.mapValues { (label, list) ->
            listOfNotNull(list.maxOrNull()).filter {
                it > (last[label] ?: Long.MIN_VALUE) && (label == LABEL_20S || (!metInPeriod(label, it) && !inLongRest(label, it)))
            }
        }
    }

    /** Per label, the end of its last break that started at or before [x] — every due up to it is met. */
    private fun lastEnds(x: Long, banked: List<BankedBreak>, dynamic: List<Span>): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (b in banked) if (b.startMillis <= x) out[b.label] = maxOf(out[b.label] ?: Long.MIN_VALUE, b.endMillis)
        for (d in dynamic) if (d.startMillis <= x) out[LABEL_20S] = maxOf(out[LABEL_20S] ?: Long.MIN_VALUE, d.endMillis)
        return out
    }

    /**
     * **History was rewritten behind the line** (evidence of a pause arriving late, a record loaded at start-up): the
     * anchors it holds add their dues, and the dues its breaks meet go. A held 20s break no longer due is dropped.
     */
    fun absorbHistory(
        state: State,
        /** The no-screen periods ([chainsOf]): the pull the dues are placed under. */
        chains: List<Span>,
        specs: List<Spec>,
        banked: List<BankedBreak> = emptyList(),
        dynamic: List<Span> = emptyList(),
        stretches: List<Span> = emptyList(),
        /**
         * Read for the runtime's line (the record's one writer): with no 20s break known, its `i` is −∞ and one is due at
         * the line. A reader with no record (a prediction, a test) is not the program's start: false.
         */
        minusInfinity: Boolean = true,
    ): State {
        val x = state.atMillis
        val byLabel = specs.associateBy { it.label }
        val banked = withPlaced(banked, specs, x)
        val history = historyDues(x, byLabel, banked, dynamic, stretches, chains, state.stretchStart, minusInfinity)
        val last = lastEnds(x, banked, dynamic)
        val carried = duesOf(state)
        val merged = (carried.keys + history.keys).associateWith { label ->
            (carried[label].orEmpty() + history[label].orEmpty()).filter { it > (last[label] ?: Long.MIN_VALUE) }
        }
        val taken = tookIn(state, chains, byLabel, banked, dynamic)
        return keepDrag(state.withDues(merged).copy(taken = taken), chains)
    }

    /** A break that happened inside an all-shut period is that period's break of its label ([State.taken]). */
    private fun tookIn(state: State, chains: List<Span>, byLabel: Map<String, Spec>, banked: List<BankedBreak>, dynamic: List<Span>): Map<String, Long> {
        val x = state.atMillis
        var taken = state.taken
        fun took(label: String, start: Long) {
            val key = periodAt(state, start, chains)?.startMillis ?: return
            val held = taken[label]
            if (held == null || held < key) taken = taken + (label to key)
        }
        for (b in banked) if (b.endMillis <= x && b.endMillis > b.startMillis && b.label in byLabel) took(b.label, b.startMillis)
        if (LABEL_20S in byLabel) for (d in dynamic) if (d.endMillis <= x && d.endMillis > d.startMillis) took(LABEL_20S, d.startMillis)
        return taken
    }

    /**
     * A break held at the line stays held while it is still due there: the 20s break while the mode is 2, a pose while the
     * line is at a screen.
     */
    private fun keepDrag(state: State, chains: List<Span>): State {
        val drags = dragsOf(state)
        if (drags.isEmpty()) return state
        val free = state.withDrags(emptyList())
        val kept = drags.filter { d ->
            val holds = if (d.label == LABEL_20S) effectiveMode(state) == MODE_AWAY else state.baseMode == MODE_AT_SCREEN
            // (no pull, no length read: a due at or behind the line is what is held)
            val due = duesOf(free)[d.label].orEmpty().minOrNull()
            holds && due != null && due <= state.atMillis
        }
        return if (kept.size == drags.size) state else state.withDrags(kept)
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: **a re-run of the scheduler drops what was deduced but not saved in
     * history.** The dues are deduced — each is what an anchor in history made — so they are rebuilt from it: [banked],
     * [dynamic] (the conducted 20s breaks) and [stretches] (the "no screen" observed behind the line). The breaks the
     * line is in, and its stretch, are the line's own.
     */
    fun rebuildFromHistory(
        state: State,
        chains: List<Span>,
        specs: List<Spec>,
        banked: List<BankedBreak>,
        dynamic: List<Span> = emptyList(),
        stretches: List<Span> = emptyList(),
    ): State {
        val byLabel = specs.associateBy { it.label }
        val banked = withPlaced(banked, specs, state.atMillis)
        val history = historyDues(state.atMillis, byLabel, banked, dynamic, stretches, chains, state.stretchStart)
        // (a due a break the line is in meets stays met)
        val inBreak = activesOf(state)
        val dues = history.mapValues { (label, list) -> list.filter { d -> inBreak.none { it.label == label && d <= it.endMillis } } }
        return keepDrag(state.withDues(dues), chains)
    }

    /**
     * [banked] and the breaks the user placed ([Spec.placed]) that started at or before [x]: history holds both — theirs
     * is their period rather than a banked row, and anchors and meets dues as any break of its label.
     */
    private fun withPlaced(banked: List<BankedBreak>, specs: List<Spec>, x: Long): List<BankedBreak> {
        if (specs.all { it.placed.isEmpty() && it.removed.isEmpty() }) return banked
        val byLabel = specs.associateBy { it.label }
        // A banked break the user removed (a "no B" of its kind over it — the break dragged away) is no more.
        val kept = banked.filterNot { b -> byLabel[b.label]?.let { removedOver(it, b.startMillis, b.endMillis) } == true }
        return kept + specs.flatMap { spec -> spec.placed.filter { it.startMillis <= x }.map { BankedBreak(spec.label, it.startMillis, it.endMillis) } }
    }

    /** Does a removal of [spec]'s break ([Spec.removed]) cover part of `[start, end)`? */
    fun removedOver(spec: Spec, start: Long, end: Long): Boolean = spec.removed.any { it.startMillis < end && start < it.endMillis }

    internal fun chainsOfSpans(spans: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in spans.filter { it.endMillis > it.startMillis }.sortedBy { it.startMillis }) {
            val prev = out.lastOrNull()
            if (prev != null && s.startMillis <= prev.endMillis) {
                out[out.size - 1] = Span(prev.startMillis, maxOf(prev.endMillis, s.endMillis))
            } else {
                out += s
            }
        }
        return out
    }

    /** The configuration moved (a break added, removed or retimed): labels that are gone leave the state. */
    fun withSpecs(state: State, specs: List<Spec>): State {
        val labels = specs.map { it.label }.toSet()
        val actives = activesOf(state)
        val dues = duesOf(state)
        if (dues.keys.all { it in labels } && actives.all { it.label in labels } && dragsOf(state).all { it.label in labels } &&
            state.dues != null
        ) {
            return state
        }
        return state.withDues(dues.filterKeys { it in labels })
            .withActives(actives.filter { it.label in labels })
            .withDrags(dragsOf(state).filter { it.label in labels })
            .copy(taken = state.taken.filterKeys { it in labels })
    }

    // ---- Where they fall ahead of the line -------------------------------------------------------------------------

    /** One break the machine places: `[startMillis, endMillis)`, or `]start; start + d]` when [openStart] (held). */
    data class Placed(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        val openStart: Boolean = false,
    ) {
        val coveredFromMillis: Long get() = if (openStart) startMillis + 1 else startMillis
        val coveredUntilMillis: Long get() = if (openStart) endMillis + 1 else endMillis
    }

    /**
     * The breaks as they fall ahead of the line, up to [untilMillis]: the breaks the line is in (whole), the 20s one mode 2
     * holds (`]x; x + d]`, [Placed.openStart]), then every one the machine places as the line goes on.
     *
     * - [modeAhead] null: **the line goes on in the mode it is in**.
     * - [modeAhead]: the mode the line is EXPECTED to be in at an instant ahead ([expectedModeAt]), switched at its
     *   boundaries ([modeBoundaries]).
     */
    fun predict(
        state: State,
        untilMillis: Long,
        chains: List<Span>,
        specs: List<Spec>,
        policy: Policy = Policy.HOLD,
        modeAhead: ((Long) -> Int)? = null,
        modeBoundaries: List<Long> = emptyList(),
    ): List<Placed> {
        val byLabel = specs.associateBy { it.label }
        val out = LinkedHashMap<Triple<String, Long, Boolean>, Placed>()
        for (a in activesOf(state)) if (!a.byUser) out[Triple(a.label, a.startMillis, false)] = Placed(a.label, a.startMillis, a.endMillis)
        var s = state
        for (d in dragsOf(s)) {
            val len = byLabel[d.label]?.durationMillis ?: 0L
            out[Triple(d.label, s.atMillis, true)] = Placed(d.label, s.atMillis, s.atMillis + len, openStart = true)
        }
        val events = ArrayList<Event>()
        fun collect() {
            for (e in events) {
                if (e is Event.Started && !e.conducted && !e.byUser) out[Triple(e.label, e.startMillis, false)] = Placed(e.label, e.startMillis, e.endMillis)
            }
            events.clear()
        }
        if (modeAhead == null) {
            advance(s, untilMillis, chains, specs, events, policy)
        } else {
            walk(s, untilMillis, chains, specs, modeAhead, modeBoundaries, events, policy, onCut = { collect() })
        }
        collect()
        return out.values.filter { it.coveredUntilMillis > state.atMillis && it.startMillis < untilMillis }
            .sortedWith(compareBy<Placed>({ it.startMillis }, { it.label }))
    }

    /**
     * The mode a line is expected to be in ahead: every device shut (mode 2) inside every known no-screen period — the
     * all-shut periods the pull reads — at a screen elsewhere.
     */
/**
     * **The line walked to [untilMillis] with the mode it is in at each instant** ([modeAt], switched at its [boundaries]
     * — the edges where it may change). The line keeps the mode it is in up to the first boundary at or ahead of it;
     * what falls due exactly at a boundary falls in the mode that starts there. Shared by the prediction ([predict]) and
     * the past re-walked from the account's history (`SchedulerDomain.replayScreenBreaks`).
     */
    fun walk(
        state: State,
        untilMillis: Long,
        chains: List<Span>,
        specs: List<Spec>,
        modeAt: (Long) -> Int,
        boundaries: List<Long>,
        events: MutableList<Event>?,
        policy: Policy = Policy.HOLD,
        onCut: () -> Unit = {},
    ): State {
        var s = state
        val cuts = boundaries.filter { it >= s.atMillis && it < untilMillis }.distinct().sorted()
        for (cut in cuts) {
            // The mode at `cut` is the new one: what falls due exactly there falls in it (a 20s break due at the first
            // instant of the hour before bed is not placed in it — `where not Locked at x`, 2026-12-05).
            s = advance(s, cut - 1, chains, specs, events, policy)
            // The dues the line lived out in the old mode leave first (a due left pending by a lock is spent once the
            // lock has lasted 15 minutes — [decide] — and a walked line crosses a night with no step inside it).
            if (cut > s.atMillis) s = prune(s.copy(atMillis = cut), chains, specs)
            s = switchMode(s, modeAt(cut), chains, specs, events, policy)
            onCut()
        }
        return advance(s, untilMillis, chains, specs, events, policy)
    }

    fun expectedModeAt(chains: List<Span>): (Long) -> Int = { t -> if (chainAt(chains, t) != null) MODE_AWAY else MODE_AT_SCREEN }

    /** Where [expectedModeAt] changes: every edge of the known no-screen periods. */
    fun expectedModeBoundaries(chains: List<Span>): List<Long> = chains.flatMap { listOf(it.startMillis, it.endMillis) }

    /**
     * [predict] along the PROBABLE path — what the calendar draws, what the server is told and what the plan is built
     * around (`SchedulerDomain.breaksTheLineWillMeet`). A line AWAY goes on away; a line at a screen stays there to the
     * next edge of a known no-screen period, then is expected away in every one of them and at a screen elsewhere.
     */
    fun predictExpected(state: State, untilMillis: Long, chains: List<Span>, specs: List<Spec>): List<Placed> {
        if (state.baseMode != MODE_AT_SCREEN) return predict(state, untilMillis, chains, specs)
        // A pose held at the line is expected taken right after it (`"15min break" on [l, l + 15min]`, l the chip): the
        // period ahead of the chip is the generated script's, and the breaks after it count from its end. The line itself
        // goes on holding it while a device is in use — a run held at the line names its task meanwhile.
        if (dragsOf(state).any { it.label != LABEL_20S }) {
            return predictExpected(takeHeldPoses(state, chains, specs.associateBy { it.label }, null), untilMillis, chains, specs)
        }
        // A line at a screen INSIDE a known no-screen period is at a screen at the chip only: the period ahead of it is
        // the generated script's, Locked (`default_scheduler_rules.md`; the mode rules act at the chip alone). Held at a
        // screen to the period's end, it put 20s breaks and poses all through a night and moved the next day's breaks
        // (DefaultRulesOnDefaultAccountTest, 2026-12-05).
        val at = state.atMillis
        val inside = chainAt(chains, at)?.takeIf { it.startMillis < at }
        val boundaries = expectedModeBoundaries(chains) + listOfNotNull(inside?.let { at + 1 })
        return predict(state, untilMillis, chains, specs, Policy.TAKE_POSES, expectedModeAt(chains), boundaries)
    }
}
