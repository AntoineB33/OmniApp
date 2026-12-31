package org.example.project

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.CategoryPriorityRows

/** `docs/general/directed graph.md`: "Relative priority" of a task no cell gives time, typed before it has its categories. */
class CategoryPriorityRowsTest {
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun a_priority_relative_to_the_root_is_typed_and_taken_back() {
        val start = listOf("main tree", "D").fold(SchedulerState.empty()) { s, t -> SchedulerReducer.reduce(s, SchedulerIntent.CreateTask(t)) }
        val root = start.tasks.values.first { it.title == "main tree" }.id
        val d = start.tasks.values.first { it.title == "D" }.id
        val main = start.cells.values.first { it.taskId == root }
        var state by mutableStateOf(SchedulerReducer.reduce(start, SchedulerIntent.SetPriorityWeight(main.id, 0, 1.0)))
        val scene = onEdt {
            ImageComposeScene(800, 300) {
                CategoryPriorityRows(state, listOf(SearchDomain.TaskResult(d, "D", emptyList(), inTaskTree = false))) { command ->
                    state = SchedulerReducer.reduce(state, (command as SearchDomain.AddedCommand.Raw).intent)
                }
            }
        }
        try {
            var time = 0L
            fun frames() = repeat(6) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
            fun texts() = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
            frames()
            assertTrue(texts().any { "relative to main tree" in it && "by default" in it }, "${texts()}")
            val field = nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }
            onEdt { field.config[SemanticsActions.SetText].action!!(AnnotatedString("50")) }
            frames()
            assertEquals(listOf(0.5), state.categoryPriorities.map { it.share })
            assertTrue(texts().any { "back to the default" in it }, "${texts()}")
            val back = nodes().first { n -> n.config.getOrNull(SemanticsActions.OnClick) != null && n.config.getOrNull(SemanticsActions.SetText) == null }
            onEdt { back.config[SemanticsActions.OnClick].action!!() }
            frames()
            assertEquals(emptyList(), state.categoryPriorities)
        } finally {
            onEdt { scene.close() }
        }
    }
}
