package org.example.project.spec

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PatternExceptions
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.PanelRepeat
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge
import org.example.project.time.AppClock

/**
 * A block the user made repeat is an edit as any other: `docs/scheduler/scheduler requirements.md`, *"The line is computed from all
 * the user's edits, kept in the order they were made … Where edits contradict each other … the newer one wins. An older edit gives
 * way only where, and as long as, it contradicts newer ones: when that contradiction disappears, it applies again."* — at each of
 * its occurrences. And the user, 2026-10-10: *"Deleting an occurrence should create an 'exception' … for that specific instance,
 * leaving the rest of the pattern intact"*. Hours are counted from the first midnight, over four days.
 */
class RepeatingBlocksTest {
    private val h = 3_600_000L
    private val day = 24 * h
    private val t0 = 1_907_000_000_000L / day * day // (a summer with no clock change near)
    private val pin = PanelPins(existence = true)
    private val tz = TimeZone.currentSystemDefault()
    private var now = t0

    @BeforeTest
    fun atMidnight() {
        SchedulerReducer.clock = object : AppClock { override fun nowMillis() = now }
    }

    @AfterTest
    fun back() {
        SchedulerReducer.clock = org.example.project.time.SystemAppClock
        SchedulerReducer.stampsWindow = false
        SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
        SchedulerReducer.releaseEngineSeams()
    }

    private fun account(): SchedulerState {
        var s = SchedulerState.empty().copy(
            sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = emptyList(), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar,
        )
        for ((i, title) in listOf("Read", "Write", "Cook").withIndex()) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        return s
    }

    private fun SchedulerState.reduce(intent: SchedulerIntent): SchedulerState {
        now += 1_000
        return SchedulerReducer.reduce(this, intent)
    }

    private fun SchedulerState.task(title: String): TaskId = tasks.values.first { it.title == title }.id
    private fun SchedulerState.add(title: String, from: Long, to: Long) = reduce(SchedulerIntent.AddTaskPanel(task(title), title, t0 + from * h, t0 + to * h, pin))
    private fun SchedulerState.period(kind: String, from: Long, to: Long, every: Int = 0) = reduce(SchedulerIntent.AddRestrictivePeriod(kind, t0 + from * h, t0 + to * h, every))

    /** [title] every [days] days from there on: a block, made to repeat. */
    private fun SchedulerState.every(days: Int, title: String, from: Long, to: Long): SchedulerState {
        val once = add(title, from, to)
        return once.repeating(once.panels.last { it.taskId == task(title) }.id, days)
    }

    private fun SchedulerState.repeating(id: String, days: Int): SchedulerState {
        val p = assertNotNull(PanelRepeats.panelOf(this, id, tz))
        return reduce(SchedulerIntent.UpdateTaskPanel(id, p.taskId, p.title, p.startEpochMillis, p.endEpochMillis, pin, repeatEveryDays = days))
    }

    /** The line as it is kept, whatever the order of its panels. */
    private fun SchedulerState.kept() = panels.sortedBy { it.id } to hiddenPanels.sortedBy { it.id }
    private fun SchedulerState.patterns(): List<TaskPanel> = TimelineLevels.patternsOf(panels, hiddenPanels)
    private fun SchedulerState.line(days: Long = 4): List<TaskPanel> = PanelRepeats.expand(this, t0, t0 + days * day, tz).filter { it.endEpochMillis > t0 && it.startEpochMillis < t0 + days * day }

    private fun SchedulerState.where(of: (TaskPanel) -> Boolean): List<Pair<Long, Long>> =
        SchedulerDomain.mergeOccupied(line().filter(of).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }).map { (it.startEpochMillis - t0) / h to (it.endEpochMillis - t0) / h }

    private fun SchedulerState.on(title: String) = where { it.taskId == task(title) }
    private fun SchedulerState.of(kind: String) = where { it.restrictiveKind == kind }

    /** The id of the block of [title] (or of the period of that kind) that stands at [hour]. */
    private fun SchedulerState.at(title: String, hour: Long): String =
        line().single { (it.taskId?.let { id -> tasks[id]?.title } ?: it.restrictiveKind) == title && it.startEpochMillis <= t0 + hour * h && t0 + hour * h < it.endEpochMillis }.id

    /** The block of [title] at [hour] released on [to], as the calendar releases it. */
    private fun SchedulerState.drag(title: String, hour: Long, to: Pair<Long, Long>): SchedulerState {
        val p = line().single { it.id == at(title, hour) }
        val move = SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, t0 + to.first * h, t0 + to.second * h, pin)
        return reduce(SchedulerIntent.DragBlock(move, TaskTimeRange(p.startEpochMillis, p.endEpochMillis)))
    }

    private fun daily(vararg spans: Pair<Long, Long>, days: LongRange = 0L..3L) = days.flatMap { d -> spans.map { (a, b) -> d * 24 + a to d * 24 + b } }
    private infix fun Long.till(to: Long) = this to to

    @Test
    fun a_newer_block_takes_its_place_of_one_occurrence_and_of_no_other() {
        val s = account().every(1, "Read", 10, 12)
        assertEquals(daily(10L till 12), s.on("Read"))
        // Over the end of the second, over the whole of the third, over the start of the first.
        for ((from, to, left) in listOf(Triple(35L, 37L, daily(10L till 12) - (34L to 36L) + (34L to 35L)), Triple(57L, 61L, daily(10L till 12) - (58L to 60L)), Triple(9L, 11L, daily(10L till 12) - (10L to 12L) + (11L to 12L)))) {
            val over = s.add("Write", from, to)
            assertEquals(listOf(from to to), over.on("Write"))
            assertEquals(left.sortedBy { it.first }, over.on("Read"), "under a newer block at $from–$to")
            assertEquals(PanelRepeat(1), over.patterns().single().repeat, "the pattern is what it was")
            // Elsewhere, it no longer contradicts it.
            assertEquals(daily(10L till 12), over.drag("Write", from, 14L till 14 + to - from).on("Read"))
            // One edit, one Ctrl+Z, and the same line again.
            val undone = over.reduce(SchedulerIntent.Undo)
            assertEquals(s.kept(), undone.kept())
            assertEquals(over.on("Read"), undone.reduce(SchedulerIntent.Redo).on("Read"))
        }
        // In the middle of one, it is there before and after.
        val inside = account().every(1, "Read", 10, 14).add("Write", 35, 36)
        assertEquals(listOf(10L to 14L, 34L to 35L, 36L to 38L, 58L to 62L, 82L to 86L), inside.on("Read"))
    }

    @Test
    fun an_older_block_gives_way_where_an_occurrence_is_and_is_whole_again_when_it_is_not() {
        val s = account().add("Write", 33, 35).add("Cook", 60, 64).every(1, "Read", 10, 12)
        assertEquals(daily(10L till 12), s.on("Read"))
        assertEquals(listOf(33L to 34L), s.on("Write"))
        assertEquals(listOf(60L to 64L), s.on("Cook"), "it touches one")
        // The occurrence over it dragged elsewhere; then the pattern stopped.
        assertEquals(listOf(33L to 35L), s.drag("Read", 34, 40L till 42).on("Write"))
        val once = s.repeating(s.patterns().single().id, 0)
        assertEquals(listOf(10L to 12L), once.on("Read"))
        assertEquals(listOf(33L to 35L), once.on("Write"))
        // Every other day, it is over another one.
        val other = s.repeating(s.patterns().single().id, 2)
        assertEquals(listOf(10L to 12L, 58L to 60L), other.on("Read"))
        assertEquals(listOf(33L to 35L), other.on("Write"))
    }

    @Test
    fun an_occurrence_removed_is_gone_alone_and_is_back_when_its_removal_is_taken_back() {
        val s = account().every(1, "Read", 10, 12)
        for (hour in listOf(10L, 34L)) {
            val gone = s.reduce(SchedulerIntent.RemoveTaskPanel(s.at("Read", hour)))
            assertEquals(daily(10L till 12) - (hour to hour + 2), gone.on("Read"))
            // "If the user wants to remove B at [20, 70], under the hood it actually doesn't remove B but places a period x".
            val x = gone.panels.single { it.restrictiveKind == PeriodKinds.noTaskKind(s.task("Read")) }
            assertEquals(hour to hour + 2, (x.startEpochMillis - t0) / h to (x.endEpochMillis - t0) / h)
            assertEquals(SchedulerDomain.PanelOutline.User, SchedulerDomain.panelOutline(x))
            assertEquals(daily(10L till 12), gone.reduce(SchedulerIntent.RemoveTaskPanel(x.id)).on("Read"))
            val undone = gone.reduce(SchedulerIntent.Undo)
            assertEquals(s.kept(), undone.kept())
            // Said under "Repeat every", as the exception it is.
            assertEquals(listOf(null), PatternExceptions.ofPanel(gone, s.patterns().single().id, tz).map { it.movedTo })
        }
    }

    @Test
    fun an_occurrence_dragged_goes_whole_and_alone() {
        // A part of it is under a newer block: the hand holds the block, as it does of one that does not repeat.
        val s = account().every(1, "Read", 10, 14).add("Write", 37, 39)
        assertEquals(listOf(10L to 14L, 34L to 37L, 58L to 62L, 82L to 86L), s.on("Read"))
        val away = s.drag("Read", 34, 44L till 47)
        assertEquals(listOf(10L to 14L, 44L to 48L, 58L to 62L, 82L to 86L), away.on("Read"))
        assertEquals(setOf(1L), away.patterns().single().repeat?.skipped)
        // The first as any other.
        val first = s.drag("Read", 10, 16L till 20)
        assertEquals(listOf(16L to 20L, 34L to 37L, 58L to 62L, 82L to 86L), first.on("Read"))
        // An edge of one dragged: that one is as the hand left it.
        assertEquals(listOf(9L to 14L, 34L to 37L, 58L to 62L, 82L to 86L), s.drag("Read", 10, 9L till 14).on("Read"))
        assertEquals(listOf(10L to 14L, 34L to 37L, 58L to 60L, 82L to 86L), s.drag("Read", 58, 58L till 60).on("Read"))
        for (moved in listOf(away, first)) {
            val undone = moved.reduce(SchedulerIntent.Undo)
            assertEquals(s.kept(), undone.kept())
        }
    }

    @Test
    fun an_occurrence_dragged_then_put_back_is_the_patterns_again() {
        val s = account().every(1, "Read", 10, 12)
        for (hour in listOf(10L, 34L)) {
            val p = s.line().single { it.id == s.at("Read", hour) }
            fun put(s: SchedulerState, id: String, at: Long) = s.reduce(SchedulerIntent.UpdateTaskPanel(id, p.taskId, p.title, t0 + at * h, t0 + (at + 2) * h, pin))
            val away = s.drag("Read", hour, hour + 4 till hour + 6).let { moved ->
                // (its "no Read" where it was taken off, what it is put back on is as it was)
                moved.reduce(SchedulerIntent.RemoveTaskPanels(moved.panels.filter { PeriodKinds.isRemovalKind(it.restrictiveKind) }.map { it.id }))
            }
            assertEquals((daily(10L till 12) - (hour to hour + 2) + (hour + 4 to hour + 6)).sortedBy { it.first }, away.on("Read"))
            val back = put(away, away.at("Read", hour + 4), hour)
            assertEquals(daily(10L till 12), back.on("Read"))
            assertEquals(PanelRepeat(1), back.patterns().single().repeat, "the occurrence from $hour is still an exception")
            assertEquals(s.kept(), back.kept())
        }
    }

    @Test
    fun what_is_said_of_an_occurrence_is_said_of_no_other() {
        var s = account().every(1, "Read", 10, 12)
        s = s.reduce(SchedulerIntent.CreateCategory("Exam"))
        val exam = s.categories.first { it.title == "Exam" }.id
        val half = s.reduce(SchedulerIntent.SetPanelPresence(mapOf(s.at("Read", 34) to 0.5)))
        assertEquals(listOf(34L), half.line().filter { it.presence == 0.5 }.map { (it.startEpochMillis - t0) / h })
        assertEquals(daily(10L till 12), half.on("Read"))
        val marked = s.reduce(SchedulerIntent.SetPanelsCategory(listOf(s.at("Read", 58)), exam, on = true))
        assertEquals(listOf(58L), marked.line().filter { exam in it.categoryIds }.map { (it.startEpochMillis - t0) / h })
        assertEquals(daily(10L till 12), marked.on("Read"))
        // …and what it is made of is blue from then on, the others orange, the one the user placed blue.
        assertEquals(
            listOf(SchedulerDomain.PanelOutline.User, SchedulerDomain.PanelOutline.Pattern, SchedulerDomain.PanelOutline.User, SchedulerDomain.PanelOutline.Pattern),
            marked.line().sortedBy { it.startEpochMillis }.map(SchedulerDomain::panelOutline),
        )
    }

    @Test
    fun a_period_over_the_first_occurrence_of_a_block_leaves_the_others_whole() {
        // (until 2026-12-25 the panel that carries the pattern was cut, and every occurrence with it)
        val s = account().every(1, "Read", 10, 12)
        val half = s.period(PeriodKinds.NO_SCREEN, 9, 11)
        assertEquals(daily(10L till 12) - (10L to 12L) + (11L to 12L), half.on("Read").let { it.drop(1) + it.first() })
        val whole = s.period(PeriodKinds.NO_SCREEN, 9, 13)
        assertEquals(daily(10L till 12) - (10L to 12L), whole.on("Read"))
        // And a repeating period over a repeating block, the newer of the two.
        assertEquals(daily(11L till 12), s.period(PeriodKinds.NO_SCREEN, 9, 11, every = 1).on("Read"))
        assertEquals(listOf(10L to 12L, 35L to 36L, 58L to 60L, 83L to 84L), s.period(PeriodKinds.NO_SCREEN, 33, 35, every = 2).on("Read"))
        // The older one gives way.
        val under = account().period(PeriodKinds.NO_SCREEN, 9, 11, every = 1).every(1, "Read", 10, 12)
        assertEquals(daily(9L till 10), under.of(PeriodKinds.NO_SCREEN))
        assertEquals(daily(10L till 12), under.on("Read"))
    }

    @Test
    fun an_older_period_without_an_end_gives_way_to_each_occurrence() {
        val s = account().reduce(SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, t0, SchedulerDomain.OPEN_FUTURE_MILLIS)).every(1, "Read", 10, 12)
        for (d in 0L..30L) {
            val at = t0 + d * day + 11 * h
            val there = PanelRepeats.expand(s, at - h, at + h, tz).filter { it.startEpochMillis <= at && at < it.endEpochMillis }
            assertEquals(listOf(s.task("Read")), there.map { it.taskId }, "day $d")
        }
        assertEquals(1, s.repeating(s.patterns().single().id, 0).panels.count { it.restrictiveKind == PeriodKinds.NO_SCREEN && it.startEpochMillis >= t0 + 12 * h }, "it is one again past the first")
    }

    @Test
    fun a_step_back_in_one_window_leaves_what_the_edits_of_the_other_say_of_the_pattern() {
        SchedulerReducer.stampsWindow = true
        val s = account().every(1, "Read", 10, 12)
        fun SchedulerState.of(window: HistoryWindow) = reduce(SchedulerIntent.FocusWindow(window))
        val pattern = s.patterns().single()
        fun moved(s: SchedulerState, from: Long) =
            s.reduce(SchedulerIntent.UpdateTaskPanel(pattern.id, pattern.taskId, pattern.title, t0 + from * h, t0 + (from + 2) * h, pin))
        // The second dragged in the calendar, then the whole pattern moved in the Search window: undone there, the second is the pattern's.
        val dragged = s.of(HistoryWindow.Calendar).drag("Read", 34, 44L till 46)
        val both = moved(dragged.of(HistoryWindow.Search), 14)
        assertEquals(listOf(14L to 16L, 44L to 46L, 62L to 64L, 86L to 88L), both.on("Read"))
        assertEquals(daily(14L till 16), both.of(HistoryWindow.Calendar).reduce(SchedulerIntent.Undo).on("Read"))
        assertEquals(listOf(10L to 12L, 44L to 46L, 58L to 60L, 82L to 84L), both.of(HistoryWindow.Search).reduce(SchedulerIntent.Undo).on("Read"))
    }

    @Test
    fun what_two_devices_did_of_one_pattern_apart_stands_on_both() {
        val s = account().every(1, "Read", 10, 12).reduce(SchedulerIntent.CreateCategory("Exam"))
        val exam = s.categories.first { it.title == "Exam" }.id
        fun both(a: (SchedulerState) -> SchedulerState, b: (SchedulerState) -> SchedulerState): SchedulerState {
            fun on(device: String, edit: (SchedulerState) -> SchedulerState): SchedulerState {
                SchedulerReducer.deviceId = { device }
                return edit(s).also { SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID } }
            }
            val one = on("desk", a)
            val two = on("phone", b)
            val merged = SnapshotMerge.mergeStates(s, one, two, nowMillis = now)
            assertEquals(merged.on("Read"), SnapshotMerge.mergeStates(s, two, one, nowMillis = now).on("Read"), "one line on both devices")
            return merged
        }
        // Each took another out.
        assertEquals(
            listOf(10L to 12L, 40L to 42L, 58L to 60L, 90L to 92L),
            both({ it.drag("Read", 34, 40L till 42) }, { it.drag("Read", 82, 90L till 92) }).on("Read"),
        )
        // The same one: it is one block, where the later of the two put it, with what the other said of it.
        val same = both({ it.reduce(SchedulerIntent.SetPanelsCategory(listOf(it.at("Read", 34)), exam, on = true)) }, { it.drag("Read", 34, 40L till 42) })
        assertEquals(listOf(10L to 12L, 40L to 42L, 58L to 60L, 82L to 84L), same.on("Read"))
        assertEquals(listOf(40L), same.line().filter { exam in it.categoryIds }.map { (it.startEpochMillis - t0) / h })
        assertEquals(listOf(10L to 12L, 44L to 46L, 58L to 60L, 82L to 84L), both({ it.drag("Read", 34, 40L till 42) }, { it.drag("Read", 34, 44L till 46) }).on("Read"))
        // Moved on one, made to repeat otherwise on the other: both hold.
        val whole = both({ st -> st.patterns().single().let { p -> st.reduce(SchedulerIntent.UpdateTaskPanel(p.id, p.taskId, p.title, t0 + 14 * h, t0 + 16 * h, pin)) } }, { it.repeating(it.patterns().single().id, 2) })
        assertEquals(listOf(2), whole.patterns().map { it.repeat?.everyDays })
        // Its first taken out on one, its repetition stopped on the other: it stands once, where it was taken to.
        assertEquals(listOf(16L to 18L), both({ it.drag("Read", 10, 16L till 18) }, { it.repeating(it.patterns().single().id, 0) }).on("Read"))
        // A block placed on one over an occurrence, the pattern made on the other before it.
        val over = both({ it.add("Write", 34, 35) }, { it.repeating(it.patterns().single().id, 2) })
        assertEquals(listOf(34L to 35L), over.on("Write"))
        assertEquals(listOf(10L to 12L, 58L to 60L), over.on("Read"))
    }

    @Test
    fun a_repetition_stopped_leaves_its_first_occurrence_on_the_calendar() {
        val s = account().every(1, "Read", 10, 12)
        assertEquals(listOf(10L to 12L), s.repeating(s.at("Read", 58), 0).on("Read"))
        val moved = s.drag("Read", 10, 16L till 18)
        val stopped = moved.repeating(moved.at("Read", 58), 0)
        assertEquals(listOf(16L to 18L, 34L to 36L), stopped.on("Read"))
        assertEquals(emptyList(), stopped.patterns())
        val undone = stopped.reduce(SchedulerIntent.Undo)
        assertEquals(moved.kept(), undone.kept())
        // One the user removed is not on it, nor one a newer block covers.
        val removed = s.reduce(SchedulerIntent.RemoveTaskPanel(s.at("Read", 10)))
        assertEquals(listOf(34L to 36L), removed.repeating(removed.at("Read", 58), 0).on("Read"))
        val covered = s.add("Write", 10, 12)
        assertEquals(listOf(34L to 36L), covered.repeating(covered.at("Read", 34), 0).on("Read"))
    }

    @Test
    fun an_occurrence_taken_out_stays_out_whatever_becomes_of_the_cadence() {
        SchedulerReducer.stampsWindow = true
        fun SchedulerState.inSearch() = reduce(SchedulerIntent.FocusWindow(HistoryWindow.Search))
        fun SchedulerState.inCalendar() = reduce(SchedulerIntent.FocusWindow(HistoryWindow.Calendar))
        fun SchedulerState.undo() = reduce(SchedulerIntent.Undo)
        val s = account().inCalendar().every(1, "Read", 10, 12)
        // Another cadence said in the Search window, one occurrence dragged in the calendar, the cadence undone: the same day is out of it.
        val every2 = s.inSearch().repeating(s.patterns().single().id, 2)
        assertEquals(listOf(10L to 12L, 58L to 60L), every2.on("Read"))
        val dragged = every2.inCalendar().drag("Read", 58, 64L till 66)
        assertEquals(listOf(10L to 12L, 34L to 36L, 64L to 66L, 82L to 84L), dragged.inSearch().undo().on("Read"))
        // The first dragged in the Search window, then what made it repeat undone in the calendar: the block stands once, where it was dragged.
        val first = s.inSearch().drag("Read", 10, 16L till 18)
        assertEquals(listOf(16L to 18L), first.inCalendar().undo().on("Read"))
        assertEquals(listOf(16L to 18L, 34L to 36L, 58L to 60L, 82L to 84L), first.inCalendar().undo().reduce(SchedulerIntent.Redo).on("Read"))
        // …or it repeats as it was said to since, without its first.
        val every3 = first.repeating(first.at("Read", 34), 3)
        assertEquals(listOf(16L to 18L, 82L to 84L), every3.on("Read"))
        assertEquals(listOf(16L to 18L, 82L to 84L), every3.inCalendar().undo().on("Read"))
    }

    @Test
    fun a_step_undone_then_given_up_takes_nothing_from_a_later_edit_that_said_the_same() {
        SchedulerReducer.stampsWindow = true
        fun SchedulerState.of(window: HistoryWindow) = reduce(SchedulerIntent.FocusWindow(window))
        var s = account().of(HistoryWindow.Calendar).every(2, "Read", 10, 12).reduce(SchedulerIntent.Undo)
        assertEquals(listOf(10L to 12L), s.on("Read"))
        s = s.of(HistoryWindow.Search).repeating(s.at("Read", 10), 2)
        // Another edit of the calendar: what was undone there can't be made again.
        s = s.of(HistoryWindow.Calendar).add("Write", 20, 21).of(HistoryWindow.Search)
        assertEquals(listOf(10L to 12L, 58L to 60L), s.on("Read"))
        val back = s.reduce(SchedulerIntent.Undo)
        assertEquals(listOf(10L to 12L), back.on("Read"))
        assertEquals(listOf(10L to 12L, 58L to 60L), back.reduce(SchedulerIntent.Redo).on("Read"))
    }

    @Test
    fun a_block_that_shares_the_width_shares_it_still_once_pinned_or_made_to_repeat() {
        var s = account().add("Read", 10, 12).add("Write", 20, 22)
        val write = s.line().single { it.taskId == s.task("Write") }
        s = s.reduce(SchedulerIntent.UpdateTaskPanel(write.id, write.taskId, write.title, t0 + 10 * h, t0 + 12 * h, pin, allowOverlap = true))
        fun beside(s: SchedulerState) = assertEquals(listOf(10L to 12L) to listOf(10L to 12L), s.on("Read") to s.on("Write").filter { it.first < 24 })
        beside(s)
        // (until 2026-12-25 each of these hid the block beside it)
        for (pins in listOf(PanelPins(existence = true, position = true), PanelPins(existence = true, position = true, spanning = true))) {
            beside(s.reduce(SchedulerIntent.UpdateTaskPanel(write.id, write.taskId, write.title, t0 + 10 * h, t0 + 12 * h, pins)))
        }
        beside(s.repeating(write.id, 1))
        // Moved without Shift, it takes its place whole.
        assertEquals(emptyList(), s.reduce(SchedulerIntent.UpdateTaskPanel(write.id, write.taskId, write.title, t0 + 9 * h, t0 + 12 * h, pin)).on("Read"))
    }

    @Test
    fun a_pattern_whose_first_occurrence_is_covered_is_kept_and_synced_as_any() {
        val s = account().every(1, "Read", 10, 12).add("Write", 10, 12)
        assertEquals(daily(10L till 12, days = 1L..3L), s.on("Read"))
        assertTrue(s.panels.none { it.repeat != null }, "the panel that carries it is on the calendar as its first occurrence alone")
        val reopened = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))
        assertEquals(s.on("Read"), reopened.on("Read"))
        assertEquals(s.patterns(), reopened.patterns())
        assertEquals(daily(10L till 12), reopened.reduce(SchedulerIntent.DragBlock(SchedulerIntent.UpdateTaskPanel(reopened.at("Write", 10), reopened.task("Write"), "Write", t0 + 14 * h, t0 + 16 * h, pin), TaskTimeRange(t0 + 10 * h, t0 + 12 * h))).on("Read"))
        // What a build before this one wrote — the pattern among the panels whatever is over it — reads as it was.
        val older = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s.copy(panels = s.panels + s.patterns(), hiddenPanels = emptyList()))))
        assertEquals(PanelRepeat(1), older.patterns().single().repeat)
        assertEquals(daily(10L till 12, days = 1L..3L), older.add("Cook", 1, 2).on("Read").filter { it.first >= 24 })
    }

    @Test
    fun a_night_gives_way_to_an_occurrence_as_to_any_block_the_user_placed() {
        val s = account().copy(sleep = SleepSchedule(wakeMinutes = 7 * 60 + 30, sleepDurationMinutes = 8 * 60 + 30))
        val nights = SchedulerDomain.sleepPanels(s.sleep, t0, t0 + 3 * day, tz)
        fun nightsOf(s: SchedulerState): List<TaskTimeRange> {
            val line = s.line()
            val left =
                SchedulerDomain.giveWayToPlacedTasks(
                    nights, s.periodKindConfig, placedTasks = SchedulerDomain.placedTasksOutsideBreaks(line, emptyList(), TreeConstraints.tasksInPeriods(s), s.periodKindConfig),
                    tasks = TreeConstraints.tasksInPeriods(s), removals = line,
                )
            return SchedulerDomain.mergeOccupied(left.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        }
        val at = (nights.first().startEpochMillis - t0) / h
        val late = nights.map { TaskTimeRange(it.startEpochMillis + h - it.startEpochMillis.mod(h), it.endEpochMillis) }
        val task = s.every(1, "Read", at - 1, at + 1)
        val forbidden = s.period(PeriodKinds.noPeriodKind(PeriodKinds.SLEEP), at - 1, at + 1, every = 1)
        for (line in listOf(task, forbidden)) for (night in late) {
            val read = TaskTimeRange(night.startEpochMillis - h, night.startEpochMillis)
            assertTrue(nightsOf(line).none { it.startEpochMillis < read.endEpochMillis && read.startEpochMillis < it.endEpochMillis && line.line().any { p -> p.startEpochMillis <= read.startEpochMillis && read.endEpochMillis <= p.endEpochMillis } }, "a night is over an occurrence")
        }
        assertEquals(nights.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }, nightsOf(s))
    }

    @Test
    fun the_plan_is_made_around_the_occurrences_as_they_stand() {
        var s = account().copy(automaticSchedule = true).every(1, "Read", 10, 12).add("Write", 35, 37)
        SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * day }
        s = SchedulerReducer.reduce(s, SchedulerIntent.RefreshSchedule(now))
        val runs = s.panels.filter { it.auto && it.taskId != null }
        assertTrue(runs.isNotEmpty(), "nothing is planned")
        val placed = s.line().filter { !it.auto && it.taskId != null }
        for (r in runs) for (p in placed) {
            assertTrue(r.endEpochMillis <= p.startEpochMillis || p.endEpochMillis <= r.startEpochMillis, "a run is planned over a block the user placed")
        }
        // The part of the second one a newer block takes is that block's, and the rest of it is still there.
        assertEquals(listOf(10L to 12L, 34L to 35L, 58L to 60L, 82L to 84L), s.where { it.taskId == s.task("Read") && !it.auto })
        // Moved since, it is where it is before the next plan.
        val moved = s.drag("Write", 35, 40L till 42)
        assertEquals(listOf(34L to 36L), moved.panels.filter { PanelRepeats.isOccurrence(it) && it.startEpochMillis >= t0 + day && it.startEpochMillis < t0 + 2 * day }.map { (it.startEpochMillis - t0) / h to (it.endEpochMillis - t0) / h })
    }

    @Test
    fun search_lists_each_occurrence_as_it_stands_and_edits_it_alone() {
        val s = account().every(1, "Read", 10, 12).add("Write", 35, 37).add("Cook", 58, 59)
        val owner = SearchDomain.taskKey(s.task("Read"))
        fun rows(s: SchedulerState) =
            (SearchDomain.calendarBlocks(s, tz).filter { it.owner == owner } + SearchDomain.patternBlocks(s, setOf(owner), t0, t0 + 4 * day, tz)).sortedBy { it.startMillis }
        assertEquals(listOf(10L to 12L, 34L to 35L, 59L to 60L, 82L to 84L), rows(s).map { (it.startMillis - t0) / h to (it.endMillis - t0) / h })
        assertEquals(rows(s).size, rows(s).mapTo(HashSet()) { it.id }.size, "one row is two")
        // The dates typed in its row: that one alone, and the row stays that block's.
        val second = rows(s)[1]
        val intent = assertNotNull(SearchDomain.blockEditIntent(s, second, t0 + 40 * h, t0 + 41 * h, now, tz))
        val edited = s.reduce(intent)
        assertEquals(listOf(10L to 12L, 40L to 42L, 59L to 60L, 82L to 84L), edited.on("Read"))
        assertEquals(40L, (rows(edited).single { it.id == SearchDomain.blockIdAfterEdit(s, second, tz) }.startMillis - t0) / h)
        // Another field of it, no date said: it stays where it stands.
        val unpinned = s.reduce(assertNotNull(SearchDomain.blockPanelIntent(s, second, pins = PanelPins())))
        assertEquals(daily(10L till 12) - (34L to 36L) - (58L to 60L) + listOf(34L to 35L, 59L to 60L), unpinned.on("Read").let { l -> l.filter { it in daily(10L till 12) } + l.filter { it !in daily(10L till 12) } })
        // How often it repeats is said of the pattern, which is then the newest edit there is.
        assertEquals(PanelRepeat(1), SearchDomain.blockPanel(s, second, tz)?.repeat)
        assertEquals(listOf(10L to 12L, 58L to 60L), s.reduce(assertNotNull(SearchDomain.blockPanelIntent(s, second, repeatEveryDays = 2))).on("Read"))
        // Covered in part, the first is listed as it stands too.
        val first = s.add("Cook", 10, 11)
        assertEquals(11L to 12L, rows(first).first().let { (it.startMillis - t0) / h to (it.endMillis - t0) / h })
    }

    @Test
    fun the_exceptions_of_a_pattern_say_where_each_went() {
        var s = account().every(1, "Read", 10, 12)
        val id = s.patterns().single().id
        s = s.drag("Read", 34, 40L till 42)
        s = s.reduce(SchedulerIntent.RemoveTaskPanel(s.at("Read", 58)))
        s = s.drag("Read", 10, 15L till 17)
        fun hours(r: TaskTimeRange?) = r?.let { (it.startEpochMillis - t0) / h to (it.endEpochMillis - t0) / h }
        assertEquals(
            listOf((10L to 12L) to (15L to 17L), (34L to 36L) to (40L to 42L), (58L to 60L) to null),
            PatternExceptions.ofPanel(s, id, tz).map { assertNotNull(hours(it.occurrence)) to hours(it.movedTo) },
        )
        // Asked of any of its occurrences, the same.
        assertEquals(PatternExceptions.ofPanel(s, id, tz), PatternExceptions.ofPanel(s, s.at("Read", 82), tz))
    }
}
