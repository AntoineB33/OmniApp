package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.DetachedAs
import org.example.project.ui.DetachedDrag
import org.example.project.ui.EMBEDDED_SEARCH_SPLITS
import org.example.project.ui.LocalPopupChrome
import org.example.project.ui.LocalPopupDetacher
import org.example.project.ui.LocalPopupResizer
import org.example.project.ui.OPTION_HANDLERS
import org.example.project.ui.OPTION_OPENERS
import org.example.project.ui.PopupChrome
import org.example.project.ui.PopupDetacher
import org.example.project.ui.PopupEdge
import org.example.project.ui.PopupResizer
import org.example.project.ui.SearchOptions
import org.example.project.ui.SearchWindow

/**
 * `docs/general/window_row.md`: *"Every window is resizable and movable"* — a pop-up is a window. **Its far edges resize it where it
 * stands**, a pop-up still; **its edge on its caller makes it a window** (user rule 2026-11-15: *"When a pop-up window gets
 * the position of the side that is stuck to the caller change, it gets shown in the [window bar]"*), that window resized
 * by the rest of the drag, the pop-up gone as it ends. Moving it is its head's ([EveryPopupHeadTest]).
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class PopupResizeEdgesTest {
    @Test
    fun a_pop_ups_far_edge_resizes_it_and_its_stuck_edge_makes_it_a_window() {
        val inPlace = ArrayList<Pair<PopupEdge, Offset>>()
        val windowResized = ArrayList<Pair<PopupEdge, Offset>>()
        val became = ArrayList<DetachedAs>()
        var windowDone = 0
        val resizer = object : PopupResizer {
            // It hangs under its caller: its top edge is the one on it.
            override fun stuckEdges() = setOf(PopupEdge.Top)
            override fun resizeBy(edge: PopupEdge, delta: Offset) { inPlace += edge to delta }
        }
        fun window(how: DetachedAs): DetachedDrag {
            became += how
            return DetachedDrag({}, { windowDone++ }, resizeBy = { edge, d -> windowResized += edge to d })
        }
        val detacher = PopupDetacher(
            canDetach = { false },
            detach = { _, _, _, _ -> DetachedDrag({}, {}) },
            detachSearch = { _, _, how, _, _ -> window(how) },
            detachGiven = { _, _, _, how, _, _ -> window(how) },
        )
        var dismissed = 0
        val options = SearchOptions(options = listOf("0" to "alpha", "1" to "beta"), checked = null, onClick = {})
        val scene = onEdt {
            ImageComposeScene(900, 700, density = Density(1f)) {
                CompositionLocalProvider(
                    LocalPopupDetacher provides detacher,
                    LocalPopupChrome provides PopupChrome(),
                    LocalPopupResizer provides resizer,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        SearchWindow(
                            state = SchedulerState.empty(),
                            openers = OPTION_OPENERS,
                            onStartTaskNow = {},
                            onGoToTaskTree = { _, _ -> },
                            onDeepCopyCell = {},
                            actionHandlers = OPTION_HANDLERS,
                            onIntent = {},
                            onDismiss = { dismissed++ },
                            config = SearchDomain.OPTION_SEARCH,
                            onConfigChange = {},
                            splits = EMBEDDED_SEARCH_SPLITS,
                            embedded = true,
                            options = options,
                            modifier = Modifier.size(600.dp, 400.dp),
                        )
                    }
                }
            }
        }
        var time = 0L
        fun frames() = repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun drag(from: Offset, by: Offset) {
            onEdt {
                time += 500L
                scene.sendPointerEvent(PointerEventType.Move, from, timeMillis = time)
                scene.sendPointerEvent(PointerEventType.Press, from, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
            }
            for (step in 1..6) onEdt {
                time += 16L
                scene.sendPointerEvent(PointerEventType.Move, from + by * (step / 6f), timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true))
            }
            onEdt { time += 16L; scene.sendPointerEvent(PointerEventType.Release, from + by, timeMillis = time, button = PointerButton.Primary) }
            frames()
        }
        try {
            frames()
            // Its right edge: resized where it stands, a pop-up still.
            drag(Offset(598f, 200f), Offset(60f, 0f))
            assertTrue(inPlace.isNotEmpty() && inPlace.all { it.first == PopupEdge.Right }, "the right edge resized it in place: $inPlace")
            assertEquals(60f, inPlace.sumOf { it.second.x.toDouble() }.toFloat(), 1f, "by the drag")
            assertTrue(became.isEmpty(), "and it stayed a pop-up: $became")
            assertEquals(0, dismissed)
            // Its top edge, on its caller: a window, resized by the rest of that drag; the pop-up gone as it ends.
            drag(Offset(300f, 2f), Offset(0f, -40f))
            assertEquals(listOf(DetachedAs.Moved), became, "it became its window")
            assertTrue(windowResized.isNotEmpty() && windowResized.all { it.first == PopupEdge.Top }, "the window resized by its top edge: $windowResized")
            assertEquals(1, windowDone, "the drag ended on the window")
            assertEquals(1, dismissed, "and the pop-up is gone")
        } finally {
            onEdt { scene.close() }
        }
    }
}
