package org.example.project.scheduler.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * `docs/scheduler/scheduler requirements.md` § *Anticipating changes*, its example: *"there are only tasks A and B, both with a
 * presence ratio target evolution of 50%, and a minimum time target evolution of 1h … a generated script that guarantees the
 * best possible schedule and doesn't call the schedulers as long as the user just keeps dragging the block."* — **the best schedule
 * of two equal tasks as a calculation from where the blocks, the "no A" and the chip are.** Nothing is searched: with two tasks
 * a schedule is an alternation, so all there is to find is how many runs there are between two things that are given, and
 * where each ends.
 *
 * It is `docs/scheduler_score.md`'s score over an endless time, from where the past joins it ([ScheduleFill.joinedAtLine]).
 * With `y` the time of A less the time of B, less what their targets ask of it, criterion 1 is `½∫y²` and criterion 2
 * `2w·s(2 + s)` a run short by `s`, a minimum being 1. Where the runs end is found by Newton's method on the bounds that are
 * free, the runs of exactly their minimum moving as one.
 */
internal object EqualTasks {

    /** The runs from [ScheduleFill.Input.startMillis] to its horizon, or null where it is not two equal tasks and nothing else. */
    fun plan(input: ScheduleFill.Input): List<ScheduleFill.Placement>? {
        val problem = problemOf(input) ?: return null
        val best = problem.best() ?: return null
        val unit = input.ruleState[0].minimumMillis.toDouble()
        val out = ArrayList<ScheduleFill.Placement>()
        fun lay(a: Boolean, from: Double, to: Double) {
            var at = input.startMillis + (from * unit).roundToLong()
            val end = min(input.startMillis + (to * unit).roundToLong(), input.horizonMillis)
            val id = input.ruleState[if (a) 0 else 1].id
            // (the blocks are there already)
            for (b in input.blocks.sortedBy { it.startMillis }) {
                if (b.endMillis <= at || b.startMillis >= end) continue
                if (b.startMillis > at) out += ScheduleFill.Placement(id, at, b.startMillis, null, emptyList())
                at = b.endMillis
            }
            if (end > at) out += ScheduleFill.Placement(id, at, end, null, emptyList())
        }
        var from = 0.0
        var a = best.firstIsA
        for (to in best.ends) {
            lay(a, from, to)
            from = to
            a = !a
        }
        val until = (input.horizonMillis - input.startMillis) / unit
        while (from < until) {
            lay(a, from, from + 1.0)
            from += 1.0
            a = !a
        }
        return out
    }

    private fun problemOf(input: ScheduleFill.Input): Problem? {
        val (a, b) = input.ruleState.takeIf { it.size == 2 } ?: return null
        if (abs(a.priority - b.priority) > 1e-9 * a.priority || a.priority <= 0.0 || a.minimumMillis != b.minimumMillis || a.minimumMillis < LEAST_MINIMUM_MILLIS) return null
        if (listOf(a, b).any { it.credits.isNotEmpty() || it.goalTier != null }) return null
        if (input.ruleStates != null || input.quantities.isNotEmpty() || input.windowGoals.isNotEmpty() || input.given.isNotEmpty() || input.minimumTierOffset != 0) return null
        if (input.forcedFirst != null || input.refusedFirst != null || input.minimumWeight <= 0.0) return null
        val now = input.startMillis
        val unit = a.minimumMillis.toDouble()
        val length = ScoreModel.compensationLength(2 * unit)
        val until = input.searchUntilMillis ?: input.horizonMillis
        val from = now - (REACH * length).toLong()

        // Who is kept out where, and whose the blocks are.
        val refused = listOf(ArrayList<Span>(), ArrayList<Span>())
        for (w in ScheduleFill.windowsFor(input.periods, input.ruleState, from, until)) {
            val end = w.endMillis ?: return null
            if (end <= from || w.startMillis >= until) continue
            val of = listOf(a, b).map { w.multiplierFor(it.id) }
            if (of.any { it != 0.0 && it != 1.0 }) return null
            for (i in 0..1) if (of[i] == 0.0) refused[i] += Span((w.startMillis - now) / unit, (end - now) / unit)
        }
        val (noA, noB) = refused.map(::joined)
        if (noA.any { x -> noB.any { it.from < x.to - EPS && x.from < it.to - EPS } }) return null
        val given = ArrayList<Given>()
        for (x in input.blocks) {
            if (x.endMillis <= now || x.startMillis >= until) continue
            val isA = when (x.taskId) { a.id -> true; b.id -> false; else -> return null }
            if (x.endMillis - x.startMillis > length || x.presence != 1.0) return null
            given += Given(isA, max(0.0, (x.startMillis - now) / unit), (x.endMillis - now) / unit)
        }
        for (x in noA) if (x.to > EPS) given += Given(false, max(0.0, x.from), x.to)
        for (x in noB) if (x.to > EPS) given += Given(true, max(0.0, x.from), x.to)
        given.sortBy { it.from }
        val stretches = ArrayList<Given>()
        for (g in given) {
            val last = stretches.lastOrNull()
            if (last == null || g.from > last.to + EPS || (g.isA != last.isA && g.from >= last.to - EPS)) stretches += g
            else if (g.isA == last.isA) stretches[stretches.size - 1] = Given(g.isA, last.from, max(last.to, g.to))
            else return null
        }

        // What the past left: the run the chip is in, and what the windows that reach back over the line hold.
        val (model, cursor) = ScheduleFill.joinedAtLine(input)
        val (ia, ib) = listOf(a, b).map { model.indexOf[it.id] ?: return null }
        val standing = when (cursor.run) { ia -> true; ib -> false; else -> null }
        fun behind(i: Int) = Behind(cursor.lag[i] / unit, cursor.m1[i] / (unit * unit), cursor.m2[i] / (unit * unit * unit))
        val age = (cursor.u - cursor.windowsU).takeIf { it.isFinite() && it > 0 } ?: 0.0
        return Problem(stretches, noA, noB, length / unit, standing, cursor.runLen / unit, 2.0 * input.minimumWeight, age / unit, behind(ia), behind(ib))
    }

    private fun joined(of: List<Span>): List<Span> {
        val out = ArrayList<Span>()
        for (s in of.sortedBy { it.from }) {
            val last = out.lastOrNull()
            if (last != null && s.from <= last.to + EPS) out[out.size - 1] = Span(last.from, max(last.to, s.to)) else out += s
        }
        return out
    }

    private class Span(val from: Double, val to: Double)

    /** What a task has been given over its target as the chip's windows began, and the integrals of it and of its square since. */
    private class Behind(val error: Double, val sum: Double, val squares: Double)

    /** A stretch only A ([isA]) or only B may be in. */
    private class Given(val isA: Boolean, val from: Double, val to: Double)

    /** Runs one after the other from the chip, A and B by turns, each to its end; past the last, one minimum each for ever. */
    private class Schedule(val firstIsA: Boolean, val ends: DoubleArray, val cost: Double)

    /** All in minimums, from the chip. */
    private class Problem(
        val given: List<Given>,
        private val noA: List<Span>,
        private val noB: List<Span>,
        /** How far the score pays a refusal back. */
        val length: Double,
        val standingIsA: Boolean?,
        /** How long the run the chip is in has lasted. */
        val stood: Double,
        /** What a run short by `s` costs: `weight·s(2 + s)`. */
        val weight: Double,
        /** How long the windows that reach back over the chip are, and what they hold of A and of B. */
        val age: Double,
        val behindA: Behind,
        val behindB: Behind,
    ) {
        private val tail = ceil(TAIL * length).toInt().coerceAtLeast(6)

        // ----- what the targets ask: their sum's integral, on a grid of short stretches -----------

        private val gridTo = (given.lastOrNull()?.to ?: 0.0) + tail * 1.5 + 4
        private val grid: DoubleArray
        /** What A's target is over B's, over each stretch of the grid. */
        private val drift: DoubleArray

        init {
            val edges = ArrayList<Double>()
            for (s in noA + noB) { edges += s.from; edges += s.to }
            val n = ceil(gridTo / STEP).toInt()
            grid = ((0..n).map { it * STEP } + edges.filter { it > 0.0 && it < n * STEP }).sorted().toDoubleArray()
            // What is owed to a task at `t` for where it was refused.
            fun owed(of: List<Span>, t: Double): Double {
                var sum = 0.0
                for (s in of) {
                    sum += if (t >= s.to) exp(-(t - s.to) / length) - exp(-(t - s.from) / length)
                    else if (t <= s.from) exp(-(s.from - t) / length) - exp(-(s.to - t) / length)
                    else return 0.0
                }
                return sum / 2
            }
            drift = DoubleArray(grid.size - 1) { k ->
                val t = (grid[k] + grid[k + 1]) / 2
                val a = owed(noA, t)
                val b = owed(noB, t)
                when {
                    noA.any { t > it.from && t < it.to } -> -1.0
                    noB.any { t > it.from && t < it.to } -> 1.0
                    a + b > 1.0 -> (a - b) / (a + b)
                    else -> a - b
                }
            }
        }

        /** What the targets go on asking of A over B from [t] to the end of time, [t] being past every refusal. */
        private fun owedAfter(t: Double): Double {
            fun of(spans: List<Span>) = spans.sumOf { exp(-(t - it.to) / length) - exp(-(t - it.from) / length) } * length / 2
            return of(noA) - of(noB)
        }

        // ----- one alternation ----------------------------------------------------------------------

        /** The runs `0..last`; run `i` ends between [lower] and [upper] of `i`. */
        private inner class Alternation(val firstIsA: Boolean, val lower: DoubleArray, val upper: DoubleArray, val ends: DoubleArray) {
            val n = ends.size
            fun sign(i: Int): Double = if ((i % 2 == 0) == firstIsA) 1.0 else -1.0
            private val before = if (standingIsA == firstIsA) stood else 0.0
            fun lengthOf(i: Int): Double = if (i == 0) ends[0] + before else ends[i] - ends[i - 1]

            /** `y` at each end, and its integral from the chip. */
            val y = DoubleArray(n)
            val sum = DoubleArray(n)
            var cost = 0.0
            /** The slope of what the windows over the chip cost ([pastCost]), as `y` at the chip goes up. */
            private var pastSlope = 0.0

            /**
             * What the past costs once the runs come back to their long-run mean: with `y` at the chip [at] over that mean, each task's
             * error is as much over its own, and so is the past from where it ended.
             */
            private fun pastCost(at: Double): Double {
                val a = behindA.error - at / 2
                val b = behindB.error + at / 2
                pastSlope = behindA.sum - behindB.sum - age * (a - b)
                return behindA.squares - 2 * a * behindA.sum + age * a * a + behindB.squares - 2 * b * behindB.sum + age * b * b
            }

            fun evaluate(): Double {
                // Forwards from an unknown start, which the last end fixes: half a minimum over after A, under after B, and what is
                // still to be paid back after it, for the runs of one minimum that follow to come to their mean.
                var at = 0.0
                var u = 0.0
                var s1 = 0.0
                var s2 = 0.0
                var k = 0
                for (i in 0 until n) {
                    val sign = sign(i)
                    while (at < ends[i]) {
                        while (k < drift.size - 1 && grid[k + 1] <= at) k++
                        val to = if (k < drift.size - 1) min(grid[k + 1], ends[i]) else ends[i]
                        val h = to - at
                        val rate = sign - drift[k]
                        s2 += h * (u * u + h * (u * rate + h * rate * rate / 3))
                        s1 += h * (u + h * rate / 2)
                        u += h * rate
                        at = to
                    }
                    y[i] = u
                    sum[i] = s1
                }
                val owed = owedAfter(at)
                val shift = sign(n - 1) / 2 + owed - u
                for (i in 0 until n) {
                    y[i] += shift
                    sum[i] += shift * ends[i]
                }
                cost = (s2 + 2 * shift * s1 + shift * shift * at) / 2 - at / 24
                for (i in 0 until n) cost += short(lengthOf(i))
                cost += pastCost(shift) + length * owed * owed / 4
                return cost
            }

            fun short(length: Double): Double = if (length >= 1.0 - EPS) 0.0 else (1.0 - length).let { weight * it * (2 + it) }

            /** What `y` before end [i] loses as that end goes on. */
            private fun turn(i: Int): Double = if (i == n - 1) sign(i) else 2 * sign(i)

            /** The slope of criterion 1 as end [i] goes on. */
            fun slope(i: Int): Double = -turn(i) * (sum[i] + pastSlope) + (if (i == n - 1) y[i] * y[i] / 2 - 1.0 / 24 else 0.0)

            fun bend(i: Int, j: Int): Double = turn(i) * turn(j) * (min(ends[i], ends[j]) + age) - (if (i == j) turn(i) * y[i] else 0.0)

            /** The slope of what run [i] is short by, as it gets longer ([up]) or shorter. */
            fun shortSlope(i: Int, up: Boolean): Double {
                val l = lengthOf(i)
                return if (l > 1.0 + EPS || (up && l > 1.0 - EPS)) 0.0 else -weight * 2 * (1 + (1 - l).coerceAtLeast(0.0))
            }

            fun isTied(i: Int): Boolean = i > 0 && abs(lengthOf(i) - 1.0) <= EPS

            /** How far [group] may go one way before a run of its two ends gets to its minimum, or an end where it may not be. */
            fun room(first: Int, last: Int, up: Boolean): Double {
                var most = Double.MAX_VALUE
                for (i in first..last) most = min(most, if (up) upper[i] - ends[i] else ends[i] - lower[i])
                fun longer(i: Int) { val l = lengthOf(i); if (l < 1.0 - EPS) most = min(most, 1.0 - l) }
                fun shorter(i: Int, own: Double) { val l = lengthOf(i); most = min(most, if (l > 1.0 + EPS) min(l - 1.0, own) else own) }
                if (up) longer(first) else shorter(first, if (first == 0) ends[0] else lengthOf(first))
                if (last < n - 1) { if (up) shorter(last + 1, lengthOf(last + 1)) else longer(last + 1) }
                return max(0.0, most)
            }
        }

        private fun settle(of: Alternation) {
            of.evaluate()
            var rounds = 0
            while (rounds++ < MOST_ROUNDS) {
                if (newton(of)) continue
                if (!release(of)) return
            }
        }

        /** One step of the ends that are free, those a minimum apart going together; false: none lowers the cost. */
        private fun newton(of: Alternation): Boolean {
            val n = of.n
            val groups = ArrayList<IntArray>()
            var i = 0
            while (i < n) {
                var j = i
                while (j + 1 < n && of.isTied(j + 1)) j++
                val stands = (i..j).any { of.upper[it] - of.ends[it] <= EPS || of.ends[it] - of.lower[it] <= EPS } || (i == 0 && abs(of.lengthOf(0) - 1.0) <= EPS)
                if (!stands) groups += intArrayOf(i, j)
                i = j + 1
            }
            val m = groups.size
            if (m == 0) return false
            val g = DoubleArray(m)
            val h = Array(m) { DoubleArray(m) }
            // (the turns alternate, so of a group only the odd end counts at a distance)
            for (p in 0 until m) {
                val (a, b) = groups[p]
                for (x in a..b) g[p] += of.slope(x)
                g[p] += of.shortSlope(a, up = true)
                if (b < n - 1) g[p] -= of.shortSlope(b + 1, up = false)
                for (q in 0..p) {
                    val (c, d) = groups[q]
                    var s = 0.0
                    for (x in a..b) for (z in c..d) s += of.bend(x, z)
                    h[p][q] = s
                    h[q][p] = s
                }
                if (of.lengthOf(a) < 1.0) {
                    h[p][p] += 2 * weight
                    if (p > 0 && groups[p - 1][1] == a - 1) { h[p][p - 1] -= 2 * weight; h[p - 1][p] -= 2 * weight }
                }
                if (b < n - 1 && of.lengthOf(b + 1) < 1.0) h[p][p] += 2 * weight
            }
            if (g.all { abs(it) < FLAT }) return false
            val step = solved(h, g) ?: DoubleArray(m) { -g[it] / max(1.0, h[it][it]) }
            val moves = DoubleArray(n)
            for (p in 0 until m) for (x in groups[p][0]..groups[p][1]) moves[x] = step[p]
            // As far as the first end that may go no further, or the first run that comes to its minimum.
            var part = 1.0
            for (x in 0 until n) {
                if (moves[x] > 0) part = min(part, (of.upper[x] - of.ends[x]) / moves[x])
                if (moves[x] < 0) part = min(part, (of.ends[x] - of.lower[x]) / -moves[x])
                val by = moves[x] - if (x == 0) 0.0 else moves[x - 1]
                val l = of.lengthOf(x)
                if (by < 0 && l > 1.0 + EPS) part = min(part, (l - 1.0) / -by)
                if (by < 0 && l < 1.0 - EPS) part = min(part, (if (x == 0) of.ends[0] else l) / -by)
                if (by > 0 && l < 1.0 - EPS) part = min(part, (1.0 - l) / by)
            }
            if (part <= 0.0) return false
            val was = of.ends.copyOf()
            val cost = of.cost
            var tries = 0
            while (tries++ < 12) {
                for (p in 0 until m) for (x in groups[p][0]..groups[p][1]) of.ends[x] = was[x] + part * moves[x]
                if (of.evaluate() < cost - GAIN) return true
                part /= 2
            }
            was.copyInto(of.ends)
            of.evaluate()
            return false
        }

        /** The ends in a row that lower the cost the fastest by going one way together, taken as far as it does; false: none does. */
        private fun release(of: Alternation): Boolean {
            val n = of.n
            val slope = DoubleArray(n) { of.slope(it) }
            var best = -FLAT
            var move: Triple<Int, Int, Boolean>? = null
            for (up in listOf(true, false)) for (first in 0 until n) {
                var s = if (up) of.shortSlope(first, up = true) else -of.shortSlope(first, up = false)
                for (last in first until n) {
                    if ((if (up) of.upper[last] - of.ends[last] else of.ends[last] - of.lower[last]) <= EPS) break
                    s += if (up) slope[last] else -slope[last]
                    val whole = s + if (last == n - 1) 0.0 else if (up) -of.shortSlope(last + 1, up = false) else of.shortSlope(last + 1, up = true)
                    if (whole < best) { best = whole; move = Triple(first, last, up) }
                }
            }
            val (first, last, up) = move ?: return false
            var bend = 0.0
            for (x in first..last) for (z in first..last) bend += of.bend(x, z)
            val room = of.room(first, last, up)
            var by = if (bend > 1e-6) min(room, -best / bend) else min(room, 0.1)
            val was = of.ends.copyOf()
            val cost = of.cost
            var tries = 0
            while (tries++ < 20 && by > EPS) {
                for (x in first..last) of.ends[x] = was[x] + if (up) by else -by
                if (of.evaluate() < cost - GAIN) return true
                by /= 2
            }
            was.copyInto(of.ends)
            of.evaluate()
            return false
        }

        // ----- how many runs ------------------------------------------------------------------------

        /** [between] of `k`: how many runs on from the one the stretch `k - 1` is in the stretch `k` is (from the first run, for 0). */
        private fun alternation(between: IntArray, firstIsA: Boolean): Alternation {
            val runs = (if (given.isEmpty()) 0 else between.sum()) + 1 + tail
            val lower = DoubleArray(runs)
            val upper = DoubleArray(runs) { Double.MAX_VALUE }
            val ends = DoubleArray(runs)
            var run = 0
            var at = 0.0
            for ((k, g) in given.withIndex()) {
                val more = between[k]
                val room = g.from - at
                // The ends between the two, spread out: each run its minimum where there is the room.
                val spare = if (more == 0) 0.0 else max(0.0, room - (more - if (k == 0) 0 else 1))
                for (e in 0 until more) {
                    ends[run + e] =
                        if (k == 0) (e + 1) * room / more
                        else if (more == 1) at + room / 2
                        else at + spare / 2 + e * (room - spare) / (more - 1)
                    lower[run + e] = if (e == 0) at else 0.0
                    if (e == more - 1) upper[run + e] = g.from
                }
                run += more
                at = g.to
            }
            lower[run] = at
            ends[run] = max(at, (if (run == 0) 0.0 else ends[run - 1]) + 1.0)
            for (e in run + 1 until runs) ends[e] = ends[e - 1] + 1.0
            // (an end that may be anywhere is somewhere between its neighbours all the same)
            for (e in 1 until runs) if (lower[e] < lower[e - 1]) lower[e] = lower[e - 1]
            for (e in runs - 2 downTo 0) if (upper[e] > upper[e + 1]) upper[e] = upper[e + 1]
            return Alternation(firstIsA, lower, upper, ends)
        }

        private fun costed(between: IntArray, firstIsA: Boolean): Schedule? {
            val of = alternation(between, firstIsA)
            if (of.ends.indices.any { of.lengthOf(it) < 0.0 }) return null
            settle(of)
            // The run the chip was in, ended there.
            val cut = if (standingIsA != null && standingIsA != firstIsA) of.short(stood) else 0.0
            return Schedule(firstIsA, of.ends.copyOf(), of.cost + cut)
        }

        fun best(): Schedule? {
            if (given.isEmpty()) return listOfNotNull(costed(IntArray(0), true), costed(IntArray(0), false)).minByOrNull { it.cost }
            val between = IntArray(given.size)
            fun may(k: Int): Int = if (k == 0) 1 else 2
            fun roomOf(k: Int): Double = given[k].from - if (k == 0) 0.0 else given[k - 1].to
            for (k in given.indices) {
                val room = roomOf(k)
                between[k] =
                    if (k == 0) floor(room + EPS).toInt()
                    else {
                        val odd = if (given[k].isA != given[k - 1].isA) 1 else 0
                        // (`more` ends have `more - 1` whole runs between them)
                        odd + 2 * floor((room + 1 - odd) / 2 + EPS).toInt().coerceAtLeast(0)
                    }
            }
            if (between.sum() > MOST_RUNS) return null
            fun of(b: IntArray): Schedule? = costed(b, firstIsA = given[0].isA == (b[0] % 2 == 0))
            var best = of(between)
            /** One run (or two, where who comes next is given) more or less in [gaps], as long as that is better. */
            fun change(gaps: IntArray, by: IntArray): Boolean {
                var changed = false
                while (true) {
                    val to = between.copyOf()
                    for (i in gaps.indices) to[gaps[i]] += by[i]
                    if (gaps.any { to[it] < 0 || (roomOf(it) <= EPS && to[it] > 1) } || to.sum() > MOST_RUNS + 2) return changed
                    val other = of(to)
                    if (other == null || best?.let { other.cost >= it.cost - GAIN } == true) return changed
                    best = other
                    to.copyInto(between)
                    changed = true
                }
            }
            val ways = intArrayOf(-1, 1)
            var passes = 0
            while (passes++ < 4) {
                var better = false
                for (k in given.indices) for (way in ways) if (change(intArrayOf(k), intArrayOf(way * may(k)))) better = true
                // (one run less before the first may be worse, and two better: the chip's own run goes on up to it)
                for (way in ways) if (change(intArrayOf(0), intArrayOf(2 * way))) better = true
                // (what one gap gains the next one may pay for)
                if (!better) for (k in 0 until given.size - 1) for (way in ways) for (next in ways) {
                    if (change(intArrayOf(k, k + 1), intArrayOf(way * may(k), next * may(k + 1)))) better = true
                }
                if (!better) break
            }
            return best
        }
    }

    private const val EPS = 1e-7

    /** A slope this small is none. */
    private const val FLAT = 1e-6
    private const val GAIN = 1e-11
    private const val MOST_ROUNDS = 400

    /** How fine the targets' evolution is read, in minimums. */
    private const val STEP = 0.125

    /** How far a refusal is felt, and how far past the last thing given the runs are adjusted to it, in compensation lengths. */
    private const val REACH = 10.0
    private const val TAIL = 3.0

    /** More runs than this ahead of what is held, or shorter ones, are the schedulers' to plan. */
    private const val MOST_RUNS = 48
    private const val LEAST_MINIMUM_MILLIS = 10 * 60_000L

    /** `h·x = -g`, or null where `h` is not positive definite. */
    private fun solved(h: Array<DoubleArray>, g: DoubleArray): DoubleArray? {
        val n = g.size
        val l = Array(n) { DoubleArray(n) }
        for (i in 0 until n) for (j in 0..i) {
            var s = h[i][j]
            for (k in 0 until j) s -= l[i][k] * l[j][k]
            if (i == j) {
                if (s <= 1e-9) return null
                l[i][i] = kotlin.math.sqrt(s)
            } else l[i][j] = s / l[j][j]
        }
        val x = DoubleArray(n)
        for (i in 0 until n) {
            var s = -g[i]
            for (k in 0 until i) s -= l[i][k] * x[k]
            x[i] = s / l[i][i]
        }
        for (i in n - 1 downTo 0) {
            var s = x[i]
            for (k in i + 1 until n) s -= l[k][i] * x[k]
            x[i] = s / l[i][i]
        }
        return x
    }
}
