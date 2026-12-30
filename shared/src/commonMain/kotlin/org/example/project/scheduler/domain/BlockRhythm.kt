package org.example.project.scheduler.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.example.project.scheduler.domain.ScheduleOptimizer.Run

/**
 * **A continuation fitted to the pre-placed blocks ahead**, for the score to judge beside the others ([ScheduleOptimizer.plan],
 * pass 2).
 *
 * The rule that lays one run after another from the line ([ScheduleOptimizer.windowPlan]) knows nothing of a block until it
 * reaches it: the run before the block is cut short there, or is of the block's own task. A window's error reads the same both
 * ways in time, so what goes best before a block is what the same rule lays going BACK from it ([backFrom]). Here the rhythm of the
 * line and the block's meet ([meeting]): some of the line's runs ([MOST_LEADS] at most), then the block's, every one of them a
 * little longer than by itself or, with one run more, a little shorter. The difference between the two rhythms, a run at most, is
 * shared by all the runs between them, where the improver, which moves one bound at a time, could not bring it.
 *
 * Of two equal tasks, one of them held anywhere ahead, this is the best schedule there is (`HeldBlockBestScheduleTest`).
 */
internal class BlockRhythm(
    private val model: ScoreModel,
    private val untilU: Double,
    /** What the window rule lays from a cursor to an instant, the blocks met included. */
    private val rule: (ScoreCursor, Double) -> List<Run>,
) {
    /** The continuation from [start]: every gap before a block filled the best of the ways that fit it. Empty where no block is ahead. */
    fun continuation(start: ScoreCursor): List<Run> {
        val c = start.copy()
        val runs = ArrayList<Run>()
        fun lay(run: Run) {
            runs += run
            model.serve(c, run.task, run.toU)
        }
        while (c.u < untilU - ScoreModel.EPS) {
            val blockU = if (model.fixedAt(c.u) >= 0) c.u else model.nextFixedStart(c.u)
            if (blockU >= untilU - ScoreModel.EPS) break
            val blockEnd = min(untilU, model.fixedEnd(blockU))
            if (blockU > c.u + ScoreModel.EPS) filled(c, blockU, blockEnd).forEach(::lay)
            lay(Run(model.fixedAt(blockU), blockU, blockEnd, -1))
        }
        if (runs.isNotEmpty() && c.u < untilU - ScoreModel.EPS) runs += forward(c, untilU)
        return runs
    }

    /** What fills the gap from [c] to the block at [blockU] best: what the line's rule lays, cut there, or the rhythms met. */
    private fun filled(c: ScoreCursor, blockU: Double, blockEnd: Double): List<Run> {
        val natural = forward(c, blockU)
        val whole = natural.count { it.task >= 0 && it.toU < blockU - ScoreModel.EPS && it.toU - it.fromU >= model.minimum[it.task] - ScoreModel.EPS }
        val owner = model.fixedAt(blockU)
        // The block's own run starts before it where its task may be there: with the others, longer, or to its minimum.
        val held = blockEnd - blockU
        val own = if (owner >= 0 && reachBack(owner, blockU, c.u) < blockU - ScoreModel.EPS) max(model.minimum[owner], held) else 0.0
        val seen = min(untilU, blockEnd + SEEN_AFTER_MINIMUMS * max(model.minimum.max(), ScoreModel.MIN_WINDOW_MILLIS))
        var best = natural
        var least = costThrough(c, natural, blockEnd, seen)
        for (lead in 0..min(whole, MOST_LEADS)) {
            for ((longer, run) in setOf(true to own, false to 0.0, false to (if (own > held) own else 0.0))) {
                val way = meeting(c.u, natural.subList(0, lead), blockU, blockEnd, longer, run) ?: continue
                val cost = costThrough(c, way, blockEnd, seen)
                if (!Scores.better(cost, least)) continue
                best = way
                least = cost
            }
        }
        return best
    }

    /**
     * What [runs] cost from [c]: up to the end of the block after them, and then what the rule that goes on from there adds up to
     * [seen], as many times as the plan holds it. (A window ends after the block far more often than before it: judged up to [seen]
     * alone, what is before the block would be held against itself.)
     */
    private fun costThrough(c: ScoreCursor, runs: List<Run>, blockEnd: Double, seen: Double): DoubleArray {
        val t = c.copy()
        for (r in runs) model.serve(t, r.task, r.toU)
        model.serve(t, model.fixedAt(blockEnd - 1.0), blockEnd)
        model.settle(t)
        val here = model.scoreOf(t)
        if (seen <= blockEnd + ScoreModel.EPS) return here
        val times = (untilU - blockEnd) / (seen - blockEnd)
        val then = costOf(t, forward(t, seen))
        return DoubleArray(here.size) { if (then[it].isInfinite()) then[it] else here[it] + (then[it] - here[it]) * times }
    }

    private fun costOf(c: ScoreCursor, runs: List<Run>): DoubleArray {
        val t = c.copy()
        for (r in runs) model.serve(t, r.task, r.toU)
        model.settle(t)
        return model.scoreOf(t)
    }

    /**
     * The window rule from [c] to [toU]. Right after a block, the better of two: from the errors there are, and from a run of the
     * block's own alone, as if nothing had been before it — the rhythm of the block, which goes on as it came
     * ([backFrom]). From the errors there are, the rule wants them back where a schedule from scratch has them, and gives one
     * task two runs in a row to bring them there.
     */
    private fun forward(c: ScoreCursor, toU: Double): List<Run> {
        val going = rule(c, toU)
        val run = c.run
        if (run < 0 || c.u <= ScoreModel.EPS || model.fixedAt(c.u - 1.0) != run) return going
        val alone = model.cursor(max(0.0, c.u - max(model.minimum[run], ScoreModel.MIN_WINDOW_MILLIS)))
        model.serve(alone, run, c.u)
        val rhythm = rule(alone, toU)
        return if (Scores.better(costOf(c, rhythm), costOf(c, going))) rhythm else going
    }

    /**
     * [lead], then the runs laid back from the block, all as much [longer] than by themselves as it takes for them to meet, or
     * — one run more — shorter. [own] is the block's own run by itself, 0 where it is only the block; it is half as much longer as the
     * others, as the run after the block is as long as by itself. Null where they cannot meet: a run where its task may not be, or two
     * of one task side by side.
     */
    private fun meeting(fromU: Double, lead: List<Run>, blockU: Double, blockEnd: Double, longer: Boolean, own: Double): List<Run>? {
        val owner = model.fixedAt(blockU)
        val leads = lead.sumOf { it.toU - it.fromU }
        var stretch = 1.0
        var count = -1
        var back = emptyList<Back>()
        var ownU = blockU
        for (pass in 0..FIT_PASSES) {
            if (own > 0.0) ownU = min(blockU, blockEnd - own * (1.0 + stretch) / 2.0)
            val leadEnd = fromU + leads * stretch
            back = backFrom(owner, ownU, blockEnd, leadEnd, stretch, count)
            if (count < 0) count = if (longer) back.count { it.fromU >= leadEnd - ScoreModel.EPS } else back.size
            back = back.take(count)
            if (pass == FIT_PASSES) break
            val held = back.sumOf { it.held }
            val moving = leads + back.sumOf { it.toU - it.fromU - it.held } / stretch + own / 2.0
            if (moving <= ScoreModel.EPS) return null
            val next = ((if (own > 0.0) blockEnd - own / 2.0 else blockU) - fromU - held) / moving
            if (next < LEAST_STRETCH || next > MOST_STRETCH) return null
            val settled = abs(next - stretch) * moving <= ScoreModel.EPS
            stretch = next
            if (settled && pass > 0) break
        }
        val out = ArrayList<Run>()
        fun lay(task: Int, to: Double): Boolean {
            val from = out.lastOrNull()?.toU ?: fromU
            if (to <= from + ScoreModel.EPS) return true
            if (out.lastOrNull()?.task == task || !model.permitted(task, from) || model.runLimit(task, from) < to - ScoreModel.EPS) return false
            out += Run(task, from, to, -1)
            return true
        }
        var u = fromU
        for (r in lead) {
            u += (r.toU - r.fromU) * stretch
            if (!lay(r.task, min(u, blockU))) return null
        }
        for (b in back.asReversed()) if (!lay(b.task, b.toU)) return null
        if (!lay(owner, blockU)) return null
        return out.takeIf { it.isNotEmpty() && it.last().toU >= blockU - ScoreModel.EPS }
    }

    /** A run laid back from a block: how much of it is [held], as long as its place makes it whatever the stretch. */
    private class Back(val task: Int, val fromU: Double, val toU: Double, val held: Double)

    /**
     * The window rule going back from [toU], where the block's own run starts: the nearest run first, each for [stretch] times its
     * minimum, down to [fromU] or for [count] runs. As going forward, a run whose minimum is done is decided anew at every edge of the
     * environment. Time is counted in runs as long as by themselves — the block's as well, whatever its length —, so the order
     * is the same whatever the stretch.
     */
    private fun backFrom(owner: Int, toU: Double, blockEnd: Double, fromU: Double, stretch: Double, count: Int): List<Back> {
        val n = model.n
        val error = DoubleArray(n)
        val ranAt = IntArray(n) { -1 }
        fun pass(task: Int, a: Double, b: Double, by: Double) {
            for (i in 0 until n) error[i] -= model.targetOver(i, a, b) * by
            if (task < 0) return
            error[task] += (b - a) * by
            for (t in model.creditTargetsOf(task)) error[t] += model.creditRate(task, t) * (b - a) * by
        }
        fun wantedOf(task: Int) = max(model.minimumOf(task), ScoreModel.MIN_WINDOW_MILLIS)
        pass(owner, toU, blockEnd, wantedOf(owner) / (blockEnd - toU))
        if (owner >= 0) ranAt[owner] = 0
        val out = ArrayList<Back>()
        var v = toU
        var owed = 0.0
        var guard = 0
        while (v > fromU + ScoreModel.EPS && guard++ < MOST_RUNS) {
            val p = pieceBefore(v)
            if (p < 0 || model.pieceFixed[p] >= 0) break
            val last = out.lastOrNull()
            val task = if (owed > ScoreModel.EPS && last != null && model.pieceMult[p][last.task] > 0.0) last.task else behindMost(p, v, error, ranAt)
            if (last?.task != task && out.size == count) break
            if (last?.task != task || owed <= ScoreModel.EPS) owed = if (task < 0) Double.POSITIVE_INFINITY else stretch * wantedOf(task)
            // (the run that reaches [fromU] is whole: it is what the others are shortened for)
            val edge = model.pieceUStart[p].takeIf { it > fromU + ScoreModel.EPS } ?: Double.NEGATIVE_INFINITY
            val from = max(edge, v - owed)
            owed -= v - from
            val atEdge = from <= edge + ScoreModel.EPS
            pass(task, max(from, fromU), v, 1.0 / stretch)
            if (task >= 0) ranAt[task] = guard
            val end = if (last?.task == task) last.toU else v
            if (end > v) out.removeAt(out.lastIndex)
            // Its place makes it as long as it is where an edge ends it, its minimum done, or nobody else may run.
            out += Back(task, from, end, if (task < 0 || atEdge && owed <= ScoreModel.EPS) end - from else 0.0)
            v = from
        }
        return out
    }

    /** The task furthest behind at [v] going back, of those that may run in piece [p]: on a tie the one that ran the longest ago, then the last of the tie order. */
    private fun behindMost(p: Int, v: Double, error: DoubleArray, ranAt: IntArray): Int {
        val share = model.targetAt(max(model.pieceUStart[p], v - 1.0))
        var task = ScoreModel.IDLE
        var least = Double.POSITIVE_INFINITY
        for (j in model.n - 1 downTo 0) {
            if (model.pieceMult[p][j] <= 0.0) continue
            val key = (error[j] + 0.5 * model.minimum[j]) / max(share[j], LEAST_SHARE)
            val tie = if (task < 0) 0.0 else max(TIE_MILLIS, TIE * abs(least))
            if (task < 0 || key < least - tie || key <= least + tie && ranAt[j] < ranAt[task]) {
                task = j
                least = min(least, key)
            }
        }
        return task
    }

    /** The piece that ends at [v], or holds it. */
    private fun pieceBefore(v: Double): Int = model.pieceAt(v).let { p -> if (p >= 0 && v <= model.pieceUStart[p] + ScoreModel.EPS) p - 1 else p }

    /** How early a run of [task] that ends at [v] may start: −∞ where nothing stops it down to [fromU]. */
    private fun reachBack(task: Int, v: Double, fromU: Double): Double {
        var p = pieceBefore(v)
        var low = v
        while (p >= 0 && low > fromU + ScoreModel.EPS) {
            if (model.pieceFixed[p] >= 0 || model.pieceMult[p][task] <= 0.0) return low
            low = model.pieceUStart[p]
            p--
        }
        return Double.NEGATIVE_INFINITY
    }

    private companion object {
        /** How many of the line's own runs are tried before the block's. */
        const val MOST_LEADS = 4
        /** How far past a block a way to fill what is before it is judged, in longest minimums. */
        const val SEEN_AFTER_MINIMUMS = 4.0
        const val FIT_PASSES = 3
        const val LEAST_STRETCH = 0.05
        const val MOST_STRETCH = 4.0
        const val MOST_RUNS = 5_000
        const val LEAST_SHARE = 1e-3
        /** Two tasks this close, in milliseconds behind over their share, are level: the stretch alone puts more than nothing between them. */
        const val TIE_MILLIS = 1.0
        const val TIE = 1e-9
    }
}
