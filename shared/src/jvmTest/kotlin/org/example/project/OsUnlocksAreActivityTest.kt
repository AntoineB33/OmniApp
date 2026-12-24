package org.example.project

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.example.project.scheduler.domain.DeviceAssociation
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.DeviceAccountEntry
import org.example.project.scheduler.persistence.DeviceAccountLogStore
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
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

        override fun logDeviceAccount(accountId: String) = Unit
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

    /**
     * Anomaly 2026-12-22: *"tasks needing screens are recorded from 5AM today even though the computer was locked"*. The
     * app first ran here eight hours ago, for an hour. Since, it was closed: caught up in mode "rest", *"no "exhausting the
     * eyes""*, the device unlocked or not (`default_scheduler_rules_english.md`, 2026-12-23). Before, its record of locks is
     * all the app has to look at.
     */
    @Test
    fun work_that_needs_a_screen_is_not_recorded_where_no_device_was_unlocked() = kotlinx.coroutines.runBlocking {
        fun titled(s: SchedulerState, i: Int, title: String): SchedulerState =
            SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }, title))
        val s = titled(titled(SchedulerState.empty(), 0, "Screen"), 1, "Walk")
        val screen = s.tasks.values.single { it.title == "Screen" }
        val walk = s.tasks.values.single { it.title == "Walk" }
        val worked = listOf(TaskTimeRange(now - 9 * hour, now))
        var locks: List<DeviceSleepGap>? = null
        val vm = TaskSchedulerViewModel(
            initial = s.copy(tasks = s.tasks + mapOf(
                screen.id to screen.copy(record = worked),
                walk.id to walk.copy(record = worked).withResilience(PeriodKinds.NO_SCREEN, 1.0),
            )),
            store = null, saveDispatcher = Dispatchers.Default,
        )
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock { override fun nowMillis(): Long = now },
                scope = CoroutineScope(Dispatchers.Unconfined),
                screenActive = { false },
                speak = {},
                // (another device long before all of it: what is before the first row is not known)
                activeSessionStore = MemorySessions().apply {
                    saveActiveSessions(listOf(ActiveSessionRecord("other", now - 200 * hour, now - 199 * hour, now, "desktop"), ActiveSessionRecord("local", now - 8 * hour, now - 7 * hour, now, "desktop")))
                },
                lockedIntervalsQuery = { _, _ -> locks },
                recordOsUnlocks = true,
            )
        fun recordOf(id: org.example.project.scheduler.model.TaskId) = vm.state.value.tasks.getValue(id).record

        engine.refreshDerivedPausesAndWait()
        engine.recordOsUnlocksForTest()
        assertEquals(listOf(TaskTimeRange(now - 9 * hour, now - 7 * hour)), recordOf(screen.id), "the locks could not be read: nothing says the device was locked before the app first ran")

        locks = listOf(DeviceSleepGap(now - 160 * hour, now - 8 * hour - hour / 2), DeviceSleepGap(now - 6 * hour, now - hour))
        engine.recordOsUnlocksForTest()
        assertEquals(listOf(TaskTimeRange(now - 8 * hour - hour / 2, now - 7 * hour)), recordOf(screen.id))
        assertEquals(worked, recordOf(walk.id), "a task that needs no screen is where it was")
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

    @Test
    fun each_layer_reads_every_device_of_its_kind_associated_with_the_account() {
        // R121: "Each device recorded to have been using this account is associated with a period, to show in the timeline
        // which was unlocked and when" — the two layers (the user, 2026-09-12). This is a computer; the account's phone
        // left rows: unlocked [100, 200) in other apps (its OS record) and [300, 350) in the app.
        val m = 60_000L // minutes: a stretch under a minute is a seam (the layers' rule)
        val computer = SchedulerDomain.ActivityLayer.NoComputerUnlocked
        val phone = SchedulerDomain.ActivityLayer.NoPhoneUnlocked
        val rows = listOf(
            ActiveSessionRecord("ph/os", 100 * m, 200 * m, 200 * m, "phone"),
            ActiveSessionRecord("ph", 300 * m, 350 * m, 350 * m, "phone"),
            ActiveSessionRecord("me", 0 * m, 50 * m, 50 * m, "desktop"),
        )
        fun locked(layer: SchedulerDomain.ActivityLayer, ownLocked: List<TaskTimeRange>?, scanned: Boolean = true, associated: List<TaskTimeRange> = listOf(TaskTimeRange(Long.MIN_VALUE, Long.MAX_VALUE)), r: List<ActiveSessionRecord> = rows) =
            DeviceAssociation.layerLocked(layer, computer, ownLocked, scanned, associated, r, "me", 0, 1_000 * m)
        assertEquals(
            listOf(TaskTimeRange(0 * m, 100 * m), TaskTimeRange(200 * m, 300 * m), TaskTimeRange(350 * m, 1_000 * m)),
            locked(phone, listOf(TaskTimeRange(0 * m, 1_000 * m))),
            "the phone's layer is where the phone left no unlocked time — not the whole past",
        )
        assertEquals(null, locked(phone, emptyList(), r = rows.filter { it.kind != "phone" }), "a kind no device of the account left a row of: nothing can tell")
        assertEquals(
            listOf(TaskTimeRange(500 * m, 1_000 * m)),
            locked(computer, listOf(TaskTimeRange(500 * m, 1_000 * m))),
            "this computer by its OS record",
        )
        assertEquals(
            listOf(TaskTimeRange(0 * m, 200 * m), TaskTimeRange(500 * m, 1_000 * m)),
            locked(computer, listOf(TaskTimeRange(500 * m, 1_000 * m)), associated = listOf(TaskTimeRange(200 * m, Long.MAX_VALUE))),
            "its own unlocks while it was in another account are not this account's",
        )
        assertEquals(emptyList(), locked(computer, null, scanned = false), "its record not read yet: nothing known locked")
    }
}
