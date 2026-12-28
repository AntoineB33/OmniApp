package org.example.project.scheduler.domain

import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipOn
import org.example.project.scheduler.ruleline.EditAction
import org.example.project.scheduler.ruleline.Edited
import org.example.project.scheduler.ruleline.Event
import org.example.project.scheduler.ruleline.Interval
import org.example.project.scheduler.ruleline.IntervalSet
import org.example.project.scheduler.ruleline.Op
import org.example.project.scheduler.ruleline.Pos
import org.example.project.scheduler.ruleline.Rational
import org.example.project.scheduler.ruleline.Region
import org.example.project.scheduler.ruleline.RerunAction
import org.example.project.scheduler.ruleline.Script
import org.example.project.scheduler.ruleline.TransitionCount
import org.example.project.scheduler.state.SchedulerState

/**
 * **The instructions of the app's generated scripts** ([GeneratedScript]): what a generator writes when it publishes one
 * ([published]), and the whole script in force written out ([scriptOf], [textOf]).
 *
 * The default rules' generation is pre-baked (user, 2026-12-12: *"the way the script gets generated can have pre baked
 * instructions, so that the most common set of optimization goals and constraints benefit from ultra optimized script
 * generation"*): the fill ([SchedulerDomain.fillSchedule]) and the break machine ([BreakMachine]) decide, and what they
 * decided is the script's instructions:
 *
 * - **What an earlier script placed ahead of the chip** of what this one plans — the three breaks, "1h before bed", the
 *   periods the user's rules place and the tasks it may run — is taken back first (`if the chip is at or after now, then
 *   take K off (now, +inf), ….`), the user's blocks kept.
 * - **What it places**, each an instruction of its own, from the chip on: `if the chip is at or after now, then put K
 *   100% on (a, b].` for each run of a task, each screen break, each "1h before bed" and each period the user's rules
 *   require ([SchedulerDomain.isRegeneratedPanel], the nights aside: no script places the Sleep schedule's).
 * - **What it does when the user acts on a break the chip is on**: `if the chip is on UserAction and is on Break5, then
 *   from the chip, put Break5 100% on (0, 300]; run the generator again.` — the break starts again right of the action
 *   (`docs/scheduler/consequences.md` until 2026-12-27), which is why it is a program and not a schedule.
 * - **When to run the generator again**: an edit of what the rules read ([SchedulerDomain.schedulingSignature]); a mode
 *   transition — a mode that refuses a break where the chip is ends the one it is in and pushes on the one due, and what is
 *   placed around it with it. A script published in such a mode puts none of those ahead that has not begun ([placed]); and the
 *   chip reaching the point where what is placed ahead gets short ([SchedulerDomain.nextRunAfterMillis], later the lower `q` is).
 *
 * `GeneratedScriptTest` executes the text of [scriptOf] on the line engine and finds the plan the state holds;
 * `ScriptShadowTest` executes such scripts along paths of the devices and holds them to the breaks [BreakMachine] takes.
 *
 * Kinds are one word each: `task:<id>`, `Break20s`, `Break5`, `Break15`, `BeforeBed`, `period:<its kind>`; the header names
 * each task and each such period.
 */
object ScriptOfPlan {
    const val BREAK_20S = "Break20s"
    const val BREAK_5MIN = "Break5"
    const val BREAK_15MIN = "Break15"
    const val BEFORE_BED = "BeforeBed"
    const val USER_ACTION = "UserAction"

    private const val TASK_PREFIX = "task:"
    private const val PERIOD_PREFIX = "period:"

    private fun oneWord(name: String): String = name.replace(Regex("""[\s,%;"]"""), "_")

    fun kindOfTask(id: String): String = TASK_PREFIX + oneWord(id)

    /** The script's kind of a period of the app's [kind]. */
    fun kindOfPeriod(kind: String): String =
        if (kind == PeriodKinds.BEFORE_BED) BEFORE_BED
        else kindOfBreakLabel(SchedulerDomain.breakLabelOfKind(kind)) ?: (PERIOD_PREFIX + oneWord(kind))

    /** Whether the script's [kind] is a period's that is neither a break nor "1h before bed": there because a rule of the user's requires it. */
    fun isRulesPeriod(kind: String): Boolean = kind.startsWith(PERIOD_PREFIX)

    /** The script's kind of a break's label ([DynamicPeriods]); null for any other. */
    fun kindOfBreakLabel(label: String?): String? =
        when (label) {
            DynamicPeriods.LABEL_20S -> BREAK_20S
            DynamicPeriods.LABEL_5MIN -> BREAK_5MIN
            DynamicPeriods.LABEL_15MIN -> BREAK_15MIN
            else -> null
        }

    /** The script's kind of what [panel] puts on the line; null for what no script places (a night of the schedule, a reminder's tag). */
    fun kindOf(panel: TaskPanel): String? =
        when {
            panel.taskId != null && !panel.chore && !panel.isRestrictivePeriod -> kindOfTask(panel.taskId.value)
            !panel.isRestrictivePeriod -> null
            else -> kindOfPeriod(panel.restrictiveKind).takeIf { !isRulesPeriod(it) || SchedulerDomain.isRuleLaid(panel) || SchedulerDomain.isUsersEdit(panel) }
        }

    /** A script's position 0: the start of the local day of [nowMillis]. */
    fun originOf(nowMillis: Long, timeZone: TimeZone): Long =
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date.atStartOfDayIn(timeZone).toEpochMilliseconds()

    private fun position(millis: Long, originMillis: Long) = Pos(Rational.of(millis - originMillis, 1000))

    // ----- what waits ------------------------------------------------------------------------------

    private val RERUN = listOf(RerunAction())

    /** `if the chip is at or after [atMillis], then run the generator again.` — on a whole second, as every text of it says it. */
    fun askingAt(atMillis: Long, originMillis: Long): Event =
        Event(ChipIn(position(atMillis.floorDiv(1000L) * 1000L, originMillis), Pos.INF), RERUN)

    /** What every script of the app waits for, besides the chip's position ([askingAt]). */
    fun standing(state: SchedulerState): List<Event> {
        val acted =
            SchedulerDomain.dynamicPeriodSpecs(state.screenBreaks).mapNotNull { spec ->
                val kind = kindOfBreakLabel(spec.label) ?: return@mapNotNull null
                val again = Region.of(Interval.of(Pos.ZERO, Pos(Rational.of(spec.durationMillis, 1000)), false, true))
                Event(ChipOn(USER_ACTION, also = kind), listOf(EditAction(listOf(Op.put(kind, again)), fromChip = true), RerunAction()))
            }
        val modes = if (acted.isEmpty() && state.userRules.isBlank()) emptyList() else listOf(Event(TransitionCount(1), RERUN))
        return acted + modes + Event(Edited(true), RERUN)
    }

    /** The script a generator publishes with the plan it lays on [state]: see [GeneratedScript]'s fields. */
    fun published(
        state: SchedulerState,
        by: GeneratedScript.By,
        nowMillis: Long,
        mode: Int,
        signature: Int?,
        plannedFromMillis: Long,
        untilMillis: Long,
        /** Where the chip asks for the next run. */
        nextRunAtMillis: Long,
        runGoesOn: Boolean,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): GeneratedScript {
        val origin = originOf(nowMillis, timeZone)
        return GeneratedScript(
            by = by, chipMillis = nowMillis, mode = mode, signature = signature, plannedFromMillis = plannedFromMillis,
            untilMillis = untilMillis, originMillis = origin, waiting = listOf(askingAt(nextRunAtMillis, origin)) + standing(state),
            runGoesOn = runGoesOn,
        ).carrying(state.script, nowMillis)
    }

    // ----- the whole script ------------------------------------------------------------------------

    /** One placement of a script: [kind] at [percent] on `(startMillis, endMillis]`. */
    data class Placement(val kind: String, val startMillis: Long, val endMillis: Long, val percent: Rational = Rational.of(100))

    /** What the plan [panels] hold ahead of [nowMillis] places, in time order, a run stored in pieces as one. */
    fun placements(panels: List<TaskPanel>, nowMillis: Long): List<Placement> {
        val all = panels.mapNotNull { p ->
            if (!SchedulerDomain.isRegeneratedPanel(p) || p.endEpochMillis <= nowMillis || PanelRepeats.isOccurrence(p)) return@mapNotNull null
            val kind = kindOf(p) ?: return@mapNotNull null
            val percent = p.presence?.takeIf { it < 1.0 }?.let { Rational.of((it * 100_000).roundToLong(), 1000) } ?: Rational.of(100)
            Placement(kind, maxOf(p.startEpochMillis, nowMillis), p.endEpochMillis, percent).takeIf { it.endMillis > it.startMillis && percent.sign > 0 }
        }
        return all.groupBy { it.kind to it.percent }.values.flatMap { same ->
            val out = ArrayList<Placement>()
            for (s in same.sortedBy { it.startMillis }) {
                val last = out.lastOrNull()
                if (last != null && s.startMillis <= last.endMillis) out[out.size - 1] = last.copy(endMillis = maxOf(last.endMillis, s.endMillis)) else out += s
            }
            out
        }.sortedWith(compareBy({ it.startMillis }, { it.kind }))
    }

    /** What the script in force on [state] places in its plan: [placements], less the breaks its mode refuses where the chip is that have not begun. */
    fun placed(state: SchedulerState, nowMillis: Long): List<Placement> {
        val script = state.script
        val held = listOf(DynamicPeriods.LABEL_20S, DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN).filter { ChipMode.refuses(script.mode, it) }.map(::kindOfBreakLabel)
        if (held.isEmpty()) return placements(state.panels, nowMillis)
        return placements(state.panels.filterNot { it.startEpochMillis > script.chipMillis && kindOf(it) in held }, nowMillis)
    }

    /** What the script in force on [state] places in the calendar windows open past where its plan ends ([ScriptWindows]), as [placements]. */
    fun windowPlacements(state: SchedulerState, nowMillis: Long): List<Placement> {
        val windows = state.script.windows ?: return emptyList()
        val from = maxOf(windows.fromMillis, SchedulerDomain.planFrontMillis(state, nowMillis))
        // (a break or a "1h before bed" the plan holds already, going on past its end, is in the plan)
        return placements(windows.panels, from).filter { isTaskKind(it.kind) || it.startMillis > from || state.panels.none { p -> kindOf(p) == it.kind && p.startEpochMillis < from && p.endEpochMillis >= it.endMillis } }
    }

    private fun isTaskKind(kind: String) = kind.startsWith(TASK_PREFIX)

    /**
     * **The script in force on [state], written out at [nowMillis]**: what it has placed ahead of the chip — in the calendar
     * windows open past its plan too — then what it waits for. An instruction the chip has gone through is not in it any
     * more: what it placed there is the past's.
     */
    fun scriptOf(state: SchedulerState, nowMillis: Long): Script {
        val script = state.script
        val origin = script.originMillis
        fun pos(ms: Long) = position(ms, origin)
        fun span(a: Long, b: Long) = Region.of(IntervalSet.of(Interval.of(pos(a), pos(b), false, true)))
        val chip = pos(nowMillis)
        val events = ArrayList<Event>()
        val placed = placed(state, nowMillis) + windowPlacements(state, nowMillis)
        if (!script.isInitial) {
            // First what an earlier script placed there of what this one plans, the user's own left as they are.
            val until = maxOf(script.untilMillis, placed.maxOfOrNull { it.endMillis } ?: nowMillis)
            val users = PanelRepeats.expand(state, nowMillis, until, TimeZone.currentSystemDefault()).filter { SchedulerDomain.isUsersEdit(it) && it.endEpochMillis > nowMillis }
                .mapNotNull { p -> kindOf(p)?.let { it to p } }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, ps) -> Region.of(IntervalSet.of(ps.map { Interval.of(pos(maxOf(it.startEpochMillis, nowMillis)), pos(it.endEpochMillis), false, true) })) }
            val ahead = Region.of(Interval.of(chip, Pos.INF, false, false))
            // (what the user set repeating is there for ever: of its kind, nothing is taken off past where a script places)
            val repeated = TimelineLevels.patternsOf(state.panels, state.hiddenPanels).filter(SchedulerDomain::isUsersEdit).mapNotNullTo(HashSet(), ::kindOf)
            fun aheadOf(kind: String) = if (kind in repeated) span(nowMillis, maxOf(until, nowMillis + 1)) else ahead
            // (the nights are the schedule's: "sleep" is never taken off)
            val ruled = (UserRules.periodsPlaced(state) - PeriodKinds.SLEEP).map(::kindOfPeriod) + placed.map { it.kind }
            val kinds = listOf(BREAK_20S, BREAK_5MIN, BREAK_15MIN, BEFORE_BED) +
                ruled.filter { isRulesPeriod(it) && it != kindOfPeriod(PeriodKinds.SLEEP) }.distinct().sorted() +
                (SchedulerDomain.schedulableLeaves(state).map { kindOfTask(it.value) } + placed.map { it.kind }.filter(::isTaskKind)).distinct().sorted()
            val takes = kinds.mapNotNull { k -> Op.take(k, users[k]?.let { aheadOf(k) - it } ?: aheadOf(k)).takeIf { it.region.isNotEmpty() } }
            events += Event(ChipIn(chip, Pos.INF), listOf(EditAction(takes)))
        }
        for (p in placed) {
            events += Event(ChipIn(chip, Pos.INF), listOf(EditAction(listOf(Op.put(p.kind, span(p.startMillis, p.endMillis), p.percent)))))
        }
        return Script.of(events + script.waiting + script.users)
    }

    /** The first line of a script's text, which the parser skips with those after it, down to the first empty one. */
    const val HEADER_START = "Generated script at time"

    /** [scriptOf] as text: a header saying what its positions and kinds are, then the script. `parseScript` reads it back. */
    fun textOf(state: SchedulerState, nowMillis: Long, timeZone: TimeZone = TimeZone.currentSystemDefault()): String {
        val script = state.script
        val origin = script.originMillis
        fun at(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(timeZone).toString()
        fun seconds(ms: Long) = Rational.of(ms - origin, 1000)
        val header = ArrayList<String>()
        if (script.isInitial) {
            header += "$HEADER_START ${seconds(nowMillis)}: no rules generator has run yet."
        } else {
            val by = when (script.by) {
                GeneratedScript.By.Instantaneous -> "by the instantaneous scheduler"
                GeneratedScript.By.Peer -> "by the big scheduler of another device of the account"
                GeneratedScript.By.User -> "edited by the user"
                else -> "by the big scheduler"
            }
            header += "$HEADER_START ${seconds(nowMillis)} (${at(nowMillis)}, $timeZone), published at ${at(script.chipMillis)} $by" + (if (script.runGoesOn) ", whose run goes on" else "")
            header += "Positions are seconds after ${at(origin)} ($timeZone); the script places up to ${seconds(script.untilMillis)} (${at(script.untilMillis)})."
            header += "An interval (a, b] holds the positions after a up to b. The mode at the chip then: ${ChipMode.label(script.mode)}."
            val tasks = state.panels.asSequence()
                .filter { SchedulerDomain.isScheduledRun(it) && it.endEpochMillis > nowMillis }
                .map { kindOfTask(it.taskId!!.value) to (state.tasks[it.taskId]?.title ?: it.title) }
                .distinct().sortedBy { it.first }.toList()
            header += "Kinds: Break20s, Break5 and Break15 are the three screen breaks, BeforeBed is \"1h before bed\", UserAction is \"user action\";" +
                if (tasks.isEmpty()) " no task is placed." else " the tasks:"
            tasks.forEach { (kind, title) -> header += "  $kind = $title" }
            val periods = state.panels.filter { SchedulerDomain.isRuleLaid(it) && it.endEpochMillis > nowMillis }
                .map { kindOfPeriod(it.restrictiveKind) to UserRules.elementOfKind(it.restrictiveKind) }
                .filter { isRulesPeriod(it.first) }.distinct().sortedBy { it.first }
            if (periods.isNotEmpty()) header += "The periods your own rules require:"
            periods.forEach { (kind, name) -> header += "  $kind = $name" }
        }
        return (header + "" + scriptOf(state, nowMillis).text()).joinToString("\n") + "\n"
    }
}
