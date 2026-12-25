package org.example.project.spec

import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PanelRepeats
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.ScheduleFill
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.TreeConstraints
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerState
import org.example.project.spec.EyesRulesOracle.Break
import org.example.project.spec.EyesRulesOracle.Kind
import org.example.project.spec.EyesRulesOracle.Span

/**
 * **What the calendar draws ahead of the line**, read through the very calls `App.kt`'s `deriveCalendarDisplay` makes:
 * the environment ([SchedulerDomain.breakEnvironment]), the breaks ([SchedulerDomain.screenBreakPanels], the banked
 * record), and the plan's task panels; behind it, what the line carries. Only the INPUTS are classified here (which
 * period is sleep, which task needs the eyes); every rule is [EyesRulesOracle]'s.
 */
internal class DrawnLine private constructor(
    val line: EyesRulesOracle.Line, val tasks: List<TaskRun>, private val idle: List<Span>,
    /** What begins from here on is not judged: what it depends on is not all drawn. */
    private val judgedUntil: Long,
) {
    class TaskRun(val title: String, val span: Span, val taskId: String, val byUser: Boolean)

    fun breaksOf(kind: Kind): List<Span> = line.breaks.filter { it.kind == kind && it.span.end > line.now }.map { it.span }
    val breaks20 get() = breaksOf(Kind.B20)
    val breaks5 get() = breaksOf(Kind.B5)
    val breaks15 get() = breaksOf(Kind.B15)
    val sleeps get() = line.sleeps
    val beforeBeds get() = line.beforeBeds

    /**
     * What rules the user wrote say of this line beside the default ones, read from their words by the test that wrote them: what cannot be, and
     * where; where "exhausting the eyes" is; and where a break cannot begin.
     */
    class Ruled(val refused: List<Pair<String, Span>> = emptyList(), val eyes: List<Span> = emptyList(), val notFrom: List<Pair<Kind, Span>> = emptyList())

    /** The constraints, [ruled] with them, and the first goal where it leaves no choice: "inactivity" only where no task may run. */
    fun check(ruled: Ruled = Ruled()): List<EyesRulesOracle.Violation> {
        val with = line.copy(refused = line.refused + ruled.refused, notFrom = ruled.notFrom, resting = EyesRulesOracle.minus(line.resting, ruled.eyes))
        return (EyesRulesOracle.check(with) + idle.map { EyesRulesOracle.Violation("inactivity where a task may run", it.start) })
            .filter { it.at < judgedUntil }.sortedBy { it.at }
    }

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
        private const val DAY = 86_400_000L
        private const val REST = 15 * 60_000L
        var zone: java.time.ZoneId = java.time.ZoneId.systemDefault()
        private val format = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        fun clock(millis: Long): String = java.time.Instant.ofEpochMilli(millis).atZone(zone).format(format)

        private val kinds = mapOf(DynamicPeriods.LABEL_20S to Kind.B20, DynamicPeriods.LABEL_5MIN to Kind.B5, DynamicPeriods.LABEL_15MIN to Kind.B15)

        /** The line up to [end]. */
        fun of(state: SchedulerState, now: Long, end: Long, tz: TimeZone, frozen: FrozenScreenBreaks? = null): DrawnLine {
            // (a break is placed by the rest it would be in, which goes on past where it begins)
            val until = end + 2 * REST
            val machine = frozen?.machine
            val mode = machine?.baseMode ?: ChipMode.NOTHING
            val env = SchedulerDomain.breakEnvironment(state, now, until, tz, mode, frozen)
            val panels = SchedulerDomain.screenBreakPanels(state.screenBreaks, now, until, env.periods, mode, env.frozen)
            val ahead = panels.filter { it.endEpochMillis > now }.mapNotNull { p ->
                kinds.entries.firstOrNull { DynamicPeriods.breakKind(it.key) == p.periodKind }?.let { Break(it.value, Span(p.startEpochMillis, p.endEpochMillis)) }
            }
            val lived = machine?.lived.orEmpty()
            val behind = lived.filter { !it.cancelled }.map { Break(kinds.getValue(it.label), Span(it.startMillis, it.endMillis)) }
                .filter { b -> b.span.end <= now || ahead.none { it.kind == b.kind && it.span.start == b.span.start } }
            fun periodsOf(vararg of: String) = EyesRulesOracle.merge(env.periods.filter { it.kind in of && it.startMillis < until }.map { Span(it.startMillis, it.endMillis) })
            // The breaks the user placed: theirs, and breaks to the rules.
            val usersBreaks = kinds.flatMap { (label, kind) ->
                env.periods.filter { it.kind == DynamicPeriods.breakKind(label) && it.startMillis < until }.map { Break(kind, Span(it.startMillis, it.endMillis)) }
            }.filter { b -> (ahead + behind).none { it.kind == b.kind && it.span.start == b.span.start } }
            val planTasks = SchedulerDomain.planTasksOf(state, now).associateBy { it.id }
            fun may(id: TaskId, kind: String) = PeriodKinds.resilienceFor(planTasks[id]?.resilience ?: state.tasks[id]?.resilience ?: emptyMap(), kind, id) > 0.0
            fun needsEyes(id: TaskId) = !may(id, PeriodKinds.NO_SCREEN)
            fun isWork(p: TaskPanel) = p.taskId != null && !p.chore && !p.isRestrictivePeriod && !p.screenBreak && p.endEpochMillis > now && p.startEpochMillis < until
            // The plan as the calendar draws it (`displayWorkPlanPanels`), every occurrence of a repeating block included.
            val whole = PanelRepeats.expand(state, now - SchedulerDomain.DYNAMIC_PLACEMENT_LOOKBACK_MILLIS, until, tz)
            val drawn = SchedulerDomain.atLine(whole, panels, now, state.tasks, state.periodKindConfig).filter(::isWork)
            val refused = ArrayList<Pair<String, Span>>()
            for (p in drawn.filter(SchedulerDomain::isUsersEdit)) {
                val id = p.taskId!!
                val span = Span(p.startEpochMillis, p.endEpochMillis)
                val eyes = needsEyes(id)
                val near = !may(id, PeriodKinds.LOOKING_AWAY)
                for ((label, kind) in kinds) if (eyes || near || !may(id, DynamicPeriods.breakKind(label))) refused += kind.label to span
                if (eyes || near || !may(id, PeriodKinds.BEFORE_BED)) refused += "1h before bed" to span
            }
            // "no break", and "exhausting the eyes" where the user took its contrary away.
            val withEyes = ArrayList<Span>()
            for (p in whole.filter { it.isRestrictivePeriod && SchedulerDomain.isUsersEdit(it) }) {
                val span = Span(p.startEpochMillis, p.endEpochMillis)
                if (p.restrictiveKind == PeriodKinds.NO_BREAK) { (kinds.values.map { it.label } + "1h before bed").forEach { refused += it to span }; withEyes += span }
                val kind = PeriodKinds.refusedPeriodOf(p.restrictiveKind) ?: continue
                val names = when (kind) {
                    PeriodKinds.BEFORE_BED -> listOf("1h before bed")
                    // ("no screen" is what the app's rests carry: where the user removed it, none of them is laid)
                    PeriodKinds.NO_SCREEN -> (kinds.values.map { it.label } + "1h before bed").also { withEyes += span }
                    else -> kinds.entries.filter { DynamicPeriods.breakKind(it.key) == kind }.map { it.value.label }
                }
                names.forEach { refused += it to span }
            }
            val sleeps = periodsOf(PeriodKinds.SLEEP)
            val beds = periodsOf(PeriodKinds.BEFORE_BED)
            // "exhausting the eyes" is where something puts it: a task that needs it, done or planned, and — past the plan's end —
            // wherever the plan to come has one it may lay. A break is in the place of the work it cuts.
            val work = whole.filter(::isWork)
            val planEnd = work.filter { !SchedulerDomain.isUsersEdit(it) }.maxOfOrNull { it.endEpochMillis } ?: now
            val atWork = ArrayList<Span>()
            for (t in state.tasks.values) if (needsEyes(t.id)) t.record.forEach { atWork += Span(it.startEpochMillis, minOf(it.endEpochMillis, now)) }
            for (p in work) if (needsEyes(p.taskId!!)) atWork += Span(p.startEpochMillis, p.endEpochMillis)
            val onScreen = planTasks.keys.filter(::needsEyes)
            // (where the user's rules let somebody be: with none, everywhere)
            fun ruledOut(id: TaskId): List<Span> =
                if (env.whoMayBe.isEmpty()) emptyList()
                else ScheduleFill.windowsFor(env.whoMayBe + TreeConstraints.refusalsUnder(state, env.whoMayBe), listOf(planTasks.getValue(id)), now, until)
                    .filter { !it.allows(id) }.map { Span(it.startMillis, it.endMillis ?: until) }
            fun <T> alike(ids: List<TaskId>, by: (TaskId) -> T): List<TaskId> = if (env.whoMayBe.isEmpty()) ids.distinctBy(by) else ids
            // (in a mode that keeps the eyes at rest at the chip, the plan is made as if it lasted)
            val withoutEyes = ChipMode.restsEyes(mode) && planTasks.keys.any { !needsEyes(it) }
            // Where none of the tasks that need the eyes may be, the breaks left aside.
            val withoutThem =
                if (withoutEyes) listOf(Span(now, until))
                else alike(onScreen) { id -> planTasks.getValue(id).resilience }
                    .map { id -> EyesRulesOracle.merge(env.periods.filter { !may(id, it.kind) }.map { Span(it.startMillis, it.endMillis) } + ruledOut(id)) }
                    .reduceOrNull(::both).orEmpty()
                    // (and where the plan the user's rules hold on leaves it to nobody, for them to hold)
                    .let { out -> if (env.whoMayBe.isEmpty()) out else EyesRulesOracle.merge(out + state.plannedIdle.map { Span(it.startEpochMillis, it.endEpochMillis) }) }
            if (state.automaticSchedule && onScreen.isNotEmpty()) atWork += EyesRulesOracle.minus(listOf(Span(planEnd, until)), withoutThem)
            val at = EyesRulesOracle.merge(atWork)
            withEyes += at
            // (somebody who needs no screen in one: the eyes rest there with or without the break; nor is anybody else in the place of a
            // 20s break beside a run of theirs that has to pause for it)
            val rested = drawn.filter { !needsEyes(it.taskId!!) }
            val pauses = ahead.filter { it.kind == Kind.B20 }.map { it.span }.filter { b ->
                rested.any { r ->
                    val id = r.taskId!!
                    (r.startEpochMillis == b.end || r.endEpochMillis == b.start) && (!may(id, DynamicPeriods.breakKind(DynamicPeriods.LABEL_20S)) || !may(id, PeriodKinds.LOOKING_AWAY))
                }
            }
            val without = rested.map { Span(it.startEpochMillis, it.endEpochMillis) } + pauses
            // (one after another, they are in the place of it together)
            val inARow = EyesRulesOracle.merge((behind + ahead).map { Span(it.span.start - 1, it.span.end + 1) })
                .filter { row -> at.any { it.start <= row.end && it.end >= row.start } }
            for (b in behind + ahead) if (inARow.any { it.start <= b.span.start && b.span.end <= it.end }) {
                withEyes += EyesRulesOracle.minus(listOf(b.span), without + if (b.span.start > now) withoutThem else emptyList())
            }
            fun modeAt(span: Span, mode: Int) = EyesRulesOracle.AtChip(
                span, eyes = if (ChipMode.restsEyes(mode)) false else if (ChipMode.usesEyes(mode)) true else null, looking = ChipMode.looksAway(mode),
                refuses = kinds.filter { ChipMode.refuses(mode, it.key) }.values.toSet(),
            )
            val line = EyesRulesOracle.Line(
                now = now, until = until, breaks = behind + ahead + usersBreaks, sleeps = sleeps, beforeBeds = beds,
                actions = machine?.actions.orEmpty(),
                resting = EyesRulesOracle.minus(listOf(Span(now - 2 * DAY, until)), withEyes),
                looking = EyesRulesOracle.merge(
                    whole.filter { it.isRestrictivePeriod && it.restrictiveKind == PeriodKinds.LOOKING_AWAY }.map { Span(it.startEpochMillis, it.endEpochMillis) },
                ),
                refused = refused,
                placed = usersBreaks,
                modes = machine?.rests.orEmpty().map { modeAt(Span(it.startMillis, it.endMillis), it.mode) } +
                    (if (ChipMode.leaves(mode)) listOf(modeAt(Span(now, now + 1), mode)) else emptyList()),
                cancelled = lived.filter { it.cancelled }.map { Break(kinds.getValue(it.label), Span(it.startMillis, it.endMillis)) },
                begun = machine?.coming.orEmpty().map { Break(kinds.getValue(it.label), Span(it.startMillis, it.endMillis)) },
                eyeTasks = drawn.filter { needsEyes(it.taskId!!) }.map { it.title to Span(it.startEpochMillis, it.endEpochMillis) },
            )
            val tasks = drawn.map { TaskRun(it.title, Span(it.startEpochMillis, it.endEpochMillis), it.taskId!!.value, SchedulerDomain.isUsersEdit(it)) }
            // Where a task may run and none does, as far as the plan reaches. In a break: one that does not need the eyes.
            fun refusedTo(id: TaskId): List<Span> =
                if (withoutEyes && needsEyes(id)) listOf(Span(now, until))
                else EyesRulesOracle.merge(
                    env.periods.filter { !may(id, it.kind) }.map { Span(it.startMillis, it.endMillis) } + ruledOut(id) +
                        line.breaks.filter { b -> needsEyes(id) || !may(id, PeriodKinds.LOOKING_AWAY) || !may(id, DynamicPeriods.breakKind(kinds.entries.first { it.value == b.kind }.key)) }.map { it.span },
                )
            // (with the same refusals, the same answer: read once)
            val toAll = alike(planTasks.keys.toList()) { id -> planTasks.getValue(id).resilience }.map(::refusedTo).reduceOrNull(::both).orEmpty()
            // (a break refused where the chip is, in a mode that lasts, is always the next thing: the chip never gets to it, and the plan
            // is of who will be there)
            val pushed = ahead.filter { it.span.start <= now + 1 && ChipMode.refuses(mode, kinds.entries.first { k -> k.value == it.kind }.key) }.map { it.span }
            val taken = tasks.map { it.span } + toAll + pushed
            fun mayBeIn(id: TaskId, span: Span) = EyesRulesOracle.minus(listOf(span), refusedTo(id)).isNotEmpty()
            // (a break that turns away whoever would be right before it: with them there, that rest is where it goes back to)
            fun goesBackTo(rest: Span) = line.breaks.any { b ->
                b.kind != Kind.B20 && b.span.start == rest.end && planTasks.keys.none { !needsEyes(it) && mayBeIn(it, rest) && mayBeIn(it, b.span) }
            }
            val idle =
                if (planTasks.isEmpty() || !state.automaticSchedule) emptyList()
                else EyesRulesOracle.minus(listOf(Span(now, maxOf(now, tasks.maxOfOrNull { it.span.end } ?: now))), taken)
                    .filter { it.length > EyesRulesOracle.TOLERANCE && !goesBackTo(it) }
            // (the plan's last minutes are settled with what comes after them, where whoever rests the eyes decides of the breaks)
            val planned = if (planTasks.keys.all(::needsEyes)) end else minOf(end, planEnd - 2 * REST)
            return DrawnLine(line, tasks, idle, judgedUntil = maxOf(now, planned))
        }

        /** What is in both. */
        private fun both(a: List<Span>, b: List<Span>): List<Span> = EyesRulesOracle.minus(a, EyesRulesOracle.minus(a, b))
    }
}
