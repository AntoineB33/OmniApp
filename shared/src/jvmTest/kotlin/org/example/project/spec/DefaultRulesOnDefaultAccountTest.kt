package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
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
 * three days ([DrawnLine]), judged by [EyesRulesOracle]. The real-account half is `DefaultRulesOnRealAccountTest`.
 */
class DefaultRulesOnDefaultAccountTest {
    private val day = 86_400_000L

    private fun check(nowOffsetMillis: Long, withTask: Boolean = false) {
        DrawnLine.zone = java.time.ZoneOffset.UTC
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
        val violations = line.check()
        println("default account from ${DrawnLine.clock(now)} UTC, 3 days:\n" + line.report(violations))
        violations.firstOrNull()?.let { println("  around the first one:\n" + line.dump(it.at - 90 * 60_000, it.at + 30 * 60_000)) }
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
        DrawnLine.zone = java.time.ZoneOffset.UTC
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
        val violations = line.check()
        println("default account, the chip ${intoMillis / 1000} s into the $kind break of ${DrawnLine.clock(first.start)} UTC:\n" + line.report(violations))
        violations.firstOrNull()?.let { println("  around the first one:\n" + line.dump(it.at - 90 * 60_000, it.at + 30 * 60_000)) }
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
    }

    /**
     * A block the user placed for the account's one task over [blockFrom, blockTo) (offsets from midnight), the plan made
     * from [nowOffsetMillis]: R42's "first x … for R" takes only an R that can be chosen, and a break overlapping the
     * user's block of a task whose tree rules refuse it would remove what a generated script must not remove (R78) — the
     * breaks due inside it move to where they can be chosen.
     */
    private fun checkWithUserBlock(nowOffsetMillis: Long, blockFrom: Long, blockTo: Long) {
        DrawnLine.zone = java.time.ZoneOffset.UTC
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
        val violations = line.check()
        println("default account from ${DrawnLine.clock(now)} UTC, the user's block ${DrawnLine.clock(t0 + blockFrom)}..${DrawnLine.clock(t0 + blockTo)}:\n" + line.report(violations))
        println("  drawn:\n" + line.dump(now, t0 + blockTo + 30 * 60_000))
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
     * (`docs/scheduler_compliance.md`, D12–D38).
     */
    @Test
    /**
     * A block the user placed across bedtime (21:15–23:15, the night from 22:30): the night gives way to it (R96) and
     * starts at its end, with no hour before bed inside it; the 15min break due inside the block is moved to its end,
     * and the 5min one moved there gives way to it (C13).
     */
    fun a_users_block_across_bedtime_has_the_night_start_at_its_end() = blockInTheNight(21 * 60 + 15, 23 * 60 + 15) { line, blockEnd ->
        assertTrue(line.breaks15.any { it.start == blockEnd }, "no 15min break at the block's end")
        assertTrue(line.breaks5.none { it.start == blockEnd }, "a 5min break beside the 15min one at the block's end (C13)")
    }

    /**
     * A block the user placed two hours into the night's sleep (02:07:05–04:07:05): the
     * night gives way and resumes at its end. The 5min break due an hour after the night's first part is moved to the
     * block's end; the 15min break due two hours after it is not placed, the night resuming in its window (`(p, p + 2h]`).
     */
    @Test
    fun a_users_block_inside_the_night_has_the_5min_break_at_its_end() = blockInTheNight(24 * 60 + 2 * 60 + 7, 24 * 60 + 4 * 60 + 7, 5) { line, blockEnd ->
        assertTrue(line.breaks5.any { it.start == blockEnd }, "no 5min break at the block's end, ${DrawnLine.clock(blockEnd)}")
        assertTrue(line.breaks15.none { it.start == blockEnd }, "a 15min break at the block's end, whose window holds the night's resuming")
    }

    /**
     * A block the user set repeating every day (R78: each occurrence is an element the user added): the night gives way
     * to every occurrence, and no break is chosen inside any of them.
     */
    @Test
    fun a_users_repeating_block_is_theirs_on_every_day() = blockInTheNight(24 * 60 + 2 * 60 + 7, 24 * 60 + 4 * 60 + 7, 5, everyDays = 1) { line, blockEnd ->
        for (k in 1..2) {
            val end = blockEnd + k * day
            val start = end - 2 * 3_600_000L
            assertTrue(line.tasks.any { it.byUser && it.span.start == start && it.span.end == end }, "occurrence $k is not drawn as the user's")
            assertTrue(line.sleeps.none { it.start < end && it.end > start }, "the night stands over occurrence $k")
            assertTrue((line.breaks20 + line.breaks5 + line.breaks15).none { it.start < end && it.end > start }, "a break inside occurrence $k")
        }
    }

    private fun blockInTheNight(fromMinute: Int, toMinute: Int, seconds: Int = 0, everyDays: Int = 0, more: (DrawnLine, Long) -> Unit) {
        DrawnLine.zone = java.time.ZoneOffset.UTC
        val h = 3_600_000L
        val t0 = 1_900_800_000_000L / day * day
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        val blockStart = t0 + fromMinute * 60_000L + seconds * 1000L
        val blockEnd = t0 + toMinute * 60_000L + seconds * 1000L
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", blockStart, blockEnd, org.example.project.scheduler.model.PanelPins(existence = true)))
        if (everyDays > 0) {
            state = state.copy(panels = state.panels.map { if (it.taskId == work && it.startEpochMillis == blockStart) it.copy(repeat = org.example.project.scheduler.model.PanelRepeat(everyDays)) else it })
        }
        val now = t0 + 9 * h
        // (lived from inside the night before, whose end the breaks count from)
        val lived = org.example.project.LivedLine(state)
        for (t in t0 + 4 * h..now step 60_000L) lived.to(t)
        val line = DrawnLine.of(lived.state, now, now + 3 * day, TimeZone.UTC, lived.record)
        println(line.dump(blockStart - 4 * h, blockEnd + 2 * h))
        // (no plan is made here, so nothing is idle to speak of)
        val broken = line.check().filterNot { it.rule.startsWith("inactivity") }
        assertTrue(broken.isEmpty(), broken.joinToString(", "))
        assertTrue(line.sleeps.any { it.start == blockEnd }, "the night does not start at the block's end, ${DrawnLine.clock(blockEnd)}")
        assertTrue(line.sleeps.none { it.start < blockEnd && it.end > blockStart }, "the night stands over the user's block")
        assertTrue(line.beforeBeds.none { it.start < blockEnd && it.end > blockStart }, "an hour before bed over the user's block")
        assertTrue((line.breaks20 + line.breaks5 + line.breaks15).none { it.start < blockEnd && it.end > blockStart }, "a break inside the user's block")
        more(line, blockEnd)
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

    /**
     * **An app closed for a while is judged on the line it draws once it has walked there** (`specCheck`, 2026-12-17
     * 19:36 and 19:45: the release app closed at 18:54, a 20s break "due" at the chip and one "placed by no rule" at 19:51).
     * The record ends where the app was closed; ahead of a later chip the machine places its breaks from there, through
     * the stretch nothing banked. Judged on that record the next 20s break looks owed since its due, and the one drawn
     * after it has no anchor the record shows. The app never draws that: it walks the line there first
     * (`catchUpAfterNotRunning`), banking the breaks of the stretch — and draws the same future.
     */
    @Test
    fun an_app_closed_for_a_while_is_judged_after_the_walk_to_the_chip() {
        DrawnLine.zone = java.time.ZoneOffset.UTC
        val t0 = 1_900_800_000_000L / day * day
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val closed = t0 + 9 * 3_600_000L + 30 * 60_000L
        // Lived at a screen from 9:00 to 9:30, the app closed there.
        val lived = org.example.project.LivedLine(state, tz = TimeZone.UTC)
        var t = t0 + 9 * 3_600_000L
        while (t < closed) { lived.to(t); t = minOf(closed, t + 30_000L) }
        lived.to(closed)
        val record = lived.record!!
        val now = closed + 50 * 60_000L
        val until = now + 3 * day
        val unwalked = DrawnLine.of(lived.state, now, until, TimeZone.UTC, record)
        assertTrue(
            unwalked.check().any { it.rule == "20s break due" },
            "the case reproduces the half-walked line (the record stopping at the close): ${unwalked.report(unwalked.check())}",
        )
        val (walkedState, walkedRecord) = DefaultRulesOnRealAccountTest.walkedTo(now, lived.state, record, TimeZone.UTC)
        assertTrue(walkedRecord!!.untilMillis >= now, "the walk reaches the chip")
        val line = DrawnLine.of(walkedState, now, until, TimeZone.UTC, walkedRecord)
        val violations = line.check()
        println("default account closed at ${DrawnLine.clock(closed)} UTC, judged at ${DrawnLine.clock(now)}:\n" + line.report(violations))
        violations.firstOrNull()?.let { println("  around the first one:\n" + line.dump(it.at - 90 * 60_000, it.at + 30 * 60_000)) }
        assertTrue(violations.isEmpty(), "${violations.size} places where the calendar breaks default_scheduler_rules.md (printed above)")
        assertEquals(unwalked.line.breaks.filter { it.span.start > now }, line.line.breaks.filter { it.span.start > now }, "the walk changes the past only, not what is drawn ahead")
    }
}
