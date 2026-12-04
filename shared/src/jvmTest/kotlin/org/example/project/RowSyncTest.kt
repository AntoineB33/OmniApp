package org.example.project

import io.ktor.client.HttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.example.project.quota.FakeSupabase
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.time.AppClock

/**
 * `docs/invariants/sync-and-accounts.md` § *Sync by rows*: **the account is synced as one row per entity and one row
 * per History Unit, against the server's own triggers** ([FakeSupabase]: the revision sequence, the head row, the
 * history trim).
 */
class RowSyncTest {
    private val config = SupabaseConfig("https://rows.supabase.co", "anon")
    private val t0 = 1_788_343_200_000L
    private val day = 24L * 60 * 60 * 1_000

    @AfterTest
    fun reset() {
        SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
        SchedulerReducer.clock = org.example.project.time.SystemAppClock
    }

    private class Meta(private var meta: SyncMeta) : SyncMetaStore {
        override fun loadSyncMeta(): SyncMeta = meta

        override fun saveSyncMeta(meta: SyncMeta) {
            this.meta = meta
        }
    }

    private inner class Device(val id: String, server: FakeSupabase, test: TestScope, var state: SchedulerState = SchedulerState.empty()) {
        var now = t0
        val meta = Meta(SyncMeta(deviceId = id))
        val sync =
            SchedulerSyncEngine(
                RemoteSnapshotClient(config, HttpClient(server.engine(StandardTestDispatcher(test.testScheduler)))),
                meta,
                clock = { now },
            )

        init {
            // As the ViewModel does: what is applied becomes what this device holds, its own history kept.
            sync.bind({ SchedulerStateCodec.encodeSnapshot(state) }, { state = SchedulerStateCodec.decodeSnapshot(it)!!.copy(histories = state.histories) })
            sync.baselineLocalRows(SchedulerStateCodec.encodeSnapshot(state).statePayload)
            sync.bindHistory(
                own = { state.histories.all().associate { (category, history) -> category.name to history.units } },
                mergePeer = { units, dropped ->
                    SchedulerReducer.deviceId = { id }
                    state = SchedulerReducer.reduce(state, SchedulerIntent.MergePeerHistory(units, dropped))
                },
            )
        }

        fun edit(change: (SchedulerState) -> SchedulerState) {
            state = change(state)
            // As the ViewModel does: the payload the edit left, so the rows it changed are dated.
            sync.markDirty(SchedulerStateCodec.encodeSnapshot(state).statePayload)
        }

        fun act(intent: SchedulerIntent) {
            SchedulerReducer.deviceId = { id }
            SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
            now += 1_000
            edit { SchedulerReducer.reduce(it, intent) }
        }
    }

    private val alarm = AlarmEntry(id = "alarm-1", label = "Wake", timeOfDayMinutes = 450)
    private val chore = ChoreEntry(title = "Water plants", spanDays = 3.0, id = "reminder-1")

    private fun FakeSupabase.rowsOf(kind: String) = table("scheduler_entity").rows.values.filter { it["kind"].toString() == "\"$kind\"" }

    @Test
    fun the_first_device_writes_one_row_per_entity_and_a_second_device_pulls_them() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()

        assertEquals(1, server.rowsOf("alarms").size)
        assertEquals(1, server.table("scheduler_head").rows.size, "a push bumps the one published head row")

        val phone = Device("phone", server, this)
        phone.sync.signIn("a@b.c", "pw")
        val writes = server.table("scheduler_entity").writes
        phone.sync.reconcile()

        assertEquals(listOf("alarm-1"), phone.state.alarms.map { it.id })
        assertEquals(writes, server.table("scheduler_entity").writes, "a device that only pulled writes nothing back")
    }

    /** Desk and phone both holding [alarm], synced. */
    private suspend fun TestScope.twoDevices(server: FakeSupabase): Pair<Device, Device> {
        val desk = Device("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        val phone = Device("phone", server, this)
        phone.sync.signIn("a@b.c", "pw")
        phone.sync.reconcile()
        assertEquals(listOf("Wake"), phone.state.alarms.map { it.label })
        return desk to phone
    }

    private fun Device.label(text: String, at: Long) {
        now = at
        edit { s -> s.copy(alarms = s.alarms.map { it.copy(label = text) }) }
    }

    /**
     * ADR 0018 stage 6, `scheduler_requirements.md`: *"Where edits contradict each other … the newer one wins."* The
     * phone renames the alarm AFTER the desk did, but syncs last: its rename is kept, on both devices — where "the
     * remote wins" kept the desk's.
     */
    @Test
    fun the_newer_edit_of_a_row_wins_whichever_device_syncs_first() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.label("Desk", t0 + 10_000)
        phone.label("Phone", t0 + 20_000)
        desk.sync.reconcile()
        phone.sync.reconcile()
        desk.sync.reconcile()
        assertEquals(listOf("Phone"), phone.state.alarms.map { it.label }, "the phone's newer rename stays")
        assertEquals(listOf("Phone"), desk.state.alarms.map { it.label }, "and reaches the desk")
    }

    @Test
    fun the_older_edit_gives_way_when_it_syncs_last() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        phone.label("Phone", t0 + 10_000)
        desk.label("Desk", t0 + 20_000)
        desk.sync.reconcile()
        phone.sync.reconcile()
        desk.sync.reconcile()
        assertEquals(listOf("Desk"), phone.state.alarms.map { it.label })
        assertEquals(listOf("Desk"), desk.state.alarms.map { it.label })
    }

    /** A deletion made after the other device's edit wins over it — where "the edit wins" brought the alarm back. */
    @Test
    fun a_deletion_newer_than_the_other_devices_edit_wins() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        phone.label("Phone", t0 + 10_000)
        desk.now = t0 + 20_000
        desk.edit { it.copy(alarms = emptyList()) }
        phone.sync.reconcile()
        desk.sync.reconcile()
        phone.sync.reconcile()
        assertEquals(emptyList(), desk.state.alarms)
        assertEquals(emptyList(), phone.state.alarms)
    }

    @Test
    fun an_edit_newer_than_the_other_devices_deletion_wins() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.now = t0 + 10_000
        desk.edit { it.copy(alarms = emptyList()) }
        phone.label("Phone", t0 + 20_000)
        desk.sync.reconcile()
        phone.sync.reconcile()
        desk.sync.reconcile()
        assertEquals(listOf("Phone"), phone.state.alarms.map { it.label })
        assertEquals(listOf("Phone"), desk.state.alarms.map { it.label })
    }

    /** An edit whose date is unknown (an older build's) keeps the older rule: the remote wins. */
    @Test
    fun an_undated_edit_keeps_the_older_rule() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.label("Desk", t0 + 10_000)
        phone.now = t0 + 20_000
        phone.state = phone.state.copy(alarms = phone.state.alarms.map { it.copy(label = "Phone") })
        phone.sync.markDirty()
        desk.sync.reconcile()
        phone.sync.reconcile()
        assertEquals(listOf("Desk"), phone.state.alarms.map { it.label })
    }

    @Test
    fun an_edit_writes_only_the_rows_it_touched() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this, QuotaAccount.state)
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        val writes = server.table("scheduler_entity").writes
        assertTrue(writes > 100, "the account's rows were written: $writes")

        desk.edit { it.copy(chores = it.chores + chore) }
        desk.sync.reconcile()

        assertEquals(1L, server.table("scheduler_entity").writes - writes)
    }

    @Test
    fun a_deletion_is_a_tombstone_that_the_other_device_applies() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        val phone = Device("phone", server, this)
        desk.sync.signIn("a@b.c", "pw")
        phone.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        phone.sync.reconcile()

        desk.edit { it.copy(alarms = emptyList()) }
        desk.sync.reconcile()
        assertEquals("true", server.rowsOf("alarms").single()["deleted"].toString())

        phone.sync.reconcile()
        assertEquals(emptyList(), phone.state.alarms)
    }

    @Test
    fun edits_made_on_two_devices_at_once_are_merged_and_both_devices_converge() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this)
        val phone = Device("phone", server, this)
        desk.sync.signIn("a@b.c", "pw")
        phone.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        phone.sync.reconcile()

        desk.edit { it.copy(alarms = listOf(alarm)) }
        phone.edit { it.copy(chores = listOf(chore)) }
        desk.sync.reconcile()
        phone.sync.reconcile()
        desk.sync.reconcile()

        for (device in listOf(desk, phone)) {
            assertEquals(listOf("alarm-1"), device.state.alarms.map { it.id }, device.id)
            assertEquals(listOf("reminder-1"), device.state.chores.map { it.id }, device.id)
        }
    }

    @Test
    fun a_push_whose_answer_was_lost_is_written_again_and_never_pulled_back_over_a_newer_edit() = runTest {
        // Regression (2026-07-27, whole-document sync): a push applied server-side whose answer never arrived was
        // later pulled back over the edits made since. A pull never returns this device's own rows, so nothing is
        // pulled back; but the device must still know what that push may have written, or deleting the entity next
        // would send no tombstone for a row the server does hold.
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this)
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()

        desk.edit { it.copy(alarms = listOf(alarm)) }
        server.dropAnswer = { it == "POST scheduler_entity" }
        desk.sync.reconcile()
        server.dropAnswer = { false }
        assertEquals(1, server.rowsOf("alarms").size, "the push landed")
        assertEquals(true, desk.meta.loadSyncMeta().dirty, "but the device never heard so")

        desk.edit { it.copy(alarms = emptyList(), chores = listOf(chore)) }
        desk.sync.reconcile()

        assertEquals(emptyList(), desk.state.alarms)
        assertEquals(listOf("reminder-1"), desk.state.chores.map { it.id })
        assertEquals("true", server.rowsOf("alarms").single()["deleted"].toString())
    }

    @Test
    fun a_device_that_has_not_pulled_for_a_week_reads_the_live_rows_in_full_and_misses_no_deletion() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        val phone = Device("phone", server, this)
        desk.sync.signIn("a@b.c", "pw")
        phone.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        phone.sync.reconcile()
        assertEquals(1, phone.state.alarms.size)

        desk.edit { it.copy(alarms = emptyList()) }
        desk.sync.reconcile()
        // A week later `purge_scheduler_tombstones` has deleted the tombstone, and the phone was off all along.
        server.table("scheduler_entity").delete({ it["deleted"].toString() == "true" }, null)
        phone.now = t0 + 7 * day
        phone.sync.reconcile()

        assertEquals(emptyList(), phone.state.alarms)
    }

    @Test
    fun history_units_are_rows_every_device_holds_and_undo_stays_with_the_device_that_made_them() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this)
        val phone = Device("phone", server, this)
        desk.sync.signIn("a@b.c", "pw")
        phone.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        phone.sync.reconcile()

        desk.act(SchedulerIntent.SetCellTitle(desk.state.lists[desk.state.rootListId]!!.cellIds[0], "Read"))
        desk.sync.reconcile()
        assertTrue(server.table("history_unit").rows.isNotEmpty())
        assertTrue(server.table("history_unit").rows.values.all { it["device_id"].toString() == "\"desk\"" })

        phone.sync.reconcile()
        val units = phone.state.histories.forCategory(HistoryCategory.Main).units
        assertEquals(listOf("desk"), units.map { it.deviceId })

        // Ctrl+Z on the phone does not take back the desktop's edit.
        phone.act(SchedulerIntent.Undo)
        val title = phone.state.cells[phone.state.lists[phone.state.rootListId]!!.cellIds[0]]!!.taskId?.let { phone.state.tasks[it]?.title }
        assertEquals("Read", title)
    }

    @Test
    fun a_batch_of_mixed_history_units_is_accepted_and_a_failed_history_push_never_resends_the_entity_rows() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this, QuotaAccount.state)
        desk.sync.signIn("a@b.c", "pw")
        // Units of every shape in one batch: some undone, some stamped with a window, some not (PGRST102 if the keys differ).
        repeat(3) { i -> desk.act(SchedulerIntent.SetCellTitle(desk.state.lists[desk.state.rootListId]!!.cellIds[0], "Read $i")) }
        desk.act(SchedulerIntent.AddPeriodKind("commute"))
        desk.act(SchedulerIntent.Undo)
        var failHistory = true
        server.dropAnswer = { call -> failHistory && call == "POST history_unit" }
        desk.sync.reconcile()
        val entityWrites = server.table("scheduler_entity").writes
        assertTrue(entityWrites > 100, "the account's rows went up")
        assertTrue(desk.sync.state.value is org.example.project.scheduler.sync.SyncState.Error, "the history push failed")

        // Retries, as Realtime pokes would: the entity rows are NOT sent again, only the history is retried.
        failHistory = false
        repeat(3) { desk.sync.reconcile() }
        assertEquals(entityWrites, server.table("scheduler_entity").writes, "a failed history push re-sent the account")
        assertEquals(org.example.project.scheduler.sync.SyncState.Idle, desk.sync.state.value)
        val units = server.table("history_unit").rows.values
        assertTrue(units.size >= 3 && units.any { it["undone"].toString() == "true" } && units.any { it["undone"].toString() == "false" }, "the mixed batch was accepted: $units")

        // A new edit discards the undone unit: its row is marked dropped, through the window filter on `unit_window`
        // (live 2026-11-22: the filter named a column `window` that does not exist, and the history was re-sent each time).
        val historyWrites = server.table("history_unit").writes
        desk.act(SchedulerIntent.SetCellTitle(desk.state.lists[desk.state.rootListId]!!.cellIds[0], "Write"))
        desk.sync.reconcile()
        assertEquals(org.example.project.scheduler.sync.SyncState.Idle, desk.sync.state.value, "${desk.sync.state.value}")
        assertTrue(server.table("history_unit").rows.values.any { it["dropped"].toString() == "true" }, "the discarded redo was marked dropped")
        desk.sync.reconcile()
        assertTrue(server.table("history_unit").writes - historyWrites <= 3, "only the new unit and the drop were written: ${server.table("history_unit").writes - historyWrites}")
    }

    @Test
    fun a_change_this_device_wrote_is_recognised_however_realtime_spaces_it() {
        // Realtime sends the record with a space after each colon (live 2026-11-22): every own push poked a reconcile.
        val frame = """{"event":"postgres_changes","payload":{"data":{"record":{"user_id": "u", "revision": 7, "device_id": "desk"}}}}"""
        assertEquals("desk", org.example.project.scheduler.sync.RealtimePhoenix.changeWriterDeviceId(frame))
        assertEquals("desk", org.example.project.scheduler.sync.RealtimePhoenix.changeWriterDeviceId("""{"device_id":"desk"}"""))
    }

    /** A realistic account, built once. */
    private object QuotaAccount {
        val state: SchedulerState by lazy { org.example.project.quota.QuotaScenario.account() }
    }
}
