package org.example.project.scheduler.domain

import org.example.project.scheduler.model.EyeGoal
import org.example.project.scheduler.model.EyeRest
import org.example.project.scheduler.model.ScreenBreak

/**
 * **The goals of the eye breaks as the account has them** ([org.example.project.scheduler.state.SchedulerState.eyeGoals]):
 * `docs/scheduler/default constraints and optimization goals.md` gives two, *"the default ones"*, and *"any change"* of them is solved by the
 * same code ([EyeBreaks]). What a goal says is kept as the user wrote it; what cannot be kept of it ([problemOf]) asks for nothing.
 */
object EyeGoals {
    private const val MIN = 60_000L

    /** The least work between two rests a goal asks for: under it there is a rest and nothing else. */
    const val LEAST_WORK_MILLIS: Long = MIN

    /** No rest is shorter, no wait longer: past it no action is remembered ([BreakMachine]). */
    const val LEAST_REST_MILLIS: Long = 10_000L
    const val MOST_WITHIN_MILLIS: Long = 24 * 60 * MIN
    const val MOST_RESTS: Int = 20

    /** The user's text, § *Eye breaks*. */
    val DEFAULT: List<EyeGoal> = from(5 * MIN, 60 * MIN)

    /** Their text at another scale, for a break of [restMillis] every [withinMillis]: what the debug fast breaks run on. */
    fun from(restMillis: Long, withinMillis: Long): List<EyeGoal> = listOf(
        EyeGoal(light = false, withinMillis = withinMillis, rests = listOf(EyeRest(1, restMillis))),
        EyeGoal(light = true, withinMillis = 2 * withinMillis, rests = listOf(EyeRest(1, 3 * restMillis), EyeRest(2, restMillis))),
    )

    /** Why [rest] cannot be had in [withinMillis]; null where it can. */
    fun problemOf(rest: EyeRest, withinMillis: Long): String? = when {
        rest.count !in 1..MOST_RESTS -> "it is 1 to $MOST_RESTS rests"
        rest.lengthMillis < LEAST_REST_MILLIS -> "a rest is 10 seconds at least"
        withinMillis <= 0 || withinMillis > MOST_WITHIN_MILLIS -> "it is within 24 hours at most"
        withinMillis + rest.lengthMillis < rest.count * (rest.lengthMillis + LEAST_WORK_MILLIS) -> "it leaves no time between the rests"
        else -> null
    }

    /** [goals] without what cannot be had. */
    fun kept(goals: List<EyeGoal>): List<EyeGoal> =
        goals.map { g -> g.copy(rests = g.rests.filter { problemOf(it, g.withinMillis) == null }) }.filter { it.rests.isNotEmpty() }

    /** [breaks] with the account's [goals] on its eye break; null: the text's. Its length and its wait are then the shortest rest and the longest "high eye-strain". */
    fun on(breaks: List<ScreenBreak>, goals: List<EyeGoal>?): List<ScreenBreak> {
        if (goals == null) return breaks
        val kept = kept(goals)
        return breaks.map { b ->
            if (b.key != SchedulerDomain.FIVE_MIN_BREAK_KEY) b
            else b.copy(
                goals = kept,
                durationMillis = kept.minOfOrNull { g -> g.rests.minOf { it.lengthMillis } } ?: b.durationMillis,
                intervalMillis = (kept.filterNot { it.light }.ifEmpty { kept }).maxOfOrNull { it.withinMillis } ?: b.intervalMillis,
            )
        }
    }

    /** [stored] as a state holds it: the text's own are not kept, so that an account at the defaults follows them. */
    fun normalized(goals: List<EyeGoal>?): List<EyeGoal>? = goals.takeIf { it != DEFAULT }
}
