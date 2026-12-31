package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.HistoryUnitId
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/calendar requirements.md` § *Drag in the calendar* (user 2026-12-22): *"When the user checks or unchecks
 * in P, the drag the user did is rewritten in history (even the history units) to match P."* — [SchedulerIntent.RecordDrag].
 */
class RecordDragTest {
    private val hour = 3_600_000L
    private val t0 = 1_800_000_000_000L / (24 * hour) * (24 * hour)
    private var now = t0 - 24 * hour
    private val pins = PanelPins(existence = true)

    // (its own: a test before this one may have left "phone", which is the other device here)
    private val previousDeviceId = SchedulerReducer.deviceId
    init { SchedulerReducer.deviceId = { "here" } }

    @AfterTest
    fun reset() {
        SchedulerReducer.deviceId = previousDeviceId
        SchedulerReducer.clock = org.example.project.time.SystemAppClock
    }

    private fun on(state: SchedulerState, intent: SchedulerIntent): SchedulerState {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
        now += 1_000
        return SchedulerReducer.reduce(state, intent)
    }

    /** A at 10–11 and B at 14–15. */
    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        listOf("A", "B").forEachIndexed { i, title ->
            s = on(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }, title))
        }
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar)
        s = on(s, SchedulerIntent.AddTaskPanel(id(s, "A"), "A", t0 + 10 * hour, t0 + 11 * hour, pins))
        return on(s, SchedulerIntent.AddTaskPanel(id(s, "B"), "B", t0 + 14 * hour, t0 + 15 * hour, pins))
    }

    private fun id(s: SchedulerState, title: String): TaskId = s.tasks.values.first { it.title == title }.id
    private fun startOf(s: SchedulerState, title: String) = (s.panels.single { it.taskId == id(s, title) }.startEpochMillis - t0) / hour
    private fun move(s: SchedulerState, title: String, to: Int): SchedulerIntent =
        SchedulerIntent.UpdateTaskPanel(s.panels.single { it.taskId == id(s, title) }.id, id(s, title), title, t0 + to * hour, t0 + (to + 1) * hour, pins)
    private fun added(before: SchedulerState, after: SchedulerState): HistoryUnitId =
        (SchedulerReducer.userUnits(after).keys - SchedulerReducer.userUnits(before).keys).single()

    @Test
    fun a_drag_of_two_blocks_is_one_unit() {
        val s = account()
        val dragged = on(s, SchedulerIntent.RecordDrag(listOf(move(s, "A", 12), move(s, "B", 16))))
        assertEquals(12L to 16L, startOf(dragged, "A") to startOf(dragged, "B"))
        added(s, dragged)
        val undone = on(dragged, SchedulerIntent.Undo)
        assertEquals(10L to 14L, startOf(undone, "A") to startOf(undone, "B"), "one Ctrl+Z takes both back")
        val redone = on(undone, SchedulerIntent.Redo)
        assertEquals(12L to 16L, startOf(redone, "A") to startOf(redone, "B"))
    }

    @Test
    fun a_drag_rewritten_keeps_its_unit_and_its_place_and_leaves_no_trace_of_what_it_was() {
        val s = account()
        val first = on(s, SchedulerIntent.RecordDrag(listOf(move(s, "A", 12))))
        val unit = added(s, first)
        val made = SchedulerReducer.unitOf(first, unit)!!
        val second = on(first, SchedulerIntent.RecordDrag(listOf(move(s, "A", 12), move(s, "B", 16)), unit))
        val third = on(second, SchedulerIntent.RecordDrag(listOf(move(s, "B", 16)), unit))
        assertEquals(10L to 16L, startOf(third, "A") to startOf(third, "B"), "only what P has checked is moved")
        assertEquals(SchedulerReducer.userUnits(first).keys, SchedulerReducer.userUnits(third).keys, "the same units, none more")
        val rewritten = SchedulerReducer.unitOf(third, unit)!!
        assertEquals(made.timeMillis to made.window, rewritten.timeMillis to rewritten.window)
        assertTrue(!rewritten.undone && rewritten.changedAtMillis > made.changedAtMillis, "a sync sends it again")
        val undone = on(third, SchedulerIntent.Undo)
        assertEquals(s.panels.toSet(), undone.panels.toSet(), "Ctrl+Z: the calendar before the drag")
    }

    @Test
    fun a_drag_left_with_nothing_is_undone_and_comes_back_when_something_is_checked() {
        val s = account()
        val first = on(s, SchedulerIntent.RecordDrag(listOf(move(s, "A", 12))))
        val unit = added(s, first)
        val none = on(first, SchedulerIntent.RecordDrag(emptyList(), unit))
        assertEquals(10L, startOf(none, "A"))
        assertTrue(SchedulerReducer.unitOf(none, unit)!!.undone)
        val again = on(none, SchedulerIntent.RecordDrag(listOf(move(s, "B", 16)), unit))
        assertEquals(10L to 16L, startOf(again, "A") to startOf(again, "B"))
        assertTrue(!SchedulerReducer.unitOf(again, unit)!!.undone)
        // A unit the history no longer holds: nothing happens.
        assertTrue(on(again, SchedulerIntent.RecordDrag(listOf(move(s, "A", 12)), unit.copy(deviceSeq = 1))) === again)
    }

    @Test
    fun another_device_sees_the_unit_as_it_was_rewritten() {
        val s = account()
        val first = on(s, SchedulerIntent.RecordDrag(listOf(move(s, "A", 12))))
        val unit = added(s, first)
        val second = on(first, SchedulerIntent.RecordDrag(listOf(move(s, "B", 16)), unit))
        fun foreign(from: SchedulerState) = listOf(SchedulerReducer.unitOf(from, unit)!!.copy(deviceId = "phone"))
        var peer = SchedulerReducer.mergePeerUnits(s, unit.category, foreign(first), "desktop")
        peer = SchedulerReducer.mergePeerUnits(peer, unit.category, foreign(second), "desktop")
        val seen = peer.histories.forCategory(unit.category).units.single { it.deviceId == "phone" }
        assertEquals(SchedulerReducer.unitOf(second, unit)!!.delta, seen.delta)
    }
}
