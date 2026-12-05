package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-05, a new user's walk (`docs/new-user-walks.md` § *Two tasks at the right-click, a third an hour later*):
 * *"Add two tasks on the calendar on the position of the right-click of the user, and a third 1h after this position, all
 * lasting 30 minutes."* Right-click › hover **add…** › **New task** (a root row) › in "Add to the calendar": **new tasks**
 * 2, ends **30 minutes** after the start › **Add 2**. Then the start an hour later, new tasks 1 › **Add**.
 *
 * Before: the "New task" row laid nothing ("Add" stayed grey, "Add to the calendar" was not even listed for it alone),
 * and two tasks laid by one "Add" at one place left ONE on the calendar — the second hid the first.
 */
class CalendarAddNewTasksWalkTest {
    private val tz = TimeZone.UTC
    private val now = 4_000_000_000_000L
    private val at = now + 3 * 3_600_000L
    private val half = 30 * 60_000L

    private fun newTaskRow(s: SchedulerState, atMillis: Long): SearchDomain.Result {
        val c = SearchDomain.calendarAddConfig(atMillis)
        val rows = SearchDomain.results(s, c.kinds, "", filters = c.filters, sorts = c.sorts, nowMillis = now)
        val tree = assertNotNull(SearchDomain.navigationTreeOf(s, rows), "add… opens as a tree")
        // At the root while the account has no task, else first under "Tasks" after the trees (user 2026-12-05).
        val reach = tree.roots + tree.rowsOf[SearchDomain.typeNodeKey(Kind.Task)].orEmpty()
        return reach.first { it.kind == Kind.Creation && (it as SearchDomain.ItemResult).id == Kind.Task.name }
    }

    private fun shown(s: SchedulerState) =
        s.panels.filter { !it.auto && it.taskId != null }.map { (it.startEpochMillis - at) / 60_000L to (it.endEpochMillis - at) / 60_000L }
            .sortedWith(compareBy({ it.first }, { it.second }))

    @Test
    fun two_new_tasks_at_the_right_click_and_a_third_an_hour_later() {
        var s = SchedulerState.empty()
        val row = newTaskRow(s, at)
        val added = listOf(row)
        // "Add to the calendar" is listed for the "New task" row alone.
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        assertTrue(sections.any { SearchDomain.AddedAction.PlaceOnCalendar in it.second }, "Add to the calendar is offered: $sections")

        val two = SearchDomain.calendarDrafts(s, added, at, tz, endMillis = at + half, newTasks = 2)
        assertEquals(2, two.size, "\"Add 2\"")
        val tasksBefore = s.tasks.size
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddCalendarElements(two))
        assertEquals(tasksBefore + 2, s.tasks.size, "two new tasks")
        assertEquals(2, s.tasks.values.map { it.title }.filter { it.startsWith("New task") }.distinct().size, "each its own name")
        assertEquals(listOf(0L to 30L, 0L to 30L), shown(s), "both stand there, side by side")

        // The third: the start an hour later.
        val third = SearchDomain.calendarDrafts(s, listOf(newTaskRow(s, at + 3_600_000L)), at + 3_600_000L, tz, endMillis = at + 3_600_000L + half)
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddCalendarElements(third))
        assertEquals(listOf(0L to 30L, 0L to 30L, 60L to 90L), shown(s))
    }

    /** Laid by two separate "Add"s, the later still hides the earlier: the user's own rule (Shift / Overlap Mode shares). */
    @Test
    fun a_task_laid_by_a_later_add_still_hides_what_was_there() {
        var s = SchedulerState.empty()
        repeat(2) {
            val drafts = SearchDomain.calendarDrafts(s, listOf(newTaskRow(s, at)), at, tz, endMillis = at + half)
            s = SchedulerReducer.reduce(s, SchedulerIntent.AddCalendarElements(drafts))
        }
        assertEquals(listOf(0L to 30L), shown(s))
    }

    /** Persisted-DB compatibility: a configuration written before the count loads with one; a stated count is kept. */
    @Test
    fun the_count_is_kept_and_an_older_configuration_loads_with_one() {
        val older = SearchDomain.Config().encode()
        assertFalse("placeNewTasks" in older, "none written at its default: the shape before it")
        assertEquals(1, SearchDomain.Config.decode(older)!!.placement.newTasks)
        val kept = SearchDomain.Config(placement = SearchDomain.Placement(newTasks = 3))
        assertEquals(kept, SearchDomain.Config.decode(kept.encode()))
    }
}
