package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.AddedCommand
import org.example.project.scheduler.domain.TaskTreesAsTasks
import org.example.project.scheduler.domain.UserRules
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-09, walked (`docs/new-user-walks.md` § *A category for a branch, and a rule about it*): *"Create a category
 * A, give it to task T and every task descendant of T, and to task B. Add a scheduler rule that there must be 15h of tasks
 * A from now to a specific date and time."*
 *
 * A task's "Add a category" made no category (a new user typing "A" found no row), and nothing gave one to a whole branch:
 * every task under T was opened one by one. Its Categories now open on "Add a category" (which makes one) and "Add a
 * category to it and every task under it". The user's rules read a category's name as the "or" of its tasks.
 */
class CategoryBranchWalkTest {
    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    private fun taskOf(s: SchedulerState, cell: CellId): TaskId = s.cells[cell]!!.taskId!!

    /** A sub-task titled [title] under [cell]'s task, the way the tree's "add a sub-task" makes it; its cell. */
    private fun addSubTask(s0: SchedulerState, cell: CellId, title: String): Pair<SchedulerState, CellId> {
        var s = r(s0, SchedulerIntent.AddSubTask(cell))
        val made = s.editSession!!.cellId
        s = r(r(s, SchedulerIntent.UpdateEditText(title)), SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
        return s to made
    }

    /** A tree holding T › T1 › T11, T › T2, and B beside T. */
    private class Account(val state: SchedulerState, val t: TaskId, val under: Set<TaskId>, val b: TaskId)

    private fun account(): Account {
        var s = TaskTreesAsTasks.seeded(SchedulerState.empty(), "tree-2026-12-09")
        val treeCell = s.lists[s.rootListId]!!.cellIds.first { s.cells[it]?.taskId != null }
        val (withT, tCell) = addSubTask(s, treeCell, "T")
        val (withB, bCell) = addSubTask(withT, treeCell, "B")
        val (with1, t1) = addSubTask(withB, tCell, "T1")
        val (with11, t11) = addSubTask(with1, t1, "T11")
        val (with2, t2) = addSubTask(with11, tCell, "T2")
        s = with2
        return Account(s, taskOf(s, tCell), setOf(taskOf(s, t1), taskOf(s, t11), taskOf(s, t2)), taskOf(s, bCell))
    }

    private fun added(s: SchedulerState, id: TaskId) = SearchDomain.resolve(s, listOf("Task/" + id.value))

    private fun apply(s: SchedulerState, intents: List<SchedulerIntent>) = intents.fold(s, ::r)

    private fun categoryNamed(s: SchedulerState, title: String) = s.categories.single { it.title == title }.id

    @Test
    fun the_categories_of_a_task_open_on_giving_one_to_it_or_its_whole_branch() {
        val categories = SearchDomain.TASK_ACTION_CATEGORIES.single { it.title == "Categories" }.actions
        assertEquals(
            listOf(AddedAction.TaskAddCategory, AddedAction.TaskAddCategoryUnder),
            categories.take(2),
            "what a new user comes for is read first",
        )
        assertTrue(AddedAction.TaskRemoveCategoryUnder in categories)
    }

    @Test
    fun typing_a_new_name_in_add_a_category_makes_it_and_gives_it_to_the_branch_in_one_go() {
        val a = account()
        var s = a.state
        s = apply(s, SearchDomain.addedIntents(s, added(s, a.t), AddedCommand.NewTaskCategory("A", underToo = true), 0L))
        val cat = categoryNamed(s, "A")
        for (id in a.under + a.t) assertTrue(cat in s.tasks[id]!!.categoryIds, s.tasks[id]!!.title)
        assertTrue(cat !in s.tasks[a.b]!!.categoryIds, "B is not under T")

        // "And to task B": its own window, "Add a category", the name typed again finds the category — no second one.
        s = apply(s, SearchDomain.addedIntents(s, added(s, a.b), AddedCommand.NewTaskCategory("a"), 0L))
        assertEquals(1, s.categories.count { it.title.equals("A", ignoreCase = true) }, "the same category, not a second")
        assertTrue(cat in s.tasks[a.b]!!.categoryIds)
    }

    @Test
    fun the_task_alone_is_given_it_without_its_branch_and_the_branch_can_take_it_off() {
        val a = account()
        var s = a.state
        s = apply(s, SearchDomain.addedIntents(s, added(s, a.t), AddedCommand.NewTaskCategory("A"), 0L))
        val cat = categoryNamed(s, "A")
        assertTrue(cat in s.tasks[a.t]!!.categoryIds)
        assertTrue(a.under.none { cat in s.tasks[it]!!.categoryIds }, "\"Add a category\" is the task's alone")

        s = apply(s, SearchDomain.addedIntents(s, added(s, a.t), AddedCommand.Category(cat, carried = true, underToo = true), 0L))
        assertTrue((a.under + a.t).all { cat in s.tasks[it]!!.categoryIds })
        s = apply(s, SearchDomain.addedIntents(s, added(s, a.t), AddedCommand.Category(cat, carried = false, underToo = true), 0L))
        assertTrue((a.under + a.t).none { cat in s.tasks[it]!!.categoryIds })
    }

    @Test
    fun the_branch_is_one_undo_unit() {
        val a = account()
        var s = apply(a.state, SearchDomain.addedIntents(a.state, added(a.state, a.t), AddedCommand.NewTaskCategory("A"), 0L))
        val cat = categoryNamed(s, "A")
        val before = s
        s = apply(s, SearchDomain.addedIntents(s, added(s, a.t), AddedCommand.Category(cat, carried = true, underToo = true), 0L))
        s = r(s, SchedulerIntent.Undo)
        assertEquals((a.under + a.t).map { before.tasks[it]!!.categoryIds }, (a.under + a.t).map { s.tasks[it]!!.categoryIds })
    }

    @Test
    fun the_user_rules_read_a_category_as_its_tasks() {
        val a = account()
        val rule = "- \"B\" → \"A\" on [l, l + 1h]"
        assertNotNull(UserRules.check(a.state, rule), "no element A yet: refused")
        val s = apply(a.state, SearchDomain.addedIntents(a.state, added(a.state, a.t), AddedCommand.NewTaskCategory("A", underToo = true), 0L))
        assertNull(UserRules.check(s, rule), "A is the category's tasks")
        val tasks = UserRules.tasksOfElement(s, "A")
        assertEquals((a.under + a.t).toSet(), tasks.toSet())
        assertTrue(org.example.project.scheduler.domain.SchedulerDomain.isLeafTask(s, tasks.first()), "a leaf first: only a leaf is laid")
    }
}
