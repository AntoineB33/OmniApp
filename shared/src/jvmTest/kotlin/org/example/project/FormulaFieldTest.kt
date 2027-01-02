package org.example.project

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.GraphFormulas
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.FormulaField

/** The formula of an element, typed in its actions: taken when Enter ends the typing, kept as typed with the reason where it cannot be read. */
@OptIn(InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class FormulaFieldTest {
    @Test
    fun a_formula_is_typed_corrected_and_taken() = onEdt<Unit> {
        var state by mutableStateOf(SchedulerState.empty().copy(mdElements = listOf("Health", "Work", "Sport").map { MdElement(it, "# $it") }))
        val sport = SearchDomain.Kind.Md.name + "/Sport"
        val scene = ImageComposeScene(600, 400, density = Density(1f)) {
            MaterialTheme {
                Column { FormulaField(state, listOf(sport)) { command -> state = SchedulerReducer.reduce(state, (command as SearchDomain.AddedCommand.Raw).intent) } }
            }
        }
        try {
            var time = 0L
            fun frames() = repeat(4) { time += 16_000_000L; scene.render(time) }
            fun nodes(): List<SemanticsNode> = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
            fun field() = nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }
            fun shown() = field().config.getOrNull(SemanticsProperties.EditableText)?.text
            fun texts() = nodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            fun type(text: String) {
                field().config[SemanticsActions.RequestFocus].action!!.invoke()
                frames()
                field().config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text))
                frames()
                scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key = Key.Enter, type = KeyEventType.KeyUp))
                frames()
            }
            frames()
            type("ascendants (Health or Wrk)")
            assertEquals(emptyList(), state.graphRules)
            assertEquals("ascendants (Health or Wrk)", shown(), "what was typed stays, to be mended")
            assertTrue("No element is called \"Wrk\"" in texts(), texts().toString())
            type("ascendants (Health or Work)")
            assertEquals("ascendants (\"Health\" or \"Work\")", shown())
            assertEquals(2, GraphFormulas.graphOf(state)!!.placesOf(sport).size)
            assertTrue("It stands under: Health, Work" in texts(), texts().toString())
            type("")
            assertEquals(emptyList(), state.graphRules)
        } finally {
            scene.close()
        }
    }
}
