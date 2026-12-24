package org.example.project.quota

import org.example.project.scheduler.sync.E2ee
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import java.util.Properties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.persistence.SqlDelightSchedulerStore
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.db.SchedulerDatabase
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.EditExitNavigation
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.PeerMessage
import org.example.project.scheduler.sync.RealtimePhoenix
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerPeerChannel
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SnapshotChangeSubscription
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/invariants/server-quota.md`: **one account used heavily on a desktop and a phone, against [FakeSupabase].**
 *
 * Each device is the real app minus its window: a [TaskSchedulerViewModel] on an in-memory SQLite store, the real
 * [SchedulerSyncEngine] over the real `RemoteSnapshotClient`, and a real [SchedulerEngine] (plans, presence beats,
 * break publishing, the scheduler peers' channel). Only the sockets are replaced, by [FakeRealtime].
 */
class QuotaScenario(
    private val test: TestScope,
    val server: FakeSupabase,
    val t0: Millis,
    /**
     * Each device's edits are its own. The reducer's device id is one global and the devices share a JVM here: false, every
     * edit is the last device's, and no other sends its history.
     */
    private val ownEdits: Boolean = true,
) {
    data class Millis(val value: Long)

    private val config = SupabaseConfig("https://quota.supabase.co", "anon")

    /** Each account's content key, shared by its devices. */
    private val accountKeys = HashMap<String, String>()

    inner class Device(
        val id: String,
        val userId: String,
        initial: SchedulerState,
        kind: DeviceKind,
        /** How full this device's database reads to its memory limit manager; null: the in-memory store's own pages. */
        usedBytes: (() -> Long?)? = null,
    ) {
        var active = true
        private val store =
            SqlDelightSchedulerStore(SchedulerDatabase(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), SchedulerDatabase.Schema)))
                .also {
                    val token = server.tokenFor(userId)
                    it.saveSyncMeta(SyncMeta(deviceId = id, accessToken = token, refreshToken = token, userId = userId, email = "$userId@quota"))
                    // The account's one encryption key (E2ee), as a sign-in gives it to each of its devices: what is
                    // measured is the SEALED traffic, ciphertext and the clean-up's `meta` included.
                    it.saveSyncMeta(it.loadSyncMeta()!!.copy(contentKey = accountKeys.getOrPut(userId) { E2ee.ContentKey.random().encoded() }))
                }
        val realtime = FakeRealtime(id)
        val sync = SchedulerSyncEngine(RemoteSnapshotClient(config, HttpClient(server.engine(kotlinx.coroutines.test.StandardTestDispatcher(test.testScheduler)))), store, activeSessionStore = store, clock = { t0.value + test.testScheduler.currentTime })
        val vm =
            TaskSchedulerViewModel(
                initial = initial,
                store =
                    if (usedBytes == null) store
                    else object : org.example.project.scheduler.persistence.SchedulerStore by store,
                        org.example.project.scheduler.persistence.DeviceUsageStore {
                        override fun usedBytes(): Long? = usedBytes()
                    },
                saveDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(test.testScheduler),
                syncEngine = sync,
                startupLogin = { null },
                snapshotSubscription = realtime,
            )
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = t0.value + test.testScheduler.currentTime
                },
                scope = test.backgroundScope,
                // This simulated device plans one hour ahead, not `now + 168 h`: over a simulated month of edits on
                // a 224-task account, walking ten-minute steps a week out is this scenario's whole cost and none of its
                // subject. What the scheduler returns is DERIVED state: it is stripped from the wire and never
                // triggers a push, so it cannot move a single byte of the quota this test measures. The device is
                // otherwise the real app: it still plans on every rule change.
                runReachMillis = 60 * 60_000L,
                deviceKind = kind,
                screenActive = { active },
                speak = {},
                postNotification = { _, _, _ -> },
                clearNotifications = {},
                sleepGapQuery = { emptyList() },
                // `docs/scheduler/scheduler_requirements.md` (2026-12-19): the OS record of unlocks is activity of the account.
                // A heavy phone: unlocked a minute in every five, all day, mostly in other apps — one row each, read at
                // each lock and unlock the app sees. The desktop's sessions cover its unlocks while the app runs.
                recordOsUnlocks = kind == org.example.project.scheduler.platform.DeviceKind.Phone,
                lockedIntervalsQuery = { since, until -> heavyPhoneLocks(since, until) },
                accountLogStore = store,
                activeSessionStore = store,
                pauseCue = sync,
                schedulerPeers = realtime,
            )

        init {
            realtime.onRemoteChange = { vm.syncNow() }
            // (as the ViewModel does, under this device's id)
            sync.bindHistory(
                own = { state.histories.all().associate { (category, history) -> category.name to history.units } },
                mergePeer = { units, dropped -> dispatch(SchedulerIntent.MergePeerHistory(units, dropped)) },
            )
            engine.start()
        }

        fun <T> asThisDevice(block: () -> T): T {
            val previous = SchedulerReducer.deviceId
            SchedulerReducer.deviceId = { id }
            try {
                return block()
            } finally {
                SchedulerReducer.deviceId = previous
            }
        }

        /** Locked but one minute in every five ([recordOsUnlocks] on the phone). */
        private fun heavyPhoneLocks(since: Long, until: Long): List<org.example.project.scheduler.platform.DeviceSleepGap> {
            val period = 5 * 60_000L
            val out = ArrayList<org.example.project.scheduler.platform.DeviceSleepGap>()
            var at = Math.floorDiv(since, period) * period
            while (at < until) {
                val a = maxOf(at + 60_000L, since)
                val b = minOf(at + period, until)
                if (b > a) out += org.example.project.scheduler.platform.DeviceSleepGap(a, b)
                at += period
            }
            return out
        }

        /** The account's Claude Code logs on this device, kept as the app keeps them (`App`'s logs page). */
        val logs = org.example.project.claudelogs.ClaudeLogKeeper(store)

        /**
         * What the logs page does when it is shown or refreshed: [read] (a folder's sessions, null = no folder) added to
         * what the account keeps, the newest of it sent, the other devices' pulled.
         */
        fun readLogs(read: List<org.example.project.claudelogs.ClaudeLogSession>?) {
            test.launch {
                val account = logs.activeAccount()
                logs.absorb(account, read)
                vm.syncClaudeLogs(logs.pushBatches(account), logs.cursor(account))?.let(logs::applySync)
            }
        }

        /** What the app does when Claude Code writes while it is open: [written] added, the newest sent, nothing pulled. */
        fun pushLogs(written: List<org.example.project.claudelogs.ClaudeLogSession>) {
            test.launch {
                val account = logs.activeAccount()
                logs.absorbChanged(account, written)
                val batches = logs.pushBatches(account)
                if (batches.isNotEmpty()) vm.syncClaudeLogs(batches, logs.cursor(account), pull = false)?.let(logs::applySync)
            }
        }

        fun dispatch(intent: SchedulerIntent) = if (ownEdits) asThisDevice { vm.dispatch(intent) } else vm.dispatch(intent)
        val state: SchedulerState get() = vm.state.value
    }

    /** The two Realtime channels of one device, answered by [server] instead of a socket. */
    inner class FakeRealtime(private val deviceId: String) : SnapshotChangeSubscription, SchedulerPeerChannel {
        var onRemoteChange: () -> Unit = {}
        override val connected = MutableStateFlow(false)
        private val inbox = MutableSharedFlow<PeerMessage>(extraBufferCapacity = 256)
        override val messages: SharedFlow<PeerMessage> = inbox
        private var user: String? = null

        override fun start() = Unit

        override fun setAccount(userId: String?) {
            user = userId
            if (userId == null) {
                connected.value = false
                return
            }
            server.subscribePostgresChanges(deviceId, userId, "scheduler_head") { body ->
                // As RealtimeSnapshotSubscriber does: this device's own write is an echo, not a change to pull.
                if (RealtimePhoenix.changeWriterDeviceId(body) != deviceId) onRemoteChange()
            }
            server.joinBroadcast(deviceId, userId) { text -> PeerMessage.decode(text)?.let { inbox.tryEmit(it) } }
            connected.value = true
        }

        override fun send(message: PeerMessage) {
            val u = user ?: return
            server.broadcast(deviceId, u, PeerMessage.encode(message))
        }
    }

    /** Let [millis] of virtual time pass, running the server's cron as it goes. */
    fun pass(millis: Long) {
        var left = millis
        while (left > 0) {
            val step = minOf(left, 60_000L)
            test.advanceTimeBy(step)
            test.runCurrent()
            server.runCronUntil(t0.value + test.testScheduler.currentTime)
            left -= step
        }
    }

    companion object {
        /**
         * A realistic account built offline through the reducer: [topLevel] tasks, each with [children] sub-tasks —
         * the release account's shape (224 tasks, 434 cells, 219 lists, 2026-09-17).
         */
        fun account(topLevel: Int = 20, children: Int = 10): SchedulerState {
            // Minted by a synced device, as every id of an account in use is since 2026-11-03 (`SchedulerState.mintedNumber`):
            // built with bare ids, the hour measured would lengthen every id it renames, a one-off the year then repeats.
            val previous = SchedulerReducer.deviceId
            SchedulerReducer.deviceId = { "desktop" }
            try {
                // The tree alone: the history of building it is no device's, so no hour of the scenario sends it.
                return built(topLevel, children).copy(histories = SchedulerState.empty().histories)
            } finally {
                SchedulerReducer.deviceId = previous
            }
        }

        private fun built(topLevel: Int, children: Int): SchedulerState {
            var s = SchedulerState.empty()
            repeat(topLevel) { i ->
                val root = s.lists[s.rootListId]!!
                s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(root.cellIds[i], "Area $i"))
            }
            val parents = s.lists[s.rootListId]!!.cellIds.take(topLevel)
            for ((p, cell) in parents.withIndex()) {
                s = SchedulerReducer.reduce(s, SchedulerIntent.ToggleExpand(cell))
                val taskId = s.cells[cell]!!.taskId!!
                repeat(children) { c ->
                    val list = s.lists[s.tasks[taskId]!!.childListId!!]!!
                    s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(list.cellIds[c], "Area $p task $c"))
                }
            }
            return s.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        }
    }
}

/**
 * The heavy user: what one active minute on [device] does. Mixed in the proportions of the release account's own
 * history (renames and new tasks, calendar edits, expand/collapse, far more selection and window changes than any
 * of those), with every title TYPED character by character as the edit window receives it.
 */
class HeavyUser(private val device: QuotaScenario.Device, private val editsPerMinute: Int, private val seed: Int) {
    private var minute = 0

    private fun cellsWithTasks(): List<CellId> = device.state.cells.values.filter { it.taskId != null }.map { it.id }

    fun actOneMinute(nowMillis: Long) {
        val cells = cellsWithTasks()
        if (cells.isEmpty()) return
        repeat(editsPerMinute) { e ->
            val k = (minute * 31 + e * 17 + seed) and 0x7fffffff
            val cell = cells[k % cells.size]
            // Select it, the way a click does.
            device.dispatch(SchedulerIntent.ClickCell(cell, ctrl = false, shift = false, visibleOrder = cells))
            // Type a new title into it, one character at a time, and commit.
            val title = "Renamed ${k % 997} at $minute"
            device.dispatch(SchedulerIntent.BeginEdit(cell))
            for (i in 1..title.length) device.dispatch(SchedulerIntent.UpdateEditText(title.take(i)))
            device.dispatch(SchedulerIntent.ExitEdit(EditExitNavigation.Down))
            // Selection and window changes are several times more frequent than edits.
            repeat(4) { j -> device.dispatch(SchedulerIntent.ClickCell(cells[(k + j * 7) % cells.size], ctrl = false, shift = false, visibleOrder = cells)) }
            device.dispatch(SchedulerIntent.FocusWindow(if ((k and 1) == 0) HistoryWindow.Calendar else HistoryWindow.Tree))
        }
        val any = device.state.cells[cells[(minute * 13 + seed) % cells.size]]!!.taskId!!
        if (minute % 5 == 0) device.dispatch(SchedulerIntent.ToggleExpand(cells[(minute + seed) % cells.size]))
        if (minute % 20 == 0) {
            // A calendar block every 20 minutes: 30 a day, every day. (Every 3 minutes would be 73,000 a year.)
            device.dispatch(
                SchedulerIntent.AddTaskPanel(any, "block", nowMillis + (minute + 60) * 60_000L, nowMillis + (minute + 90) * 60_000L, PanelPins(existence = true)),
            )
        }
        if (minute % 10 == 0) device.dispatch(SchedulerIntent.SetTaskMinimumTime(any, 15 + minute % 30))
        minute++
    }

    @Suppress("unused")
    private fun taskOf(cell: CellId): TaskId? = device.state.cells[cell]?.taskId
}

/**
 * User rule 2026-12-16: **what the heavy user does with the windows of [device]**, now that each device's windows are rows
 * of the account (`SchedulerState.deviceWindows`, published by `App` at every placement write). [launch] is the app
 * starting: the device row, four open windows and the view rows (the lateral menu's items, the windows' names and
 * colours), each sized as the release account's are (a menu of a dozen buttons ~1.5 KB, a Search configuration a few
 * hundred bytes). [actOneMinute] is the heavy hour, above anything the release account's own window history shows: a
 * window moved or resized every 10 minutes, a Search bar typed into (twelve characters, one publish a keystroke, as
 * `App` writes the configuration at each) every 30, a per-object window opened and later closed every hour. A switch
 * between windows publishes nothing: the stacking order is not published (`publishedDeviceWindows`).
 */
class WindowsUser(private val device: QuotaScenario.Device, private val nowMillis: () -> Long) {
    private var minute = 0
    private val open = LinkedHashMap<String, org.example.project.scheduler.domain.DeviceWindow>()

    private val tag: String = device.asThisDevice { SchedulerState.deviceIdTag() }

    private fun row(window: String, x: Float = 0f, visible: Boolean = true, config: String? = null) =
        org.example.project.scheduler.domain.DeviceWindow(
            org.example.project.scheduler.domain.DeviceWindows.idOf(tag, window), x = x, y = 80f, width = 640f, height = 480f,
            visible = visible, config = config, atMillis = nowMillis(),
        )

    private fun search(query: String) =
        org.example.project.scheduler.domain.SearchDomain.Config(
            query = query,
            kinds = setOf(org.example.project.scheduler.domain.SearchDomain.Kind.Task, org.example.project.scheduler.domain.SearchDomain.Kind.Window),
            added = listOf("Task/task/user/12.k3x9", "Task/task/user/40.k3x9", "Window/Calendar"),
        ).encode()

    private fun publish() {
        val rows = open.values.toList()
        device.dispatch(SchedulerIntent.PublishDeviceWindows(rows, whole = true))
    }

    fun launch() {
        open[org.example.project.scheduler.domain.DeviceWindows.DEVICE_ROW] = row(org.example.project.scheduler.domain.DeviceWindows.DEVICE_ROW, config = "Desktop")
        open["Search"] = row("Search", 10f, config = search(""))
        open["Search#2"] = row("Search#2", 300f, config = search("tea"))
        open["Calendar"] = row("Calendar", 600f)
        open["History"] = row("History", 900f)
        open["LateralMenu"] = row("LateralMenu", visible = false, config = "{\"buttons\":[" + (1..12).joinToString(",") { "{\"id\":\"b$it\",\"window\":\"Search#$it\",\"title\":\"Button number $it\",\"layout\":{\"x\":${it * 10},\"y\":0,\"w\":640,\"h\":480}}" } + "]}")
        open["TabTitles"] = row("TabTitles", visible = false, config = "{\"Search#2\":\"Teas to buy\",\"Search\":\"Everything\"}")
        open["WindowColors"] = row("WindowColors", visible = false, config = "{\"Search#2\":\"#FF8800\"}")
        publish()
    }

    fun actOneMinute() {
        if (minute % 10 == 0) {
            open["Search#2"] = open.getValue("Search#2").let { it.copy(x = it.x + 37f, width = it.width + 5f, atMillis = nowMillis()) }
            publish()
        }
        if (minute % 30 == 15) {
            val query = "green teas $minute".take(12)
            for (i in 1..query.length) {
                open["Search"] = open.getValue("Search").copy(config = search(query.take(i)), atMillis = nowMillis())
                publish()
            }
        }
        if (minute % 60 == 20) {
            open["TaskEdit#${minute + 3}"] = row("TaskEdit#${minute + 3}", 400f, config = "{\"kind\":\"TaskEdit\",\"id\":\"task/user/12.k3x9\"}")
            publish()
        }
        if (minute % 60 == 50) {
            open.keys.filter { it.startsWith("TaskEdit#") }.forEach { open.remove(it) }
            publish()
        }
        minute++
    }
}
