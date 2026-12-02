package org.example.project

import org.example.project.scheduler.domain.SchedulerDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.TaskTreeSearch
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * [TaskTreeSearch.ranges] — where a search bar's query hits inside a text — and [SchedulerIntent.RevealCell],
 * which expands a row's whole path as one history unit.
 */
class TaskTreeSearchTest {

    private fun r(state: SchedulerState, intent: SchedulerIntent) = SchedulerReducer.reduce(state, intent)

    /** The trailing empty placeholder of the root list. */
    private fun freeRootCell(state: SchedulerState): CellId =
        state.lists[state.rootListId]!!.cellIds.last()

    /** The trailing empty placeholder under [cellId]. */
    private fun freeChildCell(state: SchedulerState, cellId: CellId): CellId {
        val taskId = state.cells[cellId]!!.taskId!!
        return state.lists[state.tasks[taskId]!!.childListId!!]!!.cellIds.last()
    }

    private fun cellWithTitle(state: SchedulerState, title: String): CellId =
        state.cells.values.first { cell ->
            cell.taskId?.let { state.tasks[it]?.title } == title
        }.id

    private fun taskWithTitle(state: SchedulerState, title: String): TaskId =
        state.tasks.values.first { it.title == title }.id

    /**
     * ```
     * Apple            <- a
     *   apple pie      <- a0
     *   Pineapple      <- a1
     * Banana           <- b
     * ```
     * Nothing is expanded.
     */
    private fun tree(): SchedulerState {
        var s = SchedulerState.empty()
        val a = freeRootCell(s)
        s = r(s, SchedulerIntent.SetCellTitle(a, "Apple"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, a), "apple pie"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, a), "Pineapple"))
        s = r(s, SchedulerIntent.SetCellTitle(freeRootCell(s), "Banana"))
        return s.copy(expanded = emptySet())
    }

    // ---- ranges inside one title ---------------------------------------------------------------

    @Test
    fun ranges_are_case_insensitive_by_default_and_do_not_overlap() {
        val options = TaskTreeSearch.Options()
        assertEquals(listOf(0..2, 3..5), TaskTreeSearch.ranges("AbaAba", "aba", options))
        // Non-overlapping, as in VS Code: "aa" in "aaaa" is two hits, not three.
        assertEquals(listOf(0..1, 2..3), TaskTreeSearch.ranges("aaaa", "aa", options))
    }

    @Test
    fun match_case_distinguishes_them() {
        val options = TaskTreeSearch.Options(matchCase = true)
        assertEquals(listOf(0..2, 3..5), TaskTreeSearch.ranges("AbaAba", "Aba", options))
        assertEquals(emptyList(), TaskTreeSearch.ranges("AbaAba", "aba", options))
    }

    @Test
    fun whole_word_needs_non_word_characters_on_both_sides() {
        val options = TaskTreeSearch.Options(wholeWord = true)
        assertEquals(emptyList(), TaskTreeSearch.ranges("Pineapple", "apple", options))
        assertEquals(listOf(0..4), TaskTreeSearch.ranges("apple pie", "apple", options))
        assertEquals(listOf(6..10), TaskTreeSearch.ranges("juicy apple, ripe", "apple", options))
        // An underscore is a word character, so it does not open a boundary.
        assertEquals(emptyList(), TaskTreeSearch.ranges("my_apple", "apple", options))
    }

    /** A rejected hit must not consume the text it overlapped, or the next real word is swallowed. */
    @Test
    fun a_rejected_whole_word_hit_does_not_hide_the_next_one() {
        val options = TaskTreeSearch.Options(wholeWord = true)
        assertEquals(listOf(7..9), TaskTreeSearch.ranges("concat cat", "cat", options))
    }

    @Test
    fun an_empty_query_matches_nothing() {
        assertEquals(emptyList(), TaskTreeSearch.ranges("anything", "", TaskTreeSearch.Options()))
    }

    // ---- revealing a row (PRD §8 "go to task tree") --------------------------------------------

    @Test
    fun revealing_a_row_expands_its_path_and_selects_it_in_that_copy() {
        val s0 = tree()
        val match = SchedulerDomain.firstTaskOccurrence(s0, taskWithTitle(s0, "apple pie"))!!
        val parent = cellWithTitle(s0, "Apple")
        val before = s0.histories.forCategory(HistoryCategory.Main).units.size

        val s = r(s0, SchedulerIntent.RevealCell(match.cellId, match.ancestors))

        assertTrue(parent in s.expanded)
        assertEquals(match.cellId, s.selection.main)
        assertEquals(parent, s.selection.renderVia)
        // The whole path is ONE unit, so Ctrl+Z out of a jump never has to climb level by level.
        assertEquals(before + 1, s.histories.forCategory(HistoryCategory.Main).units.size)
        assertEquals(s0.expanded, r(s, SchedulerIntent.Undo).expanded)
    }

    @Test
    fun revealing_a_deep_row_expands_every_ancestor_in_one_unit() {
        var s = tree()
        val a = cellWithTitle(s, "Apple")
        val pie = cellWithTitle(s, "apple pie")
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, pie), "crust"))
        s = s.copy(expanded = emptySet())

        val match = SchedulerDomain.firstTaskOccurrence(s, taskWithTitle(s, "crust"))!!
        assertEquals(listOf(a, pie), match.ancestors)

        val before = s.histories.forCategory(HistoryCategory.Main).units.size
        val revealed = r(s, SchedulerIntent.RevealCell(match.cellId, match.ancestors))
        assertTrue(a in revealed.expanded && pie in revealed.expanded)
        assertEquals(before + 1, revealed.histories.forCategory(HistoryCategory.Main).units.size)
    }

    // ---- persisted-DB compatibility ------------------------------------------------------------

    /**
     * The reveal's delta is a new [org.example.project.scheduler.state.SetExpandedDelta], so it has to
     * round-trip through the history codec — and a payload written before it existed must still load.
     */
    @Test
    fun the_reveal_unit_round_trips_and_an_older_payload_still_loads() {
        val s0 = tree()
        val match = SchedulerDomain.firstTaskOccurrence(s0, taskWithTitle(s0, "apple pie"))!!
        val s = r(s0, SchedulerIntent.RevealCell(match.cellId, match.ancestors))

        val reloaded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))!!
        assertEquals(s.expanded, reloaded.expanded)
        assertEquals(
            s.histories.forCategory(HistoryCategory.Main).units.size,
            reloaded.histories.forCategory(HistoryCategory.Main).units.size,
        )
        // Undo still works off the decoded unit.
        assertEquals(s0.expanded, r(reloaded, SchedulerIntent.Undo).expanded)

        // A history written by a build that never emitted the new unit decodes unchanged.
        val old = SchedulerStateCodec.decode(SchedulerStateCodec.encode(s0))!!
        assertEquals(s0.expanded, old.expanded)
    }
}
