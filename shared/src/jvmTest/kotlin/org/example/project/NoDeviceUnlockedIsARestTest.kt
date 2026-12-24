package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"for each period no device associated with the account at that time was
 * unlocked, there is a no "exhausting the eyes" period"* — read by the rules of the breaks like any other rest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoDeviceUnlockedIsARestTest {
    private val MIN = 60_000L
    private val T0 = 1_700_000_000_000L
    private var unlocked = true

    @AfterTest
    fun restore() = org.example.project.scheduler.state.SchedulerReducer.let { it.frozenScreenBreaks = { null } }

    private class Sessions : ActiveSessionStore {
        val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>()
        override fun loadActiveSessions() = rows.values.sortedBy { it.startMillis }
        override fun saveActiveSessions(records: List<ActiveSessionRecord>) = records.forEach { rows[it.deviceId to it.startMillis] = it }
        override fun deleteActiveSessionsForDevice(deviceId: String) { rows.keys.removeAll { it.first == deviceId } }
    }

    /** The three breaks ended thirty minutes before [T0]; every device locked over [lock], in minutes. */
    private fun TestScope.after(lock: LongRange): SchedulerEngine {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(
            initial = SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS),
            store = null, saveDispatcher = Dispatchers.Default,
        )
        val sessions = Sessions().apply { saveActiveSessions(listOf(ActiveSessionRecord("local", T0 - 30 * MIN, T0, T0, "desktop"))) }
        val engine = SchedulerEngine(
            vm = vm,
            clock = object : AppClock { override fun nowMillis(): Long = T0 + scheduler.currentTime },
            scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job])),
            deviceKind = DeviceKind.Desktop,
            tz = TimeZone.UTC,
            screenActive = { unlocked },
            speak = {},
            postNotification = { _, _, _ -> },
            runReachMillis = 60 * MIN,
            activeSessionStore = sessions,
            frozenBreakStore = object : FrozenScreenBreakStore {
                override fun loadFrozenScreenBreaks() = anchoredRecord(T0 - 30 * MIN).copy(untilMillis = T0, lineMillis = T0)
                override fun saveFrozenScreenBreaks(
                    added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
                ) = Unit
            },
        )
        engine.start()
        settle()
        for ((at, open) in listOf(lock.first to false, lock.last to true)) {
            moveTo(at)
            unlocked = open
            engine.onPlatformActivityChanged()
            settle()
        }
        return engine
    }

    /** What the engine calculates off its own thread is done. */
    private fun TestScope.settle() = repeat(20) { runCurrent(); Thread.sleep(10); runCurrent() }

    /** A minute at a time: the open session's end follows the line tick by tick. */
    private fun TestScope.moveTo(minute: Long) {
        while (testScheduler.currentTime < minute * MIN) {
            testScheduler.advanceTimeBy(minOf(MIN, minute * MIN - testScheduler.currentTime))
            repeat(3) { runCurrent(); Thread.sleep(3); runCurrent() }
        }
        settle()
    }

    private fun fives(engine: SchedulerEngine) =
        engine.frozenBreaks.value!!.breaks.filter { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis >= T0 }.map { (it.startMillis - T0) / MIN to (it.endMillis - T0) / MIN }

    private fun TestScope.nextFive(engine: SchedulerEngine, until: Long): Long {
        moveTo(until)
        return fives(engine).last().first
    }

    @Test
    fun an_hour_is_counted_from_the_end_of_a_lock_of_fifteen_minutes() = runTest {
        val engine = after(5L..33L)
        assertEquals(emptyList(), fives(engine), "none was due: the rest answers it")
        assertEquals(93L, nextFive(engine, 94))
    }

    /** *"The chip is excluded if in mode "rest""* (2026-12-23): no break falls due while every device is locked, and none is behind the chip then. */
    @Test
    fun a_break_due_in_a_shorter_lock_starts_at_its_end() = runTest {
        val engine = after(28L..38L)
        assertEquals(emptyList(), fives(engine), "none in the lock")
        moveTo(39)
        assertEquals(listOf(38L to 43L), fives(engine), "away ${engine.frozenBreaks.value!!.away.map { (it.startEpochMillis - T0) / 1000 to (it.endEpochMillis - T0) / 1000 }.takeLast(3)}, sessions ${engine.activeSessions.value.map { (it.startMillis - T0) / 1000 to (it.endMillis - T0) / 1000 }}")
        // (a short lock does not restart the two hours: the 15min break comes at 90, and takes the place of the 5min one)
        assertEquals(38L, nextFive(engine, 94))
        assertEquals(listOf(90L), engine.frozenBreaks.value!!.breaks.filter { it.label == DynamicPeriods.LABEL_15MIN && it.startMillis >= T0 }.map { (it.startMillis - T0) / MIN })
    }

    @Test
    fun the_line_was_in_mode_rest_where_the_app_ran_on_no_unlocked_device() {
        val phone = ActiveSessionRecord("p", 10, 20, 20, "phone")
        assertEquals(listOf(TaskTimeRange(20, 30)), DeviceAssociation.awayStretches(listOf(phone), 0, 30), "nothing is known before the window")
        val before = phone.copy(startMillis = -9, endMillis = -5)
        assertEquals(listOf(TaskTimeRange(0, 10), TaskTimeRange(20, 30)), DeviceAssociation.awayStretches(listOf(before, phone), 0, 30))
        // The app was closed from 20 on, the phone unlocked until 28: *"when the app wakes up … advancing rapidly in mode "rest""*.
        val os = phone.copy(deviceId = "p/os", startMillis = 5, endMillis = 28)
        assertEquals(listOf(TaskTimeRange(5, 10), TaskTimeRange(20, 30)), DeviceAssociation.awayStretches(listOf(before, phone, os), 0, 30).map { TaskTimeRange(maxOf(it.startEpochMillis, 5), it.endEpochMillis) })
        // Before the app first ran there, its record of locks is all there is to look at.
        assertEquals(listOf(TaskTimeRange(3, 5), TaskTimeRange(20, 30)), DeviceAssociation.awayStretches(listOf(phone, os, os.copy(startMillis = 1, endMillis = 3)), 0, 30))
        // Another device in use answers for the account.
        assertEquals(emptyList(), DeviceAssociation.awayStretches(listOf(before, phone, ActiveSessionRecord("d", 0, 30, 30, "desktop")), 0, 30))
        assertTrue(DeviceAssociation.awayStretches(emptyList(), 0, 30).isEmpty())
    }
}
