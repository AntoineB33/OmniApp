package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.example.project.ui.CalendarDisplayMode
import org.example.project.ui.CalendarElementGrid
import org.example.project.ui.CalendarElementView
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalEmbeddedSearch
import org.example.project.ui.LocalPopupMemory
import org.example.project.ui.PopupMemory
import org.example.project.ui.transientMenuDismissRoot

/**
 * User 2026-12-05 (*"right-click in a calendar opens a pop-up window. Any window has an id."*, after a pinned ▾ window of
 * the calendar's "add…" did not come back after a rebuild): **the calendar's right-click menu left open comes back after a
 * restart, at its instant, with what was pinned in it** — the real grid ([CalendarElementGrid]) in a Search window
 * ("Search#2", its id), over a [PopupMemory] as a restart reads it.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class CalendarMenuRestoreTest {
    private val day = LocalDate(2026, 11, 21)
    private val noon = 1_795_000_000_000L
    private val owner = "Search#2"
    private val menuId = "$owner/list:calendar grid menu"
    private val addId = "$menuId/add…"
    /** An hour after the now the grid is drawn at: on screen. */
    private val tenOClock = noon + 3_600_000L

    private class Scene(val scene: ImageComposeScene, var time: Long = 0L) {
        fun frames(n: Int) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun texts(): List<String> = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
        }
    }

    private fun scene(memory: PopupMemory): Scene {
        val menus = org.example.project.ui.TransientMenuHost()
        val view = CalendarElementView(day)
        return Scene(onEdt {
            ImageComposeScene(1000, 800, density = Density(1f)) {
                CompositionLocalProvider(
                    org.example.project.ui.LocalTransientMenuHost provides menus,
                    LocalEmbeddedSearch provides { _, _ -> Text("EMBEDDED SEARCH") },
                    LocalPopupMemory provides memory,
                    LocalArrowOwner provides owner,
                ) {
                    Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) {
                        CalendarElementGrid(
                            view = view, selectedDate = day, today = day, nowMillis = noon, nowExactMillis = { noon },
                            records = emptyList(), pieces = null, realMillisFor = { it },
                            taskColors = emptyMap(), taskSheetColors = emptyMap(), calculating = false,
                            onFocus = {}, onAddAt = {}, onCommitBounds = { _, _, _, _ -> }, onEditChoice = {},
                            onEditElementsAt = { _, _ -> }, onGoToTaskTree = { _, _ -> }, onToggleReminder = {},
                            onAdjustWeights = {}, overlapArmed = false, onToggleOverlap = {},
                            displayMode = CalendarDisplayMode.Day, lockTaskMillis = null, lockOnTask = false,
                            onLockOnTaskChange = {}, lockOnTaskNonce = 0, openingSpan = null,
                            onVisibleDaysChanged = { _, _ -> }, onNowLineResolutionChanged = {},
                        )
                    }
                }
            }
        })
    }

    private fun stored(text: String?): PopupMemory {
        var held = text
        return PopupMemory(read = { held }, write = { held = it })
    }

    @Test
    fun a_menu_left_open_with_add_pinned_comes_back_at_the_start() {
        // What the last run left: the menu at 10:00, "add…" pinned in it.
        var text: String? = null
        PopupMemory(read = { null }, write = { text = it }).let { copy ->
            copy.menuOpened(menuId, PopupMemory.KeptMenu(tenOClock, 160f))
            copy.setHover(addId, true)
        }
        val s = scene(stored(text))
        try {
            s.frames(40)
            assertTrue("add…" in s.texts(), "the menu is back, with no right-click: ${s.texts()}")
            assertTrue("EMBEDDED SEARCH" in s.texts(), "and \"add…\" shows its Search window, pinned: ${s.texts()}")
        } finally {
            onEdt { s.scene.close() }
        }
    }

    @Test
    fun a_right_click_is_remembered_and_its_close_forgets_it() {
        var text: String? = null
        val memory = PopupMemory(read = { text }, write = { text = it })
        val s = scene(memory)
        try {
            s.frames(20)
            val at = Offset(160f, 300f)
            onEdt {
                s.time += 100L
                s.scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = s.time)
                s.scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = s.time, buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
            }
            s.frames(3)
            onEdt { s.time += 60L; s.scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = s.time, button = PointerButton.Secondary) }
            s.frames(5)
            assertTrue("add…" in s.texts())
            // The next run finds it.
            val next = PopupMemory(read = { text }, write = {})
            val kept = assertNotNull(next.takeMenu(menuId) { true }, "remembered: $text")
            assertTrue(kept.atMillis > 0L)
            assertNull(next.takeMenu(menuId) { true }, "handed back once")
            // Escape closes it: forgotten.
            onEdt {
                s.time += 50L
                s.scene.sendKeyEvent(androidx.compose.ui.input.key.KeyEvent(androidx.compose.ui.input.key.Key.Escape, androidx.compose.ui.input.key.KeyEventType.KeyDown))
            }
            s.frames(5)
            if ("add…" !in s.texts()) {
                assertNull(PopupMemory(read = { text }, write = {}).takeMenu(menuId) { true }, "closed, forgotten: $text")
            }
        } finally {
            onEdt { s.scene.close() }
        }
    }

    /** Persisted-DB compatibility: the row an older build wrote reads with no menu and no hover pop-up. */
    @Test
    fun an_older_row_reads_with_no_menu() {
        val older = """{"fields":["Search#2/x"],"trees":{"Search#2▾":["sort"]}}"""
        val m = PopupMemory(read = { older }, write = {})
        assertTrue(m.fieldOpen("Search#2/x"))
        assertNull(m.takeMenu(menuId) { true })
        assertFalse(m.hoverOpen(addId))
    }

    /** A menu opened afresh forgets what was pinned inside the one before; one closed, every pop-up in it. */
    @Test
    fun opening_or_closing_the_menu_forgets_what_was_inside() {
        var text: String? = null
        val m = PopupMemory(read = { text }, write = { text = it })
        m.menuOpened(menuId, PopupMemory.KeptMenu(tenOClock, 1f))
        m.setHover(addId, true)
        m.setTree("$addId/calendar menu:add▾", listOf("on"))
        m.menuOpened(menuId, PopupMemory.KeptMenu(tenOClock + 60_000L, 2f))
        assertFalse(m.hoverOpen(addId))
        assertNull(m.tree("$addId/calendar menu:add▾"))
        m.setHover(addId, true)
        m.menuClosed(menuId, tenOClock)
        assertTrue(m.hoverOpen(addId), "a close of an older opening changes nothing")
        m.menuClosed(menuId, tenOClock + 60_000L)
        assertFalse(m.hoverOpen(addId))
    }

    /** At the start, what hangs from a window no longer open is dropped ([PopupMemory.kept]). */
    @Test
    fun the_menu_of_a_closed_window_is_dropped() {
        var text: String? = null
        PopupMemory(read = { text }, write = { text = it }).menuOpened(menuId, PopupMemory.KeptMenu(tenOClock, 1f))
        val read = PopupMemory.kept(text) { it != owner }
        assertNull(PopupMemory(read = { read }, write = {}).takeMenu(menuId) { true })
        val kept = PopupMemory.kept(text) { it == owner }
        assertNotNull(PopupMemory(read = { kept }, write = {}).takeMenu(menuId) { true })
    }
}
