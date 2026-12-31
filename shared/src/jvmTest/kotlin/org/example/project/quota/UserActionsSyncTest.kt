package org.example.project.quota

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/calendar requirements.md` § *User actions on devices*: *"User actions on devices of the account are shown"*
 * — what the user does on one device reaches the other with a reconcile, once, sealed, and is kept a week on the server.
 */
class UserActionsSyncTest {
    // (a device of the scenario points it at its own id: put back, or the tests after this one mint tagged ids)
    private val previousDeviceId = org.example.project.scheduler.state.SchedulerReducer.deviceId

    @AfterTest
    fun restoreDeviceId() {
        org.example.project.scheduler.state.SchedulerReducer.deviceId = previousDeviceId
    }

    private val t0 = 1_788_343_200_000L

    @Test
    fun an_action_on_one_device_is_on_the_other() = runTest(timeout = 5.minutes) {
        val server = FakeSupabase({ t0 + testScheduler.currentTime })
        val scenario = QuotaScenario(this, server, QuotaScenario.Millis(t0))
        val desktop = scenario.Device("desktop", "user-act", QuotaScenario.account(topLevel = 4, children = 2), DeviceKind.Desktop)
        scenario.pass(60_000L)
        val phone = scenario.Device("phone", "user-act", SchedulerState.empty(), DeviceKind.Phone)
        scenario.pass(60_000L)
        val at = (t0 + testScheduler.currentTime) / 1000
        for (s in 0..30 step 3) desktop.engine.userAction((at + s) * 1000)
        fun edit(minutes: Int) =
            desktop.dispatch(SchedulerIntent.SetTaskMinimumTime(desktop.state.tasks.values.first { it.title.startsWith("Area") }.id, minutes))
        fun rows() = server.table("device_active_session").rows.values.filter { DeviceAssociation.isActions((it["device_id"] as JsonPrimitive).content) }

        scenario.pass(25 * 60_000L)
        // The engine writes the actions down on a real thread (`keepUserActions`), which the simulated clock does not wait for: on a busy
        // machine the reconcile of one edit can leave before them, and the next one brings them.
        val acted = (0..30 step 3).map { at + it }
        fun arrived() = (at - 5..at + 60).filter { it in phone.engine.userActions }
        var tries = 0
        while (tries < 60 && arrived() != acted) {
            if (tries > 0) Thread.sleep(100)
            edit(31 + tries % 2)
            scenario.pass(2 * 60_000L)
            tries++
        }
        assertEquals(acted, arrived())
        assertTrue(rows().isNotEmpty() && rows().none { (it["kind"] as JsonPrimitive).content.startsWith("a1:") }, "sealed on the server")

        val written = server.table("device_active_session").rows.size
        edit(40)
        scenario.pass(2 * 60_000L)
        assertEquals(1, rows().size, "a closed row is sent once ($written rows)")
    }
}
