package org.example.project.scheduler.domain

import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **The instantaneous scheduler's code, run once before the account is there** (R86: a calendar window's script under
 * 0.1 s — the first one after a launch included). On a JIT, the first fills after a launch ran interpreted: a week drawn
 * right after a launch took 180–850 ms where it takes ~40 ms warm (`:shared:scriptsProbe -PprobeOnly=launch`,
 * 2026-12-11). So while the account's state is read from disk — seconds that run other code — this runs the same calls
 * ([SchedulerDomain.instantDisplayPlan], drawn and repaired) on a small made-up account of its own, off the threads that
 * owe a frame. Nothing of it is kept: it touches no state, no store and no seam.
 *
 * Not beside the walk through the stretch the app was closed: run there, it made that walk 3.5× slower (2026-12-11).
 */
object InstantWarmUp {
    /**
     * Calls made: enough for the fill's loops to be compiled — measured on the release account (2026-12-11): 24 left the
     * first week after a launch at 190 ms, 60 brought it to 59–98 ms. About a second of one core.
     */
    const val PASSES: Int = 60

    @kotlin.concurrent.Volatile
    private var started = false

    /** How long the background run took (-1 until it ends): read by `:shared:scriptsProbe`. */
    @kotlin.concurrent.Volatile
    var lastRunMillis: Long = -1
        private set

    /**
     * [run] once per process, in the background — called where the app starts reading an account from disk
     * (`TaskSchedulerViewModel`), so it is done before the walk through the stretch the app was closed begins. A second
     * call does nothing; a failure is dropped (a warm-up that fails costs the first fill its speed, nothing else).
     */
    fun startOnce(scope: kotlinx.coroutines.CoroutineScope) {
        if (started) return
        started = true
        scope.launch(kotlinx.coroutines.Dispatchers.Default) { runCatching { lastRunMillis = run() } }
    }

    /** Runs the warm-up; returns how long it took. Safe to call from any thread, any number of times. */
    fun run(passes: Int = PASSES): Long {
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        val tz = TimeZone.UTC
        val day = 24L * 60 * 60 * 1000
        val now = 1_700_000_000_000L - 1_700_000_000_000L % day + 9 * 60 * 60 * 1000L
        val state = account()
        var previous: List<RulePlacement> = emptyList()
        repeat(passes) { k ->
            // A week from the line, drawn with nothing before it, then repaired: the two paths a window takes.
            val at = now + k * 60_000L
            val drawn = SchedulerDomain.instantDisplayPlan(state, at, at, at, at + 7 * day, tz, previous = previous)
            previous = drawn.filter { SchedulerDomain.isPlanRun(it) }.map { RulePlacement(it.taskId!!, it.startEpochMillis, it.endEpochMillis, it.alternativeTaskId, it.alternativeSpans) }
            if (k % 2 == 1) previous = emptyList()
        }
        return started.elapsedNow().inWholeMilliseconds
    }

    /** Three tasks at 50 / 30 / 20 %, minimums 30 / 20 / 15 min, the default nights and screen breaks. */
    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        // (A title typed in the root list's last cell opens the next one: the cells are read again each time.)
        fun cell(i: Int) = s.lists[s.rootListId]!!.cellIds[i]
        listOf("A", "B", "C").forEachIndexed { i, name -> s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(cell(i), name)) }
        val ids = listOf("A", "B", "C").map { n -> s.tasks.keys.first { s.tasks[it]!!.title == n } }
        listOf(30, 20, 15).zip(ids).forEach { (m, id) -> s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id, m)) }
        listOf(5.0, 3.0, 2.0).forEachIndexed { i, w -> s = SchedulerReducer.reduce(s, SchedulerIntent.SetPriorityWeight(cell(i), 0, w)) }
        return s.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS, sleep = SchedulerDomain.DEFAULT_SLEEP)
    }
}
