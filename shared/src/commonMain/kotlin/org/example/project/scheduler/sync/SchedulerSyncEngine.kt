package org.example.project.scheduler.sync

import kotlin.uuid.ExperimentalUuidApi
import org.example.project.scheduler.state.windowColumn
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.PersistedSnapshot
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.platform.Diagnostics

/** Coarse status for a sync status indicator. */
sealed interface SyncState {
    /**
     * No account on this device yet, so sync is dormant. The app is always meant to be connected to an
     * account (a GUEST one when the user never signed in — see [SchedulerSyncEngine.ensureAccount]), so this
     * only shows in the window before the first account could be created: a first launch that is offline, or
     * a project without anonymous sign-ins enabled. The app runs fully offline meanwhile and every sync
     * moment retries creating the guest account.
     */
    data object SignedOut : SyncState

    /** Signed in, nothing in flight. */
    data object Idle : SyncState

    /** A reconcile (pull/push) is running. */
    data object Syncing : SyncState

    /** The last attempt failed (offline, auth, server). Local state is unaffected; sync retries later. */
    data class Error(val message: String) : SyncState

    /**
     * The user switched this device to work completely offline (`sync-and-accounts.md` § *Working offline*): nothing
     * is sent or received, edits are kept and pushed once the device goes online again.
     */
    data object Offline : SyncState
}

/**
 * The account this device is currently connected to (PRD §5). The app is **always** connected to one:
 * either a normal account ([email] set) or a **guest** account — a real Supabase account created
 * automatically on first launch (or after a sign-out) that simply has no credentials, which is why no other
 * device can sign in to it. Everything else works identically: its own synced snapshot, its own presence /
 * break / push rows, its own local partition.
 *
 * "Creating an account" from a guest does not make a second account — it gives THIS one an email and a
 * password ([SchedulerSyncEngine.createAccount]), so the data and the user id are unchanged.
 */
data class AccountInfo(val userId: String, val email: String?) {
    val isGuest: Boolean get() = email == null
}

/**
 * Cross-device sync for the scheduler (PRD §5, offline-first). Local SQLite remains the source of truth;
 * this engine mirrors the whole [PersistedSnapshot] to/from the Supabase `scheduler_snapshot` row through
 * [RemoteSnapshotClient], versioned by an optimistic-concurrency `revision`.
 *
 * **Conflict policy = three-way MERGE, falling back to last-write-wins.** [reconcile] pushes local changes
 * when the remote still sits at the revision this device last saw. When the remote has advanced *and* this
 * device has unpushed edits, both sides changed concurrently and [SnapshotMerge] combines them against the
 * common ancestor recorded in [SyncMeta.baseSnapshot] — each side's additions, deletions and field edits are
 * attributed and kept, so neither user's work disappears. The merged document is applied locally and pushed
 * on top of the remote revision, which is what makes every device converge on it.
 *
 * The old whole-document last-write-wins (remote wins, local edits dropped) survives only as the fallback for
 * the cases a merge cannot be attempted: no ancestor is on record (a DB upgraded from schema v9, or an account
 * never yet synced on this device) or one of the three snapshots fails to decode. A [remoteApplied] event
 * fires on both paths so the UI can tell the user the state reloaded.
 *
 * The one revision LWW does **not** apply to is a revision THIS device wrote: a push whose response was lost
 * in transit advances the remote without this device recording the new baseline, and pulling it back would
 * revert the user's own newer edits for no reason. [RemoteSnapshot.writerDeviceId] identifies that case
 * ([isOwnUnacknowledgedPush]) so the revision is adopted rather than applied. It is not a weakening of the
 * conflict policy — a genuine peer write at the same revision still wins.
 *
 * The engine is transport-only: [localSnapshot] supplies the current state to push and [applyRemote]
 * installs a pulled one — both wired by [org.example.project.scheduler.ui.TaskSchedulerViewModel].
 */
@OptIn(ExperimentalUuidApi::class)
open class SchedulerSyncEngine(
    private val client: RemoteSnapshotClient,
    private val metaStore: SyncMetaStore,
    private val json: Json = Json { ignoreUnknownKeys = true },
    // PRD §15: the local active-session table. When present, every reconcile ALSO merges it per-row with the
    // remote `device_active_session` table (push this device's rows, pull the peers') so the calendar can
    // show which devices were open during past panels. Null (tests / store-less platforms) skips it.
    private val activeSessionStore: ActiveSessionStore? = null,
    // The wall clock, read to know how long ago this device last pulled (see [FULL_PULL_AFTER_MILLIS]).
    private val clock: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    // Where the user's "work offline" choice is kept; null (tests, the web store) starts online unless [startOffline].
    private val networkModeStore: org.example.project.scheduler.persistence.NetworkModeStore? = null,
    // This launch starts offline whatever was chosen last ([startOfflineRequested]).
    startOffline: Boolean = false,
    // `sync-and-accounts.md` § *This device only*: whether a device without credentials needs a server account at all. A
    // phone does, for the "pause finished" cue the server pushes to it; a computer does not, and then has none.
    private val guestNeedsServer: Boolean =
        org.example.project.scheduler.platform.currentDeviceKind() == org.example.project.scheduler.platform.DeviceKind.Phone,
) : PauseCueGateway {
    private val mutex = Mutex()
    private var session: SupabaseSession? = null

    private val _offline = MutableStateFlow(startOffline || networkModeStore?.loadOfflineChoice() == true)

    /**
     * `docs/invariants/sync-and-accounts.md` § *Working offline*: true while this device works completely offline.
     * Every request is then refused by [RemoteSnapshotClient.offline], and the engine does not even ask: no
     * reconcile, no guest account, no sign-in, no presence or break rows, no Realtime auth.
     */
    val offline: StateFlow<Boolean> = _offline.asStateFlow()

    init {
        client.offline = _offline.value
    }

    /**
     * Switches this device offline or back online, and remembers the choice for the next launches. Going online does
     * not reconcile by itself: the owner does (see `TaskSchedulerViewModel.setOffline`).
     */
    fun setOffline(value: Boolean) {
        networkModeStore?.saveOfflineChoice(value)
        // A server chosen for the next start keeps this one cut off ([serverChosen]), online or not.
        client.offline = value || _serverChangePending.value
        _offline.value = value
        _state.value = if (value) SyncState.Offline else if (session != null) SyncState.Idle else SyncState.SignedOut
        Diagnostics.log(if (value) "working offline: nothing is sent or received" else "back online")
    }

    /** The Supabase project this launch talks to ([SupabaseConfig.chosen], read when the app started). */
    val server: SupabaseConfig get() = client.config

    private val _serverChangePending = MutableStateFlow(false)

    /**
     * User rule 2026-11-04 (docs/SERVER_SETUP.md): true once another server was chosen on the Settings page — it is
     * this device's from the next start, and until then nothing more reaches this one.
     */
    val serverChangePending: StateFlow<Boolean> = _serverChangePending.asStateFlow()

    /**
     * Another Supabase project chosen for this device ([config]), taking effect at the next start: an account lives on
     * the server it was made on, so this one's session is dropped now ([signOut]: the local data stays), and the client
     * is cut off (`RemoteSnapshotClient.offline`, the hard gate) so no guest account or sync reaches the old server
     * before the restart. Choosing the server this launch already talks to, before any change, is nothing.
     */
    fun serverChosen(config: SupabaseConfig) {
        if (_serverChangePending.value || config == client.config) return
        signOut()
        client.offline = true
        _serverChangePending.value = true
        Diagnostics.log("server chosen for the next start: ${config.baseUrl}")
    }

    private val _serverVersion = MutableStateFlow<org.example.project.scheduler.domain.ServerVersion>(org.example.project.scheduler.domain.ServerVersion.Unknown)

    /** Whether the server has every migration this build needs, as last asked ([checkServerVersion]). */
    val serverVersion: StateFlow<org.example.project.scheduler.domain.ServerVersion> = _serverVersion.asStateFlow()

    /**
     * User rule 2026-11-04 (docs/SERVER_SETUP.md): asks the server for the latest migration it applied — once per start
     * and when the device goes back online, never on a timer. A server without `server_version` (a 404) is behind too;
     * no answer leaves it unknown. Nothing is asked offline, or while another server awaits the restart.
     */
    suspend fun checkServerVersion() {
        if (_offline.value || _serverChangePending.value) return
        _serverVersion.value =
            runCatching { client.fetchServerVersion() }.fold(
                onSuccess = { org.example.project.scheduler.domain.ServerVersion.of(it) },
                onFailure = {
                    Diagnostics.log("server version FAILED: ${it.message}")
                    if ((it as? SupabaseException)?.status == 404) org.example.project.scheduler.domain.ServerVersion.Behind("")
                    else org.example.project.scheduler.domain.ServerVersion.Unknown
                },
            )
    }

    // The session to use for a request, or null while signed out OR offline (or a new server awaits the restart).
    private fun onlineSession(): SupabaseSession? = session?.takeIf { !_offline.value && !_serverChangePending.value }

    // The session for what is SYNCED: none on a guest account, whose data stays on this device until it gets credentials.
    private fun syncSession(): SupabaseSession? = onlineSession()?.takeIf { !isGuest }

    // The session for the pause cue: a phone's guest account has it too, and nothing else of the server.
    private fun cueSession(): SupabaseSession? = onlineSession()?.takeIf { guestNeedsServer || !isGuest }

    // Late-bound by the owner (the ViewModel) to break the engine<->ViewModel construction cycle:
    // [localSnapshot] reads the current state to push, [applyRemote] installs a pulled one.
    private var localSnapshot: (() -> PersistedSnapshot)? = null
    private var applyRemote: ((PersistedSnapshot, PersistedSnapshot?) -> Boolean)? = null

    /**
     * Wires the local-state provider and the pulled-snapshot sink. Call once before [reconcile]. The sink is given what the
     * account becomes and what [localSnapshot] said when it was merged with it: where that is no longer so — an edit was made
     * meanwhile — it changes nothing and answers false, and the edit is merged too. `open` so a test double can capture the
     * [applyRemote] sink to simulate a pull without a live transport.
     */
    open fun bind(localSnapshot: () -> PersistedSnapshot, applyRemote: (pulled: PersistedSnapshot, over: PersistedSnapshot?) -> Boolean) {
        this.localSnapshot = localSnapshot
        this.applyRemote = applyRemote
    }

    private val _state = MutableStateFlow<SyncState>(if (_offline.value) SyncState.Offline else SyncState.SignedOut)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /**
     * The account this device is connected to — a guest one unless the user signed in / gave it credentials
     * (see [AccountInfo]). Null only before the first account could be created. Republished after every
     * account lifecycle step; the ViewModel watches it to swap the local per-account data partition.
     */
    private val _account = MutableStateFlow(loadAccountInfo())
    val account: StateFlow<AccountInfo?> = _account.asStateFlow()

    /**
     * Invoked immediately BEFORE the active account changes, so the owner can flush pending local edits into
     * the account being left (the local scheduler partition is keyed on the active account — see
     * [org.example.project.scheduler.persistence.SqlDelightSchedulerStore]). Set by the ViewModel.
     */
    var beforeAccountSwitch: (() -> Unit)? = null

    /** Told the account a sign-in has just made active, before anyone hears of the change ([account]). */
    var onSignedIn: ((accountId: String) -> Unit)? = null

    private fun loadAccountInfo(): AccountInfo? =
        metaStore.loadSyncMeta()?.let { m -> m.userId?.let { AccountInfo(it, m.email) } }

    private fun publishAccount() {
        _account.value = loadAccountInfo()
    }

    /** Emits when a remote snapshot was pulled and applied over the local state (LWW / first load). */
    private val _remoteApplied = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val remoteApplied: SharedFlow<Unit> = _remoteApplied.asSharedFlow()

    /**
     * The unified sync moments: emits after EVERY [reconcile] — startup, login completion, the manual sync
     * button, and the debounced-change flush all funnel through [reconcile], so collecting this runs the
     * side channels (push own active sessions / pull derived pauses / sleep gaps) at exactly the same
     * moments the snapshot syncs. Emits even on a signed-out or failed reconcile: the side channels have
     * their own signed-out fallbacks (e.g. local pause derivation) and swallow transport errors themselves.
     * `replay = 1` so a collector that subscribes after the startup reconcile finished (engine start races
     * the async auto-login) still observes that moment instead of silently missing it.
     */
    private val _syncMoments = MutableSharedFlow<Unit>(replay = 1)
    override val syncMoments: SharedFlow<Unit> = _syncMoments.asSharedFlow()

    /**
     * Every Supabase HTTP call the transport made (see [SupabaseUsageEvent]) — forwarded straight from the
     * [RemoteSnapshotClient], which is where every request funnels through. The ViewModel collects this into the
     * local-only History-window "Supabase usage" column; it is a per-device diagnostic and syncs nothing.
     */
    val supabaseUsage: SharedFlow<SupabaseUsageEvent> get() = client.usageEvents

    /** Ensures a [SyncMeta] row exists (allocating a stable device id once), returning it. */
    private fun meta(): SyncMeta =
        metaStore.loadSyncMeta()
            ?: SyncMeta(deviceId = Uuid.random().toString()).also(metaStore::saveSyncMeta)

    val isSignedIn: Boolean get() = meta().userId != null

    /** Restores a cached session (if any) from a previous run; call once at startup before [reconcile]. */
    fun restoreSession() {
        val m = meta()
        if (m.accessToken != null && m.refreshToken != null && m.userId != null) {
            session = SupabaseSession(m.accessToken, m.refreshToken, m.userId)
            keyReady()
            _state.value = if (_offline.value) SyncState.Offline else SyncState.Idle
            publishAccount()
            Diagnostics.log("restored persisted session (${m.email ?: "guest account"})")
        }
    }

    /** True when the active account is a **guest** one (no credentials) — see [AccountInfo]. */
    val isGuest: Boolean get() = _account.value?.isGuest == true

    /**
     * `sync-and-accounts.md` § *Accounts*: without an account, a computer is on this device only ([enterDeviceOnly]), and a
     * phone gets a **guest** account for the pause cue. What follows is the phone's.
     *
     * Makes sure this device is connected to an account, creating a **guest** one
     * when it is not. Returns true when an account is active afterwards.
     *
     * Called at startup and at the head of every [reconcile], so a first launch that was offline — or a
     * project where anonymous sign-ins were still disabled — simply keeps retrying while the app runs fully
     * offline against its unclaimed local partition. The guest adopts that partition
     * ([org.example.project.scheduler.persistence.SyncMetaStore.adoptUnclaimedAccountData]), so nothing the
     * user did before the account existed is lost.
     *
     * Skipped entirely once any account is active: a guest is created only when there is nothing else.
     */
    suspend fun ensureAccount(): Boolean {
        if (session != null) return true
        if (!guestNeedsServer) {
            enterDeviceOnly()
            return false
        }
        if (_offline.value || _serverChangePending.value) return false
        return try {
            authenticate(email = null, call = { client.signUpGuest() })
            true
        } catch (e: Exception) {
            Diagnostics.log("guest-account creation failed (${e.message}); staying local, will retry")
            false
        }
    }

    /**
     * `sync-and-accounts.md` § *This device only*: no server account, the data in the unclaimed partition. It counts as an
     * account for who the device's unlocks belong to, and the peers of the account left are not its devices.
     */
    private fun enterDeviceOnly() {
        forgetPeers("")
        runCatching { (metaStore as? org.example.project.scheduler.persistence.DeviceAccountLogStore)?.logDeviceAccount("") }
        if (!_offline.value && !_serverChangePending.value) _state.value = SyncState.Idle
    }

    // The account the peers' activity rows were last dropped for: once per account entered, not at every reconcile.
    private var peersForgottenFor: String? = null

    private fun forgetPeers(account: String) {
        if (peersForgottenFor == account) return
        peersForgottenFor = account
        // Back on an account they are peers of, they are read again from the start.
        pulledSessionsRevision = null
        runCatching { activeSessionStore?.deleteActiveSessionsExceptDevice(deviceId) }
    }

    /**
     * Signs in to an existing account, switching this device to it. The account being left keeps its own
     * local partition and its remote data untouched — nothing is deleted, and signing back in restores it.
     */
    suspend fun signIn(email: String, password: String) {
        if (_offline.value || _serverChangePending.value) throw WorkingOfflineException()
        val keys = E2ee.passwordKeys(email, password)
        var legacy = false
        authenticate(
            email,
            call = {
                try {
                    client.signIn(email, keys.loginSecret)
                } catch (e: SupabaseException) {
                    // An account from before end-to-end encryption still has the password itself as its GoTrue password:
                    // signed in with it this once, then moved to the derived secret ([adoptPasswordKey]).
                    if (e.status != 400) throw e
                    client.signIn(email, password).also { legacy = true }
                }
            },
            keyFor = { s, stored -> adoptPasswordKey(s, keys, stored, legacy) },
        )
    }

    /**
     * `docs/invariants/sync-and-accounts.md` § *End-to-end encryption*: the account's content key after a sign-in with
     * the password — the one the server holds wrapped, opened with it; or, when no device has made one yet, the one this
     * device already holds for the account (a guest being claimed elsewhere never is) or a new one, wrapped and stored.
     * A [legacy] account (signed in with the password itself) is then moved to the derived login secret, so the server
     * never receives the password again.
     */
    private suspend fun adoptPasswordKey(s: SupabaseSession, keys: E2ee.PasswordKeys, stored: E2ee.ContentKey?, legacy: Boolean): E2ee.ContentKey {
        val wrapped = client.fetchAccountKey(s)
        val key =
            if (wrapped != null) {
                E2ee.unwrap(wrapped, keys, s.userId)
                    ?: throw E2eeException("this password does not open the account's encryption key")
            } else {
                (stored ?: E2ee.ContentKey.random()).also { client.putAccountKey(s, E2ee.wrap(it, keys, s.userId)) }
            }
        if (legacy) {
            // BEFORE any row is sealed: a device still on a build without encryption reads a sealed row as missing and
            // would push a tombstone for every one — the whole account deleted. The force-logout marker it already
            // obeys signs it out at its next reconcile, pushing nothing. This device records the marker as its own
            // baseline right after ([authenticate] → [recordLogoutBaseline]), so it alone stays signed in.
            client.markLogout(s)
            client.updatePassword(s, keys.loginSecret)
            Diagnostics.log("account moved to end-to-end encryption: the server no longer holds the password; its other devices are signed out")
        }
        return key
    }

    /**
     * "Create an account" (PRD §5). On a **guest** account this gives THAT account the [email] and
     * [password] — same user id, same data, same devices, now reachable from another device — rather than
     * creating a second account. (When the active account already has credentials, or when there is no
     * account at all because the guest could not be created, this registers a brand-new account and switches
     * to it.)
     */
    suspend fun createAccount(email: String, password: String) {
        if (_offline.value) throw WorkingOfflineException()
        val current = session
        val keys = E2ee.passwordKeys(email, password)
        if (current == null || !isGuest) {
            authenticate(
                email,
                call = { client.signUp(email, keys.loginSecret) },
                // A device with no server account: what it holds becomes the new account's.
                adoptsDevice = current == null,
                keyFor = { s, stored -> (stored ?: E2ee.ContentKey.random()).also { client.putAccountKey(s, E2ee.wrap(it, keys, s.userId)) } },
            )
            return
        }
        mutex.withLock {
            _state.value = SyncState.Syncing
            try {
                // The guest's own key, wrapped by the new password, so the account's other devices-to-be can open it.
                val key = meta().contentKey?.let(E2ee.ContentKey::decoded) ?: E2ee.ContentKey.random()
                withAuth(current) { client.putAccountKey(it, E2ee.wrap(key, keys, it.userId)) }
                withAuth(current) { client.updateCredentials(it, email, keys.loginSecret) }
                // Same account, so no account switch: only the credentials (and the displayed identity) change.
                setMeta(meta().copy(email = email, contentKey = key.encoded()))
                client.contentKey = key
                publishAccount()
                _state.value = SyncState.Idle
                Diagnostics.log("guest account claimed as $email (same account, data kept)")
            } catch (e: SupabaseException) {
                _state.value = SyncState.Error(e.message ?: "could not create the account")
                throw e
            }
        }
    }

    /**
     * Authenticates and makes the result this device's active account.
     *
     * [email] is null for a guest account (it has none). Every path here can land on a DIFFERENT account, so
     * the owner is given a chance to flush pending edits into the account being left first, and the account
     * being entered keeps whatever per-account sync bookkeeping this device already had for it (the store
     * refuses to copy the previous account's — see `SqlDelightSchedulerStore.saveSyncMeta`).
     */
    private suspend fun authenticate(
        email: String?,
        call: suspend () -> SupabaseSession,
        adoptsDevice: Boolean = email == null,
        /**
         * The account's content key ([E2ee]), given what this device already stored for it. By default: that one, or —
         * for a guest, whose key never leaves the device — a new one.
         */
        keyFor: suspend (SupabaseSession, E2ee.ContentKey?) -> E2ee.ContentKey? = { _, stored ->
            stored ?: if (email == null) E2ee.ContentKey.random() else null
        },
    ) = mutex.withLock {
        // A sign-in while another server awaits the restart would land on the old one ([serverChosen]).
        if (_offline.value || _serverChangePending.value) throw WorkingOfflineException()
        _state.value = SyncState.Syncing
        try {
            val s = call()
            beforeAccountSwitch?.invoke()
            session = s
            reconciledAccount = null
            peersForgottenFor = null
            client.contentKey = null
            persistSession(s, email)
            if (email != null) onSignedIn?.invoke(s.userId)
            if (adoptsDevice) metaStore.adoptUnclaimedAccountData(s.userId)
            // Saved once the account is the active one: its bookkeeping row is its own ([SyncMetaStore.saveSyncMeta]).
            val key = keyFor(s, meta().contentKey?.let(E2ee.ContentKey::decoded))
            if (key != null) setMeta(meta().copy(contentKey = key.encoded()))
            client.contentKey = key
            // Published before the (network) logout-baseline fetch, so the owner swaps to this account's
            // local partition as soon as the account exists rather than one round-trip later.
            publishAccount()
            recordLogoutBaseline(s)
            _state.value = SyncState.Idle
            Diagnostics.log(if (email == null) "guest account created (${s.userId})" else "signed in as $email")
        } catch (e: SupabaseException) {
            _state.value = SyncState.Error(e.message ?: "auth failed")
            throw e
        } catch (e: E2eeException) {
            _state.value = SyncState.Error(e.message ?: "encryption key unavailable")
            throw e
        }
    }

    /**
     * Drops the cached session locally — the app is left with no account until [ensureAccount] gives it a
     * fresh guest one (which [signOutToGuest] and [reconcile] do). Does not delete anything: the account's
     * remote snapshot and its local partition both stay put, and signing back in picks them up unchanged.
     *
     * This is only the local drop, so the remote force-logout path in [runReconcile] can use it to sign out
     * while pushing nothing.
     */
    fun signOut() {
        Diagnostics.log("signed out")
        beforeAccountSwitch?.invoke()
        session = null
        client.contentKey = null
        val m = meta()
        metaStore.saveSyncMeta(m.copy(accessToken = null, refreshToken = null, userId = null, email = null))
        publishAccount()
        _state.value = if (_offline.value) SyncState.Offline else SyncState.SignedOut
    }

    /** The user-initiated sign-out: drop the account, then land on this device only (a phone: a fresh guest account). */
    suspend fun signOutToGuest() {
        signOut()
        ensureAccount()
    }

    /**
     * Marks local state as having unpushed changes; the next [reconcile] will push it. Given the authoritative
     * [payload] the edit left, the rows it changed are dated now ([SyncMeta.rowEditedAt]): a merge keeps the newer edit
     * of a row, and the push sends each date beside its row.
     */
    fun markDirty(payload: String? = null) {
        var m = meta()
        if (payload != null) {
            val rows = rowHashes(payload)
            val before = notedRows
            notedRows = rows
            val changed = if (before == null) emptyList() else (rows.keys + before.keys).filter { rows[it] != before[it] }.map(::dateKey)
            m = dated(m, changed + droppedUnits())
        }
        if (!m.dirty) metaStore.saveSyncMeta(m.copy(dirty = true))
    }

    /** [m] with [keys] of [SyncMeta.rowEditedAt] dated now, and saved. */
    private fun dated(m: SyncMeta, keys: List<String>): SyncMeta {
        if (keys.isEmpty()) return m
        val at = clock()
        val dates = rowEditedAt(m)
        for (key in keys) dates[key] = at
        return m.copy(rowEditedAt = encodeDates(dates)).also(metaStore::saveRowEditedAt)
    }

    /**
     * The rows this device holds now, as no edit of its own: the state loaded, or a pull applied. The next [markDirty]
     * dates only what changed since.
     */
    fun baselineLocalRows(payload: String) {
        notedRows = rowHashes(payload)
        notedUnits = ownUnits()
    }

    // The rows as last seen by [markDirty] / [baselineLocalRows], by hash: what an edit changed is what differs.
    @kotlin.concurrent.Volatile
    private var notedRows: Map<EntityRows.Key, Int>? = null

    // This device's own History Units as last seen there, by category.
    @kotlin.concurrent.Volatile
    private var notedUnits: Map<String, List<Long>>? = null

    private fun ownUnits(): Map<String, List<Long>>? {
        val me = meta().deviceId
        return ownHistory?.invoke()?.mapValues { (_, units) -> units.filter { it.ownedBy(me) && it.delta.synced }.map { it.deviceSeq } }
    }

    /**
     * The units of this device that a new one deleted for good since the last look ([SyncMeta.rowEditedAt]'s keys of them): what
     * the local history no longer holds, and did not shed for its age as the server's does ([SchedulerReducer.MAX_HISTORY_UNITS]).
     */
    private fun droppedUnits(): List<String> {
        val before = notedUnits
        val now = ownUnits() ?: return emptyList()
        notedUnits = now
        if (before == null) return emptyList()
        val sizes = ownHistory?.invoke().orEmpty().mapValues { it.value.size }
        return before.flatMap { (category, seqs) ->
            val held = now[category].orEmpty().toHashSet()
            val gone = seqs.filterNot { it in held }
            if (gone.isEmpty()) return@flatMap emptyList()
            val oldest = held.minOrNull() ?: Long.MAX_VALUE
            val full = (sizes[category] ?: 0) >= org.example.project.scheduler.state.SchedulerReducer.MAX_HISTORY_UNITS
            gone.filterNot { full && it < oldest }.map { "$DROPPED_UNIT$category/$it" }
        }
    }

    private fun rowHashes(payload: String): Map<EntityRows.Key, Int> = EntityRows.split(payload).mapValues { it.value.hashCode() }

    private fun dateKey(key: EntityRows.Key) = key.kind + "/" + key.id

    private fun rowEditedAt(m: SyncMeta): MutableMap<String, Long> =
        m.rowEditedAt?.let { text -> runCatching { json.decodeFromString<Map<String, Long>>(text) }.getOrNull() }
            ?.toMutableMap() ?: LinkedHashMap()

    private fun encodeDates(dates: Map<String, Long>): String? =
        if (dates.isEmpty()) null else json.encodeToString<Map<String, Long>>(dates)

    /**
     * Pull-or-merge-or-push reconcile against the remote. Safe to call repeatedly — the
     * triggers are startup, an account change, the 500 ms debounce after an authoritative edit, a Realtime
     * poke or (re)subscribe catch-up, and the manual Sync button. No-op (and never throws) when signed out;
     * on network/server failure it records [SyncState.Error] and leaves local state untouched.
     */
    open suspend fun reconcile() {
        try {
            if (_offline.value) {
                _state.value = SyncState.Offline
                return
            }
            // A phone always has an account (a computer may have none). One that has none yet (first launch
            // while offline, or one whose guest creation failed) gets its guest account here, so every sync
            // moment doubles as the retry — and reconciling then proceeds normally against it.
            ensureAccount()
            var forcedOut = false
            mutex.withLock {
                val current = session ?: run { if (guestNeedsServer) _state.value = SyncState.SignedOut; return@withLock }
                if (isGuest) {
                    // § *This device only*: its data is sent when it gets credentials ([createAccount]), not before.
                    forgetPeers(current.userId)
                    _state.value = SyncState.Idle
                    return@withLock
                }
                _state.value = SyncState.Syncing
                try {
                    runReconcile(current)
                    // runReconcile may have signed us out (remote force-logout); don't clobber SignedOut with Idle.
                    if (session != null) _state.value = SyncState.Idle else forcedOut = true
                } catch (e: SupabaseException) {
                    Diagnostics.log("reconcile FAILED (server ${e.status}): ${e.message}")
                    _state.value = SyncState.Error(e.message ?: "sync failed")
                } catch (e: Exception) {
                    // Offline / transport errors: stay calm, keep local state, retry on the next trigger.
                    // ALWAYS logged: a push that threw here may still have landed server-side (the write is
                    // applied before the response is read), which is exactly the lost-acknowledgement case
                    // [runReconcile] repairs on the next pass — and without this line that whole episode was
                    // invisible in the diagnostics timeline.
                    Diagnostics.log("reconcile FAILED (transport): ${e::class.simpleName}: ${e.message}")
                    _state.value = SyncState.Error(e.message ?: "offline")
                }
            }
            // A remote force-logout dropped the account: land on a fresh guest one rather than on nothing
            // (outside the lock — [ensureAccount] takes it). The forced-out account's local partition and
            // whatever survives server-side are left exactly as they are.
            if (forcedOut) ensureAccount()
        } finally {
            // Unified sync moment (see [syncMoments]): fires on every outcome — including the accountless
            // early return above — so the side channels always run (or locally fall back) at this moment.
            _syncMoments.tryEmit(Unit)
        }
    }

    /** The account whose rows this process last pulled in full: until it is the active one, what is shown may lack some. */
    @kotlin.concurrent.Volatile
    var reconciledAccount: String? = null
        private set

    private suspend fun runReconcile(session: SupabaseSession) {
        // `docs/invariants/sync-and-accounts.md` § *End-to-end encryption*: a device with no key sends no content, so the
        // force-logout marker (raised when another device moved the account to encryption, against builds WITHOUT it)
        // is not about it. Checked first, so such a device is not signed out to a guest before its own sign-in with the
        // password — or the launcher's credentials — gets it the key and records that marker as its baseline.
        if (!keyReady()) throw E2eeException(E2ee.SIGN_IN_FOR_ENCRYPTION)
        // Remote force-logout (account-empty script, scripts/account1-empty-and-open.bat): if the account's
        // server-side `account_logout` marker advanced past the baseline this device recorded at login, drop the
        // session locally and push NOTHING — otherwise a still-running device would re-seed the snapshot the
        // empty just deleted. `null` baseline = unknown (pre-feature / failed login fetch), which still logs out
        // if a marker exists; `0` = seen with no marker at login. See docs/invariants/sync-and-accounts.md "Account scripts".
        val m = meta()
        val base = rowBase(m)
        val now = clock()
        // A cursor older than the tombstones the server still keeps cannot be trusted to have seen every deletion.
        val full = base.entityCursor > 0 && now - base.pulledAtMillis > FULL_PULL_AFTER_MILLIS
        val read =
            readAccount(session, m.deviceId, if (full) 0L else base.entityCursor, full, base.historyCursor, sessionsOf = session.userId)
        if (isLoggedOutBy(read.logoutAt)) {
            Diagnostics.log("remote force-logout detected — signing out, pushing nothing")
            signOut()
            return
        }
        // Before the rows: their push is what calls the other devices, which then read everything at once.
        syncActiveSessions(session, read)
        rowReconcile(session, read, full, now)
        reconciledAccount = session.userId
    }

    /**
     * What a reconcile reads of the account, in one request where a page holds it (`docs/invariants/server-quota.md`): the
     * logout marker, the entity rows after [entitiesSince], the units after [historySince], and, given [sessionsOf] (the
     * account), the other devices' sessions. Its values are still sealed.
     */
    private suspend fun readAccount(
        session: SupabaseSession,
        me: String,
        entitiesSince: Long,
        full: Boolean,
        historySince: Long,
        sessionsOf: String? = null,
    ): AccountPull {
        val takesUnits = ownHistory != null && mergePeerHistory != null
        val sessionCursor = pulledSessionsRevision?.takeIf { it.first == sessionsOf }?.second
        val store = activeSessionStore?.takeIf { sessionsOf != null }
        val from = if (store == null || sessionCursor != null) null else runCatching { sessionHorizon(appSessions(store)) }.getOrNull()
        val first =
            withAuth(session) {
                client.pullAccount(it, me, entitiesSince, full, historySince.takeIf { takesUnits }, sessionCursor.takeIf { store != null }, from, ::isLoggedOutBy)
            }
        var last = first
        val entities = ArrayList(first.entities)
        val units = ArrayList(first.units)
        // The units again with each page of rows: those of a row read now may have been written since the page before.
        while (last.more) {
            last = withAuth(session) { client.pullAccount(it, me, last.entityRevision, full, last.unitRevision) }
            entities += last.entities
            units += last.units
        }
        return AccountPull(first.logoutAt, entities, last.entityRevision, units, last.unitRevision, first.sessions, first.sessionRevision)
    }

    // How far back the per-row active-session merge reaches — the same 168 h horizon the Inactivity bands /
    // "the calendar the user can change" use. Anchored on the newest LOCAL row (not the wall clock) so a
    // debug sim clock that leaped far ahead still syncs the window around what this device actually wrote.
    private companion object {
        const val ACTIVE_SESSION_SYNC_HORIZON_MILLIS: Long = 168L * 60 * 60 * 1_000

        /** Rows per write request. */
        const val WRITE_BATCH: Int = 200

        /** How many times one reconcile sends its rows where another device keeps writing first; the next one goes on. */
        const val PUSH_TRIES: Int = 8

        /** What a History Unit deleted for good and not told yet is called among the dates of [SyncMeta.rowEditedAt]: this, its category, `/`, its number. */
        const val DROPPED_UNIT: String = "history_unit/"

        const val DAY_MILLIS: Long = 24L * 60 * 60 * 1_000

        /**
         * A device that last pulled longer ago than this reads the account's live rows in full: the server deletes a
         * tombstone a week after it was written (`purge_scheduler_tombstones`), so an incremental pull could miss a
         * deletion. A day short of that week, for clock skew and a purge running late.
         */
        const val FULL_PULL_AFTER_MILLIS: Long = 6L * 24 * 60 * 60 * 1_000
    }

    // The own rows this process has pushed, per start, for the account it wrote them to: a row pushed as it is now is not
    // sent again (`docs/invariants/server-quota.md`). Per ROW, not the whole list: the session in progress grows every
    // minute, so comparing lists re-sent all ~120 rows at every reconcile (seen live 2026-11-22). Empty at launch, so a
    // launch's first reconcile sends every row once and the server is never missing one.
    private var pushedSessions: Pair<String, Map<Pair<String, Long>, org.example.project.scheduler.persistence.ActiveSessionRecord>>? = null

    /** What this process knows of its own "user actions" on the server, for the account [userId]: the last row's start, and when the old ones were last deleted. */
    private class SentActions(val userId: String, val throughMillis: Long, val purgedAtMillis: Long)

    private var sentActions: SentActions? = null

    /**
     * This device's "user actions" to the account ([org.example.project.scheduler.domain.UserActions]): each closed row
     * once — never again at a launch, the server being asked for the last one it has — and the server's kept a week.
     */
    private suspend fun pushUserActions(session: SupabaseSession, store: ActiveSessionStore, ownId: String, log: List<org.example.project.scheduler.persistence.DeviceAccountEntry>) {
        val association = org.example.project.scheduler.domain.DeviceAssociation
        val actionsId = association.actionsDeviceId(ownId)
        val now = clock()
        val floor = now - org.example.project.scheduler.domain.UserActions.SERVER_KEPT_MILLIS
        val known = sentActions?.takeIf { it.userId == session.userId }
        val closed =
            association.ownRowsFor(store.loadUserActionRows(maxOf(floor, known?.throughMillis ?: floor)).filter { it.deviceId == actionsId }, ownId, log, session.userId)
                .filter { org.example.project.scheduler.domain.UserActions.isClosed(it.startMillis, now) }
        if (closed.isEmpty()) return
        val through = known?.throughMillis ?: withAuth(session) { client.lastUserActionRowStart(it, actionsId) } ?: Long.MIN_VALUE
        val purge = known == null || now - known.purgedAtMillis > DAY_MILLIS
        val rows = closed.filter { it.startMillis > through }.sortedBy { it.startMillis }
        rows.chunked(WRITE_BATCH).forEach { batch -> withAuth(session) { client.upsertActiveSessions(it, batch) } }
        if (purge) withAuth(session) { client.deleteUserActionRows(it, actionsId, floor) }
        sentActions = SentActions(session.userId, rows.lastOrNull()?.startMillis ?: through, if (purge) now else known!!.purgedAtMillis)
    }

    // The highest session revision this process has pulled, for the account it read it from: the next pull asks only for
    // rows written after it (migration 20261122000000). Empty at launch, so a launch's first reconcile reads the whole
    // horizon once — what the device may have missed while it was not running.
    private var pulledSessionsRevision: Pair<String, Long>? = null

    private fun appSessions(store: ActiveSessionStore) =
        store.loadActiveSessions().filterNot { org.example.project.scheduler.domain.DeviceAssociation.isActions(it.deviceId) }

    private fun sessionHorizon(sessions: List<org.example.project.scheduler.persistence.ActiveSessionRecord>): Long =
        (sessions.maxOfOrNull { it.endMillis } ?: 0L) - ACTIVE_SESSION_SYNC_HORIZON_MILLIS

    /** Sends this device's sessions, and takes in the other devices' as this reconcile [read] them. */
    private suspend fun syncActiveSessions(session: SupabaseSession, read: AccountPull) {
        val store = activeSessionStore ?: return
        runCatching {
            val all = appSessions(store)
            val since = sessionHorizon(all)
            val ownId = meta().deviceId
            // Only rows recorded under this install's real device id are ours to push: rows written while
            // signed out ("local") or by the retired remote-activity adoption never leave the device. Its app sessions and
            // the unlocks its OS recorded go to this account only where the device was associated with it
            // (`docs/scheduler/scheduler requirements.md`, DeviceAssociation): never what it did under another account.
            val log = runCatching { (metaStore as? org.example.project.scheduler.persistence.DeviceAccountLogStore)?.loadDeviceAccountLog() }
                .getOrNull().orEmpty()
            val own =
                org.example.project.scheduler.domain.DeviceAssociation.ownRowsFor(all, ownId, log, session.userId)
                    .filter { it.endMillis >= since }
            val pushed = pushedSessions?.takeIf { it.first == session.userId }?.second.orEmpty()
            val changed = own.filter { pushed[it.deviceId to it.startMillis] != it }
            if (changed.isNotEmpty()) {
                withAuth(session) { client.upsertActiveSessions(it, changed) }
                pushedSessions = session.userId to (pushed + changed.associateBy { it.deviceId to it.startMillis })
            }
            pushUserActions(session, store, ownId, log)
            // The server leaves this device's own rows out (`server-quota.md`: egress): it holds them already, and
            // read back they were only thrown away here.
            val cursor = pulledSessionsRevision?.takeIf { it.first == session.userId }?.second
            val sealed = checkNotNull(read.sessions) { "the other devices' were not read" }
            val peers = client.openSessions(sealed).filter { org.example.project.scheduler.domain.DeviceAssociation.deviceOf(it.deviceId) != ownId }
            // A first pull for this account (a launch, a switch) reads its whole horizon: the peers' rows another account
            // left here are not this account's devices, so they go before it lands.
            if (cursor == null) store.deleteActiveSessionsExceptDevice(ownId)
            pulledSessionsRevision = session.userId to read.sessionRevision
            store.saveActiveSessions(peers)
            Diagnostics.log("reconcile: active sessions pushed=${changed.size}, pulled=${peers.size} (since=$since)")
        }.onFailure { Diagnostics.log("reconcile: active-session merge failed (${it.message}); rows ride the next sync") }
    }

    // ---- Sync by rows (docs/invariants/sync-and-accounts.md § Sync by rows, migration 20260917000000) ----------

    /**
     * What this device knows of the account's rows, kept in `account_sync.base_payload`: the payload the server's
     * entity rows spell out as of [entityCursor] (the common ancestor of a three-way merge), the highest history
     * revision pulled, and the newest unit change pushed. A base written by the whole-document sync decodes to the
     * default — no ancestor — so the first reconcile after the upgrade uploads the account's rows.
     */
    @kotlinx.serialization.Serializable
    private data class RowBase(
        val rows: String = "{}",
        val entityCursor: Long = 0,
        val historyCursor: Long = 0,
        val historyPushedAt: Long = 0,
        /** When this device last pulled the entity rows (wall clock). */
        val pulledAtMillis: Long = 0,
        /**
         * The rows of a push that has not been acknowledged yet, as `[kind, id]`: its answer may have been lost after
         * the server applied it, so the next reconcile writes each of them again as this device then holds it.
         */
        val pending: List<List<String>> = emptyList(),
        /**
         * The server's row standing for the history it forgot ([ForgottenRows]), as last pulled — never part of the
         * state. Absent from a base written before 2026-11-03: nothing forgotten.
         */
        val forgotten: String? = null,
        /**
         * Whether this device has written every row of the account sealed ([E2ee]) since it got the key. False in a base
         * written before end-to-end encryption: the next reconcile re-sends everything ([rowReconcile]).
         */
        val sealed: Boolean = false,
        /**
         * What THIS device forgot of the account's history at its own memory limit ([DeviceForgetting]), as a
         * [ForgottenRows.Marker] — local, never sent. A pull does not bring those rows back ([rowReconcile]). Absent from a
         * base written before 2026-12-07: nothing forgotten.
         */
        val deviceForgotten: String? = null,
        /** When this device last forgot ([deviceForgotten]), on the server's clock: a row edited after it comes back. */
        val deviceForgottenAt: Long = 0L,
    )

    /**
     * `server-quota.md` § *Near the limit, the server forgets*: *"A device's own limit forgets on its own side the same
     * way."* This device forgets [plan]'s rows: the base forgets them in the same step, so the next reconcile sends no
     * tombstone for them (they are not deleted, only not kept here), and [apply] takes them out of the local state —
     * both under the reconcile's lock, so no reconcile sees one without the other.
     */
    suspend fun forgetLocally(plan: DeviceForgetting.Plan, apply: () -> Unit) {
        mutex.withLock {
            val m = meta()
            val base = rowBase(m)
            val before = ForgottenRows.marker(base.deviceForgotten)
            val marker =
                ForgottenRows.Marker(
                    untilMillis = maxOf(before?.untilMillis ?: 0L, plan.untilMillis),
                    rows = (before?.rows ?: 0L) + plan.keys.size,
                    bytes = (before?.bytes ?: 0L) + plan.bytes,
                )
            val kept = EntityRows.split(base.rows).filterKeys { it !in plan.keys }
            val dates = rowEditedAt(m)
            for (key in plan.keys) dates.remove(dateKey(key))
            setMeta(
                m.copy(
                    baseSnapshot =
                        encodeBase(
                            base.copy(
                                rows = EntityRows.join(kept),
                                // A push whose answer was lost writes its rows again as this device holds them: a row
                                // forgotten here would go as a tombstone.
                                pending = base.pending.filterNot { EntityRows.Key(it[0], it[1]) in plan.keys },
                                deviceForgotten = json.encodeToString(ForgottenRows.Marker.serializer(), marker),
                                deviceForgottenAt = clock() + client.serverClockOffsetMillis,
                            ),
                        ),
                    rowEditedAt = encodeDates(dates),
                ),
            )
            apply()
            // What the forget took out is no edit of this device's.
            notedRows = localSnapshot?.let { rowHashes(it().statePayload) }
        }
    }

    /** How far the server's clock, by which every device of the account dates its edits, is from this device's, as far as it knows. */
    val serverClockOffsetMillis: Long get() = client.serverClockOffsetMillis

    /** The instant this device last edited the row [key], where it knows one — what [DeviceForgetting] dates it by. */
    fun editedAtOf(key: EntityRows.Key): Long? = rowEditedAt(meta())[dateKey(key)]

    /** The history the server forgot for this account, as last pulled ([ForgottenRows]); null when nothing was. */
    private val _forgotten = kotlinx.coroutines.flow.MutableStateFlow<ForgottenRows.Marker?>(null)
    val forgotten: kotlinx.coroutines.flow.StateFlow<ForgottenRows.Marker?> = _forgotten

    private fun rowBase(m: SyncMeta): RowBase =
        m.baseSnapshot?.let { text -> runCatching { json.decodeFromString<RowBase>(text) }.getOrNull() } ?: RowBase()

    private fun encodeBase(base: RowBase): String = json.encodeToString(RowBase.serializer(), base)

    private fun localAccount(): PersistedSnapshot = checkNotNull(localSnapshot) { "SchedulerSyncEngine.bind() not called" }()

    /** The owner's units, per category, and the sink for the units another device has. Wired by the ViewModel. */
    private var ownHistory: (() -> Map<String, List<org.example.project.scheduler.state.HistoryUnit>>)? = null
    private var mergePeerHistory: ((Map<String, List<org.example.project.scheduler.state.HistoryUnit>>, Map<String, Set<Pair<String, Long>>>) -> Unit)? = null

    /**
     * `docs/invariants/persistence.md` § *One history, per-device undo*: wire the history half of the sync — [own]
     * reads every unit per category name, [mergePeer] takes the units another device has (and the redo branches it
     * dropped) into the local history.
     */
    fun bindHistory(
        own: () -> Map<String, List<org.example.project.scheduler.state.HistoryUnit>>,
        mergePeer: (Map<String, List<org.example.project.scheduler.state.HistoryUnit>>, Map<String, Set<Pair<String, Long>>>) -> Unit,
    ) {
        ownHistory = own
        mergePeerHistory = mergePeer
        notedUnits = ownUnits()
    }

    /**
     * One reconcile by rows:
     *
     * 0. **Pull** ([read], one request: `docs/invariants/server-quota.md`): the entity rows and the units another device wrote
     *    since the cursors.
     * 1. **History**: push this device's units changed since the last push, and mark dropped those a new one deleted for good.
     * 2. **Merge** the entity rows read. When there are any, the account's state is
     *    the base with them applied; a device with no edits of its own takes it as is, one with edits MERGES
     *    (`SnapshotMerge` — the same three-way rules the document sync had).
     * 3. **Push** every entity row that differs from what the server now holds, and a tombstone for every one the
     *    device no longer has. An edit therefore writes the rows it touched, and nothing else. The server refuses them
     *    where another device's landed since the pull ([UnseenRowsException]): two devices that sync in the same instant
     *    would each write over what it never read. Then it pulls again, and 2 and 3 are done again on what the account now is.
     * 4. **History**: take in the units read.
     *
     * The units are sent before the rows and read with them (one snapshot of the server's) or after them, so of every row read
     * here the edits it comes from are known: the history is never behind the state it says how to read ([org.example.project.scheduler.state.EditsStillMade.readAgain]).
     *
     * Every write is an idempotent upsert keyed by the entity (or the unit), and a pull never returns this device's
     * own rows, so a push whose answer was lost is simply written again — the lost-acknowledgement repair the
     * document sync needed has nothing left to repair.
     */
    private suspend fun rowReconcile(session: SupabaseSession, read: AccountPull, full: Boolean, now: Long) {
        val m = meta()
        val me = m.deviceId
        var base = rowBase(m)
        // `docs/invariants/sync-and-accounts.md` § *End-to-end encryption*: a device that synced before encryption writes
        // every row and every own History Unit again, sealed, over what it left in clear. A device new to the account
        // has written nothing; it rewrites only the rows it pulls in clear (another device's, not yet moved).
        val reseal = !base.sealed && base.entityCursor > 0
        if (reseal) base = base.copy(historyPushedAt = 0L)
        if (_forgotten.value == null) _forgotten.value = ForgottenRows.marker(base.forgotten)

        // The history first. A failure there does not keep the rows from being sent, nor leave this device believing it still owes
        // every one of them (2026-11-21: a history batch refused by the server re-sent the whole account at every retry, one every
        // three seconds): it is told once they are. `historyPushedAt` keeps what the history still owes.
        var unsent: Exception? = null
        suspend fun sendUnits() {
            try {
                base = pushHistory(session, me, base)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                unsent = e
            }
        }
        sendUnits()

        var refused = 0
        val units = ArrayList(read.units)
        var unitRevision = read.unitRevision ?: base.historyCursor

        /** Steps 2 and 3, of what was just [read]: the entity rows of this device once they are the server's; null where the server refused them. */
        suspend fun exchanged(read: AccountPull, full: Boolean): Map<EntityRows.Key, String>? {
            val pulled = client.openEntities(read.entities)
            var cursor = read.entityRevision

            val baseRows = EntityRows.split(base.rows)
            var here = localAccount()
            var local = EntityRows.split(here.statePayload)
            var serverRows = baseRows
            if (full) cursor = maxOf(cursor, base.entityCursor)
            if (pulled.isNotEmpty() || full) {
                // A full read IS the server's rows; an incremental one is the base with what changed applied.
                val remoteRows = if (full) LinkedHashMap() else LinkedHashMap(baseRows)
                var forgotten = base.forgotten
                for (row in pulled) {
                    val key = EntityRows.Key(row.kind, row.entityId)
                    // The server's summary of what it forgot: kept apart, never state, so never pushed nor deleted here.
                    if (ForgottenRows.isMarker(key)) {
                        if (!row.deleted) forgotten = row.payload
                        continue
                    }
                    if (row.deleted || row.payload == null) remoteRows.remove(key) else remoteRows[key] = row.payload
                }
                // User rule 2026-11-03: what the server forgot is not deleted. A row this device knew on the server, missing
                // from a full read and covered by the summary, is still there as far as this device is concerned: kept, and
                // not sent back. (An incremental read never hears of it: the server forgets without a tombstone.)
                val marker = ForgottenRows.marker(forgotten)
                if (full && marker != null) {
                    for (key in ForgottenRows.coveredKeys(baseRows, marker)) {
                        if (key !in remoteRows) remoteRows[key] = baseRows.getValue(key)
                    }
                }
                _forgotten.value = marker
                // What THIS device forgot at its own limit ([forgetLocally]) is not taken back by a full read: a row it covers
                // that this device no longer holds, unchanged since the forget, stays out. An incremental read returns only
                // what another device changed since the last pull, so what it brings is newer than this device knew: kept,
                // as is a row a full read shows edited after the forget. (A peer's edit made between this device's last pull
                // and its forget, first heard of by a full read, stays forgotten here; the server keeps it.)
                val mine = ForgottenRows.marker(base.deviceForgotten)
                if (full && mine != null) {
                    val editedAt = HashMap<EntityRows.Key, Long?>()
                    for (row in pulled) editedAt[EntityRows.Key(row.kind, row.entityId)] = row.editedAt
                    for (key in ForgottenRows.coveredKeys(remoteRows, mine)) {
                        if (key in local || key in baseRows) continue
                        if ((editedAt[key] ?: Long.MIN_VALUE) <= base.deviceForgottenAt) remoteRows.remove(key)
                    }
                }
                base = base.copy(forgotten = forgotten)
                val remotePayload = EntityRows.join(remoteRows)
                // ADR 0018 stage 6: where both sides changed a row, the newer edit wins — each side's date, on the server's
                // clock; the same millisecond is settled by the rows themselves, which both devices compare the same way.
                var localDates = rowEditedAt(meta())
                val offset = client.serverClockOffsetMillis
                val remoteDates = HashMap<EntityRows.Key, EntityRow>()
                for (row in pulled) remoteDates[EntityRows.Key(row.kind, row.entityId)] = row
                val newer =
                    object : RowNewer {
                        override fun localNewer(kind: String, id: String): Boolean? {
                            val mine = writtenAt(kind, id, onThisDevice = true)
                            val at = writtenAt(kind, id, onThisDevice = false)
                            return when {
                                mine == null || at == null -> null
                                mine != at -> mine > at
                                else -> local[EntityRows.Key(kind, id)].orEmpty() > remoteDates[EntityRows.Key(kind, id)]?.payload.orEmpty()
                            }
                        }

                        override fun writtenAt(kind: String, id: String, onThisDevice: Boolean): Long? =
                            if (onThisDevice) localDates["$kind/$id"]?.plus(offset) else remoteDates[EntityRows.Key(kind, id)]?.editedAt
                    }
                while (true) {
                    val merged =
                        if (local == baseRows || baseRows.isEmpty() && !m.dirty) remotePayload
                        else SnapshotMerge.merge(snapshotOf(base.rows), snapshotOf(EntityRows.join(local)), snapshotOf(remotePayload), newer, now)?.statePayload
                            ?: remotePayload
                    if (EntityRows.split(merged) == local) break
                    val taken = applyRemote?.invoke(snapshotOf(merged), here) != false
                    // What the pull brought is no edit of this device's.
                    if (taken) notedRows = rowHashes(merged)
                    here = localAccount()
                    local = EntityRows.split(here.statePayload)
                    if (taken) {
                        notedRows = local.mapValues { it.value.hashCode() }
                        _remoteApplied.tryEmit(Unit)
                        break
                    }
                    // An edit was made here meanwhile: it is merged too. (Each time round is one that was really made.)
                    localDates = rowEditedAt(meta())
                }
                serverRows = remoteRows
                base = base.copy(rows = remotePayload, entityCursor = cursor)
                Diagnostics.log("reconcile: pulled ${pulled.size} entity row(s) up to revision $cursor${if (full) " (full read)" else ""}")
            }

            val inClear = pulled.filter { !it.sealed && !it.deleted && it.payload != null }.mapTo(HashSet()) { EntityRows.Key(it.kind, it.entityId) }
            val changed = LinkedHashMap<EntityRows.Key, String?>()
            for ((key, value) in local) if (reseal || key in inClear || serverRows[key] != value) changed[key] = value
            for (key in serverRows.keys) if (key !in local) changed[key] = null
            // A push whose answer never came may still have landed: whatever it wrote is written again, as it is now.
            for (pending in base.pending) {
                val key = EntityRows.Key(pending[0], pending[1])
                if (key !in changed) changed[key] = local[key]
            }
            if (changed.isNotEmpty()) {
                // (the unit of an edit made meanwhile goes before its rows too; nothing is asked of the server where there is none)
                if (unsent == null) sendUnits()
                // Recorded BEFORE the request: if its answer is lost, the next reconcile knows what it may have written.
                val pending = changed.keys.map { listOf(it.kind, it.id) }
                setMeta(meta().copy(baseSnapshot = encodeBase(base.copy(pending = pending))))
                val dates = rowEditedAt(meta())
                val offset = client.serverClockOffsetMillis
                val writes = changed.map { (key, value) -> EntityWrite(key.kind, key.id, value, dates[dateKey(key)]?.plus(offset)) }
                val onServer = LinkedHashMap(serverRows)
                try {
                    for (batch in writes.chunked(WRITE_BATCH)) {
                        withAuth(session) { client.upsertEntities(it, me, batch, seenRevision = cursor) }
                        for (row in batch) EntityRows.Key(row.kind, row.entityId).let { if (row.payload == null) onServer.remove(it) else onServer[it] = row.payload }
                    }
                } catch (e: UnseenRowsException) {
                    if (++refused >= PUSH_TRIES) throw e
                    Diagnostics.log("reconcile: another device wrote first, its rows are read before this one's are sent")
                    // (those of the batches before this one are there: another device may already have built on them)
                    base = base.copy(rows = EntityRows.join(onServer), entityCursor = cursor, pulledAtMillis = now)
                    return null
                }
                Diagnostics.log("reconcile: pushed ${writes.size} entity row(s)")
            }
            return local
        }
        var local = exchanged(read, full)
        while (local == null) {
            val again = readAccount(session, me, base.entityCursor, full = false, historySince = unitRevision)
            units += again.units
            unitRevision = again.unitRevision ?: unitRevision
            local = exchanged(again, full = false)
        }
        base = base.copy(rows = EntityRows.join(local), pulledAtMillis = now, pending = emptyList(), sealed = true)
        // The dates went with their rows; an edit made since this reconcile began keeps its own.
        val kept = rowEditedAt(meta()).filter { (key, at) -> at > now || key.startsWith(DROPPED_UNIT) }
        setMeta(meta().copy(rowEditedAt = encodeDates(kept)))
        setMeta(meta().copy(lastKnownRevision = base.entityCursor, dirty = false, baseSnapshot = encodeBase(base)))

        unsent?.let { throw it }
        takeHistory(units)
        base = base.copy(historyCursor = unitRevision)
        if (reseal) Diagnostics.log("reconcile: the account's rows are now all end-to-end encrypted on the server")
        setMeta(meta().copy(lastKnownRevision = base.entityCursor, dirty = false, baseSnapshot = encodeBase(base)))
    }

    private fun snapshotOf(payload: String) = PersistedSnapshot(payload, emptyList(), emptyList())

    private suspend fun pushHistory(session: SupabaseSession, me: String, start: RowBase): RowBase {
        val own = ownHistory ?: return start
        var base = start
        val units = own()
        val changed =
            units.flatMap { (category, list) ->
                // A unit that is this device's view alone (a Search bar's keystroke) never leaves it ([Delta.synced]).
                list.filter { it.ownedBy(me) && it.changedAtMillis > base.historyPushedAt && it.delta.synced }.map { category to it }
            }
        if (changed.isNotEmpty()) {
            val rows =
                changed.map { (category, unit) ->
                    HistoryUnitRow(
                        deviceId = me,
                        category = category,
                        deviceSeq = unit.deviceSeq,
                        timeMillis = unit.timeMillis,
                        chronoId = unit.chronoId,
                        tainted = unit.debugTainted,
                        undone = unit.undone,
                        window = unit.windowColumn(),
                        delta = org.example.project.scheduler.persistence.SchedulerStateCodec.encodeUnitForAccount(unit),
                    )
                }
            for (batch in rows.chunked(WRITE_BATCH)) withAuth(session) { client.upsertHistoryUnits(it, batch) }
            // Recorded as soon as the units are up, BEFORE the redo branches are marked: a failure there must not
            // send every unit again at the next reconcile (live 2026-11-22, 3 110 units re-sent every six seconds).
            base = base.copy(historyPushedAt = changed.maxOf { it.second.changedAtMillis })
            setMeta(meta().copy(baseSnapshot = encodeBase(base)))
            Diagnostics.log("reconcile: pushed ${rows.size} history unit(s)")
        }
        // The units a new one deleted for good (user rule 2026-11-22), noted as the local history lost them ([droppedUnits]):
        // those sent before, whether or not their undo was — the others would go on reading them as edits still made. (Those lost
        // to one that changed nothing synced are noted here.)
        val noted = rowEditedAt(dated(meta(), droppedUnits())).keys.filter { it.startsWith(DROPPED_UNIT) }
        if (noted.isNotEmpty()) {
            val held = units.flatMap { (category, list) -> list.filter { it.ownedBy(me) }.map { category to it.deviceSeq } }.toSet()
            val gone =
                noted.map { it.removePrefix(DROPPED_UNIT) }.map { it.substringBeforeLast('/') to it.substringAfterLast('/').toLong() }
                    .filter { it !in held && org.example.project.scheduler.state.SchedulerReducer.timeOfDeviceSeq(it.second) <= start.historyPushedAt }
                    .groupBy({ it.first }, { it.second })
            for ((category, seqs) in gone) withAuth(session) { client.dropHistoryUnits(it, me, category, seqs) }
            setMeta(meta().copy(rowEditedAt = encodeDates(rowEditedAt(meta()) - noted.toSet())))
        }

        return base
    }

    /** Takes the other devices' units, as read, into the local history. */
    private suspend fun takeHistory(units: List<HistoryUnitRow>) {
        val merge = mergePeerHistory?.takeIf { ownHistory != null } ?: return
        val peers = HashMap<String, MutableList<org.example.project.scheduler.state.HistoryUnit>>()
        val dropped = HashMap<String, MutableSet<Pair<String, Long>>>()
        for (row in units) {
            if (row.dropped) {
                dropped.getOrPut(row.category) { HashSet() } += row.deviceId to row.deviceSeq
                continue
            }
            org.example.project.scheduler.persistence.SchedulerStateCodec.decodeUnit(
                row.timeMillis, row.chronoId, row.tainted, row.window, row.deviceId, row.deviceSeq, row.undone, client.openHistoryUnit(row).delta,
            )?.let { peers.getOrPut(row.category) { ArrayList() } += it }
        }
        if (peers.isNotEmpty() || dropped.isNotEmpty()) {
            merge(peers, dropped)
            Diagnostics.log("reconcile: pulled ${peers.values.sumOf { it.size }} history unit(s), ${dropped.values.sumOf { it.size }} dropped")
        }
    }

    private fun persistSession(s: SupabaseSession, email: String?) =
        setMeta(meta().copy(accessToken = s.accessToken, refreshToken = s.refreshToken, userId = s.userId, email = email))

    /**
     * Records the account's current `account_logout.logout_at` (epoch millis) as this login's baseline so a
     * LATER server-side force-logout signs this device out but this fresh login itself does not. On a successful
     * fetch the marker (or `0` when none exists) is stored; on a transport failure the baseline is left `null`
     * (unknown) — the fetch shares the moment of a just-succeeded sign-in, so this is rare.
     */
    private suspend fun recordLogoutBaseline(s: SupabaseSession) {
        val fetched = runCatching { withAuth(s) { client.fetchLogoutAt(it) } }
        if (fetched.isSuccess) setMeta(meta().copy(acknowledgedLogoutAtMillis = fetched.getOrNull() ?: 0L))
    }

    /**
     * True when the account's server-side logout marker has advanced past this session's login baseline.
     * `null` (no row, or a marker that could not be read: [RemoteSnapshotClient.pullAccount]) means no logout.
     */
    private fun isLoggedOutBy(logoutAt: Long?): Boolean {
        if (logoutAt == null) return false
        val baseline = meta().acknowledgedLogoutAtMillis
        return baseline == null || logoutAt > baseline
    }

    private fun setMeta(m: SyncMeta) = metaStore.saveSyncMeta(m)

    /** An account with credentials is active and this device has no key for it: only a sign-in with the password opens it. */
    val needsPasswordForKey: Boolean get() = meta().let { it.userId != null && it.email != null && it.contentKey == null }

    /** The active account's content key ([E2ee]) on this device, or null — what the peer channel seals with. */
    val contentKey: E2ee.ContentKey? get() = client.contentKey

    /**
     * Puts the active account's content key ([E2ee]) in the client, and says whether there is one. A guest that has
     * none (an install from before end-to-end encryption) makes it here: its key never leaves the device. An account
     * with credentials that has none must be signed in to again — only the password opens the key the server holds —
     * and until then nothing of its content is sent or read.
     */
    private fun keyReady(): Boolean {
        val m = meta()
        if (m.userId == null) return false
        val stored = m.contentKey
        if (stored != null) {
            if (client.contentKey?.encoded() != stored) client.contentKey = E2ee.ContentKey.decoded(stored)
            return true
        }
        if (m.email == null) {
            val key = E2ee.ContentKey.random()
            setMeta(m.copy(contentKey = key.encoded()))
            client.contentKey = key
            return true
        }
        client.contentKey = null
        return false
    }

    /**
     * Runs [block] with the current bearer token, transparently refreshing once on a 401 (the access token
     * expired). A failed refresh propagates so [reconcile] surfaces it as an error and keeps local state.
     */
    private suspend fun <T> withAuth(session: SupabaseSession, block: suspend (SupabaseSession) -> T): T =
        try {
            block(session)
        } catch (e: SupabaseException) {
            if (e.status != 401) throw e
            block(refreshSession(session))
        }

    // Serializes token refreshes independently of [mutex]: reconcile runs under [mutex], but presence/gap/cue
    // calls run off it, so two of them can hit an expired access token at the same tick.
    private val refreshMutex = Mutex()

    /**
     * Exchanges an expired [stale] session for a fresh one. Supabase rotates refresh tokens on every use and
     * rejects the previous one with `400 refresh token not found`, so two concurrent 401s must not each spend
     * the same token. This serializes refreshes and, if another caller — or another process sharing this
     * account's local DB — already rotated the token (the persisted refresh token no longer matches [stale]),
     * adopts the persisted session instead of refreshing again with the already-consumed token.
     */
    private suspend fun refreshSession(stale: SupabaseSession): SupabaseSession =
        refreshMutex.withLock {
            val persisted = metaStore.loadSyncMeta()
            if (persisted?.refreshToken != null && persisted.accessToken != null && persisted.userId != null &&
                persisted.refreshToken != stale.refreshToken
            ) {
                return@withLock SupabaseSession(persisted.accessToken, persisted.refreshToken, persisted.userId)
                    .also { session = it }
            }
            val refreshed = client.refresh(stale.refreshToken)
            session = refreshed
            setMeta(meta().copy(accessToken = refreshed.accessToken, refreshToken = refreshed.refreshToken))
            refreshed
        }

    // ---- PRD §15 pause-end cue delivery (PauseCueGateway) ----
    //
    // These run outside [mutex] (the reconcile lock): each is an independent, best-effort per-row side channel,
    // never blocking — or blocked by — a whole-document snapshot reconcile. The device writes its activity
    // heartbeat (~10 s while active) and a phone registers its push token + claims the account's last phone so
    // the Edge push can reach it. (The old presence / sleep-gap / derived-pause / next-cue-instant channels and
    // the Realtime-presence listener are retired; the `tick_pause_cues()` cron reads the device_heartbeat table.)

    override val signedIn: Boolean get() = cueSession() != null

    /**
     * Read once: the id is allocated once and nothing rewrites it while the process runs, and [meta] reads the
     * whole account row (its `base_payload` snapshot included) — asked per stored session at start-up, that pegged
     * the UI thread for minutes before the first frame on account 3 (2026-09-30).
     */
    override val deviceId: String by lazy { meta().deviceId }

    override val realtimeUrl: String get() = client.config.realtimeUrl
    override val realtimeApiKey: String get() = client.config.anonKey

    override fun realtimeAuth(): Pair<String, String>? = syncSession()?.let { it.userId to it.accessToken }

    override suspend fun refreshRealtimeAuth() {
        val current = syncSession() ?: return
        // Uses the same serialized refresh as [withAuth] (adopts a token another caller already rotated), so
        // the single-use refresh token is never double-spent against a concurrent reconcile.
        runCatching { refreshSession(current) }
    }

    override suspend fun claimLastPhone() {
        val current = cueSession() ?: return
        runCatching { withAuth(current) { client.claimLastPhone(it, meta().deviceId) } }
    }

    override suspend fun registerPushToken(kind: String, platform: String, token: String) {
        val current = cueSession() ?: run {
            Diagnostics.log("push token NOT registered ($platform): signed out")
            return
        }
        runCatching { withAuth(current) { client.upsertPushToken(it, meta().deviceId, kind, platform, token) } }
            .onSuccess { Diagnostics.log("push token registered with backend ($platform, ${token.take(12)}…)") }
            .onFailure { Diagnostics.log("push token registration FAILED ($platform): ${it.message}") }
    }

    override suspend fun publishAccountState(sleeping: Boolean, wakeAtMillis: Long?) {
        val current = cueSession() ?: return
        runCatching { withAuth(current) { client.upsertAccountState(it, sleeping, wakeAtMillis) } }
    }

    override suspend fun publishPresence(state: PresenceState): Int? {
        val current = cueSession() ?: return null
        return runCatching {
            withAuth(current) { client.publishPresence(session = it, deviceId = meta().deviceId) }
        }.getOrNull()
    }

    // Unlike the beat, this one RETHROWS: it is written only on a change, so nothing re-sends it on its own and
    // the publisher's retry loop is what keeps the server's copy from going stale. A signed-out device drops it
    // (there is no account to write for; the next change after sign-in republishes).
    override suspend fun publishNextBreak(state: NextBreakState) {
        val current = cueSession() ?: return
        withAuth(current) {
            client.publishNextBreak(
                session = it,
                fiveMinDueMs = state.fiveMinDueMillis,
                fifteenMinDueMs = state.fifteenMinDueMillis,
            )
        }
    }

    override suspend fun publishBreakLength(lengthMillis: Long?) {
        val current = cueSession() ?: return
        withAuth(current) { client.upsertBreakLength(it, lengthMillis) }
    }

    override suspend fun notifyScreenOff() {
        val current = cueSession() ?: return
        runCatching { withAuth(current) { client.notifyScreenOff(it, meta().deviceId) } }
            .onSuccess { Diagnostics.log("screen off reported to pause-cue function") }
            .onFailure { Diagnostics.log("screen-off report FAILED: ${it.message}") }
    }

    /** What [syncClaudeLogs] did, for [account]: the ids it pushed, the rows it pulled, the cursor they bring it to. */
    data class ClaudeLogSync(val account: String, val pushed: Set<String>, val pulled: List<ClaudeLogRow>, val cursor: Long)

    /**
     * User rule 2026-10-19: **the Claude Code logs the account keeps** (`claudelogs/ClaudeLogArchive`). Sends [batches]
     * (this device's rows the server does not hold, newest that fit its bound, each batch one request), then pulls the
     * rows the other devices wrote after [cursor]. Asked when the logs are read — the page shown, Refresh — never by a
     * reconcile and never on a timer, so the logs cost nothing while nobody looks at them. Off [mutex] like the side
     * channels above. Null while signed out or offline; a failure keeps what was done before it.
     */
    open suspend fun syncClaudeLogs(batches: List<List<ClaudeLogRow>>, cursor: Long, pull: Boolean = true): ClaudeLogSync? {
        val current = syncSession() ?: return null
        if (!keyReady()) return null
        val me = deviceId
        val pushed = HashSet<String>()
        val pulled = ArrayList<ClaudeLogRow>()
        var at = cursor
        try {
            for (batch in batches) {
                withAuth(current) { client.insertClaudeLogs(it, me, batch) }
                batch.mapTo(pushed) { it.entryId }
            }
            while (pull) {
                val page = withAuth(current) { client.fetchClaudeLogs(it, me, at) }
                pulled += page
                if (page.isEmpty()) break
                at = page.maxOf { it.revision ?: at }
                if (page.size < RemoteSnapshotClient.PAGE) break
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Diagnostics.log("claude logs sync FAILED: ${e.message}")
        }
        if (pushed.isNotEmpty() || pulled.isNotEmpty()) Diagnostics.log("claude logs: pushed ${pushed.size}, pulled ${pulled.size}")
        return ClaudeLogSync(current.userId, pushed, pulled, at)
    }

    /**
     * The project's usage as the server measures it, or why it was not read (failures said in the log too): what the
     * Settings page's refresh button asks. Never called on a timer. Asked even while the device works offline (user
     * rule 2026-11-04): a press is the user asking, so the call, and the token refresh it may need, go out
     * [AskedByUser] — and nothing else does.
     */
    suspend fun fetchProjectUsage(nowMillis: Long): org.example.project.scheduler.domain.ProjectUsageAnswer {
        if (_serverChangePending.value) return org.example.project.scheduler.domain.ProjectUsageMiss.ServerChanged
        val current = session ?: return org.example.project.scheduler.domain.ProjectUsageMiss.SignedOut
        return runCatching { kotlinx.coroutines.withContext(AskedByUser) { withAuth(current) { client.fetchProjectUsage(it) } } }
            .fold(
                onSuccess = { (database, account) -> org.example.project.scheduler.domain.ProjectUsage(database, account, nowMillis) },
                onFailure = {
                    Diagnostics.log("project usage FAILED: ${it.message}")
                    // PostgREST answers 404 for a function the project does not have: the migration is not deployed.
                    if ((it as? SupabaseException)?.status == 404) org.example.project.scheduler.domain.ProjectUsageMiss.NotDeployed
                    else org.example.project.scheduler.domain.ProjectUsageMiss.Unreachable
                },
            )
    }

}
