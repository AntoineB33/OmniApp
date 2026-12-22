package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.quota.QuotaScenario
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.transientMenuDismissRoot

/**
 * docs/general/window_row.md § *Right-click menus* (user 2026-12-22): *"From the right-click menu of the header of the window, the
 * user can find the options to show or hide the sections, the section headers or the window header, and a tree structure
 * to get those options for the windows of the other sections of the window. The options for the windows that are hidden are
 * not shown."*, and *"a right-click on the background gives the same right click menu"*.
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class SectionBackgroundMenuTest {
    @Test
    fun the_header_and_every_background_open_one_menu_with_the_tree_of_the_sections_windows() {
        val account = QuotaScenario.account()
        val added = SearchDomain.results(account, setOf(Kind.Task), "").take(1).map(SearchDomain::keyOf)
        val menus = org.example.project.ui.TransientMenuHost()
        val scene = onEdt {
            ImageComposeScene(1200, 900, density = Density(1f)) {
                CompositionLocalProvider(org.example.project.ui.LocalTransientMenuHost provides menus) {
                    Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) {
                        var config by remember { mutableStateOf(SearchDomain.Config(kinds = setOf(Kind.Task), added = added, query = "Area 0 task 9")) }
                        var splits by remember { mutableStateOf(SearchSplits(actionsRemoved = true)) }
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
                            config = config,
                            onConfigChange = { config = it },
                            splits = splits,
                            onSplitsChange = { splits = it },
                            initialSize = Size(1200f, 900f),
                        )
                    }
                }
            }
        }
        var time = 0L
        fun frames(n: Int) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun texts(): List<String> = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }
        fun rightClick(at: Offset) {
            onEdt {
                time += 1_000L
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time)
                scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time + 30, button = PointerButton.Secondary)
            }
            frames(6)
        }
        fun leftClick(at: Offset) {
            onEdt {
                time += 1_000L
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time)
                scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time + 30, button = PointerButton.Primary)
            }
            frames(6)
        }
        fun escape() {
            onEdt {
                time += 1_000L
                scene.sendPointerEvent(PointerEventType.Move, Offset(5f, 5f), timeMillis = time)
                scene.sendPointerEvent(PointerEventType.Press, Offset(5f, 5f), timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, Offset(5f, 5f), timeMillis = time + 30, button = PointerButton.Primary)
            }
            frames(6)
        }
        try {
            frames(6)
            // User rule 2026-11-26: the search section's title says how many elements it lists, as the added elements' does.
            assertTrue(texts().any { it.startsWith("Search  ·  ") }, "the search section's count: ${texts()}")
            assertTrue("Added elements  ·  1" in texts(), texts().toString())
            val headerLabel = "Hide the search"
            // The header, the search section's background far under its rows, the added elements list's under its one row.
            for ((where, at) in listOf("header" to Offset(500f, 12f), "search" to Offset(300f, 880f), "added elements" to Offset(900f, 880f))) {
                rightClick(at)
                assertEquals(1, texts().count { it == headerLabel }, "$where: the window's options, once: ${texts()}")
                assertTrue("Rename" in texts() && "Hide the header" in texts(), "$where: the header's entries and the window's: ${texts()}")
                // The tree: the added elements' window, closed; the actions section is hidden, so not there.
                assertEquals(1, texts().count { it == "Added elements" }, "$where: ${texts()}")
                assertTrue(texts().none { it == "Actions on the added elements" }, "$where: a hidden window has no options: ${texts()}")
                val row = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } == "Added elements" }.boundsInRoot.center
                // The section's window has no header: its own options start with the one that shows it.
                assertEquals(0, texts().count { it == "Show the header" }, "$where: closed at first: ${texts()}")
                leftClick(row)
                assertEquals(1, texts().count { it == "Show the header" }, "$where: opened, the section's own options: ${texts()}")
                leftClick(row)
                assertEquals(0, texts().count { it == "Show the header" }, "$where: closed again: ${texts()}")
                escape()
                assertEquals(0, texts().count { it == headerLabel }, "$where: gone: ${texts()}")
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    /** A section inside a section stands under it in the tree, and goes with it as it is hidden. */
    @Test
    fun the_tree_has_a_section_of_a_section_under_it() {
        val window = org.example.project.ui.SectionWindows()
        val actions = org.example.project.ui.SectionWindows()
        fun entry() = listOf(org.example.project.ui.MenuAction("Show the header") {})
        val outer = org.example.project.ui.SectionWindows.Section("Actions", ::entry, actions)
        window.put(1, org.example.project.ui.SectionWindows.Section("Added", ::entry, org.example.project.ui.SectionWindows()))
        window.put(0, outer)
        actions.put(0, org.example.project.ui.SectionWindows.Section("Actions of actions", ::entry, org.example.project.ui.SectionWindows()))
        fun tree(vararg opened: String) = org.example.project.ui.sectionTreeActions(window, opened.toSet()) {}.map { it.label }
        assertEquals(listOf("Actions", "Added"), tree())
        assertEquals(listOf("Actions", "Show the header", "Actions of actions", "Added"), tree("/0"))
        assertEquals(listOf("Actions", "Show the header", "Actions of actions", "Show the header", "Added"), tree("/0", "/0/0"))
        window.remove(0, outer)
        assertEquals(listOf("Added"), tree("/0"))
    }

    /** A menu's entries an older build kept as it gave them are the ones of now; those the user changed stay theirs. */
    @Test
    fun entries_kept_by_an_older_build_show_the_ones_gained_since() {
        val domain = org.example.project.scheduler.domain.ContextDomain
        val before = listOf(
            "Rename", "Copy id", "Remove from menu", "Copy all", "Add a button for this window to the left menu", "Duplicate",
            "Fill the width", "Fill the height", "Reduce", "Maximize", "Use this size as the default here", "Close",
        )
        assertTrue(domain.SECTION_WINDOWS_ENTRY in domain.healedMenuEntries("HeadMenu", before))
        assertEquals(before - "Reduce", domain.healedMenuEntries("HeadMenu", before - "Reduce"))
        assertTrue("the search bar" in domain.healedMenuEntries("LateralMenu", listOf("Reset")))
        assertTrue(domain.MENU_ENTRIES.getValue("LateralMenu").none { it == "the header" || it == "the actions" || it == "the section headers" })
    }

    /** docs/general/window_row.md: the left-side menu *"has no header, no sections"*, whatever an older build kept. */
    @Test
    fun the_left_side_menu_never_shows_a_header_or_a_section() {
        val kept = org.example.project.ui.rowsAloneParts(SearchSplits(searchRemoved = true, barRemoved = true))
        assertTrue(kept.headerRemoved && kept.actionsRemoved && kept.addedRemoved && kept.sectionHeadsRemoved == true)
        assertTrue(!kept.searchRemoved && kept.barRemoved, "its rows stay; its bar is the user's")
    }

    /**
     * Anomaly 2026-11-26 (*"It works first by scrolling a few pixel, then no right-click menu works anymore"*): "Entries, in
     * order" naming "separator" three times put the same separator row twice in the menu. Each row is listed once, the
     * separators in their order.
     */
    @Test
    fun entries_named_twice_list_each_row_once() {
        val kept = listOf("0" to "Copy id", "1" to "a", "2" to "———", "3" to "b", "4" to "———", "5" to "c")
        val ids = mapOf("0" to "Copy id", "1" to "a", "2" to "separator", "3" to "b", "4" to "separator", "5" to "c")
        val ordered = org.example.project.ui.orderedByEntries(kept, listOf("Copy id", "a", "separator", "b", "separator", "c", "separator", "d"), setOf("2", "4")) { ids.getValue(it.first) }
        assertEquals(listOf("0", "1", "2", "3", "4", "5"), ordered.map { it.first })
    }
}
