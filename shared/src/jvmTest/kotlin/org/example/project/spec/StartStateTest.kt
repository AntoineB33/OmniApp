package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/default_scheduler_rules.md` D41–D42: *"start: not user edit: "no computer unlocked" on (−∞, +∞), "no
 * phone unlocked" on (−∞, +∞), "inactivity" on (−∞, +∞)"*, read with `scheduler_requirements.md` R47 (*"start: gives
 * the state of the line at the absolute start of the program"*) and `consequences.md` C11 (*"i = −∞ places the first
 * "20s break" at the right of the chip"*), C18 (*"The startup state is not a user edit"*).
 *
 * A fresh account at its first moment, judged by [DefaultRulesOracle] WITH that past: Locked on (−∞, now), no break
 * taken. So the anchors the start state gives are checked — the first 20s break from −∞, the 5min and 15min breaks
 * from the end of that endless stretch of "no screen" at the chip — beside every rule ahead. None of it is the user's
 * edit, and with a task the plan takes the inactivity off every stretch it may run in (the oracle's "a line at a screen
 * with no task").
 */
class StartStateTest {
    private val day = 86_400_000L
    private val h = 3_600_000L

    private fun check(offset: Long, withTask: Boolean) {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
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
            val past = DefaultRulesOracle.Past(now, listOf(DefaultRulesOracle.Span(BreakMachine.START_OF_LINE, now)), emptyList(), emptyList(), emptyList())
            val line = DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, first, past)
            val violations = DefaultRulesOracle.check(line)
            println("fresh account at ${DefaultRulesOracle.clock(now)}${if (withTask) ", one task" else ""}:\n" + DefaultRulesOracle.report(violations))
            assertTrue(violations.isEmpty(), "${violations.size} places where a fresh account breaks default_scheduler_rules.md (printed above)")
            // C11: the first 20s break at the right of the chip.
            assertTrue(line.breaks20.firstOrNull()?.start == now, "the first 20s break is not at the chip: ${line.breaks20.firstOrNull()}")
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    @Test fun a_fresh_account_in_the_morning() = check(9 * h, withTask = false)

    @Test fun a_fresh_account_in_the_morning_with_a_task() = check(9 * h, withTask = true)

    @Test fun a_fresh_account_late_in_the_evening() = check(22 * h + 30 * 60_000L, withTask = false)
}
