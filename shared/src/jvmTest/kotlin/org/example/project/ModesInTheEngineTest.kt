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
 * The modes of the chip in the running engine: with "resting when locked" alone on, as by default, nothing is asked of it while
 * a device of the account is unlocked, and while none is it has neither "exhausting the eyes" nor "looking 20 feet away"
 * (`docs/scheduler/default_scheduler_rules_english.md`): no break is there. Over a stretch the app was asleep the line went on
 * as it would have, the devices locked and unlocked as they were.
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
        var s = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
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

    private val breaksOfKind = listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)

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
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_20S), "Read, which the rule wants wherever the chip is in this mode, needs the eyes")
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
        assertTrue(h.breaks(DynamicPeriods.LABEL_20S).isNotEmpty(), "the rule says nothing of the others")
        h.vm.dispatch(SchedulerIntent.SetUserRules(""))
        h.settle()
        h.goTo(42 * MIN)
        assertEquals(listOf(40 * 60L + 30), h.breaks(DynamicPeriods.LABEL_5MIN).map { it.first })
    }

    /** Nothing to unlock from: the app was launched on a locked device. */
    @Test
    fun no_break_begins_on_a_device_locked_since_the_launch() = runTest {
        val h = run(unlocked = false)
        h.goTo(10 * MIN)
        assertEquals(DynamicPeriods.MODE_AWAY, h.engine.tpModeNow())
        for (label in breaksOfKind) assertEquals(emptyList(), h.breaks(label))
        h.lock(false)
        h.goTo(11 * MIN)
        assertEquals(listOf(10 * 60L to 10 * 60L + 20), h.breaks(DynamicPeriods.LABEL_20S))
    }

    /** *"Info is collected by the app as best as it can, within the limit of each platform"*: no lock is known there. */
    @Test
    fun a_device_that_cannot_tell_its_lock_is_never_at_rest() = runTest {
        val h = run(unlocked = false, tells = false)
        h.goTo(MIN)
        assertEquals(DynamicPeriods.MODE_AT_SCREEN, h.engine.tpModeNow())
        assertEquals(listOf(0L to 20L), h.breaks(DynamicPeriods.LABEL_20S))
    }

    /** *"if 1 mode transition happened, then run the generator again"*: at the return, where the lock moved what is planned. */
    @Test
    fun a_return_asks_for_the_run_the_lock_made_necessary() = runTest {
        val h = run()
        // No break was due in it.
        h.goTo(MIN)
        val next = h.nextOf(DynamicPeriods.LABEL_20S)
        h.lockedOver(next - 5 * MIN, next - 2 * MIN)
        val before = h.script
        h.goTo(next - MIN)
        assertEquals(emptyList(), h.stages, "no run")
        assertEquals(before, h.script, "nor repair")
        // Only the 20s one was.
        h.lockedOver(next - 30 * SEC, next + 2 * MIN)
        assertEquals(emptyList(), h.stages, "no run")
        assertEquals(GeneratedScript.By.Instantaneous to h.now, h.script.by to h.script.chipMillis, "laid again around it")
        h.goTo(next + 2 * MIN + SEC)
        assertEquals((next + 2 * MIN) / SEC, h.breaks(DynamicPeriods.LABEL_20S).last().first)
        // The 5min one was.
        val five = h.nextOf(DynamicPeriods.LABEL_5MIN)
        h.lockedOver(five - MIN, five + 3 * MIN)
        assertTrue(h.stages.isNotEmpty(), "a run")
        h.goTo(five + 3 * MIN + SEC)
        assertEquals((five + 3 * MIN) / SEC, h.breaks(DynamicPeriods.LABEL_5MIN).last().first)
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
        assertEquals((five + 3 * MIN) / SEC, h.breaks(DynamicPeriods.LABEL_5MIN).last().first, "the break is where the rules have it all the same")
    }

    /** A 15min break the user placed two minutes into the 5min one due there: both stand, as the plan knew them. */
    @Test
    fun a_5min_break_a_15min_one_meets_is_taken_and_asks_for_nothing() = runTest {
        // (the 5min one falls at 30 min)
        assertEquals(30 * 60L, run().nextOf(DynamicPeriods.LABEL_5MIN) / SEC)
        val h = run(SchedulerReducer.reduce(account(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.BREAK_15MIN, T0 + 32 * MIN, T0 + 47 * MIN)))
        h.goTo(29 * MIN)
        h.stages.clear()
        val before = h.script
        h.goTo(33 * MIN)
        assertEquals(listOf(30 * 60L to 35 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN))
        assertEquals(emptyList(), h.stages)
        assertEquals(before, h.script)
    }

    /** A longer break puts off the 20s one: one notice; and one a rule of the user's places is told like any other. */
    @Test
    fun what_is_announced() = runTest {
        val rules = "- \"gym\" → \"15min break\" on [l, l + 15min]"
        // (the 5min one is due at 38 min; the third 20s one, at 40, twenty minutes after it)
        val h = run(SchedulerReducer.reduce(account(rules), SchedulerIntent.AddRestrictivePeriod("gym", T0 + 60 * MIN, T0 + 80 * MIN)), lastBreaks = 22)
        h.goTo(37 * MIN)
        h.told.clear()
        h.goTo(39 * MIN)
        assertEquals(listOf(38 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN).map { it.first })
        assertEquals(1, h.told.size, "${h.told}")
        h.goTo(59 * MIN)
        assertEquals(emptyList(), h.breaks(DynamicPeriods.LABEL_20S).filter { it.first >= 37 * 60 }, "the 20s one is put off")
        h.told.clear()
        h.goTo(61 * MIN)
        assertEquals(listOf(60L to 75L), h.laid(PeriodKinds.BREAK_15MIN))
        assertEquals(listOf(60 * 60L), h.told.map { it.first }, "${h.told}")
    }

    /** A break the line was in when every device went to sleep ends there, and stays so once the pauses are read again. */
    @Test
    fun a_break_the_sleep_finds_the_line_in_ends_there_and_the_rest_answers_it() = runTest {
        val h = run()
        h.goTo(30 * MIN + 30 * SEC)
        assertEquals(listOf(30 * 60L), h.breaks(DynamicPeriods.LABEL_5MIN).map { it.first })
        h.sleeps(40 * MIN)
        assertEquals(listOf(30 * 60L to 30 * 60L + 30), h.breaks(DynamicPeriods.LABEL_5MIN))
        h.goTo(75 * MIN)
        assertEquals(listOf(30 * 60L to 30 * 60L + 30), h.breaks(DynamicPeriods.LABEL_5MIN))
        // The rest answers the 15min one, due two hours after the last: the next is counted from where it ended, the 20s break
        // at the landing with it.
        assertEquals((70 * MIN + 30 * SEC + 20 * SEC + 120 * MIN) / SEC, h.nextOf(DynamicPeriods.LABEL_15MIN) / SEC)
    }
}
