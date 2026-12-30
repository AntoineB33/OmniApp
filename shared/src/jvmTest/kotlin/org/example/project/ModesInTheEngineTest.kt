package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.EyeBreaks
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptInWords
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * The modes of the chip in the running engine (`docs/scheduler/default constraints and optimization goals.md`). With "high
 * eye-strain when screen on", on by default, a break due waits as long as a screen is on ([withTheDefaultMode]); the others are run with it off:
 * nothing is asked of the chip, and a break due is taken there. Over a stretch the app was asleep the line went on as it would have, the
 * devices locked and unlocked as they were.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ModesInTheEngineTest {
    private val SEC = 1_000L
    private val MIN = 60 * SEC
    private val T0 = 1_700_000_000_000L
    private val clock = SchedulerReducer.clock

    @AfterTest
    fun restore() {
        SchedulerReducer.clock = clock
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
    }

    private class Sessions : ActiveSessionStore {
        val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>()
        override fun loadActiveSessions() = rows.values.sortedBy { it.startMillis }
        override fun saveActiveSessions(records: List<ActiveSessionRecord>) = records.forEach { rows[it.deviceId to it.startMillis] = it }
        override fun deleteActiveSessionsForDevice(deviceId: String) { rows.keys.removeAll { it.first == deviceId } }
    }

    private inner class Run(val scope: TestScope, account: SchedulerState, var unlocked: Boolean, tells: Boolean, lastBreaks: Long) {
        /** What the clock went on by while the app was suspended. */
        private var slept = 0L
        val stages = ArrayList<Long>()
        val told = ArrayList<Pair<Long, String>>()
        val vm = TaskSchedulerViewModel(initial = account, store = null, saveDispatcher = Dispatchers.Default)
        private val appClock = object : AppClock { override fun nowMillis(): Long = T0 + scope.testScheduler.currentTime + slept }
        val now: Long get() = appClock.nowMillis()
        val engine = SchedulerEngine(
            vm = vm, clock = appClock,
            scope = CoroutineScope(scope.backgroundScope.coroutineContext + Job(scope.backgroundScope.coroutineContext[Job])),
            deviceKind = DeviceKind.Desktop, tz = TimeZone.UTC, screenActive = { unlocked }, tellsScreenActive = tells, speak = {},
            postNotification = { title, _, _ -> told += (now - T0) / SEC to title },
            runReachMillis = 3 * 60 * MIN,
            activeSessionStore = Sessions().apply { saveActiveSessions(listOf(ActiveSessionRecord("local", T0 - 30 * MIN, T0, T0, "desktop"))) },
            frozenBreakStore = object : FrozenScreenBreakStore {
                override fun loadFrozenScreenBreaks() = anchoredRecord(T0 - lastBreaks * MIN).copy(untilMillis = T0, lineMillis = T0)
                override fun saveFrozenScreenBreaks(
                    added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
                ) = Unit
            },
        )

        init {
            SchedulerReducer.clock = appClock
            engine.stageSink = { stages += it }
            engine.start()
            settle()
        }

        /** What the engine calculates off its own thread is done. */
        fun settle() = repeat(12) { scope.runCurrent(); Thread.sleep(5); scope.runCurrent() }

        /** A minute at a time: the open session's end follows the line tick by tick. */
        fun goTo(millis: Long) {
            while (now < T0 + millis) {
                scope.testScheduler.advanceTimeBy(minOf(MIN, T0 + millis - now))
                repeat(3) { scope.runCurrent(); Thread.sleep(2); scope.runCurrent() }
            }
            settle()
        }

        fun lock(locked: Boolean) {
            unlocked = !locked
            engine.onPlatformActivityChanged()
            settle()
        }

        fun lockedOver(from: Long, to: Long) {
            goTo(from)
            lock(true)
            goTo(to)
            stages.clear()
            lock(false)
        }

        /** The app is suspended for [millis]. */
        fun sleeps(millis: Long) {
            val from = now
            slept += millis
            engine.reportTimeGap(from, now)
            settle()
        }

        /** The breaks begun since [T0], in seconds from it. */
        fun breaks(label: String): List<Pair<Long, Long>> =
            engine.frozenBreaks.value!!.breaks.filter { it.label == label && it.startMillis >= T0 }.map { (it.startMillis - T0) / SEC to (it.endMillis - T0) / SEC }

        /** When a break was announced: not the task the user comes back to. */
        fun toldOfBreaks(): List<Long> = told.filter { it.second == "Eye break" }.map { it.first }

        fun nextOf(label: String): Long {
            val m = engine.frozenBreaks.value!!.machine!!
            return BreakMachine.dueOf(m, label, EyeBreaks.Around(), SchedulerDomain.dynamicPeriodSpecs(vm.state.value.screenBreaks))!! - T0
        }

        /** Where the periods of [kind] the rules put are, in minutes from [T0], cut at an hour ahead of the line. */
        fun laid(kind: String): List<Pair<Long, Long>> =
            vm.state.value.panels.filter { it.restrictiveKind == kind && SchedulerDomain.isRuleLaid(it) && it.startEpochMillis < now + 60 * MIN }.sortedBy { it.startEpochMillis }
                .map { minute(it.startEpochMillis) to minute(minOf(it.endEpochMillis, now + 60 * MIN)) }

        private fun minute(at: Long) = Math.round((at - T0) / MIN.toDouble())

        val script: GeneratedScript get() = vm.state.value.script
    }

    private fun account(rules: String = ""): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, modeSwitches = LineModes.switched(emptyList(), LineMode.IntensiveWhenScreenOn, false, 0L))
        for ((i, title) in listOf("Read", "Write", "Walk").withIndex()) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[i], title))
        }
        s = s.worked("Read", T0 - 2 * 60 * MIN, T0)
        for (kind in listOf("gym", "desk")) s = SchedulerReducer.reduce(s, SchedulerIntent.AddPeriodKind(kind))
        if (rules.isNotEmpty()) s = SchedulerReducer.reduce(s, SchedulerIntent.SetUserRules(rules))
        assertNull(s.categoryRuleError)
        return s
    }

    private fun TestScope.run(account: SchedulerState = account(), unlocked: Boolean = true, tells: Boolean = true, lastBreaks: Long = 30) =
        Run(this, account, unlocked, tells, lastBreaks)

    private fun withTheDefaultMode(account: SchedulerState = account()) = account.copy(modeSwitches = emptyList())

    /** *""high eye-strain" when screen on"*, and the break as early as it can be from then on: at the lock. */
    @Test
    fun by_default_a_break_due_waits_for_the_screen_to_go_off() = runTest {
        val h = run(withTheDefaultMode())
        h.goTo(40 * MIN)
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_5MIN), "due at 30 min, and a screen is on")
        assertEquals(listOf(30 * 60L), h.toldOfBreaks(), "told once, where it fell due")
        h.lock(true)
        h.goTo(50 * MIN)
        assertEquals(listOf(40 * 60L to 45 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.lock(false)
        h.goTo(60 * MIN)
        assertEquals(1, h.breaks(DynamicPeriods.LABEL_5MIN).size)
        assertEquals(listOf(30 * 60L), h.toldOfBreaks())
    }

    private fun Run.says(kind: String, from: Long, to: Long) {
        vm.dispatch(SchedulerIntent.FocusWindow(org.example.project.scheduler.state.HistoryWindow.Calendar))
        vm.dispatch(SchedulerIntent.AddRestrictivePeriod(kind, T0 + from * MIN, T0 + to * MIN))
        settle()
    }

    /** The past is walked again off the engine's thread: on a busy machine that takes longer than [Run.settle]. */
    private fun Run.assertBreaksBecome(expected: List<Pair<Long, Long>>) {
        repeat(200) { if (breaks(DynamicPeriods.LABEL_5MIN) != expected) settle() }
        assertEquals(expected, breaks(DynamicPeriods.LABEL_5MIN))
    }

    /** *""screen on" (but can be edited later by the user)"*: the break taken in a lock was not, a screen being on; undone, it was. */
    @Test
    fun a_screen_the_user_says_was_on_keeps_the_break_out_of_the_past() = runTest {
        val h = run(withTheDefaultMode())
        h.goTo(40 * MIN)
        h.lock(true)
        h.goTo(50 * MIN)
        h.lock(false)
        h.goTo(55 * MIN)
        assertEquals(listOf(40 * 60L to 45 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.says(PeriodKinds.SCREEN_ON, 38, 52)
        h.assertBreaksBecome(emptyList())
        h.vm.dispatch(SchedulerIntent.Undo)
        h.assertBreaksBecome(listOf(40 * 60L to 45 * 60L))
    }

    /** And the other way: nobody was at the computer, the only screen there is, so the break due was taken there. */
    @Test
    fun a_screen_the_user_says_was_off_lets_the_break_due_be_there() = runTest {
        val h = run(withTheDefaultMode())
        h.goTo(55 * MIN)
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.says(PeriodKinds.NOT_ON_A_COMPUTER, 40, 50)
        h.assertBreaksBecome(listOf(40 * 60L to 45 * 60L))
    }

    /** Laid ahead it is a plan: the screens are what they turn out to be. */
    @Test
    fun what_is_said_of_the_screens_ahead_of_the_chip_changes_no_break_behind_it() = runTest {
        val h = run(withTheDefaultMode())
        h.goTo(35 * MIN)
        h.says(PeriodKinds.NOT_ON_A_COMPUTER, 40, 50)
        h.goTo(55 * MIN)
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_5MIN))
    }

    /** *"A "mode rule" is the same as an element rule, but can add or remove elements only at the position of the chip"*. */
    @Test
    fun a_mode_rule_acts_wherever_the_chip_was_in_that_mode() = runTest {
        val h = run(account("- mode \"rest\" → \"gym\"\n- mode 1 → \"desk\""))
        h.lockedOver(20 * MIN, 41 * MIN)
        assertEquals(listOf(20L to 41L), h.laid("gym"), "where every device was locked")
        assertEquals(listOf(0L to 20L, 41L to 101L), h.laid("desk"), "and the other mode's elsewhere, on from the chip")
        // The app suspended, no device unlocked meanwhile.
        h.goTo(50 * MIN)
        h.sleeps(25 * MIN)
        assertEquals(listOf(20L to 41L, 50L to 75L), h.laid("gym"))
        assertEquals(listOf(0L to 20L, 41L to 50L, 75L to 135L), h.laid("desk"))
    }

    /** A mode rule about a task, and one about a break: the plan and the breaks follow the mode. */
    @Test
    fun a_mode_rule_says_who_runs_and_which_breaks_there_are() = runTest {
        val h = run(account("- mode 1 → \"Read\" and no \"5min break\""))
        fun who() = SchedulerDomain.planInForce(h.vm.state.value, h.now).mapTo(HashSet()) { h.vm.state.value.tasks[it.taskId]!!.title }
        assertEquals(setOf("Read"), who())
        h.goTo(40 * MIN)
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_5MIN), "due at 30 min, and refused in this mode")
        h.lock(true)
        assertEquals(setOf("Read", "Write", "Walk"), who(), "every device locked, the rule asks nothing")
    }

    /** *"The rules hold all at once"*, on the whole line: a break behind the chip is read like one ahead of it. */
    @Test
    fun a_rule_reads_the_breaks_that_were_taken() = runTest {
        // ("Read", which needs the eyes, may be in "gym": with nobody there the eyes would rest in it, and no break be due at its end)
        val gym = account("- \"5min break\" → \"gym\" on [r, r + 1h]")
        val h = run(SchedulerReducer.reduce(gym, SchedulerIntent.SetTaskResilience(gym.tasks.values.single { it.title == "Read" }.id, "gym", 1.0)))
        h.goTo(20 * MIN)
        assertEquals(listOf(0L to 30L, 35L to 80L), h.laid("gym"), "the one that ended half an hour before the app was opened, and the one due at 30 min")
        for (at in listOf(33, 36, 50, 80)) {
            h.goTo(at * MIN)
            assertEquals(listOf(0L to 30L, 35L to minOf(at + 60L, 95L)), h.laid("gym").map { (a, b) -> a to minOf(b, 95L) }.take(2), "at $at min")
        }
    }

    /** And a rule changed is one from there on: what was behind the chip stays. */
    @Test
    fun a_break_refused_until_the_rule_was_removed_comes_then() = runTest {
        val h = run(account("- mode 1 → no \"5min break\""))
        h.goTo(40 * MIN + 30 * SEC)
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.vm.dispatch(SchedulerIntent.SetUserRules(""))
        h.settle()
        h.goTo(42 * MIN)
        assertEquals(listOf(40 * 60L + 30), h.breaks(DynamicPeriods.LABEL_5MIN).map { it.first })
    }

    /** The user's block of [title] on `[from, to)`, in minutes from [T0]. */
    private fun SchedulerState.block(title: String, from: Long, to: Long): SchedulerState =
        SchedulerReducer.reduce(this, added(title, from, to))

    private fun SchedulerState.added(title: String, from: Long, to: Long) =
        SchedulerIntent.AddTaskPanel(
            tasks.values.single { it.title == title }.id, title, T0 + from * MIN, T0 + to * MIN, org.example.project.scheduler.model.PanelPins(existence = true),
        )

    private fun Run.blocks(title: String): List<Pair<Long, Long>> =
        vm.state.value.let { s -> s.panels.filter { it.taskId != null && s.tasks[it.taskId]?.title == title && SchedulerDomain.isUsersEdit(it) } }
            .sortedBy { it.startEpochMillis }.map { (it.startEpochMillis - T0) / MIN to (it.endEpochMillis - T0) / MIN }

    /** What the user's mode rules laid over their blocks. */
    private fun Run.refusals(): List<Triple<String, Long, Long>> =
        vm.state.value.panels.filter(org.example.project.scheduler.domain.ModesOverBlocks::isLaid)
            .sortedBy { it.startEpochMillis }.map { Triple(it.title, (it.startEpochMillis - T0) / MIN, (it.endEpochMillis - T0) / MIN) }

    /** *"Mode rules win over user edits"*, where the chip is: the block is back where the mode ends, and one ahead is not touched. */
    @Test
    fun a_mode_rule_wins_over_a_block_of_the_users_where_the_chip_is() = runTest {
        val h = run(account("- mode \"rest\" → no \"Walk\"").block("Walk", 10, 60).block("Walk", 90, 120))
        h.goTo(20 * MIN)
        assertEquals(listOf(10L to 60L, 90L to 120L), h.blocks("Walk"))
        val units = h.vm.state.value.histories.all().sumOf { (_, u) -> u.units.count { !it.delta.authoredByApp } }
        h.lock(true)
        assertEquals(listOf(Triple("no Walk", 20L, 60L)), h.refusals())
        assertEquals(listOf(10L to 20L, 90L to 120L), h.blocks("Walk"))
        h.goTo(40 * MIN)
        h.lock(false)
        h.goTo(45 * MIN)
        assertEquals(listOf(Triple("no Walk", 20L, 40L)), h.refusals())
        assertEquals(listOf(10L to 20L, 40L to 60L, 90L to 120L), h.blocks("Walk"))
        assertEquals(units, h.vm.state.value.histories.all().sumOf { (_, u) -> u.units.count { !it.delta.authoredByApp } }, "no edit of the user's")
    }

    /** What another device laid or cut, by locks this one does not see, is no reason to answer: they would in turn for ever. */
    @Test
    fun what_another_device_laid_is_left_as_it_is() = runTest {
        val h = run(account("- mode \"rest\" → no \"Walk\"").block("Walk", 10, 60))
        h.goTo(20 * MIN)
        h.vm.dispatch(SchedulerIntent.ModesOverBlocksAt(h.now, DynamicPeriods.MODE_AWAY))
        h.goTo(25 * MIN)
        assertEquals(listOf(Triple("no Walk", 20L, 60L)), h.refusals())
        // This one's own lock and unlock are.
        h.lock(true)
        h.goTo(30 * MIN)
        h.lock(false)
        h.goTo(35 * MIN)
        assertEquals(listOf(Triple("no Walk", 20L, 30L)), h.refusals())
        assertEquals(listOf(10L to 20L, 30L to 60L), h.blocks("Walk"))
    }

    /** The chip comes to the block in the mode, and what the rule asks for in its place is there. */
    @Test
    fun a_task_a_mode_rule_asks_for_takes_the_place_of_the_users_block() = runTest {
        val h = run(account("- mode 1 → \"Read\"").block("Walk", 10, 30))
        h.goTo(5 * MIN)
        assertEquals(listOf(10L to 30L), h.blocks("Walk"))
        h.goTo(15 * MIN)
        assertEquals(emptyList(), h.blocks("Walk"))
        assertEquals(listOf(Triple("no Walk", 10L, 30L)), h.refusals())
        assertEquals(listOf("Read"), h.vm.state.value.panels.filter { it.taskId != null && it.startEpochMillis <= h.now && h.now < it.endEpochMillis }.map { it.title })
        // The rule gone, so is what it did ahead of the chip.
        h.vm.dispatch(SchedulerIntent.SetUserRules(""))
        h.settle()
        h.goTo(16 * MIN)
        assertEquals(listOf(15L to 30L), h.blocks("Walk"))
    }

    /** A rule the block already satisfies, or an "or" it is one of, changes nothing; nor does a rule about something else. */
    @Test
    fun a_block_the_mode_rule_can_be_with_stays() {
        for (rule in listOf("mode 1 → \"Walk\"", "mode 1 → \"Read\" or \"Walk\"", "mode 1 → no \"Read\"", "mode \"rest\" → no \"Walk\"")) runTest {
            val h = run(account("- $rule").block("Walk", 0, 30))
            h.goTo(2 * MIN)
            assertEquals(emptyList(), h.refusals(), rule)
            assertEquals(1, h.blocks("Walk").size, rule)
        }
    }

    /** What the mode did is no edit: Ctrl+Z takes the user's block back whole, and nothing of it is left. */
    @Test
    fun undoing_the_block_a_mode_refused_leaves_nothing_of_it() = runTest {
        val h = run(account("- mode \"rest\" → no \"Walk\""))
        h.vm.dispatch(SchedulerIntent.FocusWindow(org.example.project.scheduler.state.HistoryWindow.Calendar))
        h.vm.dispatch(h.vm.state.value.added("Walk", 5, 60))
        h.settle()
        h.goTo(20 * MIN)
        h.lock(true)
        assertEquals(1, h.refusals().size)
        h.vm.dispatch(SchedulerIntent.Undo)
        h.settle()
        h.goTo(22 * MIN)
        h.lock(false)
        h.goTo(25 * MIN)
        assertEquals(emptyList(), h.blocks("Walk"))
        assertEquals(emptyList(), h.vm.state.value.hiddenPanels.filter { !it.record })
        assertEquals(emptyList(), h.refusals().filter { it.third > 22 })
    }

    /** A break they placed is not drawn where mode "reading a book" kept it out. */
    @Test
    fun a_break_the_user_placed_is_not_drawn_where_a_mode_refused_it() = runTest {
        val placed = SchedulerReducer.reduce(account(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.BREAK_5MIN, T0 + 10 * MIN, T0 + 25 * MIN))
        val h = run(placed)
        fun drawn() = h.vm.state.value.panels.filter { it.restrictiveKind == PeriodKinds.BREAK_5MIN && SchedulerDomain.isUsersEdit(it) }
            .map { (it.startEpochMillis - T0) / MIN to (it.endEpochMillis - T0) / MIN }
        h.goTo(5 * MIN)
        h.vm.dispatch(SchedulerIntent.SetLineMode(org.example.project.scheduler.domain.LineMode.ReadingABook, true))
        h.goTo(9 * MIN)
        assertEquals(listOf(10L to 25L), drawn())
        h.goTo(15 * MIN)
        assertEquals(emptyList(), drawn())
        h.vm.dispatch(SchedulerIntent.SetLineMode(org.example.project.scheduler.domain.LineMode.ReadingABook, false))
        h.settle()
        h.goTo(20 * MIN)
        assertEquals(listOf(15L to 25L), drawn())
        assertEquals(listOf(15 * 60L), h.toldOfBreaks().filter { it > 0 }, "it goes on from there")
    }

    /** Nothing to unlock from: the app was launched on a locked device. */
    @Test
    fun a_break_is_taken_on_a_device_locked_since_the_launch_and_told_to_nobody() = runTest {
        val h = run(unlocked = false)
        h.goTo(40 * MIN)
        assertEquals(DynamicPeriods.MODE_AWAY, h.engine.tpModeNow())
        assertEquals(listOf(30 * 60L to 35 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.lock(false)
        h.goTo(41 * MIN)
        assertEquals(listOf(30 * 60L to 35 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        assertEquals(emptyList(), h.toldOfBreaks())
    }

    /** A break that began behind the lock starts again at the return, an action: that is when there is somebody to tell. */
    @Test
    fun a_break_a_return_starts_again_is_told_then() = runTest {
        val h = run()
        h.goTo(29 * MIN)
        h.lock(true)
        h.told.clear()
        h.goTo(32 * MIN)
        assertEquals(emptyList(), h.toldOfBreaks())
        h.lock(false)
        h.goTo(33 * MIN)
        assertEquals(listOf(32 * 60L), h.toldOfBreaks(), "${h.told}")
        assertEquals(listOf(30 * 60L to 37 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN), "one band on the calendar")
    }

    /** *"Info is collected by the app as best as it can, within the limit of each platform"*: no lock is known there. */
    @Test
    fun a_device_that_cannot_tell_its_lock_is_never_at_rest() = runTest {
        val h = run(unlocked = false, tells = false)
        h.goTo(31 * MIN)
        assertEquals(DynamicPeriods.MODE_AT_SCREEN, h.engine.tpModeNow())
        assertEquals(listOf(30 * 60L to 35 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
    }

    /** *"if 1 mode transition happened, then run the generator again"*: at the return, where the lock moved what is planned. */
    @Test
    fun a_return_asks_for_the_run_the_lock_made_necessary() = runTest {
        val h = run()
        // No break was due in it.
        h.goTo(MIN)
        h.lockedOver(5 * MIN, 8 * MIN)
        val before = h.script
        h.goTo(9 * MIN)
        assertEquals(emptyList(), h.stages, "no run")
        assertEquals(before, h.script, "nor repair")
        // One was.
        val five = h.nextOf(DynamicPeriods.LABEL_5MIN)
        h.lockedOver(five - MIN, five + 3 * MIN)
        // (the return is an action in it: the run comes once that break has ended)
        h.goTo(five + 9 * MIN)
        assertTrue(h.stages.isNotEmpty(), "a run")
        assertEquals(five / SEC to (five + 8 * MIN) / SEC, h.breaks(DynamicPeriods.LABEL_5MIN).last(), "begun in the lock, whole from the return")
    }

    @Test
    fun a_script_whose_line_on_modes_the_user_removed_asks_for_nothing() = runTest {
        val h = run()
        h.goTo(MIN)
        val shown = ScriptInWords.textOf(h.vm.state.value, h.now)
        assertTrue("mode transition" in shown, shown)
        h.vm.dispatch(SchedulerIntent.EditScript(shown, shown.lines().filterNot { "mode transition" in it }.joinToString("\n"), h.now))
        assertNull(h.vm.state.value.editRefusal)
        val five = h.nextOf(DynamicPeriods.LABEL_5MIN)
        h.lockedOver(five - MIN, five + 3 * MIN)
        h.goTo(five + 3 * MIN + SEC)
        assertEquals(emptyList(), h.stages)
        assertEquals(five / SEC to (five + 8 * MIN) / SEC, h.breaks(DynamicPeriods.LABEL_5MIN).last(), "the break is where the rules have it all the same")
    }

    /** One notice a break; and one a rule of the user's places is told like any other. */
    @Test
    fun what_is_announced() = runTest {
        val rules = "- \"gym\" → \"eye rest and moving\" on [l, l + 15min]"
        // (the other one is due at 38 min)
        val h = run(SchedulerReducer.reduce(account(rules), SchedulerIntent.AddRestrictivePeriod("gym", T0 + 60 * MIN, T0 + 80 * MIN)), lastBreaks = 22)
        h.goTo(59 * MIN)
        assertEquals(h.breaks(DynamicPeriods.LABEL_5MIN).map { it.first }, h.toldOfBreaks())
        h.told.clear()
        h.goTo(61 * MIN)
        assertEquals(listOf(60L to 75L), h.laid(PeriodKinds.BREAK_5MIN))
        // (and warned of 30 s beforehand: "Default warning messages")
        assertEquals(listOf(60 * 60L - 30, 60 * 60L), h.told.map { it.first }, "${h.told}")
        assertEquals(listOf(60 * 60L), h.toldOfBreaks())
    }

    /** A break the line was in when every device went to sleep goes on to its end, and stays so once the pauses are read again. */
    @Test
    fun a_break_the_sleep_finds_the_line_in_goes_on() = runTest {
        val h = run()
        h.goTo(30 * MIN + 30 * SEC)
        assertEquals(listOf(30 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN).map { it.first })
        h.sleeps(40 * MIN)
        assertEquals(listOf(30 * 60L to 35 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.goTo(75 * MIN)
        assertEquals(listOf(30 * 60L to 35 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        assertEquals(95 * 60L, h.nextOf(DynamicPeriods.LABEL_5MIN) / SEC)
    }
}
