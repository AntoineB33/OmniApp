package org.example.project.scheduler.sync

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.content.OutgoingContent
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlin.time.Instant
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionRecord

/** A signed-in Supabase session: the bearer token plus enough to refresh it and identify the user. */
@Serializable
data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
)

/**
 * The remote mirror of one user's [org.example.project.scheduler.persistence.PersistedSnapshot].
 *
 * [writerDeviceId] is the device that wrote this revision (migration `20260730000000`); `null` when the
 * revision was written by a client older than that migration. [SchedulerSyncEngine] uses it to tell a
 * genuine peer write from its OWN push whose acknowledgement was lost in transit.
 */
data class RemoteSnapshot(val payload: String, val revision: Long, val writerDeviceId: String? = null)

/** Raised where the server refuses a device's rows because another one wrote some it has not read ([RemoteSnapshotClient.upsertEntities]). */
class UnseenRowsException : Exception("another device wrote rows this one has not read")

/** Raised when Supabase returns a non-success response we did not specifically handle. */
class SupabaseException(val status: Int, message: String) : Exception("Supabase $status: $message")

/**
 * Raised instead of sending a request while the device works offline ([RemoteSnapshotClient.offline]): nothing left
 * the device. `docs/invariants/sync-and-accounts.md` § *Working offline*.
 */
class WorkingOfflineException : IllegalStateException("working offline: the request was not sent")

/**
 * User rule 2026-11-04: *"The refresh button should work even if the app is set offline."* The ONE way past
 * [RemoteSnapshotClient.offline]: a request made inside `withContext(AskedByUser)` is sent while the device works
 * offline, and so is the token refresh it may need. Only a press of the user's that asks the server a question wraps a
 * call in it (the Settings page's Refresh, [SchedulerSyncEngine.fetchProjectUsage]); sync never does.
 */
object AskedByUser : kotlin.coroutines.AbstractCoroutineContextElement(AskedByUserKey)

/** The key [AskedByUser] is found under in a coroutine's context. */
object AskedByUserKey : kotlin.coroutines.CoroutineContext.Key<AskedByUser>

/**
 * One completed Supabase HTTP call — the raw material for the History window's **Supabase usage** column, a
 * per-device diagnostic of the account's draw-down on the Supabase **free-plan** limits. Every call this
 * client makes consumes egress **bandwidth** (request + response bytes); auth calls also count toward Monthly
 * Active Users, and the sheer request count matters too. [RemoteSnapshotClient] emits one of these for every
 * request via [RemoteSnapshotClient.usageEvents]; the ViewModel turns each into a local-only log entry. Byte
 * counts are best-effort (from `Content-Length`; a chunked/absent length reads 0) — indicative, not billing-exact.
 *
 * The Edge Function invocations (`pause-cue`) are triggered server-side by pg_cron / DB triggers, not by this
 * client, so they are not visible here — only the client's own HTTP traffic is.
 */
data class SupabaseUsageEvent(
    val method: String,
    /** The URL path of the call, e.g. `/rest/v1/scheduler_snapshot`, `/auth/v1/token`, `/rest/v1/rpc/derive_pauses`. */
    val path: String,
    val status: Int,
    val requestBytes: Long,
    val responseBytes: Long,
) {
    /** The free-plan resource bucket this call draws down (every REST/RPC call also spends egress bandwidth). */
    val resource: String
        get() = when {
            path.startsWith("/auth/") -> "Auth"
            "/rpc/" in path -> "Database RPC"
            path.startsWith("/rest/") -> "Database"
            else -> "REST"
        }

    /** A compact `METHOD table` label for the row, e.g. `POST scheduler_snapshot`, `POST rpc/derive_pauses`. */
    val operation: String
        get() {
            val tail = path.substringAfter("/v1/", missingDelimiterValue = path.substringAfterLast('/'))
            return "$method ${tail.ifBlank { path }}"
        }
}

/**
 * Thin Ktor client over Supabase's GoTrue (`/auth/v1`) and PostgREST (`/rest/v1`) HTTP APIs — the
 * transport half of cross-device sync. It is intentionally stateless about *which* snapshot is current:
 * it exposes auth + four data primitives ([fetch], [insert], [update]) and lets
 * [SchedulerSyncEngine] own the conflict/merge policy.
 *
 * The whole [org.example.project.scheduler.persistence.PersistedSnapshot] is stored as one JSON string in
 * the `payload` column of the `scheduler_snapshot` table, versioned by a monotonically increasing
 * [RemoteSnapshot.revision] that backs optimistic-concurrency on [update].
 */
class RemoteSnapshotClient(
    val config: SupabaseConfig = SupabaseConfig.DEFAULT,
    // Injectable so tests can supply a MockEngine; defaults to the platform engine on the classpath.
    private val http: HttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * While true, EVERY request is refused before it leaves the device ([WorkingOfflineException]), but one the user
     * asked for by a press ([AskedByUser]). This is the hard guarantee of working offline: the sync engine also stops
     * asking, but no other caller can get past this one.
     */
    @kotlin.concurrent.Volatile
    var offline: Boolean = false

    /**
     * The active account's end-to-end encryption key ([E2ee]), set by [SchedulerSyncEngine]. Every content value this
     * client writes is sealed with it and every one it reads is opened with it, HERE, so no caller can send a task, a
     * history unit or a log in clear: with no key, such a write throws [E2eeException] before any request is made.
     */
    @kotlin.concurrent.Volatile
    var contentKey: E2ee.ContentKey? = null

    private fun requireKey(): E2ee.ContentKey =
        contentKey ?: throw E2eeException("no end-to-end encryption key for this account: nothing is sent")

    /** A value read back: opened when it was sealed; a row from before encryption (or the server's own) as it is. */
    private suspend fun opened(text: String?, where: String): String? {
        if (text == null || !E2ee.isEncrypted(text)) return text
        return E2ee.decrypt(requireKey(), text, where)
    }

    // Every Supabase HTTP call this client makes (the only calls the app makes) is surfaced here so the History
    // window's local-only "Supabase usage" column can show the account's draw-down on the free-plan limits.
    // replay so the collector, wired slightly after construction by the ViewModel, still catches the launch's
    // login/reconcile traffic; DROP_OLDEST so a stalled collector can never block a request (emits are tryEmit).
    private val _usageEvents =
        MutableSharedFlow<SupabaseUsageEvent>(
            replay = 64,
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** Every completed Supabase HTTP call (see [SupabaseUsageEvent]); collected by the ViewModel into the usage log. */
    val usageEvents: SharedFlow<SupabaseUsageEvent> = _usageEvents.asSharedFlow()

    init {
        // One interception point over the whole client covers every endpoint below (auth + PostgREST), so the
        // usage log stays complete even as new calls are added. Reading Content-Length does not consume the body.
        http.plugin(HttpSend).intercept { request ->
            if (offline && kotlin.coroutines.coroutineContext[AskedByUserKey] == null) throw WorkingOfflineException()
            val requestBytes = (request.body as? OutgoingContent)?.contentLength ?: 0L
            val path = request.url.build().encodedPath
            val call = execute(request)
            _usageEvents.tryEmit(
                SupabaseUsageEvent(
                    method = request.method.value,
                    path = path,
                    status = call.response.status.value,
                    requestBytes = requestBytes,
                    responseBytes = call.response.contentLength() ?: 0L,
                ),
            )
            call
        }
    }

    // ---- Auth (GoTrue) ----

    /** Registers a new account. Throws [SupabaseException] on failure (e.g. the email already exists). */
    suspend fun signUp(email: String, password: String): SupabaseSession =
        token("${config.authUrl}/signup", json.encodeToString(EmailPasswordBody(email, password)))

    /**
     * Creates a **guest account** (PRD §5): a real Supabase account with no email and no password — GoTrue's
     * anonymous sign-in, `POST /auth/v1/signup` with an empty body. It behaves exactly like any other account
     * (own `scheduler_snapshot` row, own device/presence rows, own RLS-scoped data); it simply has no
     * credentials, so no other device can ever sign in to it — the guest belongs to the device that created
     * it. [updateCredentials] later turns the very same account into a normal one, keeping all its data.
     *
     * Requires **anonymous sign-ins to be enabled** on the Supabase project (Dashboard → Authentication →
     * Sign In / Providers, or `enable_anonymous_sign_ins` in `supabase/config.toml`); it throws
     * [SupabaseException] (422) when they are not.
     */
    suspend fun signUpGuest(): SupabaseSession = token("${config.authUrl}/signup", "{}")

    /**
     * Sets the signed-in account's email + password — the "create an account" action on a guest account
     * (PRD §5): the guest account **becomes** that account (same user id, same data, same devices), rather
     * than a second account being created and the data copied. `PUT /auth/v1/user`, the same call Supabase's
     * own clients use to convert an anonymous user to a permanent one. Requires the project's email
     * confirmation to be disabled (as the account scripts already do), otherwise GoTrue parks the address as
     * a pending change instead of applying it. Throws [SupabaseException] if the email is already taken.
     */
    suspend fun updateCredentials(session: SupabaseSession, email: String, password: String) {
        val response =
            http.put("${config.authUrl}/user") {
                authHeaders(session)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(EmailPasswordBody(email, password)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /** Signs in with email + password. Throws [SupabaseException] on bad credentials. */
    suspend fun signIn(email: String, password: String): SupabaseSession =
        token(
            "${config.authUrl}/token?grant_type=password",
            json.encodeToString(EmailPasswordBody(email, password)),
        )

    /** Exchanges a refresh token for a fresh session. Throws [SupabaseException] if the token is stale. */
    suspend fun refresh(refreshToken: String): SupabaseSession =
        token(
            "${config.authUrl}/token?grant_type=refresh_token",
            json.encodeToString(RefreshBody(refreshToken)),
        )

    private suspend fun token(url: String, body: String): SupabaseSession {
        val response =
            http.post(url) {
                header("apikey", config.anonKey)
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        if (!response.status.isSuccess()) throw response.toException()
        val token = json.decodeFromString<TokenResponse>(response.bodyAsText())
        return SupabaseSession(token.accessToken, token.refreshToken, token.user.id)
    }

    /** Sets the signed-in account's password alone (`PUT /auth/v1/user`): the move to a derived login secret ([E2ee]). */
    suspend fun updatePassword(session: SupabaseSession, password: String) {
        val response =
            http.put("${config.authUrl}/user") {
                authHeaders(session)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PasswordBody(password)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    // ---- The account's wrapped content key (migration 20261121000000, [E2ee]) ----

    /** The account's content key as the server holds it, wrapped; null when no device has made one yet. */
    suspend fun fetchAccountKey(session: SupabaseSession): String? {
        val response =
            http.get("${config.restUrl}/account_key") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("select", "wrapped")
            }
        if (!response.status.isSuccess()) throw response.toException()
        return json.decodeFromString<List<AccountKeyRow>>(response.bodyAsText()).firstOrNull()?.wrapped
    }

    /** Stores (or replaces) the account's wrapped content key. */
    suspend fun putAccountKey(session: SupabaseSession, wrapped: String) {
        val response =
            http.post("${config.restUrl}/account_key") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(listOf(AccountKeyRow(session.userId, wrapped))))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    // ---- Data (PostgREST) ----

    /** Returns this user's remote snapshot, or `null` if the row does not exist yet (first device). */
    suspend fun fetch(session: SupabaseSession): RemoteSnapshot? {
        val response =
            http.get("${config.restUrl}/scheduler_snapshot") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("select", "payload,revision,writer_device_id")
            }
        if (!response.status.isSuccess()) throw response.toException()
        val rows = json.decodeFromString<List<SnapshotRow>>(response.bodyAsText())
        return rows.firstOrNull()?.let { RemoteSnapshot(it.payload, it.revision, it.writerDeviceId) }
    }

    /**
     * Inserts the first revision for this user. Returns `false` if a row already exists (another device
     * created it first) — the caller should [fetch] and reconcile instead. Throws on other errors.
     */
    suspend fun insert(session: SupabaseSession, payload: String, deviceId: String): Boolean {
        val response =
            http.post("${config.restUrl}/scheduler_snapshot") {
                authHeaders(session)
                header("Prefer", "return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(SnapshotInsert(session.userId, payload, 1, deviceId)))
            }
        if (response.status == HttpStatusCode.Conflict) return false
        if (!response.status.isSuccess()) throw response.toException()
        return true
    }

    /**
     * Optimistic-concurrency update: writes [payload] at `revision = expectedRevision + 1` only if the
     * remote row still sits at [expectedRevision]. Returns `false` if the guard matched no row (the remote
     * moved underneath us — the caller must pull and reconcile), `true` on success.
     *
     * [deviceId] is stamped into `writer_device_id` so the caller can later recognise this very revision as
     * its own if the response below never comes back (see [RemoteSnapshot.writerDeviceId]). It must be
     * written in the SAME statement as the payload: a separate write would leave a window where the row is
     * advanced but unattributed, which is exactly the state the repair keys on.
     */
    suspend fun update(
        session: SupabaseSession,
        payload: String,
        expectedRevision: Long,
        deviceId: String,
    ): Boolean {
        val response =
            http.patch("${config.restUrl}/scheduler_snapshot") {
                authHeaders(session)
                header("Prefer", "return=representation")
                contentType(ContentType.Application.Json)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("revision", "eq.$expectedRevision")
                setBody(json.encodeToString(SnapshotUpdate(payload, expectedRevision + 1, deviceId)))
            }
        if (!response.status.isSuccess()) throw response.toException()
        val updated = json.decodeFromString<List<SnapshotRow>>(response.bodyAsText())
        return updated.isNotEmpty()
    }

    // ---- Rows (migration 20260917000000, docs/invariants/sync-and-accounts.md § Sync by rows) ----

    // Whether this server answered that it has no `pull_account`: it is read table by table until the next start.
    @kotlin.concurrent.Volatile
    private var readsByTable = false

    /**
     * Everything a reconcile reads, in one call (migration 20261226000000, `docs/invariants/server-quota.md`): what the
     * account holds that this device has not read, at most [PAGE] entity rows and [PAGE] units — call again from its
     * revisions while there is [AccountPull.more]. [historySince] null: no units; both [sessionsSince] (a revision) and
     * [sessionsFrom] (an instant) null: no sessions. [full]: every device's live rows, no tombstones, for a device that no
     * longer trusts its cursor.
     *
     * The values come back SEALED ([openEntities], [openHistoryUnit], [openSessions]): the logout marker is to be read before
     * a row this device's key may no longer open. A server without the function is read table by table, and nothing after the
     * marker where [loggedOut] says so of it.
     */
    suspend fun pullAccount(
        session: SupabaseSession,
        deviceId: String,
        entitiesSince: Long,
        full: Boolean = false,
        historySince: Long? = null,
        sessionsSince: Long? = null,
        sessionsFrom: Long? = null,
        loggedOut: (Long?) -> Boolean = { false },
    ): AccountPull {
        val asked = PullAccountArgs(deviceId, entitiesSince, historySince, full, sessionsSince, sessionsFrom)
        if (!readsByTable) {
            val sentAt = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val response =
                http.post("${config.restUrl}/rpc/pull_account") {
                    authHeaders(session)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(asked))
                }
            val text = response.bodyAsText()
            if (response.status.isSuccess() && text.isNotBlank()) {
                noteServerClock(response.headers[io.ktor.http.HttpHeaders.Date], sentAt)
                return AccountPull.of(json.parseToJsonElement(text).jsonObject, asked)
            }
            // 404: a project that has not applied the migration.
            if (!response.status.isSuccess() && response.status != HttpStatusCode.NotFound) throw SupabaseException(response.status.value, text)
            readsByTable = true
        }
        // The marker fails open: a table missing, or an error, is "not signed out"; a later reconcile says otherwise.
        val logoutAt =
            try {
                fetchLogoutAt(session)
            } catch (e: SupabaseException) {
                if (e.status == HttpStatusCode.Unauthorized.value) throw e else null
            }
        if (loggedOut(logoutAt)) return AccountPull(logoutAt, entityRevision = entitiesSince, unitRevision = historySince, sessionRevision = 0L)
        val entities = fetchEntities(session, if (full) null else deviceId, entitiesSince, liveOnly = full)
        val units = if (historySince == null) emptyList() else fetchHistoryUnits(session, deviceId, historySince)
        val sessions =
            if (!asked.sessions) null
            else
                try {
                    fetchActiveSessionRows(session, sessionsFrom ?: 0L, sessionsSince, excludeDeviceId = deviceId)
                } catch (e: SupabaseException) {
                    // They ride the next sync; the rows do not wait for them.
                    if (e.status == HttpStatusCode.Unauthorized.value) throw e else null
                }
        return AccountPull(
            logoutAt = logoutAt,
            entities = entities,
            entityRevision = entities.maxOfOrNull { it.revision } ?: entitiesSince,
            units = units,
            unitRevision = units.maxOfOrNull { it.revision } ?: historySince,
            sessions = sessions?.first,
            sessionRevision = sessions?.second ?: sessionsSince ?: 0L,
            more = entities.size >= PAGE || units.size >= PAGE,
        )
    }

    /** [rows] of an [AccountPull], opened with the account's key. */
    suspend fun openEntities(rows: List<EntityRow>): List<EntityRow> =
        rows.map { it.copy(payload = opened(it.payload, E2ee.entityPlace(it.kind, it.entityId)), sealed = E2ee.isEncrypted(it.payload)) }

    /** A unit of an [AccountPull], opened with the account's key. */
    suspend fun openHistoryUnit(row: HistoryUnitRow): HistoryUnitRow =
        row.copy(delta = opened(row.delta, E2ee.historyPlace(row.deviceId, row.category, row.deviceSeq)).orEmpty())

    /** The sessions of an [AccountPull], opened: a row that does not open is a row of nothing, never a pull that fails. */
    suspend fun openSessions(records: List<ActiveSessionRecord>): List<ActiveSessionRecord> =
        records.map { it.copy(kind = runCatching { opened(it.kind, E2ee.userActionsPlace(it.deviceId, it.startMillis)) }.getOrNull().orEmpty()) }

    /**
     * The account's entity rows written after [sinceRevision] (by another device, unless [excludeDeviceId] is null), oldest first, at most [limit] of
     * them, still sealed.
     */
    private suspend fun fetchEntities(
        session: SupabaseSession,
        /** Leave out the rows this device wrote; null reads every device's rows. */
        excludeDeviceId: String?,
        sinceRevision: Long,
        /** Only the live rows, no tombstones: the full read of a device that no longer trusts its cursor. */
        liveOnly: Boolean = false,
        limit: Int = PAGE,
    ): List<EntityRow> {
        val sentAt = kotlin.time.Clock.System.now().toEpochMilliseconds()
        val response =
            http.get("${config.restUrl}/scheduler_entity") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("revision", "gt.$sinceRevision")
                if (excludeDeviceId != null) url.parameters.append("device_id", "neq.$excludeDeviceId")
                if (liveOnly) url.parameters.append("deleted", "is.false")
                url.parameters.append("select", "kind,entity_id,payload,deleted,revision,edited_at")
                url.parameters.append("order", "revision.asc")
                url.parameters.append("limit", limit.toString())
            }
        if (!response.status.isSuccess()) throw response.toException()
        noteServerClock(response.headers[io.ktor.http.HttpHeaders.Date], sentAt)
        return json.decodeFromString<List<EntityRow>>(response.bodyAsText())
    }

    /**
     * How far the server's clock is ahead of this device's (ms), from the `Date` header of the last entity pull — the
     * correction an edit's date takes before it is compared with another device's (the 2026-10-22 decision: edits
     * ordered by the date they were made, device clocks corrected by the server's). 0 until a pull answered with one.
     */
    @kotlin.concurrent.Volatile
    var serverClockOffsetMillis: Long = 0L
        private set

    private fun noteServerClock(date: String?, sentAt: Long) {
        val server =
            date?.let {
                runCatching {
                    kotlinx.datetime.format.DateTimeComponents.Formats.RFC_1123.parse(it).toInstantUsingOffset().toEpochMilliseconds()
                }.getOrNull()
            } ?: return
        // The header has whole seconds: its middle, against the middle of the request.
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        serverClockOffsetMillis = server + 500 - (sentAt + now) / 2
    }

    /**
     * Upserts entity rows (a deletion is a row with `deleted = true` and no payload); the answer is minimal. Each payload goes
     * sealed, with its bare structure beside it in clear ([E2ee.entityMeta]) for the server's own clean-up. [seenRevision] is
     * the last revision this device has read of the others' rows: nothing is written, and [UnseenRowsException] raised, where
     * another device wrote one after it (migration 20261224000000; a server without it writes them all the same).
     */
    suspend fun upsertEntities(session: SupabaseSession, deviceId: String, rows: List<EntityWrite>, seenRevision: Long) {
        if (rows.isEmpty()) return
        val sealed =
            rows.map {
                val payload = it.payload?.let { text -> E2ee.encrypt(requireKey(), text, E2ee.entityPlace(it.kind, it.entityId)) }
                EntityUpsert(session.userId, it.kind, it.entityId, payload, it.payload == null, deviceId, it.payload?.let { text -> E2ee.entityMeta(it.kind, it.entityId, text) }, it.editedAt)
            }
        val response =
            http.post("${config.restUrl}/scheduler_entity") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                header("X-Device-Id", deviceId)
                header("X-Seen-Revision", seenRevision.toString())
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(sealed))
            }
        if (response.status.value == 409) response.bodyAsText().let { throw if (UNSEEN_ROWS in it) UnseenRowsException() else SupabaseException(409, it) }
        if (!response.status.isSuccess()) throw response.toException()
    }

    // ---- The Claude Code logs the account keeps (migration 20261019000000, claudelogs/ClaudeLogArchive) ----

    /**
     * Inserts this device's log rows. A row the server already holds is left as it is (`ignore-duplicates`): a log entry
     * never changes, so a re-send after a lost answer writes nothing and leaves no dead version behind.
     */
    suspend fun insertClaudeLogs(session: SupabaseSession, deviceId: String, rows: List<ClaudeLogRow>) {
        if (rows.isEmpty()) return
        val key = requireKey()
        // Every column for every row ([ClaudeLogWrite]): a batch's objects must all have the same keys (PGRST102).
        val sealed =
            rows.map {
                val at = E2ee.claudeLogPlace(it.entryId)
                ClaudeLogWrite(
                    userId = session.userId, deviceId = deviceId, entryId = it.entryId, kind = it.kind, timeMillis = it.timeMillis,
                    session = it.session, sessionTitle = it.sessionTitle?.let { t -> E2ee.encrypt(key, t, "$at|title") },
                    project = E2ee.encrypt(key, it.project, "$at|project"), ordinal = it.ordinal,
                    body = E2ee.encrypt(key, it.body, "$at|body"),
                )
            }
        val response =
            http.post("${config.restUrl}/claude_log_entry") {
                authHeaders(session)
                header("Prefer", "resolution=ignore-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(sealed))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /** The account's log rows another device wrote after [sinceRevision], oldest first, at most [limit] of them. */
    suspend fun fetchClaudeLogs(session: SupabaseSession, deviceId: String, sinceRevision: Long, limit: Int = PAGE): List<ClaudeLogRow> {
        val response =
            http.get("${config.restUrl}/claude_log_entry") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("revision", "gt.$sinceRevision")
                url.parameters.append("device_id", "neq.$deviceId")
                url.parameters.append("select", "entry_id,kind,time_millis,session,session_title,project,ordinal,body,revision")
                url.parameters.append("order", "revision.asc")
                url.parameters.append("limit", limit.toString())
            }
        if (!response.status.isSuccess()) throw response.toException()
        return json.decodeFromString<List<ClaudeLogRow>>(response.bodyAsText()).map {
            val at = E2ee.claudeLogPlace(it.entryId)
            it.copy(
                sessionTitle = opened(it.sessionTitle, "$at|title"),
                project = opened(it.project, "$at|project")!!,
                body = opened(it.body, "$at|body")!!,
            )
        }
    }

    /** The account's History Unit rows another device wrote after [sinceRevision], oldest first, still sealed. */
    private suspend fun fetchHistoryUnits(session: SupabaseSession, deviceId: String, sinceRevision: Long, limit: Int = PAGE): List<HistoryUnitRow> {
        val response =
            http.get("${config.restUrl}/history_unit") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("revision", "gt.$sinceRevision")
                url.parameters.append("device_id", "neq.$deviceId")
                url.parameters.append("order", "revision.asc")
                url.parameters.append("limit", limit.toString())
            }
        if (!response.status.isSuccess()) throw response.toException()
        return json.decodeFromString<List<HistoryUnitRow>>(response.bodyAsText())
    }

    /**
     * Marks the units [deviceSeqs] of [category] — this device's — as dropped: a redo branch the local history dropped.
     * The delta is emptied; the other devices forget the unit on their next pull.
     */
    suspend fun dropHistoryUnits(session: SupabaseSession, deviceId: String, category: String, deviceSeqs: List<Long>) {
        for (batch in deviceSeqs.chunked(DROP_BATCH)) {
            val response =
                http.patch("${config.restUrl}/history_unit") {
                    authHeaders(session)
                    header("Prefer", "return=minimal")
                    contentType(ContentType.Application.Json)
                    url.parameters.append("user_id", "eq.${session.userId}")
                    url.parameters.append("device_id", "eq.$deviceId")
                    url.parameters.append("category", "eq.$category")
                    url.parameters.append("device_seq", batch.joinToString(",", "in.(", ")"))
                    setBody("""{"dropped":true,"delta":""}""")
                }
            if (!response.status.isSuccess()) throw response.toException()
        }
    }

    /** Upserts this device's History Unit rows (a new unit, or one whose undone flag moved). */
    suspend fun upsertHistoryUnits(session: SupabaseSession, rows: List<HistoryUnitRow>) {
        if (rows.isEmpty()) return
        val response =
            http.post("${config.restUrl}/history_unit") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                // Every column written for every row ([HistoryUnitWrite]): PostgREST refuses a batch whose objects do not
                // all have the same keys (PGRST102), and the default-valued fields a plain encode leaves out differ
                // from unit to unit — which only a batch of many units showed (2026-11-21, the first sealed re-push).
                setBody(json.encodeToString(rows.map { HistoryUnitWrite.of(it, session.userId, E2ee.encrypt(requireKey(), it.delta, E2ee.historyPlace(it.deviceId, it.category, it.deviceSeq))) }))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * Reads the account's server-side force-logout marker `account_logout.logout_at` (epoch millis), or null
     * if no row exists. Set by the account-empty script (scripts/account1-empty-and-open.bat) BEFORE it
     * clears the snapshot; [SchedulerSyncEngine] records it as a per-login baseline and signs the device out
     * when it advances, so a still-running app can't re-seed the snapshot the empty just deleted.
     */
    /**
     * Advances the account's force-logout marker (`account_logout`, its trigger stamps `now()`): every OTHER device signed
     * in to the account signs itself out at its next reconcile and pushes nothing. A device that reads the marker after
     * writing it keeps its session ([SchedulerSyncEngine] records it as its baseline).
     */
    suspend fun markLogout(session: SupabaseSession) {
        val response =
            http.post("${config.restUrl}/account_logout") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(listOf(LogoutMarkRow(session.userId))))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    suspend fun fetchLogoutAt(session: SupabaseSession): Long? {
        val response =
            http.get("${config.restUrl}/account_logout") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("select", "logout_at")
            }
        if (!response.status.isSuccess()) throw response.toException()
        val rows = json.decodeFromString<List<AccountLogoutRow>>(response.bodyAsText())
        return rows.firstOrNull()?.logoutAt?.let { Instant.parse(it).toEpochMilliseconds() }
    }

    // ---- Pause-end cue delivery: last-phone + push token (PostgREST, PRD §15) ----

    /**
     * Claims [deviceId] as the account's last-logged-in phone (the single device that voices the cue). The
     * `account_last_phone` UPDATE fires the DB trigger that pushes `cancel` to the *previous* phone, so only
     * one phone ever speaks. `merge-duplicates` overwrites the single per-user row.
     */
    suspend fun claimLastPhone(session: SupabaseSession, deviceId: String) {
        val response =
            http.post("${config.restUrl}/account_last_phone") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(LastPhoneUpsert(session.userId, deviceId)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * Registers this device's push token (keyed by `(user_id, device_id)`) so the `pause-cue` Edge Function can
     * reach it. [platform] is `"fcm"` on Android / `"apns"` on iOS. `merge-duplicates` refreshes the token on
     * rotation.
     */
    suspend fun upsertPushToken(session: SupabaseSession, deviceId: String, kind: String, platform: String, token: String) {
        val response =
            http.post("${config.restUrl}/device_push_token") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PushTokenUpsert(session.userId, deviceId, kind, platform, token)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * Upserts the account's Sleep/Work mode row (keyed by `user_id`) so the external Realtime listener can
     * suppress the pause-end cue while the user is deliberately away. `mode` is `"sleeping"`/`"working"`;
     * `wake_at` carries the scheduled wake instant (ISO-8601) while sleeping, null when working.
     * `merge-duplicates` overwrites the single per-user row.
     */
    suspend fun upsertAccountState(session: SupabaseSession, sleeping: Boolean, wakeAtMillis: Long?) {
        val wakeAtIso = wakeAtMillis?.let { Instant.fromEpochMilliseconds(it).toString() }
        val response =
            http.post("${config.restUrl}/account_state") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(AccountStateUpsert(session.userId, if (sleeping) "sleeping" else "working", wakeAtIso)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * The **`t_a` tick** (PRD §15, migrations 20260724000000 + 20260726000000): upserts this device's row in the
     * presence table (`device_heartbeat`) through the `publish_presence` RPC and returns the account's current
     * `t_a`, in SECONDS, so the caller can re-pace itself when it is changed over HTTP.
     *
     * The whole request body is the device id — the presence row is `{ account, device, time of upsert }` and
     * nothing else since the break instants moved to their own event-driven row ([publishNextBreak]). An RPC
     * rather than a plain PostgREST upsert for three reasons: the server (not the client clock) stamps
     * `beat_at`; the account's `data_payload_sent` row is upserted back to `false` in the same call, re-arming
     * the next idle episode atomically with the beat; and the reply carries `t_a` back at no extra request.
     */
    suspend fun publishPresence(session: SupabaseSession, deviceId: String): Int? {
        val response =
            http.post("${config.restUrl}/rpc/publish_presence") {
                authHeaders(session)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PublishPresenceArgs(deviceId)))
            }
        if (!response.status.isSuccess()) throw response.toException()
        // The function returns a bare scalar (`10`); a blank body just means "keep the current pacing".
        return response.bodyAsText().trim().toIntOrNull()
    }

    /**
     * PRD §15 (migrations 20260726000000 + 20260728000000): upserts the ACCOUNT's `device_break` row — when each
     * of the two screen breaks next comes due — through the `publish_next_break` RPC. Called **only when the app
     * calculates a different pair**, so the server's copy is never a beat behind the schedule. Each value is the
     * pose's fixed DUE instant on the real wall clock, which the server's overdue gate compares against the
     * account's last `beat_at`; the account itself comes from the JWT, so the two instants are the entire body.
     */
    suspend fun publishNextBreak(
        session: SupabaseSession,
        fiveMinDueMs: Long?,
        fifteenMinDueMs: Long?,
    ) {
        val response =
            http.post("${config.restUrl}/rpc/publish_next_break") {
                authHeaders(session)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PublishNextBreakArgs(fiveMinDueMs, fifteenMinDueMs)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /** Upserts the account's own length of an eye break in `break_config` (null: the server's), leaving what else that row says. */
    suspend fun upsertBreakLength(session: SupabaseSession, lengthMillis: Long?) {
        val response =
            http.post("${config.restUrl}/break_config") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(BreakLengthUpsert(session.userId, "5min_break", lengthMillis, "Your pause is over. You can resume your work.")))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * PRD §15 clean screen-off: invokes the `pause-cue` Edge Function (**e1** — the one that *decides* whether a
     * data payload must be sent) directly, with this device's own user JWT, the moment this device's screen goes
     * off. e1 re-evaluates account liveness server-side — excluding [deviceId], whose presence row is
     * necessarily still fresh — and arms the cue at `now() + break_length` right away instead of waiting up to
     * `t_b + 2·t_a` for the cron to notice the tick stopped. The account is taken from the JWT's `sub` claim, so
     * the body is just this device's id.
     *
     * Best-effort by construction: if this call is lost (or the app was killed before making it), the presence
     * row simply goes stale and the cron's own function (**e2**, `pause-cue-cron`) delivers the same cue, just
     * later and timed from an estimate.
     */
    suspend fun notifyScreenOff(session: SupabaseSession, deviceId: String) {
        val response =
            http.post("${config.functionsUrl}/pause-cue") {
                authHeaders(session)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(ScreenOffInvoke(action = "evaluate", deviceId = deviceId)))
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    // ---- PRD §15 device-active sessions (PostgREST) — ride a reconcile (any trigger), never a timer ----

    /**
     * Upserts this device's active-session [rows] (keyed `(user_id, device_id, start_ms)`) so peers can show
     * which devices were open during past calendar panels. One batched POST; `merge-duplicates` re-extends a
     * row whose live `end_ms` advanced since the last sync.
     */
    suspend fun upsertActiveSessions(session: SupabaseSession, rows: List<ActiveSessionRecord>) {
        if (rows.isEmpty()) return
        val sent =
            rows.map {
                if (!org.example.project.scheduler.domain.DeviceAssociation.isActions(it.deviceId)) it
                else it.copy(kind = E2ee.encrypt(requireKey(), it.kind, E2ee.userActionsPlace(it.deviceId, it.startMillis)))
            }
        val response =
            http.post("${config.restUrl}/device_active_session") {
                authHeaders(session)
                header("Prefer", "resolution=merge-duplicates,return=minimal")
                contentType(ContentType.Application.Json)
                setBody(
                    json.encodeToString(
                        sent.map {
                            ActiveSessionUpsert(
                                userId = session.userId,
                                deviceId = it.deviceId,
                                startMs = it.startMillis,
                                endMs = it.endMillis,
                                updatedAt = it.updatedAtMillis,
                                kind = it.kind,
                            )
                        },
                    ),
                )
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * The account's session rows ending at/after [sinceMillis] — or, given [sinceRevision], only those written after it
     * (migration 20261122000000: the server's revision, never a device's clock) — with the highest revision read.
     */
    private suspend fun fetchActiveSessionRows(
        session: SupabaseSession,
        sinceMillis: Long,
        sinceRevision: Long?,
        excludeDeviceId: String? = null,
    ): Pair<List<ActiveSessionRecord>, Long> {
        val response =
            http.get("${config.restUrl}/device_active_session") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                if (sinceRevision != null) url.parameters.append("revision", "gt.$sinceRevision")
                else url.parameters.append("end_ms", "gte.$sinceMillis")
                // (its app sessions, and the rows of its OS record and of its actions, whose id goes on from its own)
                if (excludeDeviceId != null) url.parameters.append("device_id", "not.like.$excludeDeviceId*")
                url.parameters.append("select", "device_id,start_ms,end_ms,updated_at,kind,revision")
                url.parameters.append("order", "start_ms.asc")
            }
        if (!response.status.isSuccess()) throw response.toException()
        val rows = json.decodeFromString<List<ActiveSessionRow>>(response.bodyAsText())
        val records = rows.map { ActiveSessionRecord(it.deviceId, it.startMs, it.endMs, it.updatedAt, it.kind) }
        return records to (rows.maxOfOrNull { it.revision } ?: sinceRevision ?: 0L)
    }

    /** Where the last row of "user actions" [actionsDeviceId] has on the server starts; null where it has none. */
    suspend fun lastUserActionRowStart(session: SupabaseSession, actionsDeviceId: String): Long? {
        val response =
            http.get("${config.restUrl}/device_active_session") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("device_id", "eq.$actionsDeviceId")
                url.parameters.append("select", "start_ms")
                url.parameters.append("order", "start_ms.desc")
                url.parameters.append("limit", "1")
            }
        if (!response.status.isSuccess()) throw response.toException()
        return json.decodeFromString<List<SessionStartRow>>(response.bodyAsText()).firstOrNull()?.startMs
    }

    /** Deletes [actionsDeviceId]'s rows of "user actions" starting before [beforeMillis]: the server's bound on them. */
    suspend fun deleteUserActionRows(session: SupabaseSession, actionsDeviceId: String, beforeMillis: Long) {
        val response =
            http.delete("${config.restUrl}/device_active_session") {
                authHeaders(session)
                url.parameters.append("user_id", "eq.${session.userId}")
                url.parameters.append("device_id", "eq.$actionsDeviceId")
                url.parameters.append("start_ms", "lt.$beforeMillis")
            }
        if (!response.status.isSuccess()) throw response.toException()
    }

    /**
     * The project's database size and this account's share of it (`project_usage`, migration 20261103000000): what the
     * Settings page shows. One small call, made only when the user asks for it (`server-quota.md`).
     */
    suspend fun fetchProjectUsage(session: SupabaseSession): Pair<Long, Long> {
        val response =
            http.post("${config.restUrl}/rpc/project_usage") {
                authHeaders(session)
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
        if (!response.status.isSuccess()) throw response.toException()
        val row = json.decodeFromString<ProjectUsageRow>(response.bodyAsText())
        return row.databaseBytes to row.accountBytes
    }

    /**
     * The latest migration the project applied (`server_version`, migration 20261104010000), as its timestamp —
     * `20261104010000` — or blank for none. Public: asked with the anon key alone, before any account (docs/SERVER_SETUP.md).
     */
    suspend fun fetchServerVersion(): String {
        val response =
            http.post("${config.restUrl}/rpc/server_version") {
                header("apikey", config.anonKey)
                header("Authorization", "Bearer ${config.anonKey}")
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
        if (!response.status.isSuccess()) throw response.toException()
        return json.decodeFromString<String>(response.bodyAsText())
    }

    fun close() = http.close()

    private fun io.ktor.client.request.HttpRequestBuilder.authHeaders(session: SupabaseSession) {
        header("apikey", config.anonKey)
        header("Authorization", "Bearer ${session.accessToken}")
    }

    private suspend fun HttpResponse.toException() = SupabaseException(status.value, bodyAsText())

    companion object {
        /** Rows per page of a pull. */
        const val PAGE: Int = 1000

        /** The code of the server's refusal of rows written by a device that has not read the account's last ones. */
        private const val UNSEEN_ROWS: String = "PT409"

        /** How many units one drop names: a URL of numbers, kept well under the gateway's length limit. */
        const val DROP_BATCH: Int = 200

        private fun defaultHttpClient(): HttpClient =
            HttpClient {
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
                // Without a timeout a response that never arrives (dropped connection, the machine
                // suspending mid-request) leaves the call parked forever — and because every snapshot path
                // funnels through the one mutex-guarded `SchedulerSyncEngine.reconcile()`, that wedges ALL
                // syncing behind it until the socket eventually errors (observed: ~40 min, across an OS
                // sleep). Fail in seconds instead; the next sync moment retries.
                install(HttpTimeout) {
                    requestTimeoutMillis = 45_000
                    connectTimeoutMillis = 15_000
                    socketTimeoutMillis = 30_000
                }
            }
    }
}

@Serializable private data class EmailPasswordBody(val email: String, val password: String)

@Serializable private data class PasswordBody(val password: String)

@Serializable private data class LogoutMarkRow(@SerialName("user_id") val userId: String)

@Serializable private data class AccountKeyRow(@SerialName("user_id") val userId: String? = null, val wrapped: String)

@Serializable private data class RefreshBody(@SerialName("refresh_token") val refreshToken: String)

@Serializable
private data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    val user: TokenUser,
)

@Serializable private data class TokenUser(val id: String)

@Serializable
private data class SnapshotRow(
    val payload: String,
    val revision: Long,
    // Null on a row last written by a client older than migration 20260730000000, and absent altogether
    // from a project that has not applied it — hence the default, so an unmigrated project still decodes.
    @SerialName("writer_device_id") val writerDeviceId: String? = null,
)

@Serializable
private data class SnapshotInsert(
    @SerialName("user_id") val userId: String,
    val payload: String,
    val revision: Long,
    @SerialName("writer_device_id") val writerDeviceId: String,
)

@Serializable
private data class SnapshotUpdate(
    val payload: String,
    val revision: Long,
    @SerialName("writer_device_id") val writerDeviceId: String,
)

@Serializable private data class AccountLogoutRow(@SerialName("logout_at") val logoutAt: String)

@Serializable
private data class LastPhoneUpsert(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
)

@Serializable
private data class PushTokenUpsert(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    val kind: String,
    val platform: String,
    val token: String,
)

@Serializable
private data class AccountStateUpsert(
    @SerialName("user_id") val userId: String,
    val mode: String,
    @SerialName("wake_at") val wakeAt: String?,
)

/**
 * Arguments of the `publish_presence` RPC — the `t_a` tick. `user_id` comes from the JWT, never the body, and
 * the server stamps the time, so the device id is the entire payload.
 */
@Serializable
private data class PublishPresenceArgs(
    @SerialName("p_device_id") val deviceId: String,
)

/**
 * Arguments of the `publish_next_break` RPC — the event-driven break write. The account comes from the JWT and
 * the row is account-keyed, so the two due instants are the whole payload.
 */
@Serializable
private data class PublishNextBreakArgs(
    @SerialName("p_break_5min_due_ms") val fiveMinDueMs: Long?,
    @SerialName("p_break_15min_due_ms") val fifteenMinDueMs: Long?,
)

/** A row of `break_config`. The message is what the server would otherwise say is "5 minute". */
@Serializable
private data class BreakLengthUpsert(
    @SerialName("user_id") val userId: String,
    @SerialName("break_kind") val kind: String,
    @SerialName("length_ms") val lengthMs: Long?,
    @SerialName("voice_message") val message: String,
)

/**
 * Body of the direct `pause-cue` Edge Function call on a clean screen-off. `action:"evaluate"` asks e1 to decide
 * (and claim) server-side; `device_id` is this device — the one that just went dark, so it must not count
 * itself as an active device.
 */
@Serializable
private data class ScreenOffInvoke(
    // No default value: kotlinx.serialization omits defaults from the encoded body, and e1 needs the action.
    val action: String,
    @SerialName("device_id") val deviceId: String,
)

@Serializable
private data class ActiveSessionUpsert(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    @SerialName("updated_at") val updatedAt: Long,
    val kind: String,
)

/** The answer of the `project_usage` RPC. */
@Serializable
private data class ProjectUsageRow(
    @SerialName("database_bytes") val databaseBytes: Long = 0L,
    @SerialName("account_bytes") val accountBytes: Long = 0L,
)

@Serializable
private data class SessionStartRow(@SerialName("start_ms") val startMs: Long)

@Serializable
private data class ActiveSessionRow(
    @SerialName("device_id") val deviceId: String,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("end_ms") val endMs: Long,
    @SerialName("updated_at") val updatedAt: Long,
    val kind: String = "",
    /** The server's write order (migration 20261122000000). */
    val revision: Long = 0,
)

/** One entity row as pulled. */
@Serializable
data class EntityRow(
    val kind: String,
    @SerialName("entity_id") val entityId: String,
    val payload: String? = null,
    val deleted: Boolean = false,
    val revision: Long,
    /** Whether the server held it sealed ([E2ee]); a row in clear is written again, sealed, by the next push. */
    @kotlinx.serialization.Transient val sealed: Boolean = false,
    /** When its writer made the edit, on the server's clock (migration 20261204000000); null when it is not known. */
    @SerialName("edited_at") val editedAt: Long? = null,
)

/** One entity row to write: [payload] null is a deletion. */
data class EntityWrite(
    val kind: String,
    val entityId: String,
    val payload: String?,
    /** When the edit was made, on the server's clock; null keeps the date the row had. */
    val editedAt: Long? = null,
)

@Serializable
private data class EntityUpsert(
    @SerialName("user_id") val userId: String,
    val kind: String,
    @SerialName("entity_id") val entityId: String,
    val payload: String?,
    val deleted: Boolean,
    @SerialName("device_id") val deviceId: String,
    /** The bare structure the server's clean-up reads ([E2ee.entityMeta]); null for a deletion. */
    val meta: kotlinx.serialization.json.JsonObject?,
    /** [EntityWrite.editedAt]: every row of a batch carries the column (PGRST102), null where it is not known. */
    @SerialName("edited_at") val editedAt: Long?,
)

/**
 * One kept Claude Code log entry (`claudelogs/ClaudeLogRecord`), both ways. The server computes its `size_bytes` itself,
 * which its trim bounds the account by; [revision] is the server's, never sent.
 */
@Serializable
data class ClaudeLogRow(
    @SerialName("user_id") val userId: String? = null,
    @SerialName("device_id") val deviceId: String? = null,
    @SerialName("entry_id") val entryId: String,
    val kind: String,
    @SerialName("time_millis") val timeMillis: Long? = null,
    val session: String,
    @SerialName("session_title") val sessionTitle: String? = null,
    val project: String,
    val ordinal: Int,
    val body: String,
    val revision: Long? = null,
)

/**
 * One History Unit row as WRITTEN: every column, none defaulted, so every object of a batch has the same keys
 * (PostgREST's PGRST102); `revision` is the server's and never sent.
 */
@Serializable
private data class HistoryUnitWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    val category: String,
    @SerialName("device_seq") val deviceSeq: Long,
    @SerialName("time_millis") val timeMillis: Long,
    @SerialName("chrono_id") val chronoId: Long,
    val tainted: Boolean,
    val undone: Boolean,
    val dropped: Boolean,
    @SerialName("unit_window") val window: String?,
    val delta: String,
) {
    companion object {
        fun of(row: HistoryUnitRow, userId: String, delta: String) =
            HistoryUnitWrite(userId, row.deviceId, row.category, row.deviceSeq, row.timeMillis, row.chronoId, row.tainted, row.undone, row.dropped, row.window, delta)
    }
}

/** One Claude Code log row as WRITTEN: every column, none defaulted (PGRST102); `revision` and `size_bytes` are the server's. */
@Serializable
private data class ClaudeLogWrite(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("entry_id") val entryId: String,
    val kind: String,
    @SerialName("time_millis") val timeMillis: Long?,
    val session: String,
    @SerialName("session_title") val sessionTitle: String?,
    val project: String,
    val ordinal: Int,
    val body: String,
)

/** One History Unit row, both ways. [delta] is the unit's own row text (`SchedulerStateCodec.encodeUnit`). */
@Serializable
data class HistoryUnitRow(
    @SerialName("user_id") val userId: String = "",
    @SerialName("device_id") val deviceId: String,
    val category: String,
    @SerialName("device_seq") val deviceSeq: Long,
    @SerialName("time_millis") val timeMillis: Long,
    @SerialName("chrono_id") val chronoId: Long = 0,
    val tainted: Boolean = false,
    val undone: Boolean = false,
    val dropped: Boolean = false,
    @SerialName("unit_window") val window: String? = null,
    val delta: String,
    val revision: Long = 0,
)
