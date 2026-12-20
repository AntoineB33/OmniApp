package org.example.project

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.ui.AppWindowFrame
import org.example.project.ui.WindowFrameState
import org.example.project.ui.WindowRow

/**
 * User 2026-12-16 (`docs/general/window_row.md`: *"Every window has a header top"*, not a row; *"the search configuration button […]
 * opens the search configuration window associated to the window of its row"*): **a window's header holds no ▾** — its one
 * search configuration button is in its search bar's row.
 */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class NoConfigurationArrowInHeaderTest {
    @Test
    fun a_windows_one_configuration_arrow_is_in_its_bar_row_not_its_header() {
        val scene = onEdt {
            ImageComposeScene(900, 700, density = Density(1f)) {
                MaterialTheme {
                    AppWindowFrame(
                        title = "Editor",
                        state = WindowFrameState("Editor#1", Offset.Zero, Size(600f, 500f)),
                        onClose = {},
                        sizeContext = "Editor",
                        rows = listOf(WindowRow("a", "First row"), WindowRow("b", "Second row")),
                    )
                }
            }
        }
        try {
            repeat(6) { onEdt { scene.render() } }
            val nodes = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun boundsOf(text: String) = nodes.filter { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }.map { it.boundsInWindow }
            val title = boundsOf("Editor").single()
            val arrows = boundsOf("▾")
            assertEquals(1, arrows.size, "one search configuration button: $arrows")
            assertTrue(arrows.single().top >= title.bottom, "the ▾ is under the header, in the bar's row: ${arrows.single()} vs title $title")
        } finally {
            onEdt { scene.close() }
        }
    }

    /** `docs/general/window_row.md`: *"Every window has a header top, shown or hidden"* — a framed window's too, from its background menu. */
    @Test
    fun a_framed_windows_header_is_hidden_and_shown_again_from_its_background_menu() {
        val scene = onEdt {
            ImageComposeScene(900, 700, density = Density(1f)) {
                MaterialTheme {
                    AppWindowFrame(
                        title = "Editor",
                        state = WindowFrameState("Editor#1", Offset.Zero, Size(600f, 500f)),
                        onClose = {},
                        sizeContext = "Editor",
                        rows = listOf(WindowRow("a", "First row")),
                    )
                }
            }
        }
        var time = 0L
        fun frames() = repeat(8) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun has(text: String) = nodes().any { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }
        fun at(text: String) = nodes().first { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }.boundsInWindow.center
        fun click(p: Offset, secondary: Boolean = false) {
            val button = if (secondary) androidx.compose.ui.input.pointer.PointerButton.Secondary else androidx.compose.ui.input.pointer.PointerButton.Primary
            val buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = !secondary, isSecondaryPressed = secondary)
            onEdt { time += 16L; scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, p, timeMillis = time) }
            onEdt { time += 16L; scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, p, timeMillis = time, buttons = buttons, button = button) }
            onEdt { time += 60L; scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, p, timeMillis = time, button = button) }
            frames()
        }
        try {
            frames()
            assertTrue(has("Editor"), "shown at first")
            // The window's background: under its one row.
            click(Offset(300f, 420f), secondary = true)
            assertTrue(has("Hide the header"), "its background menu offers the header")
            click(at("Hide the header"))
            frames()
            assertTrue(!has("Editor"), "the header is hidden")
            // Every menu stays open after its entry is chosen (user rule 2026-11-15): it now offers the header back.
            if (!has("Show the header")) click(Offset(300f, 400f), secondary = true)
            assertTrue(has("Show the header"), "and offered back")
            click(at("Show the header"))
            frames()
            assertTrue(has("Editor"), "shown again")
        } finally {
            onEdt { scene.close() }
        }
    }
}
