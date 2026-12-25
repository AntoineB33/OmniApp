package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.EyeBreaks
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * The line moved over the three screen breaks ([BreakMachine]): entered where `docs/scheduler/default_scheduler_rules_english.md`
 * places them, cut by a "user action" or a mode, entered again after it. WHERE they fall is judged apart (`spec/EyeBreaksTest`).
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
            listOf(Triple(LABEL_20S, 20 * SEC, 20 * MIN), Triple(LABEL_5MIN, 5 * MIN, HOUR), Triple(LABEL_15MIN, 15 * MIN, 2 * HOUR)),
            specs.map { Triple(it.label, it.durationMillis, it.cadenceMillis) },
        )
    }

    @Test
    fun after_a_night_a_break_every_20_minutes_a_5min_one_after_an_hour_and_a_15min_one_after_two() {
        val events = ArrayList<Event>()
        val s = BreakMachine.advance(morning, T0 + 2 * HOUR + 10 * MIN, night, specs, events)
        assertEquals(listOf(T0 + HOUR), started(events, LABEL_5MIN).map { it.startMillis }.take(1))
        assertEquals(T0 + 2 * HOUR, started(events, LABEL_15MIN).single().startMillis)
        assertTrue(BreakMachine.activesOf(s).any { it.label == LABEL_15MIN })
        assertTrue(started(events, LABEL_20S).size >= 4)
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

    /** "user action" → "exhausting the eyes": the point cuts the break, and its rule places it again right after. */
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
        val locked = BreakMachine.switchMode(morning, ChipMode.RESTING)
        assertEquals(ChipMode.RESTING, BreakMachine.effectiveMode(locked))
        fun ahead(s: BreakMachine.State) = BreakMachine.predict(s, T0 + 9 * HOUR, night, specs).map { it.label to (it.startMillis - T0) / SEC }
        assertEquals(ahead(morning), ahead(locked))
        val inside = BreakMachine.advance(morning, T0 + HOUR + MIN, night, specs)
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(inside))
        assertEquals(MODE_AT_SCREEN, BreakMachine.effectiveMode(morning))
    }

    /** *Mode "resting when locked" → … no "looking 20 feet away …"*: every break is one, so it ends at the lock and is due again, whole, at the return. */
    @Test
    fun a_lock_in_a_break_ends_it_and_it_comes_whole_at_the_return() {
        val events = ArrayList<Event>()
        var s = BreakMachine.advance(morning, T0 + HOUR + 2 * MIN, night, specs)
        s = BreakMachine.switchMode(s, ChipMode.RESTING, events)
        assertEquals(Event.Cut(LABEL_5MIN, T0 + HOUR, T0 + HOUR + 2 * MIN, byMode = true), events.single())
        s = BreakMachine.advance(s, T0 + HOUR + 6 * MIN, night, specs, events)
        s = BreakMachine.switchMode(s, MODE_AT_SCREEN, events)
        assertEquals(1, events.size, "nothing begins in a lock")
        BreakMachine.advance(s, T0 + HOUR + 12 * MIN, night, specs, events)
        assertEquals((T0 + HOUR + 6 * MIN) / SEC, started(events, LABEL_5MIN).single().startMillis / SEC)
        assertEquals(5 * MIN, started(events, LABEL_5MIN).single().let { it.endMillis - it.startMillis })
    }

    /** *"the end of a continuous no "exhausting the eyes" stretch of 15 minutes"*: a lock that long is one. */
    @Test
    fun a_lock_of_15_minutes_stands_for_the_longer_breaks() {
        var s = BreakMachine.switchMode(BreakMachine.advance(morning, T0 + 50 * MIN, night, specs), ChipMode.RESTING)
        s = BreakMachine.switchMode(BreakMachine.advance(s, T0 + 65 * MIN, night, specs), MODE_AT_SCREEN)
        assertEquals(65 * 60L, (BreakMachine.dueOf(s, LABEL_20S, night, specs)!! - T0) / SEC, "nobody looked 20 feet away in it")
        // (that 20s break at the return goes on with the rest, which ends with it)
        assertEquals((65 + 60) * 60L + 20, (BreakMachine.dueOf(s, LABEL_5MIN, night, specs)!! - T0) / SEC)
        assertEquals((65 + 120) * 60L + 20, (BreakMachine.dueOf(s, LABEL_15MIN, night, specs)!! - T0) / SEC)
    }

    @Test
    fun look_away_now_is_a_20s_break_and_makes_the_next_one() {
        val s = BreakMachine.conduct(BreakMachine.advance(morning, T0 + 5 * MIN, night, specs), specs)
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(s))
        assertEquals(T0 + 25 * MIN + 20 * SEC, BreakMachine.dueOf(s, LABEL_20S, night, specs))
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
        // It is "looking 20 feet away" for more than 20 seconds: no 20s break until 20 minutes after it.
        assertEquals(listOf(20 * MIN, 65 * MIN), ahead.filter { it.label == LABEL_20S && it.startMillis < T0 + 70 * MIN }.map { it.startMillis - T0 })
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
