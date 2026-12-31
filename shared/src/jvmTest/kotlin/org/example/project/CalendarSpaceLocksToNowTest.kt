package org.example.project

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.asCoroutineDispatcher
import org.example.project.ui.GeneralMdMarks

/**
 * `docs/scheduler/calendar requirements.md` § *Lock calendar window* (anomaly 2026-12-22: *"I click on the calendar and
 * press space, but it doesn't lock to now..."*): on the real [App], the Calendar button's window scrolled away from the
 * now-line comes back to it on Space — after a click on the calendar, after one on a row of the window — and not while its
 * search bar is typed in.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class CalendarSpaceLocksToNowTest {
    private var clock = 0L
    // The deployed window's dispatching (`GeneralMdOnTheAppTest.eventThread`).
    private val eventThread = java.util.concurrent.Executor { SwingUtilities.invokeLater(it) }.asCoroutineDispatcher()

    private fun ImageComposeScene.settle(n: Int = 30) = repeat(n) { clock += 16_000_000L; onEdt { render(clock) }; Thread.sleep(5) }
    private fun ImageComposeScene.nodes(): List<SemanticsNode> = onEdt { semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
    private fun SemanticsNode.text() = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    private fun ImageComposeScene.click(at: Offset) {
        onEdt {
            val t = clock / 1_000_000L
            sendPointerEvent(PointerEventType.Move, at, timeMillis = t)
            sendPointerEvent(PointerEventType.Press, at, timeMillis = t + 1, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            sendPointerEvent(PointerEventType.Release, at, timeMillis = t + 2, button = PointerButton.Primary)
        }
        settle()
    }

    private fun ImageComposeScene.space() {
        onEdt {
            sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyDown, codePoint = ' '.code))
            sendKeyEvent(KeyEvent(Key.Spacebar, KeyEventType.KeyUp, codePoint = ' '.code))
        }
        settle()
    }

    @Test
    fun space_in_the_calendars_window_locks_it_to_now() = restoringAppSeams {
        val scene = onEdt { ImageComposeScene(1400, 900, density = Density(1f), coroutineContext = eventThread) { App(store = null) } }
        try {
            scene.settle(60)
            scene.click(scene.nodes().first { it.text() == "Calendar" && it.boundsInWindow.left < 60f }.boundsInWindow.center)
            scene.settle(30)
            val window = scene.nodes().last { it.config.contains(GeneralMdMarks.Frame) }.boundsInWindow
            fun inWindow() = scene.nodes().filter { window.contains(it.boundsInWindow.center) }
            // Where each hour is drawn: what a scroll moves, and the lock puts back.
            // Measured from the calendar's own month, where it is laid out and not where it is seen: a press on the bare
            // calendar selects its row, and the list scrolls that row's bottom edge into view, its month out at the top.
            fun monthTop() = scene.nodes().first { it.text()?.matches(Regex("[A-Z][a-z]+ 20\\d\\d")) == true && it.positionInWindow.x > window.left }.positionInWindow.y
            fun hours(): Map<String, Float> =
                inWindow().filter { it.text()?.matches(Regex("\\d{1,2}(:\\d\\d)?( ?[AP]M)?")) == true && it.boundsInWindow.left < window.left + 120f }
                    .associate { it.text()!! to it.positionInWindow.y - monthTop() }
            fun same(a: Map<String, Float>, b: Map<String, Float>): Boolean {
                val both = a.keys intersect b.keys
                return both.isNotEmpty() && both.all { abs(a.getValue(it) - b.getValue(it)) < 12f }
            }
            val locked = hours()
            assertTrue(locked.isNotEmpty(), "hours are drawn: $window ${inWindow().mapNotNull { n -> n.text()?.let { it to n.boundsInWindow } }}")
            val grid = Offset(window.center.x, window.center.y + 40f)
            fun scrollAway(): Map<String, Float> {
                onEdt { scene.sendPointerEvent(PointerEventType.Scroll, grid, scrollDelta = Offset(0f, 3f), timeMillis = clock / 1_000_000L) }
                scene.settle()
                return hours().also { println("scrolled: $it"); assertFalse(same(locked, it), "the scroll moved the calendar: $locked then $it") }
            }

            // The row before the calendar: a click on the calendar may scroll the row out of view.
            scrollAway()
            val row: Rect = inWindow().first { it.text() == "Calendar" && it.boundsInWindow.top > window.top + 40f }.boundsInWindow
            scene.click(row.center)
            scene.space()
            assertTrue(same(locked, hours()), "after a click on a row of its window: $locked, now ${hours()}")

            scrollAway()
            scene.click(grid)
            scene.space()
            assertTrue(same(locked, hours()), "after a click on the calendar: $locked, now ${hours()}")

            val away = scrollAway()
            val bar = inWindow().first { it.config.contains(SemanticsActions.SetText) }.boundsInWindow
            scene.click(bar.center)
            scene.space()
            assertTrue(same(away, hours()), "typed in the search bar, Space is the bar's: $away, now ${hours()}")
        } finally {
            onEdt { scene.close() }
        }
    }

    /**
     * User 2026-12-31 (*"Stop the scroll"*): a click on the calendar leaves the list round it where it is — taller than the
     * list, it jumped up to 87 px under the pointer. On the grid (a block takes the click, or the bare calendar's row is
     * selected, as the hour has it), then on the month, which selects the row at any hour.
     */
    @Test
    fun a_click_on_the_calendar_does_not_scroll_the_list_around_it() = restoringAppSeams {
        val scene = onEdt { ImageComposeScene(1400, 900, density = Density(1f), coroutineContext = eventThread) { App(store = null) } }
        try {
            scene.settle(60)
            scene.click(scene.nodes().first { it.text() == "Calendar" && it.boundsInWindow.left < 60f }.boundsInWindow.center)
            scene.settle(30)
            val window = scene.nodes().last { it.config.contains(GeneralMdMarks.Frame) }.boundsInWindow
            fun month() = scene.nodes().first { it.text()?.matches(Regex("[A-Z][a-z]+ 20\\d\\d")) == true && it.positionInWindow.x > window.left }
            val top = month().positionInWindow.y
            scene.click(Offset(window.center.x, window.center.y + 40f))
            val afterGrid = month().positionInWindow.y
            scene.click(month().positionInWindow + Offset(20f, 8f))
            val afterMonth = month().positionInWindow.y
            assertTrue(abs(afterGrid - top) < 1f && abs(afterMonth - top) < 1f, "the month at $top, then $afterGrid after a click on the grid, $afterMonth after one on the month")
        } finally {
            onEdt { scene.close() }
        }
    }
}
