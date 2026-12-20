package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.engine.ANTICIPATION_EASY_RELAY_MILLIS
import org.example.project.scheduler.engine.ANTICIPATION_MIN_Q
import org.example.project.scheduler.engine.PROGRESSIVE_FIRST_STAGE_MILLIS
import org.example.project.scheduler.engine.anticipatesHeldMoves
import org.example.project.scheduler.engine.SchedulerEngine
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.platform.DeviceKind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.ui.TaskSchedulerViewModel
import org.example.project.time.AppClock

/**
 * **first 10s**: *"When there is a change that will make
 * the scheduler engine run from scratch, it must firstly check if in the next 10 seconds there are gaps with no task
 * and if there are tasks that can be scheduled in those gaps. If so, then almost instantly, a new set of rules is
 * returned and the first 10 seconds are definitive."*
 */
class FirstTenSecondsTest {

    private val T0 = 1_700_000_000_000L
    private val TEN_S = SchedulerDomain.FIRST_DEFINITIVE_MILLIS

    /** T0 is 22:13 UTC, inside the default sleep window; twelve hours later is 10:13, a waking hour. */
    private val DAY_OFFSET = 12 * 3_600_000L

    // A run bounded to three hours: with no bound one walks ten-minute steps to `now + 168 h` (measured 2026-12-07:
    // 14-50 s a case, every jstack sample in the ExtendSchedule fills of that walk), which crossed `runTest`'s
    // one-minute timeout under the gate's four forks. What is pinned here is WHEN and WHAT the engine plans near the
    // line, not how far.
    private val RUN_REACH_MILLIS = 3 * 60 * 60_000L

    private fun withTask(): SchedulerState {
        val s = SchedulerState.empty()
        return SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.first(), "Task A"))
    }

    private fun taskId(s: SchedulerState) = s.tasks.values.first { it.title == "Task A" }.id

    private fun work(s: SchedulerState, from: Long, to: Long) =
        TaskPanel(id = "auto/$from", taskId = taskId(s), title = "Task A", startEpochMillis = from, endEpochMillis = to, auto = true)

    private fun inactivity(from: Long, to: Long) =
        TaskPanel(id = "period/$from", taskId = null, title = "Inactivity", startEpochMillis = from, endEpochMillis = to, periodKind = PeriodKinds.INACTIVITY)

    /** A night refuses every task that needs the eyes, at a screen or not: the bare line in it has nothing to lay. */
    @Test
    fun a_line_bare_inside_a_sleep_window_is_no_gap_a_task_can_fill() {
        val s0 = withTask()
        val night = TaskPanel(id = "sleep/1", taskId = null, title = "Sleep", startEpochMillis = T0 - 3_600_000, endEpochMillis = T0 + 6 * 3_600_000, sleep = true)
        val atScreen = org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
        for (mode in listOf(atScreen, org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK)) {
            assertFalse(SchedulerDomain.firstSecondsGapFillable(s0.copy(panels = listOf(night)), T0, mode), "mode $mode")
        }
        // And the window ahead of a line that has not reached it yet stands too.
        val later = night.copy(startEpochMillis = T0 + 5_000)
        assertTrue(SchedulerDomain.firstSecondsGapFillable(s0.copy(panels = listOf(later)), T0, atScreen), "the five seconds before it are free")
    }

    @Test
    fun an_empty_line_with_a_schedulable_task_is_a_fillable_gap() {
        assertTrue(SchedulerDomain.firstSecondsGapFillable(withTask(), T0))
    }

    @Test
    fun ten_seconds_a_task_already_covers_are_no_gap() {
        val s = withTask()
        assertFalse(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(work(s, T0 - 60_000, T0 + 60_000))), T0))
        // Two panels meeting inside the ten seconds leave no gap either.
        val split = listOf(work(s, T0 - 1_000, T0 + 4_000), work(s, T0 + 4_000, T0 + 20_000))
        assertFalse(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = split), T0))
    }

    @Test
    fun a_gap_inside_the_ten_seconds_is_found() {
        val s = withTask()
        // The task panel ends three seconds in: seven seconds have no task.
        assertTrue(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(work(s, T0 - 60_000, T0 + 3_000))), T0))
        // …and a panel starting later leaves its head open too.
        assertTrue(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(work(s, T0 + 5_000, T0 + 60_000))), T0))
    }

    @Test
    fun a_derived_panel_of_a_task_no_longer_schedulable_is_a_gap() {
        val s = withTask()
        val gone = work(s, T0 - 60_000, T0 + 60_000).copy(taskId = org.example.project.scheduler.model.TaskId("task/deleted"))
        assertTrue(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(gone)), T0), "the next rules drop it")
        // A panel the user placed is kept by every set of rules: it covers.
        assertFalse(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(gone.copy(auto = false, pinned = true))), T0))
    }

    @Test
    fun a_gap_no_task_may_run_in_is_not_fillable() {
        val s = withTask()
        // Inactivity accepts nobody: the gap is there, but nothing can be scheduled in it.
        assertFalse(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(inactivity(T0 - 60_000, T0 + 60_000))), T0))
        // Where the period ends inside the ten seconds, the rest of the gap is fillable.
        assertTrue(SchedulerDomain.firstSecondsGapFillable(s.copy(panels = listOf(inactivity(T0 - 60_000, T0 + 6_000))), T0))
    }

    @Test
    fun no_schedulable_task_means_nothing_to_fill() {
        assertFalse(SchedulerDomain.firstSecondsGapFillable(SchedulerState.empty(), T0))
    }

    @Test
    fun a_rule_change_leaving_a_fillable_gap_publishes_ten_definitive_seconds_before_the_first_stage() = runTest {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = T0 + DAY_OFFSET + scheduler.currentTime
                },
                scope = backgroundScope,
                tz = TimeZone.UTC,
                deviceKind = DeviceKind.Desktop,
                screenActive = { true },
                runReachMillis = RUN_REACH_MILLIS,
            )
        val stages = mutableListOf<Long>()
        engine.stageSink = { stages += it }
        engine.start()
        // Two tasks, planned; then the one the line is on is deleted — its panels go, and the line is left in a gap
        // the other task can fill.
        val root = vm.state.value.rootListId
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task B"))
        // Past the first rest pose, where a task may run.
        advanceTimeBy(16 * 60_000L)
        runCurrent()
        val at = T0 + DAY_OFFSET + 16 * 60_000L
        val onLine = vm.state.value.panels.first { it.auto && it.taskId != null && it.startEpochMillis <= at && at < it.endEpochMillis }
        val cellOnLine = vm.state.value.cells.entries.first { it.value.taskId == onLine.taskId }.key
        stages.clear()
        vm.dispatch(SchedulerIntent.SetCellTitle(cellOnLine, ""))
        assertTrue(
            SchedulerDomain.firstSecondsGapFillable(vm.state.value, at),
            "the deletion leaves a gap Task B can fill: leaves ${SchedulerDomain.schedulableLeaves(vm.state.value)}, kinds " +
                SchedulerDomain.restrictiveKindsAt(vm.state.value, at),
        )

        // "Each time the user manually edits the timeline … it triggers a run": the run starts AT the change, and its
        // first act is the ten seconds.
        runCurrent()

        assertTrue(stages.size >= 2, "the ten seconds and then the first stage: ${stages.map { it - T0 }}")
        assertEquals(at + TEN_S, stages[0], "the first set of rules reaches ten seconds: ${stages.map { it - at }}")
        assertTrue(stages[1] > stages[0] && stages[1] <= at + PROGRESSIVE_FIRST_STAGE_MILLIS, "then the first stage extends it")

        // What the ten seconds put on the line is still there after the extension: they were definitive.
        val head = vm.state.value.panels.filter { it.auto && it.taskId != null && it.startEpochMillis < at + TEN_S }
        assertTrue(head.isNotEmpty(), "the ten seconds were filled")
        assertEquals(at, head.minOf { it.startEpochMillis })
    }

    /**
     * *New Schedule*: *"Each time the user manually
     * edits the timeline … it triggers a run"* — and a block HELD on the calendar edits it. The user's example is its consequence, not a rule of its own: *"the scheduler engine doesn't do anything
     * because restarted repeatedly while I move the mouse and doesn't have time to do anything. When I don't move the
     * mouse … the scheduler engine stops being restarted repeatedly and can run normally. At first … the first 10
     * seconds … Then, 10 seconds later, at least the 10 next minutes."*
     */
    @Test
    fun a_held_block_is_an_input_each_change_of_it_runs_the_scheduler_from_scratch_and_nothing_is_saved() = runTest {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = T0 + DAY_OFFSET + scheduler.currentTime
                },
                scope = backgroundScope,
                tz = TimeZone.UTC,
                deviceKind = DeviceKind.Desktop,
                screenActive = { true },
                runReachMillis = RUN_REACH_MILLIS,
            )
        val stages = mutableListOf<Long>()
        engine.heldStageSink = { stages += it }
        engine.start()
        val root = vm.state.value.rootListId
        vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
        advanceTimeBy(16 * 60_000L)
        runCurrent()
        val at = T0 + DAY_OFFSET + 16 * 60_000L
        val stored = vm.state.value
        val onLine = stored.panels.first { it.auto && it.taskId != null && it.startEpochMillis <= at && at < it.endEpochMillis }
        // What releasing the block in the past would leave, as the calendar makes it: the release's own move, on a copy.
        fun heldAt(hoursBack: Int): SchedulerState =
            SchedulerReducer.reduce(
                stored.copy(automaticSchedule = false),
                SchedulerIntent.UpdateTaskPanel(
                    onLine.id, onLine.taskId, onLine.title, at - (hoursBack + 1) * 3_600_000L, at - hoursBack * 3_600_000L,
                    org.example.project.scheduler.model.PanelPins(existence = true),
                ),
            ).copy(automaticSchedule = true)
        fun onLine(s: SchedulerState, t: Long) = s.panels.any { it.auto && it.taskId != null && it.startEpochMillis <= t && t < it.endEpochMillis }
        assertFalse(onLine(heldAt(2), at), "held away from the line, the line is bare")

        // The input changes again and again before the engine gets any time: each change abandons the run of the one
        // before it, and nothing is found for any of them.
        for (hours in 2..5) engine.planHeld(heldAt(hours))
        assertTrue(stages.isEmpty() && engine.heldPlan.value == null, "restarted at each change, with no time to find anything")

        // It stops changing: the run of the LAST input goes on — the ten seconds first, then the pace.
        val held = heldAt(6)
        engine.planHeld(held)
        runCurrent()
        assertEquals(at + TEN_S, stages.firstOrNull(), "the ten seconds are the first thing found: ${stages.map { it - at }}")
        val found = engine.heldPlan.value
        assertTrue(found != null && found.source === held && onLine(found.planned, at), "the held line has a task panel again")
        advanceTimeBy(TEN_S)
        runCurrent()
        assertTrue(stages.last() >= at + TEN_S + 10 * 60_000L, "ten seconds on, ten more minutes: ${stages.map { it - at }}")
        // Nothing is saved: the stored state is what it was, which is what remembers what the held block removed.
        assertTrue(vm.state.value.panels.any { it.id == onLine.id })
        assertEquals(stored.tasks, vm.state.value.tasks)

        // The hold is over.
        engine.planHeld(null)
        assertEquals(null, engine.heldPlan.value)
    }

    /**
     * `docs/scheduler/scheduler_requirements.md` § *anticipating changes*: *"if the user drags this block, instead of
     * launching both schedulers in a rafal, reacting to every new position of task A, it already knows what is the best
     * schedule as the block moves"* — where the press anticipates ([org.example.project.scheduler.engine.anticipatesHeldMoves]),
     * the run of the press goes on and a move gets its rules laid at the new position; where it does not, a move starts
     * a run from scratch, as before.
     */
    @Test
    fun a_press_that_anticipates_lays_its_run_at_every_new_position_instead_of_starting_over() = heldMoves(anticipating = true)

    @Test
    fun a_press_that_does_not_anticipate_starts_a_run_over_at_every_move() = heldMoves(anticipating = false)

    private fun heldMoves(anticipating: Boolean) = runTest {
        run {
            val scheduler = testScheduler
            val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
            val engine =
                SchedulerEngine(
                    vm = vm,
                    clock = object : AppClock {
                        override fun nowMillis(): Long = T0 + DAY_OFFSET + scheduler.currentTime
                    },
                    scope = backgroundScope,
                    tz = TimeZone.UTC,
                    deviceKind = DeviceKind.Desktop,
                    screenActive = { true },
                    runReachMillis = RUN_REACH_MILLIS,
                )
            // (The wall time of a fill is the machine's: the decision is pinned here, the rule is pinned below.)
            engine.anticipates = { _, _, _ -> anticipating }
            val stages = mutableListOf<Long>()
            engine.heldStageSink = { stages += it }
            var relays = 0
            engine.heldRelaySink = { relays++ }
            engine.start()
            val root = vm.state.value.rootListId
            vm.dispatch(SchedulerIntent.SetCellTitle(vm.state.value.lists[root]!!.cellIds.last(), "Task A"))
            advanceTimeBy(16 * 60_000L)
            runCurrent()
            val at = T0 + DAY_OFFSET + 16 * 60_000L
            val stored = vm.state.value
            val onLine = stored.panels.first { it.auto && it.taskId != null && it.startEpochMillis <= at && at < it.endEpochMillis }
            fun heldAt(hoursBack: Int): SchedulerState =
                SchedulerReducer.reduce(
                    stored.copy(automaticSchedule = false),
                    SchedulerIntent.UpdateTaskPanel(
                        onLine.id, onLine.taskId, onLine.title, at - (hoursBack + 1) * 3_600_000L, at - hoursBack * 3_600_000L,
                        org.example.project.scheduler.model.PanelPins(existence = true),
                    ),
                ).copy(automaticSchedule = true)
            fun onLine(s: SchedulerState, t: Long) = s.panels.any { it.auto && it.taskId != null && it.startEpochMillis <= t && t < it.endEpochMillis }

            // The press: its run finds the ten seconds, then the pace.
            engine.planHeld(heldAt(2))
            runCurrent()
            advanceTimeBy(TEN_S)
            runCurrent()
            val beforeMoves = stages.size
            assertTrue(beforeMoves >= 2, "the press's run found its stages: ${stages.map { it - at }}")

            // The hand moves three times.
            val moves = (3..5).map(::heldAt)
            for (moved in moves) {
                engine.planHeld(moved)
                runCurrent()
            }
            val shown = engine.heldPlan.value
            if (anticipating) {
                assertTrue(relays >= 1, "the press's rules are laid at the new position")
                val nowAfter = T0 + DAY_OFFSET + scheduler.currentTime
                assertTrue(shown != null && shown.source === moves.last(), "the last position is the one answered")
                assertTrue(onLine(shown.planned, nowAfter), "the last position has its plan at once: ${shown.planned.panels.filter { it.auto }.map { (it.startEpochMillis - nowAfter) to (it.endEpochMillis - nowAfter) }}")
                assertFalse(
                    stages.drop(beforeMoves).any { it == T0 + DAY_OFFSET + scheduler.currentTime + TEN_S },
                    "no run started over for a move: ${stages.drop(beforeMoves).map { it - at }}",
                )
            } else {
                assertEquals(0, relays, "nothing is laid again: each move starts a run")
                assertEquals(
                    T0 + DAY_OFFSET + scheduler.currentTime + TEN_S, stages.drop(beforeMoves).firstOrNull(),
                    "the last move's run starts with the ten seconds: ${stages.drop(beforeMoves).map { it - at }}",
                )
            }
            // Nothing is saved.
            assertTrue(vm.state.value.panels.any { it.id == onLine.id })
            engine.planHeld(null)
            assertEquals(null, engine.heldPlan.value)
        }
    }

    @Test
    fun a_press_anticipates_only_where_q_and_the_resources_are_high_or_a_relay_is_easy() {
        val anticipates = ::anticipatesHeldMoves
        val easy = ANTICIPATION_EASY_RELAY_MILLIS
        val highQ = ANTICIPATION_MIN_Q
        assertTrue(anticipates(0.1, false, easy), "an easy re-lay, whatever q and the resources")
        assertFalse(anticipates(0.35, true, easy + 1), "a costly re-lay at the highest automatic q: no")
        assertFalse(anticipates(highQ, false, easy + 1), "a high q without the resources: no")
        assertTrue(anticipates(highQ, true, 10 * easy), "a high q and high resources: whatever it costs")
    }

    @Test
    fun a_rule_change_with_the_ten_seconds_covered_keeps_them_and_extends_from_them() = runTest {
        val scheduler = testScheduler
        val vm = TaskSchedulerViewModel(store = null, saveDispatcher = Dispatchers.Default)
        val engine =
            SchedulerEngine(
                vm = vm,
                clock = object : AppClock {
                    override fun nowMillis(): Long = T0 + DAY_OFFSET + scheduler.currentTime
                },
                scope = backgroundScope,
                tz = TimeZone.UTC,
                deviceKind = DeviceKind.Desktop,
                screenActive = { true },
                runReachMillis = RUN_REACH_MILLIS,
            )
        val stages = mutableListOf<Long>()
        engine.stageSink = { stages += it }
        engine.start()
        val cell = vm.state.value.lists[vm.state.value.rootListId]!!.cellIds.first()
        vm.dispatch(SchedulerIntent.SetCellTitle(cell, "Task A"))
        // Past the first rest pose, with Task A on the line.
        advanceTimeBy(16 * 60_000L)
        runCurrent()
        val at = T0 + DAY_OFFSET + 16 * 60_000L
        assertTrue(
            vm.state.value.panels.any { it.auto && it.taskId != null && it.startEpochMillis <= at && it.endEpochMillis >= at + TEN_S },
            "Task A covers the next ten seconds",
        )
        stages.clear()

        // A minimum-time edit re-plans from scratch, but the task already covers the line.
        val id = vm.state.value.tasks.values.first { it.title == "Task A" }.id
        vm.dispatch(SchedulerIntent.SetTaskMinimumTime(id, 30))
        advanceTimeBy(1_001)
        runCurrent()

        assertTrue(stages.size >= 2, "it re-planned: ${stages.map { it - at }}")
        // `docs/scheduler/scheduler_requirements.md` (2026-12-06): "As soon as i_c has a schedule that is obviously wrong
        // or doesn't satisfy docs\scheduler\, the instantaneous scheduler starts", and "t_def is initialized to
        // t_start + 10s … The big scheduler doesn't change the schedule in [now; t_def]": the instantaneous scheduler's
        // ten seconds come first — at the change itself — and the big scheduler's steps extend them.
        assertEquals(at + TEN_S, stages[0], "the instantaneous scheduler answers the change at once: ${stages.map { it - at }}")
        // Task A still satisfies the rules there, so the ten seconds keep it: the line is not switched to anything.
        assertTrue(
            vm.state.value.panels.any { it.auto && it.taskId == id && it.startEpochMillis <= at && it.endEpochMillis >= at + TEN_S },
            "the plan in force is kept where it is still legal",
        )
        val first = stages.drop(1).first { it > at + 1_000 + TEN_S }
        assertTrue(first >= at + 1_000 + TEN_S + 10 * 60_000L - 1_000, "the big scheduler's first step reaches t_start + 10 s + 10 min: ${first - at}")
    }
}
