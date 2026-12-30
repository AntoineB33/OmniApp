package org.example.project.scheduler.domain

import kotlin.math.exp

/**
 * `docs/scheduler_score.md` § *Degradation* — **getting the whole continuation closer to the best score.**
 *
 * [ScheduleOptimizer.plan] builds a continuation one decision at a time, and every decision is judged over a short
 * window. A choice that is best for its window can still cost more over the continuation. This pass works on the
 * continuation as a whole and judges every change by the score of the WHOLE continuation — the number the
 * definition says is minimized — so it can only ever move the plan closer to the best score, never away from it.
 *
 * ### The moves
 * Over the free runs (a pre-placed run is never touched, but its task may run on into it, or out of it), in a fixed order:
 * 1. **shift** the boundary between two neighbouring runs — to where one of them reaches its minimum, or by a few
 *    set amounts, or all the way (which removes one of them);
 * 2. **swap** two neighbouring runs;
 * 3. **reassign** one run to another task that may run over all of it, or to nobody ([ScoreModel.IDLE]), and a run
 *    of nobody to a task.
 * A move that would put a task where it may not run is never tried. The first move that lowers the score is kept,
 * and the passes repeat until one of them changes nothing or [budget] moves have been scored.
 *
 * ### Why a move is cheap to score
 * A task's lag depends on its own service and its own target alone — and on the runs of every task whose set of tasks
 * serves it (`docs/scheduler_score.md` § *Sets of tasks*) — so the score splits into one term per task plus the
 * shortfalls. A move changes the service of the two tasks whose runs it moves AND of every task those two serve
 * through their sets ([affectedBy]), so exactly those terms (and the shortfalls, a sum over the runs) are recomputed;
 * every other task's term is reused. Re-scoring only the two moved tasks once let a move that took a task fulfilling
 * every other one off the calendar look like a gain (2026-10-03).
 *
 * Deterministic, and the budget is counted in scored moves, so every device reaches the same plan.
 */
internal class ScheduleImprover(
    private val model: ScoreModel,
    private val start: ScoreCursor,
    private val untilU: Double,
    /** PRD §13 / §7: the first run's task is decided by the caller and never changed here. */
    private val pinFirstTask: Boolean,
    private val budget: Int,
    /** Whether the fill this improves for is still wanted — see [SearchBudget.checkAbandoned]. */
    private val search: SearchBudget = SearchBudget.NONE,
) {
    private data class Seg(val task: Int, val from: Double, val to: Double, val fixed: Boolean) {
        val length: Double get() = to - from
    }

    /** How many moves were scored, and whether the passes stopped on their own (no move left that helps). */
    var scored: Int = 0
        private set
    var converged: Boolean = false
        private set

    fun improve(runs: List<ScheduleOptimizer.Run>): List<ScheduleOptimizer.Run> {
        var segs = runs.map { Seg(it.task, it.fromU, it.toU, fixed = model.fixedAt(it.fromU) >= 0) }
        if (segs.size < 2 && segs.none { !it.fixed }) return runs
        // Each task's term tier by tier ([Scores]): its lag's in the presence's, its goal's in the goal's.
        val taskCost = Array(model.n) { taskCost(segs, it) }
        var total = taskCost.fold(shortfalls(segs)) { acc, c -> Scores.plus(acc, c) }
        // § *Quantities by a date* comes before the score: a move that leaves a quantity shorter is never taken, and one
        // that brings it closer is, whatever it costs.
        fun deficitOf(s: List<Seg>) = model.quantityDeficit(start, s.map { Triple(it.task, it.from, it.to) }, untilU)
        var deficit = if (model.qCount > 0) deficitOf(segs) else 0.0

        fun tryMove(candidate: List<Seg>, affected: IntArray): Boolean {
            if (scored >= budget) return false
            // The improver is step-bounded, not time-bounded, so this is where it hears that the fill it is
            // polishing is one nobody is waiting for any more.
            if (scored % ABANDON_CHECK_MOVES == 0) search.checkAbandoned()
            // (a move of more than two tasks' runs costs as many terms more)
            scored += maxOf(1, affected.size / 2)
            val merged = coalesce(candidate)
            var next = shortfalls(merged)
            val fresh = arrayOfNulls<DoubleArray>(affected.size)
            for (i in 0 until model.n) {
                val a = affected.indexOf(i)
                if (a >= 0) {
                    val c = taskCost(merged, i)
                    fresh[a] = c
                    for (t in next.indices) next[t] += c[t]
                } else {
                    val c = taskCost[i]
                    for (t in next.indices) next[t] += c[t]
                }
            }
            val nextDeficit = if (model.qCount > 0) deficitOf(merged) else 0.0
            if (nextDeficit > deficit + ScoreModel.EPS) return false
            if (nextDeficit >= deficit - DEFICIT_TIE_MILLIS && !Scores.better(next, total)) return false
            deficit = nextDeficit
            for ((a, i) in affected.withIndex()) if (i >= 0) taskCost[i] = fresh[a]!!
            total = next
            segs = merged
            return true
        }

        while (scored < budget) {
            var changed = false
            var k = 0
            while (k < segs.size - 1 && scored < budget) {
                val a = segs[k]
                val b = segs[k + 1]
                if ((a.fixed && b.fixed) || a.task == b.task) {
                    k++
                    continue
                }
                val firstLocked = pinFirstTask && k == 0
                val affected = affectedBy(a.task, b.task)
                if (a.fixed || b.fixed) {
                    if (besideFixed(segs, k, firstLocked).any { tryMove(it, affected) }) changed = true else k++
                    continue
                }
                val moved = shiftMoves(segs, k, firstLocked).any { tryMove(it, affected) } ||
                    (!firstLocked && swap(segs, k)?.let { tryMove(it, affected) } == true)
                if (moved) changed = true else k++
            }
            for (k2 in segs.indices) {
                if (scored >= budget) break
                val s = segs.getOrNull(k2) ?: break
                if (s.fixed || (pinFirstTask && k2 == 0)) continue
                for (j in (0 until model.n) + ScoreModel.IDLE) {
                    if (j == s.task || model.runLimit(j, s.from) < s.to - ScoreModel.EPS || !model.permitted(j, s.from)) continue
                    val candidate = segs.toMutableList().also { it[k2] = s.copy(task = j) }
                    if (tryMove(candidate, affectedBy(s.task, j))) {
                        changed = true
                        break
                    }
                }
            }
            // Only then, where nothing else helps: it moves many tasks' runs at once.
            if (!changed) {
                changed = segs.indices.any { k -> k > 0 && segs[k - 1].fixed && !segs[k].fixed && movedAlong(segs, k).any { tryMove(it, affectedIn(segs, k)) } }
            }
            if (!changed) {
                converged = scored < budget
                break
            }
        }
        return segs.map { ScheduleOptimizer.Run(it.task, it.from, it.to, -1) }
    }

    /** The boundary between free runs [k] and `k+1` moved to every position worth trying. */
    private fun shiftMoves(segs: List<Seg>, k: Int, firstLocked: Boolean): Sequence<List<Seg>> = sequence {
        val a = segs[k]
        val b = segs[k + 1]
        val boundary = a.to
        val positions = LinkedHashSet<Double>()
        positions += a.from + model.minimumOf(a.task)
        positions += b.to - model.minimumOf(b.task)
        for (step in SHIFT_STEPS_MILLIS) {
            positions += boundary - step
            positions += boundary + step
        }
        if (!firstLocked) positions += a.from
        positions += b.to
        for (p in positions) {
            if (p < a.from - ScoreModel.EPS || p > b.to + ScoreModel.EPS || kotlin.math.abs(p - boundary) <= ScoreModel.EPS) continue
            if (firstLocked && p <= a.from + ScoreModel.EPS) continue
            if (p > boundary && model.runLimit(a.task, boundary) < p - ScoreModel.EPS) continue
            if (p < boundary && model.runLimit(b.task, p) < boundary - ScoreModel.EPS) continue
            val out = segs.toMutableList()
            out[k] = a.copy(to = p)
            out[k + 1] = b.copy(from = p)
            yield(out)
        }
    }

    /**
     * One of the runs [k] and `k+1` is pre-placed: its task takes the end of the free one beside it, so the block's own
     * panel starts before the block, or goes on after it, wherever the score wants it (`HeldBlockBestScheduleTest`).
     */
    private fun besideFixed(segs: List<Seg>, k: Int, firstLocked: Boolean): Sequence<List<Seg>> = sequence {
        val a = segs[k]
        val b = segs[k + 1]
        val block = if (a.fixed) a else b
        val free = if (a.fixed) b else a
        if (block.task < 0 || free.task < 0) return@sequence
        val before = b.fixed
        val taken = LinkedHashSet<Double>()
        taken += free.length - model.minimumOf(free.task)
        for (step in SHIFT_STEPS_MILLIS) taken += step
        if (!(before && firstLocked)) taken += free.length
        for (d in taken) {
            if (d <= ScoreModel.EPS || d > free.length + ScoreModel.EPS || (before && firstLocked && d >= free.length - ScoreModel.EPS)) continue
            val from = if (before) free.to - d else free.from
            val to = from + d
            if (!model.permitted(block.task, from) || model.runLimit(block.task, from) < to - ScoreModel.EPS) continue
            val out = segs.toMutableList()
            val given = Seg(block.task, from, to, false)
            if (before) {
                out[k] = free.copy(to = from)
                out.add(k + 1, given)
            } else {
                out[k + 1] = free.copy(from = to)
                out.add(k + 1, given)
            }
            yield(out)
        }
    }

    /**
     * Run [k], the first after a block, longer by each step or shorter, and those after it moved along, to the next block or the
     * end: the one move that gives a run time without taking it from its neighbour.
     */
    private fun movedAlong(segs: List<Seg>, k: Int): Sequence<List<Seg>> = sequence {
        val end = lastBeforeFixed(segs, k)
        if (end == k) return@sequence
        for (step in SHIFT_STEPS_MILLIS) for (d in doubleArrayOf(step, -step)) {
            if (segs[k].length + d <= ScoreModel.EPS) continue
            val out = ArrayList<Seg>(segs.size)
            out.addAll(segs.subList(0, k))
            var from = segs[k].from
            for (i in k..end) {
                val to = if (i == end) segs[end].to else minOf(segs[i].to + d, segs[end].to)
                if (to <= from + ScoreModel.EPS) break
                out += Seg(segs[i].task, from, to, false)
                from = to
            }
            if ((k until out.size).any { !model.permitted(out[it].task, out[it].from) || model.runLimit(out[it].task, out[it].from) < out[it].to - ScoreModel.EPS }) continue
            out.addAll(segs.subList(end + 1, segs.size))
            yield(out)
        }
    }

    private fun lastBeforeFixed(segs: List<Seg>, k: Int): Int {
        var end = k
        while (end + 1 < segs.size && !segs[end + 1].fixed) end++
        return end
    }

    /** The tasks whose term [movedAlong] changes. */
    private fun affectedIn(segs: List<Seg>, k: Int): IntArray =
        (k..lastBeforeFixed(segs, k)).map { segs[it].task }.distinct().flatMap { listOf(it) + model.creditTargetsOf(it).toList() }.distinct().toIntArray()

    /** Runs [k] and `k+1` exchanged, each keeping its own length; null where either may not run in its new place. */
    private fun swap(segs: List<Seg>, k: Int): List<Seg>? {
        val a = segs[k]
        val b = segs[k + 1]
        val mid = a.from + b.length
        if (!model.permitted(b.task, a.from) || model.runLimit(b.task, a.from) < mid - ScoreModel.EPS) return null
        if (!model.permitted(a.task, mid) || model.runLimit(a.task, mid) < b.to - ScoreModel.EPS) return null
        val out = segs.toMutableList()
        out[k] = Seg(b.task, a.from, mid, false)
        out[k + 1] = Seg(a.task, mid, b.to, false)
        return out
    }

    private fun coalesce(segs: List<Seg>): List<Seg> {
        val out = ArrayList<Seg>(segs.size)
        for (s in segs) {
            if (s.length <= ScoreModel.EPS) continue
            val last = out.lastOrNull()
            if (last != null && !last.fixed && !s.fixed && last.task == s.task) out[out.size - 1] = last.copy(to = s.to)
            else out += s
        }
        return out
    }

    /** The tasks whose term a move of [a]'s and [b]'s runs changes: the two, and every task either serves through its set. */
    private fun affectedBy(a: Int, b: Int): IntArray =
        if (!model.hasCredits) intArrayOf(a, b)
        else (listOf(a, b) + model.creditTargetsOf(a).toList() + model.creditTargetsOf(b).toList()).distinct().toIntArray()

    /** Task [i]'s criterion-1 term over the continuation, from the start's lag — its own runs and the runs that serve it. */
    private fun taskCost(segs: List<Seg>, i: Int): DoubleArray {
        val c = ScoreCursor(start.lag.copyOf(), start.lagU.copyOf(), start.u, start.run, start.runLen, 0.0, start.originU, tiers = DoubleArray(start.tiers.size), windowsU = start.windowsU, m1 = start.m1.copyOf(), m2 = start.m2.copyOf())
        for (s in segs) {
            if (s.task == i) {
                model.advance(c, i, s.from, served = false)
                model.advance(c, i, s.to, served = true)
            } else {
                // § *Sets of tasks*: a run of a task whose set holds [i] serves it too, at its rate.
                val rate = model.creditRate(s.task, i)
                if (rate <= 0.0) continue
                model.advance(c, i, s.from, served = false)
                model.advance(c, i, s.to, served = false, credit = rate, stopsAtShare = model.creditStopsAtShare(s.task))
            }
        }
        model.advance(c, i, untilU, served = false)
        return model.scoreOf(c)
    }

    /**
     * Criterion 2 over the continuation: every panel that ends inside it — the run in progress at the start included
     * when the first run is somebody else's — charged where it ends. The panel still open at [untilU] is not charged,
     * exactly as [ScoreModel.serve] leaves it.
     */
    private fun shortfalls(segs: List<Seg>): DoubleArray {
        var acc = 0.0
        var run = start.run
        var runLen = start.runLen
        var u = start.u
        for (s in segs) {
            if (s.task != run) {
                acc += charge(run, runLen, u)
                run = s.task
                runLen = 0.0
            }
            runLen += s.length
            u = s.to
        }
        // Criterion 2 in its own tier ([ScoreModel.minimumTier]).
        return DoubleArray(model.tierCount).also { it[model.minimumTier] = acc }
    }

    private fun charge(run: Int, runLen: Double, atU: Double): Double {
        if (run < 0) return 0.0
        val s = model.minimum[run] - runLen
        if (s <= ScoreModel.EPS) return 0.0
        return model.shortfallAt(run, s, start)
    }

    private companion object {
        val SHIFT_STEPS_MILLIS = doubleArrayOf(60_000.0, 5 * 60_000.0, 15 * 60_000.0, 30 * 60_000.0)

        /** Moves between two askings of [SearchBudget.checkAbandoned] — the optimizer's own cadence. */
        const val ABANDON_CHECK_MOVES = 64

        /** Two shortfalls of a quantity within one second are equal (`docs/scheduler_score.md` § *The score*). */
        const val DEFICIT_TIE_MILLIS = 1_000.0
    }
}
