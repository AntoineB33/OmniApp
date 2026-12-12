package org.example.project.scheduler.domain

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.example.project.scheduler.state.SchedulerState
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
 *   ([SchedulerDomain.isPlanRun]) and the screen breaks on the probable path ([SchedulerDomain.breaksTheLineWillMeet]):
 *   `if the chip is at or after now, then put K 100% on (a, b].`
 * - **When to run the generator again**, as the engine arms it: an edit of what the rules read
 *   ([SchedulerDomain.schedulingSignature]); a "user action" in a break, which moves it and those after it; the chip reaching the point where the plan no longer covers the goal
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
    const val USER_ACTION = "UserAction"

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
        // A run's script answers for the line from the chip on: first it takes back what an earlier script placed there of
        // what this one plans (the three breaks, every task it may run), the user's own blocks left as they are.
        val user = state.panels.filter { !it.auto && it.taskId != null && it.endEpochMillis > nowMillis }
            .groupBy { kindOfTask(it.taskId!!.value) }
            .mapValues { (_, ps) -> Region.of(IntervalSet.of(ps.map { Interval.of(pos(maxOf(it.startEpochMillis, nowMillis)), pos(it.endEpochMillis), false, true) })) }
        val ahead = Region.of(Interval.of(chip, Pos.INF, false, false))
        val planned = listOf(BREAK_20S, BREAK_5MIN, BREAK_15MIN) +
            (SchedulerDomain.schedulableLeaves(state).map { kindOfTask(it.value) } + state.panels.filter { SchedulerDomain.isPlanRun(it) }.map { kindOfTask(it.taskId!!.value) })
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
        val rerun = listOf(RerunAction())
        // The user acted in a break: it starts again, and every one after it moves.
        events += Event(ChipOn(USER_ACTION), rerun)
        // (a refill already due is this run going on — the big scheduler's next stage — not a run asked for)
        if (refillDueMillis > nowMillis) events += Event(ChipIn(pos(refillDueMillis), Pos.INF), rerun)
        events += Event(Edited(true), rerun)
        return Script.of(events)
    }

    /** The header of [build]'s script: what its positions and kinds are. The parser skips it. */
    fun header(state: SchedulerState, instant: Boolean, nowMillis: Long, mode: Int, originMillis: Long, untilMillis: Long, timeZone: TimeZone): List<String> {
        fun at(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(timeZone).toString()
        val tasks = state.panels.asSequence()
            .filter { SchedulerDomain.isPlanRun(it) && it.taskId != null && it.endEpochMillis > nowMillis && it.startEpochMillis < untilMillis }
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
