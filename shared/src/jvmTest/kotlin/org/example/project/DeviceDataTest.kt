package org.example.project

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.example.project.quota.FakeSupabase
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.persistence.DeviceDataCarry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.SqlDelightSchedulerStore
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.db.SchedulerDatabase
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.AccountInfo
import org.example.project.scheduler.sync.DeviceData
import org.example.project.scheduler.sync.EntityRows
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SnapshotChangeSubscription
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.scheduler.sync.SyncState
import org.example.project.scheduler.ui.OnlineContent
import org.example.project.scheduler.ui.TaskSchedulerViewModel

/** `docs/invariants/sync-and-accounts.md` § *Signing in from a guest account asks* (user 2026-12-22). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class DeviceDataTest {
    @AfterTest
    fun reset() {
        SchedulerReducer.deviceId = { SchedulerReducer.LOCAL_DEVICE_ID }
    }

    private val t0 = 1_788_343_200_000L

    private fun fresh() = TaskSchedulerViewModel.prepareLoadedState(SchedulerState.empty())

    private fun SchedulerState.act(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }

    private fun SchedulerState.titles() = tasks.values.map { it.title }.filter { it.isNotBlank() }.sorted()

    private fun SchedulerState.idOf(title: String) = tasks.values.first { it.title == title }.id

    private fun payload(state: SchedulerState) = SchedulerStateCodec.syncFingerprint(state).statePayload

    /** Everything a user makes, its ids the ones the account's own hold too: both start from the same counters. */
    private fun filled(name: String, blockAt: Long = if (name == "guest") t0 + 7_200_000L else t0): SchedulerState {
        var s = fresh().act(SchedulerIntent.CreateTask("$name task"), SchedulerIntent.CreateCategory("$name category"))
        val task = s.idOf("$name task")
        s = s.act(
            SchedulerIntent.AttachTaskCategory(task, s.categories.first { it.title == "$name category" }.id),
            SchedulerIntent.AddTaskPanel(task, "$name task", blockAt, blockAt + 3_600_000L, PanelPins(existence = true, position = true)),
        )
        return s.copy(
            alarms = listOf(AlarmEntry(id = "alarm-1", label = "$name alarm", timeOfDayMinutes = 450)),
            chores = listOf(ChoreEntry(title = "$name reminder", spanDays = 3.0, id = "reminder-1")),
            mdElements = listOf(MdElement(id = "md-1", text = "see alarm-1", of = listOf("Task/${task.value}"))),
            elementLinks = s.elementLinks + ElementLink("Task/${task.value}>Alarm/alarm-1", "Task/${task.value}", "Alarm/alarm-1", 0.0),
        )
    }

    @Test
    fun an_untouched_guest_has_nothing_to_ask_about() {
        assertNull(DeviceData.summary(fresh(), fresh()))
        val said = assertNotNull(DeviceData.summary(filled("guest"), fresh()))
        for (part in listOf("1 task", "1 calendar block", "1 reminder", "1 alarm", "1 category", "1 md element")) assertTrue(part in said, said)
    }

    @Test
    fun adding_an_untouched_guest_changes_nothing() {
        val account = filled("account")
        assertEquals(payload(account), payload(DeviceData.into(account, payload(fresh()), "guest-1", fresh())))
    }

    @Test
    fun both_sides_keep_everything_though_their_ids_are_the_same() {
        val account = filled("account").copy(soundVolume = 0.3)
        val guest = filled("guest").copy(soundVolume = 0.8)
        assertEquals(account.idOf("account task"), guest.idOf("guest task"), "the premise: one id, two tasks")

        val both = DeviceData.into(account, payload(guest), "guest-1", fresh())

        assertTrue(both.titles().containsAll(listOf("account task", "guest task")), both.titles().toString())
        assertEquals(setOf("account alarm", "guest alarm"), both.alarms.map { it.label }.toSet())
        assertEquals(setOf("account reminder", "guest reminder"), both.chores.map { it.title }.toSet())
        assertEquals(0.3, both.soundVolume, "a setting stays the account's")
        assertEquals(fresh().quotas.map { it.id }, both.quotas.map { it.id }, "what the app puts in every account is not doubled")

        // Each reference still names its own side's thing.
        for (side in listOf("account", "guest")) {
            val task = both.tasks.getValue(both.idOf("$side task"))
            assertTrue(both.categories.first { it.title == "$side category" }.id in task.categoryIds)
            assertEquals(task.id, both.panels.single { it.title == "$side task" }.taskId)
            assertTrue(both.mdElements.any { it.of == listOf("Task/${task.id.value}") && it.text == "see alarm-1" }, "words are not ids")
            val alarm = both.alarms.first { it.label == "$side alarm" }.id
            assertTrue(both.elementLinks.any { it.id == "Task/${task.id.value}>Alarm/$alarm" && it.child == "Alarm/$alarm" })
        }
        // The account's own rows are what they were, but the root's, which has one more child.
        val before = EntityRows.split(payload(account))
        val after = EntityRows.split(payload(both))
        val moved = before.filter { (key, value) -> key.kind != EntityRows.FIELD_KIND && after[key] != value }.keys
        assertEquals(setOf("task/root", "list/root"), moved.map { it.id }.toSet())

        assertEquals(payload(both), payload(DeviceData.into(both, payload(guest), "guest-1", fresh())), "added twice, there once")
    }

    /** `scheduler requirements.md`: *"Where edits contradict each other … the newer one wins"* — and the older one is there under it. */
    @Test
    fun a_block_of_each_at_one_place_leaves_the_newer_on_the_line() {
        var at = t0 - 86_400_000L
        SchedulerReducer.clock = object : org.example.project.time.AppClock { override fun nowMillis() = at }
        try {
            for ((older, newer) in listOf("account" to "guest", "guest" to "account")) {
                val sides = HashMap<String, SchedulerState>()
                for (side in listOf(older, newer)) { at += 60_000L; sides[side] = filled(side, blockAt = t0) }
                val both = DeviceData.into(sides.getValue("account"), payload(sides.getValue("guest")), "guest-1", fresh())
                assertEquals(listOf("$newer task"), both.panels.filter { !it.auto && it.title.endsWith(" task") }.map { it.title })
                assertEquals(listOf("$older task"), both.hiddenPanels.map { it.panel.title })
            }
        } finally {
            SchedulerReducer.clock = org.example.project.time.SystemAppClock
        }
    }

    // ----- the whole way, against the server ------------------------------------------------------------------------

    private class NoSocket : SnapshotChangeSubscription {
        override fun start() = Unit

        override fun setAccount(userId: String?) = Unit
    }

    private inner class Device(id: String, server: FakeSupabase, test: TestScope, val store: SqlDelightSchedulerStore = store(id), guestNeedsServer: Boolean = false) {
        val dispatcher = StandardTestDispatcher(test.testScheduler)
        val sync = SchedulerSyncEngine(RemoteSnapshotClient(SupabaseConfig("https://d.supabase.co", "anon"), HttpClient(server.engine(dispatcher))), store, activeSessionStore = store, clock = { t0 }, guestNeedsServer = guestNeedsServer)
        val vm = TaskSchedulerViewModel(store = store, saveDispatcher = dispatcher, syncEngine = sync, startupLogin = { null }, snapshotSubscription = NoSocket())
    }

    private fun store(id: String) =
        SqlDelightSchedulerStore(SchedulerDatabase(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), SchedulerDatabase.Schema)))
            .also { it.saveSyncMeta(SyncMeta(deviceId = id)) }

    private fun TestScope.accountWithATask(server: FakeSupabase) {
        val desk = Device("desk", server, this)
        advanceUntilIdle()
        desk.vm.dispatch(SchedulerIntent.CreateTask("account task"))
        advanceUntilIdle()
        desk.vm.createAccount("a@b.c", "pw")
        advanceUntilIdle()
    }

    private fun TestScope.phoneSignsIn(server: FakeSupabase, add: Boolean): Device {
        val phone = Device("phone", server, this)
        advanceUntilIdle()
        phone.vm.dispatch(SchedulerIntent.CreateTask("guest task"))
        advanceUntilIdle()
        assertEquals("1 task", phone.vm.deviceDataSummary())
        phone.vm.signIn("a@b.c", "pw", addDeviceData = add)
        advanceUntilIdle()
        assertNull(phone.vm.deviceDataSummary(), "an account with credentials is never asked about")
        return phone
    }

    @Test
    fun the_guest_data_reaches_the_account_and_its_other_devices() = runTest {
        val server = FakeSupabase({ t0 })
        accountWithATask(server)
        val phone = phoneSignsIn(server, add = true)
        assertTrue(phone.vm.state.value.titles().containsAll(listOf("account task", "guest task")), phone.vm.state.value.titles().toString())
        assertNull(phone.store.loadDeviceDataCarry())

        val third = Device("third", server, this)
        advanceUntilIdle()
        third.vm.signIn("a@b.c", "pw")
        advanceUntilIdle()
        assertTrue(third.vm.state.value.titles().containsAll(listOf("account task", "guest task")), third.vm.state.value.titles().toString())
    }

    @Test
    fun left_behind_it_stays_out_of_the_account() = runTest {
        val server = FakeSupabase({ t0 })
        accountWithATask(server)
        val titles = phoneSignsIn(server, add = false).vm.state.value.titles()
        assertTrue("account task" in titles && "guest task" !in titles, titles.toString())
    }

    /** The app closed before the account's rows were pulled: the next launch adds what was waiting. */
    @Test
    fun what_was_waiting_is_added_at_the_next_launch() = runTest {
        val server = FakeSupabase({ t0 })
        accountWithATask(server)
        val phone = phoneSignsIn(server, add = false)
        phone.store.saveDeviceDataCarry(DeviceDataCarry("guest-9", phone.sync.account.value!!.userId, payload(filled("guest"))))

        val again = Device("phone", server, this, phone.store)
        advanceUntilIdle()
        val titles = again.vm.state.value.titles()
        assertTrue(titles.containsAll(listOf("account task", "guest task")), titles.toString())
        assertNull(again.store.loadDeviceDataCarry())
    }

    // ----- § This device only: nothing is sent before there is an account --------------------------------------------

    private fun FakeSupabase.dataWrites() =
        listOf("scheduler_entity", "history_unit", "device_active_session", "claude_log_entry").sumOf { table(it).writes }

    private fun session(device: String) =
        org.example.project.scheduler.persistence.ActiveSessionRecord(deviceId = device, kind = "desktop", startMillis = t0 - 600_000L, endMillis = t0 - 60_000L, updatedAtMillis = t0)

    @Test
    fun a_computer_in_no_account_asks_the_server_nothing_then_sends_everything() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this)
        advanceUntilIdle()
        desk.store.saveActiveSessions(listOf(session("desk")))
        desk.vm.dispatch(SchedulerIntent.CreateTask("my task"))
        advanceUntilIdle()
        desk.vm.syncNow()
        advanceUntilIdle()
        assertEquals(0L, server.requests, "nothing at all reached the server: ${server.requestsByCall}")
        assertEquals(SyncState.Idle, desk.sync.state.value)
        assertEquals(listOf(""), desk.store.loadDeviceAccountLog().map { it.accountId })

        desk.vm.createAccount("a@b.c", "pw")
        advanceUntilIdle()
        val user = desk.sync.account.value!!.userId
        assertTrue("my task" in desk.vm.state.value.titles(), "the data is the account's")
        assertEquals(setOf(user), desk.store.loadDeviceAccountLog().map { it.accountId }.toSet(), "and so is the device's past")
        assertTrue(server.table("history_unit").writes > 0 && server.table("device_active_session").writes > 0, server.requestsByCall.toString())

        val other = Device("other", server, this)
        advanceUntilIdle()
        other.vm.signIn("a@b.c", "pw")
        advanceUntilIdle()
        assertTrue("my task" in other.vm.state.value.titles(), other.vm.state.value.titles().toString())
    }

    @Test
    fun a_phone_in_no_account_reaches_the_server_for_the_pause_cue_only() = runTest {
        val server = FakeSupabase({ t0 })
        val phone = Device("phone", server, this, guestNeedsServer = true)
        advanceUntilIdle()
        phone.store.saveActiveSessions(listOf(session("phone")))
        phone.vm.dispatch(SchedulerIntent.CreateTask("my task"))
        advanceUntilIdle()
        phone.sync.publishPresence(org.example.project.scheduler.sync.PresenceState("phone"))
        phone.sync.publishNextBreak(org.example.project.scheduler.sync.NextBreakState(t0 + 1, t0 + 2))
        phone.sync.publishBreakLength(120_000)
        assertEquals(1L, server.table("break_config").writes, "the cue's too")
        assertTrue(phone.sync.isGuest && phone.sync.signedIn, "the cue has its account")
        assertTrue(server.requestsByCall.keys.any { "publish_presence" in it } && server.requestsByCall.keys.any { "publish_next_break" in it }, server.requestsByCall.toString())
        assertEquals(0L, server.dataWrites(), server.requestsByCall.toString())
        assertNull(phone.sync.realtimeAuth(), "no socket")
        assertNull(phone.vm.syncClaudeLogs(emptyList(), 0L))

        val guest = phone.sync.account.value!!.userId
        phone.vm.createAccount("a@b.c", "pw")
        advanceUntilIdle()
        assertEquals(guest, phone.sync.account.value!!.userId)
        assertTrue(server.table("history_unit").writes > 0 && server.table("device_active_session").writes > 0, server.requestsByCall.toString())
        val other = Device("other", server, this)
        advanceUntilIdle()
        other.vm.signIn("a@b.c", "pw")
        advanceUntilIdle()
        assertTrue("my task" in other.vm.state.value.titles(), other.vm.state.value.titles().toString())
    }

    @Test
    fun signing_out_shows_what_was_left_behind_and_not_what_was_added() = runTest {
        for (add in listOf(true, false)) {
            val server = FakeSupabase({ t0 })
            accountWithATask(server)
            val device = phoneSignsIn(server, add)
            device.vm.signOut()
            advanceUntilIdle()
            assertEquals(if (add) null else "1 task", device.vm.deviceDataSummary(), "added: $add")
            assertTrue("account task" !in device.vm.state.value.titles())
        }
    }

    @Test
    fun the_other_devices_of_an_account_are_read_again_when_it_is_signed_in_to_again() = runTest {
        val server = FakeSupabase({ t0 })
        val desk = Device("desk", server, this)
        advanceUntilIdle()
        desk.store.saveActiveSessions(listOf(session("desk")))
        desk.vm.createAccount("a@b.c", "pw")
        advanceUntilIdle()
        val other = Device("other", server, this)
        advanceUntilIdle()
        fun peers() = other.store.loadActiveSessions().map { it.deviceId }
        other.vm.signIn("a@b.c", "pw")
        advanceUntilIdle()
        assertEquals(listOf("desk"), peers())
        other.vm.signOut()
        advanceUntilIdle()
        assertEquals(emptyList(), peers(), "no other device is this device's own")
        other.vm.signIn("a@b.c", "pw")
        advanceUntilIdle()
        assertEquals(listOf("desk"), peers())
    }

    // ----- the question ---------------------------------------------------------------------------------------------

    private fun signInWith(held: String?, answer: String?): Pair<List<String>, List<Boolean>> {
        val calls = ArrayList<Boolean>()
        val scene = onEdt {
            androidx.compose.ui.ImageComposeScene(600, 900, density = androidx.compose.ui.unit.Density(1f)) {
                androidx.compose.material3.MaterialTheme {
                    OnlineContent(SyncState.Idle, AccountInfo("g", null), false, {}, { _, _, add -> calls += add }, { _, _ -> }, {}, {}, { held })
                }
            }
        }
        try {
            var time = 0L
            fun render() = repeat(4) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            fun nodes() = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) } }
            fun texts(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            fun press(label: String) {
                val node = nodes().first { label in texts(it) && it.config.getOrNull(SemanticsActions.OnClick) != null }
                onEdt { node.config[SemanticsActions.OnClick].action!!.invoke() }
                render()
            }
            render()
            for (text in listOf("a@b.c", "pw")) {
                val field = nodes().filter { it.config.getOrNull(SemanticsActions.SetText) != null }[if (text == "pw") 1 else 0]
                onEdt { field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)) }
                render()
            }
            press("Already have an account? Sign in")
            val shown = nodes().flatMap(::texts)
            if (answer != null) press(answer)
            return shown to calls
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun signing_in_asks_only_when_the_device_holds_something() {
        assertEquals(listOf(false), signInWith(held = null, answer = null).second)
        val (shown, calls) = signInWith(held = "3 tasks, 1 alarm", answer = null)
        assertEquals(emptyList(), calls, "nothing happens before the answer")
        assertTrue(shown.any { "3 tasks, 1 alarm" in it }, shown.toString())
        assertEquals(listOf(true), signInWith("3 tasks", "Add it and sign in").second)
        assertEquals(listOf(false), signInWith("3 tasks", "Leave it behind and sign in").second)
        assertEquals(emptyList(), signInWith("3 tasks", "Cancel").second)
    }
}
