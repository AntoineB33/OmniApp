package org.example.project

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchWindow

/** User 2027-01-01: *"In the task row, remove the category field"* — and a window whose rows are given the part "categories" says the names alone. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class TaskRowCategoriesTest {
    private fun textsOf(layout: List<SearchDomain.RowPart>): List<String> {
        val reduce = SchedulerReducer::reduce
        var state = reduce(SchedulerState.empty(), SchedulerIntent.CreateTask("Read"))
        state = reduce(state, SchedulerIntent.AddTaskCategory(state.tasks.values.first { it.title == "Read" }.id, "Evening"))
        val scene = onEdt { ImageComposeScene(1000, 620, Density(1f)) }
        onEdt {
            scene.setContent {
                SearchWindow(
                    state = state,
                    openers = SearchRowOpeners(onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {}),
                    onStartTaskNow = {},
                    onGoToTaskTree = { _, _ -> },
                    onDeepCopyCell = {},
                    actionHandlers = AddedActionHandlers(
                        onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                        onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
                        onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                    ),
                    onIntent = {},
                    onDismiss = {},
                    config = SearchDomain.Config(kinds = setOf(Kind.Task), rowLayout = layout),
                    onConfigChange = {},
                    initialSize = Size(1000f, 620f),
                )
            }
        }
        try {
            repeat(6) { n -> onEdt { scene.render((n + 1) * 16_000_000L) } }
            return onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }.flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun a_task_s_row_has_no_categories_field() {
        val texts = textsOf(emptyList())
        assertTrue("Read" in texts, texts.toString())
        assertTrue("Evening" !in texts && "+ category" !in texts, texts.toString())
        val chosen = textsOf(listOf(SearchDomain.RowPart.Arrow, SearchDomain.RowPart.Title, SearchDomain.RowPart.Categories))
        assertTrue("Read" in chosen && "Evening" in chosen, chosen.toString())
    }
}
