package org.example.project.scheduler.domain

import kotlin.math.abs
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.model.BlinkGoal
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerState

/**
 * **"15 squeeze-blinks"**, `docs/scheduler/default constraints and optimization goals.md` § *Eye breaks* (the user's, 2026-12-30): what
 * a set is, and where the sets of a day are. A function of what is on the line: where the eyes are used, the nights, the sets done
 * ([SchedulerState.blinkSets]) and what the user placed or removed. [org.example.project.scheduler.engine.SchedulerEngine] plays them.
 *
 * - **The day `i`** is what is between two nights; `s` and `e` are its first and last instants with "eye-strain".
 * - **A place** is where "eye-strain" ends for 90 s at least: an eye break, a task that needs no screen, nobody.
 * - **How many**: 3, or as near to it as leaves 3 to 8 hours between `s`, each set and `e`; where nothing does, what is the least outside.
 * - **Those are the text's figures**: the account's are [SchedulerState.blinkGoal].
 * - **As distant as possible** from each other, `s` and `e`: the least sum of the squared distances, which even ones have.
 */
object BlinkSet {
    const val BLINKS: Int = 15

    /** One blink: eyes open 2 s, closed 2 s, firmly closed 2 s ([org.example.project.scheduler.platform.VoiceCue.BlinkCycle]). */
    const val CYCLE_MILLIS: Long = 6_000L

    /** *"A continuous "15 squeeze-blinks" stretch of 90 seconds"*. */
    const val LENGTH_MILLIS: Long = BLINKS * CYCLE_MILLIS

    /** A place this far behind the line is still where the line is: a break is announced a moment after it began. */
    const val GRACE_MILLIS: Long = 2 * 60_000L

    /** The hands are off the device for this long before the first tone: the break is announced over a sentence being typed. */
    const val SETTLE_MILLIS: Long = 10_000L

    /** Still acting this long after the announcement: the user works through it, and the set waits for the next place. */
    const val GIVE_UP_MILLIS: Long = 2 * 60_000L

    /** How long the sets done are kept, behind the latest: what the calendar shows of the days behind. */
    const val KEPT_MILLIS: Long = 15 * 24 * 60 * 60_000L

    const val PROMPT: String = "Start with 15 gentle squeeze-blinks"
    const val DONE: String = "Keep resting your eyes"

    /** [sets] as they are kept: in order, each once, no older than [KEPT_MILLIS]. */
    fun kept(sets: Collection<Long>): List<Long> {
        val latest = sets.maxOrNull() ?: return emptyList()
        return sets.filter { it > latest - KEPT_MILLIS }.distinct().sorted()
    }

    /** Whether the account wants them: the eye breaks' switch ([PeriodKindStyle.guidesBlinks]). */
    fun wanted(state: SchedulerState): Boolean = state.periodKindConfig.guidesBlinks(PeriodKinds.BREAK_5MIN) && state.blinkGoal.times > 0

    /** Where the eyes are used over `[fromMillis, untilMillis)`, by what the breaks are placed by and the [breaks] themselves. */
    fun eyesIn(around: EyeBreaks.Around, breaks: List<TaskTimeRange>, fromMillis: Long, untilMillis: Long): List<TaskTimeRange> {
        if (untilMillis <= fromMillis) return emptyList()
        val resting = (around.rests + around.sleeps).map { TaskTimeRange(it.startMillis, it.endMillis) }
        return SchedulerDomain.subtractRegions(listOf(TaskTimeRange(fromMillis, untilMillis)), SchedulerDomain.mergeOccupied(resting + breaks))
    }

    /**
     * The sets ahead, in order: of every day that ends by [untilMillis], to where [eyes] is known; the one the line is in alone with
     * [thisDayAlone]. From [GRACE_MILLIS] behind [nowMillis] on, so [eyes] is to begin a little before that.
     */
    fun ahead(
        state: SchedulerState, eyes: List<TaskTimeRange>, sleeps: List<TaskTimeRange>, nowMillis: Long, untilMillis: Long, timeZone: TimeZone,
        thisDayAlone: Boolean = false,
    ): List<Long> {
        if (!wanted(state)) return emptyList()
        val from = nowMillis - GRACE_MILLIS
        // (a night the line is past is a recorded one, or the schedule's where none was recorded)
        val nights =
            SchedulerDomain.mergeOccupied(
                sleeps + SchedulerDomain.sleepRegions(state.sleep, nowMillis - NIGHT_BEHIND_MILLIS, nowMillis, timeZone) +
                    state.panels.filter { (it.sleep || it.restrictiveKind == PeriodKinds.SLEEP) && it.endEpochMillis > nowMillis - NIGHT_BEHIND_MILLIS }
                        .map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) },
            )
        val used = joined(eyes)
        val placed = state.panels.filter { it.restrictiveKind == PeriodKinds.SQUEEZE_BLINKS }.map { it.startEpochMillis }
        val done = (state.blinkSets.filterNot { refused(state, it) } + placed.filter { it < from }).sorted()
        return nights.zipWithNext().flatMap { (before, after) ->
            val start = before.endEpochMillis
            val end = after.startEpochMillis
            val here = start <= nowMillis
            if (end <= nowMillis || end > untilMillis || thisDayAlone && !here) return@flatMap emptyList()
            val inDay = SchedulerDomain.subtractRegions(used.filter { it.endEpochMillis > start && it.startEpochMillis < end }, nights)
            val last = inDay.lastOrNull()?.endEpochMillis ?: return@flatMap emptyList()
            val first = minOf(inDay.first().startEpochMillis, if (here) firstEyesBehind(state, start, nowMillis) else Long.MAX_VALUE)
            val fixed = placed.filter { it >= from && it in start until end }.toSet()
            val places =
                inDay.zipWithNext().filter { (a, b) -> b.startEpochMillis - a.endEpochMillis >= LENGTH_MILLIS }.map { it.first.endEpochMillis }
                    .filter { it >= from && !refused(state, it) }
            chosen(first, last, done.filter { it in start until end }, (places + fixed).distinct().sorted(), fixed, state.blinkGoal)
        }
    }

    /** What the calendar draws of the sets: those done and those [ahead], less what the user's own periods say there already. */
    fun drawn(state: SchedulerState, ahead: List<Long>): List<TaskTimeRange> {
        val said = state.panels.filter { it.restrictiveKind == PeriodKinds.SQUEEZE_BLINKS }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }
        return SchedulerDomain.mergeOccupied((state.blinkSets + ahead).filterNot { refused(state, it) }.map { TaskTimeRange(it, it + LENGTH_MILLIS) })
            .filter { set -> said.none { it.startEpochMillis < set.endEpochMillis && set.startEpochMillis < it.endEpochMillis } }
    }

    /**
     * Of [places] ahead, in order, those the sets of a day are at: its "eye-strain" from [first] to [last], [done] already there, those of
     * [fixed] kept whatever they cost. As many as [goal] says, or as near to it as leaves what it says between them.
     */
    internal fun chosen(first: Long, last: Long, done: List<Long>, places: List<Long>, fixed: Set<Long> = emptySet(), goal: BlinkGoal = BlinkGoal()): List<Long> {
        val since = done.lastOrNull() ?: first
        val at = places.filter { it > since || it in fixed }
        /** The last of so many sets, what the gaps up to it are out of the bounds, and their squares. */
        class Way(val out: Long, val squares: Double, val place: Int, val before: Way?)
        fun Way?.to(from: Long, to: Long, place: Int): Way {
            val gap = to - from
            val hours = gap / 3_600_000.0
            val out = maxOf(0L, goal.leastApartMillis - gap, gap - goal.mostApartMillis)
            return Way((this?.out ?: 0L) + out, (this?.squares ?: 0.0) + hours * hours, place, this)
        }
        val order = compareBy<Way>({ it.out }, { it.squares })
        fun skipsNone(from: Int, to: Int): Boolean = (from + 1 until to).none { at[it] in fixed }
        var ways: List<Way?> = at.indices.map { i -> if (skipsNone(-1, i)) null.to(since, at[i], i) else null }
        var best: Way? = if (skipsNone(-1, at.size)) null.to(since, last, -1) else null
        var bestCount = 0
        for (count in 1..at.size) {
            val whole = ways.filterNotNull().filter { skipsNone(it.place, at.size) }.map { it.to(at[it.place], last, -1) }.minWithOrNull(order)
            val nearer = abs(done.size + count - goal.times) < abs(done.size + bestCount - goal.times)
            val soFar = best
            if (whole != null && (soFar == null || whole.out < soFar.out || whole.out == soFar.out && nearer)) { best = whole; bestCount = count }
            ways = at.indices.map { i -> ways.take(i).filterNotNull().filter { skipsNone(it.place, i) }.map { it.to(at[it.place], at[i], i) }.minWithOrNull(order) }
        }
        return generateSequence(best?.before) { it.before }.map { at[it.place] }.toList().asReversed()
    }

    /** Whether the user removed the sets from where one that begins at [atMillis] would be ("x -> no B"). */
    private fun refused(state: SchedulerState, atMillis: Long): Boolean =
        state.panels.any { it.startEpochMillis < atMillis + LENGTH_MILLIS && atMillis < it.endEpochMillis && PeriodKinds.refusedPeriodOf(it.restrictiveKind) == PeriodKinds.SQUEEZE_BLINKS }

    /** [eyes] with the holes too short for a set filled. */
    private fun joined(eyes: List<TaskTimeRange>): List<TaskTimeRange> {
        val out = ArrayList<TaskTimeRange>()
        for (e in SchedulerDomain.mergeOccupied(eyes)) {
            val before = out.lastOrNull()
            if (before != null && e.startEpochMillis - before.endEpochMillis < LENGTH_MILLIS) out[out.size - 1] = TaskTimeRange(before.startEpochMillis, e.endEpochMillis)
            else out += e
        }
        return out
    }

    /** The first a task that needs the eyes was at from [dayStart] on, behind the line. */
    private fun firstEyesBehind(state: SchedulerState, dayStart: Long, nowMillis: Long): Long {
        val named = TreeConstraints.tasksInPeriods(state)
        var first = Long.MAX_VALUE
        fun see(start: Long, end: Long) { if (end > dayStart && start < nowMillis) first = minOf(first, maxOf(start, dayStart)) }
        for (task in state.tasks.values) if (task.record.isNotEmpty() && (named[task.id] ?: task).onScreen) for (r in task.record) see(r.startEpochMillis, r.endEpochMillis)
        for (p in state.panels) {
            val id = p.taskId ?: continue
            if (!p.chore && (named[id] ?: state.tasks[id])?.onScreen != false) see(p.startEpochMillis, p.endEpochMillis)
        }
        return first
    }

    private const val NIGHT_BEHIND_MILLIS: Long = 36 * 60 * 60_000L
}
