package org.example.project.scheduler.domain

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipBefore
import org.example.project.scheduler.ruleline.ChipThrough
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
import org.example.project.scheduler.ruleline.STEP
import org.example.project.scheduler.ruleline.Script

/**
 * **The generated script of one run of the scheduler** (`docs/scheduler/scheduler_requirements.md`: a rules generator
 * *"produces a generated script"*), as the object the line engine runs: a [Script] of `scheduler/ruleline/`, whose
 * text ([text]) reads back into the same script (`parseScript`).
 *
 * The script is built lazily, on first read: nothing in the app reads it yet (stage 1 of the plan of 2026-12-12, the
 * script beside the runtime; the engine executing it is stage 2), so a run pays nothing for it.
 */
class GeneratedScript(
    /** What the run was: the instantaneous scheduler's or a stage of the big one. */
    val instant: Boolean,
    /** The chip's position the run planned from. */
    val nowMillis: Long,
    /** The mode the run read at the chip (1 at a screen, 2 every device locked, 3 on a break). */
    val mode: Int,
    private val build: () -> Built,
) {
    /** [originMillis]: position 0 of the script (positions are exact seconds after it); [header]: what the text opens with. */
    class Built(val originMillis: Long, val header: List<String>, val script: Script)

    private val built: Built by lazy(build)

    /** Position 0 of the script: positions are exact seconds after this instant. */
    val originMillis: Long get() = built.originMillis

    val script: Script get() = built.script

    /** The script as text: a header the parser skips (down to the first empty line), then the script itself. */
    fun text(): String = (built.header + "" + built.script.text()).joinToString("\n") + "\n"
}

/**
 * The default rules' pre-baked generation (user, 2026-12-12: *"the way the script gets generated can have pre baked
 * instructions, so that the most common set of optimization goals and constraints benefit from ultra optimized script
 * generation"*): the fill ([SchedulerDomain.fillSchedule]) and the break machine ([BreakMachine]) decide, this writes
 * what they decided as the script's instructions.
 *
 * - **What an earlier script placed ahead of the chip** of what this one plans — the three breaks and the tasks it may
 *   run — is taken back first (`if the chip is at or after now, then take K off (now, +inf), ….`), the user's blocks kept.
 * - **What the run places**, each an instruction of its own, from the chip on: the plan's own runs
 *   ([SchedulerDomain.isPlanRun]) and the screen breaks on the probable path ([SchedulerDomain.breaksTheLineWillMeet],
 *   and [heldBreaks]: a break held at the line now, at the chip; a 20s break the lock holds, at its due or where a known
 *   night ends): `if the chip is at or after now, then put K 100% on (a, b].`
 * - **A run held at the line for a chip still at a screen** ([SchedulerDomain.isLineBranch], user rule 2026-11-06):
 *   `if the chip goes through [a, b) and mode is 1, then from the chip, put K 100% on [0, 1/20).` — the task at every
 *   position the chip goes through at a screen there, and nothing where it does not.
 * - **A break held at the line** (`BreakMachine`'s [BreakMachine.Policy.HOLD]: a 5min or 15min break at a screen, in
 *   mode 1 or inside a 20s break, mode 3; a 20s break with every device locked, mode 2): `if Break5 is less than 1/20
 *   after the chip, which is not on it and mode is 1, then from the chip, take Break5 off (0, +inf), put Break5 100% on
 *   (1/20, 300 + 1/20].` — pushed one step ahead at each step while the line has not entered it, so that where the line
 *   leaves the screen it lies at `]line, line + 5 min]` (a step's tolerance) and nothing is left behind; a held 15min
 *   break takes the held 5min one off (one break for all the past `i`).
 * - **When to run the generator again**, as the engine arms it: an edit of what the rules read
 *   ([SchedulerDomain.schedulingSignature]); a device changing the line's mode, a break's own edges included
 *   (`SwitchTpMode`); the chip reaching the point where the plan no longer covers the goal
 *   ([SchedulerDomain.horizonRefillDueMillis]).
 *
 * `ScriptShadowTest` executes these scripts in the line engine ([ScriptShadow], `ruleline.Simulation`) along paths of the
 * devices and holds them to the breaks `BreakMachine` takes on the same paths, the release DB's nights included.
 *
 * Kinds are one word each: `task:<id>`, `Break20s`, `Break5`, `Break15`; the header names each task.
 */
object ScriptOfPlan {
    const val BREAK_20S = "Break20s"
    const val BREAK_5MIN = "Break5"
    const val BREAK_15MIN = "Break15"

    private val ALL = Interval.of(Pos.ZERO, Pos.INF, false, false)

    fun kindOfTask(id: String): String = "task:" + id.replace(Regex("""[\s,%;"]"""), "_")

    /** The break kind of a screen-break panel; null for any other. */
    fun kindOfBreak(panel: TaskPanel): String? =
        when (SchedulerDomain.breakLabelOfKind(panel.restrictiveKind)) {
            DynamicPeriods.LABEL_20S -> BREAK_20S
            DynamicPeriods.LABEL_5MIN -> BREAK_5MIN
            DynamicPeriods.LABEL_15MIN -> BREAK_15MIN
            else -> null
        }

    /**
     * The breaks the line owes that the probable path ([BreakMachine.predictExpected]) leaves unplaced — a break held at
     * the line ([BreakMachine.dragsOf]) at the chip, and a due the path holds for good (a locked line, which the path
     * carries on forever) at the due — so that the script places them and its own instructions hold them
     * (`ScriptShadowTest`: a 20s break due with every device locked is held and taken where the lock ends).
     */
    fun heldBreaks(machine: BreakMachine.State, chains: List<DynamicPeriods.Span>, specs: List<DynamicPeriods.Spec>, nowMillis: Long, breaks: List<TaskPanel>): List<TaskPanel> {
        val out = ArrayList<TaskPanel>()
        for (spec in specs) {
            val label = spec.label
            // (only a 20s break is held through a lock: a pose due inside one is met by it, or rolled back to its start)
            val at = if (BreakMachine.dragsOf(machine).any { it.label == label }) nowMillis
            else if (label == DynamicPeriods.LABEL_20S && machine.baseMode == DynamicPeriods.MODE_AWAY) {
                // (in a known "no screen" period the 20s break the lock holds is taken where the line comes back: the period's end)
                chains.firstOrNull { it.startMillis <= nowMillis && nowMillis < it.endMillis }?.endMillis
                    ?: BreakMachine.dueOf(machine, label, chains, specs)?.let { maxOf(it, nowMillis) } ?: continue
            }
            else continue
            val met = breaks.any { SchedulerDomain.breakLabelOfKind(it.restrictiveKind) == label && it.endEpochMillis > at && it.startEpochMillis <= at + spec.durationMillis }
            if (!met) out += TaskPanel("held/$label/$at", null, label, at, at + spec.durationMillis, screenBreak = true, periodKind = DynamicPeriods.breakKind(label))
        }
        return out
    }

    /** The script's position 0: the start of the local day of [nowMillis]. */
    fun originOf(nowMillis: Long, timeZone: TimeZone): Long =
        Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(timeZone).date.atStartOfDayIn(timeZone).toEpochMilliseconds()

    /** Touching or overlapping spans of one kind as one span (the plan stores a run in pieces), in time order. */
    private fun mergedSpans(spans: List<Triple<Long, Long, String>>): List<Triple<Long, Long, String>> =
        spans.groupBy { it.third }.flatMap { (_, ofKind) ->
            val out = ArrayList<Triple<Long, Long, String>>()
            for (s in ofKind.sortedBy { it.first }) {
                val last = out.lastOrNull()
                if (last != null && s.first <= last.second) out[out.size - 1] = last.copy(second = maxOf(last.second, s.second)) else out += s
            }
            out
        }.sortedWith(compareBy({ it.first }, { it.third }))

    /**
     * The script of a run that planned [state] from [nowMillis] in [mode]: its placements up to [untilMillis], the
     * screen breaks [breaks] it planned around, its held runs, and its reruns ([refillDueMillis]: where the chip asks
     * for more of the plan).
     */
    fun build(
        state: SchedulerState,
        nowMillis: Long,
        mode: Int,
        untilMillis: Long,
        breaks: List<TaskPanel>,
        refillDueMillis: Long,
        originMillis: Long,
    ): Script {
        fun pos(ms: Long) = Pos(Rational.of(ms - originMillis, 1000))
        fun span(a: Long, b: Long) = Region.of(IntervalSet.of(Interval.of(pos(a), pos(b), false, true)))
        val chip = pos(nowMillis)
        val events = ArrayList<Event>()
        // A run's script answers for the line from the chip on: first it takes back what an earlier script placed there of
        // what this one plans (the three breaks, every task it may run), the user's own blocks left as they are.
        val user = state.panels.filter { !it.auto && it.taskId != null && it.endEpochMillis > nowMillis }
            .groupBy { kindOfTask(it.taskId!!.value) }
            .mapValues { (_, ps) -> Region.of(IntervalSet.of(ps.map { Interval.of(pos(maxOf(it.startEpochMillis, nowMillis)), pos(it.endEpochMillis), false, true) })) }
        val ahead = Region.of(Interval.of(chip, Pos.INF, false, false))
        val planned = listOf(BREAK_20S, BREAK_5MIN, BREAK_15MIN) +
            (SchedulerDomain.schedulableLeaves(state).map { kindOfTask(it.value) } + state.panels.filter { SchedulerDomain.isPlanRun(it) || SchedulerDomain.isLineBranch(it) }.map { kindOfTask(it.taskId!!.value) })
                .distinct().sorted()
        val takes = planned.mapNotNull { k -> Op.take(k, user[k]?.let { ahead - it } ?: ahead).takeIf { it.region.isNotEmpty() } }
        if (takes.isNotEmpty()) events += Event(ChipIn(chip, Pos.INF), listOf(EditAction(takes)))
        val placed = ArrayList<Triple<Long, Long, String>>()
        for (p in state.panels) {
            if (!SchedulerDomain.isPlanRun(p) || p.endEpochMillis <= nowMillis || p.startEpochMillis >= untilMillis) continue
            placed += Triple(maxOf(p.startEpochMillis, nowMillis), minOf(p.endEpochMillis, untilMillis), kindOfTask(p.taskId!!.value))
        }
        for (b in breaks) {
            val kind = kindOfBreak(b) ?: continue
            if (b.endEpochMillis <= nowMillis || b.startEpochMillis >= untilMillis) continue
            placed += Triple(maxOf(b.startEpochMillis, nowMillis), minOf(b.endEpochMillis, untilMillis), kind)
        }
        for ((a, b, kind) in mergedSpans(placed)) {
            if (b > a) events += Event(ChipIn(chip, Pos.INF), listOf(EditAction(listOf(Op.put(kind, span(a, b))))))
        }
        val step = Region.of(IntervalSet.of(Interval.of(Pos.ZERO, Pos(STEP), true, false)))
        val screen = DynamicPeriods.MODE_AT_SCREEN.toString()
        val branches = state.panels.asSequence()
            .filter { SchedulerDomain.isLineBranch(it) && it.taskId != null && it.endEpochMillis > nowMillis && it.startEpochMillis < untilMillis }
            .map { Triple(maxOf(it.startEpochMillis, nowMillis), it.endEpochMillis, kindOfTask(it.taskId!!.value)) }
            .filter { it.second > it.first }
            .toList()
        for ((a, b, kind) in mergedSpans(branches)) {
            events += Event(ChipThrough(pos(a), pos(b), screen), listOf(EditAction(listOf(Op.put(kind, step)), fromChip = true)))
        }
        // A break held at the line is pushed one step AHEAD of the chip at each step while the chip is not on it: a push to
        // `]chip, chip + d]` would leave the slice the chip then crosses behind it, a break the line was never on (the
        // chip at a screen). Where the line leaves the screen, the last push laid it at `]line + 1/20, …]`: taken there.
        // A 5min or 15min break is held at a screen, inside a 20s break too (mode 3); a 20s break with every device locked.
        fun after(seconds: Long) = Region.of(Interval.of(Pos(STEP), Pos(STEP + Rational.of(seconds)), false, true))
        fun held(kind: String, seconds: Long, m: Int) = Event(
            ChipBefore(kind, STEP, m.toString()),
            listOf(EditAction(listOf(Op.take(kind, Region.of(ALL)), Op.put(kind, after(seconds))), fromChip = true)),
        )
        for (m in listOf(DynamicPeriods.MODE_AT_SCREEN, DynamicPeriods.MODE_ON_BREAK)) {
            events += held(BREAK_5MIN, 300, m)
            events += held(BREAK_15MIN, 900, m)
            events += Event(
                ChipBefore(BREAK_15MIN, STEP, m.toString()),
                listOf(EditAction(listOf(Op.take(BREAK_5MIN, Region.of(Interval.of(Pos.ZERO, Pos(STEP + Rational.of(300)), false, true)))), fromChip = true)),
            )
        }
        events += held(BREAK_20S, 20, DynamicPeriods.MODE_AWAY)
        val rerun = listOf(RerunAction())
        // A run is asked for where a device changes the line's mode: the line leaves a screen or comes back to one, the
        // breaks' own edges included where a device changes there too (locked inside a break: 3 to 2; unlocked into a 20s
        // break: 2 to 3, ScriptShadowTest over a night). A break starting or ending at a screen (1 to 3, 3 to 1) flips the
        // mode class (`DynamicPeriods.lineIsCoveredAt`), as the engine's `SwitchTpMode` re-plan does.
        val otherClass = when (mode) {
            DynamicPeriods.MODE_AT_SCREEN -> listOf(DynamicPeriods.MODE_AWAY, DynamicPeriods.MODE_ON_BREAK)
            DynamicPeriods.MODE_AWAY -> listOf(DynamicPeriods.MODE_AT_SCREEN, DynamicPeriods.MODE_ON_BREAK)
            else -> listOf(DynamicPeriods.MODE_AT_SCREEN, DynamicPeriods.MODE_AWAY)
        }
        for (m in otherClass) events += Event(ChipIn(chip, Pos.INF, m.toString()), rerun)
        // (a refill already due is this run going on — the big scheduler's next stage — not a run asked for)
        if (refillDueMillis > nowMillis) events += Event(ChipIn(pos(refillDueMillis), Pos.INF), rerun)
        events += Event(Edited(true), rerun)
        return Script.of(events)
    }

    /** The header of [build]'s script: what its positions and kinds are. The parser skips it. */
    fun header(state: SchedulerState, instant: Boolean, nowMillis: Long, mode: Int, originMillis: Long, untilMillis: Long, timeZone: TimeZone): List<String> {
        fun at(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(timeZone).toString()
        val tasks = state.panels.asSequence()
            .filter { (SchedulerDomain.isPlanRun(it) || SchedulerDomain.isLineBranch(it)) && it.taskId != null && it.endEpochMillis > nowMillis && it.startEpochMillis < untilMillis }
            .map { kindOfTask(it.taskId!!.value) to it.title }
            .distinct()
            .sortedBy { it.first }
            .toList()
        val chip = Rational.of(nowMillis - originMillis, 1000)
        return listOf(
            "Generated script at time $chip (${at(nowMillis)}, $timeZone), by the ${if (instant) "instantaneous scheduler" else "big scheduler"}, mode $mode at the chip",
            "Positions are seconds after ${at(originMillis)} ($timeZone); the script places up to ${Rational.of(untilMillis - originMillis, 1000)} (${at(untilMillis)}).",
            "An interval (a, b] holds the positions after a up to b. Modes: 1 at a screen, 2 every device locked, 3 on a break.",
            "Kinds: Break20s, Break5, Break15 are the three screen breaks;" + if (tasks.isEmpty()) " no task is placed." else " the tasks:",
        ) + tasks.map { (k, title) -> "  $k = $title" }
    }
}
