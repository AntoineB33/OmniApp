package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.TimerDomain
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-16 (*"in the group that involves the three timers, if one of the timers has a different minute count, the
 * minute field is empty there. If timer A and B suddenly share the same minute count but not timer C, and there was no
 * group involving only timer A and B, then this group is created"*), and the right-click rows every input offers
 * (*"Every input component allowing the user to directly change the value … / to trigger an action … has a right-click
 * option"*).
 */
class ValueGroupsTest {
    /** Paused timers: their countdown does not move with the clock. */
    private fun account(vararg minutes: Long) = SchedulerState.empty().copy(
        timers = minutes.mapIndexed { i, m -> TimerEntry(id = "t$i", label = "T$i", remainingMillis = m * 60_000L) },
    )

    private fun groups(state: SchedulerState) =
        SearchDomain.ActionsSource(SearchDomain.resolve(state, state.timers.map { "Timer/" + it.id }, { emptyMap() }), SearchDomain.Config(), values = state).groups

    private fun names(group: SearchDomain.ActionGroup) = group.members.map { it.name }.toSet()

    @Test
    fun two_timers_sharing_a_minute_count_the_third_lacks_are_a_group() {
        val state = account(5, 5, 7)
        val made = groups(state).filter { it.shares.isNotEmpty() }
        val ab = made.singleOrNull { names(it) == setOf("T0", "T1") }
        assertTrue(ab != null, "a group of T0 and T1: " + groups(state).map { it.title })
        assertTrue(ab.shares.any { it.startsWith("countdown minutes") }, ab.shares.toString())
        assertTrue(AddedAction.TimerRun in ab.actions, "its countdown is the run's, over both")
        assertTrue(made.none { names(it).size == 3 }, "every timer shares the hours: that group is the kind's own")
    }

    @Test
    fun timers_sharing_everything_or_nothing_make_no_new_group() {
        assertTrue(groups(account(5, 5, 5)).none { it.shares.isNotEmpty() })
        assertTrue(groups(account(1, 2, 3)).none { it.shares.isNotEmpty() })
        // Two timers: the kind's group is already that pair.
        assertTrue(groups(account(5, 5)).none { it.shares.isNotEmpty() })
    }

    @Test
    fun no_state_no_value_group() {
        val state = account(5, 5, 7)
        val plain = SearchDomain.ActionsSource(SearchDomain.resolve(state, state.timers.map { "Timer/" + it.id }, { emptyMap() }), SearchDomain.Config()).groups
        assertTrue(plain.none { it.shares.isNotEmpty() })
    }

    @Test
    fun a_countdown_field_is_a_value_read_off_each_timer_and_given_to_others() {
        val timer = TimerEntry(id = "t", remainingMillis = (2 * 3600 + 7 * 60 + 9) * 1000L)
        assertEquals(2, SearchDomain.countdownComponent(timer, TimerDomain.TimerField.HOURS, 0L))
        assertEquals(7, SearchDomain.countdownComponent(timer, TimerDomain.TimerField.MINUTES, 0L))
        assertEquals(9, SearchDomain.countdownComponent(timer, TimerDomain.TimerField.SECONDS, 0L))
        TimerDomain.TimerField.entries.forEach { field ->
            val action = SearchDomain.countdownActionOf(field)
            assertEquals(field, SearchDomain.countdownFieldOf(action))
            assertTrue(SearchDomain.isValueAction(action), "$action is a value")
            assertTrue(!SearchDomain.hasElementSelector(action), "$action has its pairs, not B")
        }
        assertNull(SearchDomain.countdownFieldOf(AddedAction.TimerRun))
    }

    /** Every action: a value (its pairs), B, a part of another, or named in the exceptions with why. */
    @Test
    fun every_action_offers_its_right_click_row_or_says_why_not() {
        val bare = AddedAction.entries.filter {
            it !in SearchDomain.RETIRED_ACTIONS && it !in SearchDomain.PART_ACTIONS && !SearchDomain.isValueAction(it) &&
                !SearchDomain.hasElementSelector(it) && it !in SearchDomain.NO_SELECTOR_ACTIONS
        }
        assertEquals(emptyList(), bare)
        // An exception names no action that is a value, nor one whose B the user asked for by name.
        val needless = SearchDomain.NO_SELECTOR_ACTIONS.keys.filter { SearchDomain.isValueAction(it) && it !in SearchDomain.ANY_ELEMENT_VALUE_ACTIONS || it in SearchDomain.SELECTOR_ACTIONS }
        assertEquals(emptyList(), needless, "exceptions over a value or a B the user asked for")
        assertTrue(SearchDomain.NO_SELECTOR_ACTIONS.values.all { it.isNotBlank() })
    }
}
