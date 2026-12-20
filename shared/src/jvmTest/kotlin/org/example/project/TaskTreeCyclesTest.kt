package org.example.project

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.RelativePriorityDomain
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TaskPathsDomain
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * docs/general/window_row.md (user 2026-12-20): *"Any element can be associated with any element, as children, parents, or
 * neither one of them."* And docs/general/default behaviors.md: *"If T is also one of its ascendants, its priority, if
 * unpinned, is 0."* A task may sit under its own descendant, and under itself: every walk of the tree ends.
 */
class TaskTreeCyclesTest {
    private fun r(state: SchedulerState, intent: SchedulerIntent) = SchedulerReducer.reduce(state, intent)

    private fun freeChildCell(state: SchedulerState, taskId: TaskId): CellId =
        state.lists[state.tasks[taskId]!!.childListId!!]!!.cellIds.last()

    private fun taskWithTitle(state: SchedulerState, title: String): TaskId = state.tasks.values.first { it.title == title }.id

    private val main get() = { s: SchedulerState -> org.example.project.scheduler.domain.TaskTreesAsTasks.topTaskIds(s).first() }

    /** main → Apple → Pie, main → Banana; then Apple under Pie (a cycle) and Banana under itself; everything expanded. */
    private fun cyclic(): SchedulerState {
        var s = org.example.project.scheduler.domain.TaskTreesAsTasks.seeded(SchedulerState.empty(), "main")
        val root = main(s)
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, root), "Apple"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, taskWithTitle(s, "Apple")), "Pie"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, root), "Banana"))
        val apple = taskWithTitle(s, "Apple")
        val pie = taskWithTitle(s, "Pie")
        val banana = taskWithTitle(s, "Banana")
        assertTrue(TaskPathsDomain.canAddUnder(s, apple, pie), "Apple under its own child")
        s = within { r(s, SchedulerIntent.AddTaskPath(apple, pie)) }
        assertTrue(TaskPathsDomain.canAddUnder(s, banana, banana), "Banana under itself")
        s = within { r(s, SchedulerIntent.AddTaskPath(banana, banana)) }
        assertTrue(ElementTree.canLink(s, SearchDomain.taskKey(pie), SearchDomain.taskKey(main(s))), "the tree's root under Pie")
        return s.copy(expanded = s.cells.keys.toSet())
    }

    private fun <T> within(seconds: Long = 20, block: () -> T): T {
        val pool = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
        try {
            return pool.submit(block).get(seconds, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun a_task_may_sit_under_its_own_descendant_and_every_walk_ends() {
        val s = cyclic()
        val apple = taskWithTitle(s, "Apple")
        val pie = taskWithTitle(s, "Pie")
        assertEquals(setOf("main", "Pie"), TaskPathsDomain.occurrences(s, apple).map { it.label.substringAfterLast(" / ") }.toSet())
        within {
            val rows = SchedulerDomain.visibleRows(s)
            assertTrue(rows.size in 6..40, "a finite drawing: ${rows.size}")
            SchedulerDomain.firstTaskOccurrences(s)
            SchedulerDomain.tasksInTree(s)
            SchedulerDomain.schedulableLeaves(s)
            SchedulerDomain.shortestTaskTreePaths(s)
            SchedulerDomain.eligibleAssignTaskIds(s, freeChildCell(s, pie), "")
            RelativePriorityDomain.occurrenceChains(s, apple, main(s))
            TaskPathsDomain.candidates(s, apple, "")
            SearchDomain.results(s, setOf(SearchDomain.Kind.Task), "")
            ElementTree.descendantsOf(s, SearchDomain.taskKey(apple))
            SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))
            SchedulerDomain.fillSchedule(s, T0, TimeZone.UTC, horizonMillis = T0 + 86_400_000L)
            val appleCells = s.cells.values.filter { it.taskId == apple }.map { it.id }
            assertTrue(SchedulerDomain.copyCellsText(s, appleCells, SchedulerDomain.FULL_SUBTREE_DEPTH).isNotBlank())
            SchedulerDomain.deepCopyPathTitles(s, appleCells, 50)
            SchedulerDomain.cellsUnder(s, s.rootListId)
            appleCells.forEach { a -> s.cells.keys.forEach { SchedulerDomain.isInVisualSubtree(s, it, a) } }
            SearchDomain.elementsDeepestPath(s, listOf(SearchDomain.taskKey(apple)), 50)
            // The reducer over the cycle: undo, redo, moving and removing a place.
            var t = r(s, SchedulerIntent.Undo)
            t = r(t, SchedulerIntent.Redo)
            val underPie = TaskPathsDomain.occurrences(t, apple).first { it.label.endsWith("Pie") }.cellId
            t = r(t, SchedulerIntent.RemoveTaskPath(underPie))
            assertEquals(1, TaskPathsDomain.occurrences(t, apple).size)
        }
    }

    @Test
    fun the_tree_draws_a_cycle_expanded_everywhere() {
        val s = cyclic()
        val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(800, 900, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme {
                    org.example.project.scheduler.ui.TaskTreeView(
                        state = s,
                        priorities = SchedulerDomain.absoluteTaskPriorities(s, T0),
                        onIntent = {},
                        keyboardActive = false,
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(800.dp),
                    )
                }
            }
        }
        try {
            within { repeat(3) { onEdt { scene.render() } } }
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun a_task_that_is_one_of_its_own_ascendants_has_no_priority() {
        val s = cyclic()
        val p = SchedulerDomain.absoluteTaskPriorities(s, T0)
        val apple = taskWithTitle(s, "Apple")
        val pie = taskWithTitle(s, "Pie")
        val banana = taskWithTitle(s, "Banana")
        assertEquals(0.0, p[apple] ?: 0.0, "Apple is under Pie, its own child")
        assertEquals(0.0, p[pie] ?: 0.0, "Pie is under Apple, under Pie")
        assertEquals(0.0, p[banana] ?: 0.0, "Banana is under itself")
    }

    private companion object {
        const val T0 = 1_780_000_000_000L
    }
}
