package org.example.project.scheduler.ui

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.example.project.perf.Perf
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.persistence.PersistedSnapshot
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.DeviceUsageStore
import org.example.project.scheduler.sync.DeviceForgetting
import org.example.project.scheduler.persistence.SchedulerStore
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerRunEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.TaskTreeEntry
import org.example.project.scheduler.sync.AccountInfo
import org.example.project.scheduler.sync.PauseCueGateway
import org.example.project.scheduler.sync.RealtimeSnapshotSubscriber
import org.example.project.scheduler.sync.SchedulerPeerChannel
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SnapshotChangeSubscription
import org.example.project.scheduler.sync.StartupLogin
import org.example.project.scheduler.sync.SyncState
import org.example.project.scheduler.sync.startupLoginCredentials
import org.example.project.scheduler.sync.usernameToEmail

class TaskSchedulerViewModel(
    initial: SchedulerState = SchedulerState.empty(),
    private val store: SchedulerStore? = null,
    // Off the main thread: the debounced SQLite write is blocking IO. Injectable so tests can drive it
    // with a virtual-time test dispatcher.
    saveDispatcher: CoroutineDispatcher = Dispatchers.Default,
    // PRD §5 cross-device sync. Null = sync disabled (the default, so tests and offline-only builds are
    // unaffected). When present, local saves push (debounced) and the app pulls remote changes.
    private val syncEngine: SchedulerSyncEngine? = null,
    // Credentials for non-interactive launch (the per-account `/scripts`). Injectable so tests can drive
    // the auto-login path without the platform property/env/Intent plumbing.
    private val startupLogin: () -> StartupLogin? = { startupLoginCredentials() },
    // PRD §5 bidirectional sync — the remote→local auto-pull subscription. Injectable so tests can supply a
    // no-op/recording fake (a real one would open a WebSocket). Null → build the real [RealtimeSnapshotSubscriber]
    // when sync is enabled.
    snapshotSubscription: SnapshotChangeSubscription? = null,
) : ViewModel() {
    // Declared before every `init`: one starts collectors that [dispatch] from other threads while the constructor still
    // runs, and read before their initializer these were null (a dropped intent, 2026-12-11).
    private val _held = MutableStateFlow<HeldDisplay?>(null)
    val held: StateFlow<HeldDisplay?> = _held.asStateFlow()

    /** The intents [dispatch] was given while [held]; null outside a hold. */
    private val _queued = MutableStateFlow<List<SchedulerIntent>?>(null)

    /** The account whose data [state] is, as [watchAccountChanges] last loaded it. */
    @kotlin.concurrent.Volatile
    private var shownAccount: String? = syncEngine?.account?.value?.userId

    /** What the guest account held, on its way to the account signed in to; the store keeps it across a restart. */
    private val carryStore = store as? org.example.project.scheduler.persistence.DeviceDataCarryStore
    private val carry = MutableStateFlow(carryStore?.loadDeviceDataCarry())
    private val syncMetaStore = store as? org.example.project.scheduler.persistence.SyncMetaStore

    // `docs/invariants/persistence.md` § *One history, per-device undo*: every unit this device commits is stamped with
    // its sync device id — set BEFORE the state below is loaded, whose units the load claims for this device.
    init {
        syncEngine?.let { engine ->
            SchedulerReducer.deviceId = { engine.deviceId }
            SchedulerReducer.accountClockOffsetMillis = { engine.serverClockOffsetMillis }
        }
        // R86: the instantaneous scheduler's code run once while the account below is read from disk, so the first
        // calendar window drawn after the launch is not drawn by code still interpreted
        // ([org.example.project.scheduler.domain.InstantWarmUp]). Only for an app reading an account (a store).
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        if (store != null) org.example.project.scheduler.domain.InstantWarmUp.startOnce(kotlinx.coroutines.GlobalScope)
    }

    // PRD §5 Initialization: load from local persistence when present, otherwise start
    // from the empty DB (root → main).
    private val _state = MutableStateFlow(loadInitialState(store, initial))
    val state: StateFlow<SchedulerState> = _state.asStateFlow()

    /**
     * User rule 2026-12-09 (one md folder per account): the account partition [state] was loaded from — null while an
     * account switch replaces it, and where the store keeps no partitions. What reads [state] for one account (the md
     * folder) waits for it, so it never takes one account's state for another's.
     */
    private val _stateAccount = MutableStateFlow(partitionOf(store))
    val stateAccount: StateFlow<String?> = _stateAccount.asStateFlow()

    /**
     * PRD §6/§9: the History window's [org.example.project.scheduler.state.HistorySource.SchedulerEngine]
     * rows — one per run of the scheduler this session, newest last, carrying the set of rules the run read.
     *
     * **RAM-only and never persisted** (docs/invariants/persistence.md authoritative-vs-derived): the rules are a function of the
     * state, so storing them would persist something re-derivable — and a rolling tail of one line per
     * schedulable task would put hundreds of KB of text on the save path ADR 0007 exists to keep short. It
     * is capped at [SchedulerRunEntry.MAX_ENTRIES] and starts empty on every launch, exactly like the
     * per-session diagnostic it is.
     */
    private val _schedulerRuns = MutableStateFlow<List<SchedulerRunEntry>>(emptyList())
    val schedulerRuns: StateFlow<List<SchedulerRunEntry>> = _schedulerRuns.asStateFlow()

    /** PRD §5 sync status for an indicator; null when sync is disabled. */
    val syncState: StateFlow<SyncState>? = syncEngine?.state

    /**
     * PRD §5: the account this device is connected to — always one, a **guest** account (no credentials)
     * until the user signs in or gives it an email/password. Null when sync is disabled, or in the window
     * before the first guest account could be created. Drives the account chip/dialog.
     */
    val account: StateFlow<AccountInfo?>? = syncEngine?.account

    /**
     * Push-token / last-phone / device-heartbeat channel for the pg_cron pause-cue delivery: the device writes
     * its activity heartbeat (~10 s while active), and a phone registers its FCM/APNs token + claims the
     * account's last phone so the Edge push can reach it. Null when sync is disabled. (The old
     * presence/sleep-gap/derived-pause channels and the Realtime-presence listener are gone — the server's
     * `tick_pause_cues()` cron reads the `device_heartbeat` table; see docs/invariants/pause-cue.md.)
     */
    val pauseCue: PauseCueGateway? get() = syncEngine

    // PRD §5 Persistence: every change updates the in-memory state immediately; the SQLite DB is then
    // updated on a debounce so a burst of edits (e.g. typing a cell) collapses into one write instead
    // of one per keystroke.
    private val saveScope = CoroutineScope(SupervisorJob() + saveDispatcher)
    private var saveJob: Job? = null

    // True while there are state changes not yet written by the debounced save (so [flush] knows whether a
    // close-within-the-debounce-window left unpushed work to flag for the next launch's reconcile).
    private var savePending = false

    // True when at least one change in the current debounce window was authoritative (user-authored) and so
    // may push. A window of only schedule-advance ticks (which re-derive panels + bank auto records another
    // device recomputes) leaves this false, so the debounced flush pushes nothing. Sticky across the window so
    // a user edit followed within the debounce by an engine tick still pushes (the tick can't cancel its push).
    private var syncPending = false

    // docs/invariants/persistence.md reconstructibility rule: the authoritative projection ([SchedulerStateCodec.syncFingerprint])
    // last flagged for a server push. A state change whose fingerprint equals this carries no new
    // authoritative data — an engine-tick reschedule that only re-derived the auto/side/sleep panels — so it
    // must NOT mark state dirty or push (the "known deviation": an idle session was syncing once per tick).
    // Seeded from the loaded state so a launch that matches the server pushes nothing; refreshed on every
    // decided push and after a pulled remote snapshot (local then equals remote). Only tracked when sync is on.
    private var lastSyncedFingerprint: PersistedSnapshot? =
        if (syncEngine != null) SchedulerStateCodec.syncFingerprint(_state.value) else null

    // PRD §5 bidirectional sync — local→remote auto-push. An authoritative, fingerprint-changing edit emits
    // here (from [markDirtyIfAuthoritativeChanged]); a 500 ms debounce coalesces a burst of edits into a single
    // [SchedulerSyncEngine.reconcile] push. Only meaningful when sync is on; the manual Sync button ([syncNow])
    // remains as a fallback. `extraBufferCapacity = 1` so a `tryEmit` from the (conflated) edit path never drops.
    private val pushRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // PRD §5 bidirectional sync — remote→local auto-pull. While signed in this holds a Realtime `postgres_changes`
    // subscription on this account's `scheduler_head` row; a server-side change (a peer pushed) pokes
    // [syncNow], which pulls via the LWW reconcile (the `revision` guard drops this device's own echo). Null when
    // sync is disabled (tests / offline builds), so no WebSocket is opened. Kept for [onCleared] cleanup only via
    // [saveScope] cancellation — the subscriber's coroutines live on that scope.
    private val snapshotSubscriber: SnapshotChangeSubscription? =
        snapshotSubscription ?: syncEngine?.let { engine ->
            RealtimeSnapshotSubscriber(
                scope = saveScope,
                realtimeUrl = engine.realtimeUrl,
                apiKey = engine.realtimeApiKey,
                auth = { engine.realtimeAuth() },
                refreshAuth = { engine.refreshRealtimeAuth() },
                ownDeviceId = { engine.deviceId },
                onRemoteChange = { syncNow() },
                peerKey = { engine.contentKey },
            )
        }

    /**
     * `docs/invariants/scheduler.md` § *One device plans*: the account's private scheduler broadcast channel, riding
     * the same Realtime socket as the auto-pull. Null when sync is disabled or the subscription is a test fake —
     * the engine then plans every re-plan itself.
     */
    val schedulerPeers: SchedulerPeerChannel? get() = snapshotSubscriber as? SchedulerPeerChannel

    init {
        // PRD §6/§9: collect the scheduler's own runs. The reducer reduces plan intents on the plan
        // dispatcher as well as on the caller's thread ([dispatch] publishes by compare-and-set), so the
        // sink has to be safe off the main thread — `update` is.
        SchedulerReducer.recordSchedulerRun = { entry ->
            _schedulerRuns.update { runs -> (runs + entry).takeLast(SchedulerRunEntry.MAX_ENTRIES) }
        }
        syncEngine?.let { engine ->
            // History-window "Supabase usage" column (local-only diagnostic): record every Supabase HTTP call
            // the transport makes. Subscribed FIRST — before restoreSession/reconcile below drive the launch's
            // login/reconcile traffic — and the source flow replays, so those first calls are still captured.
            // Stamped on the same clock the History units use ([SchedulerReducer.clock]); non-syncing (never
            // pushes — see [syncsToServer]), so this never feeds back into more network usage.
            saveScope.launch {
                engine.supabaseUsage.collect { event ->
                    dispatch(
                        SchedulerIntent.RecordSupabaseUsage(
                            resource = event.resource,
                            operation = event.operation,
                            requestBytes = event.requestBytes,
                            responseBytes = event.responseBytes,
                            status = event.status,
                            timeMillis = SchedulerReducer.clock.nowMillis(),
                        ),
                    )
                }
            }
            // Break the engine<->ViewModel cycle: the engine reads/writes our state through these.
            // The PUSHED payload is the authoritative projection ([SchedulerStateCodec.syncFingerprint]),
            // not the full local snapshot: the regenerated auto/side/sleep panels and the per-device view
            // state are recomputed/kept locally by every device, so shipping them would only spend
            // bandwidth on data the puller discards or re-derives (docs/invariants/persistence.md reconstructibility rule).
            engine.bind(
                // An edit still within the save's debounce is flagged first: its rows are dated before they are merged or sent.
                localSnapshot = { flagPendingEdit(); SchedulerStateCodec.syncFingerprint(_state.value) },
                applyRemote = ::applyRemoteSnapshot,
            )
            // The state loaded is no edit of this device's: only what changes from here on is dated (ADR 0018 stage 6).
            lastSyncedFingerprint?.let { engine.baselineLocalRows(it.statePayload) }
            // `docs/invariants/persistence.md` § *One history, per-device undo*: every History Unit syncs as its own row.
            engine.bindHistory(
                own = { _state.value.histories.all().associate { (category, history) -> category.name to history.units } },
                mergePeer = { units, dropped -> dispatch(SchedulerIntent.MergePeerHistory(units, dropped)) },
            )
            // PRD §5 bidirectional sync — local→remote auto-push: coalesce authoritative edits and reconcile
            // (push) after a 500 ms quiet period. Only authoritative, fingerprint-changing edits reach here
            // (emitted by [markDirtyIfAuthoritativeChanged]); derived/tick changes are gated out upstream, so an
            // idle running session never auto-pushes.
            startAutoPush()
            // PRD §5 bidirectional sync — remote→local auto-pull: keep the Realtime subscription running; it
            // connects once an account is set below (on restore/login) and pokes [syncNow] on a peer's push.
            snapshotSubscriber?.start()
            // The local scheduler data is stored per account; flush pending edits into the account being left
            // before the engine switches away from it.
            engine.beforeAccountSwitch = { flush() }
            // Swap the local per-account partition whenever the active account changes (guest created,
            // sign-in, sign-out, remote force-logout). A guest CLAIMED with an email keeps the same user id,
            // so it is not a switch and the data simply stays.
            watchAccountChanges(engine)
            engine.restoreSession()
            saveScope.launch { engine.syncMoments.collect { addDeviceData(engine) } }
            // Working offline (`sync-and-accounts.md` § *Working offline*): no startup reconcile, no startup sign-in, no guest
            // account and no Realtime socket until the user goes online ([setOffline]).
            if (engine.offline.value) refreshRealtimeSubscription() else connect(engine)
        }
    }

    /**
     * What a launch does to reach the server, and what going back online does: reconcile a restored session, or sign
     * in with the startup credentials, or create the guest account.
     */
    private fun connect(engine: SchedulerSyncEngine) {
        // User rule 2026-11-04 (docs/SERVER_SETUP.md): does this server have what this build needs? Once per connect —
        // a launch online, or going back online — never on a timer.
        // A device in no account asks nothing: [watchAccountChanges] does, once it is in one.
        if (engine.signedIn) saveScope.launch { engine.checkServerVersion() }
        // Non-interactive launch (per-account `/scripts`): when no session was restored and startup
        // credentials were supplied, sign in to that account — that is how the scripts open the app
        // already on account 1/2/3 instead of on a guest account. Otherwise the device
        // is on this device only; a phone creates its GUEST account here, for the pause cue.
        // Both of those land in [watchAccountChanges], which reconciles once against the new account.
        // `docs/invariants/sync-and-accounts.md` § *End-to-end encryption*: a session restored from a build without
        // encryption has no key, and only the password opens it. A launcher that hands the credentials in (the account
        // scripts, the release install) signs in again with them — the same account, now with its key — instead of
        // leaving the device saying "sign in again".
        val creds = if (engine.isSignedIn && engine.needsPasswordForKey) startupLogin() else null
        if (creds != null) {
            // The same account: no account change follows, so this launch reconciles here once the key is in.
            refreshRealtimeSubscription()
            saveScope.launch {
                runCatching { engine.signIn(usernameToEmail(creds.username), creds.password) }
                engine.reconcile()
            }
        } else if (engine.isSignedIn) {
            refreshRealtimeSubscription()
            // STARTUP RECONCILE — the app checks the server for remote changes every launch.
            //
            // A RESTORED session is NOT an account change: [SchedulerSyncEngine._account] is seeded from the
            // persisted `sync_meta` at engine construction, so by the time [watchAccountChanges] subscribes the
            // value is already this account and its first emission is filtered out. Without this call nothing
            // else reconciles at startup, and the device opens on whatever `revision` it last saw — for as long
            // as the user makes no edit. That is not merely stale: the FIRST authoritative edit is what then
            // triggers the auto-push reconcile, which fetches, finds the remote ahead, and takes the LWW `pull`
            // branch — silently DESTROYING that very edit. Observed 2026-07-28 on account 3: a restart left the
            // device one revision behind for 17 h; the user deleted two task cells and the pull put them back.
            // Reconciling here collapses that window: the launch adopts (or pulls) whatever the server holds
            // before the user can touch anything, and equally FLUSHES any edit a previous session left unpushed.
            // Offline is a non-event — [SchedulerSyncEngine.reconcile] catches transport failures, logs them and
            // keeps the local state for the next trigger.
            saveScope.launch { engine.reconcile() }
        } else {
            val creds = startupLogin()
            if (creds != null) {
                signIn(usernameToEmail(creds.username), creds.password)
            } else {
                saveScope.launch { engine.ensureAccount() }
            }
        }
    }

    /**
     * PRD §5: the locally persisted scheduler data is partitioned per account, so a change of the ACTIVE
     * account means the in-memory state must be replaced by that account's own data (empty for a brand-new
     * guest account). Nothing is deleted — the account being left keeps its partition and gets it back
     * verbatim if it signs in again — and no data crosses over, so signing in to another account can never
     * push this account's tree over that one's remote snapshot.
     */
    private fun watchAccountChanges(engine: SchedulerSyncEngine) {
        var loadedAccountId = engine.account.value?.userId
        saveScope.launch {
            engine.account.collect { info ->
                if (info?.userId == loadedAccountId) return@collect
                loadedAccountId = info?.userId
                // Signed out before it was added: the device shows that data again, and the next sign-in asks again.
                if (info == null && carry.value?.guestId?.startsWith(DEVICE_ONLY_CARRY) == true) {
                    carry.value = null
                    carryStore?.saveDeviceDataCarry(null)
                }
                _stateAccount.value = null
                // The engine flushed the previous account's pending edits (beforeAccountSwitch) before
                // repointing the store, so loading now reads the account we just switched to.
                val loaded = prepareLoadedState(store?.load()?.let(SchedulerStateCodec::decodeSnapshot) ?: SchedulerState.empty())
                _state.value = loaded
                _stateAccount.value = partitionOf(store)
                shownAccount = info?.userId
                lastSyncedFingerprint = SchedulerStateCodec.syncFingerprint(loaded).also { engine.baselineLocalRows(it.statePayload) }
                refreshRealtimeSubscription()
                checkServerVersionOnce(engine)
                // Pull whatever that account holds server-side (a fresh guest simply seeds it).
                engine.reconcile()
                addDeviceData(engine)
            }
        }
    }

    /** A device in no account asked nothing at its launch ([connect]): once it is in one. */
    private fun checkServerVersionOnce(engine: SchedulerSyncEngine) {
        if (engine.signedIn && engine.serverVersion.value == org.example.project.scheduler.domain.ServerVersion.Unknown) {
            saveScope.launch { engine.checkServerVersion() }
        }
    }

    /**
     * `sync-and-accounts.md` § *Signing in from a guest account asks*: adds the guest's data to the account it is for, once
     * that account is the one shown and its own rows are pulled — before, a row the account has could be taken for
     * one it lacks. Asked again at every sync moment until then.
     */
    private fun addDeviceData(engine: SchedulerSyncEngine) {
        val waiting = carry.value ?: return
        if (shownAccount != waiting.accountId || engine.reconciledAccount != waiting.accountId) return
        if (engine.account.value?.userId != waiting.accountId || !carry.compareAndSet(waiting, null)) return
        dispatchNow(SchedulerIntent.AddDeviceData(waiting.payload, waiting.guestId, prepareLoadedState(SchedulerState.empty())))
        // Saved, and flagged for the push, before the copy kept for it goes.
        flush()
        if (waiting.guestId.startsWith(DEVICE_ONLY_CARRY)) syncMetaStore?.clearUnclaimedAccountData()
        carryStore?.saveDeviceDataCarry(null)
    }

    /** What this device's guest account holds of its own ("3 tasks, 1 alarm"), or null: what a sign-in asks about. */
    fun deviceDataSummary(): String? {
        val engine = syncEngine ?: return null
        if (engine.account.value?.isGuest == false) return null
        return org.example.project.scheduler.sync.DeviceData.summary(_state.value, prepareLoadedState(SchedulerState.empty()))
    }

    /**
     * PRD §5 bidirectional sync — the local→remote auto-push loop. Collects [pushRequests] (one per authoritative
     * edit), debounces [AUTO_PUSH_DEBOUNCE_MILLIS] so a burst of edits (e.g. dragging a panel) becomes one push,
     * then reconciles. Reconcile pushes only the pending change (it no-ops unless the engine is dirty and the
     * remote is still where we left it — see [SchedulerSyncEngine.reconcile]), and a pulled remote snapshot never
     * re-emits here (see the echo-prevention note on [applyRemoteSnapshot]), so this can't loop.
     */
    @OptIn(FlowPreview::class)
    private fun startAutoPush() {
        val engine = syncEngine ?: return
        // UNDISPATCHED so the collector subscribes to [pushRequests] synchronously before this returns: an edit
        // that emits moments after startup (or in a test) then can't be dropped by the replay-0 SharedFlow for
        // lack of a subscriber. Emissions still resume on [saveScope]'s dispatcher.
        saveScope.launch(start = CoroutineStart.UNDISPATCHED) {
            pushRequests.debounce(AUTO_PUSH_DEBOUNCE_MILLIS).collect { reconcileUnlessEditing() }
        }
        // The reconcile an edit session held back runs the moment the session ends.
        saveScope.launch(start = CoroutineStart.UNDISPATCHED) {
            _state.map { it.editSession == null }.distinctUntilChanged().collect { idle ->
                if (idle && reconcileOwed) {
                    reconcileOwed = false
                    engine.reconcile()
                }
            }
        }
    }

    /**
     * `sync-and-accounts.md` § *An edit session is local until it ends* (2026-11-03): while a cell is in Edit Mode, no
     * reconcile — neither a push, which would send the tasks each keystroke makes, nor a pull, which ended the session
     * and left a half-typed letter's task in the cell. It is owed, and runs once the session ends.
     */
    @kotlin.concurrent.Volatile
    private var reconcileOwed = false

    private suspend fun reconcileUnlessEditing() {
        val engine = syncEngine ?: return
        if (_state.value.editSession != null) {
            reconcileOwed = true
            return
        }
        engine.reconcile()
    }

    /** Points the Realtime snapshot subscription at the current account (or disconnects it when signed out). */
    private fun refreshRealtimeSubscription() {
        snapshotSubscriber?.setAccount(syncEngine?.realtimeAuth()?.first)
    }

    /**
     * The app's one way to change the state: reduce [intent] against the current state and publish the
     * result.
     *
     * **Read-modify-write, published by compare-and-set.** Every UI dispatch runs on the main thread, but the
     * expensive re-plans do not any more — [org.example.project.scheduler.engine.SchedulerEngine] reduces
     * `RefreshSchedule`/`ExtendSchedule` on a background dispatcher, because the fill inside them costs tens
     * of milliseconds and used to spend every one of them on the frame loop. Two threads therefore reduce
     * against `_state`, and a plain `_state.value = next` would let the slow one write a plan derived from a
     * state the fast one has already moved past — silently reverting the keystroke that moved it.
     * [MutableStateFlow.compareAndSet] closes that: the loser sees the winner's state and re-reduces against
     * it. A re-plan is idempotent in the state it reads, so re-running it is correct, and it terminates
     * because each retry is caused by a commit that actually happened.
     *
     * Retries are counted (`reduce.contended` in the perf overlay) rather than bounded: a bound would have to
     * choose between dropping the intent and clobbering the winner, and both are wrong. If that counter is
     * ever more than a trickle, the re-plan is being asked for far too often — which is a rule-change problem
     * upstream (docs/invariants/scheduler.md: *time passing must never re-plan*), not something to fix here.
     */
    fun dispatch(intent: SchedulerIntent) {
        // What the calendar windows show was laid for the state shown: it joins the script there, at once.
        if (intent is SchedulerIntent.PlaceInWindows) {
            var held = false
            _held.update { h ->
                held = h != null
                h?.let { HeldDisplay(SchedulerReducer.reduce(it.state, intent), it.frozenBreaks) }
            }
            if (held) return
        }
        // R114: while a calculation is held behind the display ([holdDisplay]), an intent waits for it, and is reduced
        // when it ends as if it had been at once (each intent carries its own instant).
        var queued = false
        if (_queued.value != null) {
            _queued.update { q ->
                queued = q != null
                q?.plus(intent)
            }
            if (queued) return
        }
        dispatchNow(intent)
    }

    /**
     * **What the window shows while a calculation runs behind it** (`docs/scheduler/scheduler_requirements.md` l. 114:
     * *"During the calculation, the display of the line doesn't stop and continues to update smoothly, then when it is
     * complete it updates as if the calculation happened instantly"*). Null outside one. The launch's walk through the
     * stretch the app was closed is one ([org.example.project.scheduler.engine.SchedulerEngine.start]): the window
     * shows the line as loaded, with the instantaneous scheduler's script on it, the now-line going on with the clock.
     */
    class HeldDisplay(
        val state: SchedulerState,
        val frozenBreaks: org.example.project.scheduler.domain.FrozenScreenBreaks?,
    )

    /** Shows [display] until [releaseDisplay], and holds every [dispatch] until then. */
    fun holdDisplay(display: HeldDisplay) {
        _queued.update { it ?: emptyList() }
        _held.value = display
    }

    /** Reduces the intents held, in their order, then shows the state again. */
    fun releaseDisplay() {
        while (true) {
            val q = _queued.value ?: break
            if (q.isEmpty()) {
                if (_queued.compareAndSet(q, null)) break else continue
            }
            if (!_queued.compareAndSet(q, emptyList())) continue
            q.forEach(::dispatchNow)
        }
        // (until the windows past the plan are laid again for the state now shown: never drawn empty meanwhile)
        _held.value?.state?.script?.windows?.takeIf { _state.value.script.windows == null }?.let { dispatchNow(SchedulerIntent.PlaceInWindows(it)) }
        _held.value = null
    }

    /**
     * [dispatch], never held: the engine's own intents. A calculation held behind the display is made of them, and the
     * intents it holds are the ones that come in from the outside meanwhile.
     */
    fun dispatchNow(intent: SchedulerIntent) {
        // Perf: timed per intent CLASS, not as one lump — "the reducer costs 30 ms/s" says nothing, while
        // "RefreshSchedule costs 30 ms/s and fires 8x a second" names both the intent and the sender. The
        // simple name is the intent's own, so a keystroke (UpdateEditText) and a tick (RefreshSchedule) are
        // never averaged together.
        val label = if (Perf.enabled) "reduce." + (intent::class.simpleName ?: "?") else ""
        // (another device's units never go back as an edit; the calendar read again with them is this device's to send)
        var readAgain = false
        while (true) {
            val current = _state.value
            val next = Perf.measure(label) { SchedulerReducer.reduce(current, intent) }
            // No-op intents (e.g. a RefreshSchedule tick still within the deadline) return the same
            // instance; skip the state push and persist so the timer doesn't churn storage.
            if (next === current) return
            readAgain = intent is SchedulerIntent.MergePeerHistory && (next.panels !== current.panels || next.hiddenPanels !== current.hiddenPanels)
            if (_state.compareAndSet(current, next)) break
            Perf.count("reduce.contended")
        }
        // (what the script places in the calendar windows open now is this session's: there is nothing of it to save)
        if (intent !is SchedulerIntent.PlaceInWindows) scheduleSave(syncable = intent.syncsToServer() || readAgain)
    }

    /**
     * docs/invariants/persistence.md reconstructibility rule: the schedule-advance intents only re-derive state that another device
     * recomputes by advancing its own now-line over the synced task tree — the auto/side/sleep panels AND the
     * completed-work **records** [org.example.project.scheduler.state.SchedulerReducer] banks as auto panels
     * elapse (`AdvanceSchedule`/`RefreshSchedule`). None of
     * that is a user-authored change another device can't deduce, so it must NEVER trigger a server push on its
     * own — an always-running device would otherwise `scheduler_snapshot`-write all day just from time passing.
     * (Any such record still rides along with the next authoritative push; the snapshot is whole-document.)
     *
     * `MaterializePastSleep` is the same shape: a time-driven materialization of past scheduled-sleep windows
     * (fired from [org.example.project.scheduler.engine.SchedulerEngine]'s tick, not a user action). It is
     * derived (a pure function of `now` + the sleep config + inactivity), banked locally only, and its panels
     * are stripped from the sync wire — but materializing one calls `allocatePanelId()`, which advances the
     * persisted `nextPanelCounter` (part of `syncFingerprint`). Left syncable, that counter bump alone flips
     * the fingerprint and fires a **phantom push** of otherwise-identical content, which (whole-doc LWW) makes
     * peers pull-and-drop their own unpushed edits. So it must NOT push on its own. (It has no inactivity
     * sibling any more: what a no-screen period vacates is idle time the calendar DERIVES a grey band for,
     * never a panel the app writes — see `SchedulerReducer.stripRecords`.)
     *
     * Every other intent — tree edits, pinned/user panels, reminders, sleep/settings, history, and the MANUAL
     * record edits `RemoveRecordPeriod` / `PinRecordAsPanel` — is authoritative and syncs (subject to the
     * fingerprint gate in [pushIfAuthoritativeChanged]).
     */
    private fun SchedulerIntent.syncsToServer(): Boolean =
        when (this) {
            is SchedulerIntent.AdvanceSchedule,
            is SchedulerIntent.RefreshSchedule,
            // Materializes more of the SAME plan as the horizon rolls (see SchedulerIntent.ExtendSchedule) —
            // derived panels only, exactly like the two above.
            is SchedulerIntent.ExtendSchedule,
            // A step a run found on its snapshot, laid on the live state — derived panels, like the extension it is.
            is SchedulerIntent.PublishPlanStep,
            // What the script placed laid again around breaks an action moved, and the last script of a run: derived too.
            is SchedulerIntent.RepairSchedule,
            is SchedulerIntent.EndPlanRun,
            // The script is this device's own, and so are the user's edits of it and what its instructions do.
            is SchedulerIntent.EditScript,
            is SchedulerIntent.RunScript,
            // Another device's answer to the same rules — derived panels, exactly like a local re-plan.
            is SchedulerIntent.AdoptScheduleRules,
            // Another device's History Units, taken in: they arrived from the server, and never go back to it as an edit.
            is SchedulerIntent.MergePeerHistory,
            // Derived time-driven materialization — see the KDoc above: its `allocatePanelId()` counter bump
            // would otherwise phantom-push identical content and clobber peers' edits via whole-doc LWW.
            is SchedulerIntent.MaterializePastSleep,
            // The notification log is a per-device diagnostic (see SchedulerState.notificationLog); recording
            // one persists locally but is never an authoritative change, so it must not request a server push.
            is SchedulerIntent.RecordNotification,
            // Likewise the Supabase-usage log (see SchedulerState.supabaseUsageLog) — a per-device diagnostic
            // that must never push (and a push would ironically log even more usage, i.e. never terminate).
            is SchedulerIntent.RecordSupabaseUsage -> false
            else -> true
        }

    /**
     * Schedules a debounced persist of the current state, replacing any pending one.
     *
     * The local SQLite write always runs (it is the source of truth and cheap on the debounce). The *server*
     * push, however, is gated on an authoritative change (reconstructibility rule — see docs/invariants/persistence.md): a state
     * change that only re-derived the auto/side/sleep panels (an engine-tick reschedule — a pure function of
     * `now` + the tree + sleep/side config) leaves [SchedulerStateCodec.syncFingerprint] unchanged and so
     * neither marks the state dirty nor pushes. Only authoritative changes (tree edits, MANUAL record edits,
     * pinned/user panels, reminders, sleep settings, history) move the fingerprint. This — together with
     * [syncsToServer] gating out the schedule-advance ticks — is what stops a running session from syncing on
     * every scheduler tick (the "known deviation") and from `scheduler_snapshot`-writing as auto records bank.
     *
     * [syncable] is false for a schedule-advance tick (see [syncsToServer]): the local SQLite write still runs
     * (records are kept locally, recomputed on load) but the server push is skipped. The flag is sticky across
     * the debounce window so a user edit is never robbed of its push by a tick that lands within the window.
     */
    private fun scheduleSave(syncable: Boolean = true) {
        val store = store ?: return
        savePending = true
        if (syncable) syncPending = true
        saveJob?.cancel()
        saveJob =
            saveScope.launch {
                delay(SAVE_DEBOUNCE_MILLIS)
                store.save(SchedulerStateCodec.encodeSnapshot(_state.value))
                savePending = false
                // PRD §5 sync: flag + request a push only when an authoritative (user-authored) change occurred
                // in this window AND the authoritative projection actually changed (immediately, so a close
                // before the push still reconciles next launch). The push itself waits out the 10-s user-change
                // debounce (ARCHITECTURE.md §8); markDirty keeps it durable until it goes out.
                flagPendingEdit()
                // The write is what can fill this device's database: read how full it is now, at the write's own event —
                // after the edit it carries is flagged for the push, which the forget never stands in for.
                forgetAtDeviceLimit()
            }
    }

    /** Flags what was edited since the last look, where something was ([syncPending]). */
    private fun flagPendingEdit() {
        if (!syncPending) return
        syncPending = false
        markDirtyIfAuthoritativeChanged()
    }

    /**
     * Marks the sync engine dirty when the authoritative projection of the current state
     * ([SchedulerStateCodec.syncFingerprint]) differs from what was last flagged, so the next reconcile
     * pushes it — **and** enqueues that reconcile itself on the 500 ms auto-push debounce (see
     * [startAutoPush]); the durable dirty flag is what survives if the app dies before it fires, and the
     * button remains the force-now fallback. A no-op when sync is disabled or when nothing authoritative changed (an
     * engine-tick reschedule that only re-derived the auto/side/sleep panels leaves the fingerprint unchanged).
     */
    private fun markDirtyIfAuthoritativeChanged() {
        val engine = syncEngine ?: return
        val fingerprint = SchedulerStateCodec.syncFingerprint(_state.value)
        if (fingerprint == lastSyncedFingerprint) return
        lastSyncedFingerprint = fingerprint
        engine.markDirty(fingerprint.statePayload)
        // PRD §5 bidirectional sync: request a debounced auto-push. Only reached for an authoritative change
        // whose projection actually moved, so derived/tick reschedules never enqueue a push (see [startAutoPush]).
        pushRequests.tryEmit(Unit)
    }

    /**
     * Cancels any pending debounce and writes the current state synchronously. Call before the app
     * closes so a change made within the debounce window is not lost.
     */
    fun flush() {
        val store = store ?: return
        saveJob?.cancel()
        saveJob = null
        store.save(SchedulerStateCodec.encodeSnapshot(_state.value))
        // A change within the debounce window never reached the dirty-flag above; flag it (only if it was an
        // authoritative, user-authored change) so the next reconcile sends it. No-op when the
        // debounced save already accounted for it (savePending false), when only schedule-advance ticks ran
        // (syncPending false), or when nothing authoritative changed.
        if (savePending && syncPending) {
            markDirtyIfAuthoritativeChanged()
        }
        savePending = false
        syncPending = false
    }

    // ---- PRD §5 cross-device sync controls (no-ops when sync is disabled) ----
    //
    // Sync is BIDIRECTIONAL: every launch checks the server once (the startup reconcile in `init`), the Realtime
    // subscription then streams peers' pushes (auto-pull) and authoritative local edits auto-push on a 500 ms
    // debounce. These controls change WHICH ACCOUNT the device is connected to; [watchAccountChanges] is what then
    // loads that account's local partition, re-points the subscription and reconciles once against it. The manual
    // Sync button ([syncNow]) is a force-now fallback.

    /**
     * Signs in to an existing account, switching this device to it (its data is then loaded/pulled by
     * [watchAccountChanges]). The account being left — including a guest one — keeps its local partition and
     * its remote data; nothing is deleted. Errors surface via [syncState].
     * [addDeviceData]: what the guest account being left holds is added to the account ([addDeviceData]).
     */
    fun signIn(email: String, password: String, addDeviceData: Boolean = false) =
        saveScope.launch {
            val engine = syncEngine ?: return@launch
            val left = engine.account.value
            val payload = if (addDeviceData && left?.isGuest != false) SchedulerStateCodec.syncFingerprint(_state.value).statePayload else null
            if (payload != null) {
                // A device with no server account has no guest account to name: the moment tells its data apart.
                val guest = left?.userId ?: (DEVICE_ONLY_CARRY + SchedulerReducer.clock.nowMillis())
                engine.onSignedIn = { account ->
                    val waiting = org.example.project.scheduler.persistence.DeviceDataCarry(guest, account, payload)
                    carryStore?.saveDeviceDataCarry(waiting)
                    carry.value = waiting
                }
            }
            runCatching { engine.signIn(usernameToEmail(email), password) }
            engine.onSignedIn = null
        }

    /**
     * "Create an account" (PRD §5). On the guest account this device is normally on, this gives THAT account
     * the email + password: same account, same data, now reachable from other devices. Errors via [syncState].
     * Like [signIn], it takes a user name as well as an email: [usernameToEmail], the mapping the scripts use too.
     */
    fun createAccount(email: String, password: String) =
        saveScope.launch {
            val engine = syncEngine ?: return@launch
            val guest = engine.account.value?.userId
            runCatching { engine.createAccount(usernameToEmail(email), password) }.onSuccess {
                // The same account, now with credentials: no account change follows, and its data has never been sent.
                if (guest != null && engine.account.value?.userId == guest) {
                    refreshRealtimeSubscription()
                    checkServerVersionOnce(engine)
                    engine.reconcile()
                }
            }
        }

    /**
     * Signs out and lands on this device only (a phone: a fresh **guest** account). Any
     * change still inside the save debounce is flushed into the account being left first, and that account's
     * local partition and remote data are both left untouched — signing back in restores it verbatim.
     */
    fun signOut() {
        val engine = syncEngine ?: return
        saveScope.launch {
            runCatching { flush() }
            engine.signOutToGuest()
        }
    }

    /** `sync-and-accounts.md` § *Working offline*: true while this device works completely offline; null when sync is disabled. */
    val offline: StateFlow<Boolean>? get() = syncEngine?.offline

    /**
     * The "work offline" button. Offline: the Realtime socket closes and nothing is sent or received — edits keep
     * being saved and marked for the next push. Back online: the device reconnects exactly as a launch does, so the
     * edits made offline are pushed (merged with whatever the other devices did meanwhile).
     */
    fun setOffline(offline: Boolean) {
        val engine = syncEngine ?: return
        engine.setOffline(offline)
        refreshRealtimeSubscription()
        if (!offline) connect(engine)
    }

    /** The manual sync trigger (fallback / force-now). Auto-push + Realtime auto-pull also reconcile on their own. */
    fun syncNow() = saveScope.launch { reconcileUnlessEditing() }

    /**
     * User rule 2026-11-03: the project's usage on the Settings page, as last read — null until the refresh button is
     * pressed. In memory only: a reading of the server, never state. [projectUsageMiss]: why the last press got nothing
     * (signed out, the server's function not deployed, no answer), null when it read.
     */
    private val _projectUsage = MutableStateFlow<org.example.project.scheduler.domain.ProjectUsage?>(null)
    val projectUsage: StateFlow<org.example.project.scheduler.domain.ProjectUsage?> = _projectUsage.asStateFlow()
    private val _projectUsageMiss = MutableStateFlow<org.example.project.scheduler.domain.ProjectUsageMiss?>(null)
    val projectUsageMiss: StateFlow<org.example.project.scheduler.domain.ProjectUsageMiss?> = _projectUsageMiss.asStateFlow()

    /**
     * User rule 2026-11-04 (docs/SERVER_SETUP.md): the Supabase project chosen on this device's Settings page, null for
     * the one built into the app — what the next start talks to. Local-only ([ServerChoiceStore]).
     */
    private val _serverChoice =
        MutableStateFlow((store as? org.example.project.scheduler.persistence.ServerChoiceStore)?.loadServerChoice())
    val serverChoice: StateFlow<org.example.project.scheduler.sync.SupabaseConfig?> = _serverChoice.asStateFlow()

    /** Whether the server has every migration this build needs ([SchedulerSyncEngine.checkServerVersion]). */
    val serverVersion: StateFlow<org.example.project.scheduler.domain.ServerVersion>? get() = syncEngine?.serverVersion

    /** Whether the server chosen is not yet the one this launch talks to: the app must restart. */
    val serverChangePending: StateFlow<Boolean>? get() = syncEngine?.serverChangePending

    /** [config] chosen for this device (null: the built-in project), from the next start ([SchedulerSyncEngine.serverChosen]). */
    fun chooseServer(config: org.example.project.scheduler.sync.SupabaseConfig?) {
        val choiceStore = store as? org.example.project.scheduler.persistence.ServerChoiceStore ?: return
        choiceStore.saveServerChoice(config)
        _serverChoice.value = config
        syncEngine?.serverChosen(config ?: org.example.project.scheduler.sync.SupabaseConfig.DEFAULT)
    }

    /** The refresh button: ONE call to the server per press (`server-quota.md`: no timer-driven request). */
    fun refreshProjectUsage() = saveScope.launch {
        when (val answer = syncEngine?.fetchProjectUsage(SchedulerReducer.clock.nowMillis()) ?: org.example.project.scheduler.domain.ProjectUsageMiss.SignedOut) {
            is org.example.project.scheduler.domain.ProjectUsage -> {
                _projectUsage.value = answer
                _projectUsageMiss.value = null
            }
            is org.example.project.scheduler.domain.ProjectUsageMiss -> _projectUsageMiss.value = answer
        }
    }

    /** The Claude Code logs the account keeps ([SchedulerSyncEngine.syncClaudeLogs]); null when sync is disabled, signed out or offline. */
    suspend fun syncClaudeLogs(batches: List<List<org.example.project.scheduler.sync.ClaudeLogRow>>, cursor: Long, pull: Boolean = true) =
        syncEngine?.syncClaudeLogs(batches, cursor, pull)

    /**
     * Sleep/Work toggle: set the account's sleeping-until instant (null = working) locally AND mirror the mode
     * to the `account_state` table immediately, so the server cron (`tick_pause_cues()`) suppresses the
     * pause-end cue while the user is deliberately away. Pass the next scheduled wake instant when pressing **Sleep**, or null when
     * pressing **Work** (or when the wake instant lapses on launch). The local dispatch persists on the save
     * debounce and marks the snapshot dirty for the next reconcile; the account_state write is its own targeted,
     * event-driven call (not the snapshot reconcile).
     */
    fun setSleepMode(sleepingUntilMillis: Long?, byUser: Boolean = false) {
        val intent = SchedulerIntent.SetSleepMode(sleepingUntilMillis, byUser)
        // The button stands in the left-side menu: undone from whichever window has the focus.
        // The engine's own (a lapsed wake) is never held behind the display ([dispatchNow]); the user's is.
        if (byUser) dispatch(SchedulerIntent.MadeIn(org.example.project.scheduler.state.HistoryWindow.Menu, "", intent)) else dispatchNow(intent)
        publishSleepMode(sleepingUntilMillis)
    }

    private var publishedSleep: Long? = null
    private var sleepPublished = false

    private fun publishSleepMode(sleepingUntilMillis: Long?) {
        publishedSleep = sleepingUntilMillis
        sleepPublished = true
        saveScope.launch {
            runCatching { pauseCue?.publishAccountState(sleepingUntilMillis != null, sleepingUntilMillis) }
        }
    }

    /**
     * The Sleep / Work press undone or redone: the state moved without [setSleepMode], and the server must not keep
     * suppressing the pause cue on a mode the user took back. Event-driven, one write per undo. The first call only
     * notes what a launch found.
     */
    fun sleepModeChanged(sleepingUntilMillis: Long?) {
        if (!sleepPublished) {
            publishedSleep = sleepingUntilMillis
            sleepPublished = true
        } else if (publishedSleep != sleepingUntilMillis) {
            publishSleepMode(sleepingUntilMillis)
        }
    }

    /**
     * `docs/scheduler/scheduler_requirements.md`: *"To not hit memory limits, information gets deteriorated or removed,
     * starting from the most useless data."* — **this device's memory limit manager**, run after each write
     * ([scheduleSave]). From 90 % of this device's limit ([SchedulerState.deviceDatabaseLimitBytes]) it forgets the
     * account's oldest history down to 70 % ([DeviceForgetting]: the server's rule, on this device's own database).
     * With sync, the sync base forgets the same rows under the reconcile's lock ([SchedulerSyncEngine.forgetLocally]), so
     * nothing is sent as a deletion; without, only the state does. A store that cannot say how full it is forgets nothing.
     */
    /** Until when a full database with nothing old enough to forget is not looked at again ([forgetAtDeviceLimit]). */
    @kotlin.concurrent.Volatile
    private var nothingToForgetUntil: Long = Long.MIN_VALUE

    private suspend fun forgetAtDeviceLimit() {
        val usage = store as? DeviceUsageStore ?: return
        val used = usage.usedBytes() ?: return
        val current = _state.value
        // Below the threshold, the one read above is the whole cost of a write.
        if (!DeviceForgetting.due(used, current.deviceDatabaseLimitBytes)) return
        val now = SchedulerReducer.clock.nowMillis()
        // Full, with nothing old enough to forget: the history only gets older with time, so it is looked at again an
        // hour of writes later rather than at every write (each look encodes the whole state).
        if (now < nothingToForgetUntil) return
        val plan =
            DeviceForgetting.plan(
                SchedulerStateCodec.encodeSnapshot(current).statePayload, used, current.deviceDatabaseLimitBytes,
                now, editedAt = { key -> syncEngine?.editedAtOf(key) },
            )
        if (plan == null) {
            nothingToForgetUntil = now + DeviceForgetting.RETRY_MILLIS
            org.example.project.scheduler.platform.Diagnostics.log(
                "device memory: ${used / 1_000_000} MB of ${current.deviceDatabaseLimitBytes / 1_000_000} MB, no history old enough to forget",
            )
            return
        }
        val forget = {
            while (true) {
                val before = _state.value
                val after = forgotten(before, plan) ?: break
                if (_state.compareAndSet(before, after)) break
            }
            store?.save(SchedulerStateCodec.encodeSnapshot(_state.value))
            // The sync fingerprint is left alone: setting it here would mark as pushed an edit made meanwhile. The next
            // reconcile finds the forgotten rows gone from the base as well, so it sends nothing for them.
        }
        val engine = syncEngine
        if (engine != null) engine.forgetLocally(plan) { forget() } else forget()
        org.example.project.scheduler.platform.Diagnostics.log(
            "device memory: ${used / 1_000_000} MB of ${current.deviceDatabaseLimitBytes / 1_000_000} MB, forgot ${plan.keys.size} row(s) of history before ${plan.untilMillis}",
        )
    }

    /**
     * [state] without [plan]'s rows, read back as a load reads a payload — every heal the codec makes for a state a
     * forget leaves (a sub-tree cut in its middle, as the server's forget leaves one) — with what is this device's alone
     * kept as it is: its history, its view, an edit in progress. Null when the payload does not decode.
     */
    private fun forgotten(state: SchedulerState, plan: DeviceForgetting.Plan): SchedulerState? {
        val snapshot = SchedulerStateCodec.encodeSnapshot(state)
        val decoded =
            SchedulerStateCodec.decodeSnapshot(snapshot.copy(statePayload = DeviceForgetting.without(snapshot.statePayload, plan.keys)))
                ?: return null
        val prepared = prepareLoadedState(decoded.copy(histories = state.histories).withLocalViewStateFrom(state))
        return state.editSession?.takeIf { it.cellId in prepared.cells }?.let { prepared.copy(editSession = it) } ?: prepared
    }

    /**
     * How many snapshots pulled from another device CHANGED THE RULES here ([applyRemoteSnapshot]) — what lets the
     * engine tell a change of the rules MADE HERE from one that arrived: the first is answered on this device at once,
     * the second by the one device the account elects (`docs/invariants/scheduler.md` § *One device plans*). A pull that
     * changes none is not counted: counted, it made the engine take this device's own next change for an arrived one
     * (2026-12-22).
     */
    @kotlin.concurrent.Volatile
    var remoteApplies: Long = 0L
        private set

    /**
     * Decodes a pulled remote snapshot, prepares it like a fresh load, swaps it in, and mirrors it locally. It was merged with
     * [over], this device's part of the account: an edit made since would be lost with the state it changed, so nothing is done
     * then and the answer is false, for the edit to be merged too. Published as [dispatch] publishes, by compare-and-set.
     */
    private fun applyRemoteSnapshot(snapshot: PersistedSnapshot, over: PersistedSnapshot?): Boolean {
        val decoded = SchedulerStateCodec.decodeSnapshot(snapshot) ?: return true
        var prepared: SchedulerState
        while (true) {
            // docs/invariants/persistence.md reconstructibility rule: the per-device view state (focused window, tree selection,
            // calendar display switches, WindowNav/Selection history) is local-only and must never be adopted
            // from another device — carry the current local values across the pull. (syncFingerprint likewise
            // neutralizes them, so pushing them never happens in the first place.)
            val local = _state.value
            if (over != null && SchedulerStateCodec.syncFingerprint(local) != over) return false
            // The account's rows carry no history: it syncs unit by unit, so this device's own stays as it is.
            val account = if (snapshot.history.isEmpty()) decoded.copy(histories = local.histories) else decoded
            val pulled = prepareLoadedState(account.withLocalViewStateFrom(local))
            // A reconcile already on its way when the user began typing: the edit session is this device's, and it goes on.
            prepared =
                (local.editSession?.takeIf { it.cellId in pulled.cells }?.let { pulled.copy(editSession = it) }
                    ?: pulled.copy(editSession = null))
                    // The wire carries no generated script and nothing one placed: this device's own stays with the rules it
                    // was found for.
                    .let { SchedulerDomain.withScriptOf(it, local, SchedulerReducer.clock.nowMillis()) }
            val otherRules = SchedulerDomain.schedulingSignature(prepared) != SchedulerDomain.schedulingSignature(local)
            // (counted before it is seen)
            if (otherRules) remoteApplies++
            if (_state.compareAndSet(local, prepared)) break
            if (otherRules) remoteApplies--
        }
        store?.save(SchedulerStateCodec.encodeSnapshot(_state.value))
        // Local state now equals the remote we just pulled — reset the sync baseline so the next tick-only
        // reschedule is (correctly) seen as no authoritative change and does not immediately push back.
        if (syncEngine != null) lastSyncedFingerprint = SchedulerStateCodec.syncFingerprint(prepared)
        return true
    }

    override fun onCleared() {
        flush()
        saveScope.cancel()
        super.onCleared()
    }

    companion object {
        /** What a carry's guest is named after when the device was in no server account: its data is the unclaimed partition's. */
        private const val DEVICE_ONLY_CARRY = "local-"

        /** The account partition [store] reads and writes now; null where it keeps none. */
        private fun partitionOf(store: SchedulerStore?): String? =
            (store as? org.example.project.scheduler.persistence.ClaudeLogStore)?.let { runCatching { it.activeClaudeLogAccount() }.getOrNull() }

        /** PRD §5: how long edits must be quiet before the debounced write to SQLite fires. */
        private const val SAVE_DEBOUNCE_MILLIS = 400L

        /** PRD §5 bidirectional sync: how long authoritative edits must be quiet before the auto-push reconcile. */
        private const val AUTO_PUSH_DEBOUNCE_MILLIS = 500L

        /** PRD §5: reload persisted state; an interrupted Edit Mode session is canceled. */
        fun loadInitialState(store: SchedulerStore?, initial: SchedulerState): SchedulerState =
            prepareLoadedState(store?.load()?.let(SchedulerStateCodec::decodeSnapshot) ?: initial)

        /**
         * Normalizes a just-loaded state (from local disk or a pulled remote snapshot) for the running app:
         * revert debug-tainted changes (§6), seed the hardcoded screen breaks and default sleep window (§15),
         * cancel any interrupted Edit Mode session, and name the tree when the account never has (§5).
         */
        fun prepareLoadedState(loaded: SchedulerState): SchedulerState {
            // PRD §6: revert any changes committed under the diverged debug clock before they reach the
            // running app, so a fast-forwarded session never pollutes the real saved data on restart.
            val clean = SchedulerReducer.claimUnownedUnits(SchedulerReducer.rollbackDebugTainted(loaded), SchedulerReducer.deviceId())
            // PRD §15: screen breaks are a hardcoded set (not persisted user data); seed them onto whatever
            // was loaded so they are always present in the running app, never in the bare test states.
            // The sleep schedule is seeded with the default only when none was persisted, so production
            // always has a sleep window (07:30 / 8h30) while bare test states keep `sleep = null`.
            val seeded =
                clean.copy(
                    screenBreaks = SchedulerDomain.effectiveDefaultScreenBreaks(),
                    sleep = clean.sleep ?: SchedulerDomain.DEFAULT_SLEEP,
                )
            val settled =
                if (seeded.editSession != null) {
                    SchedulerReducer.reduce(seeded, SchedulerIntent.CancelEdit)
                } else {
                    seeded
                }
            // User 2026-12-01: the categories the app ships ("check box list"), put in an account once.
            // User 2026-12-01: the token limits (two categories, Claude and Gemini), put in once — after the default tree,
            // whose tasks carry "can use token" as every task does.
            return org.example.project.scheduler.domain.TokenLimits.withTokenLimits(
                withDefaultTaskTree(org.example.project.scheduler.domain.ContextDomain.withAppCategories(settled)),
                SchedulerReducer.clock.nowMillis(),
                kotlinx.datetime.TimeZone.currentSystemDefault(),
            )
        }

        /**
         * User rule 2026-11-16: **the default account has the root and one tree under it** — a task named
         * `tree-YYYY-MM-DD` for today ([SchedulerDomain.defaultTaskTreeTitle]) directly under the global root, holding
         * what the root's list held ([org.example.project.scheduler.domain.TaskTreesAsTasks.seeded]). An account whose
         * root already holds a task is left as it is.
         *
         * Applied structurally: a default is not something the user did, so it records no History Unit and Ctrl+Z cannot
         * land on it — exactly like the sleep-window and screen-break seeding above — and it reaches the account with the
         * user's next real edit instead of provoking a push of its own.
         */
        private fun withDefaultTaskTree(state: SchedulerState): SchedulerState =
            org.example.project.scheduler.domain.TaskTreesAsTasks.seeded(
                state,
                SchedulerDomain.defaultTaskTreeTitle(SchedulerReducer.clock.nowMillis()),
            )
    }
}
