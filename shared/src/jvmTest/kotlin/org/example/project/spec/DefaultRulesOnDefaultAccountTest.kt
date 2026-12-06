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

    /**
     * The chip [intoMillis] inside the first break of [kind] the default account draws from 9:00, the line lived up to
     * there at a screen by the engine's own step, and judged with no past — as `specCheck` judges a real account. The
     * break running at the chip is on the line whole (`scheduler_requirements.md`: the line runs from −∞, its past
     * included), so its end is the next due's anchor: `end of ("20s break" for ≥ 20s)`, a 20s break started 6 s before
     * the chip is one 20 s break, not a 14 s piece (`specCheck`, 2026-12-06 12:00: the next 20s break was judged 14 s
     * late against now + 20 min).
     */
    private fun checkInside(kind: String, intoMillis: Long) {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val t0 = 1_900_800_000_000L / day * day
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        var t = t0 + 9 * 3_600_000L
        fun step(now: Long, record: org.example.project.scheduler.domain.FrozenScreenBreaks?) =
            SchedulerDomain.stepScreenBreaks(
                state.screenBreaks, record, now, SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC, frozen = record).periods,
                DynamicPeriods.MODE_AT_SCREEN,
            ).record
        var record = step(t, null)
        val first = DrawnLine.of(state, t, t + 3 * day, TimeZone.UTC, record).let {
            when (kind) { "20s" -> it.breaks20; "5min" -> it.breaks5; else -> it.breaks15 }
        }.first()
        val now = first.start + intoMillis
        while (t < now) {
            t = minOf(now, t + 30_000L)
            record = step(t, record)
        }
        val line = DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, record)
        val violations = DefaultRulesOracle.check(line)
        println("default account, the chip ${intoMillis / 1000} s into the $kind break of ${DefaultRulesOracle.clock(first.start)} UTC:\n" + DefaultRulesOracle.report(violations))
        violations.firstOrNull()?.let { println("  around the first one:\n" + DrawnLine.dump(line, it.atMillis - 90 * 60_000, it.atMillis + 30 * 60_000)) }
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
    }

    /**
     * A block the user placed for the account's one task over [blockFrom, blockTo) (offsets from midnight), the plan made
     * from [nowOffsetMillis]: R42's "first x … for R" takes only an R that can be chosen, and a break overlapping the
     * user's block of a task whose tree rules refuse it would remove what a generated script must not remove (R78) — the
     * breaks due inside it move to where they can be chosen.
     */
    private fun checkWithUserBlock(nowOffsetMillis: Long, blockFrom: Long, blockTo: Long) {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val t0 = 1_900_800_000_000L / day * day
        val now = t0 + nowOffsetMillis
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", t0 + blockFrom, t0 + blockTo, org.example.project.scheduler.model.PanelPins(existence = true)))
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        SchedulerReducer.frozenScreenBreaks = { first }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * day }
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        state =
            try {
                SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + 3 * day))
            } finally {
                SchedulerReducer.releaseEngineSeams()
                java.util.TimeZone.setDefault(zone)
            }
        val line = DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, first)
        assertTrue(line.tasks.any { it.byUser }, "the user's block is drawn")
        val violations = DefaultRulesOracle.check(line)
        println("default account from ${DefaultRulesOracle.clock(now)} UTC, the user's block ${DefaultRulesOracle.clock(t0 + blockFrom)}..${DefaultRulesOracle.clock(t0 + blockTo)}:\n" + DefaultRulesOracle.report(violations))
        println("  drawn:\n" + DrawnLine.dump(line, now, t0 + blockTo + 30 * 60_000))
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
    }

    @Test
    fun a_users_block_across_the_20s_and_5min_dues() = checkWithUserBlock(9 * 3_600_000L, 9 * 3_600_000L + 10 * 60_000, 10 * 3_600_000L + 30 * 60_000)

    @Test
    fun a_users_block_across_the_15min_due() = checkWithUserBlock(9 * 3_600_000L, 10 * 3_600_000L + 50 * 60_000, 11 * 3_600_000L + 40 * 60_000)

    /**
     * A block the user placed from 21:15 into the night (22:00) moves the 5min break due at 21:17 and the 15min break due
     * at 22:17 to its end, 23:15 (R42). The 15min one places nothing there (its window holds the night's start), so the
     * 5min one is not cancelled by it: it starts at 23:15 (`let u = first x ≥ l(Locked, t) for "5min break" from x`).
     * Judged on the breaks alone: that the night does not give way to the block is R96's, open
     * (`docs/scheduler_compliance.md` § L).
     */
    @Test
    fun a_users_block_into_the_night_keeps_the_5min_break_at_its_end() {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val h = 3_600_000L
        val t0 = 1_900_800_000_000L / day * day
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        val blockEnd = t0 + 23 * h + 15 * 60_000
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", t0 + 21 * h + 15 * 60_000, blockEnd, org.example.project.scheduler.model.PanelPins(existence = true)))
        val now = t0 + 9 * h
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        val line = DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, first)
        println(DrawnLine.dump(line, t0 + 20 * h, t0 + 24 * h))
        assertTrue(line.breaks5.any { it.start == blockEnd }, "no 5min break at the block's end, ${DefaultRulesOracle.clock(blockEnd)}")
        assertTrue(line.breaks15.none { it.start == blockEnd }, "a 15min break at the block's end, whose window holds the night's start")
        assertTrue((line.breaks20 + line.breaks5 + line.breaks15).none { it.start < blockEnd && it.end > t0 + 21 * h + 15 * 60_000 }, "a break inside the user's block")
    }

    @Test
    fun from_inside_a_20s_break() = checkInside("20s", 6_000L)

    @Test
    fun from_inside_a_5min_break() = checkInside("5min", 47_000L)

    @Test
    fun from_inside_a_15min_break() = checkInside("15min", 4 * 60_000L)

    @Test
    fun from_the_morning() = check(9 * 3_600_000L)

    @Test
    fun from_the_evening_before_bed() = check(22 * 3_600_000L + 30 * 60_000L)

    @Test
    fun with_a_task_from_the_morning() = check(9 * 3_600_000L, withTask = true)

    @Test
    fun with_a_task_from_the_evening_before_bed() = check(22 * 3_600_000L + 30 * 60_000L, withTask = true)
}
