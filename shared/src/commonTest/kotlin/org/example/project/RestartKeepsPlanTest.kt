package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.GeneratedScript
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScriptOfPlan
import org.example.project.scheduler.persistence.FrozenScreenBreakStore
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * `docs/invariants/scheduler.md` § *When the plan is recomputed*: **a restart is not a rule change.** Every launch
 * used to re-plan (the rule-change watcher took the loaded rules for an edit), rewriting a schedule
 * had already made definitive. The generated script in force goes through the store with what it placed
 * ([SchedulerState.script]), the rules it was found for included, and a launch re-plans only when they moved.
 *
 * A "restart" here is what the app does: the state is encoded as the store writes it, decoded and prepared as a
 * launch loads it, and handed to a NEW view model and engine; the first engine's scope is torn down first.
 */
class RestartKeepsPlanTest {

    private val T0 = 1_700_000_000_000L

    // The debounce the rule-change watcher applies before its fill.
    private val DEBOUNCE_MILLIS = 1_000L

    private val HOUR = 60L * 60 * 1_000

    // A run bounded to three hours: with no bound one walks ten-minute steps to `now + 168 h` (measured 2026-12-07:
    // 14-50 s a case, every jstack sample in the ExtendSchedule fills of that walk), which crossed `runTest`'s
    // one-minute timeout under the gate's four forks. What is pinned here is WHEN and WHAT the engine plans near the
    // line, not how far.
    private val RUN_REACH_MILLIS = 3 * 60 * 60_000L

    /** What this device's store keeps of where the line stood and of the breaks it met, as the app does. */
    private var kept: FrozenScreenBreaks? = null

    private val breakStore =
        object : FrozenScreenBreakStore {
            override fun loadFrozenScreenBreaks() = kept
            override fun saveFrozenScreenBreaks(
                added: List<BankedBreak>, untilMillis: Long, lineMillis: Long, pruneBeforeMillis: Long, removed: List<BankedBreak>, machine: BreakMachine.State?,
            ) {}
        }

    private class Harness(val engine: SchedulerEngine, val vm: TaskSchedulerViewModel, val scope: CoroutineScope)

    private fun TestScope.harness(initial: SchedulerState = SchedulerState.empty()): Harness {
        val scheduler = testScheduler
        val clock = object : AppClock {
            override fun nowMillis(): Long = T0 + scheduler.currentTime
        }
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val vm = TaskSchedulerViewModel(initial = initial, store = null, saveDispatcher = Dispatchers.Default)
        val engine = SchedulerEngine(
            vm = vm,
            clock = clock,
            scope = scope,
            deviceKind = DeviceKind.Desktop,
            screenActive = { true },
            runReachMillis = RUN_REACH_MILLIS,
            frozenBreakStore = breakStore,
        )
        return Harness(engine, vm, scope)
    }

    /** What the store keeps of [h]'s state, as the next launch reads it back. */
    private fun TestScope.closed(h: Harness): SchedulerState {
        h.scope.cancel()
        // (the engine writes the line's front on the real clock, which stands still here)
        val line = T0 + testScheduler.currentTime
        kept = h.engine.frozenBreaks.value?.let { it.copy(untilMillis = maxOf(it.untilMillis, line), lineMillis = line) }
        return SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(h.vm.state.value))!!
    }

    /** An account with one schedulable task and no night at [T0], so the plan has runs to keep. */
    private fun withATask(): SchedulerState {
        val empty = SchedulerState.empty().copy(sleep = org.example.project.scheduler.model.SleepSchedule(sleepDurationMinutes = 0))
        return SchedulerReducer.reduce(empty, SchedulerIntent.SetCellTitle(empty.lists[empty.rootListId]!!.cellIds[0], "A"))
    }

    @Test
    fun a_restart_with_unchanged_rules_keeps_the_plan() = runTest {
        val first = harness(withATask())
        first.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNotNull(first.engine.lastRescheduleMillis, "a fresh account plans at its first launch")
        val planned = first.vm.state.value
        val script = planned.script
        assertFalse(script.isInitial, "a run publishes its script")
        assertEquals(SchedulerDomain.schedulingSignature(planned), script.signature, "a script says the rules it was found for")
        assertFalse(script.runGoesOn, "the run has ended")

        advanceTimeBy(HOUR / 4)
        val left = first.vm.state.value
        val reloaded = closed(first)
        assertEquals(script, reloaded.script, "the script survives the store, its waiting instructions included")

        val second = harness(reloaded)
        second.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNull(second.engine.lastRescheduleMillis, "a launch re-planned rules nobody had touched")
        assertEquals(script, second.vm.state.value.script, "no run was asked for, so the script in force is the one kept")
        // Still the plan the first launch made: every run it had laid past the line is there, unmoved.
        val line = T0 + testScheduler.currentTime
        val ahead = left.panels.filter { it.auto && it.startEpochMillis > line }
        assertTrue(ahead.isNotEmpty(), "the first plan laid runs ahead of the line")
        val kept = second.vm.state.value.panels.map { Triple(it.taskId, it.startEpochMillis, it.endEpochMillis) }.toSet()
        for (run in ahead) {
            assertTrue(
                Triple(run.taskId, run.startEpochMillis, run.endEpochMillis) in kept,
                "the run at ${run.startEpochMillis - T0} was rewritten by the launch",
            )
        }

        // And a rule change after the launch still re-plans on the debounce.
        val root = second.vm.state.value.lists[second.vm.state.value.rootListId]!!
        second.vm.dispatch(SchedulerIntent.SetCellTitle(root.cellIds[0], ""))
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNotNull(second.engine.lastRescheduleMillis, "a rule change after the launch re-plans")
        second.scope.cancel()
    }

    @Test
    fun an_edit_the_app_closed_inside_the_debounce_of_re_plans_at_launch() = runTest {
        val first = harness()
        first.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        val root = first.vm.state.value.lists[first.vm.state.value.rootListId]!!
        first.vm.dispatch(SchedulerIntent.SetCellTitle(root.cellIds[0], "A"))
        // Closed before the debounce ran its re-plan: the plan stored is the one made for the old rules.
        val reloaded = closed(first)
        assertFalse(SchedulerDomain.planHoldsAtLaunch(reloaded))

        val second = harness(reloaded)
        second.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNotNull(second.engine.lastRescheduleMillis, "the edit made before closing was never planned")
        assertEquals(
            SchedulerDomain.schedulingSignature(second.vm.state.value),
            second.vm.state.value.script.signature,
        )
        second.scope.cancel()
    }

    @Test
    fun the_script_at_the_absolute_start_is_only_an_instruction_to_run_the_generator_once() {
        // docs/scheduler/scheduler_requirements.md: "At the absolute start of the program, the generated script is only an
        // instruction to run the rules generator once as soon as possible."
        val fresh = SchedulerState.empty()
        assertTrue(fresh.script.isInitial)
        assertEquals("every 1/20 s:\n  if the program starts, then run the generator once, as soon as possible.", ScriptOfPlan.scriptOf(fresh, T0).text())
        assertFalse(SchedulerDomain.planHoldsAtLaunch(fresh), "nothing it placed is there to keep")
        // It is what a payload holding none says, so nothing is written for it.
        assertFalse(SchedulerStateCodec.encodeSnapshot(fresh).statePayload.contains("\"script\""))
        assertTrue(SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(fresh))!!.script.isInitial)
    }

    @Test
    fun a_run_the_program_stopped_in_goes_on_at_the_next_launch() = runTest {
        // docs/scheduler/scheduler_requirements.md: "The rules generator must be able to resume its run after a program
        // sleep."
        val first = harness(withATask())
        val stages = ArrayList<Long>()
        var stopped: SchedulerState? = null
        first.engine.stageSink = { stages += it; if (stages.size == 3) stopped = first.vm.state.value }
        first.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        // What the store holds where the program stops at the run's third script.
        val left = assertNotNull(stopped)
        assertTrue(left.script.runGoesOn, "a run that has not ended says so")
        closed(first)
        val reloaded = SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.encodeSnapshot(left))!!
        assertEquals(left.script, reloaded.script)

        val second = harness(reloaded)
        val from = ArrayList<Long>()
        second.engine.stageSink = { from += it }
        second.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNull(second.engine.lastRescheduleMillis, "the same rules: nothing is planned again from the line")
        assertTrue(from.isNotEmpty() && from.first() > stages[2], "the run goes on from where it stopped: ${from.map { (it - T0) / 60_000 }} after ${(stages[2] - T0) / 60_000}")
        val script = second.vm.state.value.script
        assertFalse(script.runGoesOn, "and it ends")
        assertTrue(script.untilMillis >= T0 + RUN_REACH_MILLIS, "having placed as far as the first would have")
        second.scope.cancel()
    }

    /** What a payload of a build before 2026-12-22 held in the script's place: the rules its plan was made for. */
    private fun older(state: SchedulerState, basis: String?): SchedulerState {
        val snapshot = SchedulerStateCodec.encodeSnapshot(state)
        val payload = snapshot.statePayload.replace(Regex(""","script":\{[^}]*\}"""), "")
        assertFalse(payload.contains("\"script\""))
        return SchedulerStateCodec.decodeSnapshot(snapshot.copy(statePayload = if (basis == null) payload else payload.dropLast(1) + ",\"planBasis\":$basis}"))!!
    }

    @Test
    fun a_plan_an_older_build_stored_is_kept_and_goes_on_at_once() = runTest {
        val first = harness(withATask())
        first.engine.start()
        advanceTimeBy(DEBOUNCE_MILLIS + 1)
        runCurrent()
        val state = closed(first)
        val signature = SchedulerDomain.schedulingSignature(state)
        val kept = older(state, """{"signature":$signature,"madeAtMillis":$T0}""")
        assertTrue(SchedulerDomain.planHoldsAtLaunch(kept), "the plan was made for the rules in force")
        assertEquals(T0, kept.script.plannedFromMillis)
        assertEquals(T0 + testScheduler.currentTime, kept.script.nextRunAtMillis(T0 + testScheduler.currentTime), "every launch of those builds extended it at once")
        assertTrue(kept.script.runsAgainOnEdit && kept.script.runsAgainOnActionIn(ScriptOfPlan.BREAK_5MIN), "and it says what every script does")
        // A plan it was laid as, still owed a run of the big scheduler (2026-11-30 to 2026-12-12), was found for no rules.
        assertFalse(SchedulerDomain.planHoldsAtLaunch(older(state, """{"signature":$signature,"madeAtMillis":$T0,"bigRunOwed":true}""")))
        // Before 2026-10-03 a payload said nothing of it.
        assertTrue(older(state, null).script.isInitial)
        // A script this build cannot read is none.
        val unreadable = SchedulerStateCodec.encodeSnapshot(state).let { it.copy(statePayload = it.statePayload.replace("run the generator again", "do what a later build does")) }
        assertTrue(SchedulerStateCodec.decodeSnapshot(unreadable)!!.script.isInitial)
    }

    @Test
    fun the_script_never_reaches_the_wire() {
        val state = withATask()
        val planned = SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(T0))
        assertFalse(planned.script.isInitial)
        assertFalse(SchedulerStateCodec.syncFingerprint(planned).statePayload.contains("\"script\""))
        assertEquals(SchedulerStateCodec.syncFingerprint(planned), SchedulerStateCodec.syncFingerprint(planned.copy(script = GeneratedScript.INITIAL)))
    }

    /** A plan an older build stored with runs held for a line still at a screen in a night (`line/…`): nothing holds one now. */
    @Test
    fun the_runs_an_older_build_held_at_the_line_are_dropped_on_load() {
        val s = withATask()
        val a = s.tasks.values.single { it.title == "A" }.id
        fun run(id: String) = org.example.project.scheduler.model.TaskPanel(id = id, taskId = a, title = "A", startEpochMillis = T0, endEpochMillis = T0 + HOUR, auto = true)
        val stored = SchedulerStateCodec.encodeSnapshot(s.copy(panels = listOf(run("auto/1"), run(SchedulerDomain.LINE_BRANCH_ID_PREFIX + "1"))))
        assertEquals(listOf("auto/1"), SchedulerStateCodec.decodeSnapshot(stored)!!.panels.map { it.id })
    }
}
