package org.example.project

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Instant
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * PRD §15 active sessions: a reconcile is the ONLY channel that carries them (any trigger — startup, an
 * account change, the debounced auto-push, a Realtime poke, the button — but never a timer of their own).
 * It pushes this device's own rows (never the signed-out `local` / legacy `remote-activity` rows) and pulls
 * every peer's into the local store, so the calendar can show which devices were open during past panels.
 * Also covers the phone's foreground activity model: each beat claims a one-minute lease (`[now, now+1min]`)
 * while the desktop claims only what its beat observed.
 */
class ActiveSessionSyncTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val config = SupabaseConfig("https://test.supabase.co", "anon-key")

    private class FakeMetaStore(private var meta: SyncMeta? = null) : SyncMetaStore {
        override fun loadSyncMeta(): SyncMeta? = meta

        override fun saveSyncMeta(meta: SyncMeta) {
            this.meta = meta
        }
    }

    private class FakeSessionStore : ActiveSessionStore {
        val rows = LinkedHashMap<Pair<String, Long>, ActiveSessionRecord>()

        override fun loadActiveSessions(): List<ActiveSessionRecord> = rows.values.sortedBy { it.startMillis }

        override fun saveActiveSessions(records: List<ActiveSessionRecord>) {
            records.forEach { rows[it.deviceId to it.startMillis] = it }
        }

        override fun deleteActiveSessionsForDevice(deviceId: String) {
            rows.keys.removeAll { it.first == deviceId }
        }
    }

    /** The remote table + a capture of what the client pushed there ([pushedDeviceIds]). */
    private class FakeServer(
        var sessionRowsJson: String = "[]",
        var logoutAtMillis: Long? = null,
    ) {
        val pushedDeviceIds = mutableListOf<String>()
        /** Each pushed row as `device:start-end`. */
        val pushedRows = mutableListOf<String>()
        var sessionRequests = 0
        /** The filters of each session read, in order. */
        val sessionReads = mutableListOf<Map<String, String>>()
    }

    private fun harness(server: FakeServer): RemoteSnapshotClient {
        val engine =
            MockEngine { request ->
                val path = request.url.encodedPath
                val body = (request.body as? TextContent)?.text ?: ""
                val jsonHeader = headersOf("Content-Type", "application/json")
                when {
                    path.startsWith("/auth/v1") ->
                        respond(
                            """{"access_token":"at","refresh_token":"rt","user":{"id":"user-1"}}""",
                            HttpStatusCode.OK,
                            jsonHeader,
                        )

                    path.endsWith("/account_logout") ->
                        respond(
                            server.logoutAtMillis?.let { """[{"logout_at":"${Instant.fromEpochMilliseconds(it)}"}]""" }
                                ?: "[]",
                            HttpStatusCode.OK,
                            jsonHeader,
                        )

                    // No device has made the account's encryption key yet: the sign-in makes and stores one.
                    path.endsWith("/account_key") && request.method == HttpMethod.Get ->
                        respond("[]", HttpStatusCode.OK, jsonHeader)

                    path.endsWith("/account_key") ->
                        respond("", HttpStatusCode.Created, jsonHeader)

                    (path.endsWith("/scheduler_entity") || path.endsWith("/history_unit")) && request.method == HttpMethod.Get ->
                        respond("[]", HttpStatusCode.OK, jsonHeader)

                    path.endsWith("/scheduler_entity") || path.endsWith("/history_unit") ->
                        respond("", HttpStatusCode.Created, jsonHeader)

                    path.endsWith("/device_active_session") && request.method == HttpMethod.Post -> {
                        server.sessionRequests++
                        json.parseToJsonElement(body).jsonArray.forEach {
                            server.pushedDeviceIds.add(it.jsonObject["device_id"]!!.jsonPrimitive.content)
                            server.pushedRows.add(
                                "${it.jsonObject["device_id"]!!.jsonPrimitive.content}:" +
                                    "${it.jsonObject["start_ms"]!!.jsonPrimitive.content}-${it.jsonObject["end_ms"]!!.jsonPrimitive.content}",
                            )
                        }
                        respond("", HttpStatusCode.Created, jsonHeader)
                    }

                    path.endsWith("/device_active_session") && request.method == HttpMethod.Get -> {
                        server.sessionRequests++
                        server.sessionReads += request.url.parameters.names().associateWith { request.url.parameters[it].orEmpty() }
                        respond(server.sessionRowsJson, HttpStatusCode.OK, jsonHeader)
                    }

                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
        return RemoteSnapshotClient(config, HttpClient(engine))
    }

    private fun snap() =
        org.example.project.scheduler.persistence.SchedulerStateCodec.encodeSnapshot(org.example.project.scheduler.state.SchedulerState.empty())

    @Test
    fun reconcile_pushes_only_own_rows_and_pulls_peers_into_the_store() = runTest {
        val server = FakeServer(
            sessionRowsJson =
                """[{"device_id":"peer","start_ms":100,"end_ms":200,"updated_at":250,"kind":"phone"},""" +
                    """{"device_id":"self","start_ms":10,"end_ms":20,"updated_at":25,"kind":"desktop"}]""",
        )
        val store = FakeSessionStore()
        store.saveActiveSessions(
            listOf(
                ActiveSessionRecord("self", 10, 30, 35, "desktop"),
                // Signed-out-era and legacy adoption rows belong to no peer and must never be pushed.
                ActiveSessionRecord("local", 1, 2, 3, ""),
                ActiveSessionRecord(SchedulerEngine.REMOTE_ACTIVITY_DEVICE_ID, 4, 5, 6, ""),
            ),
        )
        val meta = FakeMetaStore(SyncMeta(deviceId = "self"))
        val sync = SchedulerSyncEngine(harness(server), meta, json, activeSessionStore = store)
            .apply { bind({ snap() }, { _, _ -> true }) }

        sync.signIn("a@b.c", "pw")
        sync.reconcile()

        assertEquals(listOf("self"), server.pushedDeviceIds, "only this install's own rows are pushed")
        val peer = store.rows["peer" to 100L]!!
        assertEquals(200L, peer.endMillis)
        assertEquals("phone", peer.kind, "the pulled peer row carries its device kind for the bubble label")
        // The server's echo of our own row must not clobber the fresher local one.
        assertEquals(30L, store.rows["self" to 10L]!!.endMillis)
    }

    /** A meta store that also keeps the device's account log, as the SQLite store does. */
    private class LoggedMetaStore(
        private var meta: SyncMeta?,
        private val log: List<org.example.project.scheduler.persistence.DeviceAccountEntry>,
    ) : SyncMetaStore, org.example.project.scheduler.persistence.DeviceAccountLogStore {
        override fun loadSyncMeta(): SyncMeta? = meta

        override fun saveSyncMeta(meta: SyncMeta) {
            this.meta = meta
        }

        override fun loadDeviceAccountLog() = log

        override fun logDeviceAccount(accountId: String) = Unit
    }

    @Test
    fun own_rows_go_only_to_the_account_the_device_was_associated_with() = runTest {
        // docs/scheduler/scheduler requirements.md (2026-12-19): a device is associated with the account at t if the next
        // account it is logged to after t is that one. This device was in user-0 until 1000, then in user-1 (the sign-in).
        val server = FakeServer()
        val store = FakeSessionStore()
        store.saveActiveSessions(
            listOf(
                ActiveSessionRecord("self", 100, 200, 200, "desktop"),
                ActiveSessionRecord("self", 900, 1_100, 1_100, "desktop"),
                ActiveSessionRecord("self/os", 1_200, 1_300, 1_300, "desktop"),
            ),
        )
        val log = listOf(
            org.example.project.scheduler.persistence.DeviceAccountEntry(0, "user-0"),
            org.example.project.scheduler.persistence.DeviceAccountEntry(1_000, "user-1"),
        )
        val sync = SchedulerSyncEngine(harness(server), LoggedMetaStore(SyncMeta(deviceId = "self"), log), json, activeSessionStore = store)
            .apply { bind({ snap() }, { _, _ -> true }) }
        sync.signIn("a@b.c", "pw")
        sync.reconcile()
        assertEquals(
            setOf("self:1000-1100", "self/os:1200-1300"),
            server.pushedRows.toSet(),
            "what it did under user-0 stays out of user-1; a session across the switch is cut there; the OS record goes too",
        )
    }

    @Test
    fun a_first_pull_for_an_account_drops_the_peers_another_account_left() = runTest {
        val server = FakeServer(sessionRowsJson = """[{"device_id":"peer","start_ms":100,"end_ms":200,"updated_at":250,"kind":"phone","revision":3}]""")
        val store = FakeSessionStore()
        store.saveActiveSessions(
            listOf(
                ActiveSessionRecord("other-account-peer", 10, 20, 20, "phone"),
                ActiveSessionRecord("self", 10, 30, 35, "desktop"),
                ActiveSessionRecord("self/os", 40, 50, 50, "desktop"),
            ),
        )
        val sync = SchedulerSyncEngine(harness(server), FakeMetaStore(SyncMeta(deviceId = "self")), json, activeSessionStore = store)
            .apply { bind({ snap() }, { _, _ -> true }) }
        sync.signIn("a@b.c", "pw")
        sync.reconcile()
        assertEquals(
            setOf("peer", "self", "self/os"),
            store.rows.keys.map { it.first }.toSet(),
            "a peer of the account pulled before is not a device of this one; this device's own rows stay",
        )
    }

    @Test
    fun a_reconcile_sends_only_the_session_rows_that_changed_since_the_last_push() = runTest {
        // Live 2026-11-22: the session in progress grows every minute, and comparing the whole list re-sent all ~120
        // rows at every reconcile. A launch sends every row once; after that only a new or grown row goes.
        val server = FakeServer()
        val store = FakeSessionStore()
        store.saveActiveSessions((0 until 50).map { ActiveSessionRecord("self", it * 1_000L, it * 1_000L + 500, it * 1_000L + 500, "desktop") })
        val meta = FakeMetaStore(SyncMeta(deviceId = "self"))
        val sync = SchedulerSyncEngine(harness(server), meta, json, activeSessionStore = store).apply { bind({ snap() }, { _, _ -> true }) }
        sync.signIn("a@b.c", "pw")
        sync.reconcile()
        assertEquals(50, server.pushedDeviceIds.size, "the first reconcile sends every row")

        server.pushedDeviceIds.clear()
        sync.reconcile()
        assertEquals(0, server.pushedDeviceIds.size, "nothing changed, nothing sent")

        // The live session grows, and a new one starts.
        store.saveActiveSessions(listOf(ActiveSessionRecord("self", 49_000L, 49_900L, 49_900L, "desktop"), ActiveSessionRecord("self", 60_000L, 60_100L, 60_100L, "desktop")))
        sync.reconcile()
        assertEquals(2, server.pushedDeviceIds.size, "only the grown and the new row are sent")
    }

    @Test
    fun a_reconcile_reads_only_the_peer_sessions_written_since_the_last_read() = runTest {
        // Live 2026-11-22: every reconcile downloaded the peers' whole week. The first read of a launch reads the
        // horizon; the next ones ask the server for rows past the highest REVISION read (migration 20261122000000) —
        // never a device's clock.
        val server = FakeServer(
            sessionRowsJson =
                """[{"device_id":"peer","start_ms":100,"end_ms":200,"updated_at":250,"kind":"phone","revision":41},""" +
                    """{"device_id":"peer","start_ms":300,"end_ms":400,"updated_at":450,"kind":"phone","revision":57}]""",
        )
        val store = FakeSessionStore()
        val meta = FakeMetaStore(SyncMeta(deviceId = "self"))
        val sync = SchedulerSyncEngine(harness(server), meta, json, activeSessionStore = store).apply { bind({ snap() }, { _, _ -> true }) }
        sync.signIn("a@b.c", "pw")
        sync.reconcile()
        assertTrue("end_ms" in server.sessionReads.first() && "revision" !in server.sessionReads.first(), "the first read is the horizon: ${server.sessionReads.first()}")
        assertEquals(2, store.rows.keys.count { it.first == "peer" })

        server.sessionRowsJson = "[]"
        sync.reconcile()
        assertEquals("gt.57", server.sessionReads.last()["revision"], "then only what was written after the newest row read")
        assertTrue("end_ms" !in server.sessionReads.last())
        sync.reconcile()
        assertEquals("gt.57", server.sessionReads.last()["revision"], "an empty read keeps the cursor")
        assertEquals(2, store.rows.keys.count { it.first == "peer" }, "nothing pulled is lost")
    }

    @Test
    fun remote_force_logout_skips_the_session_channel_entirely() = runTest {
        val server = FakeServer()
        val store = FakeSessionStore()
        store.saveActiveSessions(listOf(ActiveSessionRecord("self", 10, 30, 35, "desktop")))
        val meta = FakeMetaStore(SyncMeta(deviceId = "self"))
        val sync = SchedulerSyncEngine(harness(server), meta, json, activeSessionStore = store)
            .apply { bind({ snap() }, { _, _ -> true }) }

        sync.signIn("a@b.c", "pw")
        server.logoutAtMillis = 5_000L // account emptied after login
        sync.reconcile()

        assertEquals(0, server.sessionRequests, "a force-logged-out reconcile must push/pull nothing")
    }

    // ---- The phone's foreground one-minute lease vs. the desktop's observed-only beat ----

    private class FixedClock(var now: Long) : AppClock {
        override fun nowMillis(): Long = now
    }

    private fun engine(
        kind: DeviceKind,
        store: FakeSessionStore,
        clock: AppClock,
        scope: CoroutineScope,
    ): SchedulerEngine =
        SchedulerEngine(
            vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default),
            clock = clock,
            scope = scope,
            deviceKind = kind,
            screenActive = { true },
            activeSessionStore = store,
        )

    @Test
    fun phone_beat_claims_a_one_minute_foreground_lease() = runTest {
        val store = FakeSessionStore()
        val clock = FixedClock(1_000_000)
        val engine = engine(DeviceKind.Phone, store, clock, CoroutineScope(Dispatchers.Unconfined))

        engine.heartbeatSampleForTest(active = true, suspended = false)
        val opened = store.rows.values.single()
        assertEquals(1_000_000L, opened.startMillis)
        assertEquals(1_060_000L, opened.endMillis, "the phone claims [now, now + 1 min]")
        assertEquals("phone", opened.kind)

        // The next renewal (a minute later) extends the SAME row's lease — one continuous session.
        clock.now = 1_060_000
        engine.heartbeatSampleForTest(active = true, suspended = false)
        val extended = store.rows.values.single()
        assertEquals(1_000_000L, extended.startMillis)
        assertEquals(1_120_000L, extended.endMillis)

        // A lock the app sees ends the session there: mode "rest" begins (`default constraints and optimization goals.md`, 2026-12-23).
        // The lease bounds what an app that was killed can claim.
        clock.now = 1_090_000
        engine.heartbeatSampleForTest(active = false, suspended = false)
        assertEquals(1_090_000L, store.rows.values.single().endMillis)
        assertTrue(engine.activeSince.value == null, "no open session while locked")
    }

    @Test
    fun desktop_beat_claims_only_the_observed_instant() = runTest {
        val store = FakeSessionStore()
        val clock = FixedClock(500_000)
        val engine = engine(DeviceKind.Desktop, store, clock, CoroutineScope(Dispatchers.Unconfined))

        engine.heartbeatSampleForTest(active = true, suspended = false)
        val row = store.rows.values.single()
        assertEquals(500_000L, row.startMillis)
        assertEquals(500_000L, row.endMillis, "no lease on the desktop — the beat records what it saw")
        assertEquals("desktop", row.kind)
    }
}
