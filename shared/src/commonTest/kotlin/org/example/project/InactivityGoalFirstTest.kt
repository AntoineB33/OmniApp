package org.example.project

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/default constraints and optimization goals.md` D7: *`goals: minimize "inactivity" ≫ (PresenceRatios, MinimumTimes)`*, read
 * with D40 (`"inactivity" ↔ no Tasks`) and `scheduler requirements.md` R49 (*"G₂ is only a tie-breaker of G₁"*).
 *
 * The first goal is never traded for the second: wherever a task may run, the plan has one, even where the time there is
 * shorter than every task's minimum execution time (a run short of its minimum is the price the second goal pays). Random
 * accounts whose minimums (20–110 min) are mostly longer than the stretches between the hourly breaks, no night, every
 * task free to run at a screen: an instant ahead with no run must be inside a break.
 */
class InactivityGoalFirstTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val T0 = 1_000_000_020_000L

    @BeforeTest fun open() = CalendarHorizonFixture.show(8 * HOUR)

    @AfterTest
    fun close() {
        SchedulerReducer.tpMode = { DynamicPeriods.MODE_AT_SCREEN }
        CalendarHorizonFixture.close()
    }

    @Test
    fun no_time_is_left_without_a_task_to_keep_a_minimum_execution_time() {
        var sampled = 0
        for (seed in 0 until 10) {
            val random = Random(seed)
            var s = SchedulerState.empty()
            repeat(1 + random.nextInt(4)) { k ->
                val cell = s.lists[s.rootListId]!!.cellIds.first { s.cells[it]?.taskId == null }
                s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(cell, "Task $k"))
            }
            for (task in s.tasks.values) s = SchedulerReducer.reduce(s, SchedulerIntent.SetTaskMinimumTime(task.id, 20 + random.nextInt(91)))
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetSleepSchedule(SleepSchedule(sleepDurationMinutes = 0), todayEpochDay = T0 / (24 * HOUR)))
            val now = T0 + random.nextLong(HOUR) / 1_000 * 1_000
            val until = now + 6 * HOUR
            s = SchedulerReducer.reduce(s, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = until))
            val runs = SchedulerDomain.placementsAhead(s.panels, now)
            var t = now + 1_000
            while (t < until - 30 * MIN) {
                if (runs.none { it.startMillis <= t && t < it.endMillis }) {
                    assertTrue(
                        s.panels.any { it.screenBreak && it.startEpochMillis <= t && t < it.endEpochMillis },
                        "seed $seed: no task at ${(t - now) / 1000} s past the line and no break there",
                    )
                }
                sampled++
                t += 13_000
            }
        }
        println("$sampled instants sampled")
    }
}
