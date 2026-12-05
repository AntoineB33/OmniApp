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
 * **Does a fresh account's calendar obey `docs/scheduler/default_scheduler_rules.md`?** — the default rules alone (the
 * three production screen breaks, the default Sleep schedule and its hour before bed), the line drawn ahead of now over
 * three days ([DrawnLine]), judged by [DefaultRulesOracle]. The real-account half is `DefaultRulesOnRealAccountTest`.
 */
class DefaultRulesOnDefaultAccountTest {
    private val day = 86_400_000L

    private fun check(nowOffsetMillis: Long, withTask: Boolean = false) {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val t0 = 1_900_800_000_000L / day * day
        val now = t0 + nowOffsetMillis
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        if (withTask) {
            // One on-screen task: the plan is made from now, as the app makes it, and the line at a screen must be on it
            // wherever a task can be (`minimize "inactivity"`).
            state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        }
        // The app at its first moment: the engine's first step writes the record the calendar then draws from (with no
        // record at all, the line before it is the start state's one stretch of "no screen", and the 20s break of
        // i = −∞ is due at the line).
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        if (withTask) {
            SchedulerReducer.frozenScreenBreaks = { first }
            SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * day }
            // The reducer lays the nights in the device's zone: the case is read in UTC, so the device is in UTC.
            val zone = java.util.TimeZone.getDefault()
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
            state =
                try {
                    SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + 3 * day))
                } finally {
                    SchedulerReducer.releaseEngineSeams()
                    java.util.TimeZone.setDefault(zone)
                }
            assertTrue(state.panels.any { it.taskId != null }, "the case needs a plan")
        }
        val line = DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, first)
        val violations = DefaultRulesOracle.check(line)
        println("default account from ${DefaultRulesOracle.clock(now)} UTC, 3 days:\n" + DefaultRulesOracle.report(violations))
        violations.firstOrNull()?.let { println("  around the first one:\n" + DrawnLine.dump(line, it.atMillis - 90 * 60_000, it.atMillis + 30 * 60_000)) }
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
    }

    @Test
    fun from_the_morning() = check(9 * 3_600_000L)

    @Test
    fun from_the_evening_before_bed() = check(22 * 3_600_000L + 30 * 60_000L)

    @Test
    fun with_a_task_from_the_morning() = check(9 * 3_600_000L, withTask = true)

    @Test
    fun with_a_task_from_the_evening_before_bed() = check(22 * 3_600_000L + 30 * 60_000L, withTask = true)
}
