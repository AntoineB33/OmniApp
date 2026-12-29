package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-10-07: *"When the user right-clicks on the calendar, clicks 'add...', opens the Search configurations
 * window, there must be a filter for three states: what can be added without removing anything where the user
 * right-clicked, what can be added, or no filter."* ([SearchDomain.CalendarAddFilter])
 */
class CalendarAddFilterTest {
    private val HOUR = 3_600_000L
    // Ahead of the real clock: where a period laid by hand trims the panels it refuses.
    private val DAY = 4_000_000_000_000L / (24 * HOUR) * (24 * HOUR)

    private fun at(hour: Double) = DAY + (hour * HOUR).toLong()

    /** Two tasks of one category sub-list, which keeps them apart (user 2026-12-28), "Work" with a panel 10–11. */
    private fun state(): Triple<SchedulerState, TaskId, TaskId> {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), "Read"))
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false)
        val work = s.tasks.values.single { it.title == "Work" }.id
        val read = s.tasks.values.single { it.title == "Read" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(work, "Work", at(10.0), at(11.0), PanelPins(existence = true)))
        return Triple(org.example.project.scheduler.domain.SiblingsAsSubLists.of(s), work, read)
    }

    private val kinds = setOf(SearchDomain.Kind.Task, SearchDomain.Kind.RestrictivePeriod)

    private fun keys(s: SchedulerState, filter: SearchDomain.CalendarAddFilter, hour: Double): Set<String> = keysAt(s, filter, at(hour), at(0.0))

    private fun keysAt(s: SchedulerState, filter: SearchDomain.CalendarAddFilter, millis: Long, now: Long): Set<String> =
        SearchDomain.results(
            s, kinds, "", filters = SearchDomain.Filters(calendarAddAtMillis = millis).withCalendarAddFilter(filter), nowMillis = now,
        ).mapTo(HashSet()) { SearchDomain.keyOf(it) }

    /** "relaxing without screen": it refuses the task, as "no screen" did, which no list offers any more. */
    private val beforeBed = SearchDomain.Kind.RestrictivePeriod.name + "/" + PeriodKinds.BEFORE_BED

    @Test
    fun the_three_states() {
        val (s, _, read) = state()
        val everything = keys(s, SearchDomain.CalendarAddFilter.None, 10.0)
        val addable = keys(s, SearchDomain.CalendarAddFilter.Addable, 10.0)
        val keeping = keys(s, SearchDomain.CalendarAddFilter.KeepingEverything, 10.0)

        assertTrue(everything.containsAll(addable) && addable.containsAll(keeping), "each state keeps a part of the one before")
        assertTrue(beforeBed in addable, "a period can be added over the task's panel…")
        assertFalse(beforeBed in keeping, "…but it removes that panel: the period refuses the task")
        // docs/scheduler_input_requirements.md (2026-10-10): a task's panel positioned over another task's hides it
        // (until then the two shared the width, so adding one removed nothing).
        assertFalse(SearchDomain.taskKey(read) in keeping, "another task's panel put over it takes it off the timeline")
        assertTrue(SearchDomain.taskKey(read) in addable)
        // Where nothing stands, everything that can be added removes nothing.
        assertEquals(keys(s, SearchDomain.CalendarAddFilter.Addable, 14.0), keys(s, SearchDomain.CalendarAddFilter.KeepingEverything, 14.0))
    }

    @Test
    fun what_is_removed_is_asked_of_the_add_itself() {
        val (s, work, _) = state()
        val rows = SearchDomain.results(s, kinds, "")
        val period = rows.single { SearchDomain.keyOf(it) == beforeBed }
        fun keeps(from: Double, to: Double) =
            SearchDomain.calendarAddKeepsEverything(SearchDomain.calendarAddSurroundings(s, at(from), at(to)), period, at(from), at(to))

        assertFalse(keeps(10.0, 11.0))
        assertFalse(keeps(10.5, 11.5), "half of the panel is removed")
        assertTrue(keeps(11.0, 12.0), "beside it, nothing is")
        // Exactly what the add does: the reducer trims the panel where the filter says something is removed.
        val added = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.BEFORE_BED, at(10.5), at(11.5)))
        assertEquals(listOf(at(10.0) to at(10.5)), added.panels.filter { it.taskId == work }.map { it.startEpochMillis to it.endEpochMillis })
    }

    /**
     * Anomaly 2026-10-07 (the second): "add…" on a Sleep period, only tasks checked, the filter on "Can be added" —
     * the list held the creation row alone. The user: *"all the schedulable tasks (those without children, except the
     * root) must appear in the result list. If the filter was 'can be added without removing anything', then the
     * result list would only show the task creation element, since the current configurations don't allow any task
     * during a sleep period."*
     *
     * And the first, 03:14 at the screen inside the schedule's Sleep window: the stored window covers the whole night,
     * the calendar draws it cut where the line crossed it at a screen, and that drawn reading is the one the stricter
     * state takes.
     */
    @Test
    fun a_period_that_refuses_a_task_keeps_it_out_of_the_stricter_state_only() {
        val (s0, work, read) = state()
        val night = org.example.project.scheduler.model.TaskPanel("sleep/1", null, "Sleep", at(0.0), at(7.5), sleep = true)
        val s = s0.copy(panels = s0.panels + night)
        val tasks = setOf(SearchDomain.taskKey(work), SearchDomain.taskKey(read))
        fun tasksOf(filter: SearchDomain.CalendarAddFilter, hour: Double) = keys(s, filter, hour).filterTo(HashSet()) { it in tasks }
        try {
            // "Can be added": every schedulable task, in the Sleep period as anywhere.
            assertEquals(tasks, tasksOf(SearchDomain.CalendarAddFilter.Addable, 3.0))
            assertEquals(tasksOf(SearchDomain.CalendarAddFilter.Addable, 14.0), tasksOf(SearchDomain.CalendarAddFilter.Addable, 3.0))
            // "Without removing anything": none — no task runs during sleep.
            assertEquals(emptySet(), tasksOf(SearchDomain.CalendarAddFilter.KeepingEverything, 3.0))

            // The calendar draws the window from 04:00 on: the line crossed the rest at a screen.
            SearchDomain.drawnPeriodKindsAt = { t -> if (t >= at(4.0) && t < at(7.5)) setOf(PeriodKinds.SLEEP) else emptySet() }
            assertEquals(tasks, tasksOf(SearchDomain.CalendarAddFilter.Addable, 5.0))
            assertTrue(SearchDomain.taskKey(read) in keys(s, SearchDomain.CalendarAddFilter.KeepingEverything, 3.0), "where it gave way, a task removes nothing")
            assertEquals(emptySet(), tasksOf(SearchDomain.CalendarAddFilter.KeepingEverything, 5.0), "where it still stands, it would")
        } finally {
            SearchDomain.drawnPeriodKindsAt = { null }
        }
    }

    /**
     * docs/scheduler/calendar requirements.md, § *Width sharing* and the removals: a block put over the work done of another
     * task takes its place, the work staying hidden under it — so adding it there removes something, though the record is
     * no block of the calendar's panels.
     */
    @Test
    fun a_task_put_over_the_work_done_of_another_would_remove_it() {
        val (s0, work, read) = state()
        // Work done: behind the real clock, which the add reads.
        val day = 1_700_000_000_000L / (24 * HOUR) * (24 * HOUR)
        val done = org.example.project.scheduler.model.TaskTimeRange(day + 8 * HOUR, day + 9 * HOUR)
        val s = s0.copy(tasks = s0.tasks + (read to s0.tasks.getValue(read).copy(record = listOf(done))))
        fun tasksOf(filter: SearchDomain.CalendarAddFilter, hour: Double) =
            keysAt(s, filter, day + (hour * HOUR).toLong(), day + 20 * HOUR).filterTo(HashSet()) { it.startsWith(SearchDomain.Kind.Task.name + "/") }
        assertTrue(SearchDomain.taskKey(work) in tasksOf(SearchDomain.CalendarAddFilter.Addable, 8.25))
        assertFalse(SearchDomain.taskKey(work) in tasksOf(SearchDomain.CalendarAddFilter.KeepingEverything, 8.25), "Read's work would be hidden")
        assertTrue(SearchDomain.taskKey(work) in tasksOf(SearchDomain.CalendarAddFilter.KeepingEverything, 12.0), "nothing stands there")
    }

    /** Persisted-view compatibility: the new field has a default, and a configuration written before it still reads. */
    @Test
    fun the_state_round_trips_and_a_configuration_written_before_it_keeps_whatever_can_be_added() {
        val strict = SearchDomain.calendarAddConfig(at(10.0)).let { it.copy(filters = it.filters.withCalendarAddFilter(SearchDomain.CalendarAddFilter.KeepingEverything)) }
        assertEquals(SearchDomain.CalendarAddFilter.KeepingEverything, assertNotNull(SearchDomain.Config.decode(strict.encode())).filters.calendarAddFilter)

        val before = SearchDomain.calendarAddConfig(at(10.0)).encode()
        assertFalse("calendarAddKeeping" in before, "the previous shape: no such field")
        assertEquals(SearchDomain.CalendarAddFilter.Addable, assertNotNull(SearchDomain.Config.decode(before)).filters.calendarAddFilter)
        assertEquals(SearchDomain.CalendarAddFilter.None, SearchDomain.Filters().calendarAddFilter)
    }
}
