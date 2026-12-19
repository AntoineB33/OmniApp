package org.example.project

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.DeviceAccountEntry
import org.example.project.scheduler.persistence.DeviceAccountLogStore
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `docs/scheduler/scheduler_requirements.md` (2026-12-19): *"If the app looks at the records of locks and unlocks of the
 * device, and for each period no device associated with the account at that time was unlocked, there is a no
 * "exhausting the eyes" period."* Before, the account's pauses (its stretches with no "exhausting the eyes") were the
 * complement of the stretches the APP ran in: a device unlocked with the app closed, or a phone used in other apps, was
 * a pause. Now what the OS recorded unlocked is activity — of the account the device was associated with then.
 */
class OsUnlocksAreActivityTest {

    private val hour = 3_600_000L
    private val now = 1_000_000_000_000L

    private class MemorySessions : ActiveSessionStore {
        val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>()
        override fun loadActiveSessions(): List<ActiveSessionRecord> = rows.values.sortedBy { it.startMillis }
        override fun saveActiveSessions(records: List<ActiveSessionRecord>) = records.forEach { rows[it.deviceId to it.startMillis] = it }
        override fun deleteActiveSessionsForDevice(deviceId: String) { rows.keys.removeAll { it.first == deviceId } }
    }

    private class Log(val entries: List<DeviceAccountEntry>) : DeviceAccountLogStore {
        override fun loadDeviceAccountLog() = entries
    }

    private fun covered(gaps: List<TaskTimeRange>, from: Long, to: Long) =
        SchedulerDomain.subtractRegions(listOf(TaskTimeRange(from, to)), SchedulerDomain.mergeOccupied(gaps))
            .none { it.endEpochMillis > it.startEpochMillis }

    @Test
    fun an_unlock_the_os_recorded_is_no_pause_of_the_account_it_was_associated_with() = kotlinx.coroutines.runBlocking {
        // On the real clock: the engine bounds the OS read by a timeout, which virtual time would fire at once.
        // The app did not run all week. The OS recorded the device unlocked over [-6 h, -3 h) and before -10 h. It was in
        // account B until -5 h, then in A (signed in now).
        val sessions = MemorySessions()
        val engine =
            SchedulerEngine(
                vm = TaskSchedulerViewModel(initial = SchedulerState.empty(), store = null, saveDispatcher = Dispatchers.Default),
                clock = object : AppClock { override fun nowMillis(): Long = now },
                scope = CoroutineScope(Dispatchers.Unconfined),
                screenActive = { false },
                speak = {},
                activeSessionStore = sessions,
                lockedIntervalsQuery = { _, until -> listOf(DeviceSleepGap(now - 10 * hour, now - 6 * hour), DeviceSleepGap(now - 3 * hour, until)) },
                recordOsUnlocks = true,
                accountLogStore = Log(listOf(DeviceAccountEntry(0, "B"), DeviceAccountEntry(now - 5 * hour, "A"))),
            )
        engine.recordOsUnlocksForTest()

        val os = sessions.rows.values.filter { it.deviceId.endsWith("/os") }
        assertTrue(os.any { it.startMillis == now - 6 * hour && it.endMillis == now - 3 * hour }, "the unlocked stretch is kept: $os")
        assertTrue(os.none { it.startMillis < now - 3 * hour && it.endMillis > now - 3 * hour }, "a locked stretch is not: $os")

        engine.refreshDerivedPausesAndWait()
        val gaps = engine.inactivityGaps.value
        assertTrue(
            SchedulerDomain.intersectRegions(gaps, listOf(TaskTimeRange(now - 5 * hour, now - 3 * hour))).none { it.endEpochMillis > it.startEpochMillis },
            "unlocked while associated with A: no pause of A there ($gaps)",
        )
        assertTrue(covered(gaps, now - 6 * hour + 1, now - 5 * hour), "unlocked while in B: still a pause of A ($gaps)")
        assertTrue(covered(gaps, now - 3 * hour + 1, now - 1), "locked: a pause ($gaps)")
    }

    @Test
    fun a_device_is_associated_with_the_next_account_it_is_logged_to() {
        val log = listOf(DeviceAccountEntry(0, "A"), DeviceAccountEntry(100, "B"), DeviceAccountEntry(200, "A"))
        assertEquals(
            listOf(TaskTimeRange(Long.MIN_VALUE, 100), TaskTimeRange(200, Long.MAX_VALUE)),
            DeviceAssociation.associatedStretches(log, "A"),
            "the first account also has the past before it",
        )
        assertEquals(listOf(TaskTimeRange(100, 200)), DeviceAssociation.associatedStretches(log, "B"))
        assertEquals(emptyList(), DeviceAssociation.associatedStretches(log, "C"))
        assertEquals(listOf(TaskTimeRange(Long.MIN_VALUE, Long.MAX_VALUE)), DeviceAssociation.associatedStretches(emptyList(), "C"))
    }

    @Test
    fun the_unlocked_stretches_are_the_complement_of_the_locked_ones() {
        assertEquals(
            listOf(TaskTimeRange(0, 10), TaskTimeRange(20, 30), TaskTimeRange(40, 50)),
            DeviceAssociation.unlockedStretches(listOf(DeviceSleepGap(10, 20), DeviceSleepGap(30, 40)), 0, 50),
        )
        assertEquals(emptyList(), DeviceAssociation.unlockedStretches(listOf(DeviceSleepGap(-5, 60)), 0, 50))
    }

    @Test
    fun peers_rows_all_count_and_own_rows_only_where_associated() {
        val rows = listOf(
            ActiveSessionRecord("peer", 0, 500, 500),
            ActiveSessionRecord("self", 50, 150, 150),
            ActiveSessionRecord("self/os", 250, 300, 300),
        )
        val counted = DeviceAssociation.rowsForAccount(rows, "self", listOf(DeviceAccountEntry(0, "A"), DeviceAccountEntry(100, "B")), "B")
        assertEquals(
            setOf(Triple("peer", 0L, 500L), Triple("self", 100L, 150L), Triple("self/os", 250L, 300L)),
            counted.map { Triple(it.deviceId, it.startMillis, it.endMillis) }.toSet(),
        )
    }
}
