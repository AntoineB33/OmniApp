package org.example.project.quota

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.domain.TimelineLevels
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock

/**
 * Two devices of one account syncing through the real engine (`FakeSupabase`), 2026-11-03:
 *  - **an edit session is local until it ends**: a device typing a title while the other one pushes keeps typing, and no
 *    half-typed letter's task lands in any cell of either device (`sync-and-accounts.md`);
 *  - **an id is unique across the devices**: two tasks made at once on two devices stay two tasks;
 *  - **the calendar is one line, made of the edits of both in the order they were made** (2026-12-24,
 *    `docs/scheduler/scheduler_requirements.md`; every case at random: `CalendarEditsOnTwoDevicesTest`).
 */
class TwoDevicesEditTest {
    private val t0 = 1_788_343_200_000L

    private val hour = 3_600_000L

    private class Pair2(val scenario: QuotaScenario, val desktop: QuotaScenario.Device, val phone: QuotaScenario.Device) {
        val both get() = listOf(desktop, phone)
    }

    private fun TestScope.devices(): Pair2 {
        val server = FakeSupabase({ t0 + testScheduler.currentTime })
        val scenario = QuotaScenario(this, server, QuotaScenario.Millis(t0))
        val desktop = scenario.Device("desktop", "user-two", QuotaScenario.account(topLevel = 4, children = 2), DeviceKind.Desktop)
        scenario.pass(60_000L)
        val phone = scenario.Device("phone", "user-two", SchedulerState.empty(), DeviceKind.Phone)
        scenario.pass(60_000L)
        return Pair2(scenario, desktop, phone)
    }

    /** [intent] reduced on [device], under its own id: the reducer's id is one global, the devices share a JVM here. */
    private fun on(device: QuotaScenario.Device, intent: SchedulerIntent) {
        SchedulerReducer.deviceId = { device.id }
        device.dispatch(intent)
    }

    private fun held(state: SchedulerState): List<String> =
        state.cells.values.mapNotNull { it.taskId }.mapNotNull { state.tasks[it]?.title }

    @Test
    fun typing_survives_the_other_device_pushing_and_leaves_no_letter_behind() = runTest(timeout = 5.minutes) {
        val d = devices()
        try {
            val cell = d.desktop.state.cells.values.first { it.taskId != null && d.desktop.state.tasks[it.taskId]?.title?.startsWith("Area") == true }.id
            on(d.desktop, SchedulerIntent.BeginEdit(cell))
            val title = "Fresh name"
            for (i in 1..title.length) {
                on(d.desktop, SchedulerIntent.UpdateEditText(title.take(i)))
                if (i == 3) {
                    // The phone edits and pushes; the desktop is poked mid-session.
                    val any = d.phone.state.tasks.values.first { it.title.startsWith("Area") }.id
                    on(d.phone, SchedulerIntent.SetTaskMinimumTime(any, 37))
                }
                d.scenario.pass(2_000L)
            }
            assertEquals(title, d.desktop.state.editSession?.draftText, "the session went on through the other device's push")
            on(d.desktop, SchedulerIntent.ExitEdit(EditExitNavigation.Stay))
            d.scenario.pass(30_000L)

            for (device in listOf(d.desktop, d.phone)) {
                val s = device.state
                assertNull(s.editSession)
                val letters = (1 until title.length).map { title.take(it) }
                assertTrue(held(s).none { it in letters }, "${device.id}: a half-typed title in a cell: ${held(s).filter { it in letters }}")
                assertTrue(title in held(s), "${device.id} has the title")
                assertTrue(s.tasks.values.any { it.minimumMinutes == 37 }, "${device.id}: the phone's edit, owed during the session, went through")
            }
        } finally {
            SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
        }
    }

    @Test
    fun two_tasks_made_at_once_on_two_devices_stay_two() = runTest(timeout = 5.minutes) {
        val d = devices()
        try {
            fun placeholder(s: SchedulerState, n: Int): CellId =
                s.tasks.values.filter { it.title.startsWith("Area") }.sortedBy { it.title }[n].childListId!!.let { s.lists[it]!!.cellIds.last() }
            on(d.desktop, SchedulerIntent.SetCellTitle(placeholder(d.desktop.state, 0), "Made on the desktop"))
            on(d.phone, SchedulerIntent.SetCellTitle(placeholder(d.phone.state, 1), "Made on the phone"))
            d.scenario.pass(30_000L)
            for (device in listOf(d.desktop, d.phone)) {
                val s = device.state
                val desk = s.tasks.values.filter { it.title == "Made on the desktop" }
                val phone = s.tasks.values.filter { it.title == "Made on the phone" }
                assertEquals(1, desk.size, "${device.id}: ${desk.map { it.id }}")
                assertEquals(1, phone.size, "${device.id}: ${phone.map { it.id }}")
                assertNotEquals(desk.single().id, phone.single().id)
                assertEquals(1, s.cells.values.count { it.taskId == desk.single().id })
                assertEquals(1, s.cells.values.count { it.taskId == phone.single().id })
            }
        } finally {
            SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
        }
    }

    /** The blocks placed by hand, tomorrow from this hour on, by their title: those shown and those hidden. */
    private fun line(device: QuotaScenario.Device): Pair<List<String>, List<String>> {
        val from = t0 + 24 * hour
        fun of(p: TaskPanel) = "${p.title.ifBlank { p.restrictiveKind }} ${(p.startEpochMillis - from) / hour}-${(p.endEpochMillis - from) / hour}"
        fun there(p: TaskPanel) = p.startEpochMillis >= from && p.endEpochMillis <= from + 12 * hour
        return device.state.panels.filter { TimelineLevels.participates(it) && there(it) }.map(::of).sorted() to
            device.state.hiddenPanels.filter { !it.record && there(it.panel) }.map { of(it.panel) }.sorted()
    }

    private fun place(device: QuotaScenario.Device, title: String, from: Int, to: Int) {
        val task = device.state.tasks.values.first { it.title == title }
        on(device, SchedulerIntent.AddTaskPanel(task.id, title, t0 + (24 + from) * hour, t0 + (24 + to) * hour, PanelPins(existence = true)))
    }

    private fun move(device: QuotaScenario.Device, title: String, from: Int, to: Int) {
        val block = device.state.panels.first { TimelineLevels.participates(it) && it.title == title }
        on(device, SchedulerIntent.UpdateTaskPanel(block.id, block.taskId, title, t0 + (24 + from) * hour, t0 + (24 + to) * hour, PanelPins(existence = true)))
    }

    private fun Pair2.check(what: String, shown: List<String>, hidden: List<String> = emptyList()) {
        scenario.pass(30_000L)
        for (device in both) assertEquals(shown to hidden, line(device), "$what: ${device.id}")
    }

    @Test
    fun the_calendar_edits_of_two_devices_make_one_line_whichever_syncs_first() = runTest(timeout = 5.minutes) {
        val clock = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = t0 + testScheduler.currentTime }
        val d = devices()
        val (a, b) = "Area 0 task 0" to "Area 0 task 1"
        try {
            // Each places a block, unaware of the other's: the phone's is the later, over the desktop's.
            place(d.desktop, a, 1, 5)
            d.scenario.pass(100L)
            place(d.phone, b, 3, 7)
            d.check("the newer is over the older", listOf("$a 1-3", "$b 3-7"), listOf("$a 3-5"))

            // Moved off, on the desktop: the older one is whole again, on both.
            move(d.desktop, b, 6, 10)
            d.check("an older edit applies again", listOf("$a 1-5", "$b 6-10"))

            // The desktop moves it, the phone removes the other: neither edit undoes the other.
            move(d.desktop, b, 7, 11)
            d.scenario.pass(100L)
            on(d.phone, SchedulerIntent.RemoveTaskPanel(d.phone.state.panels.first { TimelineLevels.participates(it) && it.title == a }.id))
            d.check("a removal beside a move", listOf("$b 7-11", "no $a 1-5"), listOf("$a 1-5"))

            // The phone takes its two edits back: the desktop's block stands where the desktop put it, whole.
            on(d.phone, SchedulerIntent.FocusWindow(HistoryWindow.Calendar))
            on(d.phone, SchedulerIntent.Undo)
            d.check("the removal taken back", listOf("$a 1-5", "$b 7-11"))
            on(d.phone, SchedulerIntent.Undo)
            d.check("the edit that placed it taken back, those that moved it since not", listOf("$a 1-5", "$b 7-11"))

            // And nothing more is said between them.
            d.scenario.pass(5 * 60_000L)
            val writes = d.scenario.server.table("scheduler_entity").writes
            d.scenario.pass(30 * 60_000L)
            assertEquals(writes, d.scenario.server.table("scheduler_entity").writes, "the two devices stop writing")
        } finally {
            SchedulerReducer.clock = clock
            SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
        }
    }
}
