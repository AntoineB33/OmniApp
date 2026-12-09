package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.ContextPair
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * Anomaly 2026-11-26: *"in 'Contexts and states' for the element 'Minimum Time', I must find the minimum time of all task
 * elements. If the user never changed minimum time, then there will only be two pairs"* — the tasks at 45 minutes, then
 * "no state" over every other context; a task changed is a third pair, the first one less that task. Each pair is a
 * context field (pop-up window B: every context in its results, the pair's added) and a states field. Anomaly 2026-11-27
 * (*"the third contexts-states pair hasn't any context, so why is it appearing?"*): no empty pair is listed; the row's menu
 * creates one.
 */
class ActionContextPairsTest {
    private fun account(vararg minutes: Pair<String, Int>): SchedulerState =
        SchedulerState.empty().let { empty ->
            empty.copy(tasks = empty.tasks + minutes.associate { (id, m) -> TaskId(id) to Task(TaskId(id), id.uppercase(), minimumMinutes = m) })
        }

    private fun tasks(state: SchedulerState) = SearchDomain.results(state, setOf(Kind.Task), "").filter { it.kind == Kind.Task }

    private fun pairs(state: SchedulerState) = SearchDomain.actionContextPairs(state, AddedAction.TaskMinimumTime, tasks(state))

    private fun keys(vararg ids: String) = ids.map { SearchDomain.taskKey(TaskId(it)) }.toSet()

    @Test
    // User 2026-12-09: no "no state" pair over the elements of other kinds (one put in a pair turns the row red).
    fun minimum_time_never_changed_is_one_pair_of_every_task() {
        val pairs = pairs(account("a" to 45, "b" to 45, "c" to 45))
        assertEquals(1, pairs.size)
        assertEquals(keys("a", "b", "c"), pairs[0].keys!!.toSet())
        assertEquals(true, pairs[0].stated)
    }

    @Test
    fun a_task_whose_minimum_time_changed_leaves_the_first_pair_for_a_second() {
        val pairs = pairs(account("a" to 45, "b" to 30, "c" to 45))
        assertEquals(2, pairs.size)
        assertEquals(keys("a", "c"), pairs[0].keys!!.toSet())
        assertEquals(keys("b"), pairs[1].keys!!.toSet())
    }

    @Test
    fun a_binned_pair_keeps_its_place_and_its_elements_are_in_no_pair() {
        val pairs = SearchDomain.withoutPair(pairs(account("a" to 45, "b" to 30, "c" to 45)), 0)
        assertEquals(2, pairs.size)
        assertEquals(true, pairs[0].removed)
        assertEquals(keys("a", "c"), SearchDomain.contextsInNoPair(pairs, keys("a", "b", "c").toList(), null).toSet())
    }

    @Test
    fun the_no_state_pair_is_every_kind_but_the_action_s() {
        val others = SearchDomain.otherContextKinds(AddedAction.TaskMinimumTime)
        assertEquals(false, Kind.Task in others)
        assertEquals(true, Kind.Alarm in others && Kind.Context in others)
    }

    @Test
    fun a_created_pair_is_empty_last_and_given_contexts_adds_no_other() {
        val created = SearchDomain.withNewPair(listOf(ContextPair(listOf("Alarm/a"), true)))
        assertEquals(listOf(ContextPair(listOf("Alarm/a"), true), ContextPair(emptyList(), true)), created)
        assertEquals(
            listOf(ContextPair(listOf("Alarm/a"), true), ContextPair(listOf("Timer/t"), true)),
            SearchDomain.withPairValues(created, 1, listOf("Timer/t")),
        )
    }

    @Test
    fun pop_up_b_lists_every_context_and_holds_the_pair_s_added() {
        val config = SearchDomain.contextFieldConfig(listOf("Task/a"))
        assertEquals(SearchDomain.CONTEXT_KINDS, config.kinds)
        assertEquals(listOf("Task/a"), config.added)
    }
    /**
     * User rule 2026-11-26 (*"A search window with every search configuration off is supposed to list every single element
     * of the app"*): the "no state" pair holds every element of the other kinds — an alarm, a chrono — and no task.
     */
    @Test
    fun the_no_state_pair_lists_every_element_of_the_other_kinds() {
        val state = account("a" to 45).copy(
            alarms = listOf(org.example.project.scheduler.model.AlarmEntry(id = "x", label = "wake", timeOfDayMinutes = 420)),
            chronos = listOf(org.example.project.scheduler.model.ChronoEntry(id = "c", label = "c")),
        )
        val keys = SearchDomain.otherContextKeys(state, AddedAction.TaskMinimumTime)
        assertEquals(true, "Alarm/x" in keys && "Chrono/c" in keys, keys.toString())
        assertEquals(false, keys.any { it.startsWith("Task/") }, keys.toString())
    }
}
