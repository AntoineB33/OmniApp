package org.example.project.scheduler.domain

import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.ruleline.ModeKnowledge
import org.example.project.scheduler.ruleline.ProbabilityFinder
import org.example.project.scheduler.ruleline.Rational

/**
 * **The probability finder, put to use** (`docs/scheduler/scheduler_requirements.md` R94: *"The 'probability finder'
 * program is used to find probability rules in the mode transitions pattern. This helps the rules generator be more
 * performant with a low q."*).
 *
 * The mode transitions are the account's: away where it observed no screen ([observed] — the past pauses, every device's),
 * at a screen between them. [ProbabilityFinder] (`ruleline/Probability.kt`) learns from them how long each mode lasts.
 * What R94 leaves open (C23: "probability rules" are not defined, so they limit nothing) is how the generator uses it;
 * here: after a mode flip, a re-plan is worth its run only once the new mode is likely to hold, so with a low `q` the
 * run waits until the mode has lasted its usual length ([SchedulerDomain.flipReplanDueMillis]). A line that flips
 * back and forth inside it costs one run, not one per flip — fewer runs, which is what a low `q` asks (R83).
 */
object ModeProbability {
    /** How far back the transitions are read: a month of pauses, so a weekly pattern is seen several times. */
    const val LOOKBACK_MILLIS: Long = 30L * 24 * 60 * 60 * 1000

    /** The two classes the plan is made for ([DynamicPeriods.lineIsCoveredAt]). */
    private const val AT_SCREEN = "at screen"
    private const val AWAY = "away"

    private fun classOf(mode: Int): String = if (DynamicPeriods.lineIsCoveredAt(mode)) AWAY else AT_SCREEN

    /**
     * The median length the finder learned for [mode]'s class from [observed] (the account's no-screen stretches) before
     * [nowMillis], in milliseconds; null when it has seen no completed stretch of that class to learn from.
     */
    fun usualLengthMillis(observed: List<TaskTimeRange>, nowMillis: Long, mode: Int): Long? {
        val from = nowMillis - LOOKBACK_MILLIS
        val away = SchedulerDomain.mergeOccupied(
            observed.filter { it.endEpochMillis > from && it.startEpochMillis < nowMillis }
                .map { TaskTimeRange(maxOf(it.startEpochMillis, from), minOf(it.endEpochMillis, nowMillis)) }
                .filter { it.endEpochMillis > it.startEpochMillis },
        )
        if (away.isEmpty()) return null
        fun sec(millis: Long) = Rational.of(millis - from, 1000L)
        // The transitions: away at each stretch's start, at a screen at its end.
        val transitions = ArrayList<Pair<Rational, String>>()
        val initial = if (away.first().startEpochMillis <= from) AWAY else AT_SCREEN
        for (span in away) {
            if (span.startEpochMillis > from) transitions += sec(span.startEpochMillis) to AWAY
            if (span.endEpochMillis < nowMillis) transitions += sec(span.endEpochMillis) to AT_SCREEN
        }
        val known = ModeKnowledge(Rational.ZERO, sec(nowMillis), initial, transitions)
        val lengths = ProbabilityFinder().fit(known).lengthCounts[classOf(mode)] ?: return null
        val total = lengths.values.sum()
        if (total == 0) return null
        var seen = 0
        for ((length, n) in lengths.entries.sortedBy { it.key }) {
            seen += n
            if (2 * seen >= total) return length.num * 1000L / length.den
        }
        return null
    }
}
