package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.state.NotificationTitles
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.NextBreakState
import org.example.project.scheduler.sync.PauseCueGateway
import org.example.project.scheduler.sync.PresenceState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/default_scheduler_rules_english.md`: *"a point in time with a user action on a device also has "exhausting
 * the eyes""* — a break the user acts in is cut there and starts again right after, through the running engine: what is banked,
 * what is announced, what the server is told.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserActionInTheEngineTest {
    private val SEC = 1_000L
    private val MIN = 60 * SEC
    private val T0 = 1_700_000_000_000L

    private val clockBefore = SchedulerReducer.clock

    @AfterTest
    fun restore() {
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.clock = clockBefore
    }

    private class Gateway : PauseCueGateway {
        val breakWrites = mutableListOf<NextBreakState>()
        override val signedIn = true
        override val deviceId = "d1"
        override val realtimeUrl = ""
        override val realtimeApiKey = ""
        override fun realtimeAuth(): Pair<String, String>? = null
        override suspend fun refreshRealtimeAuth() = Unit
        override suspend fun claimLastPhone() = Unit
        override suspend fun registerPushToken(kind: String, platform: String, token: String) = Unit
        override suspend fun publishPresence(state: PresenceState): Int? = null
        override suspend fun publishNextBreak(state: NextBreakState) { breakWrites += state }
        override suspend fun notifyScreenOff() = Unit
        override suspend fun publishAccountState(sleeping: Boolean, wakeAtMillis: Long?) = Unit
    }

    private class Harness(val engine: SchedulerEngine, val vm: TaskSchedulerViewModel, val gateway: Gateway) {
        fun breaks(label: String, from: Long) = engine.frozenBreaks.value!!.breaks.filter { it.label == label && it.startMillis >= from }.map { it.startMillis - from to it.endMillis - from }
        fun said(title: String) = vm.state.value.notificationLog.filter { it.title == title }
    }

    /** An engine started at [T0], the three breaks all ended [agoMillis] before, at work on a task that needs the eyes since. */
    private fun TestScope.harness(agoMillis: Long, lastActionBetween: ((Long, Long) -> Long?)? = null): Harness {
        val scheduler = testScheduler
        val empty = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val vm =
            TaskSchedulerViewModel(
                initial = SchedulerReducer.reduce(empty, SchedulerIntent.SetCellTitle(empty.lists[empty.rootListId]!!.cellIds[0], "A")).worked("A", T0 - agoMillis, T0),
                store = null, saveDispatcher = Dispatchers.Default,
            )
        val gateway = Gateway()
        val clock = object : AppClock { override fun nowMillis(): Long = T0 + scheduler.currentTime }
        SchedulerReducer.clock = clock
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = clock,
                scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job])),
                deviceKind = DeviceKind.Desktop,
                tz = TimeZone.UTC,
                screenActive = { true },
                speak = {},
                postNotification = { _, _, _ -> },
                runReachMillis = 60 * MIN,
                pauseCue = gateway,
                lastActionBetween = lastActionBetween,
                frozenBreakStore = object : FrozenScreenBreakStore {
                    override fun loadFrozenScreenBreaks(): FrozenScreenBreaks = anchoredRecord(T0 - agoMillis).copy(untilMillis = T0, lineMillis = T0)
                    override fun saveFrozenScreenBreaks(
                        added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
                    ) = Unit
                },
            )
        engine.start()
        runCurrent()
        return Harness(engine, vm, gateway)
    }

    private fun TestScope.goTo(atMillis: Long) {
        testScheduler.advanceTimeBy(atMillis - testScheduler.currentTime)
        runCurrent()
    }

    @Test
    fun an_action_in_a_break_starts_it_again_without_announcing_it_again() = runTest {
        val h = harness(agoMillis = 58 * MIN)
        val due = T0 + 2 * MIN
        goTo(3 * MIN)
        assertEquals(listOf(0L to 5 * MIN), h.breaks(DynamicPeriods.LABEL_5MIN, due), "the line entered it where it fell")
        val started = h.said(NotificationTitles.SCREEN_BREAK).size
        // The user goes on working for two minutes, one action every thirty seconds.
        for (k in 0 until 5) {
            goTo(3 * MIN + k * 30 * SEC)
            h.engine.userAction()
            runCurrent()
        }
        val last = 5 * MIN
        goTo(last + 4 * MIN)
        assertEquals(started, h.said(NotificationTitles.SCREEN_BREAK).size, "a break started again is not announced again")
        goTo(last + 6 * MIN)
        assertEquals(last + 5 * MIN - 2 * MIN, h.breaks(DynamicPeriods.LABEL_5MIN, due).maxOf { it.second }.let { it - it % SEC }, "five whole minutes from the last action")
    }

    @Test
    fun resume_work_is_said_once_the_20s_break_was_really_taken() = runTest {
        val h = harness(agoMillis = 30 * MIN)
        goTo(10 * SEC)
        h.engine.userAction()
        goTo(25 * SEC)
        assertEquals(emptyList(), h.said(NotificationTitles.SCREEN_BREAK_OVER), "cut at 10 s, it is not over at 20 s")
        goTo(35 * SEC)
        assertEquals(listOf(T0 + 30 * SEC), h.said(NotificationTitles.SCREEN_BREAK_OVER).map { it.timeMillis - it.timeMillis % SEC })
    }

    /**
     * *"As soon as $i_c$ has a schedule that … doesn't satisfy docs\scheduler\, the instantaneous scheduler starts"*: the
     * break the action moved right is where the plan had its tasks. So it repairs the plan at the action, and at most once a
     * minute while the user goes on.
     */
    @Test
    fun an_action_in_a_break_has_the_plan_repaired_at_once_and_once_a_minute_at_most() = runTest {
        val h = harness(agoMillis = 58 * MIN)
        goTo(3 * MIN - 1)
        fun runs() = SchedulerDomain.planInForce(h.vm.state.value, T0 + testScheduler.currentTime).map { it.startMillis - T0 to it.endMillis - T0 }
        assertEquals(7 * MIN, runs().first().first, "the plan has its hole where the break falls, 2 to 7 min: ${runs().take(3)}")
        val scripts = ArrayList<GeneratedScript>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { h.vm.state.map { it.script }.distinctUntilChanged().drop(1).collect { scripts += it } }
        goTo(3 * MIN)
        h.engine.userAction()
        testScheduler.advanceTimeBy(1_000)
        runCurrent()
        assertEquals(8 * MIN, runs().first().first.let { it - it % SEC }, "the hole is where the break is now, 3 to 8 min: ${runs().take(3)}")
        assertTrue(scripts.any { it.by == GeneratedScript.By.Instantaneous }, "by the instantaneous scheduler's script: ${scripts.map { it.by }}")
        // Two minutes more of it, an action every ten seconds.
        for (k in 1..12) {
            goTo(3 * MIN + k * 10 * SEC)
            h.engine.userAction()
            runCurrent()
        }
        goTo(7 * MIN)
        val repairs = scripts.count { it.by == GeneratedScript.By.Instantaneous }
        assertTrue(repairs in 2..4, "$repairs repairs for thirteen actions in two minutes")
        assertEquals(10 * MIN, runs().first().first.let { it - it % SEC }, "the last one answered the last action: ${runs().take(3)}")
    }

    @Test
    fun an_action_outside_every_rest_changes_nothing() = runTest {
        val h = harness(agoMillis = 10 * MIN)
        goTo(2 * MIN)
        val before = h.engine.frozenBreaks.value
        h.engine.userAction()
        runCurrent()
        assertEquals(before, h.engine.frozenBreaks.value)
    }

    @Test
    fun working_through_a_break_is_not_a_server_write_per_action() = runTest {
        val h = harness(agoMillis = 118 * MIN)
        goTo(3 * MIN)
        assertTrue(h.breaks(DynamicPeriods.LABEL_15MIN, T0).isNotEmpty(), "the line is in the 15min break: ${h.engine.frozenBreaks.value?.breaks}")
        val written = h.gateway.breakWrites.size
        for (k in 0 until 12) {
            goTo(3 * MIN + k * 30 * SEC)
            h.engine.userAction()
            runCurrent()
        }
        goTo(10 * MIN)
        // (one: the 5min break that stood with it is gone at the first action)
        assertTrue(h.gateway.breakWrites.size <= written + 1, "${h.gateway.breakWrites.drop(written)}")
    }

    /**
     * Cases 2 and 3 of the breaks: with "resting when locked", on by default, no break is at the chip where every device is locked, and any of
     * them is over once the eyes have rested 15 minutes; with "looking 20 feet away when locked" the one due goes on behind the lock.
     * The server says when "the pause is over": it is told which, at the switch.
     */
    @Test
    fun the_server_is_told_how_long_a_lock_has_to_last_in_the_modes_there_are() = runTest {
        val h = harness(agoMillis = 58 * MIN)
        goTo(1 * MIN)
        fun told() = h.gateway.breakWrites.last().let { it.fiveMinDueMillis to it.fifteenMinDueMillis }
        val five = T0 + 2 * MIN
        val fifteen = T0 + 62 * MIN
        assertEquals<Any?>(null to five, told(), "resting when locked")
        h.vm.dispatch(SchedulerIntent.SetLineMode(LineMode.LookingWhenLocked, true))
        goTo(1 * MIN + 5 * SEC)
        assertEquals<Any?>(five to fifteen, told(), "looking 20 feet away when locked: each its own length")
        h.vm.dispatch(SchedulerIntent.SetLineMode(LineMode.NoBreak, true))
        goTo(1 * MIN + 10 * SEC)
        assertEquals<Any?>(null to null, told(), "no break: a lock rests nobody's eyes")
        h.vm.dispatch(SchedulerIntent.SetLineMode(LineMode.NoBreak, false))
        h.vm.dispatch(SchedulerIntent.SetLineMode(LineMode.LookingWhenLocked, false))
        goTo(1 * MIN + 15 * SEC)
        assertEquals<Any?>(null to five, told(), "as before")
    }

    /**
     * *"a point in time with a user action on a device also has "exhausting the eyes""*, whatever is left around it: the work behind the
     * chip removed, the time it took is no rest where the user kept acting.
     */
    @Test
    fun the_work_removed_the_users_actions_still_say_the_eyes_were_used() = runTest {
        val h = harness(agoMillis = 10 * MIN)
        for (m in 0..40) {
            goTo(m * MIN)
            h.engine.userAction()
            runCurrent()
        }
        h.vm.dispatch(SchedulerIntent.RemovePastTasks(T0 + 40 * MIN))
        goTo(41 * MIN)
        assertTrue(h.vm.state.value.tasks.values.all { t -> t.record.none { it.startEpochMillis < T0 + 40 * MIN } }, "the past is empty")
        // Before the first of them nothing says the eyes were used any more: that is where the rest ends. Not at the last one, 40 minutes on.
        goTo(62 * MIN)
        assertEquals(listOf(60 * MIN to 65 * MIN), h.breaks(DynamicPeriods.LABEL_5MIN, T0), "an hour after the first action: ${h.engine.frozenBreaks.value?.breaks}")
    }

    @Test
    fun a_phone_is_asked_once_whether_it_was_used_before_the_break_counts_as_taken() = runTest {
        val asked = mutableListOf<Pair<Long, Long>>()
        val used = T0 + 4 * MIN
        val h = harness(agoMillis = 58 * MIN) { from, until -> asked += from to until; used.takeIf { it in from until until } }
        goTo(6 * MIN)
        val early = asked.size
        goTo(7 * MIN + 30 * SEC)
        assertEquals(early + 1, asked.size, "asked when the break was about to end, and once: ${asked.map { it.first - T0 to it.second - T0 }}")
        assertEquals(used + 5 * MIN - T0, h.breaks(DynamicPeriods.LABEL_5MIN, T0).maxOf { it.second }.let { it - it % SEC }, "it starts again from that use")
    }
}
