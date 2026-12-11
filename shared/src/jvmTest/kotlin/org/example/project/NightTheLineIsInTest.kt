package org.example.project

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **The night the line is in, at a screen** (2026-12-11; `docs/scheduler/scheduler_requirements.md`: *"A 'mode rule' …
 * can add or remove elements only at the position of the chip"*; user 2026-10-01: *"the sleep period must retract to the
 * now line"*; 2026-11-06: the Sleep period reaching the line is eaten by it as it moves, the line on a task).
 *
 * The plan keeps the rest of the night as sleep, as it keeps every night ahead; what a line still at a screen is on there
 * is the mode-1 branch's, held at the line. Until 2026-12-11 the whole rest of the night gave way: the big scheduler
 * worked through it (21:38 → 06:28 on account 3) while every later night stood.
 */
class NightTheLineIsInTest {
    private val MIN = 60_000L
    private val day = 86_400_000L
    private val tz = TimeZone.UTC

    private fun account(nowDay: Long): SchedulerState {
        var s = SchedulerState.empty()
        val root = s.lists[s.rootListId]!!
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(root.cellIds[0], "Work"))
        // Sleep 23:00 → 07:30 (UTC), the default 8 h 30.
        return SchedulerReducer.reduce(s, SchedulerIntent.SetSleepSchedule(SleepSchedule(), nowDay))
    }

    @Test
    fun the_rest_of_the_night_stands_and_the_line_is_on_a_held_run() {
        val nowDay = 1_700_000_000_000L / day
        // 00:30, an hour and a half into the night, the computer unlocked (mode 1).
        val now = (nowDay + 1) * day + 30 * MIN
        val state = account(nowDay)
        val night =
            SchedulerDomain.sleepPanels(state.sleep, now - day, now + day, tz)
                .first { it.startEpochMillis <= now && now < it.endEpochMillis }
        val filled =
            SchedulerDomain.fillSchedule(state, now, timeZone = tz, tpMode = DynamicPeriods.MODE_AT_SCREEN, horizonMillis = now + 2 * day)
        val ahead = filled.filter { it.taskId != null && !it.isRestrictivePeriod && !it.screenBreak && it.endEpochMillis > now + MIN }
        val planInNight = ahead.filter { !SchedulerDomain.isLineBranch(it) && it.startEpochMillis < night.endEpochMillis && it.endEpochMillis > now + MIN }
        assertTrue(
            planInNight.isEmpty(),
            "the plan works through the rest of the night the line is in: ${planInNight.map { "${(it.startEpochMillis - now) / MIN}..${(it.endEpochMillis - now) / MIN} min" }}",
        )
        val held = filled.filter { SchedulerDomain.isLineBranch(it) && it.startEpochMillis < night.endEpochMillis && it.endEpochMillis > now }
        assertTrue(held.isNotEmpty(), "nothing held at the line for a line still at a screen in the night")
        // The night after stands the same way: the plan works the day between.
        val dayRuns = ahead.filter { !SchedulerDomain.isLineBranch(it) && it.startEpochMillis >= night.endEpochMillis }
        assertTrue(dayRuns.isNotEmpty(), "the day after the night is not planned")
    }
}
