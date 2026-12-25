package org.example.project

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.DeclaredAwaySpanRecord
import org.example.project.scheduler.persistence.HistoryPointerRow
import org.example.project.scheduler.persistence.HistoryRow
import org.example.project.scheduler.persistence.PersistedSnapshot
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.SleepGapRecord
import org.example.project.scheduler.persistence.SqlDelightSchedulerStore
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.WindowPlacement
import org.example.project.scheduler.persistence.migrateLegacyJsonPayload
import org.example.project.scheduler.persistence.db.SchedulerDatabase
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.FocusDelta
import org.example.project.scheduler.state.HistoryUnit
import org.example.project.scheduler.state.NoOpDelta
import org.example.project.scheduler.state.SchedulerHistories
import org.example.project.scheduler.state.SchedulerHistory
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.ToggleExpandDelta
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchedulerStoreTest {
    private fun newStore(): SqlDelightSchedulerStore {
        val driver =
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), SchedulerDatabase.Schema)
        return SqlDelightSchedulerStore(SchedulerDatabase(driver))
    }

    /** An empty state plus a multi-category history (Main with two units, Selection with one). */
    private fun stateWithHistory(): SchedulerState {
        val histories =
            SchedulerHistories(
                main =
                    SchedulerHistory(
                        pointer = 1,
                        units =
                            listOf(
                                HistoryUnit(timeMillis = 100, chronoId = 0, delta = ToggleExpandDelta(CellId("c1"))),
                                HistoryUnit(
                                    timeMillis = 200,
                                    chronoId = 1,
                                    delta = FocusDelta(HistoryWindow.Tree, HistoryWindow.Calendar),
                                    debugTainted = true,
                                ),
                            ),
                    ),
                selection =
                    SchedulerHistory(pointer = 0, units = listOf(HistoryUnit(timeMillis = 300, delta = NoOpDelta))),
            )
        return SchedulerState.empty().copy(histories = histories)
    }

    @Test
    fun load_on_empty_db_returns_null() {
        assertNull(newStore().load())
    }

    @Test
    fun round_trips_state_and_per_row_history() {
        val store = newStore()
        val state = stateWithHistory()

        store.save(SchedulerStateCodec.encodeSnapshot(state))
        val snapshot = store.load()!!

        // One row per History Unit across all categories (2 Main + 1 Selection).
        assertEquals(3, snapshot.history.size)
        val loaded = SchedulerStateCodec.decodeSnapshot(snapshot)!!
        assertEquals(state.histories, loaded.histories)
        assertEquals(state.rootListId, loaded.rootListId)
    }

    @Test
    fun redo_branch_truncation_removes_stale_rows() {
        val store = newStore()
        store.save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
        assertEquals(3, store.load()!!.history.size)

        // Shrink the Main history (as a discarded redo branch would), then re-save.
        val shrunk =
            stateWithHistory().let { s ->
                s.copy(histories = s.histories.withCategory(
                    org.example.project.scheduler.state.HistoryCategory.Main,
                    SchedulerHistory(pointer = 0, units = s.histories.main.units.take(1)),
                ))
            }
        store.save(SchedulerStateCodec.encodeSnapshot(shrunk))

        val reloaded = store.load()!!
        assertEquals(2, reloaded.history.size) // 1 Main + 1 Selection; the stale Main row is gone
        assertEquals(shrunk.histories, SchedulerStateCodec.decodeSnapshot(reloaded)!!.histories)
    }

    @Test
    fun migrates_legacy_json_blob_once() {
        val store = newStore()
        val legacyJson = SchedulerStateCodec.encode(stateWithHistory())

        assertTrue(migrateLegacyJsonPayload(store, legacyJson))
        val loaded = SchedulerStateCodec.decodeSnapshot(store.load()!!)!!
        assertEquals(stateWithHistory().histories, loaded.histories)

        // Second call is a no-op because the store already holds data.
        assertEquals(false, migrateLegacyJsonPayload(store, legacyJson))
    }

    @Test
    fun sync_meta_round_trips() {
        val store = newStore()
        assertNull(store.loadSyncMeta())

        val meta =
            SyncMeta(
                deviceId = "device-1",
                lastKnownRevision = 7,
                dirty = true,
                accessToken = "at",
                refreshToken = "rt",
                userId = "user-1",
                email = "a@b.c",
            )
        // This save CHANGES the active account, so the per-account bookkeeping in hand (which describes the
        // account being left) is deliberately not copied onto it: user-1 starts from its own defaults.
        store.saveSyncMeta(meta)
        assertEquals(meta.copy(lastKnownRevision = 0, dirty = false), store.loadSyncMeta())

        // Saves for the SAME account round-trip its bookkeeping as usual.
        store.saveSyncMeta(meta.copy(lastKnownRevision = 7, dirty = true))
        assertEquals(meta, store.loadSyncMeta())
        store.saveSyncMeta(meta.copy(lastKnownRevision = 8, dirty = false))
        assertEquals(8, store.loadSyncMeta()!!.lastKnownRevision)
        assertEquals(false, store.loadSyncMeta()!!.dirty)
    }

    /**
     * PRD §5: the app is always connected to an account and the local scheduler data is partitioned per
     * account, so signing in to another account must not show — nor overwrite — the previous account's data,
     * and switching back must return it verbatim. Nothing is ever deleted by a switch.
     */
    @Test
    fun each_account_keeps_its_own_local_partition_across_switches() {
        val store = newStore()
        fun signInAs(user: String) =
            store.saveSyncMeta(SyncMeta(deviceId = "device-1", userId = user, email = "$user@x.y"))

        signInAs("user-1")
        store.save(PersistedSnapshot("ONE", listOf(HistoryRow("edit", 0, 1_000, 1, false, "{}")), emptyList()))

        signInAs("user-2")
        assertNull(store.load(), "a different account starts empty, it must not see user-1's data")
        store.save(PersistedSnapshot("TWO", emptyList(), listOf(HistoryPointerRow("edit", 3))))
        assertEquals("TWO", store.load()!!.statePayload)

        signInAs("user-1")
        val back = store.load()!!
        assertEquals("ONE", back.statePayload, "the account that was left kept its data")
        assertEquals(1, back.history.size)
        assertTrue(back.pointers.isEmpty(), "user-2's pointer must not leak into user-1")
    }

    /**
     * The per-ACCOUNT sync bookkeeping (revision baseline / dirty flag) must not travel across an account
     * switch: under whole-document LWW, carrying account A's `revision` into account B would let this device
     * push over B's remote snapshot (or ignore it) — see SqlDelightSchedulerStore.saveSyncMeta.
     */
    @Test
    fun the_revision_baseline_is_per_account() {
        val store = newStore()
        store.saveSyncMeta(SyncMeta(deviceId = "d", userId = "user-1"))
        store.saveSyncMeta(SyncMeta(deviceId = "d", userId = "user-1", lastKnownRevision = 12, dirty = true))

        store.saveSyncMeta(SyncMeta(deviceId = "d", userId = "user-2", lastKnownRevision = 12, dirty = true))
        assertEquals(0, store.loadSyncMeta()!!.lastKnownRevision)
        assertEquals(false, store.loadSyncMeta()!!.dirty)

        store.saveSyncMeta(SyncMeta(deviceId = "d", userId = "user-1"))
        assertEquals(12, store.loadSyncMeta()!!.lastKnownRevision, "user-1's own baseline came back")
        assertEquals(true, store.loadSyncMeta()!!.dirty)
    }

    /**
     * Work done before the device had any account (a first launch that could not reach Supabase, or a
     * pre-v9 DB migrated while signed out) lands in the '' partition; the first GUEST account adopts it, so
     * nothing the user did is orphaned.
     */
    @Test
    fun the_first_guest_account_adopts_data_written_without_an_account() {
        val store = newStore()
        store.save(PersistedSnapshot("BEFORE-ACCOUNT", listOf(HistoryRow("edit", 0, 5, 1, false, "{}")), emptyList()))

        store.saveSyncMeta(SyncMeta(deviceId = "d", userId = "guest-1")) // guest created, no email
        store.adoptUnclaimedAccountData("guest-1")

        assertEquals("BEFORE-ACCOUNT", store.load()!!.statePayload)
        assertEquals(1, store.load()!!.history.size)

        // A later account does NOT get it (it was adopted once, and partitions are never merged).
        store.saveSyncMeta(SyncMeta(deviceId = "d", userId = "user-2", email = "u@v.w"))
        store.adoptUnclaimedAccountData("user-2")
        assertNull(store.load())
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v1: app_state +
     * history_unit + history_pointer, no sync_meta) must still load after the sync feature ships, with the
     * 1.sqm migration adding sync_meta on open. Reproduces the on-disk v1 shape, then opens it with the
     * current schema and asserts old data survives and sync_meta is usable.
     */
    @Test
    fun upgrades_pre_sync_v1_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v1", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            // Build the v1 schema by hand (no SchedulerDatabase.Schema), exactly as the old build wrote it.
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                    "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                    "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(null, "PRAGMA user_version = 1", 0)
            raw.close()

            // Open with the current schema: the v1 -> v2 migration must run (adding sync_meta) without
            // dropping the app_state row.
            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            val loaded = store.load()
            assertEquals(payload, loaded!!.statePayload)
            // The new table exists and works (no row yet for an upgraded DB).
            assertNull(store.loadSyncMeta())
            store.saveSyncMeta(SyncMeta(deviceId = "d"))
            assertEquals("d", store.loadSyncMeta()!!.deviceId)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun window_placements_round_trip() {
        val store = newStore()
        assertTrue(store.loadPlacements().isEmpty())

        store.savePlacement("Calendar", WindowPlacement(x = 12f, y = -34f, visible = true))
        store.savePlacement("Sleep", WindowPlacement(x = 5f, y = 6f, width = 320f, height = 0f, visible = false))

        val placements = store.loadPlacements()
        assertEquals(WindowPlacement(x = 12f, y = -34f, visible = true), placements["Calendar"])
        assertEquals(WindowPlacement(x = 5f, y = 6f, width = 320f, height = 0f, visible = false), placements["Sleep"])

        // Upsert: a second save for the same window replaces its single row rather than adding one.
        store.savePlacement("Calendar", WindowPlacement(x = 99f, y = 0f, visible = false))
        assertEquals(WindowPlacement(x = 99f, y = 0f, visible = false), store.loadPlacements()["Calendar"])
        assertEquals(2, store.loadPlacements().size)
    }

    /**
     * Window geometry is LOCAL-ONLY and orthogonal to the synced state: saving a placement must not change
     * the [org.example.project.scheduler.persistence.PersistedSnapshot] the store loads (and thus syncs).
     */
    @Test
    fun window_placements_do_not_affect_persisted_snapshot() {
        val store = newStore()
        store.save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
        val before = store.load()!!

        store.savePlacement("Calendar", WindowPlacement(x = 1f, y = 2f, visible = true))

        assertEquals(before, store.load()!!)
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v2: app_state +
     * history_unit + history_pointer + sync_meta, no window_placement) must still load after this feature
     * ships, with the 2.sqm migration adding window_placement on open. Reproduces the on-disk v2 shape, then
     * opens it with the current schema and asserts old data survives and window placements are usable.
     */
    @Test
    fun upgrades_pre_window_placement_v2_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v2", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                    "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                    "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(null, "PRAGMA user_version = 2", 0)
            raw.close()

            // Open with the current schema: the v2 -> v3 migration must run (adding window_placement) without
            // dropping the app_state row.
            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload)
            // The new table exists and works (no placement yet for an upgraded DB).
            assertTrue(store.loadPlacements().isEmpty())
            store.savePlacement("Calendar", WindowPlacement(x = 7f, y = 8f, visible = true))
            assertEquals(WindowPlacement(x = 7f, y = 8f, visible = true), store.loadPlacements()["Calendar"])
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun sleep_gaps_round_trip() {
        val store = newStore()
        assertTrue(store.loadSleepGaps().isEmpty())

        store.saveSleepGaps(
            listOf(
                SleepGapRecord(deviceId = "desk", startMillis = 1_000, endMillis = 2_000, recordedAtMillis = 9_000),
                SleepGapRecord(deviceId = "desk", startMillis = 5_000, endMillis = 6_000, recordedAtMillis = 9_000),
            ),
        )
        assertEquals(2, store.loadSleepGaps().size)
        assertEquals(
            SleepGapRecord("desk", 1_000, 2_000, 9_000),
            store.loadSleepGaps().first(),
        )

        // Upsert on (deviceId, startMillis): re-recording the same interval replaces the row, not adds one.
        store.saveSleepGaps(listOf(SleepGapRecord("desk", 1_000, 2_500, 9_500)))
        val gaps = store.loadSleepGaps()
        assertEquals(2, gaps.size)
        assertEquals(SleepGapRecord("desk", 1_000, 2_500, 9_500), gaps.first { it.startMillis == 1_000L })

        // A different device's identical start is a distinct row.
        store.saveSleepGaps(listOf(SleepGapRecord("phone", 1_000, 2_000, 9_000)))
        assertEquals(3, store.loadSleepGaps().size)
    }

    /**
     * Sleep gaps are synced per-row OUTSIDE the snapshot (like window geometry): saving gaps must not change
     * the [org.example.project.scheduler.persistence.PersistedSnapshot] the store loads.
     */
    @Test
    fun sleep_gaps_do_not_affect_persisted_snapshot() {
        val store = newStore()
        store.save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
        val before = store.load()!!

        store.saveSleepGaps(listOf(SleepGapRecord("desk", 1_000, 2_000, 9_000)))

        assertEquals(before, store.load()!!)
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v3: app_state + history_unit
     * + history_pointer + sync_meta + window_placement, no device_sleep_gap) must still load after this feature
     * ships, with the 3.sqm migration adding device_sleep_gap on open. Reproduces the on-disk v3 shape, then
     * opens it with the current schema and asserts old data survives and gap storage is usable.
     */
    @Test
    fun upgrades_pre_sleep_gap_v3_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v3", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                    "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                    "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(null, "PRAGMA user_version = 3", 0)
            raw.close()

            // Open with the current schema: the v3 -> v4 migration must run (adding device_sleep_gap) without
            // dropping the app_state row.
            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload)
            assertTrue(store.loadSleepGaps().isEmpty())
            store.saveSleepGaps(listOf(SleepGapRecord("desk", 1_000, 2_000, 9_000)))
            assertEquals(SleepGapRecord("desk", 1_000, 2_000, 9_000), store.loadSleepGaps().single())
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v4: everything through
     * device_sleep_gap, no device_active_session) must still load after this feature ships, with the 4.sqm
     * migration adding device_active_session on open. Reproduces the on-disk v4 shape, then opens it with the
     * current schema and asserts old data survives and active-session storage is usable.
     */
    @Test
    fun upgrades_pre_active_session_v4_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v4", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                    "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                    "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(null, "PRAGMA user_version = 4", 0)
            raw.close()

            // Open with the current schema: the v4 -> v5 migration must run (adding device_active_session)
            // without dropping the app_state row.
            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload)
            assertTrue(store.loadActiveSessions().isEmpty())
            val session = ActiveSessionRecord("desk", 1_000, 2_000, 9_000)
            store.saveActiveSessions(listOf(session))
            assertEquals(session, store.loadActiveSessions().single())
            // The upsert keys on (device_id, start_ms): re-saving the same session with a later end replaces it.
            store.saveActiveSessions(listOf(session.copy(endMillis = 3_000, updatedAtMillis = 9_500)))
            assertEquals(3_000, store.loadActiveSessions().single().endMillis)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by schema v7 (device_active_session WITHOUT the
     * `kind` column) holds session rows an older build recorded. Opening it with the current schema must run
     * 7.sqm (adding `kind`), keep those rows (defaulting to '' → the generic "Device" bubble label), and
     * store new rows with their kind.
     */
    @Test
    fun upgrades_pre_kind_v7_db_and_preserves_session_rows() {
        val dbFile = File.createTempFile("scheduler-v7", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                    "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                    "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT, " +
                    "acknowledged_logout_at INTEGER)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(
                null,
                "INSERT INTO device_active_session(device_id, start_ms, end_ms, updated_at) VALUES ('desk', 1000, 2000, 9000)",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 7", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload)
            val migrated = store.loadActiveSessions().single()
            assertEquals(ActiveSessionRecord("desk", 1_000, 2_000, 9_000, kind = ""), migrated)
            // New rows persist their kind alongside the healed old ones.
            store.saveActiveSessions(listOf(ActiveSessionRecord("phone-1", 5_000, 6_000, 9_500, kind = "phone")))
            assertEquals("phone", store.loadActiveSessions().single { it.deviceId == "phone-1" }.kind)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun sleep_scan_checkpoint_round_trips() {
        val store = newStore()
        assertNull(store.loadSleepScanCheckpoint())

        store.saveSleepScanCheckpoint(1_700_000_000_000)
        assertEquals(1_700_000_000_000, store.loadSleepScanCheckpoint())

        // Upsert: a second save replaces the single row rather than adding one.
        store.saveSleepScanCheckpoint(1_700_000_500_000)
        assertEquals(1_700_000_500_000, store.loadSleepScanCheckpoint())
    }

    /**
     * The sleep-scan checkpoint is LOCAL-ONLY scan progress, orthogonal to the synced state: saving it must
     * not change the [org.example.project.scheduler.persistence.PersistedSnapshot] the store loads (and syncs).
     */
    @Test
    fun sleep_scan_checkpoint_does_not_affect_persisted_snapshot() {
        val store = newStore()
        store.save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
        val before = store.load()!!

        store.saveSleepScanCheckpoint(1_700_000_000_000)

        assertEquals(before, store.load()!!)
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v6: everything through
     * device_active_session + acknowledged_logout_at, no sleep_scan_checkpoint) must still load after this
     * feature ships, with the 6.sqm migration adding sleep_scan_checkpoint on open. Reproduces the on-disk v6
     * shape, then opens it with the current schema and asserts old data survives and the checkpoint is usable.
     */
    @Test
    fun upgrades_pre_sleep_scan_checkpoint_v6_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v6", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                    "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                    "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT, acknowledged_logout_at INTEGER)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(null, "PRAGMA user_version = 6", 0)
            raw.close()

            // Open with the current schema: the v6 -> v7 migration must run (adding sleep_scan_checkpoint)
            // without dropping the app_state row.
            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload)
            assertNull(store.loadSleepScanCheckpoint())
            store.saveSleepScanCheckpoint(1_700_000_000_000)
            assertEquals(1_700_000_000_000, store.loadSleepScanCheckpoint())
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /** The on-disk v8 shape (pre-account-partitioning): unscoped app_state/history + a fat sync_meta. */
    private fun createV8Db(url: String, payload: String, signedInAs: String?) {
        val raw = JdbcSqliteDriver(url, Properties())
        raw.execute(null, "CREATE TABLE app_state (id INTEGER NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
        raw.execute(
            null,
            "CREATE TABLE history_unit (category TEXT NOT NULL, ordinal INTEGER NOT NULL, " +
                "time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, debug_tainted INTEGER NOT NULL, " +
                "delta TEXT NOT NULL, PRIMARY KEY (category, ordinal))",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE history_pointer (category TEXT NOT NULL PRIMARY KEY, pointer INTEGER NOT NULL)",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT, acknowledged_logout_at INTEGER)",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                "visible INTEGER NOT NULL)",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                "PRIMARY KEY (device_id, start_ms))",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
            0,
        )
        raw.execute(null, "INSERT INTO app_state(id, payload) VALUES (0, ?)", 1) { bindString(0, payload) }
        raw.execute(
            null,
            "INSERT INTO history_unit(category, ordinal, time_millis, chrono_id, debug_tainted, delta) " +
                "VALUES ('main', 0, 1000, 1, 0, '{}')",
            0,
        )
        raw.execute(null, "INSERT INTO history_pointer(category, pointer) VALUES ('main', 1)", 0)
        raw.execute(
            null,
            "INSERT INTO sync_meta(id, device_id, last_known_revision, dirty, access_token, refresh_token, " +
                "user_id, email, acknowledged_logout_at) VALUES (0, 'dev-1', 12, 1, 'at', 'rt', ?, ?, 77)",
            2,
        ) {
            bindString(0, signedInAs)
            bindString(1, signedInAs?.let { "$it@x.y" })
        }
        raw.execute(null, "INSERT INTO device_active_session VALUES ('dev-1', 10, 20, 30, 'desktop')", 0)
        raw.execute(null, "PRAGMA user_version = 8", 0)
        raw.close()
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the previous schema (v8: one unscoped
     * `app_state` row and a `sync_meta` carrying the revision baseline) must still load after the accounts
     * rework. Its data belongs to whatever account was signed in, so the 8.sqm migration files it under that
     * account — data, history, pointer and per-account bookkeeping alike — and the device-level rows (device
     * id, session, "screen time") are untouched.
     */
    @Test
    fun upgrades_pre_account_partition_v8_db_of_a_signed_in_device() {
        val dbFile = File.createTempFile("scheduler-v8-in", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            createV8Db(url, payload, signedInAs = "user-1")

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            // Still the signed-in account, and its data is exactly where it was.
            val meta = store.loadSyncMeta()!!
            assertEquals("user-1", meta.userId)
            assertEquals("dev-1", meta.deviceId)
            assertEquals(12, meta.lastKnownRevision, "the revision baseline followed the account")
            assertEquals(true, meta.dirty)
            assertEquals(77, meta.acknowledgedLogoutAtMillis)
            val loaded = store.load()!!
            assertEquals(payload, loaded.statePayload)
            assertEquals(1, loaded.history.size)
            assertEquals(1, loaded.pointers.size)
            // Device-level "screen time" is not account-scoped and survives untouched.
            assertEquals(1, store.loadActiveSessions().size)

            // Another account on the same device sees none of it, and does not disturb it.
            store.saveSyncMeta(SyncMeta(deviceId = "dev-1", userId = "user-2", email = "u2@x.y"))
            assertNull(store.load())
            assertEquals(0, store.loadSyncMeta()!!.lastKnownRevision)
            assertEquals(1, store.loadActiveSessions().size)
            store.saveSyncMeta(SyncMeta(deviceId = "dev-1", userId = "user-1", email = "user-1@x.y"))
            assertEquals(payload, store.load()!!.statePayload)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * The same upgrade for a v8 DB written while SIGNED OUT: that data has no account, so it lands in the
     * unclaimed partition — and the guest account the app now creates on launch adopts it, so the user's
     * existing work simply becomes the guest account's data instead of disappearing.
     */
    @Test
    fun upgrades_pre_account_partition_v8_db_of_a_signed_out_device_into_the_guest_account() {
        val dbFile = File.createTempFile("scheduler-v8-out", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            createV8Db(url, payload, signedInAs = null)

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            // Loads as before while there is no account (the unclaimed partition is the active one).
            assertEquals(payload, store.load()!!.statePayload)

            // Startup creates the guest account, which adopts that data.
            store.saveSyncMeta(SyncMeta(deviceId = "dev-1", userId = "guest-1"))
            store.adoptUnclaimedAccountData("guest-1")
            assertEquals(payload, store.load()!!.statePayload)
            assertEquals(1, store.load()!!.history.size)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the previous schema (v9: `account_sync` without
     * a `base_payload`) must still load after the sync-merge work, keeping its account partition and its
     * revision baseline. The upgraded DB simply has no merge ancestor yet — `null`, which the sync engine
     * reads as "fall back to the last-write-wins pull" — and the column must be usable straight afterwards so
     * the very next completed sync records one.
     */
    @Test
    fun upgrades_pre_merge_base_v9_db_and_leaves_the_ancestor_unknown_until_the_next_sync() {
        val dbFile = File.createTempFile("scheduler-v9", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v9 shape, exactly as 8.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "ordinal INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta TEXT NOT NULL, PRIMARY KEY (account_id, category, ordinal))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO account_sync(account_id, last_known_revision, dirty, acknowledged_logout_at) " +
                    "VALUES ('user-1', 12, 1, 77)",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 9", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            val meta = store.loadSyncMeta()!!
            assertEquals("user-1", meta.userId)
            assertEquals(12, meta.lastKnownRevision, "the revision baseline survives the upgrade")
            assertEquals(true, meta.dirty)
            assertEquals(77, meta.acknowledgedLogoutAtMillis)
            assertNull(meta.baseSnapshot, "an upgraded DB has no ancestor on record yet")
            assertEquals(payload, store.load()!!.statePayload)

            // The next completed sync records one, and it round-trips with the rest of the account bookkeeping.
            store.saveSyncMeta(meta.copy(lastKnownRevision = 13, dirty = false, baseSnapshot = payload))
            assertEquals(payload, store.loadSyncMeta()!!.baseSnapshot)
            assertEquals(13, store.loadSyncMeta()!!.lastKnownRevision)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * The merge ancestor is per ACCOUNT for the same reason the revision is — one account's document is not a
     * usable ancestor for another's, and merging over it would read every entry as added or deleted.
     */
    @Test
    fun the_merge_base_does_not_travel_across_an_account_switch() {
        val store = newStore()
        store.saveSyncMeta(SyncMeta(deviceId = "dev-1", userId = "user-1"))
        store.saveSyncMeta(
            SyncMeta(deviceId = "dev-1", userId = "user-1", lastKnownRevision = 4, baseSnapshot = "ANCESTOR-1"),
        )
        assertEquals("ANCESTOR-1", store.loadSyncMeta()!!.baseSnapshot)

        store.saveSyncMeta(SyncMeta(deviceId = "dev-1", userId = "user-2"))
        assertNull(store.loadSyncMeta()!!.baseSnapshot, "the other account's ancestor must not follow the device")

        store.saveSyncMeta(SyncMeta(deviceId = "dev-1", userId = "user-1"))
        assertEquals("ANCESTOR-1", store.loadSyncMeta()!!.baseSnapshot, "and comes back with its own account")
    }

    /**
     * PRD §8/§15: an "I'm away" EPISODE is a recorded fact and must round-trip. The row is keyed by its
     * START, so opening the episode, every beat that extends it and its close are all the same row — an
     * episode can never come back as a pile of fragments.
     */
    @Test
    fun declared_away_spans_round_trip_and_extend_one_row() {
        val store = newStore()
        assertTrue(store.loadDeclaredAwaySpans().isEmpty())

        // The press opens it degenerate, the beat extends it, the "I'm back" closes it: one row throughout.
        store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(1_000, 1_000))
        store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(1_000, 31_000))
        store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(1_000, 44_000))
        assertEquals(listOf(DeclaredAwaySpanRecord(1_000, 44_000)), store.loadDeclaredAwaySpans())

        store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(90_000, 120_000))
        assertEquals(
            listOf(DeclaredAwaySpanRecord(1_000, 44_000), DeclaredAwaySpanRecord(90_000, 120_000)),
            store.loadDeclaredAwaySpans(),
            "episodes come back oldest first",
        )

        // Pruning drops what had already ENDED at the floor and keeps what straddles it.
        store.pruneDeclaredAwaySpans(50_000)
        assertEquals(listOf(DeclaredAwaySpanRecord(90_000, 120_000)), store.loadDeclaredAwaySpans())
    }

    /**
     * The away episodes are LOCAL-ONLY, like the sleep-scan checkpoint: writing one must not change the
     * [org.example.project.scheduler.persistence.PersistedSnapshot] the store loads (and syncs).
     */
    @Test
    fun declared_away_spans_do_not_affect_persisted_snapshot() {
        val store = newStore()
        store.save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
        val before = store.load()!!

        store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(1_000, 2_000))

        assertEquals(before, store.load()!!)
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v12 — everything
     * through `history_unit.window`, no `device_away_span`) must still load, with 12.sqm adding the table
     * on open and the existing data untouched.
     */
    @Test
    fun upgrades_pre_away_span_v12_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v12", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v12 shape, exactly as 11.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO device_active_session(device_id, start_ms, end_ms, updated_at, kind) " +
                    "VALUES ('dev-1', 1000, 2000, 9000, 'desktop')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 12", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            assertEquals(
                ActiveSessionRecord("dev-1", 1_000, 2_000, 9_000, kind = "desktop"),
                store.loadActiveSessions().single(),
                "the upgrade kept the activity history",
            )
            // An upgraded DB has no away episodes on record, and the new table is usable at once.
            assertTrue(store.loadDeclaredAwaySpans().isEmpty())
            store.saveDeclaredAwaySpan(DeclaredAwaySpanRecord(5_000, 6_000))
            assertEquals(listOf(DeclaredAwaySpanRecord(5_000, 6_000)), store.loadDeclaredAwaySpans())
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v13 — everything
     * through `device_away_span`, no `network_mode`) must still load, with 13.sqm adding the table on open, the
     * existing data untouched, and no offline choice on record.
     */
    @Test
    fun upgrades_pre_network_mode_v13_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v13", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v13 shape, exactly as 12.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "INSERT INTO device_away_span(start_ms, end_ms) VALUES (5000, 6000)", 0)
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO device_active_session(device_id, start_ms, end_ms, updated_at, kind) " +
                    "VALUES ('dev-1', 1000, 2000, 9000, 'desktop')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 13", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            assertEquals(
                ActiveSessionRecord("dev-1", 1_000, 2_000, 9_000, kind = "desktop"),
                store.loadActiveSessions().single(),
                "the upgrade kept the activity history",
            )
            assertEquals(listOf(DeclaredAwaySpanRecord(5_000, 6_000)), store.loadDeclaredAwaySpans(), "the upgrade kept the away episodes")
            // An upgraded DB has no offline choice on record, and the new table is usable at once.
            assertNull(store.loadOfflineChoice())
            store.saveOfflineChoice(true)
            assertEquals(true, store.loadOfflineChoice())
            store.saveOfflineChoice(false)
            assertEquals(false, store.loadOfflineChoice())
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v14 — `window_placement`
     * with position, size and visibility only) must still load, with 14.sqm adding the chrome-state and config
     * columns on open: the existing placement kept, not filled, not reduced, no config — and the new columns
     * usable at once.
     */
    @Test
    fun upgrades_pre_window_chrome_v14_db_and_preserves_placements() {
        val dbFile = File.createTempFile("scheduler-v14", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v14 shape, exactly as 13.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "INSERT INTO device_away_span(start_ms, end_ms) VALUES (5000, 6000)", 0)
            raw.execute(null, "CREATE TABLE network_mode (id INTEGER NOT NULL PRIMARY KEY, offline INTEGER NOT NULL)", 0)
            raw.execute(null, "INSERT INTO network_mode(id, offline) VALUES (0, 1)", 0)
            raw.execute(
                null,
                "INSERT INTO window_placement(window_id, x, y, width, height, visible) " +
                    "VALUES ('Search', 12.5, -40.0, 520.0, 560.0, 1)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO device_active_session(device_id, start_ms, end_ms, updated_at, kind) " +
                    "VALUES ('dev-1', 1000, 2000, 9000, 'desktop')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 14", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            assertEquals(
                ActiveSessionRecord("dev-1", 1_000, 2_000, 9_000, kind = "desktop"),
                store.loadActiveSessions().single(),
                "the upgrade kept the activity history",
            )
            assertEquals(true, store.loadOfflineChoice(), "the upgrade kept the offline choice")
            // The placement is kept, and reads as a window left at its normal size, not reduced, with no config.
            assertEquals(
                WindowPlacement(x = 12.5f, y = -40f, width = 520f, height = 560f, visible = true),
                store.loadPlacements()["Search"],
            )
            // The new columns are usable at once.
            val left =
                WindowPlacement(
                    x = 1f, y = 2f, width = 300f, height = 400f, visible = true,
                    fillWidth = true, fillHeight = false, minimized = true, config = "Task,Alarm\nwake",
                )
            store.savePlacement("Search", left)
            assertEquals(left, store.loadPlacements()["Search"])
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v15 — everything through the
     * window chrome columns, no screen-break history) must still load, with 15.sqm adding the two tables on open:
     * nothing banked yet (a first run re-derives the past once and banks from there), everything else kept, and
     * the new tables usable at once.
     */
    @Test
    fun upgrades_pre_screen_break_history_v15_db_and_preserves_data() {
        val dbFile = File.createTempFile("scheduler-v15", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v15 shape, exactly as 14.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL, fill_width INTEGER NOT NULL DEFAULT 0, " +
                    "fill_height INTEGER NOT NULL DEFAULT 0, minimized INTEGER NOT NULL DEFAULT 0, config TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)",
                0,
            )
            raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "INSERT INTO device_away_span(start_ms, end_ms) VALUES (5000, 6000)", 0)
            raw.execute(null, "CREATE TABLE network_mode (id INTEGER NOT NULL PRIMARY KEY, offline INTEGER NOT NULL)", 0)
            raw.execute(null, "INSERT INTO network_mode(id, offline) VALUES (0, 1)", 0)
            raw.execute(
                null,
                "INSERT INTO window_placement(window_id, x, y, width, height, visible) " +
                    "VALUES ('Search', 12.5, -40.0, 520.0, 560.0, 1)",
                0,
            )
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) {
                bindString(0, payload)
            }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO device_active_session(device_id, start_ms, end_ms, updated_at, kind) " +
                    "VALUES ('dev-1', 1000, 2000, 9000, 'desktop')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 15", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            assertEquals(
                ActiveSessionRecord("dev-1", 1_000, 2_000, 9_000, kind = "desktop"),
                store.loadActiveSessions().single(),
                "the upgrade kept the activity history",
            )
            assertEquals(true, store.loadOfflineChoice(), "the upgrade kept the offline choice")
            assertEquals(
                WindowPlacement(x = 12.5f, y = -40f, width = 520f, height = 560f, visible = true),
                store.loadPlacements()["Search"],
            )
            // Nothing banked yet, and the record round-trips at once: added breaks, the front, and the prune.
            assertEquals(null, store.loadFrozenScreenBreaks())
            val first = listOf(BankedBreak("20s", 1_000, 21_000), BankedBreak("5min", 100_000, 400_000))
            store.saveFrozenScreenBreaks(first, untilMillis = 500_000, lineMillis = 550_000, pruneBeforeMillis = 0)
            assertEquals(FrozenScreenBreaks(first, 500_000, 550_000), store.loadFrozenScreenBreaks())
            store.saveFrozenScreenBreaks(listOf(BankedBreak("20s", 600_000, 620_000)), 700_000, 710_000, pruneBeforeMillis = 21_000)
            assertEquals(
                FrozenScreenBreaks(listOf(BankedBreak("5min", 100_000, 400_000), BankedBreak("20s", 600_000, 620_000)), 700_000, 710_000),
                store.loadFrozenScreenBreaks(),
                "the prune drops what ended at or before its floor",
            )
            // The requirements' one removal (a pose the line is inside when it switches to mode 1) is deleted by its key.
            store.saveFrozenScreenBreaks(emptyList(), 720_000, 720_000, pruneBeforeMillis = 21_000, removed = listOf(BankedBreak("5min", 100_000, 400_000)))
            assertEquals(
                FrozenScreenBreaks(listOf(BankedBreak("20s", 600_000, 620_000)), 720_000, 720_000),
                store.loadFrozenScreenBreaks(),
                "a removed break is gone after a reload",
            )
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v16 — the banked screen breaks and
     * their front, no break machine) must still load, with 16.sqm adding the front's `machine` column on open: the
     * banked record and the front kept, no machine yet (the machine then starts rested at the line, its bars raised by
     * the record), and the machine round-tripping at once.
     */
    @Test
    fun upgrades_pre_break_machine_v16_db_and_keeps_the_banked_record() {
        val dbFile = File.createTempFile("scheduler-v16", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v16 shape, exactly as 15.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL, fill_width INTEGER NOT NULL DEFAULT 0, " +
                    "fill_height INTEGER NOT NULL DEFAULT 0, minimized INTEGER NOT NULL DEFAULT 0, config TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(null, "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)", 0)
            raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "CREATE TABLE network_mode (id INTEGER NOT NULL PRIMARY KEY, offline INTEGER NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE screen_break_history (start_ms INTEGER NOT NULL, label TEXT NOT NULL, " +
                    "end_ms INTEGER NOT NULL, PRIMARY KEY (start_ms, label))",
                0,
            )
            raw.execute(null, "CREATE TABLE screen_break_front (id INTEGER NOT NULL PRIMARY KEY, until_ms INTEGER NOT NULL, line_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "INSERT INTO screen_break_history(start_ms, label, end_ms) VALUES (1000, '20s', 21000)", 0)
            raw.execute(null, "INSERT INTO screen_break_history(start_ms, label, end_ms) VALUES (100000, '5min', 400000)", 0)
            raw.execute(null, "INSERT INTO screen_break_front(id, until_ms, line_ms) VALUES (0, 500000, 550000)", 0)
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) { bindString(0, payload) }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 16", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            val banked = listOf(BankedBreak("20s", 1_000, 21_000), BankedBreak("5min", 100_000, 400_000))
            assertEquals(FrozenScreenBreaks(banked, 500_000, 550_000, machine = null), store.loadFrozenScreenBreaks(), "the record is kept, with no machine yet")

            val specs = org.example.project.scheduler.domain.SchedulerDomain.dynamicPeriodSpecs(
                org.example.project.scheduler.domain.SchedulerDomain.DEFAULT_SCREEN_BREAKS,
            )
            val machine =
                org.example.project.scheduler.domain.BreakMachine.advance(
                    anchoredMachine(500_000, specs), 600_000, org.example.project.scheduler.domain.EyeBreaks.Around(), specs,
                )
            store.saveFrozenScreenBreaks(emptyList(), 600_000, 600_000, pruneBeforeMillis = 0, machine = machine)
            assertEquals(FrozenScreenBreaks(banked, 600_000, 600_000, machine), store.loadFrozenScreenBreaks(), "the machine round-trips")
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v17 — the banked screen breaks,
     * their front and the break machine, no `by_hand`) must still load, with 17.sqm adding the column on open: every
     * break an older build banked is the line's (not put by hand), and a break the user dragged round-trips as theirs.
     */
    @Test
    fun upgrades_pre_hand_placed_break_v17_db_and_keeps_the_banked_record() {
        val dbFile = File.createTempFile("scheduler-v17", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v16 shape, exactly as 15.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL, fill_width INTEGER NOT NULL DEFAULT 0, " +
                    "fill_height INTEGER NOT NULL DEFAULT 0, minimized INTEGER NOT NULL DEFAULT 0, config TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(null, "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)", 0)
            raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "CREATE TABLE network_mode (id INTEGER NOT NULL PRIMARY KEY, offline INTEGER NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE screen_break_history (start_ms INTEGER NOT NULL, label TEXT NOT NULL, " +
                    "end_ms INTEGER NOT NULL, PRIMARY KEY (start_ms, label))",
                0,
            )
            raw.execute(null, "CREATE TABLE screen_break_front (id INTEGER NOT NULL PRIMARY KEY, until_ms INTEGER NOT NULL, line_ms INTEGER NOT NULL, machine TEXT)", 0)
            raw.execute(null, "INSERT INTO screen_break_history(start_ms, label, end_ms) VALUES (1000, '20s', 21000)", 0)
            raw.execute(null, "INSERT INTO screen_break_history(start_ms, label, end_ms) VALUES (100000, '5min', 400000)", 0)
            raw.execute(null, "INSERT INTO screen_break_front(id, until_ms, line_ms) VALUES (0, 500000, 550000)", 0)
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) { bindString(0, payload) }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 17", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            val banked = listOf(BankedBreak("20s", 1_000, 21_000), BankedBreak("5min", 100_000, 400_000))
            assertEquals(
                FrozenScreenBreaks(banked, 500_000, 550_000, machine = null), store.loadFrozenScreenBreaks(),
                "the record is kept, and no break of it was put by hand",
            )

            // A break the user dragged is banked as theirs, and the machine rides with it.
            val byHand = BankedBreak("15min", 420_000, 1_320_000, byHand = true)
            val specs = org.example.project.scheduler.domain.SchedulerDomain.dynamicPeriodSpecs(
                org.example.project.scheduler.domain.SchedulerDomain.DEFAULT_SCREEN_BREAKS,
            )
            val machine =
                anchoredMachine(1_400_000, specs).copy(actions = listOf(1_390_000))
            store.saveFrozenScreenBreaks(listOf(byHand), 1_400_000, 1_400_000, pruneBeforeMillis = 0, machine = machine)
            assertEquals(
                FrozenScreenBreaks(banked + byHand, 1_400_000, 1_400_000, machine), store.loadFrozenScreenBreaks(),
                "the hand-placed break and the machine round-trip",
            )
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v18 — no Claude Code logs kept)
     * must still load, with 18.sqm adding the logs' tables on open: the state and the banked breaks are kept, the
     * account has no logs yet, and logs saved after the upgrade round-trip, per account.
     */
    @Test
    fun upgrades_pre_claude_logs_v18_db_and_keeps_its_data() {
        val dbFile = File.createTempFile("scheduler-v18", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v18 shape, exactly as 17.sqm left it.
            raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                    "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                    "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                    "PRIMARY KEY (account_id, category, seq))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                    "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                    "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                    "acknowledged_logout_at INTEGER, base_payload TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                    "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                    "visible INTEGER NOT NULL, fill_width INTEGER NOT NULL DEFAULT 0, " +
                    "fill_height INTEGER NOT NULL DEFAULT 0, minimized INTEGER NOT NULL DEFAULT 0, config TEXT)",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                    "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
                0,
            )
            raw.execute(
                null,
                "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                    "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                    "PRIMARY KEY (device_id, start_ms))",
                0,
            )
            raw.execute(null, "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)", 0)
            raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
            raw.execute(null, "CREATE TABLE network_mode (id INTEGER NOT NULL PRIMARY KEY, offline INTEGER NOT NULL)", 0)
            raw.execute(
                null,
                "CREATE TABLE screen_break_history (start_ms INTEGER NOT NULL, label TEXT NOT NULL, " +
                    "end_ms INTEGER NOT NULL, by_hand INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (start_ms, label))",
                0,
            )
            raw.execute(null, "CREATE TABLE screen_break_front (id INTEGER NOT NULL PRIMARY KEY, until_ms INTEGER NOT NULL, line_ms INTEGER NOT NULL, machine TEXT)", 0)
            raw.execute(null, "INSERT INTO screen_break_history(start_ms, label, end_ms) VALUES (1000, '20s', 21000)", 0)
            raw.execute(null, "INSERT INTO screen_break_history(start_ms, label, end_ms) VALUES (100000, '5min', 400000)", 0)
            raw.execute(null, "INSERT INTO screen_break_front(id, until_ms, line_ms) VALUES (0, 500000, 550000)", 0)
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) { bindString(0, payload) }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 18", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            val banked = listOf(BankedBreak("20s", 1_000, 21_000), BankedBreak("5min", 100_000, 400_000))
            assertEquals(FrozenScreenBreaks(banked, 500_000, 550_000, machine = null), store.loadFrozenScreenBreaks(), "the record is kept")
            assertEquals("user-1", store.activeClaudeLogAccount())
            assertEquals(emptyList(), store.loadClaudeLogs("user-1"), "no logs kept yet")
            assertEquals(0L, store.loadClaudeLogCursor("user-1"))

            val record =
                org.example.project.claudelogs.ClaudeLogRecord(
                    "1#s1#0", org.example.project.claudelogs.ClaudeLogKind.Prompt, 1L, "s1", null, "C:/code/proj", 0, "Find the bug", "C:/logs/s1.jsonl",
                )
            store.saveClaudeLogs("user-1", listOf(org.example.project.scheduler.persistence.StoredClaudeLog(record, onServer = true)), emptyList())
            store.saveClaudeLogCursor("user-1", 42)
            assertEquals(listOf(org.example.project.scheduler.persistence.StoredClaudeLog(record, onServer = true)), store.loadClaudeLogs("user-1"))
            assertEquals(42L, store.loadClaudeLogCursor("user-1"))
            assertEquals(emptyList(), store.loadClaudeLogs("user-2"), "another account's partition is its own")
            store.saveClaudeLogs("user-1", emptyList(), listOf("1#s1#0"))
            assertEquals(emptyList(), store.loadClaudeLogs("user-1"), "and a dropped record is deleted")
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the *previous* schema (v19 — no server chosen, the app's own
     * always) must still load, with 19.sqm adding `server_choice` on open: the state and the logs are kept, the device has
     * no server of its own yet (the built-in one), and a choice saved after the upgrade round-trips, and goes back.
     */
    @Test
    fun upgrades_pre_server_choice_v19_db_and_keeps_its_data() {
        val dbFile = File.createTempFile("scheduler-v19", ".db").also { it.delete() }
        try {
            val payload = SchedulerStateCodec.encodeSnapshot(stateWithHistory()).statePayload
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            // The v19 shape, exactly as 18.sqm left it.
            createV19Shape(raw)
            raw.execute(null, "INSERT INTO network_mode(id, offline) VALUES (0, 1)", 0)
            raw.execute(null, "INSERT INTO claude_log_sync(account_id, pulled_revision) VALUES ('user-1', 42)", 0)
            raw.execute(null, "INSERT INTO app_state(account_id, payload) VALUES ('user-1', ?)", 1) { bindString(0, payload) }
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 19", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))

            assertEquals(payload, store.load()!!.statePayload, "the upgrade kept the state")
            assertEquals(true, store.loadOfflineChoice(), "and the offline choice")
            assertEquals(42L, store.loadClaudeLogCursor("user-1"), "and the logs' cursor")
            assertEquals(null, store.loadServerChoice(), "no server chosen yet: the built-in one")
            assertEquals(org.example.project.scheduler.sync.SupabaseConfig.DEFAULT, org.example.project.scheduler.sync.SupabaseConfig.chosen(store))

            val mine = org.example.project.scheduler.sync.SupabaseConfig("https://abcd.supabase.co", "eyJ.public")
            store.saveServerChoice(mine)
            assertEquals(mine, store.loadServerChoice())
            assertEquals(mine, org.example.project.scheduler.sync.SupabaseConfig.chosen(store))
            store.saveServerChoice(null)
            assertEquals(null, store.loadServerChoice(), "back to the built-in one")
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /** The tables as 18.sqm left them (schema v19). */
    private fun createV19Shape(raw: JdbcSqliteDriver) {
        raw.execute(null, "CREATE TABLE app_state (account_id TEXT NOT NULL PRIMARY KEY, payload TEXT NOT NULL)", 0)
        raw.execute(
            null,
            "CREATE TABLE history_unit (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                "seq INTEGER NOT NULL, time_millis INTEGER NOT NULL, chrono_id INTEGER NOT NULL, " +
                "debug_tainted INTEGER NOT NULL, delta_length INTEGER NOT NULL DEFAULT -1, " +
                "delta_hash INTEGER, delta TEXT NOT NULL, window TEXT, " +
                "PRIMARY KEY (account_id, category, seq))",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE history_pointer (account_id TEXT NOT NULL, category TEXT NOT NULL, " +
                "pointer INTEGER NOT NULL, PRIMARY KEY (account_id, category))",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE sync_meta (id INTEGER NOT NULL PRIMARY KEY, device_id TEXT NOT NULL, " +
                "access_token TEXT, refresh_token TEXT, user_id TEXT, email TEXT)",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE account_sync (account_id TEXT NOT NULL PRIMARY KEY, " +
                "last_known_revision INTEGER NOT NULL DEFAULT 0, dirty INTEGER NOT NULL DEFAULT 0, " +
                "acknowledged_logout_at INTEGER, base_payload TEXT)",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE window_placement (window_id TEXT NOT NULL PRIMARY KEY, x REAL NOT NULL, " +
                "y REAL NOT NULL, width REAL NOT NULL DEFAULT 0, height REAL NOT NULL DEFAULT 0, " +
                "visible INTEGER NOT NULL, fill_width INTEGER NOT NULL DEFAULT 0, " +
                "fill_height INTEGER NOT NULL DEFAULT 0, minimized INTEGER NOT NULL DEFAULT 0, config TEXT)",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE device_sleep_gap (device_id TEXT NOT NULL, sleep_start INTEGER NOT NULL, " +
                "sleep_end INTEGER NOT NULL, recorded_at INTEGER NOT NULL, PRIMARY KEY (device_id, sleep_start))",
            0,
        )
        raw.execute(
            null,
            "CREATE TABLE device_active_session (device_id TEXT NOT NULL, start_ms INTEGER NOT NULL, " +
                "end_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT '', " +
                "PRIMARY KEY (device_id, start_ms))",
            0,
        )
        raw.execute(null, "CREATE TABLE sleep_scan_checkpoint (id INTEGER NOT NULL PRIMARY KEY, scanned_through INTEGER NOT NULL)", 0)
        raw.execute(null, "CREATE TABLE device_away_span (start_ms INTEGER NOT NULL PRIMARY KEY, end_ms INTEGER NOT NULL)", 0)
        raw.execute(null, "CREATE TABLE network_mode (id INTEGER NOT NULL PRIMARY KEY, offline INTEGER NOT NULL)", 0)
        raw.execute(
            null,
            "CREATE TABLE screen_break_history (start_ms INTEGER NOT NULL, label TEXT NOT NULL, " +
                "end_ms INTEGER NOT NULL, by_hand INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (start_ms, label))",
            0,
        )
        raw.execute(null, "CREATE TABLE screen_break_front (id INTEGER NOT NULL PRIMARY KEY, until_ms INTEGER NOT NULL, line_ms INTEGER NOT NULL, machine TEXT)", 0)
        raw.execute(
            null,
            "CREATE TABLE claude_log_entry (account_id TEXT NOT NULL, entry_id TEXT NOT NULL, kind TEXT NOT NULL, " +
                "time_millis INTEGER, session TEXT NOT NULL, session_title TEXT, project TEXT NOT NULL, " +
                "ordinal INTEGER NOT NULL, path TEXT NOT NULL, on_server INTEGER NOT NULL DEFAULT 0, " +
                "text TEXT NOT NULL, PRIMARY KEY (account_id, entry_id))",
            0,
        )
        raw.execute(null, "CREATE TABLE claude_log_sync (account_id TEXT NOT NULL PRIMARY KEY, pulled_revision INTEGER NOT NULL)", 0)
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the previous schema (v20 — no end-to-end encryption key)
     * must still load, with 20.sqm adding `account_sync.e2ee_key` on open: the account's bookkeeping is kept, it has no
     * key yet (the engine then makes or asks for one), and a key saved after the upgrade round-trips.
     */
    @Test
    fun upgrades_pre_e2ee_v20_db_and_keeps_its_data() {
        val dbFile = File.createTempFile("scheduler-v20", ".db").also { it.delete() }
        try {
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            createV19Shape(raw)
            raw.execute(null, "CREATE TABLE server_choice (id INTEGER NOT NULL PRIMARY KEY, base_url TEXT NOT NULL, anon_key TEXT NOT NULL)", 0)
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO account_sync(account_id, last_known_revision, dirty, acknowledged_logout_at, base_payload) " +
                    "VALUES ('user-1', 77, 1, 5, 'base')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 20", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))
            val meta = store.loadSyncMeta()!!
            assertEquals(77L, meta.lastKnownRevision, "the upgrade kept the account's bookkeeping")
            assertEquals(true, meta.dirty)
            assertEquals(5L, meta.acknowledgedLogoutAtMillis)
            assertEquals("base", meta.baseSnapshot)
            assertEquals(null, meta.contentKey, "no key yet")
            store.saveSyncMeta(meta.copy(contentKey = "a2V5"))
            assertEquals("a2V5", store.loadSyncMeta()!!.contentKey, "a key saved after the upgrade round-trips")
            assertEquals(77L, store.loadSyncMeta()!!.lastKnownRevision)
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the previous schema (v21 — no row edit dates) must still
     * load, with 21.sqm adding `account_sync.row_edited_at` on open: the account's bookkeeping and its key are kept, no
     * edit is dated, and the dates saved after the upgrade round-trip without rewriting the rest.
     */
    @Test
    fun upgrades_pre_edit_dates_v21_db_and_keeps_its_data() {
        val dbFile = File.createTempFile("scheduler-v21", ".db").also { it.delete() }
        try {
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val raw = JdbcSqliteDriver(url, Properties())
            createV19Shape(raw)
            raw.execute(null, "CREATE TABLE server_choice (id INTEGER NOT NULL PRIMARY KEY, base_url TEXT NOT NULL, anon_key TEXT NOT NULL)", 0)
            raw.execute(null, "ALTER TABLE account_sync ADD COLUMN e2ee_key TEXT", 0)
            raw.execute(
                null,
                "INSERT INTO sync_meta(id, device_id, access_token, refresh_token, user_id, email) " +
                    "VALUES (0, 'dev-1', 'at', 'rt', 'user-1', 'u1@x.y')",
                0,
            )
            raw.execute(
                null,
                "INSERT INTO account_sync(account_id, last_known_revision, dirty, acknowledged_logout_at, base_payload, e2ee_key) " +
                    "VALUES ('user-1', 77, 1, 5, 'base', 'a2V5')",
                0,
            )
            raw.execute(null, "PRAGMA user_version = 21", 0)
            raw.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))
            val meta = store.loadSyncMeta()!!
            assertEquals(77L, meta.lastKnownRevision, "the upgrade kept the account's bookkeeping")
            assertEquals("base", meta.baseSnapshot)
            assertEquals("a2V5", meta.contentKey, "and its key")
            assertEquals(null, meta.rowEditedAt, "no edit is dated yet")
            store.saveRowEditedAt(meta.copy(rowEditedAt = "{\"alarms/a\":1}", baseSnapshot = "not written"))
            val after = store.loadSyncMeta()!!
            assertEquals("{\"alarms/a\":1}", after.rowEditedAt, "the dates round-trip")
            assertEquals("base", after.baseSnapshot, "saving the dates rewrites nothing else")
            store.saveSyncMeta(after.copy(lastKnownRevision = 78))
            assertEquals("{\"alarms/a\":1}", store.loadSyncMeta()!!.rowEditedAt, "a full save keeps them")
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /**
     * Persisted-DB compatibility (docs/invariants/persistence.md): a DB written by the previous schema (v22 — no account
     * log) must still load, with 22.sqm adding `device_account_log` seeded with the account signed in (its whole past,
     * which is all this device can still tell); a switch after the upgrade is logged at the store's clock.
     */
    @Test
    fun upgrades_pre_account_log_v22_db_and_seeds_the_account_signed_in() {
        val dbFile = File.createTempFile("scheduler-v22", ".db").also { it.delete() }
        try {
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val current = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            current.execute(null, "INSERT INTO sync_meta(id, device_id, user_id) VALUES (0, 'dev-1', 'user-1')", 0)
            current.execute(null, "DROP TABLE device_account_log", 0)
            current.execute(null, "DROP TABLE device_data_carry", 0)
            current.execute(null, "PRAGMA user_version = 22", 0)
            current.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver), wallClockMillis = { 5_000L })
            assertEquals(
                listOf(org.example.project.scheduler.persistence.DeviceAccountEntry(0, "user-1")),
                store.loadDeviceAccountLog(),
                "the account signed in has the whole past",
            )
            val meta = store.loadSyncMeta()!!
            store.saveSyncMeta(meta.copy(lastKnownRevision = 3))
            assertEquals(1, store.loadDeviceAccountLog().size, "a save in the same account logs nothing")
            store.saveSyncMeta(meta.copy(userId = "user-2"))
            assertEquals(
                org.example.project.scheduler.persistence.DeviceAccountEntry(5_000L, "user-2"),
                store.loadDeviceAccountLog().last(),
                "a switch is logged when it happens",
            )
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    /** A DB written by v23 (no `device_data_carry`) still loads, with 23.sqm adding it empty; what it is given comes back. */
    @Test
    fun upgrades_pre_device_data_carry_v23_db_and_keeps_its_data() {
        val dbFile = File.createTempFile("scheduler-v23", ".db").also { it.delete() }
        try {
            val url = "jdbc:sqlite:${dbFile.absolutePath}"
            val current = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            SqlDelightSchedulerStore(SchedulerDatabase(current)).save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
            current.execute(null, "DROP TABLE device_data_carry", 0)
            current.execute(null, "PRAGMA user_version = 23", 0)
            current.close()

            val driver = JdbcSqliteDriver(url, Properties(), SchedulerDatabase.Schema)
            val store = SqlDelightSchedulerStore(SchedulerDatabase(driver))
            assertEquals(3, store.load()!!.history.size)
            assertEquals(null, store.loadDeviceDataCarry())
            val carry = org.example.project.scheduler.persistence.DeviceDataCarry("guest", "user-1", "{}")
            store.saveDeviceDataCarry(carry)
            assertEquals(carry, store.loadDeviceDataCarry())
            store.saveDeviceDataCarry(null)
            assertEquals(null, store.loadDeviceDataCarry())
            driver.close()
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun file_backed_db_persists_across_reopen() {
        val dbFile = File.createTempFile("scheduler-test", ".db").also { it.delete() }
        try {
            // First open creates the schema, then writes.
            val firstDriver =
                JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}", Properties(), SchedulerDatabase.Schema)
            SqlDelightSchedulerStore(SchedulerDatabase(firstDriver))
                .save(SchedulerStateCodec.encodeSnapshot(stateWithHistory()))
            firstDriver.close()

            // Reopen the existing file: the schema overload must NOT fail on already-created tables,
            // and the previously written data must be readable.
            val secondDriver =
                JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}", Properties(), SchedulerDatabase.Schema)
            val reloaded = SqlDelightSchedulerStore(SchedulerDatabase(secondDriver)).load()!!
            assertEquals(3, reloaded.history.size)
            assertEquals(stateWithHistory().histories, SchedulerStateCodec.decodeSnapshot(reloaded)!!.histories)
            secondDriver.close()
        } finally {
            dbFile.delete()
        }
    }
}
