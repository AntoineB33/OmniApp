package org.example.project

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.platform.DeviceSleepGap
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * **A launch after the app was closed** (`docs/scheduler/scheduler_requirements.md` l. 3, 86, 114, 126; 2026-12-11).
 *
 * The chip is at the clock; the instantaneous scheduler's ten seconds are published at once, on the line as loaded; the
 * walk through the closed stretch is a calculation behind the display — the window shows the line it began from, an edit
 * made meanwhile waits for it — and its result, the edit included, is shown at once when it ends.
 *
 * Until then the walk ran first, on the main thread, and the window froze for all of it (7.5 s on a copy of the release
 * account); the first ten seconds were published at its end.
 */
class LaunchBehindTheDisplayTest {
    private val SEC = 1_000L
    private val MIN = 60_000L
    private val T0 = 1_700_000_000_000L
    private val CLOSED = T0 - 3 * 60 * MIN

    @AfterTest
    fun resetSeams() {
        SchedulerReducer.frozenScreenBreaks = { null }
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
    }

    private class MemoryStore(var frozen: FrozenScreenBreaks?) : FrozenScreenBreakStore {
        override fun loadFrozenScreenBreaks() = frozen
        override fun saveFrozenScreenBreaks(
            added: List<BankedBreak>,
            untilMillis: Long,
            lineMillis: Long,
            pruneBeforeMillis: Long,
            removed: List<BankedBreak>,
            machine: BreakMachine.State?,
        ) {}
    }

    private fun waitFor(what: String, seconds: Long = 20, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + seconds * 1000
        while (!condition()) {
            assertTrue(System.currentTimeMillis() < deadline, what)
            Thread.sleep(5)
        }
    }

    @Test
    fun the_ten_seconds_come_first_and_the_walk_is_shown_at_once_with_what_was_edited_meanwhile() {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        s = s.copy(sleep = SleepSchedule(sleepDurationMinutes = 0), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val machine =
            BreakMachine.State(
                atMillis = CLOSED,
                baseMode = DynamicPeriods.MODE_AT_SCREEN,
                bars = mapOf(
                    DynamicPeriods.LABEL_20S to CLOSED + 20 * MIN,
                    DynamicPeriods.LABEL_5MIN to CLOSED + 60 * MIN,
                    DynamicPeriods.LABEL_15MIN to CLOSED + 120 * MIN,
                ),
            )
        // The OS answers when the test lets it: the walk waits for that answer, so the hold can be looked at.
        val answer = CountDownLatch(1)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        try {
            val vm = TaskSchedulerViewModel(initial = s, store = null, saveDispatcher = Dispatchers.Default)
            val engine =
                SchedulerEngine(
                    vm = vm,
                    clock = object : AppClock { override fun nowMillis(): Long = T0 },
                    scope = scope,
                    screenActive = { true },
                    speak = {},
                    postNotification = { _, _, _ -> },
                    clearNotifications = {},
                    lockedIntervalsQuery = { since, until ->
                        answer.await(20, TimeUnit.SECONDS)
                        listOf(DeviceSleepGap(since, until))
                    },
                    frozenBreakStore = MemoryStore(FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_20S, CLOSED - 20 * SEC, CLOSED)), CLOSED, CLOSED, machine = machine)),
                )
            engine.start()
            waitFor("the window is never held while the closed stretch is walked") { vm.held.value != null }
            val held = vm.held.value!!
            // The instantaneous scheduler's ten seconds, on the line as loaded, published before the walk.
            assertTrue(
                held.state.panels.any { SchedulerDomain.isPlanRun(it) && it.startEpochMillis <= T0 && it.endEpochMillis >= T0 + 10 * SEC } ||
                    held.state.panels.any { it.screenBreak && it.startEpochMillis <= T0 && it.endEpochMillis > T0 },
                "nothing laid over the next ten seconds before the walk: ${held.state.panels.filter { it.endEpochMillis > T0 }}",
            )
            assertEquals(CLOSED, held.frozenBreaks?.machine?.atMillis, "the window shows the breaks the line held when the walk began")
            // An edit made while the walk runs waits for it.
            val listId = vm.state.value.rootListId
            val cell = vm.state.value.lists[listId]!!.cellIds.last()
            vm.dispatch(SchedulerIntent.SetCellTitle(cell, "Edited meanwhile"))
            assertTrue(vm.state.value.tasks.values.none { it.title == "Edited meanwhile" }, "the edit did not wait for the walk")
            assertTrue(vm.held.value === held, "the window moved before the walk ended")
            answer.countDown()
            waitFor("the walk never ended") { vm.held.value == null }
            // Its result and the edit, shown at once.
            assertNotNull(vm.state.value.tasks.values.firstOrNull { it.title == "Edited meanwhile" }, "the edit made meanwhile was lost")
            val after = engine.frozenBreaks.value?.machine?.atMillis ?: Long.MIN_VALUE
            assertTrue(after >= T0 - SEC, "the line was not walked to the clock: $after")
            assertNull(vm.held.value)
        } finally {
            answer.countDown()
            scope.cancel()
        }
    }
}
