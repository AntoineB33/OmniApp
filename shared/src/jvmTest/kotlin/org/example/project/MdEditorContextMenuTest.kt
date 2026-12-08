package org.example.project

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.MdElement
import org.example.project.ui.MdBlock

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class MdEditorContextMenuTest {
    @Test
    fun link_popup_search_bar_tracks_the_open_link_and_lists_matching_notes_after_creation() {
        val content: @Composable () -> Unit = {
            MaterialTheme {
                MdBlock(
                    md = MdElement("md-current", "[[Pro"),
                    all = listOf(
                        MdElement("md-current", "[[Pro"),
                        MdElement("md-project", "# Project Alpha"),
                        MdElement("md-protractor", "# Protractor"),
                        MdElement("md-other", "# Other"),
                    ),
                    onLinkNew = { _, _ -> },
                    onText = {},
                )
            }
        }
        val scene = onEdt { ImageComposeScene(800, 600, density = Density(1f), content = content) }
        try {
            var time = 0L
            fun frames() = repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun texts() = nodes().flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            }
            frames()
            val text = nodes().first {
                it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == "[[Pro" } == true
            }
            val at = Offset(text.boundsInWindow.right - 1f, text.boundsInWindow.center.y)
            onEdt {
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ++time)
                scene.sendPointerEvent(
                    PointerEventType.Press,
                    at,
                    timeMillis = ++time,
                    buttons = PointerButtons(isPrimaryPressed = true),
                    button = PointerButton.Primary,
                )
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ++time, button = PointerButton.Primary)
            }
            frames()

            assertTrue(
                nodes().any { it.config.getOrNull(SemanticsProperties.EditableText)?.text == "Pro" },
                "the popup search bar should mirror the open link",
            )
            val shown = texts()
            val creation = shown.indexOf("New md element “Pro”")
            assertTrue(creation >= 0, shown.toString())
            assertTrue(shown.indexOf("Project Alpha") > creation, shown.toString())
            assertTrue(shown.indexOf("Protractor") > creation, shown.toString())
            assertTrue("Other" !in shown, shown.toString())
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun clicking_read_mode_markdown_places_the_edit_caret_at_the_clicked_source_position() {
        val source = "# abcdefgh"
        val content: @Composable () -> Unit = {
            MaterialTheme {
                MdBlock(
                    md = MdElement("md-current", source),
                    onText = {},
                )
            }
        }
        val scene = onEdt { ImageComposeScene(800, 600, density = Density(1f), content = content) }
        try {
            var time = 0L
            fun frames() = repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            frames()
            val text = nodes().first {
                it.config.getOrNull(SemanticsProperties.Text)?.any { value -> value.text == "abcdefgh" } == true
            }
            val at = text.boundsInWindow.center
            onEdt {
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = ++time)
                scene.sendPointerEvent(
                    PointerEventType.Press,
                    at,
                    timeMillis = ++time,
                    buttons = PointerButtons(isPrimaryPressed = true),
                    button = PointerButton.Primary,
                )
                scene.sendPointerEvent(
                    PointerEventType.Release,
                    at,
                    timeMillis = ++time,
                    button = PointerButton.Primary,
                )
            }
            frames()
            val field = nodes().first { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            val selection = assertNotNull(field.config.getOrNull(SemanticsProperties.TextSelectionRange))
            assertTrue(selection.start in 4..9, "the click in the heading text should place the caret near the click: $selection")
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun right_clicking_an_editing_note_offers_link_actions() {
        var written = ""
        val content: @Composable () -> Unit = {
            MaterialTheme {
                MdBlock(
                    md = MdElement("md-current"),
                    all = listOf(MdElement("md-current"), MdElement("md-existing", "# Projects")),
                    onLinkNew = { _, _ -> },
                    onText = { written = it },
                )
            }
        }
        val scene = onEdt { ImageComposeScene(800, 600, density = Density(1f), content = content) }
        try {
            var time = 0L
            fun frames() = repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun texts() = nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { text -> text.text } }
            frames()
            val field = nodes().first { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            val at: Offset = field.boundsInWindow.center
            onEdt {
                time += 1_000L
                scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time)
                scene.sendPointerEvent(
                    PointerEventType.Press,
                    at,
                    timeMillis = time,
                    buttons = PointerButtons(isSecondaryPressed = true),
                    button = PointerButton.Secondary,
                )
                scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = time + 30, button = PointerButton.Secondary)
            }
            frames()
            val shown = texts()
            assertTrue("Link an existing note" in shown, shown.toString())
            assertTrue("Create a child note" in shown, shown.toString())

            val childAction = nodes().first {
                it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "Create a child note" } == true
            }
            val actionAt = childAction.boundsInWindow.center
            onEdt {
                time += 1_000L
                scene.sendPointerEvent(PointerEventType.Move, actionAt, timeMillis = time)
                scene.sendPointerEvent(PointerEventType.Press, actionAt, timeMillis = time, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, actionAt, timeMillis = time + 30, button = PointerButton.Primary)
            }
            frames()
            assertEquals("[[>", written)
        } finally {
            onEdt { scene.close() }
        }
    }
}
