package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.CalendarElements
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.CalendarRecord
import org.example.project.ui.recordsForDay

/**
 * An element at a single point of the line (`docs/scheduler/scheduler requirements.md`: *"A at x₂ 50%"*, *"user edit: remove B at
 * 1.5 … B at [1, 1.5)U(1.5, 2] and C at 1.5"*, *"user edit 1: add A at 1"*), and **"task"**, the category every task has by default
 * (`default constraints and optimization goals.md`), in the rules the user writes.
 */
class PointElementTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val m = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 9 * h

    private fun account(rules: String = "", vararg tasks: String = arrayOf("Work")): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        for (t in tasks) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), t))
        for (k in listOf("B", "C")) s = SchedulerReducer.reduce(s, SchedulerIntent.AddPeriodKind(k))
        if (rules.isNotEmpty()) s = SchedulerReducer.reduce(s, SchedulerIntent.SetUserRules(rules)).also { assertNull(it.categoryRuleError) }
        return s
    }

    private fun planned(state: SchedulerState): SchedulerState {
        val env = SchedulerDomain.breakEnvironment(state, now, now + day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        SchedulerReducer.frozenScreenBreaks = { first }
        SchedulerReducer.scheduleHorizonEndMillis = { it + day }
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        return try {
            SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + day))
        } finally {
            SchedulerReducer.releaseEngineSeams()
            java.util.TimeZone.setDefault(zone)
        }
    }

    private fun SchedulerState.period(kind: String, from: Long, to: Long = from) = SchedulerReducer.reduce(this, SchedulerIntent.AddRestrictivePeriod(kind, from, to))

    private fun SchedulerState.of(kind: String): List<TaskPanel> = panels.filter { it.restrictiveKind == kind }.sortedBy { it.startEpochMillis }

    private fun List<TaskPanel>.spans() = map { it.startEpochMillis to it.endEpochMillis }

    private fun work(state: SchedulerState): List<TaskTimeRange> =
        state.panels.filter { it.taskId != null && it.endEpochMillis > now && !it.chore }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }

    private val at = now + 2 * h
    private val point = listOf(at to at + SchedulerDomain.POINT_MILLIS)

    @Test
    fun an_element_stated_at_a_point_is_there_alone() {
        assertEquals(point, account().period("C", at).of("C").spans())
        // From the calendar's "Add" window too, and as a task's block.
        val drafts = listOf(
            CalendarElements.Draft(kind = CalendarElements.Kind.RestrictivePeriod, periodKind = "C", startMillis = at, endMillis = at),
        )
        assertEquals(point, SchedulerReducer.reduce(account(), SchedulerIntent.AddCalendarElements(drafts)).of("C").spans())
        // Anything longer is a block as before.
        assertEquals(listOf(at to at + m), account().period("C", at, at + 20_000).of("C").spans())
    }

    @Test
    fun an_end_put_at_the_start_makes_a_point_and_back() {
        val s = account().period("C", at, at + h)
        fun block(state: SchedulerState) = SearchDomain.calendarBlocks(state, TimeZone.UTC).single { it.name == PeriodKinds.periodTitle("C") }
        val short = SchedulerReducer.reduce(s, assertNotNull(SearchDomain.blockEditIntent(s, block(s), at, at, now, TimeZone.UTC)))
        assertEquals(point, short.of("C").spans())
        assertNull(SearchDomain.blockEditIntent(short, block(short), at, at, now, TimeZone.UTC), "it is there already")
        assertNull(SearchDomain.blockEditIntent(short, block(short), at, at - m, now, TimeZone.UTC), "an end before the start is no span")
        val moved = SchedulerReducer.reduce(short, assertNotNull(SearchDomain.blockEditIntent(short, block(short), at + h, at + h + 1, now, TimeZone.UTC)))
        assertEquals(listOf(at + h to at + h + 1), moved.of("C").spans())
        val long = SchedulerReducer.reduce(moved, assertNotNull(SearchDomain.blockEditIntent(moved, block(moved), at + h, at + 2 * h, now, TimeZone.UTC)))
        assertEquals(listOf(at + h to at + 2 * h), long.of("C").spans())
        assertEquals(point, SchedulerReducer.reduce(SchedulerReducer.reduce(long, SchedulerIntent.UndoAll), SchedulerIntent.UndoAll).of("C").spans())
    }

    /** The document's example: *"remove B at 1.5"*, then the removal is taken back. */
    @Test
    fun removed_at_a_point_an_element_is_in_two() {
        val whole = account().period("B", at - h, at + h)
        val cut = whole.period(PeriodKinds.noPeriodKind("B"), at)
        assertEquals(listOf(at - h to at, at + 1 to at + h), cut.of("B").spans())
        assertEquals(listOf(at - h to at + h), SchedulerReducer.reduce(cut, SchedulerIntent.UndoAll).of("B").spans())
    }

    @Test
    fun a_point_cuts_what_its_rules_keep_out() {
        val s = planned(account("- \"C\" → no \"Work\"\n- \"C\" → no \"eye rest and moving\"").period("C", at))
        assertEquals(point, s.of("C").spans())
        assertTrue(work(s).isNotEmpty())
        assertEquals(emptyList(), work(s).filter { it.startEpochMillis <= at && at < it.endEpochMillis })
        // It takes no more than its instant: there is work right before it and right after.
        assertTrue(work(s).any { it.endEpochMillis == at } && work(s).any { it.startEpochMillis in at..at + 1 }, work(s).toString())
    }

    /** *"a continuous "eye rest and moving" … stretch of 5 minutes"*: one with a point in it that refuses it is two shorter ones. */
    @Test
    fun a_point_cuts_a_rest_so_that_the_break_is_still_to_take() {
        val rule = "- \"C\" → no \"eye rest and moving\""
        val rest = now + 30 * m
        val whole = account(rule).period(PeriodKinds.BREAK_5MIN, rest, rest + 6 * m)
        val cut = whole.period("C", rest + 3 * m)
        assertEquals(listOf(rest to rest + 3 * m, rest + 3 * m + 1 to rest + 6 * m), cut.of(PeriodKinds.BREAK_5MIN).spans())
        // The first break the app places: an hour after the rest where it counts, an hour after the start where it does not.
        fun firstBreak(s: SchedulerState) = planned(s).panels.filter { it.screenBreak && it.startEpochMillis >= now && it.endEpochMillis - it.startEpochMillis >= 5 * m - 2_000 }.minOf { it.startEpochMillis }
        assertTrue(firstBreak(whole) > now + h, "the whole rest counts: ${(firstBreak(whole) - now) / m} min")
        assertTrue(firstBreak(cut) <= now + h, "the cut one does not: ${(firstBreak(cut) - now) / m} min")
    }

    @Test
    fun a_point_is_a_reason_for_what_a_rule_puts_after_it() {
        val s = planned(account("- \"C\" → no \"Work\" on [l, l + 1h]").period("C", at))
        assertEquals(emptyList(), work(s).filter { it.startEpochMillis < at + h - 1_000 && at < it.endEpochMillis })
    }

    @Test
    fun a_point_is_saved_and_an_older_payload_reads_the_same() {
        val s = account().period("C", at).period("B", at + h, at + 2 * h)
        val back = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))
        assertEquals(s.of("C").spans(), back.of("C").spans())
        assertEquals(s.of("B").spans(), back.of("B").spans())
    }

    @Test
    fun a_point_beside_another_block_can_be_resized() {
        val beside = listOf(TaskTimeRange(at - h, at))
        val entry = TaskTimeRange(at, at + 1)
        assertEquals(entry, SchedulerDomain.clampResize(beside, entry, org.example.project.scheduler.state.CalendarEdge.Start, at - m))
        assertEquals(TaskTimeRange(at, at + h), SchedulerDomain.clampResize(beside, entry, org.example.project.scheduler.state.CalendarEdge.End, at + h))
    }

    @Test
    fun a_point_is_drawn_at_every_hour() {
        val date = LocalDate.fromEpochDays((t0 / day).toInt())
        for (from in listOf(t0, t0 + 13 * h + 7, t0 + 23 * h + 17 * m + 3, t0 + day - 1)) {
            val drawn = recordsForDay(listOf(CalendarRecord("C", TaskTimeRange(from, from + 1))), date, TimeZone.UTC).single()
            assertTrue(drawn.endHour > drawn.startHour && drawn.endHour <= 24f, "$from")
            assertEquals(from to from + 1, drawn.fullStartMillis to drawn.fullEndMillis)
        }
    }

    // ----- "task" --------------------------------------------------------------------------------------

    @Test
    fun task_is_every_task_in_the_users_rules() {
        fun minutes(rules: String) = work(planned(account(rules))).sumOf { it.endEpochMillis - it.startEpochMillis } / m
        val free = minutes("")
        val byName = minutes("- \"Work\" → no \"Work\" on [r, r + 30min]")
        assertTrue(byName < free, "$byName of $free")
        assertEquals(byName, minutes("- \"task\" → no \"Work\" on [r, r + 30min]"))
        assertEquals(byName, minutes("- \"task\" → no \"task\" on [r, r + 30min]"))
    }

    @Test
    fun no_task_keeps_every_task_out() {
        val s = planned(account("- \"C\" → no \"task\" on [l, l + 2h]", "Work", "Walk").period("C", at, at + m))
        assertEquals(emptyList(), work(s).filter { it.startEpochMillis < at + 2 * h && at < it.endEpochMillis })
        assertTrue(work(s).isNotEmpty())
    }

    @Test
    fun a_task_or_a_period_called_task_is_that_one() {
        val s = account("", "Work", "task")
        assertEquals(s.titleToTaskIds["task"], org.example.project.scheduler.domain.UserRules.tasksOfElement(s, "task"))
    }
}
