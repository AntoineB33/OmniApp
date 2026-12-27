package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * The plan in each mode the chip can be in (`docs/scheduler/default constraints and optimization goals.md`, 2026-12-25). A mode is read as if it
 * lasted: with every device locked, by default no "exhausting the eyes" is at the chip, so the plan is of the tasks that do not
 * need them ("Minimize "inactivity""). Where there is none, it is what comes at the return, the same in every mode.
 */
class PlanInEachModeTest {
    private val HOUR = 3_600_000L

    /** 2023-11-14 10:13:20 UTC. */
    private val NOW = 1_699_956_800_000L

    private fun account(offScreen: Boolean): SchedulerState {
        var s = SchedulerState.empty()
        listOf("Screen", "Walk").forEachIndexed { i, title ->
            val row = s.lists[s.rootListId]!!.cellIds.let { it.getOrNull(i) ?: it.last() }
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(row, title))
        }
        val walk = s.tasks.values.single { it.title == "Walk" }
        return s.copy(
            tasks = if (offScreen) s.tasks + (walk.id to walk.withResilience(PeriodKinds.NO_SCREEN, 1.0)) else s.tasks,
            sleep = SleepSchedule(), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS,
        )
    }

    /** To the second: the rest a mode leaves at the chip itself is the last instant of one that ends there. */
    private fun inSeconds(plan: List<Triple<String, Long, Long>>) = plan.map { Triple(it.first, it.second / 1000, it.third / 1000) }

    private fun fill(now: Long, mode: Int, offScreen: Boolean = true) =
        SchedulerDomain.fillSchedule(account(offScreen), now, kotlinx.datetime.TimeZone.UTC, horizonMillis = now + 12 * HOUR, tpMode = mode, frozenBreaks = anchoredRecord(now))
            .map { Triple(it.title, it.startEpochMillis, it.endEpochMillis) }

    @Test
    fun with_every_task_needing_the_eyes_the_plan_is_the_same_in_every_mode() {
        val unlocked = fill(NOW, ChipMode.NOTHING, offScreen = false)
        assertTrue(unlocked.any { it.first == "Screen" } && unlocked.any { it.first == "Walk" })
        for (mode in listOf(ChipMode.ON_BREAK, DynamicPeriods.MODE_AWAY)) 
            assertEquals(inSeconds(unlocked), inSeconds(fill(NOW, mode, offScreen = false)), ChipMode.label(mode))
    }

    /** With every screen off nothing is asked of the chip: what is planned goes on, on paper as on a screen. */
    @Test
    fun with_every_screen_off_the_plan_is_the_same() {
        val on = fill(NOW, ChipMode.NOTHING)
        assertTrue(on.any { it.first == "Screen" } && on.any { it.first == "Walk" })
        for (mode in listOf(ChipMode.ON_BREAK, DynamicPeriods.MODE_AWAY)) assertEquals(on, fill(NOW, mode), ChipMode.label(mode))
    }

    @Test
    fun a_line_in_the_night_at_a_screen_is_on_no_task_that_needs_the_eyes() {
        val night = NOW + 16 * HOUR // 02:13
        val planned = fill(night, DynamicPeriods.MODE_AT_SCREEN)
        val wake = night + 5 * HOUR
        assertTrue(planned.none { it.first == "Screen" && it.second < wake }, "a task needing the eyes in the night: $planned")
        assertTrue(planned.any { it.first == "Screen" }, "and after it")
    }

    /** *""intensive screen tasks" → no "less intensive screen tasks""*: under a mode asking for the one, the plan is of the tasks of it. */
    @Test
    fun a_mode_asking_for_a_kind_of_screen_time_plans_the_tasks_of_it() {
        val s = account(offScreen = false).let {
            SchedulerReducer.reduce(it, SchedulerIntent.AddTaskCategory(it.tasks.values.single { t -> t.title == "Walk" }.id, SchedulerDomain.LESS_INTENSIVE_CATEGORY))
        }
        fun planned(state: SchedulerState, mode: Int) =
            SchedulerDomain.fillSchedule(state, NOW, kotlinx.datetime.TimeZone.UTC, horizonMillis = NOW + 8 * HOUR, tpMode = mode, frozenBreaks = anchoredRecord(NOW))
                .filter { it.taskId != null }.map { it.title }.toSet()
        assertEquals(setOf("Screen"), planned(s, ChipMode.INTENSIVE))
        assertEquals(setOf("Walk"), planned(s, ChipMode.LESS_INTENSIVE))
        assertEquals(setOf("Screen", "Walk"), planned(s, ChipMode.NOTHING))
        // An account with no such task is planned the same in every one.
        for (mode in listOf(ChipMode.INTENSIVE, ChipMode.LESS_INTENSIVE)) assertEquals(setOf("Screen", "Walk"), planned(account(offScreen = false), mode))
    }
}
