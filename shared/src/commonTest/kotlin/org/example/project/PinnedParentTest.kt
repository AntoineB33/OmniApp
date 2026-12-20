package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.ui.PinItem
import org.example.project.ui.pinnedListRow
import org.example.project.ui.pinnedParent

/**
 * `docs/general/window_row.md` (2026-12-07): *"the parent of the highest row that has its upper bound at or under the upper bound of
 * the scrolling window is frozen at the top in standard row height."* One row, never a stack of its ancestors (anomaly
 * 2026-11-19: "Calendar: Calendar" and "Calendar" were stacked). One function ([pinnedParent]) for the tree and the lists
 * ([pinnedListRow]).
 */
class PinnedParentTest {
    private val band = 20f

    /** Rows of [heights] laid out from [scroll] pixels down the list. */
    private fun laid(heights: List<Int>, scroll: Int): List<PinItem> {
        var y = -scroll
        return heights.mapIndexed { i, h -> PinItem(i, y, h).also { y += h } }
    }

    // 0: "Calendar: Calendar" (group, depth 0, open), 1..8: its actions (depth 1), 3 is "Calendar", open with 100 px of
    // fields; 9: the next group.
    private val depths = listOf(0, 1, 1, 1, 1, 1, 1, 1, 1, 0)
    private val heights = listOf(20, 20, 20, 120, 20, 20, 20, 20, 20, 20)
    private fun pinned(scroll: Int, holds: Boolean = false) =
        pinnedListRow(laid(heights, scroll), 0, band, depthOf = { depths.getOrNull(it) }, holdsRows = { holds && it == 3 })

    @Test
    fun nothing_is_pinned_at_the_top_of_the_list() {
        assertNull(pinned(0))
    }

    @Test
    fun the_open_group_stays_while_its_actions_scroll() {
        assertEquals(0, pinned(30))
    }

    @Test
    fun an_open_action_with_its_fields_is_one_row_whose_cut_top_does_not_count() {
        // "Calendar" (60..180) is one tall row: scrolled to 70 its top is above the list's, so the highest row starting
        // in view is the next action (180), whose parent is the group — the group alone, never the two stacked.
        assertEquals(0, pinned(70))
        assertEquals(0, pinned(120))
    }

    @Test
    fun rows_shown_beneath_an_open_row_hang_under_it() {
        // The same item drawing rows beneath its head (a "Children" action's trees, an expanded task's sub-tree): the
        // highest row starting in view is one of them, and its parent is the open row.
        assertEquals(3, pinned(70, holds = true))
        assertEquals(3, pinned(120, holds = true))
    }

    @Test
    fun past_the_open_action_its_group_stays_again() {
        assertEquals(0, pinned(200))
    }

    @Test
    fun past_the_group_nothing_of_it_stays() {
        // The next top row (9) begins at 280.
        assertNull(pinned(285))
    }

    /** A menu's folders: an item inside a folder inside a folder — the direct parent alone. */
    @Test
    fun a_deep_level_pins_its_own_parent_alone() {
        val depths = listOf(0, 1, 2, 2, 2, 2, 2, 2, 2, 2, 1, 0)
        val items = laid(List(depths.size) { 20 }, 75)
        assertEquals(1, pinnedListRow(items, 0, band, depthOf = { depths.getOrNull(it) }, holdsRows = { false }))
    }

    @Test
    fun an_ancestor_scrolled_out_of_the_laid_out_items_is_still_pinned() {
        val depths = listOf(0, 1, 1, 1, 1, 1, 1, 1, 1)
        val items = laid(List(depths.size) { 20 }, 100).drop(4) // items 0..3 are no longer laid out
        assertEquals(0, pinnedListRow(items, 0, band, depthOf = { depths.getOrNull(it) }, holdsRows = { false }))
    }

    @Test
    fun a_list_of_no_nesting_pins_its_open_row_alone() {
        val items = laid(listOf(20, 200, 20), 50)
        assertEquals(1, pinnedListRow(items, 0, band, depthOf = { null }, holdsRows = { it == 1 }))
        // A row whose content pins a deeper parent itself (an expanded task row's sub-tree): the list pins nothing.
        assertNull(pinnedListRow(items, 0, band, depthOf = { null }, holdsRows = { false }))
    }

    /** The tree's own reading, row by row: the highest row whose top is at or under the list's top. */
    @Test
    fun the_tree_reads_the_row_the_band_half_covers() {
        // parent (0..20), child A (20..40), child B (40..60), scrolled 25: A lies under the band, B straddles its edge.
        val bands = listOf(-25f..-5f, -5f..15f, 15f..35f)
        val parents = listOf(null, 0, 0)
        val row = pinnedParent(listOf(0, 1, 2), 0f, band, { bands[it] }, { parents[it] })
        assertEquals(0, row)
        // The parent fully in view: nothing.
        val shown = listOf(0f..20f, 20f..40f, 40f..60f)
        assertNull(pinnedParent(listOf(0, 1, 2), 0f, band, { shown[it] }, { parents[it] }))
    }

    /** A tall row whose top is cut is not the row read: the first row starting in view is, and its parent is frozen. */
    @Test
    fun a_tall_row_whose_top_is_cut_is_frozen_over_its_first_child() {
        // P (0) > A (1, three lines, expanded) > C (2). Scrolled so A's top is cut while most of it shows: C is the
        // highest row starting in view, so A is frozen — not P, which the old reading (the row right below one band) gave.
        val bands = listOf(-40f..-20f, -20f..40f, 40f..60f)
        val parents = listOf(null, 0, 1)
        assertEquals(1, pinnedParent(listOf(0, 1, 2), 0f, band, { bands[it] }, { parents[it] }))
        // A's top exactly at the list's top: A is the highest row there, so its parent P is frozen.
        val atTop = listOf(-20f..0f, 0f..60f, 60f..80f)
        assertEquals(0, pinnedParent(listOf(0, 1, 2), 0f, band, { atTop[it] }, { parents[it] }))
    }
}
