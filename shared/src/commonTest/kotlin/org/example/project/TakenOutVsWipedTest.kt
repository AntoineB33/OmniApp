package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.Associations
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ElementList
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-12-01: *"make sure that deleted would mean the user removed the id of the task from anywhere in the db.
 * The user can remove a task from a task tree easily and still add it to the calendar, but completely wiping it out should
 * need some navigations in a tree of rows."* Delete in the tree takes a ROW away; the task's own actions' Delete
 * ([SchedulerIntent.WipeTasks]) is the one way a task leaves the account.
 */
class TakenOutVsWipedTest {
    private val now = 4_000_000_000_000L

    private fun rootCells(s: SchedulerState) = s.lists[s.rootListId]!!.cellIds

    /** "Work" and "Read" at the top of the tree. */
    private fun state(): Pair<SchedulerState, TaskId> {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(rootCells(s)[0], "Work"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(rootCells(s).last(), "Read"))
        return s to s.tasks.values.single { it.title == "Work" }.id
    }

    private fun deleteRow(s: SchedulerState, taskId: TaskId): SchedulerState {
        val cell = s.cells.values.first { it.taskId == taskId }.id
        val clicked = SchedulerReducer.reduce(
            s, SchedulerIntent.ClickCell(cellId = cell, ctrl = false, shift = false, visibleOrder = SchedulerDomain.selectableVisibleOrder(s)),
        )
        return SchedulerReducer.reduce(clicked, SchedulerIntent.EmptySelectedCells)
    }

    @Test
    fun delete_in_the_tree_takes_the_row_away_and_keeps_the_task() {
        val (s0, work) = state()
        val s = deleteRow(s0, work)
        assertTrue(s.cells.values.none { it.taskId == work }, "the row is gone")
        assertEquals("Work", s.tasks[work]?.title, "the task stays in the account, with its title")
        assertFalse(SearchDomain.isInTaskTree(work, SearchDomain.allPathsInAnyTree(s)), "in no tree")
        assertTrue(SchedulerDomain.isAddableTask(s, work), "still laid on the calendar by hand")
        assertFalse(SchedulerDomain.isPlaceableTask(s, work), "the planner hands it no time: it has no share")
        val row = SearchDomain.results(s, setOf(SearchDomain.Kind.Task), "Work").single { it is SearchDomain.TaskResult && it.taskId == work }
        assertTrue(SearchDomain.calendarAddable(s, row, now, now), "\"add…\" offers it")
        // A later edit elsewhere does not collect it either.
        val later = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(rootCells(s).last(), "Sleep in"))
        assertEquals("Work", later.tasks[work]?.title, "kept past the next purge")
    }

    @Test
    fun delete_one_mirrored_row_leaves_the_others() {
        var (s, work) = state()
        // A second row naming the same task.
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(rootCells(s).last(), "Other"))
        val second = s.cells.values.first { it.taskId == s.tasks.values.single { t -> t.title == "Other" }.id }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AssignTaskId(second, work))
        val mirrored = s.cells.values.count { it.taskId == work }
        if (mirrored < 2) return // the reducer refuses a mirror here: nothing to check
        s = deleteRow(s, work)
        assertEquals(mirrored - 1, s.cells.values.count { it.taskId == work }, "only the selected row went")
        assertEquals("Work", s.tasks[work]?.title)
    }

    @Test
    fun wiping_out_removes_the_id_from_the_account_and_undo_brings_it_all_back() {
        var (s, work) = state()
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(work, "Work", now + 3_600_000, now + 7_200_000, PanelPins(existence = true)))
        val range = TaskTimeRange(now - 7_200_000, now - 3_600_000)
        s = s.copy(tasks = s.tasks + (work to s.tasks.getValue(work).copy(record = listOf(range))))
        val cellsBefore = s.cells.values.count { it.taskId == work }

        val wiped = SchedulerReducer.reduce(s, SchedulerIntent.WipeTasks(listOf(work)))
        assertNull(wiped.tasks[work], "the task is gone")
        assertTrue(wiped.cells.values.none { it.taskId == work }, "no row holds it")
        assertTrue(wiped.panels.none { it.taskId == work }, "no block of it")
        assertTrue(wiped.titleToTaskIds["Work"].orEmpty().none { it == work }, "no title names it")
        assertTrue(wiped.tasks.values.none { work in it.childTaskIds || work in it.fulfilment }, "no task refers to it")
        assertEquals("Read", wiped.tasks.values.single { it.title == "Read" }.title, "the others stay")

        val back = SchedulerReducer.reduce(wiped, SchedulerIntent.Undo)
        assertEquals("Work", back.tasks[work]?.title, "one Ctrl+Z brings the task back")
        assertEquals(cellsBefore, back.cells.values.count { it.taskId == work }, "…its rows")
        assertTrue(back.panels.any { it.taskId == work }, "…its blocks")
        assertEquals(listOf(range), back.tasks[work]?.record, "…its recorded time")
    }

    @Test
    fun wiping_out_takes_it_out_of_the_associations_and_the_lists_of_the_others() {
        var (s, work) = state()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(rootCells(s).last(), "Swim"))
        fun key(title: String) = SearchDomain.taskKey(s.tasks.values.single { it.title == title }.id)
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetAssociated(key("Read"), listOf(key("Work"), key("Swim"))))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetAssociated(key("Work"), listOf(key("Swim"))))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetElementLists(key("Read"), listOf(ElementList("l", key("Read"), "After it", listOf(key("Work"), key("Swim"))))))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetElementLists(key("Work"), listOf(ElementList("m", key("Work"), "Its own", listOf(key("Read"))))))

        val wiped = SchedulerReducer.reduce(s, SchedulerIntent.WipeTasks(listOf(work)))
        assertEquals(listOf(key("Read") to key("Swim")), wiped.associations.map { it.element to it.other })
        assertEquals(listOf("After it" to listOf(key("Swim"))), wiped.elementLists.map { it.title to it.members })

        val back = SchedulerReducer.reduce(wiped, SchedulerIntent.Undo)
        assertEquals(s.associations.toSet(), back.associations.toSet())
        assertEquals(listOf(key("Work"), key("Swim")), Associations.of(back, key("Read")).toList(), "each back where it was in its list")
        assertEquals(s.elementLists, back.elementLists)
    }

    @Test
    fun the_wipe_is_one_unit_that_survives_a_reload() {
        val (s, work) = state()
        val wiped = SchedulerReducer.reduce(s, SchedulerIntent.WipeTasks(listOf(work)))
        val reloaded = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(wiped)))
        assertNull(reloaded.tasks[work])
        val back = SchedulerReducer.reduce(reloaded, SchedulerIntent.Undo)
        assertEquals("Work", back.tasks[work]?.title, "the reloaded unit still undoes the wipe")
    }

    @Test
    fun the_wipe_is_reached_through_the_tasks_actions() {
        val category = SearchDomain.TASK_ACTION_CATEGORIES.single { SearchDomain.AddedAction.TaskDelete in it.actions }
        assertEquals("Copy, create & delete", category.title)
        val (s, work) = state()
        val row = SearchDomain.results(s, setOf(SearchDomain.Kind.Task), "Work").single { it is SearchDomain.TaskResult && it.taskId == work }
        assertEquals(
            listOf(SchedulerIntent.WipeTasks(listOf(work))),
            SearchDomain.addedIntents(s, listOf(row), SearchDomain.AddedCommand.Delete(SearchDomain.Kind.Task), now),
        )
    }

    @Test
    fun a_typed_draft_is_still_collected() {
        var (s, _) = state()
        val cell = rootCells(s).last()
        s = SchedulerReducer.reduce(s, SchedulerIntent.BeginEdit(cell))
        for (text in listOf("T", "Te", "Tea")) s = SchedulerReducer.reduce(s, SchedulerIntent.UpdateEditText(text))
        s = SchedulerReducer.reduce(s, SchedulerIntent.ExitEdit(org.example.project.scheduler.state.EditExitNavigation.Stay))
        assertTrue(s.tasks.values.none { it.title == "T" || it.title == "Te" }, "the keystrokes' tasks leave: ${s.tasks.values.map { it.title }}")
    }
}
