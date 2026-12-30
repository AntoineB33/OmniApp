package org.example.project

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.HeldPlace
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock
import org.example.project.time.SystemAppClock
import org.example.project.ui.CalendarElementDrag
import org.example.project.ui.PlacedRecord
import org.example.project.ui.draggedBlockBounds

/**
 * The user's drag specification: *"When a block A is dragged … if C (a period or task) must disappear from the presence
 * of A or B, then it disappears but is remembered. When block A and C leave, C reappears. But if the mouse click is
 * released, then C won't reappear even if the user double clicks again A to make it leave."*
 *
 * While a block is held the calendar draws [calendarMovePreview] — the release's own moves ([calendarMoveOf]) run on
 * the stored state, nothing saved — so "remembered" is the stored state itself, asked again at every step of the drag.
 */
class HeldDragPreviewTest {
    private val HOUR = 3_600_000L
    // Ahead of the real clock: the plan's side of the line, where a period trims the panels it refuses.
    private val DAY = 4_000_000_000_000L / (24 * HOUR) * (24 * HOUR)
    private val tz = TimeZone.currentSystemDefault()

    private fun at(hour: Double) = DAY + (hour * HOUR).toLong()

    // (an edit is dated: two of the same are the same made at the same time)
    @BeforeTest
    fun stopTheClock() {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = at(0.0) }
    }

    @AfterTest
    fun letItGo() {
        SchedulerReducer.clock = SystemAppClock
    }

    private fun drawn(panel: TaskPanel) =
        PlacedRecord(
            title = panel.title, startHour = 0f, endHour = 1f, scheduled = false, manual = true,
            entryId = panel.id, entryIds = listOf(panel.id), restrictiveKind = panel.restrictiveKind,
            fullStartMillis = panel.startEpochMillis, fullEndMillis = panel.endEpochMillis,
        )

    /**
     * The user, 2026-10-07: *"The only difference there must be between keeping the mouse click and having released it
     * is that whatever got removed when the dragged element got there is remembered if the mouse click is not released.
     * If period A is dragged to period B and period B doesn't have to retract, then it doesn't. If it must retract, it
     * retracts."* — held, the calendar is the released one, for a period over a period as for anything else.
     */
    @Test
    fun a_period_held_over_another_period_is_drawn_exactly_as_its_release_would_leave_them() {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false)
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, at(14.0), at(15.0)))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, at(10.0), at(11.0)))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.INACTIVITY, at(18.0), at(19.0)))
        val a = s.panels.single { it.restrictiveKind == PeriodKinds.NO_SCREEN && it.startEpochMillis == at(14.0) }
        fun spans(state: SchedulerState, kind: String) =
            state.panels.filter { it.restrictiveKind == kind }.map { it.startEpochMillis to it.endEpochMillis }.sortedBy { it.first }
        fun move(from: Double, to: Double) = calendarMoveOf(s, drawn(a), at(from), at(to), true, at(0.0), tz)
        fun held(from: Double, to: Double) = calendarMovePreview(s, null, listOfNotNull(move(from, to)), at(0.0)).first
        fun released(from: Double, to: Double) = SchedulerReducer.reduce(s, (move(from, to) as CalendarMove.Dispatch).intent)

        for ((from, to) in listOf(10.5 to 11.5, 18.5 to 19.5, 16.0 to 17.0)) {
            for (kind in listOf(PeriodKinds.NO_SCREEN, PeriodKinds.INACTIVITY)) {
                assertEquals(spans(released(from, to), kind), spans(held(from, to), kind), "held at $from is the release at $from ($kind)")
            }
        }
        // Onto a period of its own kind placed AFTER it: a block moved is the newest edit (`docs/scheduler/`: "the newer
        // one wins"), so the held one goes over B and keeps the stretch they share. Onto another kind: B stays.
        assertEquals(listOf(at(10.0) to at(10.5), at(10.5) to at(11.5)), spans(held(10.5, 11.5), PeriodKinds.NO_SCREEN))
        assertEquals(listOf(at(18.0) to at(19.0)), spans(held(18.5, 19.5), PeriodKinds.INACTIVITY))
        // And moved on, B is back as it was: the next step is asked of the stored state.
        assertEquals(listOf(at(10.0) to at(11.0), at(16.0) to at(17.0)), spans(held(16.0, 17.0), PeriodKinds.NO_SCREEN))
    }

    @Test
    fun what_a_held_period_makes_disappear_is_back_when_it_moves_on_held_or_released() {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false)
        val work = s.tasks.values.single { it.title == "Work" }.id
        // C: the task's panel at 10–11. A: a "no screen" period at 14–15, which refuses that task.
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(work, "Work", at(10.0), at(11.0), org.example.project.scheduler.model.PanelPins(existence = true)))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, at(14.0), at(15.0)))
        val period = s.panels.single { it.restrictiveKind == PeriodKinds.NO_SCREEN }
        fun cOf(state: SchedulerState) = state.panels.filter { it.taskId == work }.map { it.startEpochMillis to it.endEpochMillis }
        fun held(from: Double, to: Double) =
            calendarMovePreview(
                s, null, listOfNotNull(calendarMoveOf(s, drawn(period), at(from), at(to), true, at(0.0), tz)), at(0.0),
            ).first

        // Held over C: C disappears where the period refuses it — and the stored state is untouched.
        val over = held(10.0, 11.0)
        assertTrue(cOf(over).isEmpty(), "C gives way while A is held over it: ${cOf(over)}")
        assertEquals(listOf(at(10.0) to at(11.0)), cOf(s), "nothing is saved while the press is held")
        assertEquals(s.automaticSchedule, over.automaticSchedule)
        // A moves on: C is back, because the next step is asked of the stored state again.
        assertEquals(listOf(at(10.0) to at(11.0)), cOf(held(16.0, 17.0)))
        // Half over it: C is cut, not gone.
        assertEquals(listOf(at(10.0) to at(10.5)), cOf(held(10.5, 11.5)))

        // Released over C, then dragged away again: C comes back too — what a placed block covers is kept on a hidden
        // tm_level (`docs/scheduler_input_requirements.md`, 2026-10-10; until then it was gone for good).
        val released = SchedulerReducer.reduce(s, (calendarMoveOf(s, drawn(period), at(10.0), at(11.0), true, at(0.0), tz) as CalendarMove.Dispatch).intent)
        assertTrue(cOf(released).isEmpty())
        val moved = released.panels.single { it.restrictiveKind == PeriodKinds.NO_SCREEN }
        val away = SchedulerReducer.reduce(released, (calendarMoveOf(released, drawn(moved), at(16.0), at(17.0), true, at(0.0), tz) as CalendarMove.Dispatch).intent)
        assertEquals(listOf(at(10.0) to at(11.0)), cOf(away), "released, C is back once A is made to leave")
        assertTrue(away.hiddenPanels.isEmpty())
    }

    /**
     * What the script of a held block is asked of ([HeldPlace]): the state the hand would leave anywhere else, which is the one it
     * leaves once it went straight there — by the whole block or by a bound, over what gives way, "no A" left behind it.
     */
    @Test
    fun what_the_hand_would_leave_elsewhere_is_what_it_leaves_once_there() {
        var s = SchedulerState.empty()
        for (title in listOf("Work", "Read")) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), title))
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false)
        fun task(title: String) = s.tasks.values.single { it.title == title }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(task("Work"), "Work", at(10.0), at(11.0), PanelPins(existence = true)))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(task("Read"), "Read", at(14.0), at(15.0), PanelPins(existence = true)))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, at(17.0), at(18.0)))
        fun record(panel: TaskPanel) = drawn(panel).copy(taskId = panel.taskId, pins = panel.pins)
        val work = record(s.panels.single { it.taskId == task("Work") })

        /** The hand gone to each of [to] in turn, from where the block stood: what is drawn at the last. */
        fun previewed(edge: org.example.project.scheduler.state.CalendarEdge?, vararg to: Long, answer: (SchedulerState, HeldPlace) -> SchedulerState? = { _, _ -> null }): HeldPreview {
            val drag = CalendarElementDrag().also { it.columns[0L] = CalendarElementDrag.Column(timeAt = { null }, records = { s.panels.map(::record) }) }
            for (delta in to) drag.heldInCalendar = CalendarElementDrag.Held(work, draggedBlockBounds(work, edge, delta, armed = true, others = emptyList()), allowOverlap = true)
            val held = drag.heldInCalendar!!
            return heldPreviewOf(s, null, drag.ownHold(held), listOf(drag.sweptOf(work)), at(0.0), tz, answer)
        }

        for (edge in listOf(null) + org.example.project.scheduler.state.CalendarEdge.entries) {
            val place = assertNotNull(previewed(edge, HOUR / 2).place)
            assertEquals(HOUR / 2, place.position)
            for (delta in listOf(-2 * HOUR, HOUR / 4, HOUR, 3 * HOUR + HOUR / 2, 7 * HOUR)) {
                val there = previewed(edge, HOUR / 2, delta)
                assertEquals(there.state, place.stateAt(delta), "$edge by $delta ms")
                assertEquals(there.place!!.carried, place.carriedAt(delta))
            }
        }
        // Gone further and back, it leaves more behind it than straight there.
        val back = previewed(null, 2 * HOUR, HOUR)
        assertEquals(listOf(TaskTimeRange(at(10.0), at(13.0))), back.place!!.carried)
        assertTrue(back.state != previewed(null, HOUR).state)

        // What the script says is what is drawn in that very frame; and where the way the hand went is not in one piece, it is not asked.
        val said = previewed(null, HOUR) { held, place -> held.takeIf { place.position == HOUR } }
        assertSame(said.state, said.said)
        val held = CalendarElementDrag.Held(work, TaskTimeRange(at(12.0), at(13.0)), allowOverlap = true)
        val apart = heldPreviewOf(
            s, null, CalendarElementDrag().ownHold(held), listOf(listOf(TaskTimeRange(at(10.0), at(11.0)), TaskTimeRange(at(12.0), at(13.0)))), at(0.0), tz,
        ) { _, _ -> error("the script is not asked") }
        assertNull(apart.place)
        assertEquals(listOf(at(12.0) to at(13.0)), apart.state.panels.filter { it.taskId == task("Work") }.map { it.startEpochMillis to it.endEpochMillis })
    }
}
