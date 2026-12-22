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
import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.ACTIONS_SECTION_OWN
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ArrowSearches
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.transientMenuDismissRoot

/**
 * docs/general/window_row.md § *Right-click menus*: the tree of a window's menu goes down to an actions section of an actions
 * section — the outer one's options under it, then the inner one, with its own.
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class NestedSectionMenuTest {
    private val account: SchedulerState =
        SchedulerState.empty().copy(chronos = listOf("a", "b").map { ChronoEntry(id = it, label = it) })

    private fun actionRows(added: List<SearchDomain.Result>, config: SearchDomain.Config): List<SearchDomain.ActionListRow> {
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(config.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        // Every row listed, open or not: "Parents" stands inside its category (2026-11-28).
        return SearchDomain.actionListRows(SearchDomain.shownActionGroups(sections, added, config, ClaudeLogCatalog.EMPTY), config, expandAll = true)
    }

    @Test
    fun the_tree_of_the_menu_reaches_the_actions_section_of_an_actions_section() {
        val elements = listOf("Chrono/a", "Chrono/b")
        val rows = SearchDomain.resolve(account, elements, { emptyMap() })
        // "Parents" stands in "Categories, parents & notes" (2026-11-28): that row open, as a user opens it.
        val window = withActionRowOpen(
            SearchDomain.Config(kinds = setOf(Kind.Chrono), added = elements, actionsExpanded = true),
            SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(rows)), rows), rows,
            AddedAction.ElementParents,
        )
        val parents = actionRows(rows, window).first { it.action == AddedAction.ElementParents && it.group.members.size == 2 }
        val own = ACTIONS_SECTION_OWN.copy(added = listOf(Kind.Action.name + "/" + parents.key))
        val initial = window.copy(inside = mapOf("/actions" to own.encode()))
        val menus = org.example.project.ui.TransientMenuHost()
        val scene = onEdt {
            ImageComposeScene(1400, 1800, density = Density(1f)) {
                var config by remember { mutableStateOf(initial) }
                val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
                var splits by remember { mutableStateOf(SearchSplits(searchRemoved = true, addedRemoved = true)) }
                CompositionLocalProvider(
                    org.example.project.ui.LocalTransientMenuHost provides menus,
                    LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search",
                ) {
                    Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) {
                        SearchWindow(
                            state = account,
                            openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {}),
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
                            initialSize = Size(1400f, 1800f),
                        )
                    }
                }
            }
        }
        var time = 0L
        fun frames(n: Int) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun texts(): List<String> = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }
        try {
            frames(8)
            // User rule 2026-11-26: the actions section's title says how many actions it lists.
            assertTrue(texts().any { it.startsWith("Actions on the added elements  ·  ") }, "the actions section's count: ${texts()}")
            // The inner section's one row: "Action: Parents".
            val row = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }?.startsWith("Action:") == true }
            // Low enough in the section's background that the whole menu fits up and left of the point, where docs/general/window_row.md
            // § caller puts it (furthest from the bottom right before the least made smaller): above, it is cut to the room.
            val at = Offset(row.boundsInRoot.center.x, row.boundsInRoot.bottom + 500f)
            fun press(where: Offset, secondary: Boolean) = onEdt {
                time += 1_000L
                val buttons = if (secondary) PointerButtons(isSecondaryPressed = true) else PointerButtons(isPrimaryPressed = true)
                val button = if (secondary) PointerButton.Secondary else PointerButton.Primary
                scene.sendPointerEvent(PointerEventType.Move, where, timeMillis = time)
                scene.sendPointerEvent(PointerEventType.Press, where, timeMillis = time, buttons = buttons, button = button)
                scene.sendPointerEvent(PointerEventType.Release, where, timeMillis = time + 30, button = button)
            }
            press(at, secondary = true)
            frames(8)
            // The window's options, and its actions section in the tree, closed.
            val title = "Actions on the added elements"
            fun rowsOf(text: String) = nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } == text }.map { it.boundsInRoot }
            assertEquals(1, rowsOf("Hide the actions").size, texts().toString())
            assertEquals(1, rowsOf(title).size, texts().toString())
            val outer = rowsOf(title).single()
            press(outer.center, secondary = false)
            frames(10)
            // The menu holds more than its height shows: the wheel takes it to the inner section.
            val over = rowsOf("Rename").single().center + Offset(0f, 100f)
            onEdt { scene.sendPointerEvent(PointerEventType.Move, over, timeMillis = time) }
            repeat(20) {
                if (rowsOf(title).size == 2) return@repeat
                onEdt {
                    time += 50L
                    scene.sendPointerEvent(PointerEventType.Scroll, over, scrollDelta = Offset(0f, 1f), timeMillis = time)
                }
                frames(10)
            }
            val inner = rowsOf(title).last()
            assertTrue(inner.left > outer.left, "under the outer one, shifted: $inner, $outer")
            press(inner.center, secondary = false)
            frames(10)
            repeat(12) {
                onEdt {
                    time += 50L
                    scene.sendPointerEvent(PointerEventType.Scroll, over, scrollDelta = Offset(0f, 1f), timeMillis = time)
                }
                frames(10)
            }
            // Its own options: its actions not shown.
            assertTrue("Show the actions" in texts(), "the inner section's options: ${texts().takeLast(16)}")
            // Anomaly 2026-11-26 (*"It works first by scrolling a few pixel, then no right-click menu works anymore"*): a
            // press outside still closes it, and a row's right-click opens the row's own menu.
            press(Offset(1350f, 60f), secondary = false)
            frames(10)
            assertEquals(0, texts().count { it == "Show the actions" }, "closed by a press outside: ${texts().takeLast(16)}")
            val parentsRow = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } == "Parents" }.boundsInRoot.center
            press(parentsRow, secondary = true)
            frames(10)
            assertTrue("pin this row" in texts(), "the row's own menu: ${texts().takeLast(16)}")
        } finally {
            onEdt { scene.close() }
        }
    }
}
