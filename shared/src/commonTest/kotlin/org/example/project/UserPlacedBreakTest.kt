package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * `default_scheduler_rules.md` reads the line, whoever put a break on it: `end of ("5min break" for ≥ 5min)` anchors the
 * next one, and `no "5min break" … on (p, p + 1h]` keeps the rule from firing. A break the user placed (added, or a break
 * dragged — `calendar_requirements.md`) is such a break: the line enters it ([BreakMachine] reads
 * [org.example.project.scheduler.domain.DynamicPeriods.Spec.placed]), and it is theirs — never banked, never drawn as the
 * machine's.
 */
class UserPlacedBreakTest {
    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val T0 = 1_000_000_000_000L

    private fun specsWith(label: String, vararg placed: Span) =
        SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS).map { if (it.label == label) it.copy(placed = placed.toList()) else it }

    private fun at(due: Long) = BreakMachine.initial(T0, emptyList()).copy(dues = mapOf(LABEL_5MIN to listOf(due)))

    @Test
    fun a_5min_break_the_user_placed_before_the_due_meets_it_and_anchors_the_next() {
        // Due at T0 + 1h; the user placed one at T0 + 40 min: inside (p, p + 1h], so the rule does not fire at T0 + 1h —
        // the next is an hour after the user's.
        val specs = specsWith(LABEL_5MIN, Span(T0 + 40 * MIN, T0 + 45 * MIN))
        val events = ArrayList<Event>()
        BreakMachine.advance(at(T0 + HOUR), T0 + 3 * HOUR, emptyList(), specs, events, BreakMachine.Policy.TAKE_POSES)
        val fives = events.filterIsInstance<Event.Started>().filter { it.label == LABEL_5MIN }
        assertEquals(listOf(T0 + 40 * MIN to true, T0 + 105 * MIN to false, T0 + 170 * MIN to false), fives.map { it.startMillis to it.byUser })
    }

    @Test
    fun a_5min_break_the_user_placed_after_the_due_leaves_the_rules_one_there() {
        val specs = specsWith(LABEL_5MIN, Span(T0 + 80 * MIN, T0 + 85 * MIN))
        val events = ArrayList<Event>()
        BreakMachine.advance(at(T0 + HOUR), T0 + 2 * HOUR, emptyList(), specs, events, BreakMachine.Policy.TAKE_POSES)
        assertEquals(
            listOf(T0 + HOUR to false, T0 + 80 * MIN to true),
            events.filterIsInstance<Event.Started>().filter { it.label == LABEL_5MIN }.map { it.startMillis to it.byUser },
        )
    }

    @Test
    fun the_prediction_draws_none_of_the_users_breaks_and_a_rebuild_reads_them_as_history() {
        val user = Span(T0 + 40 * MIN, T0 + 45 * MIN)
        val specs = specsWith(LABEL_5MIN, user)
        val placed = BreakMachine.predict(at(T0 + HOUR), T0 + 2 * HOUR, emptyList(), specs, BreakMachine.Policy.TAKE_POSES)
        assertTrue(placed.none { it.startMillis == user.startMillis }, "$placed")
        assertEquals(listOf(T0 + 105 * MIN), placed.filter { it.label == LABEL_5MIN }.map { it.startMillis })
        // Behind the line, no banked row: the user's break is the anchor history holds.
        val rebuilt = BreakMachine.rebuildFromHistory(BreakMachine.initial(T0 + 50 * MIN, specs), emptyList(), specs, banked = emptyList())
        assertEquals(listOf(T0 + 105 * MIN), BreakMachine.duesOf(rebuilt)[LABEL_5MIN])
    }

    @Test
    fun a_20s_break_the_user_placed_anchors_the_next_20_minutes_after_it() {
        val specs = specsWith(LABEL_20S, Span(T0 + 5 * MIN, T0 + 5 * MIN + 20 * SEC))
        val events = ArrayList<Event>()
        val start = BreakMachine.initial(T0, emptyList()).copy(dues = mapOf(LABEL_20S to listOf(T0 + 10 * MIN)))
        BreakMachine.advance(start, T0 + 30 * MIN, emptyList(), specs, events, BreakMachine.Policy.TAKE_POSES)
        assertEquals(
            listOf(T0 + 5 * MIN, T0 + 25 * MIN + 20 * SEC),
            events.filterIsInstance<Event.Started>().filter { it.label == LABEL_20S }.map { it.startMillis },
        )
    }
}
