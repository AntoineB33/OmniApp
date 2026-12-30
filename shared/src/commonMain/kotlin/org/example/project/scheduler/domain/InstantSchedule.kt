package org.example.project.scheduler.domain

import kotlin.math.abs

/**
 * **the instant schedule**: what the calendar shows where the
 * scheduler's steps have not made the schedule definitive (the displayed part of the timeline past the front), and
 * the first 10 seconds of a run from scratch. It *"prevents displaying obviously wrong schedules"*: no rule broken, the
 * target ratios and the minimum lengths roughly kept, nobody left where a task may run — at once, with no search.
 *
 * **One policy, the score's own** (ported from line_manager's `Model.ruled` and `Instant._rolled`, 2026-11-11): the
 * base policy of the search ([ScheduleOptimizer]'s, the task most behind its target counted in its own minimum, for
 * what is left of its minimum), with what the instant schedule must never show:
 * - no panel of a pre-placed task's own task against either side of it, where another task may be there (the block
 *   the user placed would look longer than they made it);
 * - what is left before a pre-placed task, too short for any task's minimum, given to the panel before it rather than
 *   left as a sliver;
 * - a panel open at the start short of its minimum finished first;
 * - nobody never, where a task may run.
 *
 * **Rolled by parts, each read by the score from its own start** ([PART_MILLIS], with [LOOK_MILLIS] after it): the
 * score discounts what is ahead over `Θ`, so read once from the start of a long span it judges only its first hours.
 * On each part the policy is tried at [OFFSETS] (how early a task falls due: `(L + offset·M)/f`), and the one the
 * score puts lowest on the part and its look-ahead (closed by [ScoreModel.lowerBound]) is kept; the next part is
 * read on the cursor the kept one left. Where a pre-placed task is in sight of the first part, which task opens is tried too
 * ([openings]): what fits before the block decides it, and the policy, reading the lags alone, does not see the block. Nothing here depends on time: the same model and cursor give the same runs.
 */
class InstantSchedule(val model: ScoreModel) {

    /**
     * The runs from [start] to [untilU] on [model]'s schedulable clock. [forcedFirst] / [refusedFirst] / [among]: what
     * the first run may be ([ScheduleOptimizer.firstOptions]).
     */
    fun plan(
        start: ScoreCursor,
        untilU: Double,
        forcedFirst: Int = -1,
        refusedFirst: Int = -1,
        among: Set<Int> = emptySet(),
    ): List<ScheduleOptimizer.Run> {
        val out = ArrayList<ScheduleOptimizer.Run>()
        val main = start.copy()
        var first = true
        var guard = 0
        while (main.u < untilU - ScoreModel.EPS && guard++ < MAX_PARTS) {
            val partEnd = minOf(untilU, main.u + PART_MILLIS)
            val lookEnd = minOf(model.uEnd, partEnd + LOOK_MILLIS)
            var best: List<ScheduleOptimizer.Run>? = null
            var bestCost: DoubleArray? = null
            // Every lag integrated to the part's start ONCE, here: each trial below rebases a copy, and a lag left lazy
            // on [main] was integrated again, from where its task was last served, by every trial of every part —
            // quadratic in the span (0.8 s for a week five days out on account 3, 2026-11-30). Cutting the integral
            // here never changes it ([ScoreModel.serve]).
            model.settle(main)
            val opening = if (first && forcedFirst < 0) bestOpening(main, refusedFirst, among) else forcedFirst
            for (offset in OFFSETS) {
                val trial = model.rebase(main)
                val runs = ruled(trial, maxOf(lookEnd, partEnd), offset, first, opening, refusedFirst, among)
                model.settle(trial)
                val cost = model.scoreWith(trial, model.lowerBound(trial, trial.u + TAIL_MILLIS))
                if (best == null || Scores.ORDER.compare(cost, bestCost!!) < 0) {
                    best = runs
                    bestCost = cost
                }
            }
            val chosen = best ?: break
            val before = main.u
            for (r in chosen) {
                if (r.fromU >= partEnd - ScoreModel.EPS) break
                val to = minOf(r.toU, partEnd)
                if (to <= main.u + ScoreModel.EPS) continue
                model.serve(main, r.task, to)
                out += ScheduleOptimizer.Run(r.task, r.fromU, to, -1)
            }
            if (main.u <= before + ScoreModel.EPS) break
            first = false
        }
        return ScheduleOptimizer.coalesce(out)
    }

    /**
     * The tasks worth trying first at [start] when a pre-placed task lies before [untilU]: that task's own, and the
     * [MAX_OPENINGS] most behind. None where no block is in sight, or the panel in progress has its minimum to finish.
     */
    private fun openings(start: ScoreCursor, untilU: Double, refusedFirst: Int, among: Set<Int>): List<Int> {
        val u = start.u
        if (model.fixedAt(u) >= 0) return emptyList()
        val block = model.nextFixedStart(u)
        if (block >= untilU - ScoreModel.EPS) return emptyList()
        if (start.run >= 0 && start.runLen < model.minimum[start.run] - ScoreModel.EPS) return emptyList()
        val allowed = ScheduleOptimizer.firstOptions(model.candidatesAt(start), -1, refusedFirst, among).filter { it >= 0 }
        val owner = model.fixedAt(block + ScoreModel.EPS)
        val target = model.targetAt(u)
        val behind = allowed.sortedBy { (model.estimateLag(start, it, u) + REPAIR_OFFSET * model.minimum[it]) / maxOf(target[it], 1e-12) }
        return (listOf(owner).filter { it in allowed } + behind.take(MAX_OPENINGS)).distinct()
    }

    /**
     * Which of [openings] the score puts first; -1 (the policy's own choice) where none is to try. Each is judged by the
     * best it leads to over the next hours: the policy's continuation, improved by a few moves ([ScheduleImprover]). Judged
     * over those hours alone, with no closed tail: a tail counts the ratios' error far ahead and no shortfall, so an
     * opening cut short against the block looked cheap.
     */
    private fun bestOpening(start: ScoreCursor, refusedFirst: Int, among: Set<Int>): Int {
        val lookEnd = minOf(model.uEnd, start.u + PART_MILLIS + LOOK_MILLIS)
        val tried = openings(start, lookEnd, refusedFirst, among)
        if (tried.size < 2) return -1
        val from = model.rebase(start)
        fun scoreOf(runs: List<ScheduleOptimizer.Run>): DoubleArray {
            val c = from.copy()
            for (r in runs) model.serve(c, r.task, r.toU)
            model.settle(c)
            return model.scoreOf(c)
        }
        var best = -1
        var bestCost: DoubleArray? = null
        for (opening in tried) {
            val runs = OFFSETS.map { ruled(from.copy(), lookEnd, it, true, opening, refusedFirst, among) }.minWithOrNull { a, b -> Scores.ORDER.compare(scoreOf(a), scoreOf(b)) } ?: continue
            val cost = scoreOf(ScheduleImprover(model, from, lookEnd, pinFirstTask = true, OPENING_MOVES).improve(runs))
            if (Scores.better(cost, bestCost)) {
                best = opening
                bestCost = cost
            }
        }
        return best
    }

    /**
     * **The instantaneous scheduler: the script in force, repaired** (`docs/scheduler/scheduler requirements.md`, R86 as
     * the user wrote it 2026-12-11: *"As soon as $i_c$ has a schedule that is obviously wrong or doesn't satisfy
     * docs\scheduler\, the instantaneous scheduler starts. When it runs, it almost instantly publishes a generated script
     * … under 0.1s"*; R96: *"The fewest older elements are changed"*). [previous] — the runs the line was shown — laid as
     * they are wherever they are still legal (the task permitted there, no other task's pre-placed block entered: what
     * [ScoreModel.runLimit] stops at), and only what is left — a stretch a run may no longer hold, a gap where a task may
     * run — given by the [ruled] policy, as far as where [previous] holds again. With nothing to repair, it is [ruled]
     * from [start] to [untilU]. A run of [previous] to nobody ([ScoreModel.IDLE]) is a stretch the user left empty in the
     * script ([GeneratedScript.leftEmpty]): it stays empty ([ScoreModel.emptyLimit]).
     *
     * A gap of [previous] no longer than a break ([breakMillis]) is where one was that has moved: too short for a run of its own, it goes
     * to one of the two beside it, the one that has the less of its minimum (*"Reach the minimum time targets as much as possible."*).
     *
     * Cheap by construction: no past replayed (the caller hands a cursor at the repair's start, every lag at zero) and
     * nothing scored but which task opens a bare line with a pre-placed task in sight ([bestOpening]) — the offsets [plan] tries, each settled and scored per part, and the replay of every task's past
     * before them were most of an instant fill's cost (67–400 ms on a 336-task account, 2026-12-11). The big scheduler's
     * steps replace what it lays.
     */
    fun repair(
        start: ScoreCursor,
        previous: List<ScheduleOptimizer.Run>,
        untilU: Double,
        forcedFirst: Int = -1,
        refusedFirst: Int = -1,
        among: Set<Int> = emptySet(),
        breakMillis: Double = 0.0,
    ): List<ScheduleOptimizer.Run> {
        val cursor = start.copy()
        // The line's first run is the one [ScheduleOptimizer.firstOptions] allows (§7/§13, a restriction at the line): a run
        // of [previous] it does not allow is no run here, and [ruled] decides it.
        var decided = false
        fun mayBeNext(task: Int): Boolean = decided || task in ScheduleOptimizer.firstOptions(model.choicesAt(cursor.u), forcedFirst, refusedFirst, among)
        val out = ArrayList<ScheduleOptimizer.Run>()
        val sorted = previous.filter { it.toU > cursor.u + ScoreModel.EPS }.sortedBy { it.fromU }
        // How long the run of [previous] that begins with the [i]th goes on.
        fun lengthFrom(i: Int): Double {
            var k = i
            while (k + 1 < sorted.size && sorted[k + 1].task == sorted[i].task && sorted[k + 1].fromU <= sorted[k].toU + breakMillis) k++
            return sorted[k].toU - sorted[i].fromU
        }
        // What part of its minimum a run of [task] of this length is short of.
        fun short(task: Int, length: Double): Double = if (model.minimum[task] <= 0.0) 0.0 else (1.0 - length / model.minimum[task]).coerceAtLeast(0.0)
        var idx = 0
        var guard = 0
        while (cursor.u < untilU - ScoreModel.EPS && guard++ < MAX_DECISIONS) {
            val u = cursor.u
            while (idx < sorted.size && sorted[idx].toU <= u + ScoreModel.EPS) idx++
            val r = sorted.getOrNull(idx)
            if (model.fixedAt(u) >= 0) decided = true
            val empty = r != null && r.task == ScoreModel.IDLE
            if (r != null && r.fromU <= u + ScoreModel.EPS && model.fixedAt(u) < 0 && (empty || model.permitted(r.task, u) && mayBeNext(r.task))) {
                val e = minOf(r.toU, untilU, if (empty) model.emptyLimit(cursor) else model.runLimit(r.task, cursor))
                if (e > u + ScoreModel.EPS) {
                    model.serve(cursor, r.task, e)
                    out += ScheduleOptimizer.Run(r.task, u, e, r.alternative)
                    decided = true
                    continue
                }
            }
            if (r != null && r.fromU > u + ScoreModel.EPS && model.fixedAt(u) < 0) {
                val end = minOf(r.fromU, model.nextFixedStart(u), untilU)
                if (end - u <= breakMillis) {
                    fun mayGoOver(task: Int) = task >= 0 && mayBeNext(task) && model.runLimit(task, cursor) >= end - ScoreModel.EPS
                    val before = cursor.run.takeIf(::mayGoOver)
                    val after = r.task.takeIf { end >= r.fromU - ScoreModel.EPS && mayGoOver(it) }
                    val next = if (before != null && (after == null || short(before, cursor.runLen) >= short(after, lengthFrom(idx)))) before else after
                    if (next != null) {
                        model.serve(cursor, next, end)
                        out += ScheduleOptimizer.Run(next, u, end, if (next == before) out.lastOrNull()?.alternative ?: -1 else r.alternative)
                        decided = true
                        continue
                    }
                }
            }
            // A gap of [previous], or a stretch its run may no longer hold: the policy, up to where [previous] may hold
            // again — its next run's start, or the next edge of the environment inside a run refused here.
            val resume =
                when {
                    r == null -> untilU
                    r.fromU > u + ScoreModel.EPS -> r.fromU
                    else -> minOf(r.toU, model.nextEdge(u))
                }
            val opening = if (!decided && forcedFirst < 0) bestOpening(cursor, refusedFirst, among) else forcedFirst
            out += ruled(cursor, minOf(untilU, maxOf(resume, u + ScoreModel.EPS)), REPAIR_OFFSET, !decided, opening, refusedFirst, among)
            decided = true
            if (cursor.u <= u + ScoreModel.EPS) break
        }
        return ScheduleOptimizer.coalesce(out)
    }

    /** The ruled base policy from [cursor] to [untilU] (see the class); the cursor is served as it goes. */
    private fun ruled(
        cursor: ScoreCursor,
        untilU: Double,
        offset: Double,
        firstPart: Boolean,
        forcedFirst: Int,
        refusedFirst: Int,
        among: Set<Int>,
    ): List<ScheduleOptimizer.Run> {
        val out = ArrayList<ScheduleOptimizer.Run>()
        val m = model
        val least = (0 until m.n).filter { m.share[it] > 0.0 }.minOfOrNull { m.minimum[it] } ?: ScoreModel.MIN_WINDOW_MILLIS
        var afterUser = false
        var firstRun = firstPart
        var guard = 0
        fun serve(task: Int, to: Double) {
            val from = cursor.u
            if (to <= from + ScoreModel.EPS) return
            m.serve(cursor, task, to)
            out += ScheduleOptimizer.Run(task, from, to, -1)
        }
        while (cursor.u < untilU - ScoreModel.EPS && guard++ < MAX_DECISIONS) {
            val u = cursor.u
            val fixed = m.fixedAt(u)
            if (fixed >= 0) { // (the user's: as it is)
                serve(fixed, minOf(untilU, m.fixedEnd(u)))
                afterUser = true
                firstRun = false
                continue
            }
            var cands = m.candidatesAt(cursor)
            if (cands.isEmpty()) {
                serve(ScoreModel.IDLE, minOf(untilU, m.nextEdge(u)))
                afterUser = false
                continue
            }
            if (firstRun) {
                cands = ScheduleOptimizer.firstOptions(cands, forcedFirst, refusedFirst, among).filter { it >= 0 }.ifEmpty { cands }
            }
            // the next block of the user's, and its task
            val uF = m.nextFixedStart(u).takeIf { it < m.uEnd - ScoreModel.EPS }
            val blockTask = uF?.let { m.fixedAt(it + ScoreModel.EPS) } ?: -1
            fun room(i: Int): Double {
                var e = m.runLimit(i, cursor)
                if (uF != null) e = minOf(e, uF)
                return minOf(e, untilU) - u
            }
            fun touches(i: Int): Boolean {
                if (afterUser && i == cursor.run) return true
                if (i == blockTask && uF != null && u + room(i) >= uF - ScoreModel.EPS) {
                    return uF - (u + minOf(m.minimum[i], room(i))) < least
                }
                return false
            }
            val pick = cands.filter { !touches(it) }.ifEmpty { cands }
            // a panel open at the start short of its minimum: finished first (the part before cut it at its end)
            val open = cursor.run
            if (!afterUser && open >= 0 && open in pick && cursor.runLen < m.minimum[open] - ScoreModel.EPS && room(open) > ScoreModel.EPS) {
                serve(open, u + minOf(m.minimum[open] - cursor.runLen, room(open)))
                firstRun = false
                continue
            }
            val target = m.targetAt(u)
            var best = -1
            var bestKey = Double.POSITIVE_INFINITY
            if (!m.hasGoals) {
                m.eachLag(cursor, pick, u) { j, lag ->
                    val key = (lag + offset * m.minimum[j]) / maxOf(target[j], 1e-12)
                    if (best < 0 || key < bestKey) {
                        best = j
                        bestKey = key
                    }
                }
            } else {
                // `goals: G₁ ≫ G₂` (`docs/scheduler/`): what serving j now does to the score, tier by tier, compared in
                // order ([Scores]). In its goal's own tier, a "less" goal pushes j away (by 1 and its goal lag), a "more"
                // one pulls it in; in the percentages' tier, j's goal lag joins its lag — the score's own terms, the
                // derivative of `L² + G²` in j.
                var bestVec: DoubleArray? = null
                for (j in pick) {
                    val vec = DoubleArray(m.tierCount)
                    val gt = m.goalTierOfTask(j)
                    val gLag = if (gt >= 0) m.estimateGoalLag(cursor, j, u) else 0.0
                    var lag = m.estimateLag(cursor, j, u) + offset * m.minimum[j]
                    if (gt == m.presenceTier) lag += gLag
                    else if (gt >= 0) vec[gt] = if (m.goalMaximizes(j)) -(1.0 + abs(gLag)) else 1.0 + maxOf(gLag, 0.0)
                    vec[m.presenceTier] = lag / maxOf(target[j], 1e-12)
                    if (bestVec == null || Scores.ORDER.compare(vec, bestVec) < 0) {
                        best = j
                        bestVec = vec
                    }
                }
            }
            val r = room(best)
            var h = minOf(maxOf(m.minimum[best], ScoreModel.MIN_WINDOW_MILLIS), r)
            if (uF != null && blockTask != best && u + r >= uF - ScoreModel.EPS && uF - (u + h) > ScoreModel.EPS && uF - (u + h) < least) {
                h = uF - u // (the rest before the block: this panel's)
            }
            if (h <= ScoreModel.EPS) h = if (r > ScoreModel.EPS) r else minOf(untilU, m.nextEdge(u)) - u
            serve(best, u + h)
            afterUser = false
            firstRun = false
        }
        return out
    }

    companion object {
        /** A part of the rolling pass, read by the score from its own start. */
        const val PART_MILLIS: Double = 2 * 3_600_000.0

        /** What a part is scored over past its end, before the closed tail. */
        const val LOOK_MILLIS: Double = 2 * 3_600_000.0

        /** How far past a trial the lags are closed by [ScoreModel.lowerBound]. */
        const val TAIL_MILLIS: Double = 7 * 24 * 3_600_000.0

        /** The phases the policy is tried at on each part (how early a task falls due). */
        val OFFSETS: DoubleArray = doubleArrayOf(0.25, 0.5, 0.75)

        /** The phase [repair] fills with: the middle of [OFFSETS], nothing scored. */
        const val REPAIR_OFFSET: Double = 0.5

        /** How many of the tasks most behind [openings] tries. */
        private const val MAX_OPENINGS: Int = 3

        /** The moves [bestOpening] polishes each opening's continuation with: a few hours hold a handful of runs. */
        private const val OPENING_MOVES: Int = 200

        private const val MAX_PARTS: Int = 1_000_000
        private const val MAX_DECISIONS: Int = 100_000
    }
}
