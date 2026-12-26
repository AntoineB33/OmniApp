package org.example.project

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.PersistedSnapshot
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.persistence.SchedulerStore
import org.example.project.scheduler.persistence.SyncMeta
import org.example.project.scheduler.persistence.SyncMetaStore
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.RemoteSnapshotClient
import org.example.project.scheduler.sync.SchedulerSyncEngine
import org.example.project.scheduler.sync.SnapshotChangeSubscription
import org.example.project.scheduler.sync.SupabaseConfig
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"As soon as $i_c$ has a schedule that is obviously wrong or doesn't
 * satisfy docs\scheduler\, the instantaneous scheduler starts. When it runs, it almost instantly publishes a generated
 * script so that $i_r$ has a scheduler that is not obviously wrong and satisfies docs\scheduler\"* — on the device a
 * change of the rules ARRIVES at too (`docs/invariants/scheduler.md` § *Progressive Calculation*, **a change another
 * device made**). A pulled snapshot carries no generated plan: the device holds nothing of the old rules' plan ahead of
 * the line, and its calendar draws the instant schedule of the rules the change brought, from the line on — before the
 * elected device's rules arrive, and with nothing laid (or banked, or sent) by this one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PulledChangeTest {
    private val previousDeviceId = SchedulerReducer.deviceId
    private val previousClock = SchedulerReducer.clock
    private val HOUR = 3_600_000L
    private val now = (1_800_000_000_000L / (24 * HOUR)) * (24 * HOUR) + 10 * HOUR

    @AfterTest
    fun restore() {
        SchedulerReducer.deviceId = previousDeviceId
        SchedulerReducer.clock = previousClock
    }

    private class Meta : SyncMetaStore {
        private var meta: SyncMeta? = SyncMeta(deviceId = "d", accessToken = "at", refreshToken = "rt", userId = "user-1", email = "e@f.g")
        override fun loadSyncMeta(): SyncMeta? = meta
        override fun saveSyncMeta(meta: SyncMeta) {
            this.meta = meta
        }
    }

    private class Store : SchedulerStore {
        override fun load(): PersistedSnapshot? = null
        override fun save(snapshot: PersistedSnapshot) = Unit
    }

    private class Subscription : SnapshotChangeSubscription {
        override fun start() = Unit
        override fun setAccount(userId: String?) = Unit
    }

    private inner class Engine :
        SchedulerSyncEngine(
            RemoteSnapshotClient(SupabaseConfig("https://test.supabase.co", "anon-key"), HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })),
            Meta(),
            Json { ignoreUnknownKeys = true },
        ) {
        var applyRemote: ((PersistedSnapshot, PersistedSnapshot?) -> Boolean)? = null

        override fun bind(localSnapshot: () -> PersistedSnapshot, applyRemote: (pulled: PersistedSnapshot, over: PersistedSnapshot?) -> Boolean) {
            this.applyRemote = applyRemote
            super.bind(localSnapshot, applyRemote)
        }

        override suspend fun reconcile() = Unit
    }

    /** Two tasks, planned under the rules before the change: the plan this device holds. */
    private fun planned(vm: TaskSchedulerViewModel): SchedulerState {
        val root = vm.state.value.rootListId
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task B"))
        vm.dispatch(SchedulerIntent.SetSleepSchedule(SleepSchedule(sleepDurationMinutes = 0), now / (24 * HOUR)))
        vm.dispatch(SchedulerIntent.RefreshSchedule(now, now + 2 * HOUR))
        return vm.state.value
    }

    @Test
    fun a_pulled_change_of_the_rules_leaves_no_plan_of_the_old_ones_and_the_calendar_draws_the_new_from_the_line() {
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now
        }
        val dispatcher = StandardTestDispatcher()
        runTest(dispatcher) {
            val engine = Engine()
            val vm = TaskSchedulerViewModel(store = Store(), saveDispatcher = dispatcher, syncEngine = engine, startupLogin = { null }, snapshotSubscription = Subscription())
            advanceUntilIdle()
            val before = planned(vm)
            assertTrue(SchedulerDomain.planInForce(before, now).isNotEmpty(), "the device holds a plan ahead of the line")

            // Another device removes Task B from the plan's reach: its minimum time is now zero, and it is done.
            val b = before.tasks.values.first { it.title == "Task B" }
            val elsewhere = SchedulerReducer.reduce(before, SchedulerIntent.SetTaskMinimumTime(b.id, 0))
            engine.applyRemote!!(SchedulerStateCodec.syncFingerprint(elsewhere), null)
            advanceUntilIdle()
            val pulled = vm.state.value
            assertEquals(SchedulerDomain.schedulingSignature(elsewhere), SchedulerDomain.schedulingSignature(pulled), "the change arrived")

            // Nothing of the old rules' plan is held ahead of the line…
            assertEquals(emptyList(), SchedulerDomain.planInForce(pulled, now), "no run of the old plan ahead of the line")
            val front = SchedulerDomain.firstFreeMoment(pulled.panels, now)
            assertEquals(now, front, "the definitive front is the line")
            // …so every window draws the instant schedule of the new rules from the line on, and it is not bare there.
            val drawn = SchedulerDomain.instantDisplayPlan(pulled, now, front, now, now + HOUR, TimeZone.UTC)
            val fresh = SchedulerDomain.instantDisplayPlan(elsewhere.copy(panels = pulled.panels), now, front, now, now + HOUR, TimeZone.UTC)
            val runs = drawn.filter { it.taskId != null && !it.isRestrictivePeriod && it.endEpochMillis > now }
            assertTrue(runs.isNotEmpty() && runs.minOf { it.startEpochMillis } == now + 20_000L, "a task right after the 20s break the line begins with, none having been taken: ${runs.take(3).map { it.title to (it.startEpochMillis - now) / 60_000 }}")
            assertEquals(
                fresh.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) },
                drawn.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) },
                "what is drawn is the instant scheduler's answer under the rules the change brought",
            )
        }
    }

    /**
     * *"The generated script is changed only when the generator finds a new one or the user edits it"*: a pull that
     * changes no rule is neither, so this device keeps its script and what it placed.
     */
    @Test
    fun a_pulled_change_of_no_rule_leaves_the_script_in_force_and_its_plan() {
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now
        }
        val dispatcher = StandardTestDispatcher()
        runTest(dispatcher) {
            val engine = Engine()
            val vm = TaskSchedulerViewModel(store = Store(), saveDispatcher = dispatcher, syncEngine = engine, startupLogin = { null }, snapshotSubscription = Subscription())
            advanceUntilIdle()
            val before = planned(vm)
            val elsewhere = SchedulerReducer.reduce(before, SchedulerIntent.SetSoundVolume(0.25))
            engine.applyRemote!!(SchedulerStateCodec.syncFingerprint(elsewhere), null)
            advanceUntilIdle()
            val pulled = vm.state.value
            assertEquals(0.25, pulled.soundVolume, "the change arrived")
            assertTrue(!before.script.isInitial)
            assertEquals(before.script, pulled.script, "the script in force is the one that was")
            assertEquals(SchedulerDomain.planInForce(before, now), SchedulerDomain.planInForce(pulled, now), "with what it placed")
            assertEquals(before.panels.count { it.screenBreak }, pulled.panels.count { it.screenBreak })
        }
    }
}
