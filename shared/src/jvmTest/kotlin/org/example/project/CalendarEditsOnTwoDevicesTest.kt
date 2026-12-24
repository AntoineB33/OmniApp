package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.example.project.levels.OnDevice
import org.example.project.levels.TwoDevicesAtRandom
import org.example.project.levels.same
import org.example.project.quota.FakeSupabase
import org.example.project.scheduler.model.HiddenPanel
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SyncState

/**
 * `docs/scheduler/scheduler_requirements.md`: *"The line is computed from all the user's edits, kept in the order they were made,
 * minus those the user decided to permanently delete … Where edits contradict each other … the newer one wins. … when that
 * contradiction disappears, it applies again"* and *"Delays in syncing between devices can modify data retroactively"* — edits of
 * the calendar, and steps back and forward along them, made on two devices that meet now and then through the app's own sync
 * ([SyncedDevice]: the rows, their dates, the history units).
 */
class CalendarEditsOnTwoDevicesTest {
    private class ByTheSync(seed: Int, private val test: TestScope, ruled: Boolean = false) : TwoDevicesAtRandom(seed, undoing = true, ruled = ruled) {
        override val changesRules get() = true
        private val server = FakeSupabase({ now })
        private lateinit var synced: Map<String, SyncedDevice>

        override suspend fun open(first: SchedulerState): List<OnDevice> {
            synced = listOf("desk", "phone").associateWith { SyncedDevice(it, server, test, if (it == "desk") first else SchedulerState.empty()) }
            for (device in synced.values) {
                device.now = now
                device.sync.signIn("a@b.c", "pw")
                device.sync.reconcile()
            }
            return synced.map { (name, device) -> OnDevice(name, device.state.copy(focusedWindow = first.focusedWindow)) }
        }

        override fun edited(device: OnDevice, before: SchedulerState) {
            val here = synced.getValue(device.name)
            here.now = now
            here.edit { device.state }
        }

        override suspend fun meets(device: OnDevice) {
            val here = synced.getValue(device.name)
            here.now = now
            here.sync.reconcile()
            assertEquals(SyncState.Idle, here.sync.state.value)
            device.state = here.state.copy(focusedWindow = device.state.focusedWindow)
        }

        override suspend fun meetAtOnce(devices: List<OnDevice>) {
            for (device in devices) synced.getValue(device.name).now = now
            coroutineScope { for (device in devices) launch { synced.getValue(device.name).sync.reconcile() } }
            for (device in devices) {
                val here = synced.getValue(device.name)
                assertEquals(SyncState.Idle, here.sync.state.value)
                device.state = here.state.copy(focusedWindow = device.state.focusedWindow)
            }
        }

        /** The blocks of [state] as it is saved and sent. */
        private fun line(state: SchedulerState): Set<HiddenPanel> =
            SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(state))!!.let { s -> s.panels.mapTo(HashSet()) { HiddenPanel(it) } + s.hiddenPanels.map { it.copy(record = true) } }

        override suspend fun settled(devices: List<OnDevice>) {
            val (a, b) = devices.map { line(it.state) }
            same(a - b, b - a) { "one line on both\n${told(devices[0])}\n${drawn(devices[1].name, devices[1].state)}" }
            // And nothing is left to say: neither writes a row again.
            val writes = server.table("scheduler_entity").writes
            for (device in devices + devices) meets(device)
            assertEquals(writes, server.table("scheduler_entity").writes, "the two go on writing\n${told(devices[0])}")
        }
    }

    @Test
    fun what_two_devices_edit_and_undo_apart_is_one_line_once_they_sync() = runTest(timeout = 5.minutes) {
        for (seed in 1..40) ByTheSync(seed, this).live(steps = 40)
    }

    /** The same where what they wrote as rules says more of the edits (*"directly or through the rules"*), and changes on the way. */
    @Test
    fun what_two_devices_edit_under_rules_and_undo_apart_is_one_line_once_they_sync() = runTest(timeout = 5.minutes) {
        for (seed in 1..20) ByTheSync(seed, this, ruled = true).live(steps = 40)
    }
}
