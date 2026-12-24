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
import org.example.project.scheduler.model.TaskTimeRange

/**
 * **The line moved over the three screen breaks**: what it has entered, what the user's actions cut, and the next instant
 * something happens. WHERE the breaks fall is [EyeBreaks]' alone, read from what is behind the line — nothing here is
 * deduced and carried, so nothing has to be re-derived when history is rewritten.
 *
 * The line enters each break where it falls; a "user action" in it cuts it there ([act]), and the rules place it again right
 * of the action. **In the user's mode "rest"** ([MODE_AWAY]: no device of the account unlocked, or the app asleep and the
 * line catching up) *"the chip is excluded"* from the breaks that fall due: none of them begins, the line pushes them on. One
 * it is in goes on to its end, an action in it or not, and what something else cut is made up for ([EyeBreaks]). What the line
 * goes through then is a rest ([State.rests]).
 */
object BreakMachine {

    /** How far back [State.lived] is kept besides the last break of each kind: past every rule's window. */
    private const val LIVED_REACH_MILLIS = 3L * 60 * 60_000

    private const val ACTIONS_REACH_MILLIS = 2L * 24 * 60 * 60_000

    /** How far ahead the next break is looked for: past a night, its hour and the longest cadence. */
    private const val SEARCH_MILLIS = 3L * 24 * 60 * 60_000
    private const val NEAR_MILLIS = 20 * 60_000L

    /** A break the line is inside: banked the moment it starts, ended at [endMillis] unless an action cuts it. */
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

    /** A break behind the line, whole or cut short (its last piece only: it is the one its rule counts from, and what makes up for it). */
    @Serializable
    data class Lived(val label: String, val startMillis: Long, val endMillis: Long)

    /** A stretch the line went through in mode "rest": no "exhausting the eyes" there. */
    @Serializable
    data class Rest(val startMillis: Long, val endMillis: Long)

    /**
     * The machine at the instant [atMillis] of the line. Persisted with the banked record ([FrozenScreenBreaks.machine]),
     * so a restart continues from it.
     */
    @Serializable
    data class State(
        val atMillis: Long,
        /** The mode the devices report, in force from [atMillis] on: in [MODE_AWAY] none that falls due begins. */
        val baseMode: Int,
        /** The first of the breaks the line is in ([others] holds the rest: breaks of different labels may overlap). */
        val active: Active? = null,
        val others: List<Active> = emptyList(),
        /** Null in a row a build before 2026-12-12 wrote: not continued from, rebuilt from history. */
        val lived: List<Lived>? = null,
        /** The "user action" points that fell in a rest, thinned to those that can still change a rule's answer ([thinned]). */
        val actions: List<Long> = emptyList(),
        /** Where the line went in mode "rest", as far back as a rule can read. A row an older build wrote has none. */
        val rests: List<Rest> = emptyList(),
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
            /** It was cut by an action and starts again right after it, or goes on from one the user placed: already announced. */
            val again: Boolean = false,
            /** The user placed it ([Spec.placed]): their period, never banked nor drawn as the machine's. */
            val byUser: Boolean = false,
            /** Another break the line is in holds the whole of it: a 20s break due during a 5min or 15min one. */
            val inLonger: Boolean = false,
            /** A rest known ahead (a night and its hour, a "no screen" period) holds it and goes on after it. */
            val inRest: Boolean = false,
        ) : Event {
            override val atMillis: Long get() = startMillis
        }

        /** A "user action" at [atMillis] in a break, or ([byBreak]) a 15min break beginning in a 5min one: it ends there, unfinished. */
        data class Cut(val label: String, val startMillis: Long, override val atMillis: Long, val byBreak: Boolean = false) : Event

        /** A break the line was in ended. */
        data class Ended(val label: String, val startMillis: Long, val endMillis: Long, val conducted: Boolean = false) : Event {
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

    /** The mode the line shows: [MODE_ON_BREAK] inside a break, the devices' otherwise. */
    fun effectiveMode(state: State): Int = if (state.baseMode == MODE_AT_SCREEN && activesOf(state).isNotEmpty()) MODE_ON_BREAK else state.baseMode

    /** The merged, sorted stretches without "exhausting the eyes" that [periods] make, but the locks: the machine carries those ([State.rests]). */
    fun chainsOf(periods: List<RestrictivePeriod>): List<Span> =
        chainsOfSpans(periods.filter { PeriodKinds.coversNoScreen(it.kind) && !it.locked }.map { Span(it.startMillis, it.endMillis) })

    /** What the rules read at [state]. */
    private fun behind(state: State, chains: List<Span>, specs: List<Spec>): EyeBreaks.Behind =
        EyeBreaks.Behind(
            breaks = state.lived.orEmpty().map { EyeBreaks.Break(it.label, it.startMillis, it.endMillis) } +
                specs.flatMap { s -> s.placed.map { EyeBreaks.Break(s.label, it.startMillis, it.endMillis) } },
            actions = state.actions,
            rests = chains + state.rests.map { Span(it.startMillis, it.endMillis) },
            refused = specs.filter { it.refused.isNotEmpty() }.associate { it.label to it.refused },
            specs = specs,
        )

    /** **The next instant the machine changes at**; null when nothing will happen. */
    fun nextEventMillis(state: State, chains: List<Span>, specs: List<Spec>): Long? {
        val at = state.atMillis
        val known = listOfNotNull(
            activesOf(state).minOfOrNull { it.endMillis },
            // A break the user placed ahead: the line enters it at its start.
            specs.mapNotNull { s -> s.placed.firstOrNull { it.startMillis > at }?.startMillis }.minOrNull(),
        ).minOrNull()
        // (in mode "rest" none falls due: the next is asked for again when a device is unlocked)
        val falls = state.baseMode != MODE_AWAY
        val until = known ?: (at + SEARCH_MILLIS)
        val behind = behind(state, chains, specs)
        // (near first: working through a due break, the next one is a millisecond away at every key)
        val near = minOf(until, at + NEAR_MILLIS)
        val next = EyeBreaks.walked(behind, at, near, falls = falls).firstOrNull() ?: if (near < until) EyeBreaks.walked(behind, at, until, falls = falls).firstOrNull() else null
        return listOfNotNull(known, next?.startMillis).minOrNull()
    }

    /** Where [label]'s next break starts at this state of the line. */
    fun dueOf(state: State, label: String, chains: List<Span>, specs: List<Spec>): Long? =
        EyeBreaks.walked(behind(state, chains, specs), state.atMillis, state.atMillis + SEARCH_MILLIS).firstOrNull { it.label == label }?.startMillis

    /**
     * **The line moves to [toMillis]** in the mode it is in ([State.baseMode]): every break it meets is entered, every one it
     * leaves ends. In mode "rest" it meets the user's own and what a piece is owed, none that falls due, and the way is a rest.
     */
    fun advance(state: State, toMillis: Long, chains: List<Span>, specs: List<Spec>, events: MutableList<Event>? = null): State {
        if (toMillis < state.atMillis) return state
        val at = state.atMillis
        val cutAt = state.actions.lastOrNull()
        val resting = state.baseMode == MODE_AWAY
        val entered =
            (if (toMillis == at) emptyList() else EyeBreaks.ahead(behind(state, chains, specs), at, toMillis + 1, falls = !resting))
                .map { Active(it.label, it.startMillis, it.endMillis) } +
                specs.flatMap { s ->
                    s.placed.filter { it.startMillis <= toMillis && it.endMillis > at && activesOf(state).none { a -> a.byUser && a.label == s.label && a.startMillis == it.startMillis } }
                        .map { Active(s.label, it.startMillis, it.endMillis, byUser = true) }
                }
        // A 15min break that begins in the 5min one the line is in takes its place there.
        val fifteens = entered.filter { it.label == LABEL_15MIN }.map { it.startMillis }
        val cut = activesOf(state).filter { it.label == LABEL_5MIN && !it.byUser && !it.conducted }
            .mapNotNull { a -> fifteens.filter { a.startMillis < it && it < a.endMillis }.minOrNull()?.let { a to it } }.toMap()
        val inside = activesOf(state) - cut.keys + entered
        if (events != null) {
            val out = ArrayList<Event>()
            for ((c, x) in cut) out += Event.Cut(c.label, c.startMillis, x, byBreak = true)
            for (b in entered) {
                val again = !b.byUser && cutAt != null && b.startMillis == cutAt + 1 && state.lived.orEmpty().any { it.label == b.label && it.endMillis == cutAt }
                val goesOn = !b.byUser && specs.any { s -> s.label == b.label && s.placed.any { it.endMillis == b.startMillis } }
                val inLonger = inside.any { it.label != b.label && it.startMillis <= b.startMillis && it.endMillis > b.endMillis }
                val inRest = chains.any { it.startMillis <= b.startMillis && b.endMillis < it.endMillis }
                out += Event.Started(b.label, b.startMillis, b.endMillis, again = again || goesOn, byUser = b.byUser, inLonger = inLonger, inRest = inRest)
            }
            for (a in inside) if (a.endMillis <= toMillis) out += Event.Ended(a.label, a.startMillis, a.endMillis, a.conducted)
            events += out.sortedWith(compareBy({ it.atMillis }, { if (it is Event.Started) 1 else 0 }))
        }
        val lived = state.lived.orEmpty().map { b -> cut.entries.firstOrNull { (c, _) -> c.label == b.label && c.startMillis == b.startMillis }?.let { (_, x) -> b.copy(endMillis = x) } ?: b }
        return state.copy(atMillis = toMillis)
            .let { if (resting && toMillis > at) it.withRests(state.rests + Rest(at + 1, toMillis + 1)) else it }
            .withLived(lived + entered.filter { !it.byUser }.map { Lived(it.label, it.startMillis, it.endMillis) }, specs)
            .withActives(inside.filter { it.endMillis > toMillis })
    }

    /** [list] merged, as far back as a rule can read: what is recent, and the last one a long break counts from. */
    private fun State.withRests(list: List<Rest>): State {
        val merged = chainsOfSpans(list.map { Span(it.startMillis, it.endMillis) })
        val floor = atMillis - LIVED_REACH_MILLIS
        // (an action takes its point out of it: what is left on one side must be long enough)
        val long = merged.lastOrNull { s ->
            val ends = listOf(s.startMillis - 1) + actions.filter { it >= s.startMillis && it < s.endMillis } + s.endMillis
            ends.zipWithNext().any { (a, b) -> b - a > DynamicPeriods.STRETCH_LONG_MILLIS }
        }
        return copy(rests = merged.filter { it.endMillis > floor || it == long }.map { Rest(it.startMillis, it.endMillis) })
    }

    /** The machine told where no device of the account was unlocked up to [untilMillis]: [away], instead of what it went through itself. */
    fun knowing(state: State, away: List<TaskTimeRange>, untilMillis: Long = state.atMillis): State =
        // (a stretch known by its two ends holds the positions after its start up to its end)
        state.withRests(
            (away.map { s -> Rest(s.startEpochMillis + 1, minOf(s.endEpochMillis, state.atMillis) + 1) } +
                state.rests.map { Rest(maxOf(it.startMillis, untilMillis + 1), it.endMillis) }).filter { it.endMillis > it.startMillis },
        )

    /** [list] as far back as a rule can read: what is recent, and the last break of each kind. */
    private fun State.withLived(list: List<Lived>, specs: List<Spec>): State {
        val floor = atMillis - LIVED_REACH_MILLIS
        val last = specs.mapNotNull { s -> list.filter { it.label == s.label }.maxByOrNull { it.endMillis } }
        return copy(lived = list.filter { it.endMillis > floor || it in last }.distinct().sortedWith(compareBy({ it.startMillis }, { it.label })))
    }

    /**
     * **A "user action" at [atMillis]** (`default_scheduler_rules.md`: *"user action" → "exhausting the eyes"*): the line is
     * moved there; a break the line is in ends there, unfinished, and its rule places it again right of the action. Nothing
     * where the line is in no rest: "exhausting the eyes" is there already.
     */
    fun act(state: State, atMillis: Long, chains: List<Span>, specs: List<Spec>, events: MutableList<Event>? = null): State {
        val s = advance(state, atMillis, chains, specs, events)
        if (s.atMillis != atMillis) return s
        val inside = activesOf(s)
        if (inside.isEmpty() && chains.none { it.startMillis <= atMillis && atMillis < it.endMillis } && s.rests.none { it.startMillis <= atMillis && atMillis < it.endMillis }) return s
        // (the user's own, and one the app conducts, stay: the action is a point taken out of them)
        val cut = inside.filter { !it.byUser && !it.conducted }
        events?.addAll(cut.map { Event.Cut(it.label, it.startMillis, atMillis) })
        val lived = s.lived.orEmpty().mapNotNull { b ->
            when {
                cut.any { it.label == b.label && it.startMillis == b.startMillis } -> b.copy(endMillis = atMillis).takeIf { it.endMillis > it.startMillis }
                // The piece before the one just cut, between two actions: too short to be a rest, it says nothing more. (One that
                // starts elsewhere may go on from a rest, which it makes longer.)
                b.startMillis - 1 in state.actions && cut.any { it.label == b.label && it.startMillis == b.endMillis + 1 && it.startMillis < atMillis } -> null
                else -> b
            }
        }
        return s.copy(actions = thinned(s.actions + atMillis, atMillis)).withLived(lived, specs).withActives(inside - cut.toSet())
    }

    /**
     * The points that can still change an answer: one whose neighbours are so close that no whole stretch fits between
     * them says nothing more than they do — 10 s in the last hour (a 20s break), 15 minutes before it (a rest).
     */
    internal fun thinned(actions: List<Long>, now: Long): List<Long> {
        val sorted = actions.filter { it > now - ACTIONS_REACH_MILLIS }.distinct().sorted()
        val out = ArrayList<Long>()
        for ((i, a) in sorted.withIndex()) {
            val next = sorted.getOrNull(i + 1)
            val near = if (a > now - 60 * 60_000L) 10_000L else DynamicPeriods.STRETCH_LONG_MILLIS
            if (next != null && out.isNotEmpty() && next - out.last() < near) continue
            out += a
        }
        return out
    }

    /** The devices' mode changed at the line: what it was up to there, it is [mode] from there on. */
    fun switchMode(state: State, mode: Int): State = if (state.baseMode == mode) state else state.copy(baseMode = mode)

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
                if (own.any { it.label == b.label && it.startMillis < b.endMillis && b.startMillis < it.endMillis }) return@mapNotNull null
                Lived(b.label, maxOf(b.startMillis, b.endMillis - s.durationMillis), b.endMillis)
            } +
                dynamic.filter { it.startMillis <= state.atMillis && it.endMillis > it.startMillis }.map { Lived(LABEL_20S, it.startMillis, it.endMillis) }
        val all = (own + history.filter { (it.label to it.startMillis) !in known })
            .filterNot { b -> byLabel[b.label]?.let { removedOver(it, b.startMillis, b.endMillis) } == true }
        return state.withLived(all, specs)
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
        if (activesOf(state).all { it.label in labels } && state.lived.orEmpty().all { it.label in labels }) return state
        return state.copy(lived = state.lived?.filter { it.label in labels }).withActives(activesOf(state).filter { it.label in labels })
    }

    /** One break the machine places: `[startMillis, endMillis)`. */
    data class Placed(val label: String, val startMillis: Long, val endMillis: Long) {
        /** [EyeBreaks.Break.pulledFromMillis]. */
        var pulledFromMillis: Long? = null
            internal set
    }

    /** The breaks as they fall, up to [untilMillis]: those the line is in, whole, then every one ahead. */
    fun predict(state: State, untilMillis: Long, chains: List<Span>, specs: List<Spec>): List<Placed> =
        (activesOf(state).filter { !it.byUser }.map { Placed(it.label, it.startMillis, it.endMillis) } +
            EyeBreaks.ahead(behind(state, chains, specs), state.atMillis, untilMillis).map { b -> Placed(b.label, b.startMillis, b.endMillis).also { it.pulledFromMillis = b.pulledFromMillis } })
            .distinct().sortedWith(compareBy({ it.startMillis }, { it.label }))
}
