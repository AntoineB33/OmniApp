package org.example.project.spec

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.CalendarElements
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"The line is computed from all the user's edits, kept in the order they were
 * made … Where edits contradict each other, directly or through the rules, the newer one wins. An older edit gives way only
 * where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies again."* — asked of the
 * edits that restate a block already there: moved, an edge dragged, given a percentage or another kind, alone or drawn as one
 * with others of its task.
 */
class NewestEditTest {
    private val h = 3_600_000L
    private val day = 24 * h
    private val t0 = 1_900_800_000_000L / day * day
    private val pin = PanelPins(existence = true)

    @BeforeTest
    fun atMidnight() {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = t0 }
    }

    @AfterTest
    fun back() {
        SchedulerReducer.clock = org.example.project.time.SystemAppClock
        SchedulerReducer.releaseEngineSeams()
    }

    private fun account(): SchedulerState {
        var s = SchedulerState.empty().copy(
            sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = emptyList(), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar,
        )
        for ((i, title) in listOf("Read", "Write", "Cook").withIndex()) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        return s
    }

    private fun SchedulerState.task(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.add(title: String, from: Long, to: Long, share: Boolean = false) =
        SchedulerReducer.reduce(this, SchedulerIntent.AddTaskPanel(task(title), title, t0 + from * h, t0 + to * h, pin)).let { s ->
            if (!share) s
            else s.panels.last { it.taskId == s.task(title) }.let { p ->
                SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, p.startEpochMillis, p.endEpochMillis, pin, allowOverlap = true))
            }
        }

    private fun SchedulerState.on(title: String) =
        SchedulerDomain.mergeOccupied(panels.filter { it.taskId == task(title) }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
            .map { (it.startEpochMillis - t0) / h to (it.endEpochMillis - t0) / h }

    private fun SchedulerState.off(title: String) = SchedulerReducer.reduce(this, SchedulerIntent.RemoveTaskPanels(panels.filter { it.taskId == task(title) }.map { it.id }))

    /** The block of [title] drawn from [from], released on [to] as the calendar releases it. */
    private fun SchedulerState.drag(title: String, from: Long, to: Pair<Long, Long>): SchedulerState {
        val drawn = SchedulerDomain.groupSameTaskPanelsForDisplay(panels.filter { !it.auto }).first { it.first().taskId == task(title) && it.first().startEpochMillis == t0 + from * h }
        val move =
            if (drawn.size > 1) SchedulerIntent.ReplaceTaskPanels(drawn.map { it.id }, task(title), title, t0 + to.first * h, t0 + to.second * h, pin)
            else SchedulerIntent.UpdateTaskPanel(drawn.single().id, task(title), title, t0 + to.first * h, t0 + to.second * h, pin)
        return SchedulerReducer.reduce(this, SchedulerIntent.DragBlock(move, listOf(TaskTimeRange(drawn.minOf { it.startEpochMillis }, drawn.maxOf { it.endEpochMillis }))))
    }

    @Test
    fun a_block_drawn_as_one_of_two_goes_over_a_newer_one() {
        val s = account().add("Read", 10, 11).add("Read", 11, 12).add("Write", 14, 16)
        val over = s.drag("Read", 10, 14L to 16L)
        assertEquals(listOf(14L to 16L), over.on("Read"), "the block dragged last is not on the line")
        assertEquals(emptyList(), over.on("Write"))
        // Moved on, what it stood over applies again.
        assertEquals(listOf(14L to 16L), over.drag("Read", 14, 18L to 20L).on("Write"))
        // One gesture, one unit.
        val undone = SchedulerReducer.reduce(over, SchedulerIntent.Undo)
        assertEquals(s.panels, undone.panels)
        assertEquals(s.hiddenPanels, undone.hiddenPanels)
    }

    @Test
    fun what_a_newer_block_hides_of_a_block_drawn_as_one_goes_along() {
        val s = account().add("Read", 10, 11).add("Read", 11, 14).add("Write", 13, 15)
        assertEquals(listOf(10L to 13L), s.on("Read"))
        val away = s.drag("Read", 10, 20L to 23L)
        assertEquals(listOf(20L to 24L), away.on("Read"), "the block is not whole where it was put")
        assertEquals(listOf(20L to 24L), away.off("Write").on("Read"), "a part of the block was left where it no longer is")
        // As one held alone is.
        val alone = account().add("Read", 10, 14).add("Write", 13, 15).drag("Read", 10, 20L to 23L)
        assertEquals(listOf(20L to 24L), alone.on("Read"))
        assertEquals(listOf(20L to 24L), alone.off("Write").on("Read"))
    }

    @Test
    fun an_edge_dragged_leaves_a_newer_block_whole() {
        for (two in listOf(false, true)) {
            val s = (if (two) account().add("Read", 10, 11).add("Read", 11, 14) else account().add("Read", 10, 14)).add("Write", 13, 15)
            for ((to, shown) in listOf((10L to 12L) to (10L to 12L), (9L to 13L) to (9L to 13L))) {
                val resized = s.drag("Read", 10, to)
                assertEquals(listOf(13L to 15L), resized.on("Write"), "an edge dragged to $to cut a block that is newer")
                assertEquals(listOf(shown), resized.on("Read"))
                // What Write hides is an older edit: it applies again once Write is gone.
                val expected = if (to.second == 13L) listOf(9L to 14L) else listOf(10L to 12L, 13L to 14L)
                assertEquals(expected, resized.off("Write").on("Read"))
            }
            // Dragged over Write, it is the newest there.
            val grown = s.drag("Read", 10, 10L to 14L)
            assertEquals(listOf(10L to 14L), grown.on("Read"))
            assertEquals(listOf(14L to 15L), grown.on("Write"))
        }
    }

    @Test
    fun the_part_a_newer_block_hides_is_no_part_of_the_block_an_edge_was_dragged_of() {
        val s = account().add("Read", 10, 14).add("Write", 13, 15).drag("Read", 10, 10L to 12L)
        val away = s.drag("Read", 10, 20L to 22L)
        assertEquals(listOf(20L to 22L), away.on("Read"), "a block two hours long came out longer")
        assertEquals(listOf(13L to 15L), away.on("Write"))
    }

    @Test
    fun a_block_drawn_as_one_that_loses_its_end_keeps_the_rest_of_it() {
        val s = account().add("Read", 10, 11).add("Read", 11, 12).add("Read", 12, 14)
        val shorter = s.drag("Read", 10, 10L to 11L)
        assertEquals(listOf(10L to 11L), shorter.on("Read"))
        assertEquals(listOf(9L to 14L), s.drag("Read", 10, 9L to 14L).on("Read"))
        assertEquals(listOf(12L to 15L), s.drag("Read", 10, 12L to 15L).on("Read"))
        // (put elsewhere and made longer by the edit window: one gesture still)
        val put = SchedulerReducer.reduce(s, SchedulerIntent.ReplaceTaskPanels(s.panels.map { it.id }, s.task("Read"), "Read", t0 + 30 * h, t0 + 36 * h, pin))
        assertEquals(listOf(30L to 36L), put.on("Read"))
    }

    @Test
    fun each_interval_drawn_as_one_keeps_its_category() {
        var s = SchedulerReducer.reduce(account(), SchedulerIntent.CreateCategory("Exam")).add("Read", 10, 11).add("Read", 11, 12)
        val exam = s.categories.first { it.title == "Exam" }.id
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetPanelsCategory(listOf(s.panels.first { it.startEpochMillis == t0 + 11 * h }.id), exam, on = true))
        val moved = s.drag("Read", 10, 20L to 22L)
        assertEquals(listOf(21L), moved.panels.filter { exam in it.categoryIds }.map { (it.startEpochMillis - t0) / h })
        assertEquals(listOf(20L to 22L), moved.on("Read"))
    }

    @Test
    fun an_occurrence_drawn_as_one_with_a_block_leaves_its_pattern_alone() {
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        var s = account().add("Read", 10, 11)
        val base = s.panels.single()
        s = SchedulerReducer.reduce(s, SchedulerIntent.UpdateTaskPanel(base.id, base.taskId, base.title, base.startEpochMillis, base.endEpochMillis, pin, repeatEveryDays = 1))
        val pattern = s.panels.single { it.repeat != null }
        val second = assertNotNull(PanelRepeats.occurrence(pattern, 1, tz))
        val from = (second.endEpochMillis - t0) / h
        s = s.add("Read", from, from + 1)
        val beside = s.panels.single { it.repeat == null }
        val moved =
            SchedulerReducer.reduce(
                s, SchedulerIntent.ReplaceTaskPanels(listOf(second.id, beside.id), s.task("Read"), "Read", second.startEpochMillis + 3 * h, beside.endEpochMillis + 3 * h, pin),
            )
        assertEquals(setOf(1L), moved.panels.single { it.repeat != null }.repeat?.skipped, "the occurrence is still where the pattern has it")
        assertEquals(pattern.startEpochMillis, moved.panels.single { it.repeat != null }.startEpochMillis)
        assertEquals(listOf(from + 2 to from + 4), moved.copy(panels = moved.panels.filter { it.repeat == null }).on("Read"))
        // The first occurrence is one as any other (user rule 2026-10-10: *"leaving the rest of the pattern intact"*): held with a
        // block, it alone goes along.
        val first = SchedulerReducer.reduce(account().add("Read", 10, 11), SchedulerIntent.UpdateTaskPanel(base.id, base.taskId, base.title, base.startEpochMillis, base.endEpochMillis, pin, repeatEveryDays = 1)).add("Read", 11, 12)
        val both = first.drag("Read", 10, 14L to 16L)
        val still = assertNotNull(PanelRepeats.patternOf(both, base.id), "the pattern is gone")
        assertEquals(t0 + 10 * h, still.startEpochMillis)
        assertEquals(setOf(0L), still.repeat?.skipped)
        assertEquals(listOf(14L to 16L), both.on("Read"), "the first occurrence is where it was dragged, and nowhere else")
    }

    @Test
    fun a_period_made_another_kind_is_the_newest_edit() {
        var s = SchedulerReducer.reduce(account(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_COMPUTER_UNLOCKED, t0 + 10 * h, t0 + 12 * h)).add("Read", 10, 12)
        assertEquals(listOf(10L to 12L), s.on("Read"))
        val period = s.panels.single { it.isRestrictivePeriod }
        s = SchedulerReducer.reduce(
            s,
            SchedulerIntent.AddCalendarElements(
                listOf(
                    CalendarElements.Draft(
                        kind = CalendarElements.Kind.RestrictivePeriod, startMillis = period.startEpochMillis, endMillis = period.endEpochMillis,
                        existingId = period.id, periodKind = PeriodKinds.NO_SCREEN,
                    ),
                ),
            ),
        )
        assertEquals(listOf(period.id), s.panels.filter { it.restrictiveKind == PeriodKinds.NO_SCREEN }.map { it.id }, "the period the user just changed is not there")
        assertEquals(emptyList(), s.on("Read"), "a task that needs a screen is on a period without one")
    }

    @Test
    fun a_percentage_given_is_the_newest_edit_where_a_rule_reads_it() {
        var s = account().add("Read", 10, 12).add("Write", 10, 12, share = true)
        assertEquals(listOf(10L to 12L), s.on("Read"))
        assertEquals(listOf(10L to 12L), s.on("Write"))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetUserRules("- \"Read\" 80% → no \"Write\""))
        assertEquals(null, s.categoryRuleError)
        // (each has its part of the width the calendar draws, half of it: the rule says nothing of that)
        assertEquals(listOf(10L to 12L), s.on("Read"))
        assertEquals(listOf(10L to 12L), s.on("Write"))
        s = s.copy(focusedWindow = HistoryWindow.Calendar).at("Read", 0.8)
        assertEquals(listOf(10L to 12L), s.on("Read"), "the block just given its percentage gave way to an older one")
        assertEquals(emptyList(), s.on("Write"))
        s = s.at("Read", 0.5)
        assertEquals(listOf(10L to 12L), s.on("Write"), "Write was not given back once nothing keeps it out")
    }

    private fun SchedulerState.at(title: String, percentage: Double?) =
        SchedulerReducer.reduce(this, SchedulerIntent.SetPanelPresence(panels.filter { it.taskId == task(title) }.associate { it.id to percentage }))

    @Test
    fun a_percentage_moves_nobody() {
        // Cook is under Read, and Write was put beside Read.
        val shared = account().add("Cook", 10, 12).add("Read", 10, 12).add("Write", 10, 12, share = true)
        fun together(s: SchedulerState, said: String) {
            assertEquals(listOf(10L to 12L), s.on("Read"), said)
            assertEquals(listOf(10L to 12L), s.on("Write"), said)
            assertEquals(emptyList(), s.on("Cook"), said)
        }
        together(shared, "as placed")
        for (p in listOf(0.3, 0.5, 0.9, 1.0)) {
            together(shared.at("Read", p), "Read at $p")
            together(shared.at("Write", p), "Write at $p")
            together(shared.at("Read", p).at("Write", 0.7), "Read at $p, then Write at 0.7")
            together(shared.at("Write", 0.7).at("Read", p).at("Read", null), "Read at $p, then at none")
        }
        // Moved since, it is over what it is dropped on, whatever was said of the other.
        val over = shared.at("Read", 0.5).drag("Write", 10, 14L to 16L).drag("Write", 14, 10L to 12L)
        assertEquals(emptyList(), over.on("Read"))
        assertEquals(listOf(10L to 12L), over.on("Write"))
    }

    /** `docs/scheduler/calendar_requirements.md` § *Width sharing*: *"When there is task A and task B with p_b + p_a ≤ 1, then they both share the width"*. */
    @Test
    fun blocks_whose_percentages_fit_share_the_width() {
        for ((read, write) in listOf(0.6 to 0.4, 0.8 to 0.2, 0.3 to 0.3)) {
            val s = account().add("Read", 10, 12).at("Read", read).add("Write", 14, 16).at("Write", write).drag("Write", 14, 10L to 12L)
            assertEquals(listOf(10L to 12L), s.on("Read"), "Read at $read, Write at $write")
            assertEquals(listOf(10L to 12L), s.on("Write"), "Read at $read, Write at $write")
        }
        for ((read, write) in listOf(0.6 to 0.5, 0.8 to null, null to 0.2, null to null)) {
            val s = account().add("Read", 10, 12).at("Read", read).add("Write", 14, 16).at("Write", write).drag("Write", 14, 10L to 12L)
            assertEquals(emptyList(), s.on("Read"), "Read at $read, Write at $write")
            assertEquals(listOf(10L to 12L), s.on("Write"), "Read at $read, Write at $write")
            // Once they fit, the older one applies again.
            val fit = s.at("Write", 0.2)
            assertEquals(if (read == null) emptyList() else listOf(10L to 12L), fit.on("Read"), "Read at $read, Write at $write then 0.2")
        }
    }

    @Test
    fun every_edit_says_when_it_was_made() {
        var at = t0 - 1_000
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = at }
        fun dates(s: SchedulerState): Map<String, Long?> = s.panels.filter(TimelineLevels::participates).associate { it.title to it.statedAtMillis }
        val before = account()
        at = t0
        var s = before.add("Read", 10, 14)
        at += 1_000
        s = s.add("Write", 13, 15)
        assertEquals(mapOf<String, Long?>("Read" to t0, "Write" to t0 + 1_000), dates(s))
        assertEquals(t0, s.hiddenPanels.single().panel.statedAtMillis)
        at += 1_000
        // Moved: the block whole, just after what the drag left behind it. Put back where it is: no edit.
        val moved = s.drag("Read", 10, 20L to 23L)
        val at20 = dates(moved)["Read"]!!
        assertTrue(at20 in t0 + 2_000..t0 + 2_009, "$at20")
        val p: TaskPanel = moved.panels.single { it.title == "Read" }
        at += 1_000
        assertEquals(at20, dates(SchedulerReducer.reduce(moved, SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, p.startEpochMillis, p.endEpochMillis, pin)))["Read"])
        // Resized: what the hand held. The rest is as old as it was.
        val resized = s.drag("Read", 10, 10L to 12L)
        assertTrue(dates(resized)["Read"]!! in t0 + 3_000..t0 + 3_009)
        assertEquals(t0, resized.hiddenPanels.single { it.panel.title == "Read" }.panel.statedAtMillis)
        assertTrue(resized.panels.first { it.title == "Read" }.tmBlockId != resized.hiddenPanels.single { it.panel.title == "Read" }.panel.tmBlockId)
        // Undone, the edit is no more: its block is the one that was, and as old.
        assertEquals(t0, dates(SchedulerReducer.reduce(resized, SchedulerIntent.Undo))["Read"])
        // Two edits in one instant are still one after the other.
        val both = account().add("Read", 10, 12).add("Write", 10, 12)
        assertEquals(emptyList(), both.on("Read"))
        assertTrue(dates(both)["Write"]!! > both.hiddenPanels.single().panel.statedAtMillis!!)
    }

    /** *"The line is computed from all the user's edits, kept in the order they were made"*: one undone, then made again, is as old as it was. */
    @Test
    fun an_edit_made_again_is_as_old_as_it_was() {
        val stamped = SchedulerReducer.stampsWindow
        SchedulerReducer.stampsWindow = true
        try {
            var at = t0
            SchedulerReducer.clock = object : AppClock { override fun nowMillis() = at }
            fun SchedulerState.from(window: HistoryWindow, intent: SchedulerIntent): SchedulerState {
                at += 1_000
                return SchedulerReducer.reduce(SchedulerReducer.reduce(this, SchedulerIntent.FocusWindow(window)), intent)
            }
            fun SchedulerState.adds(window: HistoryWindow, title: String) = from(window, SchedulerIntent.AddTaskPanel(task(title), title, t0 + 10 * h, t0 + 12 * h, pin))
            for (undone in listOf(false, true)) {
                var s = account().adds(HistoryWindow.Calendar, "Read")
                if (undone) s = s.from(HistoryWindow.Calendar, SchedulerIntent.Undo)
                // Another block there, from another window: the newer edit.
                s = s.adds(HistoryWindow.Search, "Write")
                if (undone) {
                    assertEquals(emptyList(), s.on("Read"))
                    s = s.from(HistoryWindow.Calendar, SchedulerIntent.Redo)
                }
                assertEquals(listOf(10L to 12L), s.on("Write"), "undone $undone")
                assertEquals(emptyList(), s.on("Read"), "undone $undone: the older one gives way")
                assertEquals("Read", s.hiddenPanels.single { !it.record }.panel.title)
            }
        } finally {
            SchedulerReducer.stampsWindow = stamped
        }
    }

    /** What a build before this one wrote carries no date: its levels say which of its blocks is the newest, and what is stated since is newer. */
    @Test
    fun blocks_without_a_date_keep_their_order_under_what_is_stated_since() {
        fun older(s: SchedulerState) = s.copy(
            panels = s.panels.map { it.copy(statedAtMillis = null) }, hiddenPanels = s.hiddenPanels.map { it.copy(panel = it.panel.copy(statedAtMillis = null)) },
        )
        val old = older(account().add("Read", 10, 14).add("Write", 12, 16))
        assertEquals(listOf(10L to 12L), old.on("Read"))
        // Something else edited near them: they stay as they were.
        val beside = old.add("Cook", 9, 10)
        assertEquals(listOf(10L to 12L) to listOf(12L to 16L), beside.on("Read") to beside.on("Write"))
        // A period a build dated, between the two: over the older, under the newer.
        val dated = beside.copy(panels = beside.panels.map { if (it.title == "Read") it.copy(statedAtMillis = t0 - day) else it }, hiddenPanels = beside.hiddenPanels.map { it.copy(panel = it.panel.copy(statedAtMillis = t0 - day)) })
        val again = dated.add("Cook", 8, 9)
        assertEquals(listOf(10L to 12L) to listOf(12L to 16L), again.on("Read") to again.on("Write"))
        // What is stated since is over both.
        val over = again.add("Cook", 11, 13)
        assertEquals(listOf(10L to 11L) to listOf(13L to 16L), over.on("Read") to over.on("Write"))
    }
}
