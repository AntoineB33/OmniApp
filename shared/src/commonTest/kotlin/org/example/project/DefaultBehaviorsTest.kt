package org.example.project

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PresenceEvolutions
import org.example.project.scheduler.domain.RelativePriorityDomain
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TaskTreesAsTasks
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.DEFAULT_MINIMUM_MINUTES
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerSelection
import org.example.project.scheduler.state.SchedulerState

/** docs/general/default behaviors.md (user 2026-12-20), read on a new account. */
class DefaultBehaviorsTest {
    private fun r(state: SchedulerState, intent: SchedulerIntent) = SchedulerReducer.reduce(state, intent)

    private fun freeChildCell(state: SchedulerState, taskId: TaskId): CellId =
        state.lists[state.tasks[taskId]!!.childListId!!]!!.cellIds.last()

    private fun id(state: SchedulerState, title: String): TaskId = state.tasks.values.first { it.title == title }.id

    private fun fresh() = TaskTreesAsTasks.seeded(SchedulerState.empty(), "main")

    private fun near(expected: Double, actual: Double?, what: String) =
        assertTrue(abs(expected - (actual ?: 0.0)) < 1e-9, "$what: expected $expected, was $actual")

    @Test
    fun there_already_are_two_tasks_the_root_of_all_trees_and_the_main_tree_under_it() {
        val s = fresh()
        val main = TaskTreesAsTasks.topTaskIds(s).single()
        assertTrue(WellKnownIds.ROOT_TASK in s.tasks)
        assertEquals(WellKnownIds.ROOT_TASK, SchedulerDomain.parentTaskId(s, s.cells.values.first { it.taskId == main }.id))
    }

    @Test
    fun the_new_users_example_a_over_b_and_c() {
        // "If the new user creates A child of the root of the main tree, and parent of B and C, and does nothing else,
        // then B and C have the presence ratio target evolution 50% every time, A and the root of the main task tree
        // have the presence ratio target evolution 100% every time."
        var s = fresh()
        val main = TaskTreesAsTasks.topTaskIds(s).single()
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, main), "A"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, id(s, "A")), "B"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, id(s, "A")), "C"))
        val p = SchedulerDomain.absoluteTaskPriorities(s, T0)
        near(1.0, p[main], "the main tree's root")
        near(1.0, p[id(s, "A")], "A")
        near(0.5, p[id(s, "B")], "B")
        near(0.5, p[id(s, "C")], "C")
        // The presence ratio target: each task's priority relative to the main tree's root, constant.
        val default = PresenceEvolutions.defaults(s).single { it.id == PresenceEvolutions.DEFAULT_ID }
        assertEquals(main, default.relativeTask)
        assertEquals(PresenceEvolutions.DEFAULT_FORMULA, default.formula)
        assertTrue(default.periods.isEmpty(), "every time")
        // The minimum time target: 45 min, constant.
        assertTrue(listOf("A", "B", "C").all { s.tasks[id(s, it)]!!.minimumMinutes == DEFAULT_MINIMUM_MINUTES && DEFAULT_MINIMUM_MINUTES == 45 })
    }

    @Test
    fun a_task_arriving_shares_with_the_unpinned_children_what_the_pinned_ones_leave() {
        var s = fresh()
        val main = TaskTreesAsTasks.topTaskIds(s).single()
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, main), "A"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, main), "B"))
        // A held at 70 % of main, pinned there.
        s = r(s, SchedulerIntent.SetRelativePriority(id(s, "A"), main, 0.7))
        val aCell = s.cells.values.first { it.taskId == id(s, "A") }.id
        s = r(s, SchedulerIntent.ToggleRelativePriorityPin(id(s, "A"), main, aCell))
        near(0.7, SchedulerDomain.absoluteTaskPriorities(s, T0)[id(s, "A")], "A before")
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, main), "C"))
        val p = SchedulerDomain.absoluteTaskPriorities(s, T0)
        near(0.7, p[id(s, "A")], "A, pinned, keeps its share")
        near(0.15, p[id(s, "B")], "B shares the rest")
        near(0.15, p[id(s, "C")], "C shares the rest")
    }

    /** main / P / (A at three times B's weight, nothing pinned), and main / Q / X. */
    private fun uneven(): SchedulerState {
        var s = fresh()
        val main = TaskTreesAsTasks.topTaskIds(s).single()
        for (title in listOf("P", "Q")) s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, main), title))
        for (title in listOf("A", "B")) s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, id(s, "P")), title))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, id(s, "Q")), "X"))
        s = r(s, SchedulerIntent.SetPriorityWeight(s.cells.values.first { it.taskId == id(s, "A") }.id, 0, 3.0))
        near(0.75, relative(s, "A"), "A before")
        return s.copy(expanded = s.cells.keys.toSet())
    }

    /** The share of [title] among the children of P. */
    private fun relative(s: SchedulerState, title: String): Double {
        val list = s.lists[s.tasks[id(s, "P")]!!.childListId!!]!!
        return RelativePriorityDomain.cellShare(s, list.cellIds.first { s.cells[it]?.taskId == id(s, title) })
    }

    @Test
    fun every_unpinned_child_shares_equally_once_a_task_arrives_by_any_way() {
        val s = uneven()
        val p = id(s, "P")
        val x = id(s, "X")
        val ways = listOf(
            Triple("typed", r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, p), "C")), "C"),
            Triple("a path added", r(s, SchedulerIntent.AddTaskPath(x, p)), "X"),
            Triple("assigned", r(s, SchedulerIntent.AssignTaskId(freeChildCell(s, p), x)), "X"),
            Triple("moved", r(
                s.copy(selection = s.cells.values.first { it.taskId == x }.id.let { SchedulerSelection(main = it, selected = setOf(it)) }),
                SchedulerIntent.MoveSelectedCells(freeChildCell(s, p), insertBefore = true),
            ), "X"),
        )
        for ((way, after, title) in ways) for (child in listOf("A", "B", title)) near(1.0 / 3, relative(after, child), "$way: $child")
        val undone = r(ways.last().second, SchedulerIntent.Undo)
        near(0.75, relative(undone, "A"), "the arrival undone gives the weights back")
    }

    @Test
    fun a_task_created_alone_keeps_0_when_another_tree_arrives() {
        var s = r(fresh(), SchedulerIntent.CreateTask("Alone"))
        s = r(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), "Another"))
        near(0.0, SchedulerDomain.absoluteTaskPriorities(s, T0)[id(s, "Alone")], "the task made alone")
    }

    @Test
    fun a_task_created_as_no_ones_child_has_no_priority() {
        val s = r(fresh(), SchedulerIntent.CreateTask("Alone"))
        val alone = id(s, "Alone")
        // Created on its own (the Search window's "New task"): 0, and the main tree keeps the whole.
        val p = SchedulerDomain.absoluteTaskPriorities(s, T0)
        near(0.0, p[alone], "the task made alone")
        near(1.0, p[TaskTreesAsTasks.topTaskIds(s).first()], "the main tree")
    }

    private companion object {
        const val T0 = 1_780_000_000_000L
    }
}
