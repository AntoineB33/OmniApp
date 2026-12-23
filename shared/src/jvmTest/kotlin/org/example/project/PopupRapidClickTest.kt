package org.example.project

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.example.project.ui.OpenedBy
import org.example.project.ui.onHoverEnter
import org.example.project.ui.popupOpener
import org.example.project.ui.reportsHover
import org.example.project.ui.DayField
import org.example.project.ui.InfoHint
import org.example.project.ui.callerList
import org.example.project.ui.callerRow
import org.example.project.ui.LocalTransientMenuHost
import org.example.project.ui.PopupOpener
import org.example.project.ui.PopupOpeners
import org.example.project.ui.TransientMenuHost
import org.example.project.ui.transientMenuDismissRoot

/**
 * Anomaly 2026-11-20: *"Often when I rapidly click on a down arrow, it appears and disappears in a blink. It also happens
 * for rows that show a window when hovering over it."* and *"The bubble info must appear only at the position of the
 * mouse, even if it is moving."* — drawn off screen, rapid press/release pairs sent to the real controls, and the pointer
 * moved over an info bubble's control.
 *
 * A scene has no window of its own, so the platform's report of the keyboard leaving a pop-up (the desktop's menu window
 * losing it to the window the press landed in) is sent as the desktop's menu sends it, through the one funnel
 * ([PopupOpeners.keyboardLeft]) — before the click and after it, the two orders AWT reports it in.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class PopupRapidClickTest {

    private class Harness(content: @androidx.compose.runtime.Composable () -> Unit) {
        val menus = TransientMenuHost()
        val scene = onEdt {
            ImageComposeScene(900, 900, density = Density(1f)) {
    InARow {
                MaterialTheme {
                    CompositionLocalProvider(LocalTransientMenuHost provides menus) {
                        Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus)) { content() }
                    }
                }
    }
            }
        }
        private var time = 0L

        fun frames(n: Int = 6) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }

        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }

        fun texts(): List<String> = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }

        fun boundsOf(text: String) =
            nodes().last { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }.boundsInWindow

        fun move(at: Offset) {
            onEdt {
                time += 16L
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time)
            }
            frames(2)
        }

        fun press(at: Offset) = onEdt {
            time += 16L
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        }

        fun release(at: Offset) = onEdt {
            time += 16L
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time, button = PointerButton.Primary)
        }

        fun scroll(at: Offset, dy: Float) = onEdt {
            time += 16L
            scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, dy), timeMillis = time)
        }

        /** A press and its release, a frame apart: one quick click. */
        fun click(at: Offset) {
            press(at)
            frames(1)
            release(at)
            frames(2)
        }

        /** The gesture over: past [PopupOpener.SAME_GESTURE] on the clock and on the input events' own (their times). */
        fun gestureOver() {
            Thread.sleep(PopupOpener.SAME_GESTURE.inWholeMilliseconds + 100)
            time += PopupOpener.SAME_GESTURE.inWholeMilliseconds + 100
        }

        fun close() = onEdt { scene.close() }
    }

    private var harness: Harness? = null

    @AfterTest
    fun closeScene() {
        harness?.close()
    }

    /**
     * A drop-down's field clicked rapidly — a double click, a run of clicks — opens its menu and leaves it open: the
     * root observer does not close it on the second press, and the second click is the first one's gesture. A click
     * once the gesture is over closes it, as ever.
     */
    @Test
    fun a_drop_down_clicked_rapidly_stays_open() {
        val h = Harness {
            Box(Modifier.padding(40.dp)) { DayField(date = null, blank = "pick a day", today = LocalDate(2026, 11, 20), enabled = true) {} }
        }.also { harness = it }
        h.frames()
        val face = h.boundsOf("pick a day  ▾").center
        h.move(face)
        val open = { "Mon" in h.texts() }
        assertFalse(open(), "closed before any click")
        repeat(4) { i ->
            h.click(face)
            h.frames(4)
            assertTrue(open(), "click ${i + 1} of a rapid run: the menu is open")
        }
        // The gesture over: the next click closes it.
        h.gestureOver()
        h.click(face)
        h.frames(4)
        assertFalse(open(), "a click on its field after the gesture closes it")
        // A double click on it closed opens it, and leaves it open.
        h.gestureOver()
        h.click(face)
        h.click(face)
        h.frames(4)
        assertTrue(open(), "a double click is one click")
        // A press elsewhere still closes it.
        h.gestureOver()
        val away = Offset(800f, 800f)
        h.move(away)
        h.click(away)
        h.frames(4)
        assertFalse(open(), "a press outside closes the menu")
    }

    /**
     * A hover pop-up's ▾, wired as `ConfigurationTreeArrow` wires its own — its tracker ([MenuHoverTracker]), its opener
     * ([popupOpener], [OpenedBy]), its click ([MenuHoverTracker.clickedOpener]): hovered, it opens; rapid clicks pin it and
     * never close it, whether the platform reports the keyboard leaving the pop-up before a click or after it — the loss
     * is never applied, the pop-up gets the keyboard back. A click after the gesture closes the pinned pop-up (the
     * toggle), and a press away from the arrow is the loss it always was.
     *
     * Not `ConfigurationTreeArrow` itself: its menu is focusable, and in a scene with no window a focusable menu is
     * Material's popup, which takes the pointer off the layer under it (the arrow is left the moment it opens) — where on
     * the desktop it is a window of its own and the arrow keeps the pointer. So the menu here is not focusable.
     */
    @Test
    fun a_hover_pop_up_s_arrow_clicked_rapidly_keeps_its_pop_up() {
        val h = Harness {
            var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            val hover = org.example.project.ui.rememberMenuHoverTracker { open = false }
            val opener = org.example.project.ui.rememberPopupOpener()
            Box(Modifier.padding(40.dp)) {
                Text(
                    "▾",
                    Modifier
                        .reportsHover(hover, pinOnPress = false)
                        .popupOpener(opener, open)
                        .onHoverEnter { if (!open) { hover.unpin(); open = true } }
                        .clickable {
                            val was = open
                            if (hover.clickedOpener(opener, was, toggles = true)) {
                                if (!was) hover.unpin()
                                open = true
                                hover.pin()
                            } else {
                                open = false
                            }
                        }
                        .padding(8.dp),
                )
                OpenedBy(opener) {
                    CompositionLocalProvider(org.example.project.ui.LocalMenuHover provides hover) {
                        org.example.project.ui.AppDropdownMenu(
                            expanded = open,
                            onDismissRequest = { open = false },
                            modifier = Modifier.reportsHover(hover),
                            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
                        ) { Text("Inside the pop-up", Modifier.padding(8.dp)) }
                    }
                }
            }
        }.also { harness = it }
        h.frames()
        val arrow = h.boundsOf("▾").center
        h.move(arrow)
        h.frames(4)
        val open = { "Inside the pop-up" in h.texts() }
        assertTrue(open(), "hovered, the arrow opens its pop-up")
        val opener = assertNotNull(PopupOpeners.under, "the pointer is on the arrow, the pop-up's opener")
        var lost = 0
        var kept = 0
        fun lossReported() {
            val handle = PopupOpeners.keyboardLeft(opener, lost = { lost++ }, kept = { kept++ })
            if (handle != null) pending += handle
        }
        repeat(4) { i ->
            // The platform reports the press as the keyboard leaving the pop-up: before the click, or after it.
            h.press(arrow)
            if (i % 2 == 0) lossReported()
            h.frames(1)
            h.release(arrow)
            h.frames(2)
            if (i % 2 == 1) lossReported()
            h.frames(3)
            assertTrue(open(), "click ${i + 1} of a rapid run: the pop-up is open")
            assertEquals(0, lost, "click ${i + 1}: the loss its press reported was the click's to answer")
        }
        assertEquals(4, kept, "each report gave the keyboard back to the pop-up the click kept")
        pending.forEach(PopupOpeners::expire)
        assertEquals(0, lost, "no loss left waiting once its click came")
        // The gesture over: a click on the arrow closes the pinned pop-up.
        h.gestureOver()
        h.press(arrow)
        lossReported()
        h.frames(1)
        h.release(arrow)
        h.frames(4)
        assertFalse(open(), "a click after the gesture closes the pinned pop-up (the toggle)")
        assertEquals(0, lost, "closed by its click, not by the loss")
        // Open again, a press away from the arrow is a loss like any other.
        h.gestureOver()
        h.click(arrow)
        h.frames(4)
        assertTrue(open())
        h.move(Offset(850f, 850f))
        lossReported()
        assertEquals(1, lost, "a press elsewhere: the loss is applied at once")
    }


    /**
     * Anomaly 2026-11-22: *"the info bubble sometimes gets stuck when I vertically scroll on the list of rows."* The pointer
     * rests on a row of a scrolling list and the wheel turns: whatever bubble is shown is the one of the row now under the
     * pointer, at the pointer — or none — never the bubble of a row the list carried away.
     */
    @Test
    fun scrolling_under_a_resting_pointer_never_leaves_a_bubble_behind() {
        val h = Harness {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.padding(40.dp).width(600.dp).height(400.dp)) {
                items(60) { i ->
                    InfoHint(text = "Bubble $i", modifier = Modifier.width(600.dp)) { Text("Row $i", Modifier.padding(4.dp)) }
                }
            }
        }.also { harness = it }
        h.frames()
        val at = h.boundsOf("Row 3").center
        h.move(at)
        assertTrue("Bubble 3" in h.texts(), "hovered, row 3 shows its bubble")
        repeat(20) { step ->
            h.scroll(at, if (step < 10) 4f else -4f)
            h.frames(12)
            val bubbles = h.texts().filter { it.startsWith("Bubble ") }
            val under = h.nodes().firstOrNull { n ->
                n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Row ") } == true && n.boundsInWindow.let { b -> at.y >= b.top - 4f && at.y < b.bottom + 4f }
            }?.config?.getOrNull(SemanticsProperties.Text)?.first()?.text?.removePrefix("Row ")
            assertTrue(bubbles.size <= 1, "step $step: one bubble at most, none left behind: $bubbles")
            bubbles.forEach { b ->
                assertEquals("Bubble $under", b, "step $step: the bubble is the row's under the pointer")
                val box = h.boundsOf(b)
                assertTrue(kotlin.math.abs(box.center.x - at.x) < 400f && kotlin.math.abs(box.center.y - at.y) < 450f, "step $step: the bubble by the pointer: $box")
            }
        }
    }

    private val pending = ArrayList<Any>()

    /**
     * User 2026-12-18: the info bubble is a pop-up window like any other, its caller the POINTER (docs/general/window_row.md § caller,
     * [org.example.project.ui.HoverBubbleWindow]): it stands against the pointer, never over it, wherever on the control
     * the pointer is — placed once, as it appears, then moving with the pointer (user 2026-12-21) — never hung from the
     * control's corner.
     */
    @Test
    fun the_info_bubble_follows_the_pointer() {
        val h = Harness {
            Box(Modifier.padding(40.dp)) {
                InfoHint(text = "What this is", modifier = Modifier.width(600.dp)) { Text("A wide row with an info bubble") }
            }
        }.also { harness = it }
        h.frames()
        val row = h.boundsOf("A wide row with an info bubble")
        assertFalse("What this is" in h.texts(), "no bubble before a hover")
        val lefts = ArrayList<Float>()
        // The control is 600 wide from the padding (40): its far end is well past where a bubble against its start stands.
        for (x in listOf(row.left + 10f, 40f + 580f)) {
            val at = Offset(x, row.center.y)
            h.move(at)
            val bubble = h.boundsOf("What this is")
            assertTrue(bubble.height >= 10f && bubble.width >= 10f, "its row shown whole, not squeezed out of a window too short: $bubble")
            assertFalse(bubble.contains(at), "the bubble never over its pointer ${at}: $bubble")
            assertTrue(kotlin.math.abs(bubble.center.x - at.x) < 400f && kotlin.math.abs(bubble.center.y - at.y) < 450f, "the bubble by its pointer $at: $bubble")
            lefts += bubble.left
        }
        assertTrue(lefts[0] != lefts[1], "it moved with the pointer: $lefts")
        // In no row the pointer is its whole caller: the bubble stands against the pointer itself, and a move toward it
        // (up and left) lands on the bubble — which then moves its caller (anomaly 2026-12-20, the calendar's bubble).
        var p = Offset(500f, row.center.y)
        h.move(p)
        var was = h.boundsOf("What this is")
        for ((step, d) in listOf(Offset(-9f, -3f), Offset(-6f, -2f), Offset(-9f, 0f)).withIndex()) {
            p += d
            h.move(p)
            val now = h.boundsOf("What this is")
            assertEquals(was.left + d.x, now.left, 1.5f, "step $step: the pointer moved by $d, the bubble with it: $was → $now")
            // Against the scene's top here, it cannot go up: it is never hidden by the app's sides.
            assertEquals(was.size, now.size, "step $step: the same size")
            assertFalse(now.contains(p), "step $step: the bubble never under the pointer $p: $now")
            was = now
        }
        h.move(Offset(row.center.x, 880f))
        Thread.sleep(200)
        h.frames()
        assertFalse("What this is" in h.texts(), "gone once the pointer left the control and the bubble")
    }

    /**
     * docs/general/window_row.md § caller (user 2026-12-20: *"the current position of the mouse (e.g. the info bubble)"*): **the
     * bubble's caller is where the pointer is now** — every move along its row, however small, either way, takes the bubble
     * along the same distance, stuck to the row ([org.example.project.ui.LocalFollowsCaller]). And an info bubble has no
     * search bar at its top ([org.example.project.scheduler.domain.ContextDomain.BUBBLE]).
     */
    @Test
    fun the_info_bubble_moves_with_every_move_of_the_pointer_and_has_no_search_bar() {
        val h = Harness {
            val list = org.example.project.ui.rememberCallerList()
            org.example.project.ui.ProvideCallerList(list) {
                Box(Modifier.padding(top = 300.dp, start = 40.dp).callerList(list)) {
                    InfoHint(text = "What this is", modifier = Modifier.width(800.dp).height(34.dp).callerRow(0, "row")) {
                        Text("A row with an info bubble")
                    }
                }
            }
        }.also { harness = it }
        h.frames()
        val row = h.boundsOf("A row with an info bubble")
        // Past the bubble's width from the app's left edge, where nothing holds it back.
        var x = 500f
        h.move(Offset(x, row.center.y))
        var was = h.boundsOf("What this is")
        for ((step, dx) in listOf(13f, 13f, 13f, -7f, -20f, -13f, 2f).withIndex()) {
            x += dx
            h.move(Offset(x, row.center.y))
            val now = h.boundsOf("What this is")
            assertTrue(now.width >= 10f && now.height >= 10f, "step $step: its row shown whole: $now")
            assertEquals(was.left + dx, now.left, 1.5f, "step $step: the pointer moved $dx px, the bubble with it: $was → $now")
            assertEquals(was.top, now.top, 1.5f, "step $step: along the row it stays stuck to it: $was → $now")
            was = now
        }
        val fields = h.nodes().filter { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.SetText) != null }
        assertTrue(fields.isEmpty(), "no search bar, no field of any kind, in the bubble: ${fields.map { it.boundsInWindow }}")
    }

    /**
     * docs/general/window_row.md § window attributes, the info bubble: *"a style very space-optimized"* — a short text's bubble is as wide
     * as the text, one row tall; a long one's wraps at the widest a bubble is, and nothing of it is cut (user rule 2026-11-04).
     */
    @Test
    fun an_info_bubble_is_as_large_as_what_it_says_and_cuts_none_of_it() {
        val long = "What this is, said at length: a sentence that no bubble holds on one line, so it goes on under it, and once more, whole to its last word"
        val h = Harness {
            androidx.compose.foundation.layout.Column(Modifier.padding(top = 300.dp, start = 40.dp)) {
                for ((name, text) in listOf("short" to "Now", "long" to long)) {
                    InfoHint(text = text, modifier = Modifier.width(800.dp).height(34.dp)) { Text(name) }
                }
            }
        }.also { harness = it }
        h.frames()
        fun bubbleOf(name: String, text: String): Pair<androidx.compose.ui.geometry.Rect, SemanticsNode> {
            h.move(Offset(600f, h.boundsOf(name).center.y))
            h.frames()
            val owners = onEdt { h.scene.semanticsOwners.map { it.getAllSemanticsNodes(mergingEnabled = false) } }
            val bubble = owners.last { nodes -> nodes.any { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true } }
            val surface = bubble.map { it.boundsInWindow }.filter { it.width < 899f }.maxBy { it.width * it.height }
            return surface to bubble.last { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
        }
        val (small, now) = bubbleOf("short", "Now")
        assertTrue(small.width <= now.size.width + 16f, "as wide as its text and its row's padding: $small around ${now.boundsInWindow}")
        assertTrue(small.height <= 36f, "one row tall: $small")
        val (large, said) = bubbleOf("long", long)
        assertEquals(360f, large.width, 1f, "the widest a bubble is")
        assertEquals(said.size.width.toFloat(), said.boundsInWindow.width, 1f, "no end of a line cut: ${said.boundsInWindow} in $large")
        assertEquals(said.size.height.toFloat(), said.boundsInWindow.height, 1f, "no line cut: ${said.boundsInWindow} in $large")
        assertTrue(said.size.height > 2 * now.size.height, "it wraps: ${said.size} beside ${now.size}")
    }
}
