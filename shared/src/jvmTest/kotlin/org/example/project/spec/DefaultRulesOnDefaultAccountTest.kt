package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerState

/**
 * **Does a fresh account's calendar obey `docs/scheduler/default_scheduler_rules.md`?** — the default rules alone (the
 * three production screen breaks, the default Sleep schedule and its hour before bed), the line drawn ahead of now over
 * three days ([DrawnLine]), judged by [DefaultRulesOracle]. The real-account half is `DefaultRulesOnRealAccountTest`.
 */
class DefaultRulesOnDefaultAccountTest {
    private val day = 86_400_000L

    private fun check(nowOffsetMillis: Long) {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val t0 = 1_900_800_000_000L / day * day
        val now = t0 + nowOffsetMillis
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        // The app at its first moment: the engine's first step writes the record the calendar then draws from (with no
        // record at all, the line before it is the start state's one stretch of "no screen", and the 20s break of
        // i = −∞ is due at the line).
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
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
}
