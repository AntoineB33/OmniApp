package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-31 (*"Any change of those set of rules and goals from real life contexts must naturally be included in what the two schedulers are
 * able to solve efficiently"*, then *"Extend them"*): **a goal of the form of the eye breaks', about any task or category** — a line of the user's rules:
 *
 *     - in any 3h, 10min of "Walk"
 *     - in any 2h from "Work", 2 times 5min of "Walk" or "Stretch"
 *
 * *There must be as few i as possible where i = [s, s + 3h], s has another task (or "Work"), and i isn't overlapped by a continuous "Walk" stretch of
 * 10 minutes; if they are, the distance to extend i must be as low as possible.* Several times: that many separate stretches.
 *
 * Kept by the search itself, before the score ([ScoreModel.windowGoals], `docs/scheduler_score.md` § *Goals over any window*).
 */
object WindowGoals {
    /** [times] separate stretches of [lengthMillis] of [elements] in any [withinMillis] that begins with one of [from] (none: any task). */
    data class Goal(val withinMillis: Long, val from: List<String>, val times: Int, val lengthMillis: Long, val elements: List<String>, val line: String)

    /** How far apart [times] stretches of [lengthMillis] are where they touch every window of [withinMillis] evenly. */
    fun evenlyApart(withinMillis: Long, times: Int, lengthMillis: Long): Long = (withinMillis + lengthMillis) / times - lengthMillis

    const val LEAST_MILLIS: Long = 60_000L
    const val MOST_WITHIN_MILLIS: Long = 7L * 24 * 3_600_000L
    const val MOST_TIMES: Int = 20

    /** This long without any task (a night) is no part of a window: "in any 3h" are 3 h of the time the scheduler fills. */
    const val LONG_GAP_MILLIS: Long = 3_600_000L

    /** A stretch goes on over a pause this long (an eye break), and ends at a longer one. */
    const val SAME_STRETCH_MILLIS: Long = 15L * 60_000L

    private val LINE = Regex("""^-?\s*in\s+any\s+(\S+?)(?:\s+from\s+(.+?))?\s*,\s*(?:(\d+)\s+times?\s+)?(\S+)\s+of\s+(.+?)\s*$""", RegexOption.IGNORE_CASE)
    private val HEAD = Regex("""^-?\s*in\s+any\s""", RegexOption.IGNORE_CASE)
    private val ELEMENT = Regex("\"([^\"]+)\"")

    /** Whether [line] is such a goal's line (it may still be ill-formed: [parse] says why). */
    fun isGoalLine(line: String): Boolean = HEAD.containsMatchIn(line.substringBefore("//").trim())

    fun withoutGoals(text: String): String = text.lines().filterNot(::isGoalLine).joinToString("\n")

    fun lineOf(withinMillis: Long, from: List<String>, times: Int, lengthMillis: Long, elements: List<String>): String =
        "- in any ${TimeTotals.formatDuration(withinMillis)}" + (if (from.isEmpty()) "" else " from ${said(from)}") + ", " +
            (if (times == 1) "" else "$times times ") + "${TimeTotals.formatDuration(lengthMillis)} of ${said(elements)}"

    private fun said(elements: List<String>) = elements.joinToString(" or ") { "\"$it\"" }

    /** [line] read as a goal; throws with why it is refused. */
    fun parse(line: String): Goal {
        val s = org.example.project.scheduler.ruleline.straightQuotes(line.substringBefore("//").trim())
        val m = requireNotNull(LINE.matchEntire(s)) { "“$s” does not read as: - in any 3h, 10min of \"A\", or: - in any 3h from \"B\", 2 times 10min of \"A\"" }
        fun duration(text: String): Long = requireNotNull(TimeTotals.parseDuration(text)) { "“$text” is not a duration (3h, 90min, 1h30min)" }
        fun elements(text: String): List<String> = text.split(Regex("""\s+or\s+""")).map { p ->
            requireNotNull(ELEMENT.matchEntire(p.trim())) { "“${p.trim()}” is not an element between quotation marks" }.groupValues[1]
        }
        val goal = Goal(
            duration(m.groupValues[1]), m.groupValues[2].takeIf { it.isNotBlank() }?.let(::elements).orEmpty(),
            m.groupValues[3].ifEmpty { "1" }.toIntOrNull() ?: 0, duration(m.groupValues[4]), elements(m.groupValues[5]), s,
        )
        problemOf(goal.withinMillis, goal.times, goal.lengthMillis)?.let { throw IllegalArgumentException("“$s”: $it") }
        return goal
    }

    /** Why no line satisfies such figures, or null. */
    fun problemOf(withinMillis: Long, times: Int, lengthMillis: Long): String? = when {
        times !in 1..MOST_TIMES -> "it is 1 to $MOST_TIMES times"
        lengthMillis < LEAST_MILLIS -> "a stretch is 1 minute at least"
        withinMillis > MOST_WITHIN_MILLIS -> "it is in any 7 days at most"
        evenlyApart(withinMillis, times, lengthMillis) < LEAST_MILLIS -> "it leaves no time for anything else"
        else -> null
    }

    fun goalsOf(text: String): List<Goal> = text.lines().filter(::isGoalLine).map(::parse)

    /** The elements the goals of [text] name that are neither a task nor a category. */
    fun unknownElements(state: SchedulerState, goals: List<Goal>): List<String> =
        goals.flatMap { it.from + it.elements }.distinct().filter { UserRules.tasksOfElement(state, it).isEmpty() }

    private fun leavesOf(state: SchedulerState, elements: List<String>): Set<TaskId> =
        elements.flatMap { UserRules.tasksOfElement(state, it) }
            .flatMapTo(LinkedHashSet()) { listOf(it) + SchedulerDomain.structuralSubtreeTaskIds(state, it) }
            .filterTo(LinkedHashSet()) { SchedulerDomain.isLeafTask(state, it) }

    /** The goals of [state]'s rules as the plan keeps them; the past is read by the fill ([at]). */
    fun of(state: SchedulerState): List<PlanWindowGoal> {
        if (state.userRules.isBlank()) return emptyList()
        return runCatching { goalsOf(state.userRules) }.getOrDefault(emptyList()).mapNotNull { g ->
            val members = leavesOf(state, g.elements)
            if (members.isEmpty()) null
            else PlanWindowGoal(members, if (g.from.isEmpty()) null else leavesOf(state, g.from), g.lengthMillis, g.withinMillis, g.times)
        }
    }

    /** [goal] where a plan goes on from [atMillis]: the windows still short of stretches by then, and the stretch the line is in, read from [history]. */
    fun at(goal: PlanWindowGoal, history: List<PlanBlock>, atMillis: Long): PlanWindowGoal {
        // By how many stretches a window still asks, less one: how long ago it began.
        val waited = arrayOfNulls<Long>(goal.times)
        var stretch = 0L
        var end = Long.MIN_VALUE
        for (b in history.filter { it.taskId != null && it.startMillis < atMillis }.sortedBy { it.startMillis } + PlanBlock(null, atMillis, atMillis)) {
            val to = minOf(b.endMillis, atMillis)
            val from = if (end == Long.MIN_VALUE) b.startMillis else maxOf(b.startMillis, end)
            val gap = if (end == Long.MIN_VALUE) 0L else from - end
            if (gap > SAME_STRETCH_MILLIS) stretch = 0L
            if (gap < LONG_GAP_MILLIS) for (r in waited.indices) waited[r] = waited[r]?.plus(gap)
            if (b.taskId == null) break
            if (to <= from) continue
            val asks = b.taskId !in goal.members && (goal.from == null || b.taskId in goal.from)
            if (b.taskId in goal.members) {
                val before = stretch
                stretch += to - from
                if (stretch >= goal.lengthMillis && before < goal.lengthMillis) {
                    for (r in 1 until waited.size) waited[r - 1] = waited[r]
                    waited[waited.size - 1] = null
                }
            } else {
                stretch = 0L
            }
            for (r in waited.indices) waited[r] = waited[r]?.plus(to - from)
            if (asks && waited.last() == null) waited[waited.size - 1] = to - from
            end = to
        }
        return goal.copy(countFromMillis = atMillis, waitedMillis = waited.toList(), stretchMillis = stretch)
    }
}

/**
 * `docs/scheduler_score.md` § *Goals over any window*: from any time with one of [from] (null: any task) but [members], [times] stretches of
 * [members] of [lengthMillis] must begin within [withinMillis]. At [countFromMillis], where the plan goes on: [waitedMillis], how long ago the
 * oldest window began that still asks for 1, 2… of them (null: none does), and [stretchMillis] of the stretch the line is in.
 */
data class PlanWindowGoal(
    val members: Set<TaskId>,
    val from: Set<TaskId>?,
    val lengthMillis: Long,
    val withinMillis: Long,
    val times: Int = 1,
    val countFromMillis: Long = Long.MIN_VALUE,
    val waitedMillis: List<Long?> = emptyList(),
    val stretchMillis: Long = 0L,
)
