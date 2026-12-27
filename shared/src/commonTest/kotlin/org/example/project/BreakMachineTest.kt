package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.EyeBreaks
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * The line moved over the screen breaks ([BreakMachine]): entered where `docs/scheduler/default constraints and optimization goals.md`
 * has them, cut by a "user action" or a mode, entered again after it. WHERE they fall is judged apart (`spec/EyeBreaksTest`).
 */
class BreakMachineTest {
    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val T0 = 1_000_000_000_000L
    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)

    /** The line at [T0], the end of a night. */
    private val night = listOf(Span(T0 - 9 * HOUR, T0)).let { EyeBreaks.Around(rests = it, sleeps = it) }
    private val morning = BreakMachine.initial(T0)

    private fun started(events: List<Event>, label: String) = events.filterIsInstance<Event.Started>().filter { it.label == label }

    @Test
    fun the_default_breaks_are_the_rules_lengths_and_gaps() {
        assertEquals(
            listOf(Triple(LABEL_5MIN, 5 * MIN, HOUR)),
            specs.map { Triple(it.label, it.durationMillis, it.cadenceMillis) },
        )
    }

    @Test
    fun after_a_night_a_break_every_hour() {
        val events = ArrayList<Event>()
        val s = BreakMachine.advance(morning, T0 + 2 * HOUR + 6 * MIN, night, specs, events)
        assertEquals(listOf(60L, 125L), started(events, LABEL_5MIN).map { (it.startMillis - T0) / MIN })
        assertTrue(BreakMachine.activesOf(s).any { it.label == LABEL_5MIN })
    }

    @Test
    fun moving_the_line_in_steps_or_at_once_gives_the_same_breaks() {
        val once = ArrayList<Event>()
        val a = BreakMachine.advance(morning, T0 + 9 * HOUR, night, specs, once)
        val steps = ArrayList<Event>()
        var s = morning
        while (s.atMillis < T0 + 9 * HOUR) s = BreakMachine.advance(s, minOf(T0 + 9 * HOUR, s.atMillis + 7 * MIN + 13 * SEC), night, specs, steps)
        assertEquals(once.sortedBy { it.toString() }, steps.sortedBy { it.toString() })
        assertEquals(a, s)
        assertEquals(BreakMachine.predict(morning, T0 + 9 * HOUR, night, specs).map { it.startMillis to it.label }.toSet(), once.filterIsInstance<Event.Started>().map { it.startMillis to it.label }.toSet())
    }

    /** "user action" → "intensive screen tasks": the point cuts the break, and its rule places it again right after. */
    @Test
    fun an_action_in_a_break_cuts_it_and_it_starts_again_right_after() {
        val events = ArrayList<Event>()
        var s = BreakMachine.advance(morning, T0 + HOUR + 2 * MIN, night, specs)
        s = BreakMachine.act(s, T0 + HOUR + 3 * MIN, night, specs, events)
        assertEquals(Event.Cut(LABEL_5MIN, T0 + HOUR, T0 + HOUR + 3 * MIN), events.single())
        events.clear()
        s = BreakMachine.advance(s, T0 + HOUR + 10 * MIN, night, specs, events)
        val again = started(events, LABEL_5MIN).single()
        assertEquals(T0 + HOUR + 3 * MIN + 1, again.startMillis)
        assertTrue(again.again, "it was announced already")
        assertEquals(again.startMillis + 5 * MIN, events.filterIsInstance<Event.Ended>().single { it.label == LABEL_5MIN }.endMillis)
    }

    @Test
    fun an_action_outside_a_rest_changes_nothing() {
        val s = BreakMachine.advance(morning, T0 + 10 * MIN, night, specs)
        assertEquals(s.copy(atMillis = T0 + 11 * MIN), BreakMachine.act(s, T0 + 11 * MIN, night, specs))
    }

    /** A mode does what it says where the chip is: what is ahead is what the line meets once a device is unlocked. */
    @Test
    fun a_lock_moves_no_break_ahead_of_the_chip() {
        val locked = BreakMachine.switchMode(morning, MODE_AWAY)
        assertEquals(MODE_AWAY, BreakMachine.effectiveMode(locked))
        fun ahead(s: BreakMachine.State) = BreakMachine.predict(s, T0 + 9 * HOUR, night, specs).map { it.label to (it.startMillis - T0) / SEC }
        assertEquals(ahead(morning), ahead(locked))
        val inside = BreakMachine.advance(morning, T0 + HOUR + MIN, night, specs)
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(inside))
        assertEquals(MODE_AT_SCREEN, BreakMachine.effectiveMode(morning))
    }

    /** With every screen off nothing is asked of the chip: a break goes on in a lock, and begins in one. */
    @Test
    fun a_lock_keeps_no_break_out() {
        val events = ArrayList<Event>()
        var s = BreakMachine.advance(morning, T0 + HOUR + 2 * MIN, night, specs)
        s = BreakMachine.switchMode(s, MODE_AWAY, events)
        assertEquals(emptyList(), events)
        s = BreakMachine.advance(s, T0 + HOUR + 6 * MIN, night, specs, events)
        assertEquals(T0 + HOUR + 5 * MIN, events.filterIsInstance<Event.Ended>().single { it.label == LABEL_5MIN }.endMillis)
        // Locked two minutes before it is due, unlocked two minutes into it: an action, so it starts again, and nobody was told yet.
        events.clear()
        s = BreakMachine.switchMode(BreakMachine.advance(morning, T0 + 58 * MIN, night, specs), MODE_AWAY)
        s = BreakMachine.act(BreakMachine.advance(s, T0 + 62 * MIN, night, specs, events), T0 + 62 * MIN, night, specs, events)
        s = BreakMachine.advance(BreakMachine.switchMode(s, MODE_AT_SCREEN), T0 + 63 * MIN, night, specs, events)
        BreakMachine.advance(BreakMachine.act(s, T0 + 63 * MIN, night, specs, events), T0 + 64 * MIN, night, specs, events)
        assertEquals(
            listOf(Triple(60L, false, false), Triple(62L, true, true), Triple(63L, true, false)),
            started(events, LABEL_5MIN).map { Triple((it.startMillis - T0) / MIN, it.again, it.untold) },
        )
    }

    /** *"Mode rules win over user edits"*: the break the user placed is not where the mode refuses it, and goes on once it ends. */
    @Test
    fun a_mode_that_refuses_breaks_wins_over_one_the_user_placed() {
        val mine = specs.map { if (it.label == LABEL_5MIN) it.copy(placed = listOf(Span(T0 + 30 * MIN, T0 + 40 * MIN))) else it }
        fun inIt(s: BreakMachine.State) = BreakMachine.activesOf(s).filter { it.byUser }.map { (it.startMillis - T0) / MIN to (it.endMillis - T0) / MIN }
        var s = BreakMachine.advance(morning, T0 + 32 * MIN, night, mine)
        assertEquals(listOf(30L to 40L), inIt(s))
        s = BreakMachine.switchMode(s, ChipMode.INTENSIVE)
        assertEquals(emptyList(), inIt(s))
        s = BreakMachine.advance(s, T0 + 37 * MIN, night, mine)
        assertEquals(emptyList(), inIt(s))
        s = BreakMachine.advance(BreakMachine.switchMode(s, MODE_AT_SCREEN), T0 + 38 * MIN, night, mine)
        assertEquals(listOf(37L to 40L), inIt(s))
        // Two minutes and three: no whole break. One begins with the three, which are spared, so the next is an hour after it.
        assertEquals(T0 + 102 * MIN, BreakMachine.dueOf(BreakMachine.advance(s, T0 + 45 * MIN, night, mine), LABEL_5MIN, night, mine))
    }

    /** A mode of screen tasks ends the break the line is in: it is due again, whole, when the mode ends. */
    @Test
    fun a_mode_that_refuses_a_break_ends_it_and_it_comes_whole_after_it() {
        val events = ArrayList<Event>()
        var s = BreakMachine.advance(morning, T0 + HOUR + 2 * MIN, night, specs)
        s = BreakMachine.switchMode(s, ChipMode.INTENSIVE, events)
        assertEquals(Event.Cut(LABEL_5MIN, T0 + HOUR, T0 + HOUR + 2 * MIN, byMode = true), events.single())
        s = BreakMachine.advance(s, T0 + HOUR + 6 * MIN, night, specs, events)
        s = BreakMachine.switchMode(s, MODE_AT_SCREEN, events)
        assertEquals(1, events.size, "nothing begins in that mode")
        BreakMachine.advance(s, T0 + HOUR + 12 * MIN, night, specs, events)
        assertEquals((T0 + HOUR + 6 * MIN) / SEC, started(events, LABEL_5MIN).single().startMillis / SEC)
        assertEquals(5 * MIN, started(events, LABEL_5MIN).single().let { it.endMillis - it.startMillis })
    }

    /** A break that falls due in a lock is taken there, and the next is an hour of work after it. */
    @Test
    fun a_lock_a_break_was_due_in_has_it() {
        var s = BreakMachine.switchMode(BreakMachine.advance(morning, T0 + 50 * MIN, night, specs), MODE_AWAY)
        s = BreakMachine.switchMode(BreakMachine.advance(s, T0 + 70 * MIN, night, specs), ChipMode.INTENSIVE)
        assertEquals(125L, (BreakMachine.dueOf(s, LABEL_5MIN, night, specs)!! - T0) / MIN)
    }

    /** At a screen, in the modes on by default, a break that is due is right after the chip however far it goes; the screens off, it begins. */
    @Test
    fun a_break_due_at_a_screen_waits_for_the_screens_to_be_off() {
        val events = ArrayList<Event>()
        var s = BreakMachine.advance(BreakMachine.switchMode(morning, ChipMode.INTENSIVE), T0 + 80 * MIN, night, specs, events)
        assertEquals(emptyList(), events)
        assertEquals(T0 + 80 * MIN + 1, BreakMachine.dueOf(s, LABEL_5MIN, night, specs))
        s = BreakMachine.advance(BreakMachine.switchMode(s, MODE_AWAY, events), T0 + 86 * MIN, night, specs, events)
        assertEquals(80L, (started(events, LABEL_5MIN).single().startMillis - T0) / MIN)
        assertEquals(85L, (events.filterIsInstance<Event.Ended>().single().endMillis - T0) / MIN)
        assertEquals(145L, (BreakMachine.dueOf(s, LABEL_5MIN, night, specs)!! - T0) / MIN)
    }

    @Test
    fun a_break_the_user_placed_meets_the_rule_and_is_never_the_machines() {
        val placed = Span(T0 + 40 * MIN, T0 + 45 * MIN)
        val mine = specs.map { if (it.label == LABEL_5MIN) it.copy(placed = listOf(placed)) else it }
        val events = ArrayList<Event>()
        BreakMachine.advance(morning, T0 + 110 * MIN, night, mine, events)
        assertEquals(listOf(T0 + 40 * MIN to true, T0 + 105 * MIN to false), started(events, LABEL_5MIN).map { it.startMillis to it.byUser })
        val ahead = BreakMachine.predict(morning, T0 + 110 * MIN, night, mine)
        assertTrue(ahead.none { it.label == LABEL_5MIN && it.startMillis == placed.startMillis })
    }

    @Test
    fun history_gives_back_what_the_line_lived() {
        val banked = listOf(BankedBreak(LABEL_5MIN, T0 + 30 * MIN, T0 + 35 * MIN))
        val s = BreakMachine.absorbHistory(BreakMachine.initial(T0 + 40 * MIN), specs, banked)
        assertEquals(T0 + 95 * MIN, BreakMachine.dueOf(s, LABEL_5MIN, night, specs))
        assertEquals(s, BreakMachine.absorbHistory(s, specs, banked))
        // Removed by the user: the line holds it no more.
        val removed = specs.map { if (it.label == LABEL_5MIN) it.copy(removed = listOf(Span(T0 + 31 * MIN, T0 + 32 * MIN))) else it }
        assertEquals(T0 + HOUR, BreakMachine.dueOf(BreakMachine.absorbHistory(s, removed, banked), LABEL_5MIN, night, specs))
    }

    /** What a build before 2026-12-27 lived: its 15 minutes are away from the screen too, its 20 seconds no more. */
    @Test
    fun the_breaks_of_an_older_build_are_read() {
        val banked = listOf(BankedBreak("15min", T0 + 30 * MIN, T0 + 45 * MIN), BankedBreak("20s", T0 + 50 * MIN, T0 + 50 * MIN + 20 * SEC))
        assertEquals(T0 + 105 * MIN, BreakMachine.dueOf(BreakMachine.absorbHistory(BreakMachine.initial(T0 + 55 * MIN), specs, banked), LABEL_5MIN, night, specs))
        val stored = BreakMachine.initial(T0 + 55 * MIN).copy(lived = banked.map { BreakMachine.Lived(it.label, it.startMillis, it.endMillis) })
        assertEquals(T0 + 105 * MIN, BreakMachine.dueOf(BreakMachine.withSpecs(stored, specs), LABEL_5MIN, night, specs))
    }

    @Test
    fun the_machine_round_trips_and_a_row_of_an_older_build_says_it_holds_no_history() {
        val s = BreakMachine.act(BreakMachine.advance(morning, T0 + HOUR + 2 * MIN, night, specs), T0 + HOUR + 3 * MIN, night, specs)
        assertEquals(s, Json.decodeFromString(BreakMachine.State.serializer(), Json.encodeToString(BreakMachine.State.serializer(), s)))
        val old = Json { ignoreUnknownKeys = true }.decodeFromString(
            BreakMachine.State.serializer(),
            """{"atMillis":$T0,"baseMode":1,"dues":{"20s":[${T0 + MIN}]},"drag":{"label":"5min","dueMillis":$T0},"stretchStart":$T0}""",
        )
        assertEquals(null, old.lived)
        assertEquals(emptyList(), old.rests)
    }
}
