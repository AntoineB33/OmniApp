package org.example.project.scheduler.domain

import kotlinx.serialization.Serializable
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.DynamicPeriods.Spec
import org.example.project.scheduler.domain.EyeBreaks.Around

/**
 * **The line moved over the three screen breaks**: what it has entered, what the user's actions cut, and the next instant
 * something happens. WHERE the breaks fall is [EyeBreaks]' alone, read from what is on the line.
 *
 * The line enters each break where it falls, for its whole length. What it could not know of — a "user action" ([act]), a mode that
 * refuses the break where the chip is ([switchMode]) — ends it there, and the rest is read again from the chip: *"The scheduler
 * will harass the user with a screen break until it is done completely."*
 *
 * **A mode does what it says where the chip is** ([ChipMode]): the line goes through a break it refuses without entering it, which
 * is pushed on, and leaves behind it what the mode puts there ([State.rests]).
 */
object BreakMachine {

    /** How far back the breaks and the modes are kept at least: past the longest wait, and a rest. */
    private const val REACH_MILLIS = 3L * 60 * 60_000

    private const val ACTIONS_REACH_MILLIS = 2L * 24 * 60 * 60_000

    /** How far ahead the next break is looked for: past a night, its hour and the longest cadence. */
    private const val SEARCH_MILLIS = 3L * 24 * 60 * 60_000

    /** A break the line is inside (or, of [State.coming], will be): banked the moment it starts, ended at [endMillis] unless something stops it. */
    @Serializable
    data class Active(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        /** A "Look away now" the app is conducting: recorded as its own panel, so it is never banked. */
        val conducted: Boolean = false,
        /** One the user placed ([Spec.placed]): their period, drawn and synced as such, so it is never banked. */
        val byUser: Boolean = false,
    )

    /** A break behind the line, or a piece of one, whole or stopped; the one it is in, up to where it was put. */
    @Serializable
    data class Lived(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        /** It was not there: the rest it was moved into covered it. It counts as taken ([EyeBreaks.Put.cancelled]). */
        val cancelled: Boolean = false,
    )

    /** A stretch the line went through in a mode that leaves something there ([ChipMode.leaves]): "resting" in a row a build before 2026-12-25 wrote. */
    @Serializable
    data class Rest(val startMillis: Long, val endMillis: Long, val mode: Int = ChipMode.RESTING)

    /**
     * The machine at the instant [atMillis] of the line. Persisted with the banked record ([FrozenScreenBreaks.machine]),
     * so a restart continues from it.
     */
    @Serializable
    data class State(
        val atMillis: Long,
        /** What the modes ask of the chip ([ChipMode]), from [atMillis] on. */
        val baseMode: Int,
        /** The first of the breaks the line is in ([others] holds the rest: breaks of different labels may overlap). */
        val active: Active? = null,
        val others: List<Active> = emptyList(),
        /** Null in a row a build before 2026-12-12 wrote: not continued from, rebuilt from history. */
        val lived: List<Lived>? = null,
        /** The "user action" points that fell in a rest, thinned to those that can still change a rule's answer ([thinned]). */
        val actions: List<Long> = emptyList(),
        /** Where the line went in a mode that leaves something, as far back as a rule can read. */
        val rests: List<Rest> = emptyList(),
        /** What a break the line is in goes on with: its other pieces, and what was put in it before it was moved over it. */
        val coming: List<Active> = emptyList(),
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
            /** It was cut by an action and starts again right after it, or goes on from another one: already announced. */
            val again: Boolean = false,
            /** The user placed it ([Spec.placed]): their period, never banked nor drawn as the machine's. */
            val byUser: Boolean = false,
            /** Another break the line is in holds the whole of it. */
            val inLonger: Boolean = false,
            /** A rest known ahead (a night and its hour, a task that needs no screen) holds it and goes on after it. */
            val inRest: Boolean = false,
        ) : Event {
            override val atMillis: Long get() = startMillis
        }

        /** Something at [atMillis] stops the break — an action, or ([byMode]) a mode that refuses it there: it ends there, unfinished. */
        data class Cut(val label: String, val startMillis: Long, override val atMillis: Long, val byMode: Boolean = false) : Event

        /** A break the line was in ended. */
        data class Ended(val label: String, val startMillis: Long, val endMillis: Long, val conducted: Boolean = false, val byUser: Boolean = false) : Event {
            override val atMillis: Long get() = endMillis
        }
    }

    /** Every break the line is in. */
    fun activesOf(state: State): List<Active> = if (state.active == null) state.others else listOf(state.active) + state.others

    private fun State.withActives(list: List<Active>): State {
        val sorted = list.sortedWith(compareBy<Active>({ it.startMillis }, { it.label }))
        return copy(active = sorted.firstOrNull(), others = sorted.drop(1))
    }

    /** The machine at a line with no history. */
    fun initial(atMillis: Long, baseMode: Int = MODE_AT_SCREEN): State = State(atMillis = atMillis, baseMode = baseMode, lived = emptyList())

    /** The mode the line shows: [MODE_ON_BREAK] inside a break, the chip's otherwise. */
    fun effectiveMode(state: State): Int = if (state.baseMode == MODE_AT_SCREEN && activesOf(state).isNotEmpty()) MODE_ON_BREAK else state.baseMode

    /**
     * The line around the breaks that [periods] make: where the eyes rest ([PeriodKinds.EYES_REST], and wherever one of them says
     * so, a "no break" left out), the nights, and "looking 20 feet away". What the modes left is the machine's ([State.rests]), not
     * theirs ([RestrictivePeriod.locked]).
     */
    fun aroundOf(periods: List<RestrictivePeriod>): Around {
        fun spans(of: (RestrictivePeriod) -> Boolean) = merged(periods.filter { !it.locked && of(it) }.map { Span(it.startMillis, it.endMillis) })
        val used = spans { it.kind == PeriodKinds.NO_BREAK }
        return Around(
            rests = spans { it.kind == PeriodKinds.EYES_REST || PeriodKinds.coversNoScreen(it.kind) }.let { rests -> if (used.isEmpty()) rests else rests.flatMap { without(it, used) } },
            looking = spans { it.kind == PeriodKinds.LOOKING_AWAY },
            sleeps = spans { it.kind == PeriodKinds.SLEEP },
            restable = spans { it.kind == PeriodKinds.EYES_MAY_REST },
        )
    }

    /** What the rules read at [state]; [goingTo]: the chip goes there in its mode, which keeps out what it refuses all the way. */
    private fun line(state: State, around: Around, specs: List<Spec>, goingTo: Long? = null): EyeBreaks.Line {
        val at = state.atMillis
        val kept = specs.filter { ChipMode.refuses(state.baseMode, it.label) }.map { it.label }
        val (cancelled, lived) = state.lived.orEmpty().partition { it.cancelled }
        return EyeBreaks.Line(
            around = around,
            breaks = lived.map { EyeBreaks.Break(it.label, it.startMillis, it.endMillis) } + state.coming.map { EyeBreaks.Break(it.label, it.startMillis, it.endMillis) },
            cancelled = cancelled.map { EyeBreaks.Break(it.label, it.startMillis, it.endMillis) },
            actions = state.actions,
            passed = state.rests.map { EyeBreaks.Passed(it.startMillis, it.endMillis, it.mode) } +
                (if (ChipMode.leaves(state.baseMode)) listOf(EyeBreaks.Passed(at, at + 1, state.baseMode)) else emptyList()),
            refused = if (goingTo == null || kept.isEmpty()) emptyMap() else kept.associateWith { listOf(Span(at, maxOf(goingTo, at + 1))) },
            refusedAtChip = kept.toSet(),
            specs = specs,
        )
    }

    /** **The next instant the machine changes at**; null when nothing will happen. */
    fun nextEventMillis(state: State, around: Around, specs: List<Spec>): Long? {
        val at = state.atMillis
        val known = listOfNotNull(
            activesOf(state).minOfOrNull { it.endMillis },
            state.coming.minOfOrNull { it.startMillis },
            // A break the user placed ahead: the line enters it at its start.
            specs.mapNotNull { s -> s.placed.firstOrNull { it.startMillis > at }?.startMillis }.minOrNull(),
        ).minOrNull()
        // (where every break is refused none begins: the next is asked for again when the mode changes)
        if (ChipMode.refusesEveryBreak(state.baseMode)) return known
        val limit = minOf(known ?: Long.MAX_VALUE, at + SEARCH_MILLIS)
        return nextStop(state, at, limit, around, specs).takeIf { it < limit || it == known }
    }

    /**
     * Where the chip, going on in its mode, is to be read again, before [limit]: a break begins, from [from] on, or what the mode
     * leaves behind the chip changes what is ahead ([EyeBreaks.nextTurn]).
     */
    private fun nextStop(state: State, from: Long, limit: Long, around: Around, specs: List<Spec>): Long {
        val at = state.atMillis
        var first = if (ChipMode.leaves(state.baseMode)) minOf(limit, EyeBreaks.nextTurn(line(state, around, specs), at)) else limit
        val back = EyeBreaks.reachBack(specs)
        for (p in EyeBreaks.puts(line(state, around, specs, goingTo = first), at)) {
            if (p.dueMillis >= first + back) break
            for (piece in p.pieces) if (piece.startMillis in from until first) first = piece.startMillis
        }
        return first
    }

    /** Where [label]'s next break starts at this state of the line. */
    fun dueOf(state: State, label: String, around: Around, specs: List<Spec>): Long? {
        val back = EyeBreaks.reachBack(specs)
        return EyeBreaks.puts(line(state, around, specs), state.atMillis).takeWhile { it.dueMillis < state.atMillis + SEARCH_MILLIS + back }
            .firstOrNull { it.label == label && !it.cancelled }?.startMillis
    }

    /**
     * **The line moves to [toMillis]** in the mode it is in ([State.baseMode]): every break it meets is entered, the one that begins
     * right there too, and every one it leaves ends. Where the mode leaves something behind the chip, what is ahead is read again
     * wherever that changes it.
     */
    fun advance(state: State, toMillis: Long, around: Around, specs: List<Spec>, events: MutableList<Event>? = null): State {
        if (toMillis < state.atMillis) return state
        if (!ChipMode.leaves(state.baseMode)) return move(state, toMillis, toMillis + 1, around, specs, events)
        return move(upTo(state, toMillis, around, specs, events), toMillis, toMillis + 1, around, specs, events)
    }

    /** [advance], but what begins right at [toMillis]. */
    private fun upTo(state: State, toMillis: Long, around: Around, specs: List<Spec>, events: MutableList<Event>?): State {
        if (!ChipMode.leaves(state.baseMode) || ChipMode.refusesEveryBreak(state.baseMode)) return move(state, toMillis, toMillis, around, specs, events)
        var s = state
        while (s.atMillis < toMillis) {
            // (what begins right there, or right after it because that point is excluded, is on the line for what is read next)
            s = move(s, s.atMillis, minOf(s.atMillis + 2, toMillis), around, specs, events, here = true)
            val stop = nextStop(s, s.atMillis + 1, toMillis, around, specs)
            s = move(s, stop, stop, around, specs, events)
        }
        return s
    }

    /** The line moves to [toMillis], entering what begins before [bound] — [here]: at the chip, or right after it, that point excluded. */
    private fun move(state: State, toMillis: Long, bound: Long, around: Around, specs: List<Spec>, events: MutableList<Event>?, here: Boolean = false): State {
        val at = state.atMillis
        val inAll = ChipMode.refusesEveryBreak(state.baseMode)
        val puts =
            if (inAll || bound <= at) emptyList()
            else EyeBreaks.puts(line(state, around, specs, goingTo = bound), at).takeWhile { it.dueMillis < bound + EyeBreaks.reachBack(specs) }.toList()
        fun begins(p: EyeBreaks.Put) = p.startMillis < bound && (!here || p.startMillis <= at || p.afterChip)
        val begun = puts.filter { !it.cancelled && begins(it) }
        // What was put in one of them before it was moved over it is on the line with it.
        val within = puts.filterIndexed { k, p ->
            !p.cancelled && !begins(p) && puts.subList(k + 1, puts.size).any { b -> !b.cancelled && begins(b) && p.startMillis < b.endMillis }
        }
        val pieces = (begun + within).flatMap { p -> p.pieces.map { Active(p.label, it.startMillis, it.endMillis) } } + state.coming
        val placed = specs.flatMap { s ->
            s.placed.filter { it.startMillis < bound && it.endMillis > at && activesOf(state).none { a -> a.byUser && a.label == s.label && a.startMillis == it.startMillis } }
                .map { Active(s.label, it.startMillis, it.endMillis, byUser = true) }
        }
        val entered = pieces.filter { it.startMillis < bound } + placed
        val inside = activesOf(state) + entered
        if (events != null) {
            val cutAt = state.actions.lastOrNull()
            val out = ArrayList<Event>()
            for (b in entered) {
                val again = !b.byUser && (
                    entered.any { it.label == b.label && it.endMillis == b.startMillis } || specs.any { s -> s.label == b.label && s.placed.any { it.endMillis == b.startMillis } } ||
                        state.lived.orEmpty().any { it.label == b.label && !it.cancelled && (it.endMillis == b.startMillis || it.endMillis == cutAt && b.startMillis == cutAt + 1) }
                    )
                val inLonger = inside.any { it.label != b.label && it.startMillis <= b.startMillis && it.endMillis >= b.endMillis && it.endMillis - it.startMillis > b.endMillis - b.startMillis }
                val inRest = around.rests.any { it.startMillis <= b.startMillis && b.endMillis < it.endMillis }
                out += Event.Started(b.label, b.startMillis, b.endMillis, again = again, byUser = b.byUser, inLonger = inLonger, inRest = inRest)
            }
            for (a in inside) if (a.endMillis <= toMillis) out += Event.Ended(a.label, a.startMillis, a.endMillis, a.conducted, a.byUser)
            events += out.sortedWith(compareBy({ it.atMillis }, { if (it is Event.Started) 1 else 0 }))
        }
        return state.copy(atMillis = toMillis, coming = pieces.filter { it.startMillis >= bound })
            .let { if (toMillis > at && ChipMode.leaves(state.baseMode)) it.withRests(state.rests + Rest(at, toMillis, state.baseMode), specs) else it }
            .withLived(
                state.lived.orEmpty() + entered.filter { !it.byUser }.map { Lived(it.label, it.startMillis, it.endMillis) } +
                    puts.filter { it.cancelled && begins(it) }.map { Lived(it.label, it.startMillis, it.endMillis, cancelled = true) },
                specs,
            )
            .withActives(inside.filter { it.endMillis > toMillis })
    }

    /** How far back a rule reads. */
    private fun reach(specs: List<Spec>): Long =
        maxOf(REACH_MILLIS, (specs.maxOfOrNull { it.cadenceMillis + it.durationMillis } ?: 0L) + 2 * DynamicPeriods.STRETCH_LONG_MILLIS)

    /** [list], what follows on in one mode in one piece, as far back as a rule can read. */
    private fun State.withRests(list: List<Rest>, specs: List<Spec>): State {
        val floor = atMillis - reach(specs)
        val out = ArrayList<Rest>()
        for (r in list.filter { it.endMillis > it.startMillis }.sortedBy { it.startMillis }) {
            val last = out.lastOrNull()
            if (last != null && last.mode == r.mode && r.startMillis <= last.endMillis) out[out.size - 1] = last.copy(endMillis = maxOf(last.endMillis, r.endMillis)) else out += r
        }
        return copy(rests = out.filter { it.endMillis > floor })
    }

    /** The machine told where the line went in which mode up to [untilMillis]: [passed], instead of what it went through itself. */
    fun knowing(state: State, passed: List<Rest>, specs: List<Spec>, untilMillis: Long = state.atMillis): State =
        state.withRests(
            passed.filter { it.startMillis < state.atMillis }.map { it.copy(endMillis = minOf(it.endMillis, state.atMillis)) } +
                state.rests.map { it.copy(startMillis = maxOf(it.startMillis, untilMillis)) },
            specs,
        )

    /**
     * The machine told of the seconds the user acted in on the devices of the account ([secondsIn]: those of a stretch), wherever
     * [around] rests the eyes behind it: where the work that used them there has been removed, those points still do. The ones it went
     * through itself, it knows to the millisecond.
     */
    fun knowingActions(state: State, around: Around, secondsIn: (Span) -> List<Long>): State {
        val from = state.atMillis - ACTIONS_REACH_MILLIS
        val known = state.actions.mapTo(HashSet()) { it.floorDiv(1000) }
        val said = merged(around.rests + around.looking + around.sleeps)
            .map { Span(maxOf(it.startMillis, from), minOf(it.endMillis, state.atMillis)) }.filter { it.endMillis > it.startMillis }
            // (a second the rest begins or ends in is no point inside it)
            .flatMap { rest -> secondsIn(rest).filter { it !in known && it * 1000 >= rest.startMillis && it * 1000 + 1000 <= rest.endMillis } }
        return if (said.isEmpty()) state else state.copy(actions = thinned(state.actions + said.map { it * 1000 }, state.atMillis))
    }

    /** [list] as far back as a rule can read. */
    private fun State.withLived(list: List<Lived>, specs: List<Spec>): State {
        val floor = atMillis - reach(specs)
        return copy(lived = list.filter { it.endMillis > floor }.distinct().sortedWith(compareBy({ it.startMillis }, { it.label })))
    }

    /** Is there no "exhausting the eyes" where the chip is, at [at], wherever it comes from? */
    fun restsAt(state: State, at: Long, around: Around): Boolean =
        ChipMode.restsEyes(state.baseMode) || (activesOf(state) + state.coming).isNotEmpty() || state.lived.orEmpty().any { it.cancelled && at < it.endMillis } ||
            state.rests.any { ChipMode.restsEyes(it.mode) && it.startMillis <= at && at <= it.endMillis } ||
            listOf(around.rests, around.looking, around.sleeps).any { l -> l.any { it.startMillis <= at && at < it.endMillis } }

    /**
     * **A "user action" at [atMillis]** (*"a point in time with a user action on a device also has "exhausting the eyes""*): the line
     * is moved there; a break it is in ends there, unfinished, and what is ahead is read again from there. Nothing where the
     * line is in no rest: "exhausting the eyes" is there already.
     */
    fun act(state: State, atMillis: Long, around: Around, specs: List<Spec>, events: MutableList<Event>? = null): State {
        if (atMillis < state.atMillis) return state
        // (one that would begin right at the action begins right after it)
        val s = upTo(state, atMillis, around, specs, events)
        val inside = activesOf(s)
        val cancelled = s.lived.orEmpty().filter { it.cancelled && it.endMillis > atMillis }
        if (!restsAt(s, atMillis, around) && EyeBreaks.ahead(line(s, around, specs), atMillis, atMillis + 1).isEmpty()) return s
        // (the user's own, and one the app conducts, stay: the action is a point taken out of them)
        val cut = inside.filter { !it.byUser && !it.conducted }
        events?.addAll(cut.map { Event.Cut(it.label, it.startMillis, atMillis) })
        val short = (specs.minOfOrNull { it.durationMillis } ?: 0L) - 2
        val lived = (s.lived.orEmpty() - cancelled.toSet()).mapNotNull { b ->
            when {
                cut.any { it.label == b.label && it.startMillis == b.startMillis } -> b.copy(endMillis = atMillis).takeIf { it.endMillis > it.startMillis }
                // A piece between two actions, shorter than every break: too short to count for anything.
                b.endMillis - b.startMillis < short && b.startMillis - 1 in s.actions && b.endMillis in s.actions -> null
                else -> b
            }
        }
        return s.copy(actions = thinned(s.actions + atMillis, atMillis), coming = emptyList()).withLived(lived, specs).withActives(inside - cut.toSet())
    }

    /**
     * The points that can still change an answer: one whose neighbours are so close that no whole stretch fits between
     * them says nothing more than they do — 10 s (a 20s break), 15 minutes (a rest) where the next is an hour old: a 5min break is due by then.
     */
    internal fun thinned(actions: List<Long>, now: Long): List<Long> {
        val sorted = actions.filter { it > now - ACTIONS_REACH_MILLIS }.distinct().sorted()
        val out = ArrayList<Long>()
        for ((i, a) in sorted.withIndex()) {
            val next = sorted.getOrNull(i + 1)
            if (next != null && out.isNotEmpty()) {
                val near = if (next > now - 60 * 60_000L) 10_000L else DynamicPeriods.STRETCH_LONG_MILLIS
                if (next - out.last() < near) continue
            }
            out += a
        }
        return out
    }

    /**
     * What the modes ask of the chip changed at the line: what it was up to there, it is [mode] from there on. A break the line is in
     * that [mode] refuses ends there ("The mode at the chip" can only change what is at the chip), and what it was to go on with goes.
     */
    fun switchMode(state: State, mode: Int, events: MutableList<Event>? = null): State {
        if (state.baseMode == mode) return state
        val at = state.atMillis
        val s = state.copy(baseMode = mode)
        val cut = activesOf(s).filter { !it.byUser && !it.conducted && ChipMode.refuses(mode, it.label) }
        val gone = s.lived.orEmpty().filter { it.cancelled && it.endMillis > at && ChipMode.refuses(mode, it.label) }
        if (cut.isEmpty() && gone.isEmpty() && s.coming.none { ChipMode.refuses(mode, it.label) }) return s
        events?.addAll(cut.map { Event.Cut(it.label, it.startMillis, at, byMode = true) })
        val lived = (s.lived.orEmpty() - gone.toSet()).mapNotNull { b ->
            if (cut.any { it.label == b.label && it.startMillis == b.startMillis }) b.copy(endMillis = at).takeIf { it.endMillis > it.startMillis } else b
        }
        return s.copy(lived = lived, coming = s.coming.filterNot { ChipMode.refuses(mode, it.label) }).withActives(activesOf(s) - cut.toSet())
    }

    /**
     * PRD §15 **"Look away now"**: the app conducts a 20 s break from the line — a 20s break, so it anchors the next. Inside
     * a 20s break already, it is that break. It is never banked: it is recorded as the conducted panel once it completes.
     */
    fun conduct(state: State, specs: List<Spec>, events: MutableList<Event>? = null): State {
        val spec = specs.firstOrNull { it.label == LABEL_20S } ?: return state
        if (activesOf(state).any { it.label == LABEL_20S }) return state
        val a = Active(LABEL_20S, state.atMillis, state.atMillis + spec.durationMillis, conducted = true)
        events?.add(Event.Started(a.label, a.startMillis, a.endMillis, conducted = true))
        return state.withLived(state.lived.orEmpty() + Lived(a.label, a.startMillis, a.endMillis), specs).withActives(activesOf(state) + a)
    }

    /**
     * **History read again**: the breaks behind the line are [banked] (and [dynamic], the 20s breaks the app conducted),
     * less those the user removed. A break whose end the machine knows keeps it.
     */
    fun absorbHistory(state: State, specs: List<Spec>, banked: List<BankedBreak> = emptyList(), dynamic: List<Span> = emptyList()): State {
        val byLabel = specs.associateBy { it.label }
        val own = state.lived.orEmpty()
        val known = own.mapTo(HashSet()) { it.label to it.startMillis }
        val history =
            banked.mapNotNull { b ->
                val s = byLabel[b.label] ?: return@mapNotNull null
                // One longer than its kind was cut by the user's actions and placed again after each: its last piece is the one that
                // counts. One that the machine holds a piece of says nothing more.
                if (b.startMillis > state.atMillis || b.endMillis <= b.startMillis) return@mapNotNull null
                if (own.any { it.label == b.label && !it.cancelled && it.startMillis < b.endMillis && b.startMillis < it.endMillis }) return@mapNotNull null
                Lived(b.label, maxOf(b.startMillis, b.endMillis - s.durationMillis), b.endMillis)
            } +
                dynamic.filter { it.startMillis <= state.atMillis && it.endMillis > it.startMillis }.map { Lived(LABEL_20S, it.startMillis, it.endMillis) }
        val all = (own + history.filter { (it.label to it.startMillis) !in known })
            .filterNot { b -> !b.cancelled && byLabel[b.label]?.let { removedOver(it, b.startMillis, b.endMillis) } == true }
        return state.withLived(all, specs)
    }

    /** [state] knowing of these cancelled breaks too. */
    fun alsoCancelled(state: State, cancelled: List<Lived>, specs: List<Spec>): State =
        if (cancelled.isEmpty()) state else state.withLived(state.lived.orEmpty() + cancelled, specs)

    /** Does a removal of [spec]'s break ([Spec.removed]) cover part of `[start, end)`? */
    fun removedOver(spec: Spec, start: Long, end: Long): Boolean = spec.removed.any { it.startMillis < end && start < it.endMillis }

    /** [span] without [holes], merged and in order. */
    private fun without(span: Span, holes: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        var from = span.startMillis
        for (h in holes) {
            if (h.endMillis <= from) continue
            if (h.startMillis >= span.endMillis) break
            if (h.startMillis > from) out += Span(from, h.startMillis)
            from = h.endMillis
        }
        if (from < span.endMillis) out += Span(from, span.endMillis)
        return out
    }

    internal fun merged(spans: List<Span>): List<Span> {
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
        if ((activesOf(state) + state.coming).all { it.label in labels } && state.lived.orEmpty().all { it.label in labels }) return state
        return state.copy(lived = state.lived?.filter { it.label in labels }, coming = state.coming.filter { it.label in labels }).withActives(activesOf(state).filter { it.label in labels })
    }

    /** One break the machine places, or a piece of one: `[startMillis, endMillis)`. */
    data class Placed(val label: String, val startMillis: Long, val endMillis: Long) {
        /** When its rule asked for it, where it starts before that: at the start of the rest it was due in or right after. */
        var pulledFromMillis: Long? = null
            internal set
    }

    /**
     * The breaks as they fall, up to [untilMillis]: those the line is in, whole, then every one ahead. [cancelled] is handed where the
     * others would be, the rests they are in covering them.
     */
    fun predict(state: State, untilMillis: Long, around: Around, specs: List<Spec>, cancelled: MutableList<Span>? = null): List<Placed> {
        val until = untilMillis + EyeBreaks.reachBack(specs)
        if (cancelled != null) for (b in state.lived.orEmpty()) if (b.cancelled && b.endMillis > state.atMillis) cancelled += Span(b.startMillis, b.endMillis)
        val ahead = EyeBreaks.puts(line(state, around, specs), state.atMillis).takeWhile { it.dueMillis < until }.flatMap { p ->
            if (p.cancelled && cancelled != null && p.startMillis < untilMillis) cancelled += Span(p.startMillis, p.endMillis)
            p.pieces.map { s -> Placed(p.label, s.startMillis, s.endMillis).also { if (s.startMillis < p.dueMillis) it.pulledFromMillis = p.dueMillis } }
        }.filter { it.startMillis < untilMillis }
        return (activesOf(state).filter { !it.byUser }.map { Placed(it.label, it.startMillis, it.endMillis) } + state.coming.map { Placed(it.label, it.startMillis, it.endMillis) } + ahead)
            .distinct().sortedWith(compareBy({ it.startMillis }, { it.label }))
    }
}
