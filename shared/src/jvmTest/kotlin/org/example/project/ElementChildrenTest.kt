package org.example.project

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.quota.QuotaScenario
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ElementChildSelection
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow

/**
 * User rule 2026-11-02: *"Every element now has an expansion arrow. For example, expanding a timer element that has no
 * children shows a blank field like a task element, but double-clicking on it will open a new Search window."* Drawn off
 * screen, in the real Search window.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ElementChildrenTest {

    @Test
    fun a_child_s_menu_keeps_the_element_to_add_while_it_shows_the_selection() {
        val selection = ElementChildSelection()
        val row = "result/Md/md-life-context>Md/md-deliberate"
        selection.elements[row] = "Md/md-deliberate"
        selection.secondaryClick(row)
        assertTrue(selection.draws(row))
        selection.editor.takenBy(Any())
        assertFalse(selection.draws(row), "the menu's first row is the one shown selected")

        var added = emptyList<String>()
        selection.onAdd = { keys, _ -> added = keys }
        selection.add(replacing = false)
        assertEquals(listOf("Md/md-deliberate"), added)
    }

    private val account =
        QuotaScenario.account().copy(chronos = listOf(ChronoEntry(id = "a", label = "First"), ChronoEntry(id = "b", label = "Second")))

    private fun scene(
        links: List<ElementLink>,
        splits: SearchSplits,
        onSplits: (SearchSplits) -> Unit,
        opened: MutableList<String>,
        /** What each pop-up a blank row showed comes from ([SearchDomain.Config.elementSource]). */
        popups: MutableList<String?> = ArrayList(),
        config: SearchDomain.Config = SearchDomain.Config(kinds = setOf(Kind.Chrono), query = "First"),
        categories: List<org.example.project.scheduler.model.Category> = account.categories,
    ) =
        ImageComposeScene(1200, 620, density = Density(1f)) {
            var state by remember { mutableStateOf(account.copy(elementLinks = links, categories = categories)) }
            var config by remember { mutableStateOf(config) }
            val menus = remember { org.example.project.ui.TransientMenuHost() }
            androidx.compose.runtime.CompositionLocalProvider(
                org.example.project.ui.LocalTransientMenuHost provides menus,
                org.example.project.ui.LocalEmbeddedSearch provides { request, _ ->
                    androidx.compose.runtime.SideEffect { popups += request.config.elementSource }
                    androidx.compose.material3.Text("CHILD POPUP")
                },
            ) {
            SearchWindow(
                state = state,
                openers = SearchRowOpeners(
                    onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {},
                    onOpenChildSearch = { opened += it; null },
                ),
                onStartTaskNow = {},
                onGoToTaskTree = { _, _ -> },
                onDeepCopyCell = {},
                actionHandlers = AddedActionHandlers(
                    onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                    onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
                    onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                ),
                onIntent = { state = SchedulerReducer.reduce(state, it) },
                onDismiss = {},
                config = config,
                onConfigChange = { config = it },
                splits = splits,
                onSplitsChange = onSplits,
                initialSize = Size(1200f, 620f),
            )
            }
        }

    @Test
    fun an_expanded_element_shows_its_children_only_when_the_search_configuration_allows_them() {
        val links = listOf(ElementLink(ElementTree.linkId("Chrono/a", "Chrono/b"), "Chrono/a", "Chrono/b"))

        fun shownChild(showExpandedChildren: Boolean): Boolean {
            val scene = onEdt {
                scene(
                    links,
                    SearchSplits(expandedElements = setOf("result/Chrono/a")),
                    {},
                    ArrayList(),
                    config = SearchDomain.Config(
                        kinds = setOf(Kind.Chrono),
                        query = "First",
                        showExpandedChildren = showExpandedChildren,
                    ),
                )
            }
            try {
                repeat(8) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
                val texts = onEdt {
                    scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
                }
                return "Second" in texts
            } finally {
                onEdt { scene.close() }
            }
        }

        assertTrue(shownChild(showExpandedChildren = true))
        assertFalse(shownChild(showExpandedChildren = false))
    }

    /** User 2026-12-22, "Tree by categories": the category's row opens on its elements, and an element no more on its children. */
    @Test
    fun laid_out_by_category_the_rows_open_on_categories_and_not_on_children() {
        val category = account.categories.firstOrNull()?.id ?: org.example.project.scheduler.model.CategoryId("c")
        val key = ElementTree.categoryKey(category)
        val links = listOf("Chrono/a" to "Chrono/b", key to "Chrono/a").map { (parent, child) -> ElementLink(ElementTree.linkId(parent, child), parent, child) }

        fun texts(categoryTree: Boolean, open: Set<String>): List<String> {
            val scene = onEdt {
                scene(
                    links, SearchSplits(expandedElements = open), {}, ArrayList(),
                    config = SearchDomain.Config(kinds = setOf(Kind.Chrono), categoryTree = categoryTree),
                    categories = listOf(org.example.project.scheduler.model.Category(category, "Sport")),
                )
            }
            try {
                repeat(8) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
                return onEdt {
                    scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
                }
            } finally {
                onEdt { scene.close() }
            }
        }

        val byParent = texts(categoryTree = false, open = setOf("result/Chrono/a"))
        assertEquals(2, byParent.count { it == "Second" }, "a row of the list, and First's child: $byParent")
        val closed = texts(categoryTree = true, open = setOf("result/Chrono/a"))
        assertEquals(1, closed.count { it == "Second" }, "in no category, at the root alone: $closed")
        assertEquals(0, closed.count { it == "First" }, "inside its category, closed: $closed")
        val opened = texts(categoryTree = true, open = setOf("result/$key"))
        assertEquals(1, opened.count { it == "First" }, "$opened")
    }

    @Test
    fun an_expanded_task_shows_its_subtree_only_when_the_search_configuration_allows_it() {
        val parent = account.tasks.values.first { it.title == "Area 0" }

        fun shownChild(showExpandedChildren: Boolean): Boolean {
            val scene = onEdt {
                scene(
                    emptyList(),
                    SearchSplits(expandedResults = setOf(parent.id.value)),
                    {},
                    ArrayList(),
                    config = SearchDomain.Config(
                        kinds = emptySet(),
                        filters = SearchDomain.Filters(includedElements = setOf(SearchDomain.taskKey(parent.id))),
                        showExpandedChildren = showExpandedChildren,
                    ),
                )
            }
            try {
                repeat(8) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
                val texts = onEdt {
                    scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
                }
                return "Area 0 task 0" in texts
            } finally {
                onEdt { scene.close() }
            }
        }

        assertTrue(shownChild(showExpandedChildren = true))
        assertFalse(shownChild(showExpandedChildren = false))
    }

    private fun doubleClick(scene: ImageComposeScene, at: Offset, start: Long) {
        var time = start * 1_000_000L
        fun frame() = onEdt { time += 16_000_000L; scene.render(time) }
        fun press(ms: Long) = onEdt {
            scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ms)
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = ms)
        }
        fun release(ms: Long) = onEdt { scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ms) }
        press(start); frame(); release(start + 50); frame(); frame()
        press(start + 120); frame(); release(start + 170); repeat(4) { frame() }
    }

    /**
     * User rule 2026-11-25: *"In a blank row at the end of a children list …, instead of opening a new window with a tab in
     * the system tray, open a pop-up window."* — a double-click on it shows the Search pop-up of what can be made the
     * element's child ([org.example.project.ui.ChildSearchPopup]), and opens no window.
     */
    @Test
    fun a_double_click_on_the_blank_field_shows_a_pop_up_from_the_element() {
        val opened = ArrayList<String>()
        val popups = ArrayList<String?>()
        val scene = onEdt { scene(emptyList(), SearchSplits(expandedElements = setOf("result/Chrono/a")), {}, opened, popups) }
        try {
            repeat(4) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
            // Under the only row of the list, whichever band of the head the list starts at.
            for ((i, y) in (130..260 step 17).withIndex()) {
                if (popups.isNotEmpty()) break
                doubleClick(scene, Offset(300f, y.toFloat()), 1000L + i * 1000L)
            }
            assertEquals("Chrono/a", popups.firstOrNull())
            assertEquals(emptyList(), opened, "no window: a pop-up")
        } finally {
            onEdt { scene.close() }
        }
    }

    /**
     * Anomaly 2026-11-03: the blank field ends the list of children, and it is the PARENT's: under an expanded element with
     * a child, its pop-up searches from that element — never from the child, which is not expanded.
     */
    @Test
    fun the_blank_field_ending_the_children_is_the_parents() {
        val popups = ArrayList<String?>()
        val links = listOf(ElementLink(ElementTree.linkId("Chrono/a", "Chrono/b"), "Chrono/a", "Chrono/b"))
        val scene = onEdt { scene(links, SearchSplits(expandedElements = setOf("result/Chrono/a")), {}, ArrayList(), popups) }
        try {
            repeat(4) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
            for ((i, y) in (130..300 step 17).withIndex()) {
                if (popups.isNotEmpty()) break
                doubleClick(scene, Offset(300f, y.toFloat()), 1000L + i * 1000L)
            }
            assertEquals("Chrono/a", popups.firstOrNull())
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun the_arrow_opens_a_row_that_has_no_children() {
        var seen = SearchSplits()
        val scene = onEdt { scene(emptyList(), SearchSplits(), { seen = it }, ArrayList()) }
        try {
            repeat(4) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
            var ms = 1000L
            // Where the first row stands moves with the header (the bar alone since 2026-11-04).
            outer@ for (y in (70..200 step 12)) for (x in (20..190 step 10)) {
                val at = Offset(x.toFloat(), y.toFloat())
                onEdt {
                    scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ms)
                    scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = ms)
                    scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ms + 30)
                    scene.render(ms * 1_000_000L)
                    scene.render((ms + 16) * 1_000_000L)
                }
                ms += 1000L
                if (seen.expandedElements.isNotEmpty()) break@outer
            }
            assertTrue("result/Chrono/a" in seen.expandedElements, "seen: ${seen.expandedElements}")
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun a_child_draws_under_its_parent_and_a_loop_ends() {
        val links = listOf(
            ElementLink(ElementTree.linkId("Chrono/a", "Chrono/b"), "Chrono/a", "Chrono/b"),
            ElementLink(ElementTree.linkId("Chrono/b", "Chrono/a"), "Chrono/b", "Chrono/a"),
        )
        val open = setOf("result/Chrono/a", "result/Chrono/a>Chrono/b")
        val scene = onEdt { scene(links, SearchSplits(expandedElements = open), {}, ArrayList()) }
        try {
            repeat(6) { i -> onEdt { scene.render((i + 1) * 16_000_000L) } }
            // docs/general/window_row.md § row attributes: *"every element that have an ordered list of row children with an expansion button
            // set to expanded will have them showing beneath them, each shifted to the right more than the expanded row"*.
            val rows = onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .filter { it.config.getOrNull(org.example.project.ui.ListPartKey) == org.example.project.ui.ListPart.Row && it.config.getOrNull(org.example.project.ui.RowDepthKey) != null }
                    .map { it.config[org.example.project.ui.RowDepthKey] to it.boundsInWindow }
                    .sortedBy { it.second.top }
            }
            val deep = rows.filter { it.first > 0 }
            kotlin.test.assertTrue(deep.size >= 2, "the expanded rows show their children: $rows")
            for ((i, row) in rows.withIndex()) {
                if (row.first == 0) continue
                val parent = rows.subList(0, i).lastOrNull { it.first < row.first } ?: kotlin.test.fail("a child row under no expanded row: $rows")
                kotlin.test.assertTrue(row.second.top >= parent.second.bottom - 1f, "a child beneath its expanded row: $row under $parent")
                kotlin.test.assertTrue(row.second.left > parent.second.left, "a child shifted to the right more than its expanded row: $row, $parent")
            }
        } finally {
            onEdt { scene.close() }
        }
    }
}
