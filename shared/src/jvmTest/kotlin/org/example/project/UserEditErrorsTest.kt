package org.example.project

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.EditRefusal
import org.example.project.scheduler.domain.TaskPathsDomain
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerSelection
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.EditRefusals
import org.example.project.ui.LocalEditRefusals

/**
 * `docs/general/window_row.md` § *user edit errors* (user 2026-12-20): *"When a user change gives an error, the direct parent
 * row P of the row A the user used to do this change goes red, shows an error message, a more detailed error message in its
 * hover bubble, and the user's change isn't really applied but still displayed like it is until A gets hidden again."*
 *
 * Each refusal of the tree goes through the one funnel ([EditRefusal.refused]): nothing written, the change shown as made,
 * the words said. The category rules', the rules' too slow and the rules' text are checked in `CategoryRulesTest` and
 * `UserRulesTest`. Then the UI's half ([EditRefusals]) and the tree drawing P red.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class UserEditErrorsTest {
    private fun r(state: SchedulerState, intent: SchedulerIntent) = SchedulerReducer.reduce(state, intent)

    private fun freeRootCell(state: SchedulerState): CellId = state.lists[state.rootListId]!!.cellIds.last()

    private fun freeChildCell(state: SchedulerState, taskId: TaskId): CellId =
        state.lists[state.tasks[taskId]!!.childListId!!]!!.cellIds.last()

    private fun task(state: SchedulerState, title: String): TaskId = state.tasks.values.first { it.title == title }.id

    private fun cellOf(state: SchedulerState, taskId: TaskId, under: String): CellId =
        TaskPathsDomain.occurrences(state, taskId).first { it.label.substringAfterLast(" / ") == under }.cellId

    /** Apple / Pie / Crust, and Banana / Pie at the top level: Pie in two places. */
    private fun tree(): SchedulerState {
        var s = SchedulerState.empty()
        s = r(s, SchedulerIntent.SetCellTitle(freeRootCell(s), "Apple"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, task(s, "Apple")), "Pie"))
        s = r(s, SchedulerIntent.SetCellTitle(freeChildCell(s, task(s, "Pie")), "Crust"))
        s = r(s, SchedulerIntent.SetCellTitle(freeRootCell(s), "Banana"))
        s = r(s, SchedulerIntent.AddTaskPath(task(s, "Pie"), task(s, "Banana")))
        return s.copy(expanded = s.cells.keys.toSet())
    }

    /** Nothing of [refused] written over [before]: the same account, only the refusal carried. */
    private fun assertNothingWritten(before: SchedulerState, refused: SchedulerState): EditRefusal {
        val refusal = assertNotNull(refused.editRefusal, "refused through the funnel")
        assertEquals(before, refused.copy(categoryRuleError = null, editRefusal = null), "a refused change was written")
        assertEquals(refusal.why, refused.categoryRuleError, "the app's notice, where no row claims it")
        assertEquals(EditRefusal.MEANWHILE, refusal.rowProblem().meanwhile)
        return refusal
    }

    private fun selecting(state: SchedulerState, cell: CellId) = state.copy(selection = SchedulerSelection(main = cell, selected = setOf(cell)))

    @Test
    fun a_move_into_a_list_already_holding_the_task_is_refused_and_shown() {
        val s = tree()
        val pie = task(s, "Pie")
        val apple = task(s, "Apple")
        val underBanana = cellOf(s, pie, "Banana")
        val before = selecting(s, underBanana)
        val refused = r(before, SchedulerIntent.MoveSelectedCells(targetCellId = freeChildCell(s, apple), insertBefore = true))
        val refusal = assertNothingWritten(before, refused)
        assertEquals("Not moved: already in this list", refusal.warning)
        assertTrue("\"Pie\"" in refusal.why, refusal.why)
        val shown = assertNotNull(refusal.shown)
        val appleList = shown.lists[shown.tasks[apple]!!.childListId]!!.cellIds
        assertEquals(2, appleList.count { shown.cells[it]?.taskId == pie }, "the move shown as made: Pie twice under Apple")
        assertNull(shown.editRefusal)
    }

    @Test
    fun a_move_of_a_tasks_last_cells_into_its_own_sub_tree_is_refused_and_shown() {
        val s = tree()
        val apple = task(s, "Apple")
        val appleCell = s.cells.values.single { it.taskId == apple }.id
        val crustCell = s.cells.values.first { it.taskId == task(s, "Crust") }.id
        val before = selecting(s, appleCell)
        val refused = r(before, SchedulerIntent.MoveSelectedCells(targetCellId = crustCell, insertBefore = false))
        val refusal = assertNothingWritten(before, refused)
        assertEquals("Not moved: it would leave the tree", refusal.warning)
        // Not shown: made, no walk from those cells up to the root would end (and the row would vanish, hiding A).
        assertNull(refusal.shown)
    }

    @Test
    fun a_task_assigned_twice_in_one_list_is_refused_and_shown() {
        val s = tree()
        val apple = task(s, "Apple")
        val pie = task(s, "Pie")
        val placeholder = freeChildCell(s, apple)
        val refusal = assertNothingWritten(s, r(s, SchedulerIntent.AssignTaskId(placeholder, pie)))
        assertEquals("Not changed: already in this list", refusal.warning)
        assertEquals(pie, refusal.shown!!.cells[placeholder]!!.taskId, "the assignment shown as made")

        // Change Task's pick, in Edit Mode on that cell: the same refusal.
        val editing = r(s, SchedulerIntent.BeginEdit(placeholder))
        assertNotNull(editing.editSession)
        val picked = r(editing, SchedulerIntent.PickTaskFromMenu(pie))
        assertEquals("Not changed: already in this list", assertNothingWritten(editing, picked).warning)
    }

    @Test
    fun a_path_where_the_task_already_stands_is_refused_and_shown() {
        val s = tree()
        val apple = task(s, "Apple")
        val pie = task(s, "Pie")
        val banana = task(s, "Banana")
        val one = assertNothingWritten(s, r(s, SchedulerIntent.AddTaskPath(pie, apple)))
        assertEquals("Not added: already in this list", one.warning)
        assertEquals(3, TaskPathsDomain.occurrences(one.shown!!, pie).size, "the path shown as added")
        // Several at once skip one already there (SearchTaskActionsTest): no refusal, the others added.
        val several = r(s, SchedulerIntent.AddTasksPath(listOf(banana, pie), apple))
        assertNull(several.editRefusal)
        assertEquals(2, TaskPathsDomain.occurrences(several, banana).size)
    }

    @Test
    fun a_tasks_last_place_taken_out_is_refused_and_shown() {
        val s = tree()
        val apple = task(s, "Apple")
        val last = s.cells.values.single { it.taskId == apple }.id
        val refusal = assertNothingWritten(s, r(s, SchedulerIntent.RemoveTaskPath(last)))
        assertEquals("Not removed: its last place", refusal.warning)
        assertNull(refusal.shown!!.cells[last]?.taskId, "the place shown taken out")
    }

    // ----- the UI's half -------------------------------------------------------------------------------------------

    private class Live(initial: SchedulerState) {
        var state by androidx.compose.runtime.mutableStateOf(initial)
        var dismissed = 0
        val refusals = EditRefusals(read = { state }, dismissNotice = { dismissed++; state = r(state, SchedulerIntent.DismissCategoryRuleError) })
        fun dispatch(intent: SchedulerIntent) { state = r(state, intent) }
        private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)
    }

    @Test
    fun a_refusal_claimed_by_its_row_turns_p_red_shows_the_change_until_a_is_hidden() {
        val s = tree()
        val apple = task(s, "Apple")
        val pie = task(s, "Pie")
        val placeholder = freeChildCell(s, apple)
        val appleCell = s.cells.values.single { it.taskId == apple }.id
        val live = Live(s)
        val surface = Any()
        live.refusals.from(placeholder.value, surface, parentOf = { appleCell.value }) { live.dispatch(SchedulerIntent.AssignTaskId(placeholder, pie)) }

        val problem = assertNotNull(live.refusals.problemOf(appleCell.value, surface), "P is red")
        assertEquals("Not changed: already in this list", problem.warning)
        assertTrue(problem.info.startsWith("Why: \"Pie\" is already in this list"), problem.info)
        assertNull(live.refusals.problemOf(placeholder.value, surface), "A itself is not the red row")
        assertEquals(1, live.dismissed, "a claimed refusal takes the app's notice down")
        assertNull(live.state.categoryRuleError)
        assertEquals(pie, live.refusals.displayed(surface, live.state).cells[placeholder]!!.taskId, "shown as made")
        assertSame(live.state, live.refusals.displayed(Any(), live.state), "another drawing draws the account")
        assertNull(live.state.cells[placeholder]!!.taskId, "and nothing written")

        live.refusals.hidden(placeholder.value, surface)
        assertNull(live.refusals.problemOf(appleCell.value, surface), "A hidden: P is no longer red")
        assertSame(live.state, live.refusals.displayed(surface, live.state), "A hidden: the change is no longer shown")
    }

    @Test
    fun the_next_change_or_the_surface_gone_drops_it_and_an_unclaimed_refusal_stays_the_notice() {
        val s = tree()
        val apple = task(s, "Apple")
        val pie = task(s, "Pie")
        val placeholder = freeChildCell(s, apple)
        val live = Live(s)
        val surface = Any()
        val refuse = { live.dispatch(SchedulerIntent.AssignTaskId(placeholder, pie)) }
        live.refusals.from("A", surface, parentOf = { "P" }, change = refuse)
        assertNotNull(live.refusals.problemOf("P", surface))
        live.refusals.from("B", surface, parentOf = { "P" }) { live.dispatch(SchedulerIntent.ToggleExpand(placeholder)) }
        assertNull(live.refusals.shown, "the next change is made on what the account holds")

        // A drawing whose gestures go through it too (the tree): one that writes nothing leaves it, over the live view.
        live.refusals.from("A", surface, parentOf = { "P" }, viewToo = true, change = refuse)
        live.refusals.from("B", surface, parentOf = { "P" }, viewToo = true) { live.dispatch(SchedulerIntent.ToggleExpand(cellOf(s, pie, "Banana"))) }
        assertNotNull(live.refusals.shown, "a row opened is no change")
        val drawn = live.refusals.displayed(surface, live.state)
        assertEquals(live.state.expanded, drawn.expanded, "the rest of the drawing stays live")
        assertEquals(pie, drawn.cells[placeholder]!!.taskId)
        live.refusals.from("B", surface, parentOf = { "P" }, viewToo = true) { live.dispatch(SchedulerIntent.SetCellTitle(freeRootCell(s), "Cherry")) }
        assertNull(live.refusals.shown, "a change is")
        // What it changed changed since: it can no longer be laid over the account.
        live.refusals.from("A", surface, parentOf = { "P" }, change = refuse)
        live.dispatch(SchedulerIntent.SetCellTitle(placeholder, "Else"))
        assertTrue(live.refusals.stale(surface, live.state))
        assertSame(live.state, live.refusals.displayed(surface, live.state))
        live.state = s

        live.refusals.from("A", surface, parentOf = { "P" }, change = refuse)
        live.refusals.surfaceGone(surface)
        assertNull(live.refusals.shown, "the drawing gone: every row of it is hidden")

        // No P to name: the app's notice says it.
        live.refusals.from("A", surface, parentOf = { null }, change = refuse)
        assertNull(live.refusals.shown)
        assertNotNull(live.state.categoryRuleError)
    }

    @Test
    fun the_tree_draws_p_red_and_the_refused_change_as_made() {
        // Apple holds Pie, carrying a category that must be half of Apple, and Cake, the other half: deleting Cake is refused.
        var s = tree()
        val apple = task(s, "Apple")
        val appleCell = s.cells.values.single { it.taskId == apple }.id
        val cake = freeChildCell(s, apple)
        s = r(s, SchedulerIntent.SetCellTitle(cake, "Cake"))
        s = r(s, SchedulerIntent.AddTaskCategory(task(s, "Pie"), "deep"))
        s = r(s, SchedulerIntent.SetCategoryRule(s.categories.single { it.title == "deep" }.id, appleCell, null, 0.5))
        assertNull(s.categoryRuleError)
        val live = Live(selecting(s, cake).copy(expanded = s.cells.keys.toSet()))
        val focus = androidx.compose.ui.focus.FocusRequester()
        val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(800, 900, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme {
                    CompositionLocalProvider(LocalEditRefusals provides live.refusals) {
                        org.example.project.scheduler.ui.TaskTreeView(
                            state = live.state,
                            focusRequester = focus,
                            priorities = emptyMap(),
                            onIntent = live::dispatch,
                            keyboardActive = true,
                            modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(800.dp),
                        )
                    }
                }
            }
        }
        var time = 0L
        fun settle() = repeat(6) { onEdt { time += 16_000_000L; scene.render(time) } }
        fun key(key: Key) {
            onEdt {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
            }
            settle()
        }
        fun red(): List<String> = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() }.filter { it.startsWith("red row: ") }
        }
        fun drawn(text: String): Boolean = onEdt {
            scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .any { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }
        }
        try {
            settle()
            onEdt { focus.requestFocus() }
            settle()
            assertTrue(drawn("Cake"))
            key(Key.Delete)
            val shown = assertNotNull(live.refusals.shown, "claimed by the tree")
            assertEquals(appleCell.value, shown.parentP, "P is Apple's row")
            assertEquals(listOf("red row: " + shown.refusal.warning), red())
            assertTrue(!drawn("Cake"), "drawn as made")
            assertEquals("Cake", live.state.tasks[live.state.cells[cake]!!.taskId]!!.title, "nothing written")
            assertNull(live.state.categoryRuleError, "no notice beside it")
            // The selection moves: nothing changed. Apple closed: A is hidden.
            key(Key.DirectionUp)
            assertNotNull(live.refusals.shown)
            live.dispatch(SchedulerIntent.ToggleExpand(appleCell))
            settle()
            assertNull(live.refusals.shown, "A hidden")
            assertEquals(emptyList(), red())
        } finally {
            onEdt { scene.close() }
        }
    }
}
