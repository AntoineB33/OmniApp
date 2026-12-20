package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.ui.MessagePopup
import org.example.project.ui.RESULT_ROW_HEIGHT
import org.example.project.ui.raiseOnPress
import org.example.project.ui.transientMenuDismissRoot

/**
 * `docs/general/window_row.md`: *"The UI of the app is composed of rows (or elements), search windows that display those rows, and a
 * system tray"*, *"Every window is associated to another search window called its search configuration window"*, *"A row
 * can vary in height, from standard row height to higher."* A notice ([MessagePopup]) is a Search window — its rows what it
 * says and "OK", its bar's ▾ its search configuration window — and a message too long for one line grows its row, never cut.
 */
@OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class NoticeIsASearchWindowTest {
    private val long = List(30) { "word$it" }.joinToString(" ")

    @Test
    fun a_notice_is_rows_in_a_search_window_and_ok_closes_it() {
        val menus = org.example.project.ui.TransientMenuHost()
        val frames = org.example.project.ui.WindowFrameHost()
        var dismissed = 0
        val scene = onEdt {
            ImageComposeScene(600, 500, density = Density(1f)) {
                CompositionLocalProvider(
                    org.example.project.ui.LocalTransientMenuHost provides menus,
                    org.example.project.ui.LocalWindowFrameHost provides frames,
                ) {
                    Box(Modifier.fillMaxSize().transientMenuDismissRoot(menus).raiseOnPress { frames.blur() }) {
                        MessagePopup(message = long, onDismiss = { dismissed++ })
                    }
                }
            }
        }
        try {
            repeat(3) { onEdt { scene.render() } }
            val nodes = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun texts(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { it.text }
            val message = nodes.firstOrNull { texts(it) == long }
            assertNotNull(message, "the message is a row's text: ${nodes.map(::texts).filter { it.isNotEmpty() }}")
            // Its row grew: the text is taller than one standard row, and wholly shown.
            assertTrue(message.size.height > RESULT_ROW_HEIGHT.value, "the long message wraps, its row growing: ${message.size}")
            // A Search window: its bar's ▾ (its search configuration window) is there.
            assertTrue(nodes.any { it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> "configuration" in d.lowercase() } == true ||
                texts(it) == "▾" }, "the notice has its search configuration button")
            val ok = nodes.first { texts(it) == "OK" }
            val at = ok.boundsInRoot.center
            onEdt {
                scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons(), button = PointerButton.Primary)
                scene.render()
            }
            repeat(2) { onEdt { scene.render() } }
            assertEquals(1, dismissed, "a click on the OK row closes the notice")
        } finally {
            onEdt { scene.close() }
        }
    }

    private val androidx.compose.ui.geometry.Rect.center: Offset get() = Offset((left + right) / 2f, (top + bottom) / 2f)
}
