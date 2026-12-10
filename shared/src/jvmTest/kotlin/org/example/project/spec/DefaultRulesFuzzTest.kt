package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **`docs/scheduler/default_scheduler_rules.md` asked of whatever the seeds reach**: [DefaultRulesOnDefaultAccountTest]
 * judges four fixed moments; this lives a random past through the engine's own step ([SchedulerDomain.stepScreenBreaks],
 * the record's one writer) — the devices at a screen or locked for random stretches, from a random time of day, for up to
 * a day and a half — and then judges the line the calendar draws ahead of the chip ([DrawnLine]) with the same
 * independent checker ([DefaultRulesOracle]), with and without a task to plan.
 *
 * A seed that fails prints its past and the drawing around the first broken rule; `-PspecSeed=<n>` reruns it alone and
 * prints its whole past and the sixteen hours drawn ahead; `-PspecSeeds=<n>` lives n pasts instead of 500.
 */
class DefaultRulesFuzzTest {
    private val sec = 1_000L
    private val min = 60_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    private class Case(val seed: Int, val log: List<String>, val violations: List<DefaultRulesOracle.Violation>, val dump: String)

    private fun live(seed: Int): Case {
        val random = Random(seed)
        val t0 = 1_900_800_000_000L / day * day
        var state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        val withTask = random.nextBoolean()
        if (withTask) state = SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        val log = ArrayList<String>()
        fun at(t: Long) = DefaultRulesOracle.clock(t)
        var t = t0 + day + random.nextLong(day) / min * min
        val end = t + random.nextLong(36 * hour) / sec * sec
        log += "start ${at(t)}${if (withTask) ", one task" else ""}"
        var mode = DynamicPeriods.MODE_AT_SCREEN
        var frozen: FrozenScreenBreaks? = null
        val start = t
        // The stretches every device was locked: the start state's (−∞, start), then each lock lived.
        val locks = arrayListOf(DefaultRulesOracle.Span(BreakMachine.START_OF_LINE, start))
        var lockedSince = 0L
        fun step(now: Long, m: Int) {
            val env = SchedulerDomain.breakEnvironment(state, now, now + day, TimeZone.UTC, frozen = frozen)
            val st = SchedulerDomain.stepScreenBreaks(state.screenBreaks, frozen, now, env.periods, m)
            if (TRACE) for (e in st.events) log += "    ${at(now)} $e"
            if (TRACE && (st.record.machine?.dues != frozen?.machine?.dues || st.record.machine?.baseMode != frozen?.machine?.baseMode)) log += "    ${at(now)} mode ${st.record.machine?.baseMode} ss ${st.record.machine?.stretchStart?.let(::at)} dues ${st.record.machine?.dues?.mapValues { (_, l) -> l.map(::at) }}"
            frozen = st.record
        }
        step(t, mode)
        while (t < end) {
            // How long the devices stay as they are: a screen session of minutes to hours, a lock of seconds to a night.
            val stay =
                if (mode == DynamicPeriods.MODE_AT_SCREEN) {
                    when (random.nextInt(3)) { 0 -> (1 + random.nextInt(20)) * min; 1 -> (1 + random.nextInt(120)) * min; else -> (1 + random.nextInt(600)) * sec }
                } else {
                    when (random.nextInt(4)) { 0 -> (1 + random.nextInt(120)) * sec; 1 -> (1 + random.nextInt(30)) * min; 2 -> (1 + random.nextInt(4)) * hour; else -> (5 + random.nextInt(10)) * hour }
                }
            val until = minOf(end, t + stay)
            // The engine steps the line on, at a tick of up to a minute: what falls due is taken where it falls. A device
            // asleep through a lock runs no step until it wakes (`catchUpAfterNotRunning` walks the line there at once).
            val asleep = mode == DynamicPeriods.MODE_AWAY && random.nextInt(3) == 0
            while (t < until) {
                t = if (asleep) until else minOf(until, t + (1 + random.nextInt(60)) * sec)
                step(t, mode)
            }
            if (t >= end) break
            mode = if (mode == DynamicPeriods.MODE_AT_SCREEN) DynamicPeriods.MODE_AWAY else DynamicPeriods.MODE_AT_SCREEN
            if (mode == DynamicPeriods.MODE_AWAY) lockedSince = t else locks += DefaultRulesOracle.Span(lockedSince, t)
            log += "${at(t)} ${if (mode == DynamicPeriods.MODE_AWAY) "locked" else "at a screen"}"
            step(t, mode)
        }
        // The calendar draws the line going on at a screen ([DrawnLine]): the chip is there.
        if (mode != DynamicPeriods.MODE_AT_SCREEN) {
            log += "${at(t)} at a screen"
            locks += DefaultRulesOracle.Span(lockedSince, t)
            step(t, DynamicPeriods.MODE_AT_SCREEN)
        }
        val now = t
        val window = 2 * day
        // Blocks the user placed ahead of the chip (R42, R78: a break cannot be chosen where it would remove one whose task
        // refuses it): drawn after the past, so a seed's past is the one it lived before they were added. Into the nights
        // too: a night gives way to a block placed in it (R96, `SchedulerDomain.placedRefusing`). Not over another
        // no-screen period of the past's (a lock the past left ahead, a period a pose laid): which one wins there is the
        // order of the user's edits (R103–R105), open (`docs/scheduler_compliance.md`, R103–R105).
        if (withTask && random.nextInt(3) == 0) {
            val work = state.tasks.entries.first { it.value.title == "Work" }.key
            val nights = SchedulerDomain.projectedSleepPeriods(state, now, now + window, TimeZone.UTC)
            val laid = SchedulerDomain.breakEnvironment(state, now, now + window, TimeZone.UTC).periods.filter { p ->
                org.example.project.scheduler.domain.PeriodKinds.coversNoScreen(p.kind) &&
                    nights.none { it.startMillis == p.startMillis && it.endMillis == p.endMillis }
            }
            repeat(1 + random.nextInt(3)) {
                val from = now + random.nextLong(30 * hour) / sec * sec
                val to = from + (1 + random.nextInt(180)) * min
                if (laid.any { it.startMillis < to && from < it.endMillis }) return@repeat
                log += "the user places Work on ${at(from)}..${at(to)}"
                state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", from, to, org.example.project.scheduler.model.PanelPins(existence = true)))
            }
        }
        // `calendar_requirements.md` for a PERIOD (2026-12-06): the user draws a period of a kind the rules lay and removes
        // it — a period "x -> no B" is placed over it, and nothing of that kind (for "no screen", nothing that implies
        // it) is laid there by the rules any more. Not over another no-screen period of the past's (above).
        if (random.nextInt(4) == 0) {
            val kinds = with(org.example.project.scheduler.domain.PeriodKinds) { listOf(NO_SCREEN, SLEEP, BEFORE_BED, BREAK_5MIN, BREAK_15MIN, BREAK_20S) }
            val nights = SchedulerDomain.projectedSleepPeriods(state, now, now + window, TimeZone.UTC)
            val laid = SchedulerDomain.breakEnvironment(state, now, now + window, TimeZone.UTC).periods.filter { p ->
                org.example.project.scheduler.domain.PeriodKinds.coversNoScreen(p.kind) &&
                    nights.none { it.startMillis == p.startMillis && it.endMillis == p.endMillis }
            }
            val from = now + random.nextLong(30 * hour) / sec * sec
            val to = from + (1 + random.nextInt(240)) * min
            if (laid.none { it.startMillis < to && from < it.endMillis }) {
                val kind = kinds[random.nextInt(kinds.size)]
                log += "the user draws and removes a \"$kind\" period on ${at(from)}..${at(to)}"
                state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(kind, from, to))
                val drawn = state.panels.last { it.isRestrictivePeriod && it.restrictiveKind == kind && it.startEpochMillis == from }
                state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(drawn.id))
            }
        }
        if (withTask) {
            val record = frozen
            SchedulerReducer.frozenScreenBreaks = { record }
            SchedulerReducer.scheduleHorizonEndMillis = { it + window }
            state =
                try {
                    SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + window))
                } finally {
                    SchedulerReducer.releaseEngineSeams()
                }
            // `calendar_requirements.md`: the user removes a block the plan laid — a period "x -> no B" is placed, and the
            // plan made again keeps B out of it (drawn last, so a seed's past and blocks are the ones it had before).
            if (random.nextInt(4) == 0) {
                repeat(1 + random.nextInt(2)) {
                    val ahead = state.panels.filter { it.auto && it.taskId != null && !it.chore && it.startEpochMillis > now }
                    if (ahead.isEmpty()) return@repeat
                    val b = ahead[random.nextInt(ahead.size)]
                    log += "the user removes ${b.title} on ${at(b.startEpochMillis)}..${at(b.endEpochMillis)}"
                    state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(b.id))
                }
                SchedulerReducer.frozenScreenBreaks = { record }
                SchedulerReducer.scheduleHorizonEndMillis = { it + window }
                state =
                    try {
                        SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + window))
                    } finally {
                        SchedulerReducer.releaseEngineSeams()
                    }
            }
        }
        val banked = frozen?.breaks.orEmpty()
        fun taken(label: String) = banked.filter { it.label == label && it.startMillis < now }.map { DefaultRulesOracle.Span(it.startMillis, it.endMillis) }
        val past = DefaultRulesOracle.Past(start, locks, taken(DynamicPeriods.LABEL_20S), taken(DynamicPeriods.LABEL_5MIN), taken(DynamicPeriods.LABEL_15MIN))
        val line = DrawnLine.of(state, now, now + window, TimeZone.UTC, frozen, past)
        val violations = DefaultRulesOracle.check(line)
        val dump =
            if (System.getProperty("omniapp.specSeed") != null) {
                "    now ${at(now)}\n    past: " + past.locked.drop(1).joinToString { "locked ${at(it.start)}..${at(it.end)}" } +
                    "\n    taken: " + (past.breaks5.map { "5min ${at(it.start)}" } + past.breaks15.map { "15min ${at(it.start)}" }).joinToString() +
                    "\n" + DrawnLine.dump(line, now, now + 16 * hour)
            } else {
                violations.firstOrNull()?.let { DrawnLine.dump(line, it.atMillis - 150 * min, it.atMillis + 30 * min) } ?: ""
            }
        return Case(seed, log, violations, dump)
    }

    @Test
    fun the_calendar_keeps_the_default_rules_after_any_past() {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val zone = java.util.TimeZone.getDefault()
        // The reducer lays the nights in the device's zone: the cases are read in UTC, so the device is in UTC.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        val lived =
            try {
                SEEDS.map(::live)
            } finally {
                java.util.TimeZone.setDefault(zone)
            }
        val failed = lived.filter { it.violations.isNotEmpty() }
        val byRule = failed.flatMap { c -> c.violations.map { it.rule to c.seed } }.groupBy({ it.first }, { it.second })
        println("${SEEDS.count()} pasts lived (${lived.count { c -> c.log.any { it.startsWith("the user places") } }} with a block the user placed ahead, ${lived.count { c -> c.log.any { it.startsWith("the user removes") } }} with a block removed, ${lived.count { c -> c.log.any { it.startsWith("the user draws and removes") } }} with a period removed), ${failed.size} draw a line that breaks a rule")
        for ((rule, seeds) in byRule) println("  $rule: seeds ${seeds.distinct().take(12)}")
        for (c in failed.take(3)) {
            println("\nseed ${c.seed}:\n  " + c.log.takeLast(if (TRACE) 400 else 25).joinToString("\n  "))
            println(DefaultRulesOracle.report(c.violations, limitPerRule = 3))
            println("  around the first one:\n${c.dump}")
        }
        assertTrue(failed.isEmpty(), "${failed.size} of ${SEEDS.count()} pasts end in a calendar that breaks default_scheduler_rules.md (printed above)")
    }

    private companion object {
        val TRACE = System.getProperty("omniapp.specSeed") != null
        val SEEDS = (System.getProperty("omniapp.specSeed")?.toInt()?.let { it..it }) ?: (1..(System.getProperty("omniapp.specSeeds")?.toInt() ?: 500))
    }
}
