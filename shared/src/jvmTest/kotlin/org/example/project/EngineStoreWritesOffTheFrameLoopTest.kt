package org.example.project

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.persistence.ActiveSessionRecord
import org.example.project.scheduler.persistence.ActiveSessionStore
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.SystemAppClock

/**
 * 2026-12-28: an edit froze the window up to 2 s. Its save holds the database's one write lock, and the engine wrote
 * the banked breaks and this device's session from the frame loop, which waited for it. With a store dispatcher
 * ([SchedulerEngine]'s `storeDispatcher`, given by every host) no row of the engine's is written on that thread.
 */
class EngineStoreWritesOffTheFrameLoopTest {
    private val ui = Executors.newSingleThreadExecutor { Thread(it, "frame-loop") }
    private val scope = CoroutineScope(SupervisorJob() + ui.asCoroutineDispatcher())

    @AfterTest
    fun stop() {
        scope.cancel()
        ui.shutdown()
        ui.awaitTermination(10, TimeUnit.SECONDS)
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
    }

    @Test
    fun the_engine_writes_its_rows_off_the_frame_loop() {
        val writers = Collections.synchronizedList(ArrayList<String>())
        val breaksWritten = CountDownLatch(1)
        val sessionWritten = CountDownLatch(1)
        val store =
            object : FrozenScreenBreakStore, ActiveSessionStore {
                override fun loadFrozenScreenBreaks(): FrozenScreenBreaks? = null
                override fun saveFrozenScreenBreaks(
                    added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long,
                    removed: List<BankedBreak>, machine: BreakMachine.State?,
                ) {
                    writers += "breaks on ${Thread.currentThread().name}"
                    breaksWritten.countDown()
                }
                override fun loadActiveSessions(): List<ActiveSessionRecord> = emptyList()
                override fun deleteActiveSessionsForDevice(deviceId: String) = Unit
                override fun saveActiveSessions(records: List<ActiveSessionRecord>) {
                    writers += "session on ${Thread.currentThread().name}"
                    sessionWritten.countDown()
                }
            }
        val vm = TaskSchedulerViewModel(initial = SchedulerState.empty().copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS), store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm, clock = SystemAppClock, scope = scope, planDispatcher = Dispatchers.Default, storeDispatcher = Dispatchers.Default,
                runReachMillis = 60 * 60_000L, screenActive = { true }, speak = {}, frozenBreakStore = store, activeSessionStore = store,
            )
        ui.submit { engine.start() }.get(30, TimeUnit.SECONDS)
        assertTrue(breaksWritten.await(30, TimeUnit.SECONDS), "the banked breaks are written: $writers")
        assertTrue(sessionWritten.await(30, TimeUnit.SECONDS), "this device's session is written: $writers")
        assertEquals(emptyList(), writers.toList().filter { "frame-loop" in it }, "no row is written on the frame loop")
    }
}
