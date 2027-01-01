package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.example.project.scheduler.domain.Bedtime
import org.example.project.scheduler.domain.BedtimeDevices
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/** User 2027-01-01: *"In the calendar two minutes before a "sleep" block"*, it says it is sleep time and closes the app. */
class BedtimeTest {
    private val tz = TimeZone.currentSystemDefault()
    private val minute = 60_000L

    private fun at(day: Int, hh: Int, mm: Int): Long = LocalDateTime(2026, 7, day, hh, mm).toInstant(tz).toEpochMilliseconds()

    /** Wake at 07:00 every day, eight hours before it: bed at 23:00. */
    private val nights = SleepSchedule(wakeMinutes = 420, goalWakeMinutes = 420, sleepDurationMinutes = 480)
    private val sleeper = SchedulerState.empty().copy(sleep = nights)

    private fun period(id: String, start: Long, end: Long) =
        TaskPanel(id = id, taskId = null, title = "", startEpochMillis = start, endEpochMillis = end, sleep = true)

    @Test
    fun it_is_the_next_sleep_block_of_the_calendar() {
        assertEquals(TaskTimeRange(at(24, 23, 0), at(25, 7, 0)), Bedtime.nextSleep(sleeper, at(24, 12, 0), tz))
        // Its two minutes begun, it is the next night.
        assertEquals(at(25, 23, 0), Bedtime.nextSleep(sleeper, at(24, 22, 58), tz)?.startEpochMillis)
        assertNull(Bedtime.nextSleep(SchedulerState.empty(), at(24, 12, 0), tz))
        // A nap the user placed is a "sleep" block too; one that touches the night is the night's beginning.
        val nap = sleeper.copy(panels = sleeper.panels + period("nap", at(24, 14, 0), at(24, 14, 30)))
        assertEquals(at(24, 14, 0), Bedtime.nextSleep(nap, at(24, 12, 0), tz)?.startEpochMillis)
        val early = sleeper.copy(panels = sleeper.panels + period("early", at(24, 22, 0), at(24, 23, 0)))
        assertEquals(TaskTimeRange(at(24, 22, 0), at(25, 7, 0)), Bedtime.nextSleep(early, at(24, 12, 0), tz))
    }

    private class Run(val closed: MutableList<Long>, val armed: MutableList<SchedulerEngine.BedtimeArm?>, val vm: TaskSchedulerViewModel)

    private fun TestScope.run(start: Long, kind: DeviceKind, osAlarm: Boolean = false, devices: BedtimeDevices = BedtimeDevices.Every): Run {
        val time = testScheduler
        val clock = object : AppClock {
            override fun nowMillis(): Long = start + time.currentTime
        }
        val closed = ArrayList<Long>()
        val armed = ArrayList<SchedulerEngine.BedtimeArm?>()
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        vm.dispatch(SchedulerIntent.SetSleepSchedule(nights, LocalDate(2026, 7, 24).toEpochDays()))
        vm.dispatch(SchedulerIntent.SetBedtimeDevices(devices))
        SchedulerEngine(
            vm = vm, clock = clock, scope = backgroundScope, deviceKind = kind, screenActive = { true },
            closeForSleep = { closed += it }, scheduleBedtime = if (osAlarm) ({ armed += it }) else null,
        ).start()
        runCurrent()
        return Run(closed, armed, vm)
    }

    @Test
    fun a_desktop_says_it_and_closes_two_minutes_before() = runTest {
        val run = run(at(24, 22, 50), DeviceKind.Desktop)
        advanceTimeBy(7 * minute)
        runCurrent()
        assertEquals(emptyList(), run.closed)
        advanceTimeBy(minute + 10_000)
        runCurrent()
        assertEquals(listOf(at(25, 7, 0)), run.closed, "closed until the end of the night, once it was said")
        assertTrue(run.vm.state.value.notificationLog.any { Bedtime.TITLE in it.title }, "said")
    }

    @Test
    fun a_desktop_is_open_again_before_what_rings_in_the_night() = runTest {
        val run = run(at(24, 22, 50), DeviceKind.Desktop)
        run.vm.dispatch(SchedulerIntent.SetAlarms(listOf(AlarmEntry("alarm-1", timeOfDayMinutes = 6 * 60))))
        advanceTimeBy(8 * minute + 10_000)
        runCurrent()
        assertEquals(listOf(at(25, 5, 57)), run.closed)
    }

    @Test
    fun opened_in_its_two_minutes_or_in_the_night_it_stays_open() = runTest {
        val run = run(at(24, 22, 59), DeviceKind.Desktop)
        advanceTimeBy(20 * minute)
        runCurrent()
        assertEquals(emptyList(), run.closed)
    }

    @Test
    fun a_device_it_is_not_asked_of_stays_open() = runTest {
        val phoneOnly = run(at(24, 22, 50), DeviceKind.Desktop, devices = BedtimeDevices.Phone)
        val off = run(at(24, 22, 50), DeviceKind.Phone, devices = BedtimeDevices.Off)
        advanceTimeBy(20 * minute)
        runCurrent()
        assertEquals(emptyList(), phoneOnly.closed + off.closed)
    }

    @Test
    fun a_phone_hands_it_to_the_os_and_takes_it_back() = runTest {
        val run = run(at(24, 12, 0), DeviceKind.Phone, osAlarm = true, devices = BedtimeDevices.Phone)
        assertEquals(listOf<SchedulerEngine.BedtimeArm?>(SchedulerEngine.BedtimeArm(at(24, 22, 58), at(25, 7, 0))), run.armed)
        run.vm.dispatch(SchedulerIntent.SetBedtimeDevices(BedtimeDevices.Off))
        runCurrent()
        assertEquals(2, run.armed.size)
        assertNull(run.armed.last())
    }

    @Test
    fun the_setting_is_one_unit_kept_and_a_name_unknown_is_the_default() {
        val s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.SetBedtimeDevices(BedtimeDevices.Phone))
        val payload = SchedulerStateCodec.encode(s)
        val back = assertNotNull(SchedulerStateCodec.decode(payload))
        assertEquals(BedtimeDevices.Phone, back.bedtimeDevices)
        assertEquals(BedtimeDevices.Every, SchedulerReducer.reduce(back, SchedulerIntent.Undo).bedtimeDevices)
        assertEquals(BedtimeDevices.Every, SchedulerStateCodec.decode(payload.replace("\"bedtimeDevices\":\"Phone\"", "\"bedtimeDevices\":\"Watch\""))!!.bedtimeDevices)
    }
}
