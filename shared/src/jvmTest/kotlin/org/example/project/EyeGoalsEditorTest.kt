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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.EyeGoals
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.EyeGoalsEditor

/** The figures of the eye breaks and of the squeeze-blinks are typed in their place in the sentence, and goals are added and removed. */
class EyeGoalsEditorTest {
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun a_goal_is_changed_added_and_removed() {
        var state by mutableStateOf(SchedulerState.empty())
        val scene = onEdt {
            ImageComposeScene(520, 1100, density = Density(1f)) {
                MaterialTheme { Surface { Column { EyeGoalsEditor(state.eyeGoals ?: EyeGoals.DEFAULT, state.blinkGoal) { state = SchedulerReducer.reduce(state, it) } } } }
            }
        }
        var time = 0L
        fun frames(n: Int = 6) = repeat(n) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun said() = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        fun fields() = nodes().filter { SemanticsActions.SetText in it.config }.sortedWith(compareBy({ it.boundsInRoot.top.toInt() / 20 }, { it.boundsInRoot.left }))
        fun type(field: Int, text: String) { onEdt { fields()[field].config[SemanticsActions.SetText].action!!(AnnotatedString(text)) }; frames() }
        fun click(what: String, last: Boolean = false) {
            val all = nodes().filter { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == what } == true }.sortedBy { it.boundsInRoot.top }
            val at: Offset = (if (last) all.last() else all.first()).boundsInRoot.center
            onEdt { scene.sendPointerEvent(PointerEventType.Move, at) }
            onEdt { scene.sendPointerEvent(PointerEventType.Press, at, buttons = PointerButtons(isPrimaryPressed = true)) }
            frames(1)
            onEdt { scene.sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons()) }
            frames()
        }
        try {
            frames(8)
            File("build/eye-goals.png").apply { parentFile.mkdirs() }.writeBytes(onEdt { scene.render(time * 1_000_000L) }.encodeToData()!!.bytes)
            // within 1 h, 1 rest of 5 min: every 2 hours, 2 of 7 minutes.
            type(0, "2")
            assertEquals(120 * 60_000L, state.eyeGoals!![0].withinMillis)
            type(1, "2")
            type(2, "7")
            assertEquals(2 to 7 * 60_000L, state.eyeGoals!![0].rests.single().let { it.count to it.lengthMillis })
            assertTrue(said().none { "Asks for nothing" in it })
            type(2, "300")
            assertTrue(said().any { "Asks for nothing" in it }, "${said()}")
            type(2, "7")
            click("+ Goal")
            assertEquals(3, state.eyeGoals!!.size)
            click("+ Or", last = true)
            assertEquals(2, state.eyeGoals!![2].rests.size)
            click("✕")
            assertEquals(2, state.eyeGoals!!.size)
            assertEquals(EyeGoals.DEFAULT[1], state.eyeGoals!![0], "the first one went")
            type(fields().size - 3, "4")
            assertEquals(4, state.blinkGoal.times)
            state = SchedulerState.empty()
            frames()
            assertNull(state.eyeGoals)
        } finally {
            onEdt { scene.close() }
        }
    }
}
