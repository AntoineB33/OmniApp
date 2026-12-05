package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.PresenceEvolution
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.evolutionsWithTasks
import org.example.project.ui.newProblems

/**
 * User 2026-12-05: *"The user clicks on the field of R1, which opens Z. The added elements list section Q of Z has a down
 * arrow D associated to a context that makes some search configuation elements on here, which makes Q show only task T.
 * The user adds S to Q, so now the set of states of the context of D changed. Except if this modification creates an
 * error, in which case a warning message appears in the action section of W, and D is now associated to another context
 * C, and if the user cancel its change, C will exist only by being referenced by a history unit."*
 *
 * And: *"the actions section A of the window W doesn't have the same background right-click menu (since it has the bg
 * menu of W plus the one of A), the difference comes from the set associated to the context of the bg menu of A."*
 */
class HeldFieldContextTest {
    private val field = "action/T/TaskPresenceFormula/tasks that get it"
    private val row = "action/T/TaskPresenceFormula"

    /** "P" holding "A", "B", "C"; e1 gives A 60 % of P, e2 gives B 30 % of P: coherent. */
    private fun account(): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = null)
        fun freeRoot() = s.lists[s.rootListId]!!.cellIds.last()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(freeRoot(), "P"))
        for (title in listOf("A", "B", "C")) {
            val p = s.tasks.values.first { it.title == "P" }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[p.childListId!!]!!.cellIds.last(), title))
        }
        val p = id(s, "P")
        return SchedulerReducer.reduce(
            s,
            SchedulerIntent.SetPresenceEvolutions(
                listOf(
                    PresenceEvolution("e1", listOf(id(s, "A")), p, 1, emptyList(), "0.6"),
                    PresenceEvolution("e2", listOf(id(s, "B")), p, 1, emptyList(), "0.3"),
                ),
            ),
        )
    }

    private fun id(s: SchedulerState, title: String): TaskId = s.tasks.values.first { it.title == title }.id

    private fun e1(s: SchedulerState) = s.presenceEvolutions.single { it.id == "e1" }

    @Test
    fun a_change_that_makes_an_error_is_held_in_a_context_of_its_own_and_undone_lives_in_history_alone() {
        val s = account()
        val a = listOf(e1(s))
        // C added to e1: A 60 % + C 60 % + B 30 % of P is over 100 %.
        val wanted = listOf(id(s, "A"), id(s, "C"))
        val candidate = evolutionsWithTasks(s, a, e1(s).taskIds, wanted)
        assertTrue(newProblems(s, s.copy(presenceEvolutions = candidate)).isNotEmpty(), "the change makes an error")
        // So the field holds it in its context C; the account is left as it was.
        val keys = wanted.map(SearchDomain::taskKey)
        val held = SchedulerReducer.reduce(s, SchedulerIntent.SetContextDefaults(ContextDomain.withHeld(s.contextDefaults, field, SearchDomain.Config(added = keys))))
        assertEquals(keys, assertNotNull(ContextDomain.heldOf(held.contextDefaults, field)).added, "what Q shows: C's state")
        assertEquals(listOf(id(s, "A")), e1(held).taskIds, "the account keeps the coherent tasks")
        // The action row of W says so.
        assertEquals(listOf("tasks that get it"), ContextDomain.heldFieldsOf(held.contextDefaults, row))
        assertNotNull(ContextDomain.heldWarning(ContextDomain.heldFieldsOf(held.contextDefaults, row)))
        assertNull(ContextDomain.heldWarning(ContextDomain.heldFieldsOf(held.contextDefaults, "action/other")))
        // Kept across a restart.
        assertEquals(held.contextDefaults, SchedulerStateCodec.decode(SchedulerStateCodec.encode(held))!!.contextDefaults)
        // Cancelled: C is gone from the account, held by the History Unit alone (Ctrl+Y brings it back).
        val undone = SchedulerReducer.reduce(held, SchedulerIntent.Undo)
        assertNull(ContextDomain.heldOf(undone.contextDefaults, field))
        assertEquals(keys, ContextDomain.heldOf(SchedulerReducer.reduce(undone, SchedulerIntent.Redo).contextDefaults, field)?.added)
    }

    @Test
    fun a_change_that_makes_no_error_is_written_and_takes_the_held_context_away_in_one_unit() {
        val s = account()
        val held = SchedulerReducer.reduce(
            s,
            SchedulerIntent.SetContextDefaults(
                ContextDomain.withHeld(s.contextDefaults, field, SearchDomain.Config(added = listOf(id(s, "A"), id(s, "C")).map(SearchDomain::taskKey))),
            ),
        )
        // e1 at 35 % now: A, C and B are all of P — the tasks held are coherent once given.
        val lower = held.copy(presenceEvolutions = held.presenceEvolutions.map { if (it.id == "e1") it.copy(formula = "0.35") else it })
        val a = listOf(e1(lower))
        val candidate = evolutionsWithTasks(lower, a, e1(lower).taskIds, listOf(id(s, "A"), id(s, "C")))
        assertEquals(emptyList(), newProblems(lower, lower.copy(presenceEvolutions = candidate)))
        val written = SchedulerReducer.reduce(
            lower,
            SchedulerIntent.SetPresenceEvolutions(candidate, contextDefaults = ContextDomain.withHeld(lower.contextDefaults, field, null)),
        )
        assertEquals(listOf(id(s, "A"), id(s, "C")), e1(written).taskIds)
        assertNull(ContextDomain.heldOf(written.contextDefaults, field), "D is back on the account's context")
        // One History Unit: undone, both come back together.
        val undone = SchedulerReducer.reduce(written, SchedulerIntent.Undo)
        assertEquals(listOf(id(s, "A")), e1(undone).taskIds)
        assertNotNull(ContextDomain.heldOf(undone.contextDefaults, field))
        // And the unit is kept across a restart.
        val restored = SchedulerStateCodec.decode(SchedulerStateCodec.encode(written))!!
        val restoredUndone = SchedulerReducer.reduce(restored, SchedulerIntent.Undo)
        assertEquals(listOf(id(s, "A")), e1(restoredUndone).taskIds)
        assertNotNull(ContextDomain.heldOf(restoredUndone.contextDefaults, field))
    }

    @Test
    fun a_sections_background_menu_is_its_own_context_the_windows_and_the_sections_entries() {
        val window = ContextDomain.configOf(emptyList(), ContextDomain.menuContextId("SearchPartsMenu", rightClick = true)).entries
        val section = ContextDomain.configOf(emptyList(), ContextDomain.menuContextId(ContextDomain.SECTION_BACKGROUND_MENU, rightClick = true)).entries
        assertTrue(window.none { it.startsWith("section ") }, "the window's background lists the window's entries: $window")
        assertEquals(window, section.take(window.size), "a section's lists the window's first")
        assertTrue("section the actions" in section && "section 2 the actions" in section, "then the sections' own")
    }
}
