package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.ContextPair
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-12-09 (*"if the user wants to apply this value to other elements at once, a button would show all pairs
 * (element selector - value selector) of the app, starting with the pair involving E"*; *"'Contexts and states' is just an
 * example"*): an action row whose value is read off each element has the "every value" button
 * ([SearchDomain.hasValuePairs]); it lists the pairs of "Contexts and states" with the row's own element's pair first.
 */
class EveryValuePairsTest {
    private fun account(vararg minutes: Pair<String, Int>): SchedulerState =
        SchedulerState.empty().let { empty ->
            empty.copy(
                tasks = empty.tasks + minutes.associate { (id, m) -> TaskId(id) to Task(TaskId(id), id.uppercase(), minimumMinutes = m) },
                timers = listOf(TimerEntry(id = "t", label = "tea")),
            )
        }

    private fun tasks(state: SchedulerState) = SearchDomain.results(state, setOf(Kind.Task), "").filter { it.kind == Kind.Task }

    private fun task(state: SchedulerState, id: String) = tasks(state).first { SearchDomain.keyOf(it) == SearchDomain.taskKey(TaskId(id)) }

    private fun timer(state: SchedulerState) = SearchDomain.results(state, setOf(Kind.Timer), "").first { it.kind == Kind.Timer }

    private fun keys(vararg ids: String) = ids.map { SearchDomain.taskKey(TaskId(it)) }.toSet()

    @Test
    fun the_asked_element_s_pair_comes_first_then_no_state_then_the_rest() {
        val state = account("a" to 45, "b" to 30, "c" to 45)
        val pairs = SearchDomain.actionContextPairs(state, AddedAction.TaskMinimumTime, tasks(state), first = keys("b"))
        assertEquals(keys("b"), pairs[0].keys!!.toSet())
        assertEquals(ContextPair(null, stated = false), pairs[1])
        assertEquals(keys("a", "c"), pairs[2].keys!!.toSet())
        assertEquals(3, pairs.size)
    }

    @Test
    fun the_asked_element_in_the_largest_pair_leaves_the_order_as_it_was() {
        val state = account("a" to 45, "b" to 30, "c" to 45)
        val asked = SearchDomain.actionContextPairs(state, AddedAction.TaskMinimumTime, tasks(state), first = keys("a"))
        assertEquals(SearchDomain.actionContextPairs(state, AddedAction.TaskMinimumTime, tasks(state)), asked)
    }

    @Test
    fun a_value_read_off_each_element_has_the_button() {
        val state = account("a" to 45)
        assertEquals(true, SearchDomain.hasValuePairs(state, AddedAction.TaskMinimumTime, listOf(task(state, "a"))))
        assertEquals(true, SearchDomain.hasValuePairs(state, AddedAction.TimerDuration, listOf(timer(state))))
        // About any element, each holding its own: its parents.
        assertEquals(true, SearchDomain.hasValuePairs(state, AddedAction.ElementParents, listOf(task(state, "a"))))
    }

    @Test
    fun a_command_an_action_showing_the_element_or_one_about_a_set_has_none() {
        val state = account("a" to 45)
        val a = listOf(task(state, "a"))
        // A command: nothing held.
        assertEquals(false, SearchDomain.hasValuePairs(state, AddedAction.TaskEdit, a))
        // What it reads is whether it can act, not a value chosen.
        assertEquals(false, SearchDomain.hasValuePairs(state, AddedAction.TaskStartNow, a))
        // A run is chosen (user 2026-12-09): idle, running or paused.
        assertEquals(true, SearchDomain.hasValuePairs(state, AddedAction.TimerRun, listOf(timer(state))))
        // About a set as such: the account's sound.
        assertEquals(false, SearchDomain.hasValuePairs(state, AddedAction.SoundVolume, a))
        // Not the action's kind.
        assertEquals(false, SearchDomain.hasValuePairs(state, AddedAction.TaskMinimumTime, listOf(timer(state))))
    }
}
