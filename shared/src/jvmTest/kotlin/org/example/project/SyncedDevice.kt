package org.example.project

import io.ktor.client.HttpClient
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.example.project.quota.FakeSupabase
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.time.AppClock

/** A device of the account over the app's own sync engine and [server]: the state it holds, and its clock, [now]. */
internal class SyncedDevice(val id: String, server: FakeSupabase, test: TestScope, var state: SchedulerState = SchedulerState.empty()) {
    var now = 1_788_343_200_000L

    private class Meta(private var meta: SyncMeta) : SyncMetaStore {
        override fun loadSyncMeta(): SyncMeta = meta

        override fun saveSyncMeta(meta: SyncMeta) {
            this.meta = meta
        }
    }

    val meta: SyncMetaStore = Meta(SyncMeta(deviceId = id))
    val sync =
        SchedulerSyncEngine(
            RemoteSnapshotClient(SupabaseConfig("https://rows.supabase.co", "anon"), HttpClient(server.engine(StandardTestDispatcher(test.testScheduler)))),
            meta,
            clock = { now },
        )

    /** Done once, as soon as the sync has read what this device has: an edit made while another device's rows are merged with it. */
    var meanwhile: (() -> Unit)? = null

    init {
        // As the ViewModel does: what is applied becomes what this device holds, its own history and view kept — unless an edit was
        // made since that was merged.
        sync.bind(
            { SchedulerStateCodec.syncFingerprint(state).also { meanwhile?.let { edit -> meanwhile = null; edit() } } },
            { pulled, over ->
                (SchedulerStateCodec.syncFingerprint(state) == over).also { asRead ->
                    if (asRead) state = SchedulerStateCodec.decodeSnapshot(pulled)!!.copy(histories = state.histories).withLocalViewStateFrom(state)
                }
            },
        )
        sync.baselineLocalRows(SchedulerStateCodec.syncFingerprint(state).statePayload)
        sync.bindHistory(
            own = { state.histories.all().associate { (category, history) -> category.name to history.units } },
            mergePeer = { units, dropped ->
                SchedulerReducer.deviceId = { id }
                val merged = SchedulerReducer.reduce(state, SchedulerIntent.MergePeerHistory(units, dropped))
                // As the ViewModel's dispatch does: what it changed of the calendar is this device's to send.
                if (merged.panels == state.panels && merged.hiddenPanels == state.hiddenPanels) state = merged else edit { merged }
            },
        )
    }

    fun edit(change: (SchedulerState) -> SchedulerState) {
        state = change(state)
        // As the ViewModel does: the payload the edit left, so the rows it changed are dated.
        sync.markDirty(SchedulerStateCodec.syncFingerprint(state).statePayload)
    }

    fun act(intent: SchedulerIntent) {
        SchedulerReducer.deviceId = { id }
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
        now += 1_000
        edit { SchedulerReducer.reduce(it, intent) }
    }
}
