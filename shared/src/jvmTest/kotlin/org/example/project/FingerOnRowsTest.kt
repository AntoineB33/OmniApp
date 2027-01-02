package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.ActionMenu
import org.example.project.ui.LocalTransientMenuHost
import org.example.project.ui.MenuAction
import org.example.project.ui.SearchPicker
import org.example.project.ui.TaskPickerMenu
import org.example.project.ui.TransientMenuHost
import org.example.project.ui.transientMenuDismissRoot

/**
 * docs/PLATFORMS.md: a finger's tap is the click, its double-tap the double-click, held it is the right-click, and **its drag
 * scrolls**. A touch screen reports no button ([sendFinger]): what asked for the mouse's main one never heard a finger on a
 * phone — a row double-tapped was not added nor opened, a menu's entry tapped did nothing (anomaly 2027-01-02).
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FingerOnRowsTest {

    @Test
    fun a_finger_dragging_the_list_scrolls_it_and_selects_nothing() = shown(searchesBells) {
        swipe(assertNotNull(row("Bell 16")).center, by = -160f)
        assertEquals(null, row("Bell 10"), "the list scrolled")
        assertEquals(emptyList(), selected(), "nothing selected")
        assertEquals(null, row("Chrono: Bell 16", ACTIONS), "so nothing is added for it")
    }

    @Test
    fun a_tap_selects_and_a_drag_after_it_leaves_it_selected() = shown(searchesBells) {
        tap(assertNotNull(row("Bell 11")).center)
        assertEquals(listOf("Bell 11"), selected())
        swipe(assertNotNull(row("Bell 16")).center, by = -60f)
        assertEquals(listOf("Bell 11"), selected())
    }

    @Test
    fun a_double_tap_adds_the_row() = shown(searchesBells) {
        doubleTap(assertNotNull(row("Bell 12")).center)
        assertEquals(listOf("Chrono/c12"), config.added)
        // Two taps on two rows are two taps.
        tap(assertNotNull(row("Bell 13")).center)
        tap(assertNotNull(row("Bell 14")).center)
        assertEquals(listOf("Chrono/c12"), config.added)
    }

    @Test
    fun a_finger_held_opens_the_row_s_menu_and_a_tap_on_an_entry_acts() = shown(searchesBells) {
        hold(assertNotNull(row("Bell 12")).center)
        assertEquals(1, popups(), "the row's menu: ${texts()}")
        assertEquals(emptyList(), selected(), "as a right-click, it selects nothing")
        tap(assertNotNull(row("add") ?: row("add", ACTIONS), "no \"add\": ${texts()}").center)
        assertEquals(listOf("Chrono/c12"), config.added)
    }

    @Test
    fun the_actions_dragged_by_a_finger_then_one_opened_hold_still() = shown(searchesBells.copy(added = listOf("Audio/audio-1"))) {
        tap(arrow("Audio: Rain", ACTIONS))
        swipe(assertNotNull(row("Title", ACTIONS)).center, by = -120f)
        assertEquals(emptyList(), selected(ACTIONS))
        val before = top("In the playlists", ACTIONS)
        tap(arrow("In the playlists", ACTIONS))
        assertStill(before, top("In the playlists", ACTIONS), "opened")
        assertNotNull(row("No playlist yet.", ACTIONS), "what it holds is shown: ${texts()}")
    }

    /** Something drawn alone in a small scene, pressed by a finger. */
    private class Drawn(content: @Composable () -> Unit) {
        private var time = 0L
        private val eventThread = java.util.concurrent.Executor { javax.swing.SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()
        private val scene = onEdt { ImageComposeScene(500, 400, density = Density(1f), coroutineContext = eventThread) { MaterialTheme { content() } } }

        fun frames(n: Int = 20) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        private fun send(type: PointerEventType, at: Offset) { scene.sendFinger(type, at, time); frames(1) }

        private fun shownAt(text: String): Offset? = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .lastOrNull { n -> n.boundsInWindow.height > 0f && n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }?.boundsInWindow?.center
        }
        fun shows(text: String): Boolean = shownAt(text) != null
        private fun texts(): List<String> = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        }
        fun at(text: String): Offset = assertNotNull(shownAt(text), "no \"$text\" drawn: ${texts()}")

        fun tap(text: String) { val at = at(text); time += 1_000L; send(PointerEventType.Press, at); send(PointerEventType.Release, at); frames() }
        fun swipe(from: String, by: Float) {
            val at = at(from)
            time += 1_000L
            scene.sendFinger(PointerEventType.Press, at, time)
            for (moved in swipeSteps(by, 12)) send(PointerEventType.Move, at + Offset(0f, moved))
            repeat(6) { send(PointerEventType.Move, at + Offset(0f, by)) }
            send(PointerEventType.Release, at + Offset(0f, by))
            frames()
        }
        fun close() = onEdt { scene.close() }
    }

    private val tasks = (10..60).fold(SchedulerState.empty()) { state, n ->
        SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds.last(), "Task $n"))
    }

    private fun drawn(content: @Composable () -> Unit, test: Drawn.() -> Unit) = Drawn(content).run { try { frames(); test() } finally { close() } }

    private fun menuOf(actions: List<MenuAction>, test: Drawn.() -> Unit) {
        val menus = TransientMenuHost()
        drawn({
            CompositionLocalProvider(LocalTransientMenuHost provides menus) {
                Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) {
                    // The menu hangs from what opened it, never over it: from something small, it has the room to be long.
                    Box(Modifier.size(60.dp, 20.dp)) { ActionMenu("Test", open = true, onDismiss = {}, actions = actions) }
                }
            }
        }, test)
    }

    @Test
    fun a_menu_longer_than_the_screen_is_scrolled_by_a_finger_and_its_entry_acts_at_a_tap() {
        val acted = ArrayList<Int>()
        menuOf((1..40).map { MenuAction("Entry $it") { acted += it } }) {
            swipe("Entry 6", by = -150f)
            assertTrue(!shows("Entry 1"), "the menu scrolled")
            assertEquals(emptyList(), acted, "and nothing was picked")
            tap("Entry 7")
            assertEquals(listOf(7), acted)
        }
    }

    @Test
    fun an_entry_showing_a_window_of_its_own_shows_it_at_a_tap_never_as_the_menu_is_scrolled() {
        val actions = (1..40).map { if (it == 6) MenuAction("edit…", hoverPopup = { Text("What to edit") }) {} else MenuAction("Entry $it") {} }
        menuOf(actions) {
            swipe("edit…", by = -60f)
            assertTrue(!shows("What to edit"), "scrolled from it")
            tap("edit…")
            assertTrue(shows("What to edit"), "tapped")
        }
    }

    @Test
    fun a_task_is_picked_by_a_tap_not_as_its_list_is_scrolled() {
        val picked = ArrayList<String>()
        drawn({ TaskPickerMenu(tasks, nowMillis = 0L, restrictionNowMillis = 0L, onPick = { picked += tasks.tasks[it]?.title ?: "$it" }, onDismiss = {}) }) {
            swipe("Task trees / Task 14", by = -60f)
            assertEquals(emptyList(), picked, "scrolled")
            tap("Task trees / Task 15")
            assertEquals(listOf("Task 15"), picked)
        }
    }

    /** The pop-up of a tree cell's Edit Mode: a tap on a task is the answer. */
    @Test
    fun a_cell_s_task_is_picked_by_a_tap_not_as_its_list_is_scrolled() {
        val picked = ArrayList<String>()
        val picker = SearchPicker(eligible = tasks.tasks.keys, canPick = true, onPick = { picked += tasks.tasks.getValue(it).title }, onNewTask = null)
        val window = ShortWindow(tasks, SearchDomain.Config(), picker = picker)
        try {
            window.listed()
            window.swipe(assertNotNull(window.row("Task 18"), "${window.texts()}").center, by = -160f)
            assertEquals(null, window.row("Task 10"), "the list scrolled")
            assertEquals(emptyList(), picked, "and no task was picked")
            window.tap(assertNotNull(window.row("Task 20"), "${window.texts()}").center)
            assertEquals(listOf("Task 20"), picked)
        } finally {
            window.close()
        }
    }

    /** What no finger presses is never all a gesture asks for: beside the mouse's main button it asks whose press it is. */
    @Test
    fun no_gesture_asks_for_the_main_button_alone() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val asked = listOf("commonMain", "androidMain", "iosMain", "webMain", "jsMain", "wasmJsMain").map { File(root, "shared/src/$it") }.filter { it.isDirectory }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
            .flatMap { file ->
                val lines = file.readLines()
                lines.indices.filter { "isPrimaryPressed" in lines[it] && !lines[it].startsWith("import ") }
                    .map { i -> "${file.name}:${i + 1}" to lines.subList((i - 16).coerceAtLeast(0), i + 1).any { ".byFinger" in it } }
            }
        assertTrue(asked.isNotEmpty(), "the sources were read")
        assertEquals(emptyList(), asked.filterNot { it.second }.map { it.first }, "a gesture a finger cannot make: ask `byFinger` beside it")
    }
}
