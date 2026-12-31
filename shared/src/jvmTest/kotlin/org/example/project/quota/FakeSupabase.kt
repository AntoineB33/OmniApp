package org.example.project.quota

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.example.project.scheduler.sync.DeviceHeartbeatPublisher

/**
 * `docs/invariants/server-quota.md`: **an in-memory Supabase that counts what the real one would bill.**
 *
 * It answers the app's real HTTP calls — PostgREST reads and writes on any table, the RPCs, the Edge Functions,
 * GoTrue — through a Ktor [MockEngine], so the code under test is the app's own `RemoteSnapshotClient` and sync
 * engine, byte for byte. The production triggers that change what is stored are emulated too (migration
 * 20260917000000): the row revision sequence, the account's head row, the history trim. Around that it meters the
 * free-tier quotas ([FreeTierQuota]):
 *
 * - **Database size** — per table, the Postgres footprint: live rows **plus the dead versions every UPDATE and
 *   DELETE leaves behind until autovacuum reclaims them**. Reclaimed space is reused, never returned, so a table's
 *   disk size is the HIGH-WATER MARK of that footprint ([PgTable.diskBytes]). That is the mechanism that filled the
 *   real project on 2026-09-14: a multi-MB row rewritten on every edit.
 * - **Egress** — every response body, and every Realtime message delivered.
 * - **Realtime** — every `postgres_changes` event delivered to each subscribed device (with the OLD row too where
 *   the table is `replica identity full`), every broadcast delivered to each peer, the largest single message, and
 *   the peak number of connected devices.
 * - **Edge Function invocations**.
 *
 * Rows are sized as their JSON text plus a tuple header, never compressed: every estimate errs toward the quota.
 */
class FakeSupabase(
    private val clock: () -> Long,
    val cronLogRetentionMillis: Long? = null,
    /**
     * `trim_claude_log_entries` (migration 20261019000000): what an account keeps of its Claude Code logs, in
     * `size_bytes`; null where the migrations hold no trim, and the table then grows with every log read.
     */
    val claudeLogKeptBytes: Long? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    // ----- the storage model -------------------------------------------------------------------------------------

    /**
     * One Postgres table. [key] names the primary-key columns; [realtime] puts it in the `supabase_realtime`
     * publication; [replicaIdentityFull] makes every UPDATE/DELETE event carry the old row.
     */
    inner class PgTable(val name: String, val key: List<String>, val realtime: Boolean = false, val replicaIdentityFull: Boolean = false) {
        val rows = LinkedHashMap<String, JsonObject>()
        var liveBytes = 0L
            private set
        private var deadBytes = 0L
        private var deadTuples = 0L
        private var lastVacuumMillis = Long.MIN_VALUE / 2

        /** The high-water mark of live + not-yet-vacuumed dead bytes: what the table occupies on disk. */
        var diskBytes = 0L
            private set
        var writtenBytes = 0L
            private set
        var writes = 0L
            private set

        fun rowBytes(row: JsonObject): Long = row.toString().length + TUPLE_OVERHEAD_BYTES

        private fun keyOf(row: JsonObject): String = key.joinToString("|") { row[it]?.let(::scalar) ?: "" }

        fun upsert(row: JsonObject, userId: String?): JsonObject {
            val k = keyOf(row)
            val old = rows[k]
            val merged = stamped(if (old == null) row else keepEditedAt(old, JsonObject(old + row)))
            if (old != null) retire(old)
            rows[k] = merged
            liveBytes += rowBytes(merged)
            written(merged)
            changed(userId, old, merged)
            return merged
        }

        fun insert(row: JsonObject, userId: String?): Boolean {
            if (rows.containsKey(keyOf(row))) return false
            upsert(row, userId)
            return true
        }

        fun update(filter: (JsonObject) -> Boolean, patch: JsonObject, userId: String?): List<JsonObject> =
            rows.entries.filter { filter(it.value) }.map { (k, old) ->
                retire(old)
                val merged = stamped(JsonObject(old + patch))
                rows[k] = merged
                liveBytes += rowBytes(merged)
                written(merged)
                changed(userId, old, merged)
                merged
            }

        fun delete(filter: (JsonObject) -> Boolean, userId: String?): Int {
            val hits = rows.entries.filter { filter(it.value) }.map { it.key }
            for (k in hits) {
                val old = rows.remove(k)!!
                retire(old)
                writes++
                changed(userId, old, null)
            }
            return hits.size
        }

        /** `keep_entity_edited_at` (migration 20261204000000): a write that does not know the edit's date keeps the row's. */
        private fun keepEditedAt(old: JsonObject, row: JsonObject): JsonObject {
            if (name != "scheduler_entity") return row
            val had = old["edited_at"]?.takeIf { it !is kotlinx.serialization.json.JsonNull } ?: return row
            return if (row["edited_at"] == null || row["edited_at"] is kotlinx.serialization.json.JsonNull) JsonObject(row + ("edited_at" to had)) else row
        }

        /** `bump_scheduler_revision`: every write of a revisioned row takes the next value of the sequence. */
        private fun stamped(row: JsonObject): JsonObject =
            if (name in REVISIONED_TABLES) JsonObject(row + ("revision" to JsonPrimitive(++revisionSeq))) else row

        private fun retire(old: JsonObject) {
            liveBytes -= rowBytes(old)
            deadBytes += rowBytes(old)
            deadTuples++
            track()
        }

        private fun written(row: JsonObject) {
            writes++
            writtenBytes += rowBytes(row)
            track()
        }

        private fun track() {
            diskBytes = maxOf(diskBytes, liveBytes + deadBytes)
            // Autovacuum: the launcher looks at most once per naptime, and a table qualifies once its dead tuples
            // pass `50 + 0.2 × live tuples`. What it reclaims is reused by later writes, never given back.
            val now = clock()
            if (now - lastVacuumMillis >= AUTOVACUUM_NAPTIME_MILLIS && deadTuples > 50 + 0.2 * rows.size) {
                deadBytes = 0
                deadTuples = 0
                lastVacuumMillis = now
            }
        }

        private fun changed(userId: String?, old: JsonObject?, new: JsonObject?) {
            if (!realtime || userId == null) return
            val body = buildJsonObject {
                put("table", name)
                put("type", if (old == null) "INSERT" else if (new == null) "DELETE" else "UPDATE")
                if (new != null) put("record", new)
                if (old != null && replicaIdentityFull) put("old_record", old)
            }.toString()
            deliverRealtime(userId, name, body)
        }
    }

    private var revisionSeq = 0L
    private val tables = LinkedHashMap<String, PgTable>()

    private fun table(name: String, key: List<String>, realtime: Boolean = false, replicaIdentityFull: Boolean = false): PgTable =
        tables.getOrPut(name) { PgTable(name, key, realtime, replicaIdentityFull) }

    fun tables(): Collection<PgTable> = tables.values

    fun table(name: String): PgTable = tables.getValue(name)

    init {
        // The production schema (supabase/migrations): primary keys, and what is in the Realtime publication.
        table("scheduler_snapshot", listOf("user_id"))
        table("scheduler_entity", listOf("user_id", "kind", "entity_id"))
        table("history_unit", listOf("user_id", "device_id", "category", "device_seq"))
        table("claude_log_entry", listOf("user_id", "entry_id"))
        table("scheduler_head", listOf("user_id"), realtime = true)
        table("account_logout", listOf("user_id"))
        table("account_last_phone", listOf("user_id"))
        table("device_push_token", listOf("user_id", "device_id"))
        table("account_state", listOf("user_id"))
        table("break_config", listOf("user_id", "break_kind"))
        table("device_active_session", listOf("user_id", "device_id", "start_ms"))
        table("device_heartbeat", listOf("user_id", "device_id"))
        table("data_payload_sent", listOf("user_id"))
        table("device_break", listOf("user_id"))
        table("screen_break_rule", listOf("user_id", "break_kind", "start_ms"))
        table("device_away", listOf("user_id", "device_id"))
        // Migration 20261121000000: the account's content key, wrapped (E2ee).
        table("account_key", listOf("user_id"))
        // pg_cron logs every run of every job here; `pause-cue-setup.sql` purges it ([cronLogRetentionMillis]).
        table("cron.job_run_details", listOf("runid"))
    }

    // ----- the meters ---------------------------------------------------------------------------------------------

    var egressBytes = 0L
        private set
    var requests = 0L
        private set
    var edgeInvocations = 0L
        private set
    var realtimeMessages = 0L
        private set
    var largestRealtimeMessageBytes = 0L
        private set
    var largestRequestBodyBytes = 0L
        private set

    /** Per table or channel, how many Realtime messages were delivered — to say WHICH stream costs. */
    val realtimeByStream = LinkedHashMap<String, Long>()

    /** Per `METHOD path`, response bytes — to say WHICH call costs. */
    val egressByCall = LinkedHashMap<String, Long>()

    /**
     * When it answers true for a call (`METHOD path`), that call is applied and then its connection drops: the client
     * gets an exception instead of the answer — the lost acknowledgement.
     */
    var dropAnswer: (String) -> Boolean = { false }

    /** Per `METHOD path`, how many requests. */
    val requestsByCall = LinkedHashMap<String, Long>()

    private var cronRuns = 0L
    private var lastCronMillis: Long? = null

    /** pg_cron's `pause-cue-tick` runs once a minute whatever the clients do; its log row is the server's own growth. */
    /**
     * `forget_old_history` (migrations 20261103010000, 20261104000000), as the daily job runs it: when the live rows of the
     * three row tables reach 90 % of [limitBytes], the oldest HISTORY rows of `scheduler_entity` (a task no cell holds and
     * its sub-tree, a block ended before [untilMillis]) are deleted, oldest first, with no tombstone, down to 70 %; each account that lost rows gets ONE row of
     * kind `forgotten` in their place. The 30 days untouched are the caller's [untilMillis] here: the fake keeps no
     * update time. Returns how many rows were forgotten.
     */
    /**
     * Migration 20261121000000's `entity_meta()`: what the server can read of an entity row — the structure the device
     * wrote beside the ciphertext, or the JSON payload of a row from before encryption, or nothing.
     */
    fun structureOf(row: JsonObject): String =
        (row["meta"] as? JsonObject)?.toString()
            ?: row["payload"]?.let(::scalar)?.takeIf { !org.example.project.scheduler.sync.E2ee.isEncrypted(it) }
            ?: "{}"

    fun forgetOldHistory(limitBytes: Long, untilMillis: Long): Int {
        val entity = table("scheduler_entity")
        val used = listOf("scheduler_entity", "history_unit", "claude_log_entry").sumOf { tables[it]?.liveBytes ?: 0L }
        if (used < limitBytes * 9 / 10) return 0
        var toFree = used - limitBytes * 7 / 10
        // The same predicate the migration spells in SQL (20261104000000: the tree's part walked to a fixed point), per
        // account: a task no cell holds and its sub-tree, a block ended before the cut.
        val marker = org.example.project.scheduler.sync.ForgottenRows.Marker(untilMillis = untilMillis)
        val live = entity.rows.values.filter { it["deleted"]?.let(::scalar) != "true" && it["payload"]?.let(::scalar) != null }
        val historyRows =
            live.groupBy { it["user_id"]?.let(::scalar) }.flatMap { (_, rows) ->
                val byKey = rows.associateBy { org.example.project.scheduler.sync.EntityRows.Key(it["kind"]?.let(::scalar).orEmpty(), it["entity_id"]?.let(::scalar).orEmpty()) }
                // Migration 20261121000000's entity_meta(): the structure the device wrote beside the ciphertext, or the
                // JSON payload of a row from before encryption.
                org.example.project.scheduler.sync.ForgottenRows.coveredKeys(byKey.mapValues { (_, row) -> structureOf(row) }, marker)
                    .map(byKey::getValue)
            }
        val chosen = historyRows.sortedBy { it["revision"]?.let(::scalar)?.toLongOrNull() ?: 0L }
            .takeWhile { row -> (toFree > 0).also { toFree -= entity.rowBytes(row) } }
        val keys = chosen.map { Triple(it["user_id"]?.let(::scalar), it["kind"]?.let(::scalar), it["entity_id"]?.let(::scalar)) }.toSet()
        entity.delete({ Triple(it["user_id"]?.let(::scalar), it["kind"]?.let(::scalar), it["entity_id"]?.let(::scalar)) in keys }, null)
        for ((user, rows) in chosen.groupBy { it["user_id"]?.let(::scalar) }) {
            val old = entity.rows.values.firstOrNull {
                it["user_id"]?.let(::scalar) == user && it["kind"]?.let(::scalar) == "forgotten"
            }?.get("payload")?.let(::scalar)?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            val before = { field: String -> (old?.get(field) as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L }
            entity.upsert(
                buildJsonObject {
                    put("user_id", user)
                    put("kind", "forgotten")
                    put("entity_id", "history")
                    put("payload", "{\"untilMillis\":$untilMillis,\"rows\":${before("rows") + rows.size},\"bytes\":${before("bytes") + rows.sumOf(entity::rowBytes)}}")
                    put("deleted", false)
                    put("device_id", "server")
                },
                user,
            )
        }
        return chosen.size
    }

    fun runCronUntil(nowMillis: Long) {
        var last = lastCronMillis ?: nowMillis
        val log = table("cron.job_run_details")
        while (nowMillis - last >= 60_000L) {
            last += 60_000L
            cronRuns++
            log.insert(
                buildJsonObject {
                    put("runid", cronRuns)
                    put("jobid", 1)
                    put("job_pid", 12345)
                    put("database", "postgres")
                    put("username", "postgres")
                    put("command", "select public.tick_pause_cues()")
                    put("status", "succeeded")
                    put("return_message", "1 row")
                    put("start_time", "2026-09-17 00:00:00.000000+00")
                    put("end_time", "2026-09-17 00:00:00.004000+00")
                    put("end_ms", last)
                },
                null,
            )
            cronLogRetentionMillis?.let { keep ->
                log.delete({ (it["end_ms"]?.let(::scalar)?.toLongOrNull() ?: 0L) < last - keep }, null)
            }
        }
        lastCronMillis = last
    }

    // ----- Realtime ---------------------------------------------------------------------------------------------

    private class Subscriber(val deviceId: String, val userId: String, val table: String, val onChange: (String) -> Unit)

    private class Peer(val deviceId: String, val userId: String, val onMessage: (String) -> Unit)

    private val subscribers = ArrayList<Subscriber>()
    private val peers = ArrayList<Peer>()
    private val connectedDevices = HashSet<String>()
    var peakConnections = 0
        private set

    fun subscribePostgresChanges(deviceId: String, userId: String, table: String, onChange: (String) -> Unit) {
        subscribers.removeAll { it.deviceId == deviceId && it.table == table }
        subscribers += Subscriber(deviceId, userId, table, onChange)
        connect(deviceId)
    }

    fun joinBroadcast(deviceId: String, userId: String, onMessage: (String) -> Unit) {
        peers.removeAll { it.deviceId == deviceId }
        peers += Peer(deviceId, userId, onMessage)
        connect(deviceId)
    }

    private fun connect(deviceId: String) {
        connectedDevices += deviceId
        peakConnections = maxOf(peakConnections, connectedDevices.size)
    }

    fun broadcast(fromDevice: String, userId: String, text: String) {
        for (p in peers.toList()) {
            if (p.userId != userId || p.deviceId == fromDevice) continue
            countRealtime("broadcast:" + (Regex("\"type\":\"([a-z_]+)\"").find(text)?.groupValues?.get(1) ?: "?"), text.length.toLong())
            p.onMessage(text)
        }
    }

    private fun deliverRealtime(userId: String, table: String, body: String) {
        for (s in subscribers.toList()) {
            if (s.userId != userId || s.table != table) continue
            countRealtime("postgres_changes:$table", body.length.toLong())
            s.onChange(body)
        }
    }

    private fun countRealtime(stream: String, bytes: Long) {
        realtimeMessages++
        realtimeByStream[stream] = (realtimeByStream[stream] ?: 0L) + 1
        largestRealtimeMessageBytes = maxOf(largestRealtimeMessageBytes, bytes)
        egressBytes += bytes
    }

    // ----- HTTP -------------------------------------------------------------------------------------------------

    private var nextUser = 0
    private val userByEmail = HashMap<String, String>()

    /** GoTrue's passwords, per user: only checked when [checkPasswords] (the end-to-end encryption flows, `E2eeSyncTest`). */
    val passwords = HashMap<String, String>()
    var checkPasswords = false

    /** An account made before end-to-end encryption: its GoTrue password is the password itself. */
    fun registerLegacy(email: String, password: String): String =
        userByEmail.getOrPut(email) { "user-${nextUser++}" }.also { passwords[it] = password }
    private val userByToken = HashMap<String, String>()

    /** A token for [userId], as a device restored from its saved session already holds. */
    fun tokenFor(userId: String): String = "token-$userId".also { userByToken[it] = userId }

    /**
     * The engine one device's `HttpClient` runs on — on [dispatcher], the test's own, so a request is answered in
     * virtual time: on real IO threads a slow body lets the simulated clock run ahead of the traffic it drives.
     */
    fun engine(dispatcher: CoroutineDispatcher): MockEngine =
        MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler { request -> handle(request) }
            },
        )

    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData) =
        run {
            requests++
            val path = request.url.encodedPath
            val body =
                when (val content = request.body) {
                    is TextContent -> content.text
                    is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
                    else -> ""
                }
            largestRequestBodyBytes = maxOf(largestRequestBodyBytes, body.length.toLong())
            val (status, text) = route(request, path, body)
            val bytes = text.length + RESPONSE_OVERHEAD_BYTES
            egressBytes += bytes
            val call = "${request.method.value} ${path.substringAfter("/v1/")}"
            egressByCall[call] = (egressByCall[call] ?: 0L) + bytes
            requestsByCall[call] = (requestsByCall[call] ?: 0L) + 1
            if (dropAnswer(call)) throw java.io.IOException("connection reset")
            respond(text, status, headersOf("Content-Type", "application/json"))
        }

    private fun route(request: HttpRequestData, path: String, body: String): Pair<HttpStatusCode, String> {
        if (path.startsWith("/auth/v1")) return auth(request, path, body)
        // Granted to `anon` (migration 20261104010000): asked with the project's public key alone, before any account.
        if (path == "/rest/v1/rpc/server_version") return rpc("server_version", "", body)
        val user =
            request.headers["Authorization"]?.removePrefix("Bearer ")?.let(userByToken::get)
                ?: return HttpStatusCode.Unauthorized to """{"message":"JWT expired"}"""
        if (path.startsWith("/functions/v1/")) {
            edgeInvocations++
            return HttpStatusCode.OK to "{}"
        }
        val rest = path.removePrefix("/rest/v1/")
        if (rest.startsWith("rpc/")) return rpc(rest.removePrefix("rpc/"), user, body)
        val table = tables[rest] ?: return HttpStatusCode.NotFound to """{"message":"relation $rest does not exist"}"""
        // Postgres refuses a filter on a column the table does not have (42703): the `window` / `unit_window` slip that
        // re-sent the history every six seconds on 2026-11-22. A column is known once any row of the table holds it.
        val known = table.rows.values.flatMapTo(HashSet()) { it.keys }
        if (known.isNotEmpty()) {
            filterColumns(request).firstOrNull { it !in known }?.let { column ->
                return HttpStatusCode.BadRequest to """{"code":"42703","details":null,"hint":null,"message":"column $rest.$column does not exist"}"""
            }
        }
        val filter = filterOf(request, user)
        val prefer = request.headers["Prefer"].orEmpty()
        val result =
            when (request.method) {
                HttpMethod.Get -> {
                    var hits = table.rows.values.filter(filter)
                    request.url.parameters["order"]?.let { order ->
                        val column = order.substringBefore('.')
                        val byColumn = compareBy<JsonObject> { it[column]?.let(::scalar)?.toDoubleOrNull() ?: 0.0 }
                        hits = hits.sortedWith(if (order.endsWith(".desc")) byColumn.reversed() else byColumn)
                    }
                    request.url.parameters["limit"]?.toIntOrNull()?.let { hits = hits.take(it) }
                    HttpStatusCode.OK to JsonArray(hits.map { select(it, request) }).toString()
                }
                HttpMethod.Post -> {
                    // PostgREST refuses a batch whose objects do not all have the same keys (PGRST102): the bug that
                    // re-sent a whole account every three seconds on 2026-11-21.
                    val keySets = parseRows(body).map { it.keys }.toSet()
                    if (keySets.size > 1) {
                        return HttpStatusCode.BadRequest to """{"code":"PGRST102","details":null,"hint":null,"message":"All object keys must match"}"""
                    }
                    val incoming = parseRows(body).map { JsonObject(it + ("user_id" to JsonPrimitive(user))) }.map { generated(table, it) }
                    if (table.name == "scheduler_entity" && unseenRows(table, user, request)) {
                        refusedWrites++
                        return HttpStatusCode.Conflict to """{"code":"PT409","details":null,"hint":null,"message":"another device wrote rows this one has not read"}"""
                    }
                    if (prefer.contains("ignore-duplicates")) {
                        incoming.forEach { table.insert(it, user) }
                        HttpStatusCode.Created to ""
                    } else if (prefer.contains("merge-duplicates")) {
                        incoming.forEach { table.upsert(it, user) }
                        HttpStatusCode.Created to ""
                    } else if (incoming.all { table.insert(it, user) }) {
                        HttpStatusCode.Created to ""
                    } else {
                        HttpStatusCode.Conflict to """{"code":"23505"}"""
                    }
                }
                HttpMethod.Patch -> {
                    val patch = runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { JsonObject(emptyMap()) }
                    val updated = table.update(filter, patch, user)
                    HttpStatusCode.OK to if (prefer.contains("return=representation")) JsonArray(updated).toString() else ""
                }
                HttpMethod.Delete -> {
                    table.delete(filter, user)
                    HttpStatusCode.NoContent to ""
                }
                else -> HttpStatusCode.MethodNotAllowed to "{}"
            }
        if (request.method == HttpMethod.Post || request.method == HttpMethod.Patch) afterWrite(table, user)
        return result
    }

    /** False for a project that has not applied migration 20261224000000: it writes a device's rows over ones that device never read. */
    var refusesUnseenRows = true

    /** How many writes it refused so. */
    var refusedWrites = 0
        private set

    /** `take_write_turn` (migration 20261224000000): whether another device wrote a row after the last one the writer says it has read. */
    private fun unseenRows(table: PgTable, user: String, request: HttpRequestData): Boolean {
        val seen = request.headers["X-Seen-Revision"]?.toLongOrNull()?.takeIf { refusesUnseenRows } ?: return false
        val writer = request.headers["X-Device-Id"]
        return table.rows.values.any { scalarOf(it, "user_id") == user && scalarOf(it, "device_id") != writer && (scalarOf(it, "revision")?.toLongOrNull() ?: 0L) > seen }
    }

    /** A table's generated columns, as Postgres computes them on insert (migration 20261019000000's `size_bytes`). */
    private fun generated(table: PgTable, row: JsonObject): JsonObject {
        // Migration 20260709000000's touch_account_logout: the marker is stamped with the server's own clock.
        if (table.name == "account_logout") return JsonObject(row + ("logout_at" to JsonPrimitive(kotlin.time.Instant.fromEpochMilliseconds(clock()).toString())))
        if (table.name != "claude_log_entry") return row
        fun bytes(column: String) = row[column]?.let(::scalar)?.encodeToByteArray()?.size?.toLong() ?: 0L
        return JsonObject(row + ("size_bytes" to JsonPrimitive(bytes("body") + bytes("session_title") + bytes("project") + 300)))
    }

    /** The statement-level triggers of migrations 20260917000000 and 20261019000000. */
    private fun afterWrite(table: PgTable, user: String) {
        when (table.name) {
            "claude_log_entry" -> {
                val keep = claudeLogKeptBytes ?: return
                fun long(row: JsonObject, column: String) = scalarOf(row, column)?.toLongOrNull()
                var running = 0L
                val evicted =
                    table.rows.values.filter { scalarOf(it, "user_id") == user }
                        .sortedWith(
                            compareByDescending<JsonObject> { long(it, "time_millis") ?: Long.MIN_VALUE }
                                .thenByDescending { long(it, "ordinal") ?: 0L },
                        )
                        .filter { row -> running += long(row, "size_bytes") ?: 0L; running > keep }
                        .toHashSet()
                if (evicted.isNotEmpty()) table.delete({ it in evicted }, null)
            }
            "scheduler_entity" -> {
                val own = table.rows.values.filter { scalarOf(it, "user_id") == user }
                val newest = own.maxOfOrNull { scalarOf(it, "revision")?.toLongOrNull() ?: 0L } ?: return
                val head = table("scheduler_head")
                val current = head.rows.values.firstOrNull { scalarOf(it, "user_id") == user }
                if ((current?.let { scalarOf(it, "revision")?.toLongOrNull() } ?: -1L) >= newest) return
                val writer = own.first { (scalarOf(it, "revision")?.toLongOrNull() ?: 0L) == newest }
                head.upsert(
                    buildJsonObject {
                        put("user_id", user)
                        put("revision", newest)
                        put("device_id", scalarOf(writer, "device_id"))
                    },
                    user,
                )
            }
            "history_unit" -> {
                val byCategory = table.rows.values.filter { scalarOf(it, "user_id") == user }.groupBy { scalarOf(it, "category") }
                for ((_, units) in byCategory) {
                    if (units.size <= HISTORY_UNITS_KEPT) continue
                    val evicted =
                        units.sortedWith(
                            compareByDescending<JsonObject> { scalarOf(it, "time_millis")?.toLongOrNull() ?: 0L }
                                .thenByDescending { scalarOf(it, "chrono_id")?.toLongOrNull() ?: 0L },
                        ).drop(HISTORY_UNITS_KEPT).toHashSet()
                    table.delete({ it in evicted }, null)
                }
            }
        }
    }

    private fun auth(request: HttpRequestData, path: String, body: String): Pair<HttpStatusCode, String> {
        val args = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val email = args?.get("email")?.jsonPrimitive?.content
        val refresh = args?.get("refresh_token")?.jsonPrimitive?.content
        val bearer = request.headers["Authorization"]?.removePrefix("Bearer ")?.let(userByToken::get)
        val password = args?.get("password")?.jsonPrimitive?.content
        val user =
            when {
                refresh != null -> userByToken[refresh] ?: return HttpStatusCode.BadRequest to """{"error":"refresh token not found"}"""
                // PUT /auth/v1/user: the signed-in account's own credentials change (a guest claimed, a password moved).
                path.endsWith("/user") && bearer != null -> {
                    if (email != null) userByEmail[email] = bearer
                    if (password != null) passwords[bearer] = password
                    bearer
                }
                email != null && checkPasswords && request.url.parameters["grant_type"] == "password" -> {
                    val known = userByEmail[email]
                    if (known == null || passwords[known] != password) return HttpStatusCode.BadRequest to """{"error":"invalid_grant","error_description":"Invalid login credentials"}"""
                    known
                }
                email != null -> userByEmail.getOrPut(email) { "user-${nextUser++}" }.also { if (password != null && path.endsWith("/signup")) passwords[it] = password }
                else -> "user-${nextUser++}"
            }
        val token = tokenFor(user)
        return HttpStatusCode.OK to
            """{"access_token":"$token","token_type":"bearer","expires_in":3600,"refresh_token":"$token","user":{"id":"$user","email":"${email ?: ""}"},"id":"$user"}"""
    }

    /** The functions this project does not have (a migration not deployed): PostgREST answers them 404, PGRST202. */
    val undeployed: MutableSet<String> = HashSet()

    /**
     * The latest migration this project applied (`server_version`, migration 20261104010000): by default the newest of
     * `supabase/migrations`, as a project `deploy-supabase.bat` was run against.
     */
    var serverVersion: String = newestMigration()

    private fun newestMigration(): String {
        val root = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.firstOrNull { java.io.File(it, "supabase/migrations").isDirectory }
            ?: return ""
        return java.io.File(root, "supabase/migrations").listFiles().orEmpty().map { it.name.substringBefore('_') }.maxOrNull().orEmpty()
    }

    private fun rpc(name: String, user: String, body: String): Pair<HttpStatusCode, String> {
        if (name in undeployed) {
            return HttpStatusCode.NotFound to """{"code":"PGRST202","message":"Could not find the function public.$name without parameters in the schema cache"}"""
        }
        val args = runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { JsonObject(emptyMap()) }
        fun str(k: String) = args[k]?.let(::scalar)
        return when (name) {
            "server_version" -> HttpStatusCode.OK to "\"$serverVersion\""
            "publish_presence" -> {
                table("device_heartbeat").upsert(
                    buildJsonObject {
                        put("user_id", user)
                        put("device_id", str("p_device_id") ?: "?")
                        put("closed", str("p_closed"))
                        put("beat_at", "2026-09-17T00:00:00.000Z")
                    },
                    user,
                )
                table("data_payload_sent").upsert(
                    buildJsonObject {
                        put("user_id", user)
                        put("data_payload_sent", false)
                        put("updated_at", "2026-09-17T00:00:00.000Z")
                    },
                    user,
                )
                HttpStatusCode.OK to DeviceHeartbeatPublisher.DEFAULT_TICK_SECONDS.toString()
            }
            "publish_next_break" -> {
                table("device_break").upsert(JsonObject(args + ("user_id" to JsonPrimitive(user))), user)
                HttpStatusCode.OK to ""
            }
            "publish_break_rules" -> {
                val rules = table("screen_break_rule")
                rules.delete({ scalarOf(it, "user_id") == user }, user)
                (args["p_rules"] as? JsonArray).orEmpty().forEach { r ->
                    val o = r as? JsonObject ?: return@forEach
                    rules.upsert(
                        buildJsonObject {
                            put("user_id", user)
                            put("break_kind", o["k"]?.let(::scalar))
                            put("start_ms", o["s"]?.let(::scalar))
                            put("end_ms", o["e"]?.let(::scalar))
                        },
                        user,
                    )
                }
                HttpStatusCode.OK to ""
            }
            "sync_device_away" -> {
                if (args["p_away"] != null && args["p_away"] !is JsonNull) {
                    table("device_away").upsert(
                        buildJsonObject {
                            put("user_id", user)
                            put("device_id", str("p_device_id"))
                            put("away", str("p_away"))
                        },
                        user,
                    )
                }
                HttpStatusCode.OK to "false"
            }
            "away_spans" -> HttpStatusCode.OK to "[]"
            "pull_account" -> HttpStatusCode.OK to pullAccount(user, args).toString()
            // Migration 20261103000000: what the database holds, and the calling account's rows in its three row tables.
            "project_usage" -> {
                val account = listOf("scheduler_entity", "history_unit", "claude_log_entry").sumOf { name ->
                    tables[name]?.let { t -> t.rows.values.filter { it["user_id"]?.let(::scalar) == user }.sumOf(t::rowBytes) } ?: 0L
                }
                HttpStatusCode.OK to "{\"database_bytes\":${tables.values.sumOf { it.diskBytes }},\"account_bytes\":$account}"
            }
            else -> HttpStatusCode.OK to ""
        }
    }

    /** `pull_account` (migration 20261226000000), as it answers: every value of a row in an array, grouped under what the rows share. */
    private fun pullAccount(user: String, args: JsonObject): JsonObject {
        val me = scalarOf(args, "p_device_id")!!
        val limit = scalarOf(args, "p_limit")?.toInt() ?: 1000
        fun long(row: JsonObject, column: String) = scalarOf(row, column)?.toLong()
        fun rows(table: String) = table(table).rows.values.filter { scalarOf(it, "user_id") == user }
        fun after(table: String, since: Long) = rows(table).filter { long(it, "revision")!! > since }.sortedBy { long(it, "revision") }
        /** Its groups by [shared], each row's values by [values]; null where there is no row: the part is left out. */
        fun part(rows: List<JsonObject>, shared: List<String>, values: (JsonObject) -> List<JsonElement?>): JsonObject? {
            if (rows.isEmpty()) return null
            val groups =
                rows.groupBy { row -> shared.map { row.getValue(it) } }.map { (key, held) ->
                    JsonArray(key + listOf(JsonArray(held.map { row -> JsonArray(values(row).map { it ?: JsonNull }) })))
                }
            return JsonObject(mapOf("r" to JsonPrimitive(rows.maxOf { long(it, "revision")!! }), "n" to JsonPrimitive(rows.size), "g" to JsonArray(groups)))
        }
        val full = scalarOf(args, "p_full") == "true"
        val entities =
            after("scheduler_entity", long(args, "p_entity_since")!!)
                .filter { if (full) scalarOf(it, "deleted") != "true" else scalarOf(it, "device_id").let { device -> device != null && device != me } }
                .take(limit)
        val units =
            long(args, "p_history_since")?.let { since -> after("history_unit", since).filter { scalarOf(it, "device_id") != me }.take(limit) }.orEmpty()
        val since = long(args, "p_session_since")
        val from = long(args, "p_session_from")
        val sessions =
            rows("device_active_session").filter { row ->
                (if (since != null) long(row, "revision")!! > since else from != null && long(row, "end_ms")!! >= from) && !scalarOf(row, "device_id")!!.startsWith(me)
            }.sortedBy { long(it, "start_ms") }
        val parts = LinkedHashMap<String, JsonElement?>()
        parts["l"] =
            rows("account_logout").firstOrNull()?.let { scalarOf(it, "logout_at") }
                ?.let { JsonPrimitive(kotlin.time.Instant.parse(it).toEpochMilliseconds()) }
        parts["e"] =
            part(entities, listOf("kind")) { listOf(it["entity_id"], it["payload"].takeIf { _ -> scalarOf(it, "deleted") != "true" }, it["edited_at"]) }
        parts["h"] =
            part(units, listOf("device_id", "category")) { row ->
                val flags = listOf("tainted" to 1, "undone" to 2, "dropped" to 4).sumOf { (column, bit) -> if (scalarOf(row, column) == "true") bit else 0 }
                val dated = long(row, "device_seq") == long(row, "time_millis")!! * 1000 + (long(row, "chrono_id") ?: 0L)
                listOf(row["device_seq"], JsonPrimitive(flags), row["unit_window"], row["delta"]) + if (dated) emptyList() else listOf(row["time_millis"], row["chrono_id"])
            }
        parts["s"] = part(sessions, listOf("device_id")) { listOf(it["start_ms"], it["end_ms"], it["updated_at"], it["kind"]) }
        return JsonObject(parts.mapNotNull { (name, value) -> value?.let { name to it } }.toMap())
    }

    private fun parseRows(body: String): List<JsonObject> =
        when (val e = runCatching { json.parseToJsonElement(body) }.getOrNull()) {
            is JsonArray -> e.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(e)
            else -> emptyList()
        }

    private fun select(row: JsonObject, request: HttpRequestData): JsonObject {
        val cols = request.url.parameters["select"]?.split(",")?.map { it.trim() } ?: return row
        if ("*" in cols) return row
        return JsonObject(row.filterKeys { it in cols })
    }

    /**
     * The PostgREST filters the app uses (`eq`, `neq`, `gt`, `gte`, `lt`, `lte`, `in`, `is`), always scoped to the
     * caller's own rows (RLS).
     */
    /** The columns a request filters on, `or=(a.eq.x,b.is.null)` terms included. */
    private fun filterColumns(request: HttpRequestData): List<String> =
        request.url.parameters.entries()
            .filter { (k, _) -> k !in setOf("select", "order", "limit", "on_conflict", "columns") }
            .flatMap { (k, values) -> if (k == "or") values.flatMap { orTerms(it).map { t -> t.first } } else listOf(k) }

    /** `(a.eq.x,b.is.null)` → [(a, eq.x), (b, is.null)]. */
    private fun orTerms(expr: String): List<Pair<String, String>> =
        expr.removePrefix("(").removeSuffix(")").split(",").map { it.substringBefore('.') to it.substringAfter('.') }

    private fun filterOf(request: HttpRequestData, user: String): (JsonObject) -> Boolean {
        val all =
            request.url.parameters.entries()
                .filter { (k, _) -> k !in setOf("select", "order", "limit", "on_conflict", "columns") }
                .flatMap { (k, values) -> values.map { k to it } }
        val conditions = all.filter { it.first != "or" }
        val alternatives = all.filter { it.first == "or" }.map { orTerms(it.second) }
        return { row ->
            scalarOf(row, "user_id") == user &&
                alternatives.all { terms -> terms.any { (col, expr) -> matches(row, col, expr) } } &&
                conditions.all { (col, expr) -> matches(row, col, expr) }
        }
    }

    private fun matches(row: JsonObject, col: String, expr: String): Boolean =
        listOf(col to expr).all { (col, expr) ->
                    val v = scalarOf(row, col)
                    val op = expr.substringBefore('.')
                    val arg = expr.substringAfter('.')
                    fun num(x: String?) = x?.toDoubleOrNull() ?: Double.NaN
                    when (op) {
                        "eq" -> v == arg
                        "neq" -> v != null && v != arg
                        // PostgREST's `not.like.abc*`.
                        "not" -> v != null && !v.startsWith(arg.removePrefix("like.").removeSuffix("*"))
                        "gt" -> num(v) > num(arg)
                        "gte" -> num(v) >= num(arg)
                        "lt" -> num(v) < num(arg)
                        "lte" -> num(v) <= num(arg)
                        "in" -> v != null && v in arg.removePrefix("(").removeSuffix(")").split(",")
                        "is" ->
                            when (arg) {
                                "null" -> v == null
                                "true" -> v == "true"
                                "false" -> v == "false" || v == null // the boolean columns are `not null default false`
                                else -> true
                            }
                        else -> true
                    }
                }

    private fun scalarOf(row: JsonObject, column: String): String? = row[column]?.let(::scalar)

    private fun scalar(e: JsonElement): String? = (e as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

    companion object {
        /** A heap tuple's header and alignment, per row version. */
        const val TUPLE_OVERHEAD_BYTES = 40L

        /** Headers and framing of one HTTP response. */
        const val RESPONSE_OVERHEAD_BYTES = 300L

        /** `autovacuum_naptime`. */
        const val AUTOVACUUM_NAPTIME_MILLIS = 60_000L

        /** `trim_history_units`: the newest units kept per account and category. */
        const val HISTORY_UNITS_KEPT = 1000

        private val REVISIONED_TABLES = setOf("scheduler_entity", "history_unit", "claude_log_entry", "device_active_session")
    }
}
