package org.example.project

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md` R77: *"A generated script must never change the left side of the chip."*
 *
 * A plan made, the chip moved on through it, then a change of the tasks and a new run of the generator from the chip
 * (and its extension further): everything on the line before the chip is what it was. Random accounts, random walks.
 */
class ScriptKeepsTheLeftOfTheChipTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val T0 = 1_000_000_020_000L

    @BeforeTest fun open() = CalendarHorizonFixture.show(8 * HOUR)

    @AfterTest
    fun close() {
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
        CalendarHorizonFixture.close()
    }

    /**
     * What the line holds before [chip], whatever holds it: for each task, the stretches it ran — its blocks cut at the
     * chip and its record (an elapsed block is banked into its task's record, `advanceSchedule`) — merged; for the rest,
     * each block cut at the chip.
     */
    private fun leftOf(s: SchedulerState, chip: Long): List<String> {
        val runs = s.panels.filter { it.taskId != null && it.startEpochMillis < chip }
            .map { it.taskId!! to TaskTimeRange(it.startEpochMillis, minOf(it.endEpochMillis, chip)) } +
            s.tasks.values.flatMap { t -> t.record.filter { it.startEpochMillis < chip }.map { t.id to TaskTimeRange(it.startEpochMillis, minOf(it.endEpochMillis, chip)) } }
        val tasks = runs.groupBy({ it.first }, { it.second }).map { (id, ranges) ->
            "${id.value} " + SchedulerDomain.mergeOccupied(ranges).joinToString { "${it.startEpochMillis}..${it.endEpochMillis}" }
        }
        val others = s.panels.filter { it.taskId == null && it.startEpochMillis < chip }
            .map { "${it.title} ${it.startEpochMillis}..${minOf(it.endEpochMillis, chip)}" }
        return (tasks + others).sorted()
    }

    private fun account(random: Random): SchedulerState {
        var s = SchedulerState.empty()
        repeat(2 + random.nextInt(3)) { k ->
            val cell = s.lists[s.rootListId]!!.cellIds.first { s.cells[it]?.taskId == null }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(cell, "Task $k"))
        }
        for (task in s.tasks.values) s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(task.id, 5 + random.nextInt(40)))
        return SchedulerReducer.reduce(s, SchedulerIntent.SetSleepSchedule(SleepSchedule(sleepDurationMinutes = 0), todayEpochDay = T0 / (24 * HOUR)))
    }

    @Test
    fun a_run_from_the_chip_leaves_what_is_before_it_as_it_was() {
        var compared = 0
        for (seed in 0 until 12) {
            val random = Random(seed)
            var s = account(random)
            s = SchedulerReducer.reduce(s, SchedulerIntent.RefreshSchedule(T0, horizonCapMillis = T0 + 6 * HOUR))
            // The chip lives the plan for a while.
            var chip = T0
            repeat(1 + random.nextInt(6)) {
                chip += (1 + random.nextInt(40)) * MIN
                s = SchedulerReducer.reduce(s, SchedulerIntent.AdvanceSchedule(chip))
            }
            val before = leftOf(s, chip)
            assertTrue(before.isNotEmpty(), "seed $seed: the case needs a past")
            // A change of the tasks, then the generator from the chip, and its extension.
            val task = s.tasks.values.toList()[random.nextInt(s.tasks.size)]
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(task.id, 5 + random.nextInt(40)))
            s = SchedulerReducer.reduce(s, SchedulerIntent.RefreshSchedule(chip, horizonCapMillis = chip + 3 * HOUR))
            assertEquals(before, leftOf(s, chip), "seed $seed: the run changed the line before the chip")
            s = SchedulerReducer.reduce(s, SchedulerIntent.ExtendSchedule(chip))
            assertEquals(before, leftOf(s, chip), "seed $seed: the extension changed the line before the chip")
            compared += before.size
        }
        println("$compared blocks before the chip compared")
    }
}
