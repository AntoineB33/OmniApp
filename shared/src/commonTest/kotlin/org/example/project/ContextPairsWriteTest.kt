package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.ContextPair
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.PairsOutcome
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-11-27: *"When clicking the 'contexts' field, the added elements list represent all the contexts of this
 * pair. If the user changes it, then it is … a question of what are the contexts of this pair, which are now changed. Of
 * course if the change makes no sense (with a warning message in 'Contexts and states'), then the change is not saved"* —
 * and, the same day, a change that makes sense is written at once ([SearchDomain.contextPairsOutcome]).
 */
class ContextPairsWriteTest {
    private val action = AddedAction.TaskMinimumTime

    private fun account(vararg minutes: Pair<String, Int>): SchedulerState =
        SchedulerState.empty().let { empty ->
            empty.copy(tasks = empty.tasks + minutes.associate { (id, m) -> TaskId(id) to Task(TaskId(id), id.uppercase(), minimumMinutes = m) })
        }

    private fun key(id: String) = SearchDomain.taskKey(TaskId(id))

    private fun elements(state: SchedulerState) =
        SearchDomain.results(state, setOf(Kind.Task), "").filter { it.kind == Kind.Task }.associateBy(SearchDomain::keyOf)

    private fun outcome(state: SchedulerState, pairs: List<ContextPair>): PairsOutcome {
        val derived = SearchDomain.actionContextPairs(state, action, elements(state).values.toList())
        return SearchDomain.contextPairsOutcome(state, action, Kind.Task, pairs, derived, elements(state), others = null) { it }
    }

    // a and c at 45 (pair 0), b at 30 (pair 1): no "no state" pair (user 2026-12-09).
    private val state = account("a" to 45, "b" to 30, "c" to 45)

    @Test
    fun a_context_moved_into_another_pair_is_given_that_pair_s_state() {
        val moved = listOf(
            ContextPair(listOf(key("a"), key("c"), key("b")), true),
            ContextPair(emptyList(), true),
        )
        val writes = (outcome(state, moved) as PairsOutcome.Writes).writes
        assertEquals(1, writes.size)
        assertEquals(listOf(key("b")), writes.single().to.map(SearchDomain::keyOf))
        var next = state
        for (w in writes) SearchDomain.addedIntents(next, w.to, w.command, 0L).forEach { next = SchedulerReducer.reduce(next, it) }
        assertEquals(45, next.tasks.getValue(TaskId("b")).minimumMinutes, "b now holds its new pair's state")
        assertEquals(1, SearchDomain.actionContextPairs(next, action, elements(next).values.toList()).size, "the account's pairs are those")
    }

    /**
     * User 2026-12-09 (*"a bin button for every pair"*; *"As long as this parent row is red, the element-value before it is
     * red are still applied"*): the pair of a and c binned, they are in no pair — red, said at length, nothing written; moved
     * into b's, they are given b's value, the later pair still the one the account holds at its place.
     */
    @Test
    fun a_binned_pair_is_red_until_its_elements_are_moved_then_they_take_the_other_s_value() {
        val derived = SearchDomain.actionContextPairs(state, action, elements(state).values.toList())
        val binned = SearchDomain.withoutPair(derived, 0)
        val red = outcome(state, binned) as PairsOutcome.Problem
        assertTrue(red.problem.warning.contains("in no context-state"))
        assertTrue(red.problem.info.contains("nothing of the change is written"))
        val moved = SearchDomain.withPairValues(binned, 1, listOf(key("b"), key("a"), key("c")))
        val writes = (outcome(state, moved) as PairsOutcome.Writes).writes
        var next = state
        for (w in writes) SearchDomain.addedIntents(next, w.to, w.command, 0L).forEach { next = SchedulerReducer.reduce(next, it) }
        assertEquals(listOf(30, 30, 30), listOf("a", "b", "c").map { next.tasks.getValue(TaskId(it)).minimumMinutes })
    }

    @Test
    fun the_pairs_as_the_account_holds_them_write_nothing() {
        val derived = SearchDomain.actionContextPairs(state, action, elements(state).values.toList())
        assertEquals(PairsOutcome.Writes(emptyList()), outcome(state, derived))
    }

    @Test
    fun a_change_that_makes_no_sense_writes_nothing_and_says_why() {
        val inNone = listOf(ContextPair(listOf(key("a"), key("c")), true), ContextPair(emptyList(), true))
        assertTrue((outcome(state, inNone) as PairsOutcome.Problem).problem.warning.contains("in no context-state"))
        val inTwo = listOf(ContextPair(listOf(key("a"), key("c"), key("b")), true), ContextPair(listOf(key("b")), true))
        assertTrue((outcome(state, inTwo) as PairsOutcome.Problem).problem.warning.contains("in two"))
        val noState = listOf(ContextPair(listOf(key("a"), key("c")), true), ContextPair(listOf(key("b")), false))
        assertTrue((outcome(state, noState) as PairsOutcome.Problem).problem.warning.contains("cannot have no state"))
        val foreign = listOf(ContextPair(listOf(key("a"), key("c"), "Alarm/x"), true), ContextPair(listOf(key("b")), true))
        assertTrue((outcome(state, foreign) as PairsOutcome.Problem).problem.warning.contains("not tasks") ||
            (outcome(state, foreign) as PairsOutcome.Problem).problem.warning.contains("not task"))
        // A new pair gathering a (45) and b (30): no state of its own to give either.
        val mixed = listOf(ContextPair(listOf(key("c")), true), ContextPair(emptyList(), true), ContextPair(listOf(key("a"), key("b")), true))
        assertTrue((outcome(state, mixed) as PairsOutcome.Problem).problem.warning.contains("different states"))
    }

    /** Every action whose state is read off the element can be given it, but those that show the element (each its own). */
    @Test
    fun a_state_read_off_an_element_can_be_given_to_another() {
        val rows = elements(state).values.toList()
        assertNotNull(SearchDomain.actionStateWrites(state, AddedAction.TaskMinimumTime, rows[0], rows.drop(1)))
        assertNotNull(SearchDomain.actionStateWrites(state, AddedAction.ElementParents, rows[0], rows.drop(1)))
        assertEquals(emptyList(), SearchDomain.actionStateWrites(state, AddedAction.TaskEdit, rows[0], rows.drop(1)))
    }
}
