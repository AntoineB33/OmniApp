package org.example.project.quota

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
 * `docs/scheduler/calendar_requirements.md` § *User actions on devices*: *"User actions on devices of the account are shown"*
 * — what the user does on one device reaches the other with a reconcile, once, sealed, and is kept a week on the server.
 */
class UserActionsSyncTest {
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
        edit(31)
        scenario.pass(2 * 60_000L)
        assertEquals((0..30 step 3).map { at + it }, (at - 5..at + 60).filter { it in phone.engine.userActions })
        assertTrue(rows().isNotEmpty() && rows().none { (it["kind"] as JsonPrimitive).content.startsWith("a1:") }, "sealed on the server")

        val written = server.table("device_active_session").rows.size
        edit(32)
        scenario.pass(2 * 60_000L)
        assertEquals(1, rows().size, "a closed row is sent once ($written rows)")
    }
}
