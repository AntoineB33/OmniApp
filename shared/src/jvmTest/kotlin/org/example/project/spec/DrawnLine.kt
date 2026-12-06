package org.example.project.spec

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.state.SchedulerState
import org.example.project.spec.DefaultRulesOracle.Span

/**
 * **What the calendar draws ahead of the line**, read through the very calls `App.kt`'s `deriveCalendarDisplay` makes:
 * the environment ([SchedulerDomain.breakEnvironment]), the breaks of the line's walk ([SchedulerDomain.screenBreakPanels],
 * mode at a screen, the banked record), and the plan's task panels. Only the INPUTS are classified here (which period is
 * sleep, which task may be off-screen); every rule is [DefaultRulesOracle]'s.
 *
 * Not reproduced: past `instantAttachedEnd` the calendar takes its breaks from the far-week fill instead of the walk
 * (App.kt's `displaySidePanels`); the walk is what it draws for any window the line's walk reaches.
 */
internal object DrawnLine {
    fun of(state: SchedulerState, now: Long, until: Long, tz: TimeZone, frozen: FrozenScreenBreaks? = null, past: DefaultRulesOracle.Past? = null): DefaultRulesOracle.Line {
        val env = SchedulerDomain.breakEnvironment(state, now, until, tz, frozen = frozen)
        val breaks =
            SchedulerDomain.screenBreakPanels(state.screenBreaks, now, until, env.periods, DynamicPeriods.MODE_AT_SCREEN, env.frozen)
                // A break running at the chip is on the line whole (the line runs from −∞, its past included): its end is
                // the next due's anchor, `end of ("20s break" for ≥ 20s)` (2026-12-06, `specCheck` at 12:00).
                .filter { it.endEpochMillis > now }
        fun breaksOf(kind: String) = breaks.filter { it.periodKind == kind }.map { Span(it.startEpochMillis, it.endEpochMillis) }
        val ahead = env.periods.filter { it.endMillis > now && it.startMillis < until }
        fun periodsOf(vararg kinds: String) = ahead.filter { it.kind in kinds }.map { Span(it.startMillis, it.endMillis) }
        // ("no computer unlocked" and "no phone unlocked") is Locked, so "no screen" too: where both kinds are laid.
        val noComputer = DefaultRulesOracle.merge(periodsOf(PeriodKinds.NO_COMPUTER_UNLOCKED))
        val noPhone = DefaultRulesOracle.merge(periodsOf(PeriodKinds.NO_PHONE_UNLOCKED))
        val bothLocked = noComputer.flatMap { a -> noPhone.mapNotNull { b -> Span(maxOf(a.start, b.start), minOf(a.end, b.end)).takeIf { it.end > it.start } } }
        val planTasks = SchedulerDomain.planTasksOf(state, now).associateBy { it.id }
        fun may(id: org.example.project.scheduler.model.TaskId, kind: String) =
            PeriodKinds.resilienceFor(planTasks[id]?.resilience ?: emptyMap(), kind, id) > 0.0
        // The plan as the calendar draws it (`displayWorkPlanPanels`): a run held at the line is absent until the line
        // reaches it, and a break cuts what it refuses.
        // (with every occurrence of a block the user set repeating: the calendar draws them, `PanelRepeats.expand`)
        val drawn = SchedulerDomain.atLine(org.example.project.scheduler.domain.PanelRepeats.expand(state.panels, now - SchedulerDomain.DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, until, tz), breaks, now, state.screenBreaks, state.tasks)
        val tasks =
            drawn.filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod && !it.screenBreak && it.endEpochMillis > now && it.startEpochMillis < until }
                .map { p ->
                    // The tree rules of a run's task as `default_scheduler_rules.md` reads them (`task A >0% → no …`): a break
                    // is refused where the task's resilience to the break's own kind, or to the "no screen" it implies, is 0.
                    val withoutScreen = may(p.taskId!!, PeriodKinds.NO_SCREEN)
                    DefaultRulesOracle.TaskRun(
                        p.title, Span(p.startEpochMillis, p.endEpochMillis),
                        mayBeWithoutScreen = withoutScreen,
                        mayBeInSleep = may(p.taskId!!, PeriodKinds.SLEEP),
                        byUser = SchedulerDomain.isUsersEdit(p),
                        taskId = p.taskId!!.value,
                        mayBeBeforeBed = may(p.taskId!!, PeriodKinds.BEFORE_BED),
                        refuses = listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)
                            .filter { !withoutScreen || !may(p.taskId!!, DynamicPeriods.breakKind(it)) }.toSet(),
                    )
                }
        return DefaultRulesOracle.Line(
            now = now,
            until = until,
            breaks20 = breaksOf(PeriodKinds.BREAK_20S),
            breaks5 = breaksOf(PeriodKinds.BREAK_5MIN),
            breaks15 = breaksOf(PeriodKinds.BREAK_15MIN),
            noScreenPeriods = periodsOf(PeriodKinds.NO_SCREEN) + bothLocked,
            sleeps = periodsOf(PeriodKinds.SLEEP),
            beforeBeds = periodsOf(PeriodKinds.BEFORE_BED),
            tasks = tasks,
            // What a line at a screen is on: the runs drawn and every stretch a run holds at the line.
            lineRuns = drawn.filter { it.taskId != null && !it.isRestrictivePeriod && !it.screenBreak }.map { Span(it.startEpochMillis, it.endEpochMillis) } +
                state.panels.filter { it.taskId != null }.flatMap { it.heldAtLine }.map { Span(it.startEpochMillis, it.endEpochMillis) },
            anyTask = planTasks.isNotEmpty() && state.automaticSchedule,
            past = past,
            removals = ahead.mapNotNull { p -> PeriodKinds.refusedTaskOf(p.kind)?.let { it to Span(p.startMillis, p.endMillis) } },
            // (a removal of the only task the plan has)
            nobody = ahead.filter { p -> PeriodKinds.refusedTaskOf(p.kind)?.let { b -> planTasks.keys.all { it.value == b } } == true }
                .map { Span(it.startMillis, it.endMillis) },
            // (the user's own removals only: a "no B" the user unpinned is the script's to remove, `calendar_requirements.md`)
            periodRemovals = state.panels.filter { it.isRestrictivePeriod && SchedulerDomain.isUsersEdit(it) && it.endEpochMillis > now && it.startEpochMillis < until }
                .mapNotNull { p ->
                    PeriodKinds.refusedPeriodOf(p.restrictiveKind)?.let { kind ->
                        // The rules' names for the app's kinds.
                        val named = when (kind) {
                            PeriodKinds.BREAK_20S -> "20s break"
                            PeriodKinds.BREAK_5MIN -> "5min break"
                            PeriodKinds.BREAK_15MIN -> "15min break"
                            else -> kind
                        }
                        named to Span(p.startEpochMillis, p.endEpochMillis)
                    }
                },
        )
    }

    /** One line per element drawn, for reading a violation against what is around it. */
    fun dump(line: DefaultRulesOracle.Line, from: Long, to: Long): String {
        val rows = ArrayList<Pair<Long, String>>()
        fun add(name: String, l: List<Span>) = l.filter { it.end > from && it.start < to }.forEach { rows += it.start to "${DefaultRulesOracle.clock(it.start)}..${DefaultRulesOracle.clock(it.end)}  $name" }
        add("20s break", line.breaks20); add("5min break", line.breaks5); add("15min break", line.breaks15)
        add("no screen period", line.noScreenPeriods); add("sleep", line.sleeps); add("1h before bed", line.beforeBeds)
        add("task", line.tasks.map { it.span })
        return rows.sortedBy { it.first }.joinToString("\n") { "    " + it.second }
    }
}
