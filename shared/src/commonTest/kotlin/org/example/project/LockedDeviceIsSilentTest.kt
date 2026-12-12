package org.example.project

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

/**
 * PRD §15: **a locked device says nothing** — nobody can read a notification or be spoken to at a lock screen, which is why
 * the break-over message for a locked device comes from the server's push (`docs/PAUSE_CUE_DELIVERY.md`). The plan itself
 * goes on: a lock moves nothing on the line.
 */
class LockedDeviceIsSilentTest {

    private val start = 5L * 24 * 60 * 60 * 1_000

    /**
     * TWO schedulable tasks and no night, so the plan has something to place at the now-line AND switches
     * between them as the line walks — a switch is what the cue announces, so one task would leave the
     * whole walk at one level and prove nothing either way.
     */
    private fun configure(vm: TaskSchedulerViewModel) {
        // Titling the last cell appends a fresh empty one, so the list is re-read between the two.
        listOf("Daily", "Other").forEach { title ->
            val cellIds = vm.state.value.lists[vm.state.value.rootListId]!!.cellIds
            val cellId = assertNotNull(
                cellIds.firstOrNull { vm.state.value.cells[it]?.taskId == null },
                "no empty cell left to title",
            )
            vm.dispatch(SchedulerIntent.SetCellTitle(cellId, title))
        }
        vm.dispatch(SchedulerIntent.SetSleepSchedule(SleepSchedule(sleepDurationMinutes = 0), todayEpochDay = 5L))
    }

    private fun taskNotifications(vm: TaskSchedulerViewModel) =
        vm.state.value.notificationLog.filter { it.title == "Task to do now" }

    @Test
    fun a_locked_device_is_told_nothing() = runTest {
        val scheduler = testScheduler
        var unlocked = false
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine = SchedulerEngine(
            vm = vm,
            clock = object : AppClock { override fun nowMillis(): Long = start + scheduler.currentTime },
            scope = backgroundScope,
            deviceKind = DeviceKind.Desktop,
            screenActive = { unlocked },
            speak = {},
        )
        configure(vm)
        engine.start()
        advanceTimeBy(2_000)
        runCurrent()

        // Well past the 15-min pose the bars owe at the origin, so the now-line is inside a task panel the
        // whole second half of this walk — the sweep has a task to announce and stays silent anyway.
        repeat(80) {
            advanceTimeBy(30_000)
            runCurrent()
        }

        assertTrue(
            taskNotifications(vm).isEmpty(),
            "a locked device announced ${taskNotifications(vm).map { it.message }}",
        )

        // ...and it is suppressed, not spent: the level is left untouched, so the task is announced the
        // moment the machine is unlocked again rather than being lost to a de-dupe nobody heard.
        unlocked = true
        engine.onPlatformActivityChanged()
        repeat(4) {
            advanceTimeBy(30_000)
            runCurrent()
        }
        assertEquals(
            listOf("Daily"),
            taskNotifications(vm).map { it.message },
            "the task the user came back to was never announced",
        )
    }
}
