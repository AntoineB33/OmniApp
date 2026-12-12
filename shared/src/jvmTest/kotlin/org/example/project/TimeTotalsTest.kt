package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone

import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TaskTreesAsTasks
import org.example.project.scheduler.domain.TimeTotals
import org.example.project.scheduler.domain.UserRules
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-09: *"The user can customize as much as they want the optimization goals and the constraints of the
 * scheduler … a set of tasks must appear at least 15h in a specific time interval."* [TimeTotals], `docs/user-rules.md`.
 */
class TimeTotalsTest {
    private val tz = TimeZone.UTC
    private val hour = 3_600_000L
    private val realClock = SchedulerReducer.clock

    /** The rules are checked against the reducer's clock: fixed, or the dates written here pass (2026-12-12: they did). */
    @kotlin.test.BeforeTest
    fun fixTheClock() {
        SchedulerReducer.clock = object : org.example.project.time.AppClock { override fun nowMillis() = at("2026-12-10 00:00") }
    }

    @kotlin.test.AfterTest
    fun giveTheClockBack() {
        SchedulerReducer.clock = realClock
    }
    private fun at(text: String) = TimeTotals.parseInstant(text, tz)!!

    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    /** A tree with two leaves "Read" and "Write" carrying the category A, and "Gym" which does not. */
    private fun account(): SchedulerState {
        var s = TaskTreesAsTasks.seeded(SchedulerState.empty(), "tree-2026-12-09")
        val treeCell = s.lists[s.rootListId]!!.cellIds.first { s.cells[it]?.taskId != null }
        for (title in listOf("Read", "Write", "Gym")) {
            s = r(s, SchedulerIntent.AddSubTask(treeCell))
            s = r(r(s, SchedulerIntent.UpdateEditText(title)), SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
        }
        for (title in listOf("Read", "Write")) {
            val id = s.titleToTaskIds[title]!!.single()
            s = SearchDomain.addedIntents(s, SearchDomain.resolve(s, listOf("Task/" + id.value)), SearchDomain.AddedCommand.NewTaskCategory("A"), 0L)
                .fold(s, ::r)
        }
        return s
    }

    @Test
    fun a_total_reads_and_reads_back() {
        val line = TimeTotals.lineOf(15 * hour, listOf("A"), at("2026-12-09 14:00"), at("2026-12-12 18:00"), tz)
        assertEquals("- at least 15h of \"A\" on [2026-12-09 14:00, 2026-12-12 18:00]", line)
        val total = TimeTotals.parse(line, tz).getOrThrow()
        assertEquals(15 * hour, total.amountMillis)
        assertEquals(listOf("A"), total.elements)
        assertEquals(90 * 60_000L, TimeTotals.parseDuration("1h30min"))
        assertEquals(listOf("Gym", "Run"), TimeTotals.parse("- at least 2h of \"Gym\" or \"Run\" on [2026-12-10 00:00, 2026-12-11 00:00]", tz).getOrThrow().elements)
    }

    @Test
    fun a_total_no_line_can_meet_is_refused_and_one_that_can_is_taken() {
        val s = account()
        assertNull(UserRules.check(s, "- at least 15h of \"A\" on [2026-12-09 14:00, 2026-12-12 18:00]"))
        assertNotNull(UserRules.check(s, "- at least 15h of \"A\" on [2026-12-09 14:00, 2026-12-09 20:00]"), "more than the stretch holds")
        assertNotNull(UserRules.check(s, "- at least 15h of \"Nobody\" on [2026-12-09 14:00, 2026-12-12 18:00]"), "no such element")
        assertNotNull(UserRules.check(s, "- at least 15 hours of \"A\" on [2026-12-09 14:00, 2026-12-12 18:00]"), "not a duration")
        // With the formal rules beside it, both are read.
        assertNull(UserRules.check(s, "- at least 15h of \"A\" on [2026-12-09 14:00, 2026-12-12 18:00]\n- \"Gym\" → \"Read\" on [l, l + 1h]"))
    }

    @Test
    fun a_total_is_a_constraint_of_the_plan_over_its_leaves() {
        val s = r(account(), SchedulerIntent.SetUserRules("- at least 15h of \"A\" on [2026-12-09 00:00, 2026-12-13 00:00]"))
        val q = TimeTotals.quantitiesOf(s, at("2026-12-10 00:00"), tz).single()
        assertEquals(UserRules.tasksOfElement(s, "A").toSet(), q.members, "Read and Write")
        assertEquals(15 * hour, q.amountMillis)
        assertEquals(at("2026-12-10 00:00"), q.countFromMillis, "counted from the now-line")
        assertEquals(0L, q.servedMillis, "nothing lived yet")
        // Past its end it is kept already: it constrains nothing, and still raises its tasks' target over the past stretch.
        assertTrue(TimeTotals.quantitiesOf(s, at("2026-12-14 00:00"), tz).single().toMillis < at("2026-12-14 00:00"))
        assertEquals(emptyList(), TimeTotals.quantitiesOf(s, at("2027-04-01 00:00"), tz), "past the lookback: gone")
        // The rules lay no block for it any more: the search keeps it.
        assertEquals(emptyList(), UserRules.outputs(s, emptyList(), at("2026-12-10 00:00"), at("2026-12-12 00:00"), 0).blocks)
    }

    @Test
    fun a_total_over_a_task_with_sub_tasks_is_over_its_leaves() {
        val s = account()
        val leaves = listOf("Read", "Write", "Gym").map { s.titleToTaskIds[it]!!.single() }
        val tree = s.tasks.values.filter { t -> t.id !in leaves && org.example.project.scheduler.domain.SchedulerDomain.structuralSubtreeTaskIds(s, t.id).containsAll(leaves) }
            .minBy { org.example.project.scheduler.domain.SchedulerDomain.structuralSubtreeTaskIds(s, it.id).size }
        val ruled = r(s, SchedulerIntent.SetUserRules("- at least 3h of \"${tree.title}\" on [2026-12-09 00:00, 2026-12-13 00:00]"))
        val q = TimeTotals.quantitiesOf(ruled, at("2026-12-10 00:00"), tz).single()
        assertEquals(leaves.toSet(), q.members, "only a leaf is ever on the line: the parent is not one of them")
    }

    @Test
    fun a_total_that_can_no_longer_be_met_is_refused_when_added() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
        val s = account()
        val now = at("2026-12-10 23:00")
        // One hour left of the stretch, five asked, nothing lived.
        assertNotNull(UserRules.check(s, "- at least 5h of \"A\" on [2026-12-10 00:00, 2026-12-11 00:00]", now))
        assertNull(UserRules.check(s, "- at least 1h of \"A\" on [2026-12-10 00:00, 2026-12-11 00:00]", now))
        // Already in the rules, time made it impossible: kept, the plan gives it what it can.
        val kept = "- at least 5h of \"A\" on [2026-12-10 00:00, 2026-12-11 00:00]\n"
        assertNull(UserRules.check(s.copy(userRules = kept), kept + "- \"Gym\" → \"Read\" on [l, l + 1h]", now))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    @Test
    fun a_total_is_refused_against_when_its_tasks_may_run_not_the_wall_clock() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            // Asleep 23:00 → 07:30: 8 h 30 of wall time, none of it where a task may run.
            val s = account().copy(sleep = org.example.project.scheduler.model.SleepSchedule())
            val now = at("2026-12-10 20:00")
            assertNotNull(UserRules.check(s, "- at least 3h of \"A\" on [2026-12-10 23:00, 2026-12-11 07:30]", now), "the night holds no time for A")
            assertNull(UserRules.check(s, "- at least 3h of \"A\" on [2026-12-11 08:00, 2026-12-11 12:00]", now))
            // The plan's own reading: nothing of the night, the whole morning.
            val ruled = s.copy(userRules = "- at least 3h of \"A\" on [2026-12-10 23:00, 2026-12-11 07:30]\n- at least 3h of \"A\" on [2026-12-11 08:00, 2026-12-11 12:00]\n")
            val most = org.example.project.scheduler.domain.SchedulerDomain.quantityMost(ruled, now, tz).map { it.second }
            assertTrue(most[0] < hour, "night: ${most[0] / 60_000} min")
            assertTrue(most[1] >= 3 * hour, "morning: ${most[1] / 60_000} min")
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    @Test
    fun the_form_writes_one_line_and_a_refused_one_changes_nothing() {
        // At the start of the day the line names: read at the real time, its 4 h no longer fit in the evening.
        val clock = SchedulerReducer.clock
        SchedulerReducer.clock = object : org.example.project.time.AppClock { override fun nowMillis() = at("2026-12-10 00:00") }
        try {
            var s = account()
            val line = TimeTotals.lineOf(4 * hour, listOf("A"), at("2026-12-10 00:00"), at("2026-12-11 00:00"), tz)
            s = r(s, SchedulerIntent.SetUserRules(line))
            assertEquals(line + "\n", s.userRules)
            val refused = r(s, SchedulerIntent.SetUserRules(s.userRules + "- at least 30h of \"A\" on [2026-12-10 00:00, 2026-12-11 00:00]"))
            assertEquals(s.userRules, refused.userRules)
            assertNotNull(refused.categoryRuleError)
        } finally {
            SchedulerReducer.clock = clock
        }
    }

    @Test
    fun the_form_stands_with_how_long_a_task_takes_and_with_a_category() {
        val length = SearchDomain.TASK_ACTION_CATEGORIES.single { it.title == "How long it takes" }.actions
        assertTrue(SearchDomain.AddedAction.TaskTimeTotal in length)
        assertEquals(SearchDomain.Kind.Category, SearchDomain.AddedAction.CategoryTimeTotal.section)
        assertEquals(TaskId::class, UserRules.tasksOfElement(account(), "A").first()::class)
    }
}
