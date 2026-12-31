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
 * A task may sit under its own descendant, and under itself (user 2026-12-20: *"Any element can be associated with any element, as
 * children, parents, or neither one of them."*): every walk of the tree ends, and the place that closes the loop counts for
 * nothing (`TaskLoops`; the user's rule that such a task has a priority of 0 went on 2026-12-30).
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

    private fun priorities(s: SchedulerState) = SchedulerDomain.absoluteTaskPriorities(s, T0).mapKeys { s.tasks.getValue(it.key).title }

    private fun planned(s: SchedulerState) = SchedulerDomain.schedulableLeaves(s).map { s.tasks.getValue(it).title }.toSet()

    @Test
    fun a_task_under_itself_keeps_the_priority_of_its_highest_place() {
        val s = cyclic()
        val (apple, pie, banana) = listOf("Apple", "Pie", "Banana").map { taskWithTitle(s, it) }
        for (title in listOf("Apple", "Pie", "Banana")) assertEquals(0.5, priorities(s)[title] ?: 0.0, 1e-9, title)
        // The place that closes the loop is no sub-task: Pie and Banana are planned, half of the time each.
        assertEquals(setOf("Pie", "Banana"), planned(s))
        val day = SchedulerDomain.fillSchedule(s, T0, TimeZone.UTC, horizonMillis = T0 + 86_400_000L)
        val held = day.filter { it.taskId in listOf(pie, banana) }.groupBy { it.taskId }.mapValues { (_, on) -> on.sumOf { it.endEpochMillis - it.startEpochMillis }.toDouble() }
        assertEquals(0.5, held.getValue(pie) / held.values.sum(), 0.1)
        // `docs/general/directed graph.md`: relative to an ascendant, over the paths down from it.
        assertEquals(0.5, RelativePriorityDomain.relativePriority(s, apple, main(s)), 1e-9)
        assertEquals(1.0, RelativePriorityDomain.relativePriority(s, pie, apple), 1e-9)
        assertEquals(0.0, RelativePriorityDomain.relativePriority(s, apple, pie), 1e-9)
        // What is beside that place has all of the parent's time.
        val t = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, banana), "Cherry"))
        assertEquals(0.5, priorities(t)["Cherry"] ?: 0.0, 1e-9)
        assertEquals(setOf("Pie", "Cherry"), planned(t))
    }

    /** Neither is higher than the other: each keeps its own place, whichever was put under the other first. */
    @Test
    fun two_tasks_each_under_the_other_keep_their_own_places() {
        var start = org.example.project.scheduler.domain.TaskTreesAsTasks.seeded(SchedulerState.empty(), "main")
        for (title in listOf("Apple", "Pie")) start = r(start, SchedulerIntent.SetCellTitle(freeChildCell(start, main(start)), title))
        val (apple, pie) = listOf("Apple", "Pie").map { taskWithTitle(start, it) }
        for (paths in listOf(listOf(apple to pie, pie to apple), listOf(pie to apple, apple to pie))) {
            val s = paths.fold(start) { s, (task, under) -> r(s, SchedulerIntent.AddTaskPath(task, under)) }
            assertEquals(listOf(0.5, 0.5), listOf("Apple", "Pie").map { priorities(s)[it] })
            assertEquals(setOf("Apple", "Pie"), planned(s))
        }
    }

    private companion object {
        const val T0 = 1_780_000_000_000L
    }
}
