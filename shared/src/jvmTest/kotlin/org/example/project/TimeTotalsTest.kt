package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PeriodKinds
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
    fun what_is_missing_is_laid_ahead_spread_over_the_free_time_by_the_tasks_in_turn() {
        val s = account()
        val total = TimeTotals.parse("- at least 15h of \"A\" on [2026-12-09 00:00, 2026-12-13 00:00]", tz).getOrThrow()
        val now = at("2026-12-10 00:00")
        // 3 h of Read lived yesterday, 2 h of Write put on the calendar by the user tomorrow, nights of sleep in between.
        val items = buildList {
            add(UserRules.Item("A", at("2026-12-09 09:00"), at("2026-12-09 12:00"), usersEdit = false))
            add(UserRules.Item("A", at("2026-12-11 10:00"), at("2026-12-11 12:00"), usersEdit = true))
            add(UserRules.Item("Gym", at("2026-12-10 08:00"), at("2026-12-10 09:00"), usersEdit = true))
            for (day in 10..12) add(UserRules.Item(PeriodKinds.SLEEP, at("2026-12-$day 00:00"), at("2026-12-$day 08:00"), usersEdit = false))
            // The plan's own run is not counted.
            add(UserRules.Item("A", at("2026-12-10 10:00"), at("2026-12-10 20:00"), usersEdit = false))
        }
        assertEquals(5 * hour, TimeTotals.heldMillis(s, total, items, now))
        val blocks = TimeTotals.blocksFor(s, total, items, now, at("2026-12-20 00:00"))
        assertEquals(10 * hour, blocks.sumOf { it.endMillis - it.startMillis }, "15 h less the 5 held")
        val a = UserRules.tasksOfElement(s, "A").toSet()
        assertTrue(blocks.all { it.taskId in a })
        assertEquals(a, blocks.map { it.taskId }.toSet(), "the tasks of A in turn")
        for (b in blocks) {
            assertTrue(b.startMillis >= now && b.endMillis <= at("2026-12-13 00:00"))
            for (day in 10..12) assertTrue(b.endMillis <= at("2026-12-$day 00:00") || b.startMillis >= at("2026-12-$day 08:00"), "not in a night: $b")
            assertTrue(b.endMillis <= at("2026-12-10 08:00") || b.startMillis >= at("2026-12-10 09:00"), "not over the user's Gym")
            assertTrue(b.endMillis <= at("2026-12-11 10:00") || b.startMillis >= at("2026-12-11 12:00"), "not over the user's Write")
        }
        assertTrue(blocks.any { it.startMillis >= at("2026-12-12 08:00") }, "spread to the last day, not all at once")
    }

    @Test
    fun a_total_over_a_task_with_sub_tasks_counts_and_lays_its_sub_tree() {
        val s = account()
        val leaves = listOf("Read", "Write", "Gym").map { s.titleToTaskIds[it]!!.single() }
        val tree = s.tasks.values.filter { t -> t.id !in leaves && org.example.project.scheduler.domain.SchedulerDomain.structuralSubtreeTaskIds(s, t.id).containsAll(leaves) }
            .minBy { org.example.project.scheduler.domain.SchedulerDomain.structuralSubtreeTaskIds(s, it.id).size }
        val total = TimeTotals.parse("- at least 3h of \"${tree.title}\" on [2026-12-09 00:00, 2026-12-13 00:00]", tz).getOrThrow()
        // Only a leaf is ever on the line: an hour of Gym lived is an hour of the tree's.
        val items = listOf(UserRules.Item("Gym", at("2026-12-09 09:00"), at("2026-12-09 10:00"), usersEdit = false))
        assertEquals(hour, TimeTotals.heldMillis(s, total, items, at("2026-12-10 00:00")))
        val blocks = TimeTotals.blocksFor(s, total, items, at("2026-12-10 00:00"), at("2026-12-20 00:00"))
        assertEquals(2 * hour, blocks.sumOf { it.endMillis - it.startMillis })
        assertTrue(blocks.none { it.taskId == tree.id }, "the parent itself is never laid")
    }

    @Test
    fun what_is_already_held_lays_nothing() {
        val s = account()
        val total = TimeTotals.parse("- at least 2h of \"A\" on [2026-12-09 00:00, 2026-12-13 00:00]", tz).getOrThrow()
        val items = listOf(UserRules.Item("Read", at("2026-12-09 09:00"), at("2026-12-09 12:00"), usersEdit = false))
        val held = TimeTotals.parse("- at least 2h of \"Read\" on [2026-12-09 00:00, 2026-12-13 00:00]", tz).getOrThrow()
        assertEquals(emptyList(), TimeTotals.blocksFor(s, held, items, at("2026-12-10 00:00"), at("2026-12-20 00:00")))
        assertEquals(2 * hour, TimeTotals.blocksFor(s, total, emptyList(), at("2026-12-10 00:00"), at("2026-12-20 00:00")).sumOf { it.endMillis - it.startMillis })
    }

    @Test
    fun the_rules_outputs_carry_the_blocks_and_the_form_writes_one_line() {
        var s = account()
        val line = TimeTotals.lineOf(4 * hour, listOf("A"), at("2026-12-10 00:00"), at("2026-12-11 00:00"), tz)
        s = r(s, SchedulerIntent.SetUserRules(line))
        assertEquals(line + "\n", s.userRules)
        val out = UserRules.outputs(s, emptyList(), at("2026-12-10 00:00"), at("2026-12-12 00:00"), 0)
        assertEquals(4 * hour, out.blocks.sumOf { it.endMillis - it.startMillis })
        // A refused line leaves the rules as they were, and says why.
        val refused = r(s, SchedulerIntent.SetUserRules(s.userRules + "- at least 30h of \"A\" on [2026-12-10 00:00, 2026-12-11 00:00]"))
        assertEquals(s.userRules, refused.userRules)
        assertNotNull(refused.categoryRuleError)
    }

    @Test
    fun the_form_stands_with_how_long_a_task_takes_and_with_a_category() {
        val length = SearchDomain.TASK_ACTION_CATEGORIES.single { it.title == "How long it takes" }.actions
        assertTrue(SearchDomain.AddedAction.TaskTimeTotal in length)
        assertEquals(SearchDomain.Kind.Category, SearchDomain.AddedAction.CategoryTimeTotal.section)
        assertEquals(TaskId::class, UserRules.tasksOfElement(account(), "A").first()::class)
    }
}
