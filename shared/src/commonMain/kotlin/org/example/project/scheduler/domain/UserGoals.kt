package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState


/**
 * User 2026-12-09 (*"The user can customize as much as they want the optimization goals and the constraints of the
 * scheduler"*): **the goals of the user's rules** — a `goals:` line in the spec's own syntax
 * (`docs/scheduler/scheduler requirements.md`: *"goals: G₁ ≫ G₂"*, *"(G₁, G₂)"*, *"minimize E"*), which replaces the
 * default set's `goals: minimize periods with no "task" ≫ (PresenceRatios, MinimumTimes)`:
 *
 *     goals: minimize periods with no "task" ≫ minimize "Gym" ≫ (PresenceRatios, MinimumTimes)
 *     goals: (PresenceRatios, MinimumTimes, minimize no "Read")
 *     goals: PresenceRatios ≫ MinimumTimes
 *
 * How the score reads them (`docs/scheduler_score.md` § *The user's goals*, `docs/user-rules.md`):
 *  - `minimize "E"`, E a task or a category (its tasks): each task of E is scored on its PRESENCE against a target of
 *    0 — the lag of criterion 1, in its unit, with its memory and discount ([ScoreModel]'s goal lag). `minimize no "E"`
 *    on its ABSENCE: against a target of 1 wherever it may run.
 *  - **The score is a list of tiers compared in order** ([Scores]): `≫` puts a goal in its own tier, decided before
 *    or after the one `PresenceRatios` stands in — a later tier only breaks the ties of the earlier ones, as the
 *    requirements say. `MinimumTimes` in another tier than `PresenceRatios` is criterion 2 in that tier.
 *  - `minimize periods with no "task"` (`minimize "inactivity"` until 2026-12-27) is the plan's hard rule already (nobody only where no task may run): it may stand first,
 *    nowhere else.
 */
object UserGoals {

    const val PRESENCE: String = "PresenceRatios"
    const val MINIMUM: String = "MinimumTimes"
    const val INACTIVITY_GOAL: String = "minimize periods with no \"task\""

    /** What the documents called it until 2026-12-27: a goals line written then still says the same. */
    private const val FORMER_INACTIVITY_GOAL: String = "minimize \"inactivity\""

    /** One goal on a set of elements: [maximize] is `minimize no "E"`. */
    /** [tier]: counted from the tier of `PresenceRatios` — 1 the tier before it, 0 its own, -1 the one after. */
    data class Goal(val elements: List<String>, val maximize: Boolean, val tier: Int)

    /** The goals a `goals:` line says: the user's own, and the tier of `MinimumTimes` (counted like [Goal.tier]). */
    data class Goals(val goals: List<Goal> = emptyList(), val minimumTier: Int = 0, val line: String = "") {
        val isDefault: Boolean get() = goals.isEmpty() && minimumTier == 0
    }

    private val ELEMENT = Regex("\"([^\"]+)\"")

    /** Whether [line] is a goals line (it may still be ill-formed: [parse] says why). */
    fun isGoalsLine(line: String): Boolean = line.substringBefore("//").trim().startsWith("goals:")

    /** [text] without its goals line: what the formal engine reads. */
    fun withoutGoals(text: String): String = text.lines().filterNot(::isGoalsLine).joinToString("\n")

    /** The goals of [text]: its one `goals:` line, or the default ones. Throws [IllegalArgumentException] with why. */
    fun goalsOf(text: String): Goals {
        val lines = text.lines().filter(::isGoalsLine)
        require(lines.size <= 1) { "one goals line at most" }
        return lines.singleOrNull()?.let(::parse) ?: Goals()
    }

    /** Splits [s] at [sep] where no parenthesis is open. */
    private fun splitTop(s: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        val cur = StringBuilder()
        for (c in s) {
            when {
                c == '(' -> { depth++; cur.append(c) }
                c == ')' -> { depth--; require(depth >= 0) { "a ')' closes nothing in the goals" }; cur.append(c) }
                c == sep && depth == 0 -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
        }
        require(depth == 0) { "a '(' is not closed in the goals" }
        out += cur.toString()
        return out.map { it.trim() }
    }

    fun parse(line: String): Goals {
        val body = org.example.project.scheduler.ruleline.straightQuotes(line.substringBefore("//").trim()).removePrefix("goals:").replace(">>", "≫").replace(FORMER_INACTIVITY_GOAL, INACTIVITY_GOAL).trim()
        require(body.isNotEmpty()) { "the goals line is empty" }
        val tiers = splitTop(body, '≫').map { tier ->
            val inner = if (tier.startsWith("(") && tier.endsWith(")")) tier.substring(1, tier.length - 1) else tier
            splitTop(inner, ',').also { items -> require(items.none { it.isEmpty() }) { "an empty goal in ${quote(tier)}" } }
        }
        val all = tiers.flatten()
        require(all.count { it == PRESENCE } == 1) { "the goals name $PRESENCE once" }
        require(all.count { it == MINIMUM } == 1) { "the goals name $MINIMUM once" }
        val inactivity = tiers.indexOfFirst { INACTIVITY_GOAL in it }
        require(inactivity <= 0 && (inactivity < 0 || tiers[0].size == 1)) {
            "$INACTIVITY_GOAL is the plan's own rule: it stands alone first, or is left out"
        }
        val presenceTier = tiers.indexOfFirst { PRESENCE in it }
        val minimumTier = tiers.indexOfFirst { MINIMUM in it }
        fun offset(tier: Int) = presenceTier - tier
        val goals = ArrayList<Goal>()
        for ((t, items) in tiers.withIndex()) for (item in items) {
            if (item == PRESENCE || item == MINIMUM || item == INACTIVITY_GOAL) continue
            require(item.startsWith("minimize ")) { "${quote(item)} is not a goal: minimize \"E\", minimize no \"E\", $PRESENCE or $MINIMUM" }
            var rest = item.removePrefix("minimize ").trim()
            val maximize = rest.startsWith("no ")
            if (maximize) rest = rest.removePrefix("no ").trim()
            val elements = rest.split(Regex("""\s+or\s+""")).map { p ->
                ELEMENT.matchEntire(p.trim())?.groupValues?.get(1) ?: throw IllegalArgumentException("${quote(p.trim())} is not an element between quotation marks")
            }
            goals += Goal(elements, maximize, offset(t))
        }
        return Goals(goals, offset(minimumTier), line.trim())
    }

    private fun quote(s: String) = "“$s”"

    /** The goals of [state]'s rules; the default ones where they do not read (the check refused them already). */
    fun of(state: SchedulerState): Goals =
        if (state.userRules.isBlank()) Goals() else runCatching { goalsOf(state.userRules) }.getOrDefault(Goals())

    /** The elements the goals of [text] name that are neither a task nor a category: what [UserRules.check] refuses. */
    fun unknownElements(state: SchedulerState, goals: Goals): List<String> =
        goals.goals.flatMap { it.elements }.distinct().filter { UserRules.tasksOfElement(state, it).isEmpty() }

    /** The tier of criterion 2 the score reads ([ScoreModel.minimumTierOffset]): where the goals line puts `MinimumTimes`. */
    fun minimumTierOffset(state: SchedulerState): Int = of(state).minimumTier

    /**
     * [task] with the user's goals on it ([PlanTask.goalWeight], [PlanTask.goalMaximize]): the heaviest goal naming it —
     * by its title, a category it carries, or a task it is under (a task with sub-tasks is done by doing them).
     */
    fun applyTo(state: SchedulerState, goals: Goals, task: PlanTask): PlanTask {
        if (goals.goals.isEmpty()) return task
        val goal = goals.goals.filter { g -> task.id in membersOf(state, g) }.maxByOrNull { it.tier } ?: return task
        return task.copy(goalTier = goal.tier, goalMaximize = goal.maximize)
    }

    private fun membersOf(state: SchedulerState, goal: Goal): Set<TaskId> =
        goal.elements.flatMap { UserRules.tasksOfElement(state, it) }
            .flatMapTo(HashSet()) { listOf(it) + SchedulerDomain.structuralSubtreeTaskIds(state, it) }

    /** The goals line saying [goals] over the default order, [goal] added in [tier]: before, with or after the percentages. */
    fun lineWith(current: Goals, elements: List<String>, maximize: Boolean, tier: Tier): String {
        val goal = "minimize " + (if (maximize) "no " else "") + elements.joinToString(" or ") { "\"$it\"" }
        val base = if (current.line.isNotBlank()) current.line.removePrefix("goals:").trim() else "($PRESENCE, $MINIMUM)"
        val tiers = splitTop(base.replace(">>", "≫"), '≫').toMutableList()
        val presence = tiers.indexOfFirst { PRESENCE in it }
        return "goals: " + when (tier) {
            Tier.Before -> (tiers.take(presence) + goal + tiers.drop(presence))
            Tier.With -> tiers.mapIndexed { i, t -> if (i != presence) t else "(" + (unwrap(t) + goal).joinToString(", ") + ")" }
            Tier.After -> (tiers.take(presence + 1) + goal + tiers.drop(presence + 1))
        }.joinToString(" ≫ ")
    }

    private fun unwrap(tier: String): List<String> =
        splitTop(if (tier.startsWith("(") && tier.endsWith(")")) tier.substring(1, tier.length - 1) else tier, ',')

    /** Where a goal added by the form stands against the percentages. */
    enum class Tier(val label: String) {
        Before("more than the percentages"),
        With("as much as the percentages"),
        After("only to break a tie"),
    }

    /** [goals] without the goal that is the [index]th: the line, or none when only the default order is left. */
    fun lineWithout(current: Goals, goal: Goal): String? {
        val body = current.line.removePrefix("goals:").trim().replace(">>", "≫")
        val text = "minimize " + (if (goal.maximize) "no " else "") + goal.elements.joinToString(" or ") { "\"$it\"" }
        val tiers = splitTop(body, '≫').mapNotNull { t ->
            val items = unwrap(t).filter { it != text }
            when {
                items.isEmpty() -> null
                items.size == 1 -> items.single()
                else -> "(" + items.joinToString(", ") + ")"
            }
        }
        val line = "goals: " + tiers.joinToString(" ≫ ")
        return if (parse(line).isDefault) null else line
    }
}
