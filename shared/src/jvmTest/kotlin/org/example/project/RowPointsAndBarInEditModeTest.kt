package org.example.project

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ArrowSearches
import org.example.project.ui.ListPart
import org.example.project.ui.ListPartKey
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.OptionSearchMenu
import org.example.project.ui.SearchOptions
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow

/**
 * User 2026-12-12: the arrow of "Open or remove from the list" shows rows under it; a window made to appear by its caller has
 * its search bar in edit mode, while its configuration says so ([SearchDomain.Config.barInEditMode], on by default).
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RowPointsAndBarInEditModeTest {
    private val state = SchedulerState.empty().copy(
        timers = listOf(TimerEntry(id = "t", label = "tea")),
        mdElements = listOf(org.example.project.scheduler.domain.MdElement(id = "m", text = "note\n\nthe note's words")),
    )

    private class Scene(val scene: ImageComposeScene) {
        var time = 0L
        fun frames() = repeat(10) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun texts() = nodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        fun node(text: String) = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }
        fun barFocused() = nodes().any {
            it.config.getOrNull(SemanticsProperties.EditableText) != null && it.config.getOrNull(SemanticsProperties.Focused) == true
        }
        fun press(at: Offset) {
            onEdt {
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ++time)
                scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = ++time, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ++time, buttons = PointerButtons(), button = PointerButton.Primary)
            }
            frames()
        }
    }

    private fun inScene(content: @Composable () -> Unit, test: Scene.() -> Unit) {
        val scene = onEdt { ImageComposeScene(1600, 1200, density = Density(1f)) { MaterialTheme { InARow { content() } } } }
        try {
            Scene(scene).apply { frames() }.test()
        } finally {
            onEdt { scene.close() }
        }
    }

    private fun window(initial: SearchDomain.Config, embedded: Boolean = false, summoned: Boolean = false): @Composable () -> Unit = {
        var config by remember { mutableStateOf(initial) }
        val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
        var splits by remember { mutableStateOf(SearchSplits(left = 0.3f, topRight = 0.8f)) }
        CompositionLocalProvider(LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search") {
            SearchWindow(
                state = state,
                openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {}),
                onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                actionHandlers = AddedActionHandlers(
                    onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                    onOpenKindSearch = {}, timerRun = { _, _ -> }, timerRunPart = { _, _ -> }, reminderEditor = {}, onCreate = {},
                    onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                ),
                onIntent = {}, onDismiss = {},
                config = config, onConfigChange = { config = it },
                splits = splits, onSplitsChange = { splits = it },
                embedded = embedded, summoned = summoned,
                initialSize = Size(1600f, 1200f),
            )
        }
    }

    @Test
    fun the_arrow_of_open_or_remove_shows_rows_under_it() {
        inScene(window(SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true))) {
            val title = "Open or remove from the list"
            assertTrue("Remove from list" !in texts(), "closed: ${texts()}")
            val row = node(title).boundsInWindow
            val arrow = nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "▸" } }
                .map { it.boundsInWindow }.filter { abs(it.center.y - row.center.y) < 12f && it.center.x < row.center.x }.maxBy { it.center.x }
            press(arrow.center)
            for ((name, button) in listOf("Its window" to "Open", "The added elements" to "Remove from list")) {
                assertEquals(1, texts().count { it == button }, "\"$button\" once: ${texts()}")
                val child = node(name).boundsInWindow
                assertTrue(child.top >= row.bottom, "\"$name\" is a row under it: $child, $row")
                assertTrue(abs(node(button).boundsInWindow.center.y - child.center.y) < 12f, "its button on it")
            }
            press(node("Remove from list").boundsInWindow.center)
            assertTrue(title !in texts(), "taken off the list: ${texts()}")
        }
    }

    /**
     * User 2026-12-13: *"'> Text' shows the text content of a md file not in a row child to 'v Text', but inside the same row"*:
     * the text is in a row of its own, under the action's row, which keeps its one line.
     */
    @Test
    fun an_md_element_s_text_is_in_a_row_under_text() {
        inScene(window(SearchDomain.Config(kinds = setOf(Kind.Md), added = listOf("Md/m"), actionsExpanded = true, pinWhen = emptyList()))) {
            fun rowOf(n: SemanticsNode): SemanticsNode =
                generateSequence(n) { it.parent }.first { it.config.getOrNull(ListPartKey) == ListPart.Row }
            fun editor() = nodes().firstOrNull { n ->
                listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text).plus(n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
                    .any { "the note's words" in it }
            }
            assertEquals(null, editor()?.boundsInWindow, "closed")
            val title = node("Text").boundsInWindow
            val closedHeight = rowOf(node("Text")).boundsInWindow.height
            press(nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "▸" } }
                .map { it.boundsInWindow }.filter { abs(it.center.y - title.center.y) < 12f && it.center.x < title.center.x }.maxBy { it.center.x }.center)
            val text = rowOf(node("Text")).boundsInWindow
            val words = rowOf(assertNotNull(editor(), "its text shows: ${texts()}")).boundsInWindow
            assertEquals(closedHeight, text.height, "\"Text\" keeps its one line")
            assertTrue(words.top >= text.bottom && words.left > text.left, "a row under it, one level in: $words, $text")
        }
    }

    @Test
    fun a_window_its_caller_makes_appear_has_its_bar_in_edit_mode_while_its_configuration_says_so() {
        val on = SearchDomain.Config(kinds = setOf(Kind.Timer))
        assertTrue(on.barInEditMode && SearchDomain.Setting.BarInEditMode in SearchDomain.activeSettings(on), "on by default")
        val off = on.copy(barInEditMode = false)
        inScene(window(on)) { assertTrue(barFocused(), "a window") }
        inScene(window(off)) { assertTrue(!barFocused(), "a window, off") }
        inScene(window(on, embedded = true, summoned = true)) { assertTrue(barFocused(), "a pop-up") }
        inScene(window(off, embedded = true, summoned = true)) { assertTrue(!barFocused(), "a pop-up, off") }
        inScene(window(on, embedded = true)) { assertTrue(!barFocused(), "a section takes no caret") }
    }

    @Test
    fun a_drop_down_opens_with_its_bar_in_edit_mode() {
        val menu: @Composable (Boolean) -> Unit = { focusable ->
            OptionSearchMenu("test list", open = true, onDismiss = {}, focusable = focusable, options = SearchOptions(listOf("a" to "Apple"), checked = null, onClick = {}))
        }
        inScene({ menu(true) }) { assertTrue("Apple" in texts() && barFocused(), "in edit mode: ${texts()}") }
        inScene({ menu(false) }) { assertTrue("Apple" in texts() && !barFocused(), "its field keeps the caret") }
    }

    @Test
    fun stored_off_stays_off_and_an_older_payload_is_on() {
        val off = SearchDomain.Config(barInEditMode = false)
        assertEquals(false, assertNotNull(SearchDomain.Config.decode(off.encode())).barInEditMode)
        val older = off.encode().replace(Regex(""""barInEditMode":false,?"""), "").replace(",}", "}")
        assertTrue("barInEditMode" !in older)
        assertEquals(true, assertNotNull(SearchDomain.Config.decode(older)).barInEditMode)
    }
}
