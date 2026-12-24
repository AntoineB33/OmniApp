package org.example.project.spec

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.state.SchedulerState
import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Span

/**
 * **What the calendar draws ahead of the line**, read through the very calls `App.kt`'s `deriveCalendarDisplay` makes:
 * the environment ([SchedulerDomain.breakEnvironment]), the breaks ([SchedulerDomain.screenBreakPanels], the banked
 * record), and the plan's task panels; behind it, what the line carries. Only the INPUTS are classified here (which
 * period is sleep, which task needs the eyes); every rule is [EyesRulesOracle]'s.
 *
 * A period the user drew that the app reads as "no screen" is where they took "exhausting the eyes" away.
 */
internal class DrawnLine private constructor(val line: EyesRulesOracle.Line, val tasks: List<TaskRun>, private val idle: List<Span>) {
    class TaskRun(val title: String, val span: Span, val taskId: String, val byUser: Boolean)

    fun breaksOf(kind: Kind): List<Span> = line.breaks.filter { it.kind == kind && it.span.end > line.now }.map { it.span }
    val breaks20 get() = breaksOf(Kind.B20)
    val breaks5 get() = breaksOf(Kind.B5)
    val breaks15 get() = breaksOf(Kind.B15)
    val sleeps get() = line.sleeps
    val beforeBeds get() = line.beforeBeds

    /** The constraints, and the first goal where it leaves no choice: "inactivity" only where no task may run. */
    fun check(): List<EyesRulesOracle.Violation> =
        (EyesRulesOracle.check(line) + idle.map { EyesRulesOracle.Violation("inactivity where a task may run", it.start) }).sortedBy { it.at }

    fun report(violations: List<EyesRulesOracle.Violation>): String =
        if (violations.isEmpty()) "  every rule kept"
        else violations.groupBy { it.rule }.entries.joinToString("\n") { (rule, l) -> "  ${l.size} × $rule: ${l.take(4).joinToString { clock(it.at) }}" }

    /** One line per element drawn, for reading a violation against what is around it. */
    fun dump(from: Long, to: Long): String {
        val rows = ArrayList<Pair<Long, String>>()
        fun add(name: String, l: List<Span>) = l.filter { it.end > from && it.start < to }.forEach { rows += it.start to "${clock(it.start)}..${clock(it.end)}  $name" }
        for (kind in Kind.entries) add(kind.label, line.breaks.filter { it.kind == kind }.map { it.span })
        add("rest", line.resting); add("sleep", line.sleeps); add("1h before bed", line.beforeBeds)
        add("task", tasks.map { it.span })
        return rows.sortedBy { it.first }.joinToString("\n") { "    " + it.second }
    }

    companion object {
        var zone: java.time.ZoneId = java.time.ZoneId.systemDefault()
        private val format = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        fun clock(millis: Long): String = java.time.Instant.ofEpochMilli(millis).atZone(zone).format(format)

        private val kinds = mapOf(DynamicPeriods.LABEL_20S to Kind.B20, DynamicPeriods.LABEL_5MIN to Kind.B5, DynamicPeriods.LABEL_15MIN to Kind.B15)

        fun of(state: SchedulerState, now: Long, until: Long, tz: TimeZone, frozen: FrozenScreenBreaks? = null): DrawnLine {
            val env = SchedulerDomain.breakEnvironment(state, now, until, tz, frozen = frozen)
            val panels = SchedulerDomain.screenBreakPanels(state.screenBreaks, now, until, env.periods, DynamicPeriods.MODE_AT_SCREEN, env.frozen)
            val ahead = panels.filter { it.endEpochMillis > now }.mapNotNull { p ->
                kinds.entries.firstOrNull { DynamicPeriods.breakKind(it.key) == p.periodKind }?.let { Break(it.value, Span(p.startEpochMillis, p.endEpochMillis)) }
            }
            val machine = frozen?.machine
            val behind = machine?.lived.orEmpty().map { Break(kinds.getValue(it.label), Span(it.startMillis, it.endMillis)) }
                .filter { b -> b.span.end <= now || ahead.none { it.kind == b.kind && it.span.start == b.span.start } }
            fun periodsOf(vararg of: String) = EyesRulesOracle.merge(env.periods.filter { it.kind in of && it.startMillis < until }.map { Span(it.startMillis, it.endMillis) })
            // The breaks the user placed: theirs, and breaks to the rules.
            val usersBreaks = kinds.flatMap { (label, kind) ->
                env.periods.filter { it.kind == DynamicPeriods.breakKind(label) && it.startMillis < until }.map { Break(kind, Span(it.startMillis, it.endMillis)) }
            }.filter { b -> (ahead + behind).none { it.kind == b.kind && it.span.start == b.span.start } }
            val planTasks = SchedulerDomain.planTasksOf(state, now).associateBy { it.id }
            fun may(id: org.example.project.scheduler.model.TaskId, kind: String) = PeriodKinds.resilienceFor(planTasks[id]?.resilience ?: emptyMap(), kind, id) > 0.0
            // The plan as the calendar draws it (`displayWorkPlanPanels`), every occurrence of a repeating block included.
            val drawn = SchedulerDomain.atLine(
                PanelRepeats.expand(state.panels, now - SchedulerDomain.DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, until, tz), panels, now, state.screenBreaks, state.tasks,
            ).filter { it.taskId != null && !it.chore && !it.isRestrictivePeriod && !it.screenBreak && it.endEpochMillis > now && it.startEpochMillis < until }
            val refused = ArrayList<Pair<String, Span>>()
            for (p in drawn.filter(SchedulerDomain::isUsersEdit)) {
                val id = p.taskId!!
                val span = Span(p.startEpochMillis, p.endEpochMillis)
                val eyes = !may(id, PeriodKinds.NO_SCREEN)
                for ((label, kind) in kinds) if (eyes || !may(id, DynamicPeriods.breakKind(label))) refused += kind.label to span
                if (eyes || !may(id, PeriodKinds.BEFORE_BED)) refused += "1h before bed" to span
            }
            for (p in state.panels.filter { it.isRestrictivePeriod && SchedulerDomain.isUsersEdit(it) }) {
                val kind = PeriodKinds.refusedPeriodOf(p.restrictiveKind) ?: continue
                val span = Span(p.startEpochMillis, p.endEpochMillis)
                val names = when (kind) {
                    PeriodKinds.BEFORE_BED -> listOf("1h before bed")
                    // ("no screen" is what the app's rests carry: where the user removed it, none of them is laid)
                    PeriodKinds.NO_SCREEN -> kinds.values.map { it.label } + "1h before bed"
                    else -> kinds.entries.filter { DynamicPeriods.breakKind(it.key) == kind }.map { it.value.label }
                }
                names.forEach { refused += it to span }
            }
            val sleeps = periodsOf(PeriodKinds.SLEEP)
            val beds = periodsOf(PeriodKinds.BEFORE_BED)
            val line = EyesRulesOracle.Line(
                now = now, until = until, breaks = behind + ahead + usersBreaks, sleeps = sleeps, beforeBeds = beds,
                actions = machine?.actions.orEmpty(),
                resting = EyesRulesOracle.merge(
                    env.periods.filter { PeriodKinds.coversNoScreen(it.kind) && it.kind != PeriodKinds.SLEEP && it.kind != PeriodKinds.BEFORE_BED && kinds.keys.none { l -> DynamicPeriods.breakKind(l) == it.kind } }
                        .map { Span(it.startMillis, it.endMillis) },
                ),
                refused = refused,
                placed = usersBreaks,
                // (as the machine keeps them: the positions of each)
                locks = EyesRulesOracle.merge(BreakMachine.knowing(machine ?: BreakMachine.initial(now), frozen?.away.orEmpty(), Long.MIN_VALUE + 1).rests.map { Span(it.startMillis, it.endMillis) }),
                eyeTasks = drawn.filter { !may(it.taskId!!, PeriodKinds.NO_SCREEN) }.map { it.title to Span(it.startEpochMillis, it.endEpochMillis) },
            )
            val tasks = drawn.map { TaskRun(it.title, Span(it.startEpochMillis, it.endEpochMillis), it.taskId!!.value, SchedulerDomain.isUsersEdit(it)) }
            // Where a task may run and none does, as far as the plan reaches.
            val planEnd = tasks.maxOfOrNull { it.span.end } ?: now
            val taken = EyesRulesOracle.merge(
                tasks.map { it.span } + sleeps + beds + line.resting + line.breaks.map { it.span } +
                    env.periods.filter { p -> planTasks.keys.none { may(it, p.kind) } }.map { Span(it.startMillis, it.endMillis) },
            )
            val idle = ArrayList<Span>()
            var at = now
            if (planTasks.isNotEmpty() && state.automaticSchedule) {
                for (s in taken) {
                    if (s.start > at + EyesRulesOracle.TOLERANCE && at < planEnd) idle += Span(at, minOf(s.start, planEnd))
                    at = maxOf(at, s.end)
                }
            }
            return DrawnLine(line, tasks, idle)
        }
    }
}
