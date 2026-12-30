package org.example.project.spec

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.InTheBreaks
import org.example.project.scheduler.domain.InstantSchedule
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.PlanBlock
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.RestrictivePeriod
import org.example.project.scheduler.domain.ScheduleFill
import org.example.project.scheduler.domain.ScheduleOptimizer
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.ScoreModel
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.RulePlacement
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/default constraints and optimization goals.md`: *"Reach the minimum time targets as much as possible."* A plan is laid again each
 * time its breaks move — by the plan itself, where a task that needs no screen rests the eyes, or by an action of the user's in one —, and
 * the five minutes where a break was are too short for anybody's minimum: they are part of a run beside them, never a run of
 * their own in the middle of another's. What comes before in the user's order is held too: the breaks are where [EyesRulesOracle] says, and nobody
 * is missing where somebody may be.
 */
class NoStrayPieceTest {
    private val day = 86_400_000L
    private val hour = 3_600_000L
    private val min = 60_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val zone = java.util.TimeZone.getDefault()

    @BeforeTest
    fun utc() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        DrawnLine.zone = java.time.ZoneOffset.UTC
    }

    @AfterTest
    fun restore() {
        SchedulerReducer.releaseEngineSeams()
        java.util.TimeZone.setDefault(zone)
    }

    private class Spec(val title: String, val minutes: Int, val screen: Boolean = true)

    private fun account(nights: Boolean, vararg tasks: Spec): SchedulerState {
        var s = SchedulerState.empty().copy(
            sleep = if (nights) SleepSchedule(anchorEpochDay = t0 / day) else SleepSchedule(sleepDurationMinutes = 0),
            screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS,
        )
        for (t in tasks) {
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), t.title))
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(s.id(t.title), t.minutes))
            if (!t.screen) s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskResilience(s.id(t.title), PeriodKinds.NO_SCREEN, 1.0))
        }
        return s.copy(automaticSchedule = true)
    }

    private fun SchedulerState.id(title: String): TaskId = tasks.values.single { it.title == title }.id

    private fun recordAt(s: SchedulerState, now: Long, until: Long, mode: Int): FrozenScreenBreaks? =
        SchedulerDomain.stepScreenBreaks(s.screenBreaks, null, now, SchedulerDomain.breakEnvironment(s, now, until, TimeZone.UTC, mode).periods, mode).record

    /** [intent] on [state], and whether what it laid settled on its breaks. */
    private fun laid(state: SchedulerState, record: FrozenScreenBreaks?, mode: Int, intent: SchedulerIntent): Pair<SchedulerState, Boolean> {
        SchedulerReducer.frozenScreenBreaks = { record }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 7 * day }
        SchedulerReducer.tpMode = { mode }
        val log = java.io.ByteArrayOutputStream()
        val stdout = System.out
        System.setOut(java.io.PrintStream(log))
        try { return SchedulerReducer.reduce(state, intent).let { it to ("did not settle" !in log.toString()) } } finally { System.setOut(stdout) }
    }

    private class Run(val panel: TaskPanel, val from: Long, var to: Long, var length: Long)

    /**
     * The runs of [s] shorter than half the minimum of their task with another task's run on each side. One goes on through a break, and is as long as the
     * time the task has in it; who is there for a break alone is in no run.
     */
    private fun strays(s: SchedulerState, from: Long, until: Long): List<String> {
        val breaks = SchedulerDomain.mergeOccupied(s.panels.filter { it.screenBreak }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        fun inBreaksAlone(a: Long, b: Long) = SchedulerDomain.subtractRegions(listOf(TaskTimeRange(a, b)), breaks).sumOf { it.endEpochMillis - it.startEpochMillis } < 2_000L
        val runs = ArrayList<Run>()
        for (p in s.panels.filter { it.taskId != null && !it.isRestrictivePeriod && it.endEpochMillis > from && it.startEpochMillis < until }.sortedBy { it.startEpochMillis }) {
            if (inBreaksAlone(p.startEpochMillis, p.endEpochMillis)) continue
            val length = p.endEpochMillis - p.startEpochMillis
            val last = runs.lastOrNull()
            if (last != null && last.panel.taskId == p.taskId && (p.startEpochMillis <= last.to || inBreaksAlone(last.to, p.startEpochMillis))) { last.to = p.endEpochMillis; last.length += length }
            else runs += Run(p, p.startEpochMillis, p.endEpochMillis, length)
        }
        fun beside(a: Run, b: Run) = a.panel.auto && b.panel.auto && b.from - a.to < 6 * min
        return runs.indices.filter { k ->
            val r = runs[k]
            r.panel.auto && k > 0 && k + 1 < runs.size && 2 * r.length < s.tasks.getValue(r.panel.taskId!!).minimumMinutes * min && beside(runs[k - 1], r) && beside(r, runs[k + 1])
        }.map { k -> runs.subList(k - 1, k + 2).joinToString(" ") { "${it.panel.title} ${DrawnLine.clock(it.from)}..${DrawnLine.clock(it.to)}" } }
    }

    private fun wrong(name: String, s: SchedulerState, now: Long, until: Long, record: FrozenScreenBreaks?, settled: Boolean): List<String> =
        DrawnLine.of(s, now, until, TimeZone.UTC, record).check().map { "$name: ${it.rule} at ${DrawnLine.clock(it.at)}" } +
            strays(s, now, until).map { "$name: a stray piece, $it" } + if (settled) emptyList() else listOf("$name: the plan did not settle on its breaks")

    @Test
    fun a_plan_around_a_block_leaves_no_piece_where_a_break_was() {
        val now = t0 + 10 * hour
        val until = now + day
        val failures = ArrayList<String>()
        for (nights in listOf(false, true)) {
            val s = account(nights, Spec("A", 60), Spec("B", 45), Spec("C", 30, screen = false))
            for (x in (-88..88 step 8) + listOf(-19, 50, 76)) {
                val placed = SchedulerReducer.reduce(s, SchedulerIntent.AddTaskPanel(s.id("A"), "A", now + (150 + x) * min, now + (210 + x) * min, PanelPins(existence = true)))
                val record = recordAt(placed, now, until, DynamicPeriods.MODE_AT_SCREEN)
                val (plan, settled) = laid(placed, record, DynamicPeriods.MODE_AT_SCREEN, SchedulerIntent.RefreshSchedule(now, until, 0L, emptyList(), 0L))
                failures += wrong("a block $x min on, ${if (nights) "nights" else "no nights"}", plan, now, until, record, settled)
            }
        }
        assertTrue(failures.isEmpty(), "${failures.size}:\n" + failures.take(12).joinToString("\n"))
    }

    @Test
    fun nor_does_a_plan_whose_breaks_an_action_moved() {
        val now = t0 + 10 * hour
        val until = now + day
        val mode = DynamicPeriods.MODE_AWAY
        val failures = ArrayList<String>()
        val accounts = listOf(
            listOf(Spec("A", 60), Spec("B", 45), Spec("C", 30)),
            listOf(Spec("A", 20), Spec("B", 45), Spec("C", 30), Spec("D", 60)),
            listOf(Spec("A", 60), Spec("B", 45), Spec("C", 30, screen = false)),
        )
        for ((k, tasks) in accounts.withIndex()) for (into in listOf(30_000L, 2 * min, 4 * min)) {
            val s = account(false, *tasks.toTypedArray())
            val before = recordAt(s, now, until, mode)
            val (plan, _) = laid(s, before, mode, SchedulerIntent.RefreshSchedule(now, until, 0L, emptyList(), 0L))
            assertEquals(emptyList(), strays(plan, now, until), "account $k before the action")
            val at = plan.panels.filter { it.screenBreak && it.startEpochMillis > now + 10 * min }.minOf { it.startEpochMillis } + into
            val periods = SchedulerDomain.breakEnvironment(plan, at, until, TimeZone.UTC, mode, before).periods
            val moved = SchedulerDomain.stepScreenBreaks(plan.screenBreaks, before, at - 1, periods, mode).record.let { SchedulerDomain.actScreenBreaks(plan.screenBreaks, it, at, periods, mode).record }
            val (again, settled) = laid(plan, moved, mode, SchedulerIntent.RepairSchedule(at))
            assertTrue(again.panels != plan.panels, "account $k: the action moved nothing")
            failures += wrong("account $k, an action ${into / 1000} s into a break", again, at, until, moved, settled)
        }
        assertTrue(failures.isEmpty(), "${failures.size}:\n" + failures.take(12).joinToString("\n"))
    }

    @Test
    fun the_place_a_break_left_goes_to_the_run_beside_it_that_has_the_less_of_its_minimum() {
        val (a, b, c) = listOf("A", "B", "C").map(::TaskId)
        val model = ScoreModel(listOf(PlanTask(a, 0.34, 60 * min), PlanTask(b, 0.33, 45 * min), PlanTask(c, 0.33, 30 * min)), emptyList(), emptyList(), 0L, day)
        fun again(vararg runs: Triple<TaskId, Long, Long>): List<Triple<TaskId, Long, Long>> {
            val previous = runs.map { (id, from, to) -> ScheduleOptimizer.Run(model.indexOf.getValue(id), (from * min).toDouble(), (to * min).toDouble(), -1) }
            return InstantSchedule(model).repair(model.cursor(), previous, previous.last().toU, breakMillis = 5.0 * min).map { Triple(model.tasks[it.task].id, it.fromU.toLong() / min, it.toU.toLong() / min) }
        }
        assertEquals(listOf(Triple(a, 0L, 65L)), again(Triple(a, 0L, 30L), Triple(a, 35L, 65L)), "in the middle of a run")
        assertEquals(listOf(Triple(a, 0L, 60L), Triple(b, 60L, 85L)), again(Triple(a, 0L, 60L), Triple(b, 65L, 85L)), "the one after it is short")
        assertEquals(listOf(Triple(a, 0L, 25L), Triple(b, 25L, 70L)), again(Triple(a, 0L, 20L), Triple(b, 25L, 70L)), "the one before it is")
    }

    @Test
    fun a_run_a_break_has_come_over_goes_on_for_as_long_as_that_took() {
        val (a, b, c) = listOf("A", "B", "C").map(::TaskId)
        fun again(breakAt: Long, plan: List<Triple<TaskId, Long, Long>>, block: PlanBlock? = null, inTheBreaks: Set<TaskId> = emptySet()): List<Triple<TaskId, Long, Long>> =
            ScheduleFill.run(
                ScheduleFill.Input(
                    startMillis = 0L, horizonMillis = plan.last().third * min, lookbackMillis = 0L,
                    ruleState = listOf(PlanTask(a, 0.34, 60 * min), PlanTask(b, 0.33, 45 * min), PlanTask(c, 0.33, 30 * min)),
                    periods = listOf(RestrictivePeriod(breakAt * min, (breakAt + 5) * min, PeriodKinds.INACTIVITY)), blocks = listOfNotNull(block), history = emptyList(),
                    adopted = plan.map { (id, from, to) -> RulePlacement(id, from * min, to * min, null) }, instant = true, breakMillis = 5 * min, mayBeInTheBreaks = inTheBreaks,
                ),
            ).placements.map { Triple(it.taskId, it.startMillis / min, it.endMillis / min) }

        val roomy = listOf(Triple(a, 0L, 60L), Triple(b, 60L, 150L), Triple(c, 150L, 180L), Triple(a, 180L, 260L))
        assertEquals(listOf(Triple(a, 0L, 40L), Triple(a, 45L, 65L), Triple(b, 65L, 150L)) + roomy.drop(2), again(40, roomy), "in the middle of it")
        assertEquals(roomy.take(2) + listOf(Triple(c, 155L, 185L), Triple(a, 185L, 260L)), again(150, roomy), "where it begins")
        assertEquals(roomy.take(1) + listOf(Triple(b, 60L, 100L), Triple(b, 105L, 150L)) + roomy.drop(2), again(100, roomy), "one that has its minimum all the same is as it was")
        assertEquals(listOf(Triple(a, 0L, 40L), Triple(a, 45L, 60L)) + roomy.drop(1), again(40, roomy, inTheBreaks = setOf(a)), "so is one that may be in the break")

        val tight = listOf(Triple(a, 0L, 60L), Triple(b, 60L, 105L), Triple(c, 105L, 180L))
        assertEquals(listOf(Triple(a, 0L, 40L), Triple(a, 45L, 60L)) + tight.drop(1), again(40, tight), "the one after it has no more than its own")
        val some = listOf(Triple(a, 0L, 60L), Triple(b, 60L, 108L), Triple(c, 108L, 180L))
        assertEquals(listOf(Triple(a, 0L, 40L), Triple(a, 45L, 63L), Triple(b, 63L, 108L)) + some.drop(2), again(40, some), "or only a little more")
        val placed = listOf(Triple(a, 0L, 60L), Triple(b, 80L, 180L))
        assertEquals(listOf(Triple(a, 0L, 40L), Triple(a, 45L, 60L)), again(40, placed, PlanBlock(c, 60 * min, 80 * min)).filter { it.third <= 60L }, "nothing is taken from a block of the user's")
    }

    @Test
    fun who_is_there_for_a_break_alone_is_in_no_run_of_the_plan() {
        val (walk, cook) = listOf(TaskId("walk"), TaskId("cook"))
        val stretch = InTheBreaks.Stretch(100 * min, 105 * min, listOf(walk to 1.0, cook to 1.0), passing = false)
        fun of(chosen: TaskId, vararg runs: PlanBlock) = InTheBreaks.laid(listOf(stretch), listOf(PlanBlock(chosen, 100 * min, 105 * min)), runs.toList()).single().let { it.taskId to it.alone }
        assertEquals(walk to true, of(walk), "nobody of them beside it")
        assertEquals(cook to false, of(walk, PlanBlock(cook, 60 * min, 100 * min)), "the run before it goes on")
        assertEquals(cook to false, of(walk, PlanBlock(cook, 105 * min, 130 * min)), "the run after it begins with it")
        assertEquals(walk to false, of(walk, PlanBlock(cook, 60 * min, 100 * min), PlanBlock(walk, 105 * min, 130 * min)), "a break that comes where one was leaves it there")
        // Of the two beside it, who has the less of their minimum.
        fun between(before: Long, after: Long, vararg more: PlanBlock): TaskId =
            InTheBreaks.laid(
                listOf(stretch, InTheBreaks.Stretch(110 * min, 115 * min, listOf(cook to 1.0), passing = false)), listOf(PlanBlock(cook, 100 * min, 105 * min), PlanBlock(cook, 110 * min, 115 * min)),
                listOf(PlanBlock(cook, (100 - before) * min, 100 * min), PlanBlock(walk, 105 * min, (105 + after) * min)) + more, minimum = mapOf(walk to 30 * min, cook to 20 * min),
            ).first().taskId
        assertEquals(cook, between(before = 40, after = 60), "both have it: who was there")
        assertEquals(walk, between(before = 40, after = 5), "the one after it is short")
        assertEquals(cook, between(before = 5, after = 20), "both are, the one before it more")
        assertEquals(cook, between(before = 40, after = 5, PlanBlock(walk, 115 * min, 140 * min)), "a run goes on over the next break")

        // What is made of a plan is made without them, and a run is none of them for the one that touches it.
        fun panel(id: String, from: Long, to: Long) = TaskPanel(id = id, taskId = walk, title = "Walk", startEpochMillis = from * min, endEpochMillis = to * min, pinned = false, auto = true)
        val alone = panel(SchedulerDomain.BREAK_FILLER_ID_PREFIX + "0", 100, 105)
        assertEquals(emptyList(), SchedulerDomain.placementsOf(listOf(alone)))
        val joined = SchedulerDomain.mergeSameTaskPanels(listOf(alone, panel("auto/3", 105, 130))).single()
        assertFalse(SchedulerDomain.isBreakFiller(joined))
        assertEquals(100 * min to 130 * min, SchedulerDomain.placementsOf(listOf(joined)).single().let { it.startMillis to it.endMillis })
    }
}
