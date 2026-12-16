package org.example.project.quota

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.example.project.publishedDeviceWindows
import org.example.project.scheduler.domain.DeviceWindow
import org.example.project.scheduler.domain.DeviceWindows
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.WindowPlacement
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AppViewState

/**
 * User rule 2026-12-16: *"As much information as possible is synced between devices … they can see which window is
 * currently open in this account, its position etc..."* — each device's windows are rows of the account
 * (`SchedulerState.deviceWindows`), written by their device alone, shown on the others (`persistence.md` § *State*).
 */
class DeviceWindowsSyncTest {
    private val t0 = 1_788_343_200_000L

    private fun <T> asDevice(id: String, block: () -> T): T {
        val previous = SchedulerReducer.deviceId
        SchedulerReducer.deviceId = { id }
        try {
            return block()
        } finally {
            SchedulerReducer.deviceId = previous
        }
    }

    private fun tagOf(id: String): String = asDevice(id) { SchedulerState.deviceIdTag() }

    private fun search(tag: String, x: Float, query: String = "") =
        DeviceWindow(
            DeviceWindows.idOf(tag, "Search#2"), x = x, y = 40f, width = 600f, height = 400f, visible = true,
            config = SearchDomain.Config(query = query).encode(), atMillis = 1,
        )

    @Test
    fun an_older_payload_has_none_and_rows_round_trip_healed() {
        val older = SchedulerStateCodec.encode(SchedulerState.empty())
        assertFalse("deviceWindows" in older)
        assertEquals(emptyList(), SchedulerStateCodec.decode(older)!!.deviceWindows)

        val rows = listOf(search("ab12", 10f, "tea"), DeviceWindow("ab12/@device", visible = true, config = "Phone"))
        val text = SchedulerStateCodec.encode(SchedulerState.empty().copy(deviceWindows = rows))
        assertEquals(rows, SchedulerStateCodec.decode(text)!!.deviceWindows)
        // A row naming no device or no window, and a second row of one id, are healed away.
        val broken = SchedulerState.empty().copy(deviceWindows = rows + DeviceWindow("nodevice") + DeviceWindow("ab12/") + rows[0].copy(x = 99f))
        assertEquals(rows, SchedulerStateCodec.decode(SchedulerStateCodec.encode(broken))!!.deviceWindows)
        // They are on the wire: what the server stores and serves (not local view state).
        val wire = SchedulerStateCodec.syncFingerprint(SchedulerState.empty().copy(deviceWindows = rows)).statePayload
        assertTrue("Search#2" in wire)
    }

    @Test
    fun a_publish_replaces_its_own_device_rows_alone() {
        val me = tagOf("desktop")
        val peer = search("zz99", 5f)
        var state = SchedulerState.empty().copy(deviceWindows = listOf(peer, search(me, 1f), DeviceWindow(DeviceWindows.idOf(me, "Sleep"), visible = true)))
        state = asDevice("desktop") { SchedulerReducer.reduce(state, SchedulerIntent.PublishDeviceWindows(listOf(search(me, 2f)), whole = true)) }
        assertEquals(listOf(peer, search(me, 2f)), state.deviceWindows, "the closed window's row went, the peer's stayed")
        // The same windows again, written later: nothing changes, not even the date — no push is asked for.
        val again = asDevice("desktop") { SchedulerReducer.reduce(state, SchedulerIntent.PublishDeviceWindows(listOf(search(me, 2f).copy(atMillis = 9)), whole = true)) }
        assertSame(state, again)
        // A row of another device in a publish is not this device's to write.
        val foreign = asDevice("desktop") { SchedulerReducer.reduce(state, SchedulerIntent.PublishDeviceWindows(listOf(search("zz99", 77f)), whole = false)) }
        assertEquals(state.deviceWindows, foreign.deviceWindows)
        // No History Unit.
        assertEquals(state.histories, again.histories)
    }

    @Test
    fun what_app_publishes_is_the_open_windows_and_the_view_rows() {
        val placements =
            mapOf(
                "Search#2" to WindowPlacement(x = 1f, y = 2f, width = 300f, height = 200f, visible = true, minimized = true, config = "{}"),
                "Sleep" to WindowPlacement(x = 5f, y = 6f, visible = false),
                AppViewState.PLACEMENT_ID to WindowPlacement(0f, 0f, visible = false, config = AppViewState("TaskScheduler", true, listOf("Search#2", "Sleep")).encode()),
                "TabTitles" to WindowPlacement(0f, 0f, visible = true, config = "{\"Search#2\":\"Teas\"}"),
            )
        val rows = asDevice("desktop") { publishedDeviceWindows(placements, 42) }!!
        val me = tagOf("desktop")
        val byWindow = rows.associateBy { it.window }
        assertEquals(setOf(DeviceWindows.DEVICE_ROW, "Search#2", AppViewState.PLACEMENT_ID, "TabTitles"), byWindow.keys, "a closed window is not published")
        assertTrue(rows.all { it.device == me })
        assertTrue(byWindow.getValue("Search#2").minimized)
        assertFalse(byWindow.getValue("TabTitles").visible, "a view row is no window on screen")
        val view = AppViewState.decode(byWindow.getValue(AppViewState.PLACEMENT_ID).config)
        assertEquals(AppViewState("TaskScheduler", true, emptyList()), view, "the stacking order stays on the device")
        // A device that does not sync publishes nothing.
        assertNull(asDevice(SchedulerReducer.LOCAL_DEVICE_ID) { publishedDeviceWindows(placements, 42) })
    }

    private class Pair2(val scenario: QuotaScenario, val desktop: QuotaScenario.Device, val phone: QuotaScenario.Device)

    private fun TestScope.devices(): Pair2 {
        val server = FakeSupabase({ t0 + testScheduler.currentTime })
        val scenario = QuotaScenario(this, server, QuotaScenario.Millis(t0))
        val desktop = scenario.Device("desktop", "user-win", QuotaScenario.account(topLevel = 3, children = 2), DeviceKind.Desktop)
        scenario.pass(60_000L)
        val phone = scenario.Device("phone", "user-win", SchedulerState.empty(), DeviceKind.Phone)
        scenario.pass(60_000L)
        return Pair2(scenario, desktop, phone)
    }

    @Test
    fun another_device_sees_which_windows_are_open_and_where() = runTest(timeout = 5.minutes) {
        val d = devices()
        val previous = SchedulerReducer.deviceId
        try {
            val desk = tagOf("desktop")
            val phone = tagOf("phone")
            SchedulerReducer.deviceId = { "desktop" }
            d.desktop.dispatch(
                SchedulerIntent.PublishDeviceWindows(
                    listOf(search(desk, 120f, "tea"), DeviceWindow(DeviceWindows.idOf(desk, DeviceWindows.DEVICE_ROW), visible = true, config = "Desktop")),
                    whole = true,
                ),
            )
            SchedulerReducer.deviceId = { "phone" }
            d.phone.dispatch(SchedulerIntent.PublishDeviceWindows(listOf(DeviceWindow(DeviceWindows.idOf(phone, "Sleep"), visible = true)), whole = true))
            d.scenario.pass(30_000L)

            val seen = d.phone.state.deviceWindows.firstOrNull { it.id == DeviceWindows.idOf(desk, "Search#2") }
            assertNotNull(seen, "the phone holds the desktop's window: ${d.phone.state.deviceWindows.map { it.id }}")
            assertEquals(120f, seen.x)
            assertTrue(d.desktop.state.deviceWindows.any { it.id == DeviceWindows.idOf(phone, "Sleep") }, "and the other way")
            assertTrue(d.desktop.state.deviceWindows.any { it.id == DeviceWindows.idOf(desk, "Search#2") }, "the desktop kept its own")

            // The phone's Search window lists it, with where it stands; this device's own rows are not "another device's".
            val rows = SearchDomain.peerWindowRows(d.phone.state)
            val row = rows.single { it.id == SearchDomain.WindowEntry.DEVICE_PREFIX + DeviceWindows.idOf(desk, "Search#2") }
            assertEquals("Search (2)", row.name)
            assertTrue("on desktop $desk" in row.detail && "at 120, 40, 600×400" in row.detail && "\"tea\"" in row.detail, row.detail)
            assertTrue(rows.none { it.id.contains("$phone/") })

            // The desktop closes it: the phone sees it gone.
            SchedulerReducer.deviceId = { "desktop" }
            d.desktop.dispatch(SchedulerIntent.PublishDeviceWindows(emptyList(), whole = true))
            SchedulerReducer.deviceId = { "phone" }
            d.scenario.pass(30_000L)
            assertTrue(d.phone.state.deviceWindows.none { it.device == desk }, "${d.phone.state.deviceWindows.map { it.id }}")
        } finally {
            SchedulerReducer.deviceId = previous
        }
    }
}
