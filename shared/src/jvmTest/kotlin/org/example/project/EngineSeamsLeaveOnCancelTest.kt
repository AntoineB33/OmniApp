package org.example.project

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * The process-wide [SchedulerReducer] seams an engine installs at `start` leave **the instant its scope is cancelled**,
 * not once the scope has completed — which waits for every child, and a child can outlive the cancel by a long time (a
 * fill running on the plan dispatcher, or one no dispatcher resumes any more after `runTest` has returned).
 *
 * Anomaly 2026-12-05: `ScheduleStalenessRuleTest` ran its engines in `runTest`'s `backgroundScope`; cancelled at the end
 * of each test, their scopes had not completed when `SyncFingerprintGateTest` ran next in the same fork, so its reducer
 * read the dead engine's `frozenScreenBreaks` — a 20 s break banked at exactly its `start` — and the 1 s panel it
 * advanced over banked no record ("expected:<2> but was:<1>"), in the full gate only.
 */
class EngineSeamsLeaveOnCancelTest {
    private val release = CountDownLatch(1)

    @BeforeTest
    fun noEngine() = SchedulerReducer.releaseEngineSeams()

    @AfterTest
    fun cleanUp() {
        release.countDown()
        SchedulerReducer.releaseEngineSeams()
    }

    @Test
    fun a_cancelled_engine_gives_the_seams_back_before_its_children_finish() {
        val job = Job()
        val scope = CoroutineScope(job + Dispatchers.Default)
        val clock = object : AppClock {
            override fun nowMillis(): Long = 1_700_000_000_000L
        }
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine = SchedulerEngine(vm = vm, clock = clock, scope = scope, deviceKind = DeviceKind.Desktop, screenActive = { true })
        val defaultBreaks = SchedulerReducer.frozenScreenBreaks
        engine.start()
        val installedBreaks = SchedulerReducer.frozenScreenBreaks
        val installedEvidence = SchedulerReducer.noScreenEvidence
        assertNotSame(defaultBreaks, installedBreaks, "sanity: start installs the engine's seams")

        // A child of the engine's scope that does not stop when asked — what a fill on the plan dispatcher is, between
        // two of its checkpoints. The scope cannot complete before it does.
        val started = CountDownLatch(1)
        scope.launch {
            started.countDown()
            try {
                runInterruptible { release.await(30, TimeUnit.SECONDS) }
            } catch (_: Throwable) {
                // Interruption is a cancellation here: keep holding, as CPU work would.
                while (release.count > 0) Thread.onSpinWait()
            }
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))

        scope.cancel()

        assertTrue(job.isCancelled && !job.isCompleted, "sanity: the scope is cancelled but a child still holds it")
        assertNotSame(installedBreaks, SchedulerReducer.frozenScreenBreaks, "the dead engine's banked breaks outlived its cancel")
        assertNotSame(installedEvidence, SchedulerReducer.noScreenEvidence, "the dead engine's no-screen evidence outlived its cancel")
        assertSame(null, SchedulerReducer.frozenScreenBreaks(), "a reducer with no engine reads no banked break")
    }
}
