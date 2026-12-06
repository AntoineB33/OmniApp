package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.Cell
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * Tests for the v1.2.0 calendar/panel layer: §8 task panels (add / edit window / drag-move with
 * a dragged block sharing the width and retracting the periods that refuse it / extend-shorten with neighbour clamping / pin toggle), §5 calendar-focus-aware
 * Undo/Redo routing, §10 New Task overlap-avoidance with a pinned panel, and §12 device sleep.
 */
class SchedulerCalendarTest {

    private val MIN = 60_000L
    private val HOUR = 3_600_000L

    private fun userPanel(id: String, start: Long, end: Long, taskId: TaskId? = null, pinned: Boolean = false) =
        TaskPanel(id, taskId, id, start, end, pinned = pinned, auto = false)

    private fun autoPanel(id: String, taskId: TaskId, start: Long, end: Long) =
        TaskPanel(id, taskId, "x", start, end, pinned = false, auto = true)

    private fun range(start: Long, end: Long) = TaskTimeRange(start, end)

    /** Two equal-priority sibling tasks A and B under "main". */
    private fun stateWithTwoTasks(): Triple<SchedulerState, TaskId, TaskId> {
        var s = SchedulerState.empty()
        val root = s.rootListId
        val c0 = s.lists[root]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "A"))
        val c1 = s.lists[root]!!.cellIds[1]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c1, "B"))
        val a = s.tasks.keys.first { s.tasks[it]!!.title == "A" }
        val b = s.tasks.keys.first { s.tasks[it]!!.title == "B" }
        return Triple(s, a, b)
    }

    @Test
    fun emptying_a_cell_keeps_its_task_title_for_calendar_panels_and_records() {
        // Regression: a task with calendar history (a past panel and/or a recorded period) that loses its
        // last cell must survive *with its title* — clearing the cell used to blank the shared task title,
        // leaving its calendar blocks rendering as "(untitled)".
        val (s0, a, _) = stateWithTwoTasks()
        val now = 1_000_000_000_000L
        val s =
            s0.copy(
                panels = listOf(autoPanel("auto/0", a, now - 30 * MIN, now - MIN)),
                tasks = s0.tasks + (a to s0.tasks[a]!!.copy(record = listOf(range(now - 90 * MIN, now - 60 * MIN)))),
                nextPanelCounter = 1,
            )
        val aCell = s.tasks[a]!!.occurrences.first()

        // "Remove the cell" by emptying it (PRD §4 Backspace/Delete path).
        val emptied = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(aCell, ""))

        // The taskId is kept (its panel/record still reference it) and keeps its title — not "(untitled)".
        assertEquals("A", emptied.tasks[a]?.title)
        assertTrue(emptied.panels.any { it.taskId == a })
        assertTrue(emptied.tasks[a]!!.record.isNotEmpty())
        // The cell no longer binds the task (the tree shows it blank) and the task has no cells left.
        assertFalse(SchedulerDomain.taskHasCells(emptied, a))
    }

    @Test
    fun emptying_a_cell_with_no_calendar_history_blanks_the_title_as_before() {
        // The tombstone rule is scoped to calendar history: an ordinary task with no panels/records keeps
        // the prior behaviour — emptying its cell blanks the (shared) title rather than preserving it.
        val (s0, a, b) = stateWithTwoTasks()
        val aCell = s0.tasks[a]!!.occurrences.first()
        val emptied = SchedulerReducer.reduce(s0, SchedulerIntent.SetCellTitle(aCell, ""))
        assertEquals("", emptied.tasks[a]?.title) // blanked — no history to preserve it for
        assertEquals("B", emptied.tasks[b]?.title) // the sibling is untouched
    }

    @Test
    fun emptying_a_parent_cell_takes_its_subtree_out_of_the_tree() {
        // User rule 2026-12-01: Delete takes the ROW away; the task stays in the account until its own actions' Delete wipes it.
        // What stood under the row goes out of the tree with it, kept: no tree reaches it any more.
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "A"))
        val aId = s.tasks.keys.first { s.tasks[it]!!.title == "A" }
        val childCell = s.lists[s.tasks[aId]!!.childListId!!]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(childCell, "A1"))
        val a1Id = s.tasks.keys.first { s.tasks[it]!!.title == "A1" }

        // "Remove every cell": empty the parent A's cell (Backspace path).
        val emptied = SchedulerReducer.reduce(
            s.copy(selection = org.example.project.scheduler.state.SchedulerSelection(main = c0, selected = setOf(c0))),
            SchedulerIntent.EmptySelectedCells,
        )

        assertEquals("A", emptied.tasks[aId]?.title, "the parent task stays")
        assertEquals("A1", emptied.tasks[a1Id]?.title, "so does what is under it")
        val paths = org.example.project.scheduler.domain.SearchDomain.allPathsInAnyTree(emptied)
        assertFalse(org.example.project.scheduler.domain.SearchDomain.isInTaskTree(aId, paths), "A is in no tree")
        assertFalse(org.example.project.scheduler.domain.SearchDomain.isInTaskTree(a1Id, paths), "nor is A1")
        assertTrue(emptied.cells.values.none { it.taskId == aId }, "A's row is gone")
    }

    @Test
    fun a_transient_blank_parent_mid_edit_does_not_drop_its_children() {
        // Guard: the detached-subtree sweep runs only at committed edit boundaries, never per-keystroke.
        // Clearing a parent's field to empty mid-edit (which the live tree shows between keystrokes) must
        // NOT delete its children — they're restored as the user keeps typing.
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "A"))
        val aId = s.tasks.keys.first { s.tasks[it]!!.title == "A" }
        val childCell = s.lists[s.tasks[aId]!!.childListId!!]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(childCell, "A1"))
        val a1Id = s.tasks.keys.first { s.tasks[it]!!.title == "A1" }

        // Enter edit on the parent and clear it to empty (a live per-keystroke update, not committed).
        s = SchedulerReducer.reduce(s, SchedulerIntent.BeginEdit(c0))
        val midEdit = SchedulerReducer.reduce(s, SchedulerIntent.UpdateEditText(""))

        assertEquals("A1", midEdit.tasks[a1Id]?.title) // child survives the transient blank parent
    }

    @Test
    fun calendar_menus_do_not_offer_a_cell_less_tombstone_task() {
        // Repro: a task removed from the tree but kept alive only by calendar history (a record, as
        // auto-scheduling leaves behind, or a panel) is a tombstone — it has no cell and can't be
        // scheduled. It must NOT be offered back in the calendar add-panel title / id menus.
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "A"))
        val aId = s.tasks.keys.first { s.tasks[it]!!.title == "A" }
        // A keeps a recorded period (its only surviving reference once the cell goes).
        s = s.copy(tasks = s.tasks + (aId to s.tasks[aId]!!.copy(record = listOf(range(0, 1000)))))

        val emptied = SchedulerReducer.reduce(
            s.copy(selection = org.example.project.scheduler.state.SchedulerSelection(main = c0, selected = setOf(c0))),
            SchedulerIntent.EmptySelectedCells,
        )

        // The tombstone survives (so its record block stays labelled) but is cell-less...
        assertEquals("A", emptied.tasks[aId]?.title)
        assertFalse(SchedulerDomain.taskHasCells(emptied, aId))
        // ...and is absent from every calendar add-panel menu.
        assertTrue(SchedulerDomain.calendarTaskMenuEntries(emptied, "A").none { it.taskId == aId })
        assertTrue(SchedulerDomain.placeableTaskTitleSuggestions(emptied, "A").isEmpty())
        assertNull(SchedulerDomain.placeableTaskIdForTitle(emptied, "A"))
    }

    // ----- §8 manual add (default task) -------------------------------------------------------

    @Test
    fun manual_add_picks_highest_priority_task_breaking_ties_alphabetically() {
        val (s, a, _) = stateWithTwoTasks()
        assertEquals(a, SchedulerDomain.manualAddTaskId(s)) // A and B tie → "A" wins
    }

    @Test
    fun manual_add_returns_null_when_there_is_no_real_task() {
        assertNull(SchedulerDomain.manualAddTaskId(SchedulerState.empty()))
    }

    @Test
    fun add_task_panel_adds_a_user_authored_panel_with_the_given_bounds_and_pin() {
        val (s, a, _) = stateWithTwoTasks()
        val start = 5_000_000L
        val withPanel =
            SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", start, start + 45 * MIN, pins = PanelPins(existence = true)))
        assertEquals(1, withPanel.panels.size)
        val panel = withPanel.panels[0]
        assertEquals(a, panel.taskId)
        assertEquals(start, panel.startEpochMillis)
        assertEquals(start + 45 * MIN, panel.endEpochMillis)
        assertTrue(panel.pinned)
        assertFalse(panel.auto)
    }

    // ----- §8 edit window ---------------------------------------------------------------------

    @Test
    fun update_panel_can_make_it_a_calendar_only_new_task() {
        val (s, a, _) = stateWithTwoTasks()
        val withPanel =
            SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", 1_000_000L, 1_000_000L + 45 * MIN, PanelPins(existence = false)))
        val id = withPanel.panels[0].id
        val updated =
            SchedulerReducer.reduce(
                withPanel,
                SchedulerIntent.UpdateTaskPanel(id, null, "Brand new", 2_000_000L, 2_000_000L + 30 * MIN, PanelPins(existence = false)),
            )
        val panel = updated.panels[0]
        assertNull(panel.taskId)
        assertEquals("Brand new", panel.title)
        assertEquals(s.tasks.keys, updated.tasks.keys) // §8: no tree task created
    }

    @Test
    fun editing_an_auto_panel_makes_it_user_authored_and_pinned_with_a_fresh_id() {
        val (s0, a, _) = stateWithTwoTasks()
        val now = 1_000_000_000_000L
        val s = s0.copy(panels = listOf(autoPanel("auto/0", a, now, now + 45 * MIN)))
        val updated =
            SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel("auto/0", a, "A", now, now + 45 * MIN, pins = PanelPins(existence = true)))
        val panel = updated.panels[0]
        assertTrue(panel.pinned)
        assertFalse(panel.auto)
        assertNotEquals("auto/0", panel.id) // re-id'd out of the ephemeral auto namespace
    }

    // ----- §8 occupied ranges (mergeOccupied) --------------------------------------------------

    @Test
    fun merge_occupied_fuses_touching_and_overlapping_blocks() {
        val merged =
            SchedulerDomain.mergeOccupied(listOf(range(0, 10), range(10, 20), range(30, 40), range(35, 50)))
        assertEquals(listOf(range(0, 20), range(30, 50)), merged)
    }

    // ----- §8 same-task auto-merge ------------------------------------------------------------

    @Test
    fun merge_same_task_panels_fuses_touching_same_task_blocks() {
        val a = TaskId("t/a")
        val merged = SchedulerDomain.mergeSameTaskPanels(
            listOf(
                TaskPanel("p0", a, "A", 0, 10 * MIN, pinned = false, auto = false),
                TaskPanel("p1", a, "A", 10 * MIN, 25 * MIN, pinned = false, auto = false),
            ),
        )
        assertEquals(1, merged.size)
        assertEquals("p0", merged[0].id) // earlier panel survives
        assertEquals(0, merged[0].startEpochMillis)
        assertEquals(25 * MIN, merged[0].endEpochMillis)
    }

    @Test
    fun merge_same_task_panels_does_not_fuse_when_pin_state_differs() {
        val a = TaskId("t/a")
        val panels = listOf(
            TaskPanel("p0", a, "A", 0, 10 * MIN, pinned = true, auto = false),
            TaskPanel("p1", a, "A", 10 * MIN, 25 * MIN, pinned = false, auto = false),
        )
        assertEquals(panels, SchedulerDomain.mergeSameTaskPanels(panels)) // one pinned, one not → kept apart
    }

    @Test
    fun merge_same_task_panels_leaves_different_tasks_and_calendar_only_panels_alone() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val panels = listOf(
            TaskPanel("p0", a, "A", 0, 10 * MIN, pinned = false, auto = false),
            TaskPanel("p1", b, "B", 10 * MIN, 20 * MIN, pinned = false, auto = false),
            TaskPanel("p2", null, "new", 20 * MIN, 30 * MIN, pinned = false, auto = false),
            TaskPanel("p3", null, "new", 30 * MIN, 40 * MIN, pinned = false, auto = false),
        )
        assertEquals(panels, SchedulerDomain.mergeSameTaskPanels(panels)) // distinct tasks / null taskId never merge
    }

    @Test
    fun merge_same_task_panels_does_not_fuse_across_a_gap() {
        val a = TaskId("t/a")
        val panels = listOf(
            TaskPanel("p0", a, "A", 0, 10 * MIN, pinned = false, auto = false),
            TaskPanel("p1", a, "A", 20 * MIN, 30 * MIN, pinned = false, auto = false), // not touching p0
        )
        assertEquals(panels, SchedulerDomain.mergeSameTaskPanels(panels))
    }

    @Test
    fun merged_panel_stays_auto_only_when_both_were_auto() {
        val a = TaskId("t/a")
        val twoAuto = SchedulerDomain.mergeSameTaskPanels(
            listOf(autoPanel("auto/0", a, 0, 10 * MIN), autoPanel("auto/1", a, 10 * MIN, 20 * MIN)),
        )
        assertTrue(twoAuto.single().auto)
        val autoPlusUser = SchedulerDomain.mergeSameTaskPanels(
            listOf(
                autoPanel("auto/0", a, 0, 10 * MIN),
                TaskPanel("p1", a, "A", 10 * MIN, 20 * MIN, pinned = false, auto = false),
            ),
        )
        assertFalse(autoPlusUser.single().auto) // a user-authored half makes the result user-authored
    }

    @Test
    fun adding_a_panel_touching_a_same_task_panel_keeps_two_blocks_shown_as_one() {
        // "If the user adds an element, then removes
        // it, the state of the line is the same as before the addition" — fused into its neighbour, the added block
        // could not be removed without it. Each block stands on its own level, and the display groups the two.
        val (s0, a, _) = stateWithTwoTasks()
        val s = s0.copy(
            panels = listOf(TaskPanel("panel/0", a, "A", 0, 30 * MIN, pinned = true, auto = false)),
            nextPanelCounter = 1,
        )
        val added = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", 30 * MIN, 60 * MIN, pins = PanelPins(existence = true)))
        assertEquals(listOf(0L to 30 * MIN, 30 * MIN to 60 * MIN), added.panels.map { it.startEpochMillis to it.endEpochMillis }.sortedBy { it.first })
        assertEquals(1, SchedulerDomain.groupSameTaskPanelsForDisplay(added.panels).size)
        val newest = added.panels.single { it.id != "panel/0" }
        val removed = SchedulerReducer.reduce(added, SchedulerIntent.RemoveTaskPanel(newest.id))
        // `calendar_requirements.md`: the removal places "x -> no A" over the removed block; the neighbour is untouched.
        assertEquals(s.panels, removed.panels.filterNot { it.restrictiveKind == PeriodKinds.noTaskKind(a) })
        assertEquals(listOf(30 * MIN to 60 * MIN), removed.panels.filter { it.restrictiveKind == PeriodKinds.noTaskKind(a) }.map { it.startEpochMillis to it.endEpochMillis })
    }

    // ----- §8 same-task display grouping (auto sessions shown as one block) --------------------

    @Test
    fun display_grouping_fuses_consecutive_same_task_sessions_keeping_their_ids() {
        val a = TaskId("t/a")
        // Three back-to-back auto sessions of the same task — the display-grouping input shape.
        val groups = SchedulerDomain.groupSameTaskPanelsForDisplay(
            listOf(
                autoPanel("auto/0", a, 0, 45 * MIN),
                autoPanel("auto/1", a, 45 * MIN, 90 * MIN),
                autoPanel("auto/2", a, 90 * MIN, 135 * MIN),
            ),
        )
        assertEquals(1, groups.size) // shown as a single block
        assertEquals(listOf("auto/0", "auto/1", "auto/2"), groups[0].map { it.id }) // all backing ids kept
    }

    @Test
    fun display_grouping_splits_on_task_change_pin_change_and_gaps() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val groups = SchedulerDomain.groupSameTaskPanelsForDisplay(
            listOf(
                autoPanel("auto/0", a, 0, 45 * MIN),
                autoPanel("auto/1", b, 45 * MIN, 90 * MIN), // different task → new block
                TaskPanel("p2", a, "A", 90 * MIN, 135 * MIN, pinned = true, auto = false),
                TaskPanel("p3", a, "A", 135 * MIN, 180 * MIN, pinned = false, auto = false), // pin differs → new block
                autoPanel("auto/4", a, 240 * MIN, 300 * MIN), // gap before it → new block
            ),
        )
        assertEquals(listOf(listOf("auto/0"), listOf("auto/1"), listOf("p2"), listOf("p3"), listOf("auto/4")),
            groups.map { g -> g.map { it.id } })
    }

    @Test
    fun display_grouping_never_groups_calendar_only_panels() {
        val groups = SchedulerDomain.groupSameTaskPanelsForDisplay(
            listOf(
                TaskPanel("p0", null, "new", 0, 45 * MIN, pinned = false, auto = false),
                TaskPanel("p1", null, "new", 45 * MIN, 90 * MIN, pinned = false, auto = false),
            ),
        )
        assertEquals(2, groups.size) // null taskId is not "the same task"
    }

    @Test
    fun display_grouping_bridges_a_same_task_gap_left_by_a_hidden_screen_break() {
        // PRD §15 (screen breaks hidden): two same-task panels split around a screen break fuse into one block
        // when bridgeGaps is set — purely cosmetic, the panels stay separate in state.
        val a = TaskId("t/a")
        val panels = listOf(
            autoPanel("auto/0", a, 0, 20 * MIN),
            autoPanel("auto/1", a, 25 * MIN, 50 * MIN), // a 5-min gap = the hidden screen break
        )
        // Screen breaks shown (no bridging): the gap splits them into two blocks.
        assertEquals(2, SchedulerDomain.groupSameTaskPanelsForDisplay(panels).size)
        // Screen breaks hidden: gaps are bridged so they fuse into one block keeping both ids.
        val bridged = SchedulerDomain.groupSameTaskPanelsForDisplay(panels, bridgeGaps = true)
        assertEquals(1, bridged.size)
        assertEquals(listOf("auto/0", "auto/1"), bridged[0].map { it.id })
    }

    @Test
    fun display_grouping_bridges_gaps_only_between_same_task_same_pin_panels() {
        // bridgeGaps fuses across gaps, but a different task / differing pin in between still breaks the run
        // (it is its own block in the input), so the bridge can't over-merge across an intervening block.
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val groups = SchedulerDomain.groupSameTaskPanelsForDisplay(
            listOf(
                autoPanel("auto/0", a, 0, 20 * MIN),
                autoPanel("auto/1", b, 30 * MIN, 50 * MIN), // different task between → breaks the run
                autoPanel("auto/2", a, 60 * MIN, 80 * MIN),
            ),
            bridgeGaps = true,
        )
        assertEquals(listOf(listOf("auto/0"), listOf("auto/1"), listOf("auto/2")), groups.map { g -> g.map { it.id } })
    }

    @Test
    fun display_grouping_does_not_bridge_a_gap_between_two_pinned_manual_panels() {
        // Regression: two existence-pinned manual panels of the same task placed days apart used to fuse
        // into one block spanning the whole gap (the bridge only checks for a sleep window in the gap, and
        // past sleep windows aren't supplied). The bridge is for the auto-fill's screen-break splits only, so
        // user-placed pinned panels must stay separate blocks.
        val a = TaskId("t/a")
        val panels = listOf(
            userPanel("panel/0", 0, 45 * MIN, taskId = a, pinned = true),
            userPanel("panel/3", 3 * 24 * HOUR, 3 * 24 * HOUR + 8 * HOUR, taskId = a, pinned = true),
        )
        val groups = SchedulerDomain.groupSameTaskPanelsForDisplay(panels, bridgeGaps = true)
        assertEquals(2, groups.size)
    }

    @Test
    fun remove_task_panels_deletes_every_backing_panel_in_one_delta() {
        val a = TaskId("t/a")
        val s = SchedulerState.empty().copy(
            panels = listOf(autoPanel("auto/0", a, 0, 45 * MIN), autoPanel("auto/1", a, 45 * MIN, 90 * MIN)),
        )
        val removed = SchedulerReducer.reduce(s, SchedulerIntent.RemoveTaskPanels(listOf("auto/0", "auto/1")))
        assertTrue(removed.panels.none { it.taskId != null })
        // `calendar_requirements.md`: each removed block leaves "x -> no A" over its span.
        assertEquals(
            listOf(0L to 45 * MIN, 45 * MIN to 90 * MIN),
            removed.panels.filter { it.restrictiveKind == PeriodKinds.noTaskKind(a) }.map { it.startEpochMillis to it.endEpochMillis }.sortedBy { it.first },
        )
    }

    @Test
    fun replace_task_panels_swaps_a_merged_run_for_one_user_panel() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val s = SchedulerState.empty().copy(
            panels = listOf(
                autoPanel("auto/0", a, 0, 45 * MIN),
                autoPanel("auto/1", a, 45 * MIN, 90 * MIN),
                autoPanel("auto/2", b, 90 * MIN, 135 * MIN), // a different-task block left untouched
            ),
        )
        val replaced = SchedulerReducer.reduce(
            s,
            SchedulerIntent.ReplaceTaskPanels(listOf("auto/0", "auto/1"), a, "A", 0, 90 * MIN, pins = PanelPins(existence = true)),
        )
        // The two A sessions are gone, replaced by one pinned user panel; the B block stays.
        assertTrue(replaced.panels.none { it.id == "auto/0" || it.id == "auto/1" })
        val newPanel = replaced.panels.first { it.taskId == a }
        assertEquals(0, newPanel.startEpochMillis)
        assertEquals(90 * MIN, newPanel.endEpochMillis)
        assertTrue(newPanel.pinned)
        assertFalse(newPanel.auto)
        assertTrue(replaced.panels.any { it.id == "auto/2" }) // untouched
    }

    // ----- §8 Overlap Mode (allowOverlap weight seeding) --------------------------------------

    @Test
    fun update_with_allow_overlap_keeps_raw_bounds_and_seeds_one_over_n_weight() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val s = SchedulerState.empty().copy(
            panels = listOf(
                userPanel("B", 0, HOUR, b, pinned = true),
                userPanel("A", 2 * HOUR, 3 * HOUR, a, pinned = true),
            ),
            nextPanelCounter = 2,
        )
        // Drop A onto B with overlap armed: bounds stay raw (overlapping), width seeded to 1/2.
        val updated = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("A", a, "A", 0, HOUR, pins = PanelPins(existence = true), allowOverlap = true),
        )
        val pa = updated.panels.first { it.id == "A" }
        assertEquals(0, pa.startEpochMillis)
        assertEquals(HOUR, pa.endEpochMillis)
        assertEquals(1.0, pa.layoutWeight, 1e-9) // one other of weight 1 ⇒ w = S/k = 1 ⇒ fraction 1/2
    }

    @Test
    fun overlap_commit_keeps_overlapping_bounds() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val s = SchedulerState.empty().copy(
            panels = listOf(
                userPanel("pA", 0, 2 * HOUR, a, pinned = true),
                userPanel("pB", 3 * HOUR, 5 * HOUR, b, pinned = true),
            ),
            nextPanelCounter = 2,
        )
        val moved = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("pB", b, "B", 1 * HOUR, 3 * HOUR, pins = PanelPins(existence = true), allowOverlap = true),
        )
        val pA = moved.panels.first { it.id == "pA" }
        val pB = moved.panels.first { it.id == "pB" }
        assertTrue(
            pB.startEpochMillis < pA.endEpochMillis && pA.startEpochMillis < pB.endEpochMillis,
            "overlap-armed commit should keep overlapping bounds: A=$pA B=$pB",
        )
    }

    @Test
    fun update_without_allow_overlap_preserves_existing_weight() {
        val a = TaskId("t/a")
        val s = SchedulerState.empty().copy(
            panels = listOf(TaskPanel("A", a, "A", 0, HOUR, pinned = true, auto = false, layoutWeight = 5.0)),
            nextPanelCounter = 1,
        )
        val updated = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("A", a, "A2", 0, 2 * HOUR, pins = PanelPins(existence = true)),
        )
        assertEquals(5.0, updated.panels.first { it.id == "A" }.layoutWeight, 1e-9)
    }

    @Test
    fun allow_overlap_seed_honours_other_panels_weight_ratios() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val c = TaskId("t/c")
        val s = SchedulerState.empty().copy(
            panels = listOf(
                TaskPanel("B", b, "B", 0, HOUR, pinned = true, auto = false, layoutWeight = 2.0),
                TaskPanel("C", c, "C", 0, HOUR, pinned = true, auto = false, layoutWeight = 4.0),
                userPanel("A", 5 * HOUR, 6 * HOUR, a, pinned = true),
            ),
            nextPanelCounter = 3,
        )
        val updated = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("A", a, "A", 0, HOUR, pins = PanelPins(existence = true), allowOverlap = true),
        )
        // Overlaps B(2) + C(4): S = 6, k = 2 ⇒ w = 3.0 (fraction 3/9 = 1/3 = 1/n).
        assertEquals(3.0, updated.panels.first { it.id == "A" }.layoutWeight, 1e-9)
    }

    @Test
    fun set_panel_weights_updates_and_is_undoable() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val s = SchedulerState.empty().copy(
            panels = listOf(
                userPanel("A", 0, HOUR, a, pinned = true),
                userPanel("B", 0, HOUR, b, pinned = true),
            ),
            nextPanelCounter = 2,
        ).copy(focusedWindow = HistoryWindow.Calendar)
        val adjusted = SchedulerReducer.reduce(
            s,
            SchedulerIntent.SetPanelWeights(mapOf("A" to 3.0, "B" to 1.0)),
        )
        assertEquals(3.0, adjusted.panels.first { it.id == "A" }.layoutWeight, 1e-9)
        assertEquals(1.0, adjusted.panels.first { it.id == "B" }.layoutWeight, 1e-9)
        // Recorded in the calendar history (PRD §8) → Ctrl+Z restores the prior widths.
        val undone = SchedulerReducer.reduce(adjusted, SchedulerIntent.Undo)
        assertEquals(1.0, undone.panels.first { it.id == "A" }.layoutWeight, 1e-9)
        assertEquals(1.0, undone.panels.first { it.id == "B" }.layoutWeight, 1e-9)
    }

    @Test
    fun codec_round_trips_panel_layout_weight() {
        val a = TaskId("t/a")
        val s = SchedulerState.empty().copy(
            panels = listOf(TaskPanel("A", a, "A", 0, HOUR, pinned = true, auto = false, layoutWeight = 2.5)),
            nextPanelCounter = 1,
        )
        val decoded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))
        assertEquals(2.5, decoded!!.panels.first { it.id == "A" }.layoutWeight, 1e-9)
    }

    @Test
    fun codec_round_trips_the_show_screen_breaks_preference() {
        // PRD §15: the calendar's screen-break display switch persists across sessions; default is off.
        assertEquals(false, SchedulerState.empty().showScreenBreaks)
        val shown = SchedulerState.empty().copy(showScreenBreaks = true)
        assertEquals(true, SchedulerStateCodec.decode(SchedulerStateCodec.encode(shown))!!.showScreenBreaks)
    }

    @Test
    fun the_calendar_day_mode_survives_a_relaunch_and_never_reaches_the_wire() {
        // PRD §8: default Week; the anomaly was a Day choice lost at every launch (it was Compose-only state).
        assertEquals(false, SchedulerState.empty().calendarDayMode)
        val day = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.SetCalendarDayMode(true))
        assertTrue(day.calendarDayMode)
        assertTrue(SchedulerStateCodec.decode(SchedulerStateCodec.encode(day))!!.calendarDayMode)
        // A payload written before the field existed decodes to Week.
        val before = SchedulerStateCodec.encode(SchedulerState.empty()).replace(Regex(""","calendarDayMode":(true|false)"""), "")
        assertEquals(false, SchedulerStateCodec.decode(before)!!.calendarDayMode)
        // Local view state: switching it is not an authoritative change, so it triggers no push.
        assertEquals(
            SchedulerStateCodec.syncFingerprint(SchedulerState.empty()),
            SchedulerStateCodec.syncFingerprint(day),
        )
        // And a pull keeps this device's choice.
        assertTrue(SchedulerState.empty().withLocalViewStateFrom(day).calendarDayMode)
    }

    @Test
    fun codec_round_trips_the_show_reminders_preference() {
        // PRD §14: the calendar's reminder display switch persists across sessions; default is on.
        assertTrue(SchedulerState.empty().showReminders)
        val hidden = SchedulerState.empty().copy(showReminders = false)
        assertEquals(false, SchedulerStateCodec.decode(SchedulerStateCodec.encode(hidden))!!.showReminders)
    }

    // ----- §8 manual drag: the block keeps its length, shares the width, retracts what refuses it

    @Test
    fun a_block_the_drag_does_not_touch_is_left_as_it_is() {
        val rest = range(0, HOUR)
        assertEquals(listOf(rest), SchedulerDomain.retractAround(rest, range(HOUR, 2 * HOUR)))
    }

    @Test
    fun a_block_covered_at_an_edge_is_trimmed_and_grows_back_as_the_drag_recedes() {
        val rest = range(0, 2 * HOUR)
        assertEquals(listOf(range(0, HOUR)), SchedulerDomain.retractAround(rest, range(HOUR, 3 * HOUR)))
        assertEquals(listOf(range(HOUR, 2 * HOUR)), SchedulerDomain.retractAround(rest, range(-HOUR, HOUR)))
        // The preview always asks from the bounds at rest, so dragging back away restores the whole block.
        assertEquals(listOf(rest), SchedulerDomain.retractAround(rest, range(2 * HOUR, 4 * HOUR)))
    }

    @Test
    fun a_block_covered_in_the_middle_is_split_and_one_wholly_covered_is_gone() {
        val rest = range(0, 3 * HOUR)
        assertEquals(
            listOf(range(0, HOUR), range(2 * HOUR, 3 * HOUR)),
            SchedulerDomain.retractAround(rest, range(HOUR, 2 * HOUR)),
        )
        assertEquals(emptyList(), SchedulerDomain.retractAround(rest, range(-HOUR, 4 * HOUR)))
        // What would be left is under the minimum length: a sliver, dropped.
        assertEquals(emptyList(), SchedulerDomain.retractAround(rest, range(MIN / 2, 3 * HOUR)))
    }

    @Test
    fun a_block_dragged_onto_another_task_panel_keeps_its_length_and_shares_the_width() {
        val a = TaskId("t/a")
        val b = TaskId("t/b")
        val s = SchedulerState.empty().copy(
            panels = listOf(
                TaskPanel("pA", a, "A", 0, 2 * HOUR, pinned = true, auto = false, layoutWeight = 2.0),
                userPanel("pB", 3 * HOUR, 5 * HOUR, b, pinned = true),
            ),
            nextPanelCounter = 2,
        )
        // A move commits raw bounds (the calendar's `blockGestureOverlaps`): nothing under it is cut.
        val dropped = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("pB", b, "B", HOUR, 3 * HOUR, PanelPins(existence = true), allowOverlap = true),
        )
        val pA = dropped.panels.first { it.id == "pA" }
        val pB = dropped.panels.first { it.id == "pB" }
        assertEquals(range(0, 2 * HOUR), range(pA.startEpochMillis, pA.endEpochMillis))
        assertEquals(range(HOUR, 3 * HOUR), range(pB.startEpochMillis, pB.endEpochMillis))
        // Seeded to half the width beside A: the weight the drag preview shows it with.
        assertEquals(2.0, pB.layoutWeight, 1e-9)
        assertEquals(2.0, SchedulerDomain.seedOverlapWeight(listOf(2.0)), 1e-9)
        assertEquals(1.0, SchedulerDomain.seedOverlapWeight(emptyList()), 1e-9)
    }

    @Test
    fun a_period_is_not_one_of_the_panels_a_dropped_block_shares_the_width_with() {
        val (s0, a, b) = stateWithTwoTasks()
        val withPeriod =
            SchedulerReducer.reduce(s0, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, 0, 2 * HOUR))
        val s = withPeriod.copy(
            panels = withPeriod.panels +
                // Both placed after the period, so above it .
                TaskPanel("pA", a, "A", 0, 2 * HOUR, pinned = true, auto = false, layoutWeight = 4.0, tmLevel = 2) +
                userPanel("pB", 5 * HOUR, 6 * HOUR, b, pinned = true).copy(tmLevel = 3),
        )
        val dropped = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("pB", b, "B", HOUR, 2 * HOUR, PanelPins(existence = true), allowOverlap = true),
        )
        // Only A counts: averaged with the period's own weight of 1 it would have been 2.5.
        val pB = dropped.panels.first { it.id == "pB" }
        assertEquals(4.0, pB.layoutWeight, 1e-9)
    }

    @Test
    fun a_block_dragged_onto_a_period_that_refuses_it_retracts_it_and_only_the_release_saves_that() {
        val (s0, a, _) = stateWithTwoTasks()
        // Ahead of the line: a hidden piece wholly behind the kept past is purged, and this one must come back.
        val t = (kotlin.time.Clock.System.now().toEpochMilliseconds() / HOUR + 24) * HOUR
        val withPeriod =
            SchedulerReducer.reduce(s0, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, t + HOUR, t + 4 * HOUR))
        // The block placed after the period: it stands above it .
        val s = withPeriod.copy(panels = withPeriod.panels + userPanel("pA", t + 6 * HOUR, t + 8 * HOUR, a, pinned = true).copy(tmLevel = 2))
        fun period(state: SchedulerState) = state.panels.first { it.isRestrictivePeriod }
        // The question the preview and the commit both ask: an on-screen task has no resilience to it.
        assertTrue(SchedulerDomain.periodRefuses(s.tasks, a, PeriodKinds.NO_SCREEN))
        assertTrue(SchedulerDomain.periodRefuses(s.tasks, null, PeriodKinds.NO_SCREEN))
        // What the preview draws while the block is held over the period's last hour...
        assertEquals(
            listOf(range(t + HOUR, t + 3 * HOUR)),
            SchedulerDomain.retractAround(range(t + HOUR, t + 4 * HOUR), range(t + 3 * HOUR, t + 5 * HOUR)),
        )
        // ...is what the release saves...
        val dropped = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel("pA", a, "A", t + 3 * HOUR, t + 5 * HOUR, PanelPins(existence = true), allowOverlap = true),
        )
        assertEquals(t + 3 * HOUR, period(dropped).endEpochMillis)
        // ...and dragging the block back away gives the period its hour back: moved and moved back, the line is what
        // it was (until 2026-10-17 the hour stayed lost).
        val back = SchedulerReducer.reduce(
            dropped,
            SchedulerIntent.UpdateTaskPanel("pA", a, "A", t + 6 * HOUR, t + 8 * HOUR, PanelPins(existence = true), allowOverlap = true),
        )
        assertEquals(t + 4 * HOUR, period(back).endEpochMillis)
        assertTrue(back.hiddenPanels.isEmpty())
    }

    // ----- §8 extend / shorten (clampResize) --------------------------------------------------

    @Test
    fun resize_end_cannot_cross_the_next_neighbour() {
        val entry = range(100, 150)
        val clamped =
            SchedulerDomain.clampResize(listOf(range(200, 250)), entry, CalendarEdge.End, value = 300, minLength = 1)
        assertEquals(range(100, 200), clamped)
    }

    // ----- §5 calendar-focus-aware Undo/Redo --------------------------------------------------

    @Test
    fun calendar_edits_are_undone_only_while_the_calendar_is_focused() {
        val (s, _, _) = stateWithTwoTasks()
        val withPanel =
            SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(null, "x", 1_000_000L, 1_000_000L + 45 * MIN, PanelPins(existence = false)))
        val focused = SchedulerReducer.reduce(withPanel, SchedulerIntent.SetCalendarFocus(true))

        val undone = SchedulerReducer.reduce(focused, SchedulerIntent.Undo)
        assertTrue(undone.panels.isEmpty())
        assertEquals(withPanel.cells, undone.cells) // tree untouched

        val redone = SchedulerReducer.reduce(undone, SchedulerIntent.Redo)
        assertEquals(1, redone.panels.size)
    }

    @Test
    fun unfocused_undo_skips_calendar_units_and_undoes_the_tree() {
        val (s, _, _) = stateWithTwoTasks()
        val withPanel =
            SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(null, "x", 1_000_000L, 1_000_000L + 45 * MIN, PanelPins(existence = false)))
        val undone = SchedulerReducer.reduce(withPanel, SchedulerIntent.Undo)
        assertEquals(1, undone.panels.size) // panel preserved
        assertNotEquals(withPanel.cells, undone.cells) // a tree mutation was reverted
    }

    // ----- §8 (uniform blocks): pinning a record into a panel ---------------------------------

    @Test
    fun pinning_a_record_period_moves_it_out_of_the_record_into_a_panel() {
        val (s0, a, _) = stateWithTwoTasks()
        val recorded = TaskTimeRange(10_000_000L, 10_000_000L + 45 * MIN)
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(record = listOf(recorded))))

        val pinnedS =
            SchedulerReducer.reduce(
                s,
                SchedulerIntent.PinRecordAsPanel(
                    recordTaskId = a,
                    recordStartEpochMillis = recorded.startEpochMillis,
                    recordEndEpochMillis = recorded.endEpochMillis,
                    taskId = a,
                    title = s.tasks[a]!!.title,
                    startEpochMillis = recorded.startEpochMillis + 60 * MIN,
                    endEpochMillis = recorded.endEpochMillis + 60 * MIN,
                    pins = PanelPins(existence = true),
                ),
            )
        assertTrue(pinnedS.tasks[a]!!.record.isEmpty())
        assertEquals(1, pinnedS.panels.size)
        assertEquals(a, pinnedS.panels[0].taskId)
        assertTrue(pinnedS.panels[0].pinned)
    }

    @Test
    fun undoing_a_dragged_past_block_puts_it_back_where_it_was() {
        // 2026-10-04 anomaly: a past panel dragged elsewhere, then Undo, and the block VANISHED. The drag lifted the
        // record period outside the history and only the new panel was the unit, so Undo took the panel away and
        // nothing brought the record back.
        val (s0, a, _) = stateWithTwoTasks()
        val recorded = TaskTimeRange(10_000_000L, 10_000_000L + 45 * MIN)
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(record = listOf(recorded))))
        val dragged =
            SchedulerReducer.reduce(
                s,
                SchedulerIntent.PinRecordAsPanel(
                    recordTaskId = a,
                    recordStartEpochMillis = recorded.startEpochMillis,
                    recordEndEpochMillis = recorded.endEpochMillis,
                    taskId = a,
                    title = s.tasks[a]!!.title,
                    startEpochMillis = recorded.startEpochMillis + 60 * MIN,
                    endEpochMillis = recorded.endEpochMillis + 60 * MIN,
                    pins = PanelPins(existence = true),
                ),
            )
        val focused = SchedulerReducer.reduce(dragged, SchedulerIntent.SetCalendarFocus(true))

        val undone = SchedulerReducer.reduce(focused, SchedulerIntent.Undo)
        assertEquals(listOf(recorded), undone.tasks[a]!!.record, "one undo puts the block back on its record")
        assertTrue(undone.panels.isEmpty(), "and takes the moved panel away")

        val redone = SchedulerReducer.reduce(undone, SchedulerIntent.Redo)
        assertTrue(redone.tasks[a]!!.record.isEmpty())
        assertEquals(1, redone.panels.size)

        // The unit survives a relaunch with its record half: undone after a reload, the block still comes back.
        val reloaded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(focused))!!
        val undoneAfterReload = SchedulerReducer.reduce(reloaded, SchedulerIntent.Undo)
        assertEquals(listOf(recorded), undoneAfterReload.tasks[a]!!.record)
    }

    @Test
    fun a_panel_unit_written_before_it_could_carry_records_still_undoes() {
        // Previous shape: a `panels` unit with no `recordRemoved` / `recordAdded`. Every plain panel edit still
        // writes exactly that (null halves are omitted), so this is also what an older build reads.
        val (s, _, _) = stateWithTwoTasks()
        val withPanel = SchedulerReducer.reduce(
            s,
            SchedulerIntent.AddTaskPanel(null, "x", 1_000_000L, 1_000_000L + 45 * MIN, PanelPins(existence = false)),
        )
        val encoded = SchedulerStateCodec.encode(SchedulerReducer.reduce(withPanel, SchedulerIntent.SetCalendarFocus(true)))
        assertFalse("recordRemoved" in encoded || "recordAdded" in encoded, "a panel-only unit keeps the old shape")
        val undone = SchedulerReducer.reduce(SchedulerStateCodec.decode(encoded)!!, SchedulerIntent.Undo)
        assertTrue(undone.panels.isEmpty())
    }

    // ----- §10 New Task overlap avoidance (pinned panels only) --------------------------------

    @Test
    fun next_pinned_start_after_only_considers_pinned_panels() {
        val (_, a, _) = stateWithTwoTasks()
        val pinned = listOf(userPanel("p", 100L, 200L, taskId = a, pinned = true))
        assertEquals(100L, SchedulerDomain.nextPinnedStartAfter(pinned, 0L))
        assertNull(SchedulerDomain.nextPinnedStartAfter(pinned, 150L)) // 100 not > 150
        // A non-pinned panel never constrains the auto fill.
        assertNull(SchedulerDomain.nextPinnedStartAfter(listOf(autoPanel("a", a, 100L, 200L)), 0L))
    }

    // ----- §8/§9 past panels still feed the §10 continuous-effort credit ----------------------

    @Test
    fun past_periods_for_task_clips_to_now_and_merges_records_and_panels() {
        val (s0, a, _) = stateWithTwoTasks()
        val now = 1_000_000L
        val s =
            s0.copy(
                tasks = s0.tasks + (a to s0.tasks[a]!!.copy(record = listOf(range(now - 2 * HOUR, now - HOUR)))),
                panels =
                    listOf(
                        userPanel("past", now - 30 * MIN, now + 30 * MIN, taskId = a), // straddles now → clipped
                        userPanel("future", now + HOUR, now + 2 * HOUR, taskId = a), // entirely future → dropped
                    ),
            )
        val periods = SchedulerDomain.pastPeriodsForTask(s, a, now)
        assertEquals(2, periods.size)
        assertTrue(periods.any { it == range(now - 2 * HOUR, now - HOUR) })
        assertTrue(periods.any { it == range(now - 30 * MIN, now) })
    }

    // ----- §9 scheduling is leaf-only (a task with children is never placed) -------------------

    @Test
    fun the_fill_excludes_tasks_that_have_child_tasks() {
        val now = 1_000_000_000_000L
        val (s0, a, b) = stateWithTwoTasks()
        // Give A a child → A stops being a leaf, so only the leaf B may be scheduled.
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(childTaskIds = listOf(b))))
        assertFalse(SchedulerDomain.isLeafTask(s, a))
        assertTrue(SchedulerDomain.isLeafTask(s, b))
        val panels = SchedulerDomain.fillSchedule(s, now, frozenBreaks = anchoredRecord(now))
        assertTrue(panels.none { it.taskId == a }, "non-leaf A was scheduled: ${panels.map { it.taskId }}")
        assertTrue(panels.any { it.taskId == b }, "leaf B was not scheduled")
    }

    // ----- §8 calendar edit window: leaf-only menus + first-task default ----------------------

    @Test
    fun calendar_task_menu_only_offers_leaf_tasks() {
        val (s0, a, b) = stateWithTwoTasks()
        // A gains a child → A is a parent (non-leaf); B stays a leaf.
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(childTaskIds = listOf(b))))
        // The parent A must not appear in the calendar menu, even though its title matches exactly.
        val entriesA = SchedulerDomain.calendarTaskMenuEntries(s, "A")
        assertTrue(entriesA.none { it.taskId == a }, "parent A leaked into the calendar menu")
        assertEquals(null, SchedulerDomain.calendarDefaultMenuTaskId(entriesA)) // only "New task"
        // The leaf B appears and is the menu's default selection (not "New task").
        val entriesB = SchedulerDomain.calendarTaskMenuEntries(s, "B")
        assertTrue(entriesB.any { it.taskId == b })
        assertEquals(b, SchedulerDomain.calendarDefaultMenuTaskId(entriesB))
    }

    @Test
    fun calendar_title_suggestions_and_lookup_are_leaf_only() {
        val (s0, a, b) = stateWithTwoTasks()
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(childTaskIds = listOf(b))))
        val suggestions = SchedulerDomain.placeableTaskTitleSuggestions(s, "")
        assertTrue("B" in suggestions, "leaf B should be suggested")
        assertFalse("A" in suggestions, "parent A should not be suggested")
        assertEquals(b, SchedulerDomain.placeableTaskIdForTitle(s, "B"))
        assertEquals(null, SchedulerDomain.placeableTaskIdForTitle(s, "A"))
    }

    @Test
    fun manual_add_default_task_is_a_leaf() {
        val (s0, a, b) = stateWithTwoTasks()
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(childTaskIds = listOf(b))))
        // A is the higher-priority candidate but is now a parent, so the leaf B is chosen instead.
        assertEquals(b, SchedulerDomain.manualAddTaskId(s))
    }

    @Test
    fun an_auto_panel_whose_task_gains_a_child_is_cut_and_recorded_then_replaced() {
        val (s0, a, b) = stateWithTwoTasks()
        val now0 = 1_000_000_000_000L
        val s1 = s0.copy(panels = listOf(autoPanel("auto/0", a, now0, now0 + 45 * MIN)))
        // A gains a child (a populated cell pointing at B in A's child list) → A is no longer a leaf.
        val childListId = s0.tasks[a]!!.childListId!!
        val childCellId = CellId("a-child")
        val list = s0.lists[childListId]!!
        val s2 =
            s1.copy(
                cells = s1.cells + (childCellId to Cell(childCellId, childListId, taskId = b)),
                lists = s1.lists + (childListId to list.copy(cellIds = list.cellIds + childCellId)),
            )
        val now1 = now0 + 10 * MIN
        val advanced = SchedulerReducer.reduce(s2, SchedulerIntent.AdvanceSchedule(now1))
        assertTrue(range(now0, now1) in advanced.tasks[a]!!.record) // cut [start, now] recorded
        assertTrue(advanced.panels.isEmpty())
        // A subsequent refresh schedules the leaf B starting at the cut point.
        val refilled = SchedulerReducer.reduce(advanced, SchedulerIntent.RefreshSchedule(now1))
        assertEquals(b, refilled.panels.first().taskId)
        assertEquals(now1, refilled.panels.first().startEpochMillis)
    }

    // ----- §8 task contextual menu "Remove" ---------------------------------------------------

    @Test
    fun removing_a_panel_deletes_it_and_can_be_undone_when_focused() {
        val (s, _, _) = stateWithTwoTasks()
        val withPanel =
            SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(null, "x", 1_000_000L, 1_000_000L + 45 * MIN, PanelPins(existence = false)))
        val id = withPanel.panels[0].id
        val removed = SchedulerReducer.reduce(withPanel, SchedulerIntent.RemoveTaskPanel(id))
        assertTrue(removed.panels.isEmpty())
        val focused = SchedulerReducer.reduce(removed, SchedulerIntent.SetCalendarFocus(true))
        val undone = SchedulerReducer.reduce(focused, SchedulerIntent.Undo)
        assertEquals(1, undone.panels.size)
    }

    @Test
    fun removing_a_record_period_drops_it_from_the_task_record() {
        val (s0, a, _) = stateWithTwoTasks()
        val recorded = range(10_000_000L, 10_000_000L + 45 * MIN)
        val s = s0.copy(tasks = s0.tasks + (a to s0.tasks[a]!!.copy(record = listOf(recorded))))
        val removed =
            SchedulerReducer.reduce(
                s,
                SchedulerIntent.RemoveRecordPeriod(a, recorded.startEpochMillis, recorded.endEpochMillis),
            )
        assertTrue(removed.tasks[a]!!.record.isEmpty())
    }

    // ----- §12 device sleep ------------------------------------------------------------------

    @Test
    fun device_sleep_cuts_the_current_panel_leaving_a_hole_for_the_sleep_period() {
        val (s0, a, _) = stateWithTwoTasks()
        val start = 1_000_000_000_000L
        val sleepStart = start + 15 * MIN
        val wake = start + 90 * MIN
        val s = s0.copy(panels = listOf(autoPanel("auto/0", a, start, start + 45 * MIN)))

        val slept = SchedulerReducer.reduce(s, SchedulerIntent.ReportDeviceSleep(sleepStart, wake))
        assertTrue(slept.panels.isEmpty()) // the in-progress panel was cut & dropped
        assertTrue(range(start, sleepStart) in slept.tasks[a]!!.record) // only pre-sleep work recorded
        assertTrue(slept.tasks[a]!!.record.none { it.endEpochMillis > sleepStart && it.startEpochMillis < wake })

        val after = SchedulerReducer.reduce(slept, SchedulerIntent.RefreshSchedule(wake))
        assertEquals(wake, after.panels.first().startEpochMillis) // fresh panel starts after the sleep
    }

    @Test
    fun device_sleep_with_nothing_scheduled_is_a_no_op() {
        val (s0, _, _) = stateWithTwoTasks()
        val after = SchedulerReducer.reduce(s0, SchedulerIntent.ReportDeviceSleep(1_000L, 2_000L))
        assertTrue(after.panels.isEmpty())
        assertEquals(s0.tasks, after.tasks)
    }

    @Test
    fun a_device_sleep_writes_nothing_into_the_screen_break_configuration() {
        // PRD §15: a device sleep is the user resting — and under `side-dev/README.md` that is ALL it is. The
        // recurrence bars read the rest stretch straight off the timeline wherever a placement is asked for,
        // so the reducer has nothing to record. It used to stamp the wake instant as every covered break's
        // "last rest" and re-derive the grid from there; that anchor is gone (ADR 0003).
        val (s0, _, _) = stateWithTwoTasks()
        val sides = listOf(
            org.example.project.scheduler.model.ScreenBreak("5min", 60 * MIN, 5 * MIN, restBreak = true),
            org.example.project.scheduler.model.ScreenBreak("15min", 2 * HOUR, 15 * MIN, restBreak = true),
        )
        val start = 1_000_000_000_000L
        val s = s0.copy(screenBreaks = sides)

        val short = SchedulerReducer.reduce(s, SchedulerIntent.ReportDeviceSleep(start, start + 10 * MIN))
        assertEquals(sides, short.screenBreaks)
        val long = SchedulerReducer.reduce(s, SchedulerIntent.ReportDeviceSleep(start, start + 20 * MIN))
        assertEquals(sides, long.screenBreaks)
    }

    @Test
    fun a_dynamic_period_sits_where_the_bars_put_it_and_the_fill_leaves_it_alone() {
        // `side-dev/README.md`: a dynamic period no longer tracks the now-line — it is placed at a fixed
        // instant by the recurrence bars, and a refill at a later `now` does not move the ones ahead of it.
        // What survives from the old rule is the part that mattered: the fill leaves the period a clean
        // place, so no task panel ever overlaps one.
        val (s0, _, _) = stateWithTwoTasks()
        val start = 1_000_000_000_000L
        val s = s0.copy(
            screenBreaks = listOf(org.example.project.scheduler.model.ScreenBreak("5min", 60 * MIN, 5 * MIN, restBreak = true)),
        )

        // The line carries its break machine from one fill to the next (the engine's record; here, stepped by hand).
        var record = SchedulerDomain.stepScreenBreaks(s.screenBreaks, anchoredRecord(start, s.screenBreaks), start, emptyList(), DynamicPeriods.MODE_AT_SCREEN).record
        SchedulerReducer.frozenScreenBreaks = { record }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * 60 * MIN }
        try {
            val t1 = SchedulerReducer.reduce(s, SchedulerIntent.RefreshSchedule(start))
            val first = t1.panels.filter { it.screenBreak }.minByOrNull { it.startEpochMillis }!!
            assertEquals(5 * MIN, first.endEpochMillis - first.startEpochMillis)
            assertTrue(first.startEpochMillis > start, "the period is ahead of the line, never on it")

            // `docs/scheduler/scheduler_requirements.md` mode 1: a POSE the line reaches is dragged. The 20 s break is not — the line
            // enters it, in mode 3. The bar labels are positional, so this account's single break stands in the
            // shortest-of-three role and is that one: the line walks into it, and it has not moved.
            val inside = first.startEpochMillis + 10_000L
            record = SchedulerDomain.stepScreenBreaks(s.screenBreaks, record, inside, emptyList(), DynamicPeriods.MODE_AT_SCREEN).record
            val t2 = SchedulerReducer.reduce(t1, SchedulerIntent.RefreshSchedule(inside))
            val same = t2.panels.filter { it.screenBreak }.minByOrNull { it.startEpochMillis }!!
            assertEquals(first.startEpochMillis, same.startEpochMillis, "a look-away does not move with the line")
            assertTrue(
                same.startEpochMillis <= inside && inside < same.endEpochMillis,
                "...the line crosses it instead of dragging it",
            )

            // And no task panel overlaps one — the fill leaves it a clean place (PRD §15).
            for (band in t2.panels.filter { it.screenBreak }) {
                assertTrue(
                    t2.panels.none {
                        !it.screenBreak && it.taskId != null &&
                            it.startEpochMillis < band.endEpochMillis && band.startEpochMillis < it.endEpochMillis
                    },
                    "a task panel overlaps the period at ${band.startEpochMillis}",
                )
            }
        } finally {
            SchedulerReducer.frozenScreenBreaks = { null }
            SchedulerReducer.scheduleHorizonEndMillis = { it + 2 * SchedulerDomain.SCHEDULE_GOAL_FLOOR_MILLIS }
        }
    }

}
