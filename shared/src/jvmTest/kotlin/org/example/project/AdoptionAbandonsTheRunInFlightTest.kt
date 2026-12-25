package org.example.project

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.sync.PeerMessage
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/scheduler/scheduler_requirements.md`: *"If the generator is called to run again while it is already running, the
 * previous run is cancelled and the new one starts"* — and the rules another device published, taken in, replace this
 * device's run. A fill already inside its reduction when that happens must not land over them: it finishes on its
 * thread, loses the compare-and-set to the adopted plan, and the view model reduces the same intent again — on the
 * adopted plan. Until 2026-12-06 the adoption cancelled the run's job without abandoning its generation, so that second
 * reduction re-planned over the rules it had just been given.
 */
class AdoptionAbandonsTheRunInFlightTest {
    private val T0 = 1_700_000_000_000L
    private val MIN = 60_000L

    @Test
    fun rules_taken_in_are_not_planned_over_by_the_run_they_replaced() = runTest {
        val planners = java.util.concurrent.ConcurrentHashMap.newKeySet<Thread>()
        val pool = Executors.newFixedThreadPool(2) { run -> Thread(run).also { planners += it } }
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = T0 + scheduler.currentTime
                },
                scope = backgroundScope,
                planDispatcher = pool.asCoroutineDispatcher(),
                deviceKind = DeviceKind.Desktop,
                screenActive = { true },
            )
        // An output seam the engine sets and [SchedulerReducer.releaseEngineSeams] does not reset: put back as found.
        val recordSeam = SchedulerReducer.recordSchedulerRun
        try {
            engine.start()
            val cell = vm.state.value.lists[vm.state.value.rootListId]!!.cellIds.first()
            vm.dispatch(SchedulerIntent.SetCellTitle(cell, "Task A"))
            val task = vm.state.value.tasks.keys.first()
            vm.dispatch(SchedulerIntent.SetTaskMinimumTime(task, 45))

            // Hold this device's fill INSIDE its reduction (past its first checkpoint), on the plan thread.
            val inside = CountDownLatch(1)
            val release = CountDownLatch(1)
            val calls = AtomicInteger()
            val engineSeam = SchedulerReducer.frozenScreenBreaks
            val log = java.util.Collections.synchronizedList(ArrayList<String>())
            SchedulerReducer.frozenScreenBreaks = {
                // (the engine's own steps ask it too, on this thread)
                if (Thread.currentThread() in planners && calls.incrementAndGet() == 1) {
                    inside.countDown()
                    release.await(20, TimeUnit.SECONDS)
                }
                engineSeam()
            }
            advanceTimeBy(1_001)
            runCurrent()
            assertTrue(inside.await(20, TimeUnit.SECONDS), "the run never reached its fill")

            // The elected device's rules arrive: one run of the task, three hours ahead.
            val now = T0 + scheduler.currentTime
            val start = now + 180 * MIN
            val rules =
                PeerMessage.Rules(
                    "leader", "leader-1", 1, now, now + 240 * MIN, 0,
                    listOf(PeerMessage.placementOf(task, start, start + 30 * MIN, null, emptyList())), null,
                )
            // While the fill is held nothing else reduces, so the next state published is the adoption's.
            val before = vm.state.value
            engine.adoptRules(rules, keepHead = false)
            runCurrent()
            val deadline = System.currentTimeMillis() + 20_000
            // (No `runCurrent` from here to the end: the engine's other coroutines — the horizon watcher's extension, which
            // starts a run of its own and so abandons the replaced one too — wait, as they may in production.)
            while (vm.state.value === before && System.currentTimeMillis() < deadline) Thread.sleep(20)
            val adopted = vm.state.value
            assertTrue(adopted !== before, "the adopted rules never landed")
            fun plan(state: org.example.project.scheduler.state.SchedulerState) =
                state.panels.filter { it.auto && it.taskId != null && it.endEpochMillis > now }
                    .map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.second }

            val engineAbandoned = SchedulerReducer.planAbandoned
            SchedulerReducer.planAbandoned = { g -> engineAbandoned(g).also { log += "abandoned($g)=$it" } }
            // Every run recorded from here on, and every abandonment asked: the replaced run's must answer true.
            val engineRecord = SchedulerReducer.recordSchedulerRun
            SchedulerReducer.recordSchedulerRun = { r -> log += "run ${r.kind}"; engineRecord(r) }
            // Let the replaced fill finish, and every reduction it leads to.
            release.countDown()
            pool.shutdown()
            pool.awaitTermination(20, TimeUnit.SECONDS)

            // What the adoption laid stays as it was laid; the horizon watcher may extend it past its end (a run of its own).
            fun window(state: org.example.project.scheduler.state.SchedulerState) = plan(state).filter { it.second < rules.horizonMillis }
            assertTrue(log.none { it == "run Replan" }, "the replaced run re-planned over the adopted rules: $log")
            assertTrue(window(vm.state.value) == window(adopted), "the adopted rules were changed: $log")
        } finally {
            pool.shutdownNow()
            SchedulerReducer.releaseEngineSeams()
            SchedulerReducer.recordSchedulerRun = recordSeam
        }
    }
}
