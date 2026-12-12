package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * Account 3, 2026-10-05: **no Sleep period anywhere in the past**. The computer is shut down every night, so the app
 * starts each morning AFTER the night, and past sleep was recorded only for what elapsed "while this session ran" —
 * which, on such a machine, is never a night. (A quota read 64.5 % for it, the nights counted as time at work.)
 *
 * The LINE freezes the Sleep period it crosses, and the restart catch-up walks the stretch the app did not run in: so the
 * night is frozen by that walk. "sleep" is the schedule's: no lock and no screen in use takes it away.
 */
class PastSleepAfterShutdownTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    // 2023-11-15 12:00 UTC; the night before it is 23:00 → 07:30 (the default schedule).
    private val NOON = 1_700_049_600_000L
    private val CLOSED = NOON - 10 * HOUR // 02:00, three hours into the night
    private val WAKE = NOON - 4 * HOUR - 30 * MIN // 07:30

    @AfterTest
    fun resetSeams() {
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
    }

    private class MemoryBreaks(val frozen: FrozenScreenBreaks?) : FrozenScreenBreakStore {
        override fun loadFrozenScreenBreaks() = frozen
        override fun saveFrozenScreenBreaks(
            added: List<BankedBreak>,
            untilMillis: Long,
            lineMillis: Long,
            pruneBeforeMillis: Long,
            removed: List<BankedBreak>,
            machine: BreakMachine.State?,
        ) {}
    }

    private class MemorySessions(first: ActiveSessionRecord) : ActiveSessionStore {
        private val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>().apply { put(first.deviceId to first.startMillis, first) }
        @Synchronized override fun loadActiveSessions() = rows.values.sortedBy { it.startMillis }
        @Synchronized override fun saveActiveSessions(records: List<ActiveSessionRecord>) {
            records.forEach { rows[it.deviceId to it.startMillis] = it }
        }
        @Synchronized override fun deleteActiveSessionsForDevice(deviceId: String) {
            rows.keys.removeAll { it.first == deviceId }
        }
    }

    /** Starts the app at noon, last run until 02:00, the OS answering [locked]; the past Sleep it then holds. */
    private fun sleepRecordedAfterRestart(locked: List<DeviceSleepGap>?): List<TaskTimeRange> {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        s = s.copy(sleep = SleepSchedule(), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val machine =
            anchoredMachine(CLOSED, SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS))
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val vm = TaskSchedulerViewModel(initial = s, store = null, saveDispatcher = Dispatchers.Default)
            val engine =
                SchedulerEngine(
                    vm = vm,
                    clock = object : AppClock { override fun nowMillis(): Long = NOON },
                    scope = scope,
                    tz = TimeZone.UTC,
                    screenActive = { true },
                    speak = {},
                    postNotification = { _, _, _ -> },
                    clearNotifications = {},
                    lockedIntervalsQuery = { _, _ -> locked },
                    frozenBreakStore = MemoryBreaks(FrozenScreenBreaks(emptyList(), CLOSED, CLOSED, machine = machine)),
                    // The evening before, at work until the app was closed.
                    activeSessionStore = MemorySessions(ActiveSessionRecord("evening", CLOSED - 6 * HOUR, CLOSED, CLOSED)),
                )
            engine.start()
            // The walk waits for the OS's answer off the caller's thread.
            val deadline = System.currentTimeMillis() + 20_000
            while ((engine.frozenBreaks.value?.machine?.atMillis ?: Long.MIN_VALUE) < NOON - 1_000L) {
                assertTrue(System.currentTimeMillis() < deadline, "the catch-up never walked the line to the clock")
                Thread.sleep(20)
            }
            Thread.sleep(300)
            return vm.state.value.panels
                .filter { it.sleep && !it.id.startsWith("sleep/") && it.endEpochMillis <= NOON }
                .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun the_scheduled_night_the_app_was_closed_over_is_recorded_as_sleep_whatever_the_locks_say() {
        for (locked in listOf(listOf(DeviceSleepGap(CLOSED, NOON)), emptyList(), null)) {
            assertEquals(listOf(TaskTimeRange(WAKE - 8 * HOUR - 30 * MIN, WAKE)), sleepRecordedAfterRestart(locked), "the whole night, the hours before the app was closed with it")
        }
    }

    /** A device asleep with the app in it: the wake's fast move, from 22:00 to noon, [atScreen] walked in mode 1. */
    private fun sleepFrozenByWake(atScreen: List<TaskTimeRange>): List<TaskTimeRange> {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        s = s.copy(sleep = SleepSchedule(), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val vm = TaskSchedulerViewModel(initial = s, store = null, saveDispatcher = Dispatchers.Default)
            val engine =
                SchedulerEngine(
                    vm = vm,
                    clock = object : AppClock { override fun nowMillis(): Long = NOON },
                    scope = scope,
                    tz = TimeZone.UTC,
                    screenActive = { true },
                    speak = {},
                    postNotification = { _, _, _ -> },
                    clearNotifications = {},
                )
            engine.reportTimeGap(NOON - 14 * HOUR, NOON, atScreenSpans = atScreen)
            return vm.state.value.panels
                .filter { it.sleep && !it.id.startsWith("sleep/") && it.endEpochMillis <= NOON }
                .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun the_fast_move_of_a_wake_freezes_the_whole_sleep_period_it_crosses() {
        assertEquals(listOf(TaskTimeRange(NOON - 13 * HOUR, WAKE)), sleepFrozenByWake(emptyList()), "23:00 → 07:30")
    }

}
