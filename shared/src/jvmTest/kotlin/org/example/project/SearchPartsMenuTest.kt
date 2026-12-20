package org.example.project

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.quota.QuotaScenario
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.SearchPart
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.WindowLayout

/**
 * User rule 2026-11-11: the Search window's background menu hides and shows the header and each of the three sections
 * ([SearchPart]); a section shown again is expanded, never back as its arrow alone.
 */
class SearchPartsMenuTest {
    @Test
    fun each_entry_hides_then_shows_its_part() {
        for (part in SearchPart.entries) {
            val hidden = part.toggled(SearchSplits())
            assertTrue(part.isRemoved(hidden), "$part hidden")
            assertEquals("Show", part.menuLabel(part.isRemoved(hidden)).substringBefore(' '))
            assertEquals("Hide", part.menuLabel(part.isRemoved(SearchSplits())).substringBefore(' '))
            assertFalse(part.isRemoved(part.toggled(hidden)), "$part shown again")
            // Only its own part moved.
            SearchPart.entries.filter { it != part }.forEach { assertFalse(it.isRemoved(hidden), "$it untouched by $part") }
        }
    }

    @Test
    fun a_section_shown_again_is_not_minimized() {
        val retracted = SearchSplits(searchHidden = true, actionsHidden = true, addedHidden = true)
        val search = SearchPart.Search.toggled(SearchPart.Search.toggled(retracted))
        assertFalse(search.searchHidden)
        val actions = SearchPart.Actions.toggled(SearchPart.Actions.toggled(retracted))
        assertFalse(actions.actionsHidden)
        assertTrue(actions.addedHidden, "the other sections stay as they were")
        val added = SearchPart.Added.toggled(SearchPart.Added.toggled(retracted))
        assertFalse(added.addedHidden)
        // Hiding keeps the retraction; only showing expands.
        assertTrue(SearchPart.Search.toggled(retracted).searchHidden)
    }

    @Test
    fun the_header_is_the_windows_head_and_leaves_the_sections_alone() {
        val retracted = SearchSplits(searchHidden = true, searchRemoved = true)
        val gone = SearchPart.Header.toggled(retracted)
        assertTrue(gone.headerRemoved)
        val back = SearchPart.Header.toggled(gone)
        assertFalse(back.headerRemoved)
        assertEquals(retracted, back, "the sections as they were")
    }

    @Test
    fun the_flags_round_trip_and_an_older_payload_removes_nothing() {
        val splits = SearchSplits(0.3f, 0.6f, searchHidden = true, headerRemoved = true, addedRemoved = true, barRemoved = true)
        assertEquals(splits, SearchSplits.of(0.3f, 0.6f, splits.hiddenFlags))
        // What a build before 2026-11-12 kept: seven flags, the bar shown.
        assertFalse(SearchSplits.of(0.5f, 0.5f, splits.hiddenFlags.take(7)).barRemoved)
        // What a build before 2026-11-11 kept: the three retracted flags alone.
        val older = SearchSplits.of(0.5f, 0.5f, listOf(false, true, false))
        assertTrue(older.actionsHidden)
        assertFalse(older.headerRemoved || older.searchRemoved || older.actionsRemoved || older.addedRemoved)
        // A menu button's layout kept with three flags is the same as one now told with seven, all new ones off.
        val kept = WindowLayout(0f, 0f, 100f, 100f, listOf(0.5f, 0.5f), listOf(false, true, false))
        assertTrue(kept.sameAs(kept.copy(hidden = older.hiddenFlags)))
        assertFalse(kept.sameAs(kept.copy(hidden = older.copy(addedRemoved = true).hiddenFlags)))
    }

    @Test
    fun the_section_heads_and_margins_round_trip_and_an_older_payload_says_nothing() {
        for (heads in listOf(null, true, false)) for (margins in listOf(null, true, false)) {
            val splits = SearchSplits(0.4f, 0.5f, addedRemoved = true, sectionHeadsRemoved = heads, marginsRemoved = margins)
            assertEquals(splits, SearchSplits.of(0.4f, 0.5f, splits.hiddenFlags), "heads $heads, margins $margins")
        }
        // What a build before 2026-12-20 kept: eight flags — neither said, the window's own default.
        val older = SearchSplits.of(0.5f, 0.5f, SearchSplits(barRemoved = true).hiddenFlags.take(8))
        assertEquals(null, older.sectionHeadsRemoved)
        assertEquals(null, older.marginsRemoved)
        assertTrue(older.barRemoved)
    }

    @Test
    fun a_pop_up_window_hides_its_section_heads_and_margins_unless_its_caller_says_otherwise() {
        // docs/general/window_row.md § caller: *"By default, they all say that the header of the sections are hidden, and there are
        // no margins between the rows and the sides of the pop-up windows."*
        assertTrue(SearchSplits.sectionHeadsRemovedFor(null, popup = true))
        assertTrue(SearchSplits.marginsRemovedFor(SearchSplits(), popup = true))
        // A window of the window bar keeps both, as it always had.
        assertFalse(SearchSplits.sectionHeadsRemovedFor(null, popup = false))
        assertFalse(SearchSplits.marginsRemovedFor(SearchSplits(), popup = false))
        // What the caller — or the user, through the menu — said wins either way.
        assertFalse(SearchSplits.sectionHeadsRemovedFor(SearchSplits(sectionHeadsRemoved = false), popup = true))
        assertTrue(SearchSplits.sectionHeadsRemovedFor(SearchSplits(sectionHeadsRemoved = true), popup = false))
        assertFalse(SearchSplits.marginsRemovedFor(SearchSplits(marginsRemoved = false), popup = true))
    }

    @Test
    fun the_section_heads_entry_is_one_entry_and_leaves_every_other_part_alone() {
        val shown = SearchSplits(searchHidden = true, actionsHidden = true, sectionHeadsRemoved = false)
        val hidden = SearchPart.SectionHeads.toggled(shown)
        assertEquals(true, hidden.sectionHeadsRemoved)
        assertEquals("Show the section headers", SearchPart.SectionHeads.menuLabel(SearchPart.SectionHeads.isRemoved(hidden)))
        assertEquals("Hide the section headers", SearchPart.SectionHeads.menuLabel(SearchPart.SectionHeads.isRemoved(shown)))
        // Hidden, a folded section stays folded: the drag of its line opens it (user 2026-12-20).
        assertEquals(shown.copy(sectionHeadsRemoved = true), hidden)
        assertEquals(shown, SearchPart.SectionHeads.toggled(hidden))
    }

    @Test
    fun a_pop_up_dragged_into_a_window_keeps_everything_it_showed_but_gains_its_head() {
        // User 2026-12-20: *"Make sure that when the user shows the header of a pop-up window, then drags it, the window
        // doesn't disappear, or even shows the header of its sections, because the only difference is that it is now
        // associated with a tab."*
        val popup = SearchSplits(
            0.3f, 0.7f, searchHidden = false, actionsHidden = true, addedHidden = false,
            expandedResults = setOf("t1"), expandedAdded = setOf("t2"), expandedElements = setOf("e"), expandedCells = setOf("c"),
            scrolls = listOf(4, 5, 6, 7), headerRemoved = true, searchRemoved = false, actionsRemoved = false, addedRemoved = true,
            barRemoved = true, sectionHeadsRemoved = true, marginsRemoved = true,
        )
        val window = SearchSplits.detached(popup)
        assertFalse(window.headerRemoved, "the head the drag needs")
        assertEquals(popup, window.copy(headerRemoved = true), "nothing else changed")
        // Read back as the window bar keeps it, it still hides its section heads and margins: never its own default.
        val kept = SearchSplits.of(window.left, window.topRight, window.hiddenFlags)
        assertTrue(SearchSplits.sectionHeadsRemovedFor(kept, popup = false))
        assertTrue(SearchSplits.marginsRemovedFor(kept, popup = false))
    }

    @Test
    fun a_window_draws_its_section_heads_only_while_they_are_shown() {
        val account = QuotaScenario.account()
        fun headsDrawn(splits: SearchSplits): List<String> {
            val judge = org.example.project.general.SceneJudge(1000, 600)
            return onEdt {
                val scene = ImageComposeScene(1000, 600, density = Density(1f)) {
                    SearchWindow(
                        state = account,
                        openers = SearchRowOpeners(
                            onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {},
                        ),
                        onStartTaskNow = {},
                        onGoToTaskTree = { _, _ -> },
                        onDeepCopyCell = {},
                        actionHandlers = AddedActionHandlers(
                            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
                            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                        ),
                        onIntent = {},
                        onDismiss = {},
                        config = SearchDomain.Config(),
                        onConfigChange = {},
                        splits = splits,
                        initialSize = Size(1000f, 600f),
                    )
                }
                try {
                    repeat(3) { scene.render() }
                    with(judge) { scene.nodes().mapNotNull { (_, node) -> node.text() } }
                        // Each head with its count (the bar's placeholder and the window's title read "Search" too).
                        .filter { it.startsWith("Search  ·") || it.startsWith("Added elements") || it.startsWith("Actions on the added elements") }
                } finally {
                    scene.close()
                }
            }
        }
        assertEquals(3, headsDrawn(SearchSplits()).size, "a window of the window bar: its three heads")
        assertEquals(emptyList(), headsDrawn(SearchSplits(sectionHeadsRemoved = true)), "hidden: no title, no count, no arrow")
        // Folded and hidden: nothing of a section's head either, its line still there to drag it open.
        assertEquals(emptyList(), headsDrawn(SearchSplits(sectionHeadsRemoved = true, searchHidden = true, actionsHidden = true, addedHidden = true)))
    }

    @Test
    fun the_window_draws_with_any_part_taken_off() {
        val account = QuotaScenario.account()
        val cases =
            listOf(
                SearchSplits(headerRemoved = true),
                SearchSplits(barRemoved = true),
                SearchSplits(searchRemoved = true),
                SearchSplits(actionsRemoved = true),
                SearchSplits(addedRemoved = true),
                SearchSplits(actionsRemoved = true, addedRemoved = true),
                SearchSplits(addedRemoved = true, actionsHidden = true),
                SearchSplits(headerRemoved = true, searchRemoved = true, actionsRemoved = true, addedRemoved = true),
            )
        for (splits in cases) {
            val told = ArrayList<SearchSplits>()
            onEdt {
                val scene = ImageComposeScene(1000, 600, density = Density(1f)) {
                    SearchWindow(
                        state = account,
                        openers = SearchRowOpeners(
                            onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {},
                        ),
                        onStartTaskNow = {},
                        onGoToTaskTree = { _, _ -> },
                        onDeepCopyCell = {},
                        actionHandlers = AddedActionHandlers(
                            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
                            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                        ),
                        onIntent = {},
                        onDismiss = {},
                        config = SearchDomain.Config(),
                        onConfigChange = {},
                        splits = splits,
                        onSplitsChange = { told += it },
                        initialSize = Size(1000f, 600f),
                    )
                }
                try {
                    repeat(3) { scene.render() }
                } finally {
                    scene.close()
                }
            }
            // Whatever the window tells back keeps what was taken off — and says its own defaults where the caller said
            // nothing: a window of the window bar shows its sections' heads and keeps its margins (user 2026-12-20).
            told.forEach {
                assertEquals(splits.hiddenFlags.take(8), it.hiddenFlags.take(8), "told back as given: $splits")
                assertEquals(false, it.sectionHeadsRemoved, "a window's section heads shown: $splits")
                assertEquals(false, it.marginsRemoved, "a window's margins kept: $splits")
            }
        }
    }

}
