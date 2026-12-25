package org.example.project.spec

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
 * A fresh account at its first moment, judged by [EyesRulesOracle]: the elements of the startup (`scheduler_requirements.md`)
 * and the rules, nothing behind the line. *"i is −infinity"* places the first 20s break at the chip. None of it is the user's edit.
 */
class StartStateTest {
    private val day = 86_400_000L
    private val h = 3_600_000L

    private fun check(offset: Long, withTask: Boolean) {
        DrawnLine.zone = java.time.ZoneOffset.UTC
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            val t0 = 1_900_800_000_000L / day * day
            val now = t0 + offset
            var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
            if (withTask) state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
            val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
            val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
            if (withTask) {
                SchedulerReducer.frozenScreenBreaks = { first }
                SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * day }
                state =
                    try {
                        SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + 3 * day))
                    } finally {
                        SchedulerReducer.releaseEngineSeams()
                    }
            }
            assertTrue(state.panels.none(SchedulerDomain::isUsersEdit), "something of a fresh account is a user's edit")
            val line = DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, first)
            val violations = line.check()
            println("fresh account at ${DrawnLine.clock(now)}${if (withTask) ", one task" else ""}:\n" + line.report(violations))
            assertTrue(violations.isEmpty(), "${violations.size} places where a fresh account breaks default_scheduler_rules.md (printed above)")
            // The first 20s break is at the chip, or 20 minutes after the night it is in, its hour before included: both are
            // "looking 20 feet away".
            val from = EyesRulesOracle.merge(line.sleeps + line.beforeBeds).firstOrNull { it.start <= now && now < it.end }?.let { it.end + 20 * 60_000L } ?: now
            assertTrue(line.breaks20.firstOrNull()?.start?.let { it - from in 0..1 } == true, "the first 20s break is not at the chip: ${line.breaks20.firstOrNull()}")
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    @Test fun a_fresh_account_in_the_morning() = check(9 * h, withTask = false)

    @Test fun a_fresh_account_in_the_morning_with_a_task() = check(9 * h, withTask = true)

    @Test fun a_fresh_account_late_in_the_evening() = check(22 * h + 30 * 60_000L, withTask = false)
}
