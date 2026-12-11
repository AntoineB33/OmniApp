package org.example.project.scheduler.domain

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.ruleline.ChipIn
import org.example.project.scheduler.ruleline.ChipOn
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
 * - **What the run places**, each an instruction of its own, from the chip on: the plan's own runs
 *   ([SchedulerDomain.isPlanRun]) and the screen breaks on the probable path ([SchedulerDomain.breaksTheLineWillMeet]):
 *   `if the chip is at or after now, then put K 100% on (a, b].`
 * - **A run held at the line for a chip still at a screen** ([SchedulerDomain.isLineBranch], user rule 2026-11-06):
 *   `if the chip goes through [a, b) and mode is 1, then from the chip, put K 100% on [0, 1/20).` — the task at every
 *   position the chip goes through at a screen there, and nothing where it does not.
 * - **A break held at the line** (`BreakMachine`'s [BreakMachine.Policy.HOLD]: a 5min or 15min break falling due at a
 *   screen, a 20s break falling due with every device locked): `if the chip is on Break5 and mode is 1, then from the
 *   chip, take Break5 off (0, +inf), put Break5 100% on (0, 300].` — the break at `]now, now + 5 min]` as the chip
 *   goes, the chip itself excluded; a held 15min break takes the held 5min one off (one break for all the past `i`).
 * - **When to run the generator again**, as the engine arms it: an edit of what the rules read
 *   ([SchedulerDomain.schedulingSignature]); the line moving into the other mode class (`SwitchTpMode`); the chip
 *   reaching the point where the plan no longer covers the goal ([SchedulerDomain.horizonRefillDueMillis]).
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
        fun held(kind: String, seconds: Long, m: Int) = Event(
            ChipOn(kind, m.toString()),
            listOf(EditAction(listOf(Op.take(kind, Region.of(ALL)), Op.put(kind, Region.of(Interval.of(Pos.ZERO, Pos.of(seconds), false, true)))), fromChip = true)),
        )
        events += held(BREAK_5MIN, 300, DynamicPeriods.MODE_AT_SCREEN)
        events += held(BREAK_15MIN, 900, DynamicPeriods.MODE_AT_SCREEN)
        events += Event(
            ChipOn(BREAK_15MIN, screen),
            listOf(EditAction(listOf(Op.take(BREAK_5MIN, Region.of(Interval.of(Pos.ZERO, Pos.of(300), false, true)))), fromChip = true)),
        )
        events += held(BREAK_20S, 20, DynamicPeriods.MODE_AWAY)
        val rerun = listOf(RerunAction())
        val otherClass =
            if (DynamicPeriods.lineIsCoveredAt(mode)) listOf(DynamicPeriods.MODE_AT_SCREEN)
            else listOf(DynamicPeriods.MODE_AWAY, DynamicPeriods.MODE_ON_BREAK)
        for (m in otherClass) events += Event(ChipIn(chip, Pos.INF, m.toString()), rerun)
        events += Event(ChipIn(maxOf(chip, pos(refillDueMillis)), Pos.INF), rerun)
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
