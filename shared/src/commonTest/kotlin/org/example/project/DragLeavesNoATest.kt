package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/calendar requirements.md` § *Drag in the calendar*: *"at each now position of the mouse is placed a period
 * that forbids this element where it was before the drag and it now isn't, and everywhere else the held block has been it is
 * simply removing the element except if the same element is supposed to be there independently of the drag."*
 *
 * So ([SchedulerIntent.DragBlock]): A where it was released, and "x -> no A" where it stood before the drag and is no more —
 * nothing where it only passed — in ONE undo unit, as the drag is one gesture.
 */
class DragLeavesNoATest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val DAY = 24 * HOUR
    private val t0 = (1_800_000_000_000L / DAY) * DAY
    private val pins = PanelPins(existence = true)

    private fun <T> withClock(now: Long, body: () -> T): T {
        val previous = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now
        }
        try {
            return body()
        } finally {
            SchedulerReducer.clock = previous
        }
    }

    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        listOf("A", "B").forEachIndexed { i, title ->
            val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
        }
        return s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar)
    }

    private fun h(hour: Double) = t0 + (hour * HOUR).toLong()

    private fun span(from: Double, to: Double) = TaskTimeRange(h(from), h(to))

    /** The spans of the shown periods of [kind], in hours from t0. */
    private fun shown(s: SchedulerState, kind: String): List<Pair<Double, Double>> =
        s.panels.filter { it.restrictiveKind == kind && it.isRestrictivePeriod && TimelineLevels.participates(it) }
            .map { (it.startEpochMillis - t0).toDouble() / HOUR to (it.endEpochMillis - t0).toDouble() / HOUR }
            .sortedBy { it.first }

    @Test
    fun a_task_block_dragged_leaves_no_a_where_it_was_and_is_one_unit() = withClock(t0 - DAY) {
        var s = account()
        val a = s.tasks.values.first { it.title == "A" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", h(10.0), h(11.0), pins))
        val before = s
        val panel = s.panels.single { it.taskId == a }
        val move = SchedulerIntent.UpdateTaskPanel(panel.id, a, "A", h(12.0), h(13.0), pins)
        val after = SchedulerReducer.reduce(s, SchedulerIntent.DragBlock(move, span(10.0, 11.0)))

        assertEquals(
            listOf(span(12.0, 13.0)),
            after.panels.filter { it.taskId == a }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
        )
        assertEquals(listOf(10.0 to 11.0), shown(after, PeriodKinds.noTaskKind(a)), "x -> no A where A was before the drag, not on the way")
        assertTrue(after.panels.single { it.restrictiveKind == PeriodKinds.noTaskKind(a) }.pins.existence, "x is the user's")
        // One gesture, one unit: Undo takes A back to 10–11 and the x away.
        val undone = SchedulerReducer.reduce(after, SchedulerIntent.Undo)
        assertEquals(before.panels.map { Triple(it.id, it.startEpochMillis, it.endEpochMillis) }, undone.panels.map { Triple(it.id, it.startEpochMillis, it.endEpochMillis) })
    }

    @Test
    fun a_block_moved_by_less_than_its_length_leaves_no_a_on_what_it_gave_up_alone() = withClock(t0 - DAY) {
        var s = account()
        val a = s.tasks.values.first { it.title == "A" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", h(10.0), h(11.0), pins))
        val panel = s.panels.single { it.taskId == a }
        val move = SchedulerIntent.UpdateTaskPanel(panel.id, a, "A", h(10.5), h(11.5), pins)
        val after = SchedulerReducer.reduce(s, SchedulerIntent.DragBlock(move, span(10.0, 11.0)))
        assertEquals(listOf(10.0 to 10.5), shown(after, PeriodKinds.noTaskKind(a)))
    }

    /** *"except if the same element is supposed to be there independently of the drag"*: another A it was carried over stays. */
    @Test
    fun the_same_element_on_the_way_stays() = withClock(t0 - DAY) {
        var s = account()
        val a = s.tasks.values.first { it.title == "A" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", h(10.0), h(11.0), pins))
        val panel = s.panels.single { it.taskId == a }
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", h(12.0), h(13.0), pins))
        val move = SchedulerIntent.UpdateTaskPanel(panel.id, a, "A", h(15.0), h(16.0), pins)
        val after = SchedulerReducer.reduce(s, SchedulerIntent.DragBlock(move, span(10.0, 11.0)))
        assertEquals(
            listOf(span(12.0, 13.0), span(15.0, 16.0)),
            after.panels.filter { it.taskId == a }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.startEpochMillis },
        )
        assertEquals(listOf(10.0 to 11.0), shown(after, PeriodKinds.noTaskKind(a)))
    }

    @Test
    fun a_period_dragged_leaves_no_period_where_it_was() = withClock(t0 - DAY) {
        var s = account()
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, h(10.0), h(11.0)))
        val period = s.panels.single { it.restrictiveKind == PeriodKinds.NO_SCREEN }
        val move = SchedulerIntent.UpdateTaskPanel(period.id, null, period.title, h(9.0), h(10.0), pins, allowOverlap = true)
        val after = SchedulerReducer.reduce(s, SchedulerIntent.DragBlock(move, span(10.0, 11.0)))
        assertEquals(listOf(9.0 to 10.0), shown(after, PeriodKinds.NO_SCREEN))
        assertEquals(listOf(10.0 to 11.0), shown(after, PeriodKinds.noPeriodKind(PeriodKinds.NO_SCREEN)))
    }

    @Test
    fun a_drag_that_leaves_nothing_is_the_plain_move() = withClock(t0 - DAY) {
        var s = account()
        val a = s.tasks.values.first { it.title == "A" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(a, "A", h(10.0), h(11.0), pins))
        val panel = s.panels.single { it.taskId == a }
        val move = SchedulerIntent.UpdateTaskPanel(panel.id, a, "A", h(10.0), h(12.0), pins)
        // A resize to 10–12 stands over all it stood on: no x.
        val dragged = SchedulerReducer.reduce(s, SchedulerIntent.DragBlock(move, span(10.0, 11.0)))
        assertEquals(SchedulerReducer.reduce(s, move).panels, dragged.panels)
    }
}
