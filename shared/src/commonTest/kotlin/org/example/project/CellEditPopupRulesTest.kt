package org.example.project

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.LeveledRow
import org.example.project.ui.fieldPopupBounds

/** User rule 2026-11-02: the rectangle of a task cell in Edit Mode, and the search bar's completion list. */
class CellEditPopupRulesTest {
    /**
     * `docs/general/window_row.md` § *caller*, a cell's pop-up as any other's (until 2026-12-23 a rule of its own: under the cell, else
     * above it) — and user rule 2026-11-13: it never hides the cell's cross and arrow, which stand on the cell's line, its row.
     */
    @Test
    fun a_cells_pop_up_stands_by_its_row_and_never_on_its_line() {
        val room = IntSize(1000, 800)
        val list = Rect(200f, 0f, 900f, 800f)
        val rows = (0 until 800 step 30).map { LeveledRow(androidx.compose.ui.unit.IntRect(200, it, 900, minOf(it + 30, 800)), if (it % 90 == 0) 0 else 1) }
        for (top in 0..750 step 30) {
            val cell = Rect(260f, top + 4f, 460f, top + 26f)
            val fit = fieldPopupBounds(cell, list, IntSize(560, 440), room, rows)
            val bottom = fit.at.y + fit.size.height
            kotlin.test.assertTrue(bottom <= top || fit.at.y >= top + 30 || fit.at.x >= 900 || fit.at.x + fit.size.width <= 200, "cell at $top: $fit")
            kotlin.test.assertTrue(fit.at.y >= 0 && bottom <= 800 && fit.at.x >= 0 && fit.at.x + fit.size.width <= 1000, "cell at $top: $fit")
            assertEquals(org.example.project.ui.popupFit(androidx.compose.ui.unit.IntRect(260, top + 4, 460, top + 26), IntSize(560, 440), androidx.compose.ui.unit.IntRect(0, 0, 1000, 800), androidx.compose.ui.unit.IntRect(200, 0, 900, 800), rows), fit)
        }
    }

    private fun r(state: SchedulerState, intent: SchedulerIntent) = SchedulerReducer.reduce(state, intent)

    private class Fixture(val state: SchedulerState, val apple: CellId, val pear: TaskId, val kiwi: TaskId)

    /** Apple and Pear at the top level, Kiwi under Pear. */
    private fun fixture(): Fixture {
        var s = SchedulerState.empty()
        val apple = s.lists[s.rootListId]!!.cellIds.last()
        s = r(s, SchedulerIntent.SetCellTitle(apple, "Apple"))
        val pearCell = s.lists[s.rootListId]!!.cellIds.last()
        s = r(s, SchedulerIntent.SetCellTitle(pearCell, "Pear"))
        val pear = s.cells[pearCell]!!.taskId!!
        val kiwiCell = s.lists[s.tasks[pear]!!.childListId!!]!!.cellIds.last()
        s = r(s, SchedulerIntent.SetCellTitle(kiwiCell, "Kiwi"))
        return Fixture(s, apple, pear, s.cells[kiwiCell]!!.taskId!!)
    }

    @Test
    fun the_list_is_what_the_reducer_would_take() {
        val f = fixture()
        val assignable = SchedulerDomain.assignableTaskIds(f.state, f.apple)
        assertTrue(f.kiwi in assignable)
        assertFalse(f.pear in assignable, "a task of the cell's own list")
        for (task in f.state.tasks.keys) {
            assertEquals(SchedulerDomain.canAssignTaskId(f.state, f.apple, task), task in assignable, task.value)
        }
    }

    @Test
    fun a_pick_replaces_the_task_and_leaves_edit_mode() {
        val f = fixture()
        var s = r(f.state, SchedulerIntent.BeginEdit(f.apple, initialText = "K"))
        s = r(s, SchedulerIntent.PickTaskFromMenu(f.kiwi))
        s = r(s, SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
        assertNull(s.editSession)
        assertEquals(f.kiwi, s.cells[f.apple]!!.taskId)
    }

    @Test
    fun the_completion_list_is_off_by_default() {
        assertNull(SearchDomain.Config().completion)
        assertEquals(emptyList(), SearchDomain.completionOptions(fixture().state, null, ""))
    }

    @Test
    fun an_option_is_listed_once_and_never_the_text_of_the_bar() {
        var s = fixture().state
        // A second task of the same title: one option.
        s = r(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), "Kiwi"))
        val all = SearchDomain.completionOptions(s, SearchDomain.Completion.TaskTitles, "")
        assertEquals(all.distinct(), all)
        assertEquals(1, all.count { it == "Kiwi" })
        val typed = SearchDomain.completionOptions(s, SearchDomain.Completion.TaskTitles, "kiwi")
        assertFalse(typed.any { it.equals("kiwi", ignoreCase = true) })
        assertEquals(listOf("Apple"), SearchDomain.completionOptions(s, SearchDomain.Completion.TaskTitles, "ppl"))
    }

    @Test
    fun a_configuration_stored_before_the_list_has_none_and_the_new_one_comes_back() {
        assertNull(SearchDomain.Config.decode("""{"query":"x"}""")!!.completion)
        val on = SearchDomain.Config(completion = SearchDomain.Completion.TaskTitles)
        assertEquals(SearchDomain.Completion.TaskTitles, SearchDomain.Config.decode(on.encode())!!.completion)
    }
    /**
     * User rule 2026-11-04: the Edit Mode's Search window lists task elements alone, sorted by their title, with the
     * creation task element first — whatever is typed — and no "New task" row of its own.
     */
    @Test
    fun the_list_is_the_creation_row_then_the_tasks_by_title() {
        val f = fixture()
        val eligible = SchedulerDomain.assignableTaskIds(f.state, f.apple)
        val found = SearchDomain.results(f.state, setOf(SearchDomain.Kind.Task), "", sorts = SearchDomain.PICKER_SORTS)
        val rows = SearchDomain.pickerRows(f.state, found, eligible, creation = true)
        assertEquals(SearchDomain.Kind.Creation, rows.first().kind)
        assertEquals(SearchDomain.Kind.Task.name, (rows.first() as SearchDomain.ItemResult).id)
        val titles = rows.drop(1).map { it.name }
        assertTrue(rows.drop(1).all { it is SearchDomain.TaskResult && it.taskId in eligible })
        assertEquals(titles.sortedBy { it.lowercase() }, titles, "by title")
        // Typed text the creation row's name does not hold: still first.
        val typed = SearchDomain.results(f.state, setOf(SearchDomain.Kind.Task), "Ki", sorts = SearchDomain.PICKER_SORTS)
        assertEquals(listOf("New task", "Kiwi"), SearchDomain.pickerRows(f.state, typed, eligible, creation = true).map { it.name })
        // Rename: no creation row.
        assertTrue(SearchDomain.pickerRows(f.state, found, eligible, creation = false).none { it.kind == SearchDomain.Kind.Creation })
    }

    /**
     * User rule 2026-11-04: the search bar's match case and match whole word are FILTERS: an element that does not match
     * with them is no result, and only what matches with them is highlighted.
     */
    @Test
    fun match_case_and_whole_word_are_filters_of_the_results_and_the_highlights() {
        val f = fixture()
        fun titles(query: String, filters: SearchDomain.Filters) =
            SearchDomain.results(f.state, setOf(SearchDomain.Kind.Task), query, filters = filters, match = filters.queryOptions)
                .filterIsInstance<SearchDomain.TaskResult>().map { it.title }.toSet()
        val plain = SearchDomain.Filters()
        val case = plain.copy(matchCase = true)
        val word = plain.copy(wholeWord = true)
        assertEquals(setOf("Pear"), titles("pear", plain))
        assertEquals(emptySet(), titles("pear", case))
        assertEquals(setOf("Pear"), titles("Pear", case))
        assertEquals(setOf("Pear"), titles("pear", word))
        assertEquals(emptySet(), titles("pea", word))
        assertEquals(setOf("Pear"), titles("pea", plain))
        // Filters: counted with the others, and listed among the filters that are on.
        assertEquals(0, plain.activeCount)
        assertEquals(2, plain.copy(matchCase = true, wholeWord = true).activeCount)
        assertTrue(case.isOn(SearchDomain.Setting.MatchCase) && word.isOn(SearchDomain.Setting.WholeWord))
        // Highlighted: only what matches with them.
        assertEquals(listOf(0..3, 9..12), SearchDomain.matchRanges("Pear and pear", "pear"))
        assertEquals(listOf(9..12), SearchDomain.matchRanges("Pear and pear", "pear", case.queryOptions))
        assertEquals(listOf(10..12), SearchDomain.matchRanges("Pearl and pea", "pea", word.queryOptions))
        // Anomaly 2026-11-04: both on, "A at " highlighted the lone "A" of "A run takes…": the query is one phrase.
        val both = plain.copy(matchCase = true, wholeWord = true).queryOptions
        assertEquals(emptyList(), SearchDomain.matchRanges("A run takes the state of the line at c", "A at ", both))
        assertEquals(listOf(9..12), SearchDomain.matchRanges("Look for A at noon", "A at ", both))
        assertFalse(SearchDomain.matchesWith(SearchDomain.ItemResult(SearchDomain.Kind.Alarm, "a", "A run at", ""), "A at ", both))
        assertTrue(SearchDomain.matchesWith(SearchDomain.ItemResult(SearchDomain.Kind.Alarm, "a", "Wake A at six", ""), "A at ", both))
        // Kept with the window's configuration, and absent (off) from one stored before them.
        val on = SearchDomain.Config(filters = plain.copy(matchCase = true, wholeWord = true))
        assertEquals(on, SearchDomain.Config.decode(on.encode()))
        val older = SearchDomain.Config().encode()
        assertFalse("matchCase" in older || "wholeWord" in older, "off writes nothing: the shape before them")
        assertEquals(SearchDomain.Config(), SearchDomain.Config.decode(older))
    }
    /**
     * User rule 2026-11-04: the edited cell has the configurations arrow after its cross; what it sets is the Edit Mode's
     * Search window's, kept from one Edit Mode to the next, the text being the cell's own.
     */
    @Test
    fun the_edit_modes_search_keeps_its_configuration_and_the_text_is_the_cells() {
        val host = org.example.project.ui.CellEditPopupHost()
        assertEquals(SearchDomain.PICKER_SORTS, host.withDraft("Ap").sorts, "by title by default")
        assertEquals("Ap", host.withDraft("Ap").query)
        val drafts = mutableListOf<String>()
        val filtered = host.withDraft("Ap").copy(filters = SearchDomain.Filters(matchCase = true))
        host.change(filtered, "Ap") { drafts += it }
        assertEquals(emptyList(), drafts, "the text unchanged: nothing written to the cell")
        assertTrue(host.withDraft("Pe").filters.matchCase, "kept for the next Edit Mode")
        assertEquals("", host.searchConfig.query, "the text is never kept: it is the cell's")
        host.change(host.withDraft("Ap").copy(query = "Apple"), "Ap") { drafts += it }
        assertEquals(listOf("Apple"), drafts, "a new text goes to the cell")
    }
}
