package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.example.project.scheduler.domain.PressBinding
import org.example.project.scheduler.domain.PressDomain
import org.example.project.scheduler.domain.PressDomain.ButtonDoes
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.changedElements

/**
 * User rule 2026-11-29: *"Any button/field that open a window do it because they have this behavior defined in their action
 * section or the action section of the window itself, so it is something the user can change, like practically everything in
 * the app."* — walked: *"Add a row named 'yo' … This row will have a button on it that opens a pop-up window with nothing in
 * the search section and the added elements list section."* A row's button is what its element's own "Clicks and keys" says
 * a click on it does (`PressBinding`); the pop-up it opens is its own, kept with it. `docs/new-user-walks.md`.
 */
class RowButtonPressTest {
    private val yo = Task(id = TaskId("yo"), title = "yo")
    private val yoKey = SearchDomain.taskKey(yo.id)
    private val state = SchedulerState.empty().let { it.copy(tasks = it.tasks + (yo.id to yo)) }

    @Test
    fun a_row_has_a_button_only_once_its_clicks_and_keys_give_it_one() {
        assertEquals(ButtonDoes.None, PressDomain.buttonOf(state.pressBindings, yoKey), "no element has one by itself")
        val popUp = PressDomain.withButton(state.pressBindings, listOf(yoKey), ButtonDoes.PopUp)
        assertEquals(ButtonDoes.PopUp, PressDomain.buttonOf(popUp, yoKey))
        assertEquals(listOf(PressBinding("$yoKey|ButtonClick", yoKey, "ButtonClick", "PopUp")), popUp)
        // Its pop-up set, then the button made to open the element: what the pop-up was set to is kept for when it comes back.
        val set = PressDomain.withPopupConfig(popUp, yoKey, PressDomain.EMPTY_POPUP.copy(kinds = setOf(Kind.Alarm), query = "typed"))
        assertEquals(setOf(Kind.Alarm), PressDomain.popupConfigOf(set, yoKey).kinds)
        assertEquals("", PressDomain.popupConfigOf(set, yoKey).query, "what is typed in its bar is not kept")
        val open = PressDomain.withButton(set, listOf(yoKey), ButtonDoes.Open)
        assertEquals(ButtonDoes.Open, PressDomain.buttonOf(open, yoKey))
        assertEquals(set.single().config, open.single().config)
        // "No button": its row taken out.
        assertEquals(emptyList(), PressDomain.withButton(open, listOf(yoKey), ButtonDoes.None))
        // Back to how it opens: nothing stored.
        assertEquals(null, PressDomain.withPopupConfig(set, yoKey, PressDomain.EMPTY_POPUP).single().config)
    }

    /** "Nothing in the search section and the added elements list section": the pop-up lists nothing, holds nothing. */
    @Test
    fun the_pop_up_opens_on_nothing() {
        val empty = PressDomain.popupConfigOf(emptyList(), yoKey)
        assertEquals(emptyList(), empty.added)
        val listed = SearchDomain.results(state, empty.searchedKinds, empty.query, { emptyMap() }, empty.filters, empty.sorts)
        assertEquals(emptyList(), listed.map(SearchDomain::keyOf))
    }

    /** "Included elements" makes "yo" from its bar: the id it includes is the one the new task gets. */
    @Test
    fun the_included_elements_picker_makes_the_task_it_includes() {
        val (id, _) = state.allocateTaskId()
        val made = SchedulerReducer.reduce(state, SchedulerIntent.CreatePathlessTask("yo 2"))
        assertEquals("yo 2", made.tasks[id]?.title)
    }

    /** Set in one History Unit, undone by Ctrl+Z, kept by the store; an older payload has none. */
    @Test
    fun a_button_is_one_unit_kept_by_the_store() {
        val bindings = PressDomain.withButton(state.pressBindings, listOf(yoKey), ButtonDoes.PopUp)
        val given = SchedulerReducer.reduce(state, SchedulerIntent.SetPressBindings(bindings))
        assertEquals(bindings, given.pressBindings)
        val unit = given.histories.all().flatMap { it.second.units }.last()
        assertEquals(setOf(yoKey), unit.delta.changedElements.map { it.key }.toSet(), "the unit names the element")
        assertEquals(emptyList(), SchedulerReducer.reduce(given, SchedulerIntent.Undo).pressBindings)
        val read = SchedulerStateCodec.decode(SchedulerStateCodec.encode(given))!!
        assertEquals(bindings, read.pressBindings)
        assertEquals(unit.delta.changedElements, read.histories.all().flatMap { it.second.units }.last().delta.changedElements, "the unit read back")
        val older = SchedulerStateCodec.encode(state)
        assertFalse("pressBindings\":[{" in older)
        assertEquals(emptyList(), SchedulerStateCodec.decode(older)!!.pressBindings)
    }
}
