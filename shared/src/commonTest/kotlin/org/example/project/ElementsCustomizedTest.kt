package org.example.project

import org.example.project.scheduler.domain.Associations
import org.example.project.scheduler.domain.CallerWindows
import org.example.project.scheduler.domain.ElementActionRows
import org.example.project.scheduler.domain.ElementCategories
import org.example.project.scheduler.domain.ElementPriorities
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.PressDomain
import org.example.project.scheduler.domain.PressDomain.Press
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `docs/general/window_row.md` § *Elements* and § *Caller*: what an element's own action section holds and lays out. */
class ElementsCustomizedTest {
    private val health = ElementTree.categoryKey(CategoryId("health"))
    private val a = "Md/md-1"
    private val b = "Md/md-2"
    private val c = "Md/md-3"
    private val account = SchedulerState.empty().copy(
        mdElements = (1..3).map { MdElement("md-$it", "# Note $it") },
        categories = listOf(Category(CategoryId("health"), "Health")),
    )

    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun rowsOf(state: SchedulerState, vararg keys: String) = SearchDomain.resolve(state, keys.toList(), { emptyMap() })

    // --- the elements of a category ---------------------------------------------------------------------------------

    @Test
    fun any_element_lists_those_that_have_it_as_a_category_and_the_list_is_edited() {
        for (category in listOf(health, a)) {
            val s = account.then(SchedulerIntent.SetCategoryMembers(category, listOf(b, c)))
            assertEquals(setOf(b, c), ElementCategories.membersOf(s, category).toSet(), category)
            assertTrue(category in ElementCategories.of(s, b), "the same as set from the element itself")
            val less = s.then(SchedulerIntent.SetCategoryMembers(category, listOf(c)))
            assertEquals(listOf(c), ElementCategories.membersOf(less, category))
            assertEquals(setOf(b, c), ElementCategories.membersOf(less.then(SchedulerIntent.Undo), category).toSet(), "one step back")
        }
        assertEquals(emptyList(), ElementCategories.membersOf(account.then(SchedulerIntent.SetCategoryMembers(a, listOf(a))), a), "not itself")
        val row = rowsOf(account, a).single()
        assertTrue(AddedAction.ElementInCategory in offered(account, row))
    }

    // --- a priority -------------------------------------------------------------------------------------------------

    @Test
    fun any_element_has_a_priority_and_what_a_category_has_left_is_shared_among_the_others() {
        var s = account.then(SchedulerIntent.SetCategoryMembers(health, listOf(a, b, c)))
        assertEquals(0.0, ElementPriorities.of(s, health), "under nothing")
        s = s.then(SchedulerIntent.SetElementPriority(listOf(health), 0.6), SchedulerIntent.SetElementPriority(listOf(a), 0.2))
        assertEquals(0.2, ElementPriorities.of(s, b), 1e-9)
        assertEquals(0.2, ElementPriorities.of(s, a), 1e-9)
        s = s.then(SchedulerIntent.SetElementPriority(listOf(a), 0.4))
        assertEquals(0.1, ElementPriorities.of(s, c), 1e-9)
        val sorted = SearchDomain.results(s, setOf(Kind.Md), "", sorts = listOf(SearchDomain.SortMethod(null, SearchDomain.SortKey.Priority, descending = true)))
        assertEquals(a, SearchDomain.keyOf(sorted.first { it.kind == Kind.Md }))
        assertNull(ElementPriorities.stated(s.then(SchedulerIntent.SetElementPriority(listOf(a), null)), a))
        // Two elements each in the other: no endless reading.
        ElementPriorities.of(account.then(SchedulerIntent.SetCategoryMembers(a, listOf(b)), SchedulerIntent.SetCategoryMembers(b, listOf(a))), a)
    }

    @Test
    fun the_scheduler_reads_no_priority_of_an_element_that_is_no_task() {
        val s = account.then(SchedulerIntent.SetElementPriority(listOf(a), 0.4))
        assertEquals(SchedulerDomain.schedulingSignature(account), SchedulerDomain.schedulingSignature(s))
        assertFalse(ElementPriorities.canState("Task/t"))
    }

    // --- its timers -------------------------------------------------------------------------------------------------

    @Test
    fun a_new_timer_is_associated_with_the_elements_it_is_made_for() {
        val s = account.then(SchedulerIntent.AddTimerTo(listOf(a, b)))
        val timer = "Timer/" + s.timers.single().id
        assertEquals(listOf(timer), SearchDomain.timersOf(s, a))
        assertEquals(setOf(a, b), Associations.having(s, timer))
        assertTrue(AddedAction.ElementTimers in offered(s, rowsOf(s, a).single()))
    }

    // --- its rows ---------------------------------------------------------------------------------------------------

    private fun groups(state: SchedulerState, vararg rows: SearchDomain.Result): List<SearchDomain.ActionGroup> =
        SearchDomain.ActionsSource(rows.toList(), SearchDomain.Config(), values = state, laidOut = state.contextDefaults).groups

    private fun allOf(group: SearchDomain.ActionGroup): List<AddedAction> = group.actions + group.inner.flatMap(::allOf)
    private fun offered(state: SchedulerState, vararg rows: SearchDomain.Result) = groups(state, *rows).flatMap(::allOf)

    @Test
    fun a_row_is_hidden_from_one_element_and_shown_again() {
        val (one, two) = rowsOf(account, a, b)
        val hidden = account.then(SchedulerIntent.SetContextDefaults(ElementActionRows.withHidden(emptyList(), listOf(a), listOf(AddedAction.MdText), on = true)))
        assertTrue(AddedAction.MdText in offered(account, one))
        assertFalse(AddedAction.MdText in offered(hidden, one))
        assertTrue(AddedAction.MdText in offered(hidden, two), "another element's stays")
        assertTrue(AddedAction.MdText in groups(hidden, one, two).first { it.members.size == 2 }.let(::allOf), "of both: one still shows it")
        assertEquals(listOf(AddedAction.MdText), ElementActionRows.hidden(hidden.contextDefaults, listOf(a)))
        assertEquals(offered(account, one), offered(hidden.then(SchedulerIntent.Undo), one))
        assertEquals(emptyList(), ElementActionRows.withHidden(hidden.contextDefaults, listOf(a), listOf(AddedAction.MdText), on = false), "nothing kept")
        // A window pinned on the row shows it all the same.
        val pinned = SearchDomain.Config(pinnedActionRow = SearchDomain.actionPin(AddedAction.MdText))
        val there = SearchDomain.ActionsSource(listOf(one), pinned, values = hidden, laidOut = hidden.contextDefaults).groups.flatMap(::allOf)
        assertTrue(AddedAction.MdText in there)
    }

    @Test
    fun rows_are_moved_and_one_the_order_does_not_name_stays_where_the_app_puts_it() {
        val one = rowsOf(account, a).single()
        val filed = groups(account, one).flatMap { listOf(it) + it.inner }.first { AddedAction.ElementParents in it.actions }.actions
        val moved = account.then(SchedulerIntent.SetContextDefaults(ElementActionRows.withMoved(emptyList(), listOf(a), filed, filed[1], -1)))
        val now = groups(moved, one).flatMap { listOf(it) + it.inner }.first { AddedAction.ElementParents in it.actions }.actions
        assertEquals(listOf(filed[1], filed[0]) + filed.drop(2), now)
        assertEquals(filed.toSet(), now.toSet())
        // Moved among those shown, a hidden one comes back beside the row it follows.
        val without = ElementActionRows.withMoved(emptyList(), listOf(a), filed - filed[2], filed[0], 1)
        val back = ElementActionRows.laidOut(groups(account, one), without).flatMap { listOf(it) + it.inner }.first { AddedAction.ElementParents in it.actions }.actions
        assertEquals(listOf(filed[1], filed[2], filed[0]) + filed.drop(3), back)
    }

    // --- the windows its row opens ----------------------------------------------------------------------------------

    @Test
    fun a_caller_s_window_keeps_what_was_changed_and_still_asks_what_it_asks() {
        val opened = SearchDomain.expandedPopupConfig(account, SearchDomain.Config(expandInPopup = true), a, a, inTree = false)
        val next = opened.copy(checkBoxes = true, query = "typed", added = listOf(b))
        val bindings = CallerWindows.with(emptyList(), a, Press.ArrowClick, opened, next)
        assertEquals(1, bindings.size)
        val again = CallerWindows.configOf(bindings, a, Press.ArrowClick, opened)
        assertEquals(opened.copy(checkBoxes = true), again)
        // Laid over what another window opens it with: its own settings kept, the change on top.
        val elsewhere = opened.copy(dropButtons = true)
        assertEquals(elsewhere.copy(checkBoxes = true), CallerWindows.configOf(bindings, a, Press.ArrowClick, elsewhere))
        assertEquals(opened, CallerWindows.configOf(bindings, b, Press.ArrowClick, opened), "another row's is its own")
        assertEquals(emptyList(), CallerWindows.with(bindings, a, Press.ArrowClick, opened, opened), "set back, nothing is kept")
        assertEquals(emptyList(), CallerWindows.with(emptyList(), a, Press.ArrowClick, opened, opened.copy(query = "typed")), "a typed word is no change")
        // The parts shown beside it.
        val parts = CallerWindows.withParts(bindings, a, Press.ArrowClick, "0101")
        assertEquals("0101", parts.single().parts)
        assertEquals(bindings.single().config, parts.single().config)
        assertEquals(emptyList(), CallerWindows.reset(parts, a, Press.ArrowClick))
    }

    @Test
    fun the_callers_of_a_row_are_those_it_has() {
        assertEquals(listOf(Press.ArrowClick, Press.BlankRowClick), CallerWindows.of(emptyList(), a))
        assertTrue(Press.PercentClick in CallerWindows.of(emptyList(), "Task/t"))
        val button = PressDomain.withButton(emptyList(), listOf(a), PressDomain.ButtonDoes.PopUp)
        assertTrue(Press.ButtonClick in CallerWindows.of(button, a))
        assertEquals(button, CallerWindows.reset(button, a, Press.ButtonClick), "its button stays")
        assertEquals(PressDomain.ButtonDoes.PopUp, PressDomain.buttonOf(CallerWindows.withParts(button, a, Press.ButtonClick, "1"), a))
    }

    // --- an arrow's pop-up follows the category DAG -----------------------------------------------------------------

    @Test
    fun an_arrow_s_pop_up_lists_what_the_category_dag_has_under_the_element_in_any_window() {
        val s = account.then(SchedulerIntent.SetCategoryMembers(a, listOf(b)), SchedulerIntent.SetCategoryMembers(b, listOf(c)))
        val popup = SearchDomain.expandedPopupConfig(s, SearchDomain.Config(expandInPopup = true), a, a, inTree = false)
        assertTrue(SearchDomain.Setting.ChildrenInDag in SearchDomain.activeSettings(popup))
        val listed = SearchDomain.results(s, popup.kinds, "", filters = popup.filters).filter { it.kind != Kind.Creation }
        val tree = SearchDomain.categoryTreeOf(s, listed)
        fun under(root: String, typed: Boolean = false) = SearchDomain.underTreeRoot(s, tree, listed, root, typed).map(SearchDomain::keyOf)
        assertEquals(listOf(b), under(a))
        assertEquals(listOf(c), under(b))
        assertEquals(setOf(b, c), under(a, typed = true).toSet())
        // Nobody's category: its own children.
        val plain = SearchDomain.expandedPopupConfig(s, SearchDomain.Config(expandInPopup = true), c, c, inTree = false)
        assertNull(plain.treeRoot)
        assertEquals(setOf(c), plain.filters.childrenOf)
    }

    // --- what is stored ---------------------------------------------------------------------------------------------

    @Test
    fun it_is_stored_and_absent_in_what_was_written_before() {
        val s = account.then(SchedulerIntent.SetElementPriority(listOf(a), 0.4))
            .copy(pressBindings = CallerWindows.withParts(emptyList(), a, Press.ArrowClick, "0101"))
        val encoded = SchedulerStateCodec.encode(s)
        val back = SchedulerStateCodec.decode(encoded)!!
        assertEquals(s.elementPriorities, back.elementPriorities)
        assertEquals(s.pressBindings, back.pressBindings)
        val before = encoded.replace(Regex(""","elementPriorities":\[[^]]*]"""), "").replace(""","parts":"0101"""", "")
        assertTrue(before != encoded)
        val old = SchedulerStateCodec.decode(before)!!
        assertEquals(emptyList(), old.elementPriorities)
        assertEquals(listOf(null), old.pressBindings.map { it.parts })
    }
}
