package org.example.project

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*, its example: the schedule of two equal tasks as a
 * calculation ([org.example.project.scheduler.domain.EqualTasks]) is the best one, wherever the block, the "no A" it left and the
 * chip are — held against the example's own best schedule, and against what the scheduler finds.
 */
class EqualTasksTest : HeldBlockExample() {

    @AfterTest
    fun close() = CalendarHorizonFixture.close()

    private val until = NOW + 24 * HOUR

    private fun calculated(held: SchedulerState, now: Long = NOW): SchedulerState? = SchedulerReducer.calculatedPlanOf(held, now, until)

    /** With nothing left where the block was, at every minute of six hours. */
    @Test
    fun with_only_a_block_it_is_the_best_schedule() {
        val s = account(NOW)
        val judged = (0L..360L).map { x ->
            val held = heldAt(s, NOW, x)
            val plan = assertNotNull(calculated(held), "block at $x min")
            judge(x, runsOf(held, plan.panels, NOW, NOW + (x + 60 + 180) * MIN, "block at $x min"))
        }
        assertWithin(0.0005, "calculated", judged)
    }

    /** [s] with the block carried from where it is over [swept] to [at]. */
    private fun dragged(s: SchedulerState, at: Long, swept: TaskTimeRange): SchedulerState {
        val block = s.panels.single { !it.auto && it.taskId == id(s, "A") }
        val move = SchedulerIntent.UpdateTaskPanel(block.id, block.taskId, block.title, at, at + HOUR, PanelPins(existence = true))
        return SchedulerReducer.reduce(s.copy(automaticSchedule = false), SchedulerIntent.DragBlock(move, listOf(swept))).copy(automaticSchedule = true)
    }

    /** Dragged anywhere, back over where it was, "no A" being left there: the scheduler finds nothing better. */
    @Test
    fun with_no_a_left_where_the_block_went_the_scheduler_finds_nothing_better() {
        val random = Random(20261231)
        val s = account(NOW)
        val overs = LinkedHashMap<String, Double>()
        repeat(60) {
            val from = random.nextLong(0, 300)
            val to = from + random.nextLong(0, 240)
            val at = random.nextLong(from, to + 1)
            val what = "block at $at min, carried from $from to $to"
            val held = dragged(s, NOW + at * MIN, TaskTimeRange(NOW + from * MIN, NOW + (to + 60) * MIN))
            val plan = assertNotNull(calculated(held), what)
            overs[what] = assertNotNull(SchedulerReducer.planOfHeld(held, NOW, until, emptyList(), SchedulerDomain.planInForce(plan, NOW), 0L)!!.over, "$what: it may be laid")
        }
        val worst = overs.entries.sortedByDescending { it.value }.take(8)
        println("over the scheduler's, in runs five seconds short: ${overs.values.count { it > 1.0 }} of ${overs.size} over 1, $worst")
        assertTrue(overs.values.all { it <= 1.0 }, "$worst")
    }

    /**
     * The chip having gone on through a plan for hours, in the middle of a run: the schedule is joined where the past leads to, as
     * the scheduler's is, and the run under way counts for what it has lasted.
     */
    @Test
    fun from_the_middle_of_a_run_the_scheduler_finds_nothing_better() {
        val random = Random(7)
        val s = assertNotNull(calculated(account(NOW)))
        val overs = LinkedHashMap<String, Double>()
        repeat(40) {
            val passed = random.nextLong(1, 480)
            val now = NOW + passed * MIN
            val from = passed + random.nextLong(-90, 300)
            val to = from + random.nextLong(0, 200)
            val at = random.nextLong(from, to + 1)
            val what = "${passed} min on, block at $at min, carried from $from to $to"
            val held = dragged(s, NOW + at * MIN, TaskTimeRange(NOW + from * MIN, NOW + (to + 60) * MIN))
            val plan = assertNotNull(calculated(held, now), what)
            overs[what] = assertNotNull(SchedulerReducer.planOfHeld(held, now, until, emptyList(), SchedulerDomain.planInForce(plan, now), 0L)!!.over, "$what: it may be laid")
        }
        assertVeryGood("from the middle of a run", overs)
    }

    /** Other blocks, of either task, and the "no A" of a drag among them. */
    @Test
    fun among_other_blocks_the_scheduler_finds_nothing_better() {
        val random = Random(5)
        val overs = LinkedHashMap<String, Double>()
        val far = NOW + 60 * HOUR
        repeat(40) {
            var s = account(NOW)
            val others = List(1 + it % 3) { (if (random.nextInt(3) == 0) "B" else "A") to 240 + random.nextLong(0, 600) }
            val at = random.nextLong(0, 900)
            val swept = TaskTimeRange(NOW + (at - random.nextLong(0, 200)) * MIN, NOW + (at + 60 + random.nextLong(0, 200)) * MIN)
            s = dragged(s, NOW + at * MIN, swept)
            for ((title, start) in others) {
                val placed = SchedulerIntent.AddTaskPanel(id(s, title), title, NOW + start * MIN, NOW + (start + 60) * MIN, PanelPins(existence = true))
                s = SchedulerReducer.reduce(s.copy(automaticSchedule = false), placed).copy(automaticSchedule = true)
            }
            val what = "block at $at min and $others"
            val plan = assertNotNull(SchedulerReducer.calculatedPlanOf(s, NOW, far), what)
            overs[what] = assertNotNull(SchedulerReducer.planOfHeld(s, NOW, far, emptyList(), SchedulerDomain.planInForce(plan, NOW), 0L)!!.over, "$what: it may be laid")
        }
        assertVeryGood("among other blocks", overs)
    }

    /** As good as the scheduler's, a run five seconds short apart, but for one in ten that may cost a run a minute short: it looks to a horizon, the calculation to no end. */
    private fun assertVeryGood(what: String, overs: Map<String, Double>) {
        val missed = overs.filter { it.value > 1.0 }
        println("$what: ${missed.size} of ${overs.size} over the scheduler's, worst ${overs.entries.sortedByDescending { it.value }.take(4)}")
        assertTrue(missed.size <= overs.size / 10 && missed.all { it.value <= 12.0 }, "$what: $missed")
    }

    /** What is not two equal tasks and nothing else is the schedulers'. */
    @Test
    fun any_other_account_is_left_to_the_schedulers() {
        val s = account(NOW)
        assertNotNull(calculated(s))
        assertNull(calculated(SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(id(s, "B"), 45))), "another minimum")
        assertNull(calculated(SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), "C"))), "a third task")
        assertNull(calculated(s.copy(screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)), "breaks")
        val period = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.INACTIVITY, NOW + 5 * HOUR, NOW + 6 * HOUR))
        assertNull(calculated(period), "a period nobody may be in")
    }
}
