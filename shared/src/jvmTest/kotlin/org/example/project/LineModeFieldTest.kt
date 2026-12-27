package org.example.project

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.LineModeField

/** User 2026-12-27: what a mode switches with it is the user's to change under its switch, *"with an error showing when there is an error"*. */
class LineModeFieldTest {
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun the_action_is_unfolded_changed_and_its_error_shown() {
        var state by mutableStateOf(SchedulerState.empty())
        fun does() = LineModes.actionOf(state.modeActions, LineMode.LessIntensive, true)
        val scene = onEdt {
            ImageComposeScene(300, 1100, density = Density(1f)) {
                MaterialTheme {
                    Surface {
                        Column {
                            LineModeField(
                                LineMode.LessIntensive, "Mode \"less intensive screen tasks\"", state.modeSwitches, state.modeActions,
                                { mode, on -> state = SchedulerReducer.reduce(state, SchedulerIntent.SetLineMode(mode, on)) },
                                { mode, on, what -> state = SchedulerReducer.reduce(state, SchedulerIntent.SetModeAction(mode, on, what)) },
                            )
                        }
                    }
                }
            }
        }
        var time = 0L
        fun frames(n: Int = 4) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun said() = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        fun click(at: Offset) {
            onEdt { scene.sendPointerEvent(PointerEventType.Move, at) }
            onEdt { scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true)) }
            frames(1)
            onEdt { scene.sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons()) }
            frames(8)
        }
        fun text(what: String) = nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == what } == true }
        /** The answer on the row of [other], in the first of the two lists: switched on. */
        fun answerOf(other: LineMode): SemanticsNode {
            val row = text("\"${other.title}\"").minBy { it.boundsInRoot.top }.boundsInRoot
            return listOf("unchanged", "on", "off").flatMap(::text).single { it.boundsInRoot.center.y in row.top..row.bottom }
        }
        try {
            frames(8)
            assertTrue("Switched on, it switches:" !in said(), "folded at first")
            click(text("▸").single().boundsInRoot.center)
            assertEquals("off", answerOf(LineMode.ReadingABook).config[SemanticsProperties.Text].single().text)
            assertEquals("unchanged", answerOf(LineMode.Inactivity).config[SemanticsProperties.Text].single().text)
            assertTrue("Back to the default" !in said())
            // off → unchanged → on: with "less intensive screen tasks", that cannot be.
            click(answerOf(LineMode.ReadingABook).boundsInRoot.center)
            assertTrue(LineMode.ReadingABook !in does())
            click(answerOf(LineMode.ReadingABook).boundsInRoot.center)
            assertEquals(true, does()[LineMode.ReadingABook])
            assertTrue(said().any { "cannot both be on" in it }, "${said()}")
            val image = onEdt { scene.render(time * 1_000_000L) }
            File("build/line-mode-field.png").apply { parentFile.mkdirs() }.writeBytes(image.encodeToData()!!.bytes)
            click(text("Back to the default").single().boundsInRoot.center)
            assertEquals(emptyMap(), state.modeActions)
            assertTrue(said().none { "cannot both be on" in it })
        } finally {
            onEdt { scene.close() }
        }
    }
}
