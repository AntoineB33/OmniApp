package org.example.project

import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.ui.PanelSlice
import org.example.project.ui.PlacedRecord
import org.example.project.ui.layoutWithBreakHoles
import org.example.project.ui.periodsForBlockDrag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * PRD §8 (user rule 2026-10-02): while a block is dragged the calendar is drawn the way the release would
 * leave it — and nothing of that is stored. These pin the two parts the reducer has no say in, because they
 * are DERIVED: the Inactivity bands (whatever nothing covers) and the hole a screen break cuts in a panel.
 */
class CalendarDragPreviewTest {
    private val HOUR = 3_600_000L
    private val task = TaskId("t/a")

    private fun range(start: Long, end: Long) = TaskTimeRange(start, end)

    private fun block(id: String, start: Long, end: Long) =
        PlacedRecord(
            title = id, startHour = start / HOUR.toFloat(), endHour = end / HOUR.toFloat(), scheduled = false,
            entryId = id, entryIds = listOf(id), taskId = task, fullStartMillis = start, fullEndMillis = end,
        )

    private fun period(start: Long, end: Long, outline: SchedulerDomain.PanelOutline) =
        PlacedRecord(
            title = "period", startHour = start / HOUR.toFloat(), endHour = end / HOUR.toFloat(),
            scheduled = false, restrictiveKind = PeriodKinds.SLEEP, outline = outline, fullStartMillis = start, fullEndMillis = end,
        )

    @Test
    fun a_dragged_block_takes_the_users_period_that_refuses_it_and_leaves_nothing_where_it_stood() {
        val dragged = block("p", HOUR, 2 * HOUR)
        val mine = period(0, HOUR, SchedulerDomain.PanelOutline.User)
        val rules = period(0, HOUR, SchedulerDomain.PanelOutline.Pattern)
        fun live(refuses: Boolean) = periodsForBlockDrag(listOf(mine, rules), dragged, range(HOUR / 2, 3 * HOUR / 2), 0L) { _, _ -> refuses }
        assertEquals(
            listOf(range(0, HOUR / 2), range(0, HOUR)),
            live(true).map { range(it.fullStartMillis, it.fullEndMillis) },
        )
        assertEquals(listOf(mine, rules), live(false))
    }

    @Test
    fun a_break_cuts_a_hole_in_the_drawing_of_a_panel_it_refuses_and_only_there() {
        val panel = block("p", HOUR, 3 * HOUR)
        val lookAway =
            PlacedRecord(
                title = "Look away", startHour = 2f, endHour = 2.5f, scheduled = false, screenBreak = true,
                breakKind = PeriodKinds.INACTIVITY,
            )
        val rest = mapOf("p" to listOf(PanelSlice(1f, 3f, 0f, 1f)))
        val holed = layoutWithBreakHoles(rest, listOf(panel), listOf(lookAway)) { _, _ -> true }
        assertEquals(listOf(PanelSlice(1f, 2f, 0f, 1f), PanelSlice(2.5f, 3f, 0f, 1f)), holed["p"])
        // Dragged an hour later, the hole is where the break is — not where it was on the panel.
        val moved = panel.copy(startHour = 2f, endHour = 4f)
        val movedLayout = layoutWithBreakHoles(mapOf("p" to listOf(PanelSlice(2f, 4f, 0f, 1f))), listOf(moved), listOf(lookAway)) { _, _ -> true }
        assertEquals(listOf(PanelSlice(2.5f, 4f, 0f, 1f)), movedLayout["p"])
        // A task resilient to the break's kind is drawn straight through it.
        assertSame(rest, layoutWithBreakHoles(rest, listOf(panel), listOf(lookAway)) { _, _ -> false })
        // Anomaly 2026-10-08: carried wholly INTO the break, it is retracted whole — not drawn entire again.
        val inside = panel.copy(startHour = 2.1f, endHour = 2.4f)
        val insideLayout = layoutWithBreakHoles(mapOf("p" to listOf(PanelSlice(2.1f, 2.4f, 0f, 1f))), listOf(inside), listOf(lookAway)) { _, _ -> true }
        assertEquals(listOf(PanelSlice(2.1f, 2.1f, 0f, 1f)), insideLayout["p"])
    }
}
