package org.example.project

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.ui.CalendarElementDrag
import org.example.project.ui.DragChoice
import org.example.project.ui.DragChoiceState
import org.example.project.ui.DragEditKind
import org.example.project.ui.DragEditOptions
import org.example.project.ui.DragRect
import org.example.project.ui.DragSide
import org.example.project.ui.DragTarget
import org.example.project.ui.NEAR_GROUP
import org.example.project.ui.PlacedRecord
import org.example.project.ui.WeightHandle
import org.example.project.ui.calendarDragKey
import org.example.project.ui.chooseDrag
import org.example.project.ui.dragChoiceRows
import org.example.project.ui.dragEditGroups
import org.example.project.ui.dragEditsAt
import org.example.project.ui.dragHeldOf
import org.example.project.ui.stickOffset
import org.example.project.ui.withImplied

/**
 * `docs/scheduler/calendar_requirements.md` § *drag in the calendar* (user 2026-12-20): a press drags what it is on; an
 * ambiguity opens P with every edit it could mean, sorted, grouped, the ones a press a little elsewhere would be on below;
 * a bound among blocks is no ambiguity; what one checked edit cannot go without is checked with it.
 */
class CalendarDragChoiceTest {
    private val HOUR = 3_600_000L
    private val MIN = 60_000L
    private val DAY0 = 1_700_000_000_000L / (24 * HOUR) * (24 * HOUR)

    private fun at(hour: Double) = DAY0 + (hour * HOUR).toLong()

    private fun record(id: String, from: Double, to: Double, kind: String = "", taskId: TaskId? = null) =
        PlacedRecord(
            title = id, startHour = from.toFloat(), endHour = to.toFloat(), scheduled = false, manual = true,
            entryId = id, entryIds = listOf(id), taskId = taskId, restrictiveKind = kind,
            fullStartMillis = at(from), fullEndMillis = at(to),
        )

    /** A column 200 px wide, 100 px an hour; a 6 px grab strip. */
    private fun panel(r: PlacedRecord, left: Float = 0f, right: Float = 200f) =
        DragTarget(calendarDragKey(r), listOf(r), listOf(DragRect(left, r.startHour * 100f, right, r.endHour * 100f)), 6f, taskPanel = true)

    private fun period(r: PlacedRecord) =
        DragTarget(calendarDragKey(r), listOf(r), listOf(DragRect(0f, r.startHour * 100f, 200f, r.endHour * 100f)), 6f, taskPanel = false)

    private val work = record("work", 10.0, 12.0, taskId = TaskId("t"))
    private val noScreen = record("ns", 9.0, 13.0, kind = PeriodKinds.NO_SCREEN)

    @Test
    fun a_press_on_one_block_alone_drags_it_at_once() {
        val found = dragEditsAt(100f, 1100f, listOf(panel(work)), emptyList(), nearPx = 16f)
        val choice = chooseDrag(found)
        assertIs<DragChoice.Immediate>(choice)
        assertEquals(listOf(DragEditKind.Block), choice.edits.map { it.kind })
    }

    @Test
    fun a_bound_among_blocks_is_no_ambiguity_the_bound_is_dragged() {
        // On the top strip of the panel, inside the period box: the panel's top, its block, the period's block.
        val found = dragEditsAt(100f, 1002f, listOf(panel(work), period(noScreen)), emptyList(), nearPx = 16f)
        val choice = chooseDrag(found)
        assertIs<DragChoice.Immediate>(choice)
        assertEquals(listOf("work#Top"), choice.edits.map { it.target.record.entryId + "#" + it.kind.name })
    }

    @Test
    fun two_blocks_under_the_press_open_P_with_the_likeliest_checked() {
        val found = dragEditsAt(100f, 1100f, listOf(panel(work), period(noScreen)), emptyList(), nearPx = 16f)
        val choice = chooseDrag(found)
        assertIs<DragChoice.Ambiguous>(choice)
        // The smaller block first: both are under the press, the panel is the more precise aim.
        assertEquals(listOf("work", "ns"), dragEditGroups(choice.exact).single().edits.map { it.target.record.entryId })
        // "The drag is not cancelled, as it is done with the default option checked in P" (user 2026-12-22).
        assertEquals(listOf("work"), DragChoiceState(choice.exact, choice.near, Offset(100f, 1100f)).checkedEdits.map { it.target.record.entryId })
    }

    /** *"bound drag is higher than block drag …, from highest to lowest in the z axis, the drag that is closer …"* */
    @Test
    fun the_higher_one_comes_before_the_closer_one_and_a_bound_before_both() {
        val low = period(record("low", 9.98, 13.0, kind = PeriodKinds.NO_SCREEN)).copy(z = 0)
        val high = period(record("high", 10.0, 14.0, kind = PeriodKinds.INACTIVITY)).copy(z = 1)
        // 2 px below the lower one's top, on the strip of both once the higher one starts there too.
        val found = dragEditsAt(100f, 1000.5f, listOf(low, high), emptyList(), nearPx = 16f)
        val choice = assertIs<DragChoice.Ambiguous>(chooseDrag(found.map { if (it.target === low) it.copy(distancePx = 0f) else it }))
        assertEquals(
            listOf("high#Top", "low#Top", "high#Block", "low#Block"),
            choice.exact.map { it.target.record.entryId + "#" + it.kind.name },
        )
        val state = DragChoiceState(choice.exact, choice.near, Offset(100f, 1000.5f))
        assertEquals("high", state.checkedEdits.single().target.record.entryId, "the top option is the default")
    }

    @Test
    fun two_bounds_under_the_press_open_P_bounds_before_blocks_and_the_nearest_first() {
        val sameStart = record("ns2", 10.0, 13.0, kind = PeriodKinds.NO_SCREEN)
        val found = dragEditsAt(100f, 1003f, listOf(panel(work), period(sameStart)), emptyList(), nearPx = 16f)
        val choice = chooseDrag(found)
        assertIs<DragChoice.Ambiguous>(choice)
        // docs/scheduler/calendar_requirements.md: "There can be several kinds of editing in P" — a group per kind.
        assertEquals(listOf(DragEditKind.Top, DragEditKind.Block), dragEditGroups(choice.exact).map { it.kind }, "the bounds before the blocks")
        dragEditGroups(choice.exact).forEach { g -> assertTrue(g.edits.size == 2 && g.edits.all { it.kind == g.kind }) }
        // Near: the period's top a little above the press; the panel's bottom is too far to be listed.
        assertTrue(choice.near.none { it.kind == DragEditKind.Bottom })
    }

    @Test
    fun the_two_sides_of_one_boundary_go_together_and_a_side_among_blocks_is_dragged_at_once() {
        val left = record("l", 10.0, 12.0, taskId = TaskId("a"))
        val right = record("r", 10.0, 12.0, taskId = TaskId("b"))
        val l = panel(left, 0f, 100f)
        val r = panel(right, 100f, 200f)
        val handle = WeightHandle(10f, 12f, 0.5f, listOf("l"), listOf("r"), 0.0, 2.0, 2.0)
        val side = DragSide(handle, l.key, r.key, 100f, 5f, 1000f, 1200f)
        val found = dragEditsAt(98f, 1100f, listOf(l, r), listOf(side), nearPx = 16f)
        val choice = chooseDrag(found)
        assertIs<DragChoice.Immediate>(choice)
        assertEquals(setOf(DragEditKind.Right, DragEditKind.Left), choice.edits.map { it.kind }.toSet())
        val rightOfLeft = found.first { it.kind == DragEditKind.Right }
        assertEquals(2, withImplied(setOf(rightOfLeft.id), found).size, "checking one side checks the other")
    }

    @Test
    fun P_lists_intervals_and_their_bounds_expands_groups_and_puts_the_near_edits_below() {
        val sameStart = record("ns2", 10.0, 13.0, kind = PeriodKinds.NO_SCREEN)
        val choice = chooseDrag(dragEditsAt(100f, 1003f, listOf(panel(work), period(sameStart)), emptyList(), nearPx = 16f))
        assertIs<DragChoice.Ambiguous>(choice)
        val state = DragChoiceState(choice.exact, choice.near, Offset(100f, 1003f))
        val tz = TimeZone.UTC
        // The default option: a bound, checked, its group open to show it.
        assertEquals(listOf(DragEditKind.Top), state.checkedEdits.map { it.kind })
        assertTrue(dragChoiceRows(state, tz)[1].let { row -> row.depth == 1 && row.edits.all { it.id in state.checked } })
        state.toggle(state.checkedEdits)
        state.expanded = emptySet()
        val rows = dragChoiceRows(state, tz)
        assertEquals(listOf(DragEditKind.Top.label, DragEditKind.Block.label), rows.take(2).map { it.name }, "a group per kind of edit")
        assertEquals(rows.size, rows.map { it.id }.toSet().size, "ids are unique in the list")
        state.expanded = setOf(rows.first().expands!!)
        val opened = dragChoiceRows(state, tz)
        assertEquals(SearchDomain.Kind.IntervalBound, opened[1].kind, "its top: a bound of an interval")
        if (choice.near.isNotEmpty()) assertEquals(NEAR_GROUP, opened.last().name)
        state.expanded = setOf(rows[1].expands!!)
        assertEquals(listOf(SearchDomain.Kind.Interval, SearchDomain.Kind.Interval), dragChoiceRows(state, tz).filter { it.depth == 1 }.map { it.kind }, "the blocks: intervals")
        // Checking a row checks its edits; checking it again unchecks them.
        state.toggle(opened[1].edits)
        assertEquals(setOf(opened[1].edits.single().id), state.checked)
        state.toggle(opened[1].edits)
        assertTrue(state.checked.isEmpty())
    }

    /** *"If there are several kinds, the user expands the row of the right group"*: with one kind, the list itself. */
    @Test
    fun one_kind_of_edit_alone_is_the_list_with_no_group() {
        val choice = assertIs<DragChoice.Ambiguous>(chooseDrag(dragEditsAt(100f, 1100f, listOf(panel(work), period(noScreen)), emptyList(), nearPx = 16f)))
        val rows = dragChoiceRows(DragChoiceState(choice.exact, emptyList(), Offset(100f, 1100f)), TimeZone.UTC)
        assertEquals(listOf(SearchDomain.Kind.Interval, SearchDomain.Kind.Interval), rows.map { it.kind })
        assertTrue(rows.all { it.expands == null && it.depth == 0 })
    }

    @Test
    fun what_is_checked_is_held_by_its_edge_whole_or_in_part() {
        val t = panel(work)
        val edits = dragEditsAt(100f, 1002f, listOf(t), emptyList(), nearPx = 16f)
        val top = edits.first { it.kind == DragEditKind.Top }
        val block = edits.first { it.kind == DragEditKind.Block }
        val (held, edges, _) = dragHeldOf(listOf(top), emptyMap())
        assertEquals(CalendarEdge.Start, edges[calendarDragKey(held.single())])
        val (whole, wholeEdges, _) = dragHeldOf(listOf(top, block), emptyMap())
        assertTrue(wholeEdges.isEmpty() && whole.single() == work)
        val part = DragEditOptions(partStartMillis = at(10.5), partEndMillis = at(11.0))
        val (cut, _, _) = dragHeldOf(listOf(block), mapOf(block.id to part))
        assertTrue(cut.single().movedPart)
        assertEquals(at(10.5) to at(11.0), cut.single().fullStartMillis to cut.single().fullEndMillis)
    }

    @Test
    fun a_held_edge_follows_the_pointer_and_a_bound_that_sticks_lands_on_its_neighbour() {
        val other = record("o", 13.0, 14.0, taskId = TaskId("o"))
        val drag = CalendarElementDrag()
        drag.columns[DAY0] = CalendarElementDrag.Column(
            timeAt = { p -> DAY0 + (p.y / 100f * HOUR).toLong() },
            records = { listOf(work, other) },
        )
        val commits = mutableListOf<Triple<String, Long, Long>>()
        drag.commitBounds = { b, s, e, _ -> commits += Triple(b.entryId.orEmpty(), s, e) }
        // The bottom held at 12:00, carried to 12:55: it sticks to the other's start at 13:00 (within 10 minutes).
        drag.begin(listOf(work), at(12.0), mapOf(calendarDragKey(work) to CalendarEdge.End), setOf(calendarDragKey(work)), 10 * MIN)
        drag.moveTo(Offset(10f, 1291.6667f))
        assertEquals(at(10.0) to at(13.0), drag.targets().single().second.let { it.startEpochMillis to it.endEpochMillis })
        drag.release()
        assertEquals(listOf(Triple("work", at(10.0), at(13.0))), commits)
        assertEquals(0L, stickOffset(listOf(at(12.0)), listOf(at(13.0)), 10 * MIN), "too far: nothing sticks")
    }

    @Test
    fun a_part_moved_alone_leaves_no_A_where_it_was_and_is_laid_as_a_block_of_its_own() {
        val part = work.copy(movedPart = true, entryId = null, entryIds = emptyList(), fullStartMillis = at(10.5), fullEndMillis = at(11.0))
        val move = calendarMoveOf(
            org.example.project.scheduler.state.SchedulerState.empty(), part, at(15.0), at(15.5), false, at(9.0), TimeZone.UTC,
            swept = listOf(TaskTimeRange(at(10.5), at(11.0))),
        )
        val intent = assertIs<CalendarMove.Dispatch>(move).intent
        val drag = assertIs<SchedulerIntent.DragBlock>(intent)
        val pin = assertIs<SchedulerIntent.PinRecordAsPanel>(drag.move)
        assertEquals(at(15.0) to at(15.5), pin.startEpochMillis to pin.endEpochMillis)
        assertEquals(listOf(TaskTimeRange(at(10.5), at(11.0))), drag.swept)
    }

    @Test
    fun P_s_context_has_the_display_mode_on_and_an_older_configuration_reads_it_off() {
        assertTrue(ContextDomain.configOf(emptyList(), ContextDomain.DROP_DOWN_PREFIX + ContextDomain.CALENDAR_DRAG_CHOICE).userDragOnCalendarOption)
        assertFalse(ContextDomain.configOf(emptyList(), ContextDomain.DROP_DOWN).userDragOnCalendarOption)
        val written = SearchDomain.Config(userDragOnCalendarOption = true).encode()
        assertTrue(assertNotNull(SearchDomain.Config.decode(written)).userDragOnCalendarOption)
        val older = written.replace(",\"userDragOnCalendarOption\":true", "").replace("\"userDragOnCalendarOption\":true,", "")
        assertFalse(assertNotNull(SearchDomain.Config.decode(older)).userDragOnCalendarOption)
    }
}
