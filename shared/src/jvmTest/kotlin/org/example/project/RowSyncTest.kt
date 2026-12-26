package org.example.project

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.example.project.quota.FakeSupabase
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.windowColumn
import org.example.project.scheduler.sync.E2ee

/**
 * `docs/invariants/sync-and-accounts.md` § *Sync by rows*: **the account is synced as one row per entity and one row
 * per History Unit, against the server's own triggers** ([FakeSupabase]: the revision sequence, the head row, the
 * history trim).
 */
class RowSyncTest {
    private val t0 = 1_788_343_200_000L
    private val day = 24L * 60 * 60 * 1_000

    @AfterTest
    fun reset() {
        SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
        SchedulerReducer.clock = org.example.project.time.SystemAppClock
    }

    private val alarm = AlarmEntry(id = "alarm-1", label = "Wake", timeOfDayMinutes = 450)
    private val chore = ChoreEntry(title = "Water plants", spanDays = 3.0, id = "reminder-1")

    private fun FakeSupabase.rowsOf(kind: String) = table("scheduler_entity").rows.values.filter { it["kind"].toString() == "\"$kind\"" }

    @Test
    fun the_first_device_writes_one_row_per_entity_and_a_second_device_pulls_them() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = SyncedDevice("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()

        assertEquals(1, server.rowsOf("alarms").size)
        assertEquals(1, server.table("scheduler_head").rows.size, "a push bumps the one published head row")

        val phone = SyncedDevice("phone", server, this)
        phone.sync.signIn("a@b.c", "pw")
        val writes = server.table("scheduler_entity").writes
        phone.sync.reconcile()

        assertEquals(listOf("alarm-1"), phone.state.alarms.map { it.id })
        assertEquals(writes, server.table("scheduler_entity").writes, "a device that only pulled writes nothing back")
    }

    /** Desk and phone both holding [alarm], synced. */
    private suspend fun TestScope.twoDevices(server: FakeSupabase): Pair<SyncedDevice, SyncedDevice> {
        val desk = SyncedDevice("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        val phone = SyncedDevice("phone", server, this)
        phone.sync.signIn("a@b.c", "pw")
        phone.sync.reconcile()
        assertEquals(listOf("Wake"), phone.state.alarms.map { it.label })
        return desk to phone
    }

    private fun SyncedDevice.label(text: String, at: Long) {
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
        val desk = SyncedDevice("desk", server, this, QuotaAccount.state)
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
        val desk = SyncedDevice("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        val phone = SyncedDevice("phone", server, this)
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
        val desk = SyncedDevice("desk", server, this)
        val phone = SyncedDevice("phone", server, this)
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

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"The line is computed from all the user's edits … the newer one wins"*, of two
     * devices that sync in the same instant too: neither writes over rows it has not read ([FakeSupabase.refusesUnseenRows]).
     */
    @Test
    fun two_devices_that_sync_in_the_same_instant_keep_the_edits_of_both() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.label("Desk", t0 + 10_000)
        desk.edit { it.copy(chores = listOf(chore)) }
        phone.label("Phone", t0 + 20_000)
        phone.edit { it.copy(soundVolume = 0.5) }
        coroutineScope { for (device in listOf(desk, phone)) launch { device.sync.reconcile() } }
        assertEquals(1, server.refusedWrites, "each had read the account before the other wrote")

        for (device in listOf(desk, phone)) device.sync.reconcile()
        for (device in listOf(desk, phone)) {
            assertEquals(org.example.project.scheduler.sync.SyncState.Idle, device.sync.state.value, device.id)
            assertEquals(listOf("Phone"), device.state.alarms.map { it.label }, "${device.id}: the newer of two edits of one thing")
            assertEquals(listOf("reminder-1"), device.state.chores.map { it.id }, device.id)
            assertEquals(0.5, device.state.soundVolume, device.id)
        }
        val writes = server.table("scheduler_entity").writes
        for (device in listOf(desk, phone)) device.sync.reconcile()
        assertEquals(writes, server.table("scheduler_entity").writes, "and nothing is left to send")
    }

    /** The merge takes a moment, and the user goes on editing: that edit is one of those the line is made of too. */
    @Test
    fun an_edit_made_while_the_rows_are_merged_is_merged_and_sent_too() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.edit { it.copy(alarms = it.alarms.map { a -> a.copy(label = "Up") }) }
        desk.sync.reconcile()
        phone.edit { it.copy(chores = listOf(chore)) }
        phone.meanwhile = { phone.edit { it.copy(alarms = it.alarms + alarm.copy(id = "alarm-2", label = "Meanwhile")) } }
        phone.sync.reconcile()
        desk.sync.reconcile()
        for (device in listOf(phone, desk)) {
            assertEquals(listOf("Up", "Meanwhile"), device.state.alarms.map { it.label }, device.id)
            assertEquals(listOf(chore.title), device.state.chores.map { it.title }, device.id)
        }
    }

    /** The history is never behind the rows, which it says how to read. */
    @Test
    fun the_unit_of_an_edit_made_while_the_rows_are_merged_is_sent_before_its_rows() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        val hour = 3_600_000L
        desk.edit { it.copy(chores = listOf(chore)) }
        desk.sync.reconcile()
        phone.edit { it.copy(soundVolume = 0.5) }
        phone.meanwhile = { phone.act(SchedulerIntent.AddRestrictivePeriod(org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN, t0 + 30 * hour, t0 + 31 * hour)) }
        phone.sync.reconcile()
        assertEquals(1, server.rowsOf("panels").size)
        assertEquals(phone.state.histories.calendar.units.map { "${it.deviceSeq}" }, server.table("history_unit").rows.values.map { it["device_seq"].toString() })
    }

    /** A project `deploy-supabase.bat` was not run against since: the sync works as it did. */
    @Test
    fun a_server_that_refuses_no_row_yet_takes_them_all_the_same() = runTest {
        val server = FakeSupabase({ t0 }).apply { refusesUnseenRows = false }
        val (desk, phone) = twoDevices(server)
        desk.edit { it.copy(chores = listOf(chore)) }
        phone.edit { it.copy(soundVolume = 0.5) }
        coroutineScope { for (device in listOf(desk, phone)) launch { device.sync.reconcile() } }
        for (device in listOf(desk, phone)) device.sync.reconcile()
        for (device in listOf(desk, phone)) {
            assertEquals(org.example.project.scheduler.sync.SyncState.Idle, device.sync.state.value, device.id)
            assertEquals(listOf("reminder-1"), device.state.chores.map { it.id }, device.id)
            assertEquals(0.5, device.state.soundVolume, device.id)
        }
    }

    /**
     * *"minus those the user decided to permanently delete"*: an edit undone, then gone for good under a new one before the device
     * synced again, is no edit any more on the other device either.
     */
    @Test
    fun an_edit_undone_and_replaced_between_two_syncs_is_one_no_more_on_the_other_device() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        val hour = 3_600_000L
        fun add(kind: String, hours: Int) = desk.act(SchedulerIntent.AddRestrictivePeriod(kind, t0 + hours * hour, t0 + (hours + 1) * hour))
        val screen = org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN
        fun SyncedDevice.periods() = state.panels.filter { it.restrictiveKind == screen }.map { (it.startEpochMillis - t0) / hour }
        add(screen, 30)
        desk.sync.reconcile()
        phone.sync.reconcile()
        assertEquals(listOf(30L), phone.periods())
        val first = phone.state.histories.calendar.units.single().deviceSeq

        desk.act(SchedulerIntent.UndoAll)
        add(screen, 40)
        desk.sync.reconcile()
        phone.sync.reconcile()
        assertEquals(listOf(40L), desk.periods())
        assertEquals(listOf(40L), phone.periods())
        val units = phone.state.histories.calendar.units
        assertEquals(1, units.size)
        assertTrue(units.none { it.deviceSeq == first }, "the edit deleted for good is told")
    }

    /**
     * The same, of an edit the other device had built on, unaware: what it did since taken back, its row says the block is where it
     * had found it, by an edit that is no more.
     */
    @Test
    fun a_block_put_back_where_an_edit_deleted_for_good_had_it_is_where_the_edits_still_made_put_it() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        val hour = 3_600_000L
        val screen = org.example.project.scheduler.domain.PeriodKinds.NO_SCREEN
        fun SyncedDevice.periods() = state.panels.filter { it.restrictiveKind == screen }.map { (it.startEpochMillis - t0) / hour }.sorted()
        fun SyncedDevice.move(from: Int, to: Int) =
            state.panels.first { it.startEpochMillis == t0 + from * hour }.let { act(SchedulerIntent.UpdateTaskPanel(it.id, null, it.title, t0 + to * hour, t0 + (to + 1) * hour, org.example.project.scheduler.model.PanelPins(existence = true))) }
        desk.act(SchedulerIntent.AddRestrictivePeriod(screen, t0 + 30 * hour, t0 + 31 * hour))
        desk.move(30, 40)
        for (device in listOf(desk, phone)) device.sync.reconcile()
        phone.now = desk.now
        desk.act(SchedulerIntent.UndoAll)
        desk.act(SchedulerIntent.AddRestrictivePeriod(screen, t0 + 60 * hour, t0 + 61 * hour))
        phone.now = desk.now
        phone.move(40, 50)
        phone.sync.reconcile()
        phone.act(SchedulerIntent.UndoAll)
        assertEquals(listOf(40L), phone.periods(), "all the phone knows")
        for (device in listOf(desk, phone, desk, phone)) device.sync.reconcile()
        for (device in listOf(desk, phone)) assertEquals(listOf(30L, 60L), device.periods(), device.id)
    }

    /** An id names one thing for ever: what the account last heard of a device's counters never takes them back. */
    @Test
    fun a_pull_never_takes_the_counters_of_ids_back() {
        val here = SchedulerState.empty().copy(nextPanelCounter = 12, nextTaskCounter = 11, nextCellCounter = 10, nextTaskTreeCounter = 9, nextCategoryCounter = 8)
        val pulled = SchedulerState.empty().copy(nextPanelCounter = 5, nextTaskCounter = 40)
        val held = pulled.withLocalViewStateFrom(here)
        assertEquals(listOf(12, 40, 10, 9, 8), listOf(held.nextPanelCounter, held.nextTaskCounter, held.nextCellCounter, held.nextTaskTreeCounter, held.nextCategoryCounter))
    }

    @Test
    fun a_push_whose_answer_was_lost_is_written_again_and_never_pulled_back_over_a_newer_edit() = runTest {
        // Regression (2026-07-27, whole-document sync): a push applied server-side whose answer never arrived was
        // later pulled back over the edits made since. A pull never returns this device's own rows, so nothing is
        // pulled back; but the device must still know what that push may have written, or deleting the entity next
        // would send no tombstone for a row the server does hold.
        val server = FakeSupabase({ t0 })
        val desk = SyncedDevice("desk", server, this)
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()

        desk.edit { it.copy(alarms = listOf(alarm)) }
        server.dropAnswer = { it == "POST scheduler_entity" }
        desk.sync.reconcile()
        server.dropAnswer = { false }
        assertEquals(1, server.rowsOf("alarms").size, "the push landed")
        assertEquals(true, desk.meta.loadSyncMeta()?.dirty, "but the device never heard so")

        desk.edit { it.copy(alarms = emptyList(), chores = listOf(chore)) }
        desk.sync.reconcile()

        assertEquals(emptyList(), desk.state.alarms)
        assertEquals(listOf("reminder-1"), desk.state.chores.map { it.id })
        assertEquals("true", server.rowsOf("alarms").single()["deleted"].toString())
    }

    @Test
    fun a_device_that_has_not_pulled_for_a_week_reads_the_live_rows_in_full_and_misses_no_deletion() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = SyncedDevice("desk", server, this, SchedulerState.empty().copy(alarms = listOf(alarm)))
        val phone = SyncedDevice("phone", server, this)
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
        val desk = SyncedDevice("desk", server, this)
        val phone = SyncedDevice("phone", server, this)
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
        val desk = SyncedDevice("desk", server, this, QuotaAccount.state)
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

    private val tablesOfAReconcile = listOf("account_logout", "scheduler_entity", "history_unit", "device_active_session").map { "GET $it" }

    /** `server-quota.md`: all a reconcile reads comes in one answer (migration 20261226000000). */
    @Test
    fun a_reconcile_reads_the_account_in_one_request() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.act(SchedulerIntent.SetCellTitle(desk.state.lists[desk.state.rootListId]!!.cellIds[0], "Read"))
        desk.sync.reconcile()
        val before = HashMap(server.requestsByCall)
        phone.sync.reconcile()
        fun made(call: String) = (server.requestsByCall[call] ?: 0L) - (before[call] ?: 0L)
        assertEquals(1L, made("POST rpc/pull_account"))
        for (call in tablesOfAReconcile) assertEquals(0L, made(call), call)
        assertEquals(listOf("desk"), phone.state.histories.forCategory(HistoryCategory.Main).units.map { it.deviceId })
    }

    /** A project the migration is not applied to is read table by table, as before, and asked for the function once. */
    @Test
    fun a_server_without_the_function_is_read_table_by_table() = runTest {
        val server = FakeSupabase({ t0 }).apply { undeployed += "pull_account" }
        val (desk, phone) = twoDevices(server)
        desk.act(SchedulerIntent.SetCellTitle(desk.state.lists[desk.state.rootListId]!!.cellIds[0], "Read"))
        desk.sync.reconcile()
        phone.label("Phone", t0 + 10_000)
        phone.sync.reconcile()
        desk.sync.reconcile()
        assertEquals(listOf("Phone"), desk.state.alarms.map { it.label })
        fun SyncedDevice.units() = state.histories.forCategory(HistoryCategory.Main).units.map { Triple(it.deviceId, it.deviceSeq, it.delta) }
        assertTrue(desk.units().isNotEmpty())
        assertEquals(desk.units(), phone.units())
        assertEquals(2L, server.requestsByCall["POST rpc/pull_account"], "once per device and start")
    }

    /** An account of more rows than a page holds is read whole. */
    @Test
    fun an_account_of_several_pages_is_read_whole() = runTest {
        val server = FakeSupabase({ t0 })
        val alarms = (0 until 2_100).map { AlarmEntry(id = "alarm-$it", label = "a$it", timeOfDayMinutes = it % 1_440) }
        val desk = SyncedDevice("desk", server, this, SchedulerState.empty().copy(alarms = alarms))
        desk.sync.signIn("a@b.c", "pw")
        desk.sync.reconcile()
        val phone = SyncedDevice("phone", server, this)
        phone.sync.signIn("a@b.c", "pw")
        phone.sync.reconcile()
        assertEquals(alarms.map { it.id }.toSet(), phone.state.alarms.map { it.id }.toSet())
    }

    /**
     * The unit's row text no longer says what its columns do. A row written before, which says it twice, reads the same; and so
     * does the new one to a build from before, which reads the columns ([SchedulerStateCodec.decodeUnit] is as it was).
     */
    @Test
    fun a_history_unit_written_before_reads_as_one_written_now() = runTest {
        val server = FakeSupabase({ t0 })
        val (desk, phone) = twoDevices(server)
        desk.act(SchedulerIntent.SetCellTitle(desk.state.lists[desk.state.rootListId]!!.cellIds[0], "Read"))
        desk.act(SchedulerIntent.AddPeriodKind("commute"))
        desk.act(SchedulerIntent.Undo)
        desk.sync.reconcile()
        val units = desk.state.histories.all().flatMap { (category, h) -> h.units.map { category.name to it } }.filter { it.second.delta.synced }
        assertTrue(units.any { it.second.undone } && units.any { !it.second.undone })
        for ((_, unit) in units) {
            val text = SchedulerStateCodec.encodeUnitForAccount(unit)
            for (key in listOf("deviceId", "deviceSeq", "changedAt")) assertTrue("\"$key\"" !in text, "$key: $text")
            val read = SchedulerStateCodec.decodeUnit(unit.timeMillis, unit.chronoId, unit.debugTainted, unit.windowColumn(), unit.deviceId, unit.deviceSeq, unit.undone, text)
            assertEquals(SchedulerStateCodec.decodeUnit(unit.timeMillis, unit.chronoId, unit.debugTainted, unit.windowColumn(), unit.deviceId, unit.deviceSeq, unit.undone, SchedulerStateCodec.encodeUnit(unit)), read)
        }
        // The rows as the build before this one wrote them.
        val key = desk.sync.contentKey!!
        for ((category, unit) in units) {
            val sealed = E2ee.encrypt(key, SchedulerStateCodec.encodeUnit(unit), E2ee.historyPlace("desk", category, unit.deviceSeq))
            server.table("history_unit").update(
                { it["category"].toString() == "\"$category\"" && it["device_seq"].toString() == unit.deviceSeq.toString() },
                kotlinx.serialization.json.JsonObject(mapOf("delta" to kotlinx.serialization.json.JsonPrimitive(sealed))), null,
            )
        }
        phone.sync.reconcile()
        val there = phone.state.histories.all().flatMap { (category, h) -> h.units.map { category.name to it } }
        fun said(of: List<Pair<String, org.example.project.scheduler.state.HistoryUnit>>) = of.map { (c, u) -> listOf(c, u.deviceId, u.deviceSeq, u.timeMillis, u.undone, u.undoneBy, u.delta) }.toSet()
        assertEquals(said(units), said(there))
    }

    /** A realistic account, built once. */
    private object QuotaAccount {
        val state: SchedulerState by lazy { org.example.project.quota.QuotaScenario.account() }
    }
}
