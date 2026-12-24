package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * What is planned ahead is what the chip will live once a device is unlocked (`default_scheduler_rules_english.md`,
 * 2026-12-23: only the chip is excluded from the breaks in mode "rest"): the plan is the same in the three modes, and a
 * night keeps its place over a line at a screen.
 */
class DevicesChangeNoPlanTest {
    private val HOUR = 3_600_000L

    /** 2023-11-14 10:13:20 UTC. */
    private val NOW = 1_699_956_800_000L

    private fun account(): SchedulerState {
        var s = SchedulerState.empty()
        listOf("Screen", "Walk").forEachIndexed { i, title ->
            val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
        }
        val walk = s.tasks.values.single { it.title == "Walk" }
        return s.copy(
            tasks = s.tasks + (walk.id to walk.withResilience(PeriodKinds.NO_SCREEN, 1.0)),
            sleep = SleepSchedule(), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS,
        )
    }

    private fun fill(now: Long, mode: Int) =
        SchedulerDomain.fillSchedule(account(), now, kotlinx.datetime.TimeZone.UTC, horizonMillis = now + 12 * HOUR, tpMode = mode, frozenBreaks = anchoredRecord(now))
            .map { Triple(it.title, it.startEpochMillis, it.endEpochMillis) }

    @Test
    fun the_plan_is_the_same_whatever_the_devices_do() {
        val atScreen = fill(NOW, DynamicPeriods.MODE_AT_SCREEN)
        assertTrue(atScreen.any { it.first == "Screen" } && atScreen.any { it.first == "Walk" })
        assertEquals(atScreen, fill(NOW, DynamicPeriods.MODE_AWAY), "every device locked")
        assertEquals(atScreen, fill(NOW, DynamicPeriods.MODE_ON_BREAK), "in a break")
    }

    @Test
    fun a_line_in_the_night_at_a_screen_is_on_no_task_that_needs_the_eyes() {
        val night = NOW + 16 * HOUR // 02:13
        val planned = fill(night, DynamicPeriods.MODE_AT_SCREEN)
        val wake = night + 5 * HOUR
        assertTrue(planned.none { it.first == "Screen" && it.second < wake }, "a task needing the eyes in the night: $planned")
        assertTrue(planned.any { it.first == "Screen" }, "and after it")
    }
}
