package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * The line moved over the three screen breaks ([BreakMachine]): entered where `docs/scheduler/default_scheduler_rules.md`
 * places them, cut by a "user action", entered again after it. WHERE they fall is judged apart (`spec/EyeBreaksTest`).
 */
class BreakMachineTest {
    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val T0 = 1_000_000_000_000L
    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)

    /** The line at [T0], the end of a night. */
    private val night = listOf(Span(T0 - 9 * HOUR, T0))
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

    /** What is ahead of a line in mode "rest" is what it will meet once a device is unlocked: it is pushed on as the line goes. */
    @Test
    fun the_mode_alone_moves_no_break_ahead() {
        val away = BreakMachine.switchMode(morning, MODE_AWAY)
        assertEquals(MODE_AWAY, BreakMachine.effectiveMode(away))
        assertEquals(BreakMachine.predict(morning, T0 + 9 * HOUR, night, specs), BreakMachine.predict(away, T0 + 9 * HOUR, night, specs))
        val inside = BreakMachine.advance(morning, T0 + HOUR + MIN, night, specs)
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(inside))
        assertEquals(MODE_AT_SCREEN, BreakMachine.effectiveMode(morning))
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
        // The 20s break due 20 seconds into it starts with it: the three roll back (the user, 2026-12-23).
        assertTrue(ahead.any { it.label == LABEL_20S && it.startMillis == placed.startMillis })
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
