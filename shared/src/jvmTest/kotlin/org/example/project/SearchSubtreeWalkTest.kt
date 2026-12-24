package org.example.project

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.CellEditPopupHost
import org.example.project.ui.LocalCellEditPopupHost
import org.example.project.ui.LocalWindowFrameHost
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.WindowFrameHost

/**
 * Anomaly 2026-11-19: *"I select the child of 'AI', then click the keyboard top arrow, but it doesn't select 'AI'.
 * However, it works from the grand-child to the child."* The expanded row's sub-tree is the tree's own drawing, and the
 * tree's walk goes on past its edges: ↓ on the row reaches its first child, ↑ on that child reaches the row again — → walks
 * as ↓, and ← goes to the direct parent (user rule 2026-11-24), as in the tree.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class SearchSubtreeWalkTest {

    /** "AI" with one child, "Kid", in a Search window whose row "AI" is open: in the window host [frames], as the app draws it. */
    private class Tree(frames: WindowFrameHost?) {
        private var account = SchedulerState.empty()
        private val aiCell = account.lists[account.rootListId]!!.cellIds.last()

        init {
            account = SchedulerReducer.reduce(account, SchedulerIntent.SetCellTitle(aiCell, "AI"))
        }

        private val ai = account.cells[aiCell]!!.taskId!!
        val kidCell = account.lists[account.tasks[ai]!!.childListId!!]!!.cellIds[0]

        init {
            account = SchedulerReducer.reduce(account, SchedulerIntent.SetCellTitle(kidCell, "Kid"))
        }

        val popups = CellEditPopupHost()
        var live = account
        val scene = onEdt { ImageComposeScene(1200, 620, density = Density(1f)) {
            var state by remember { mutableStateOf(account) }
            var config by remember { mutableStateOf(SearchDomain.Config(kinds = setOf(SearchDomain.Kind.Task), query = "AI")) }
            CompositionLocalProvider(LocalCellEditPopupHost provides popups, LocalWindowFrameHost provides frames) {
                SearchWindow(
                    state = state,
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
                    onIntent = {
                        state = SchedulerReducer.reduce(state, it)
                        live = state
                    },
                    onDismiss = {},
                    config = config,
                    onConfigChange = { config = it },
                    // "AI"'s row opened, its sub-tree under it.
                    splits = SearchSplits(expandedResults = setOf(ai.value)),
                    initialSize = Size(1200f, 620f),
                )
            }
        } }
        private var time = 0L
        private fun frame() = onEdt { time += 16_000_000L; scene.render(time) }
        fun settle() = repeat(6) {
            frame()
            Thread.sleep(20)
        }

        fun key(key: Key, codePoint: Int = 0) {
            onEdt {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown, codePoint = codePoint))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp, codePoint = codePoint))
            }
            settle()
        }

        /** The results are searched off the UI thread: frames until they are in. */
        fun listed() = repeat(30) {
            frame()
            Thread.sleep(30)
        }

        /** Down from the bar along the rows ("AI", under a creation row where the list shows one) until the walk goes into the sub-tree. */
        fun walkIntoIt() {
            var steps = 0
            while (live.cellsOfTheSection.main == null && steps < 4) {
                key(Key.DirectionDown)
                steps++
            }
        }

        /** What the field holding the caret holds; null, no field has it. */
        fun typedIn(): String? = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true && it.config.getOrNull(SemanticsProperties.EditableText) != null }
                ?.config?.getOrNull(SemanticsProperties.EditableText)?.text
        }
    }

    @Test
    fun the_arrows_walk_between_an_expanded_row_and_its_children() = with(Tree(frames = null)) {
        try {
            listed()
            // The children stand ONE step in from their row, as in the tree — not after the row's kind section ("the
            // children are too much to the right"): the child's title starts left of its parent's, which a kind
            // section and an arrow precede.
            fun leftOf(text: String) = onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
                    .boundsInWindow.left
            }
            assertTrue(leftOf("Kid") < leftOf("AI"), "Kid at ${leftOf("Kid")}, AI at ${leftOf("AI")}")
            // From the expanded row, its first child, as the tree goes from a cell to its first child.
            walkIntoIt()
            assertEquals(kidCell, live.cellsOfTheSection.main, "↓ on 'AI' selects its first child")
            // ↑ on that first child: 'AI' again — a letter typed now renames 'AI', the row holding the keyboard.
            key(Key.DirectionUp)
            // ← and → are the tree's ↑ and ↓, in the list as in the sub-tree (anomaly 2026-11-19).
            key(Key.DirectionRight)
            // In the sub-tree now: → again moves its own selection, off the first child, and ← brings it back.
            key(Key.DirectionRight)
            assertTrue(live.cellsOfTheSection.main != kidCell, "→ walked into the sub-tree and on along it")
            // User rule 2026-11-24: ← goes to the direct parent — for a first-level cell, the row the sub-tree hangs under.
            key(Key.DirectionLeft)
            key(Key.X, 'x'.code)
            val request = assertNotNull(popups.request, "← on a child of 'AI' selected 'AI', which a letter renames")
            assertEquals("x", assertNotNull(request.rename).draft)
        } finally {
            onEdt { scene.close() }
        }
    }

    /**
     * Seen 2026-12-23 on the app as drawn: a letter typed on the selected cell of a row's tree did nothing, and its Edit Mode opened
     * with no caret. Every tree of the app is drawn in a Search window, and a focused Search window answers the keyboard: it
     * was counted as ANOTHER window holding it ([WindowFrameHost.keyboardClaimedFrom]), and left its own trees deaf.
     */
    @Test
    fun a_letter_typed_on_a_cell_of_the_focused_windows_tree_edits_it() {
        val frames = WindowFrameHost()
        with(Tree(frames)) {
            try {
                listed()
                assertTrue(frames.keyboardClaimed, "the window is focused, and answers the keyboard")
                walkIntoIt()
                assertEquals(kidCell, live.cellsOfTheSection.main, "the keys reach its tree")
                key(Key.X, 'x'.code)
                assertEquals("x", live.searchEditSession?.draftText, "the letter opens the cell's Edit Mode")
                assertEquals("x", typedIn(), "with the caret in the cell")
                key(Key.Escape)
                assertEquals(null, live.searchEditSession, "Escape leaves it")
                // The tree has the keyboard back: Enter edits the cell again, the caret in it.
                key(Key.Enter)
                assertEquals("Kid", typedIn(), "Enter edits it, the caret in the cell")
                key(Key.Enter)
                assertEquals(null, live.searchEditSession, "Enter keeps the edit and leaves it")
                assertTrue(live.cellsOfTheSection.main != kidCell, "on the next cell")
                key(Key.Y, 'y'.code)
                assertEquals("y", typedIn(), "where the next letter typed goes")
                // Another window focused takes the keyboard: the tree hears no more.
                key(Key.Escape)
                frames.register(WindowFrameHost.Registration("Other", "Other", org.example.project.ui.WindowFrameState("Other"), claimsKeyboard = true, menuKey = null) {})
                onEdt { frames.focus("Other") }
                settle()
                key(Key.X, 'x'.code)
                assertEquals(null, live.searchEditSession, "typed for another window")
            } finally {
                onEdt { scene.close() }
            }
        }
    }
}
