package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.InstantSchedule
import org.example.project.scheduler.domain.PlanBlock
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.PlanWindow
import org.example.project.scheduler.domain.PlanWindowGoal
import org.example.project.scheduler.domain.ScheduleOptimizer
import org.example.project.scheduler.domain.ScoreModel
import org.example.project.scheduler.domain.WindowGoals
import org.example.project.scheduler.model.TaskId

/**
 * User 2026-12-31 (*"Extend them"*): the goals of the form of the eye breaks', about any task ([WindowGoals]), kept by both schedulers — judged on
 * random accounts by the sentence itself, read minute by minute on the wall clock with none of the code that keeps it.
 */
class WindowGoalsInTheSearchTest {
    private val min = 60_000L
    private val hour = 60 * min

    private class Case(
        val tasks: List<PlanTask>, val windows: List<PlanWindow>, val blocks: List<PlanBlock>, val past: List<PlanBlock>,
        val goals: List<WindowGoals.Goal>, val now: Long, val until: Long,
    )

    private fun ids(names: List<String>) = names.map { TaskId(it) }.toSet()

    private fun goalOf(g: WindowGoals.Goal) =
        PlanWindowGoal(ids(g.elements), g.from.takeIf { it.isNotEmpty() }?.let(::ids), g.lengthMillis, g.withinMillis, g.times)

    private fun model(c: Case) = ScoreModel(
        c.tasks, c.blocks, c.windows, c.now, c.until,
        windowGoals = c.goals.map { WindowGoals.at(goalOf(it), c.past, c.now) },
    )

    /** [runs] on the wall clock, the past before them. */
    private fun line(m: ScoreModel, c: Case, runs: List<ScheduleOptimizer.Run>): List<PlanBlock> =
        c.past + runs.filter { it.task >= 0 }.flatMap { r -> m.wallIntervals(r.fromU, r.toU).map { PlanBlock(m.tasks[r.task].id, it.startMillis, it.endMillis) } }

    private fun stretches(line: List<PlanBlock>, of: Set<TaskId>): List<LongRange> {
        val out = ArrayList<LongRange>()
        for ((k, b) in line.sortedBy { it.startMillis }.withIndex()) {
            if (b.taskId !in of) continue
            val before = line.sortedBy { it.startMillis }.getOrNull(k - 1)
            if (before?.taskId in of && b.startMillis - before!!.endMillis <= WindowGoals.SAME_STRETCH_MILLIS) out[out.size - 1] = out.last().first..b.endMillis
            else out += b.startMillis..b.endMillis
        }
        return out
    }

    /** The end of a window of [within] that begins at [s]: an hour or more with nothing on the line, or where no task may be, is no part of it. */
    private fun windowEnd(gaps: List<LongRange>, s: Long, within: Long): Long {
        var end = s + within
        for (g in gaps) if (g.first in s..end) end += g.last - g.first
        return end
    }

    /** The minutes [s] from now on that begin a window of [g] short of its stretches, though their places were free. */
    private fun wrong(c: Case, line: List<PlanBlock>, g: WindowGoals.Goal): List<Long> {
        val sorted = line.sortedBy { it.startMillis }
        val gaps = sorted.zipWithNext().mapNotNull { (a, b) -> (a.endMillis..b.startMillis).takeIf { it.last - it.first >= WindowGoals.LONG_GAP_MILLIS } }
        val had = stretches(sorted, ids(g.elements)).filter { it.last - it.first >= g.lengthMillis - 2 }
        val rooms = rooms(c, ids(g.elements))
        val out = ArrayList<Long>()
        val asks = if (g.from.isEmpty()) null else ids(g.from)
        val last = sorted.last().endMillis
        var s = c.now
        while (s < last) {
            val on = sorted.lastOrNull { it.startMillis <= s && s < it.endMillis }
            if (on != null && on.taskId !in ids(g.elements) && (asks == null || on.taskId in asks)) {
                val end = windowEnd(gaps, s, g.withinMillis)
                if (end > last - hour) break
                val got = had.count { it.first <= end + 1_000 && it.last >= s }
                // (free: whole stretches that far apart had a place, with none of the line's own blocks in it)
                if (got < g.times && couldHave(rooms, s, end, g)) out += s
            }
            s += min
        }
        return out
    }

    /** Where [members] may be from now on, on the wall. */
    private fun rooms(c: Case, members: Set<TaskId>): List<LongRange> {
        val out = ArrayList<LongRange>()
        var t = c.now
        while (t < c.until) {
            val block = c.blocks.firstOrNull { t >= it.startMillis && t < it.endMillis }
            val free = if (block != null) block.taskId in members
            else members.any { m -> c.windows.none { w -> t >= w.startMillis && t < (w.endMillis ?: Long.MAX_VALUE) && w.multiplierFor(m) <= 0.0 } }
            if (free) if (out.isNotEmpty() && out.last().last == t) out[out.size - 1] = out.last().first..t + min else out += t..t + min
            t += min
        }
        return out
    }

    private fun couldHave(rooms: List<LongRange>, s: Long, end: Long, g: WindowGoals.Goal): Boolean {
        // One stretch: any place that touches the window. Several: the window must be free from end to end.
        if (g.times == 1) return rooms.any { r -> r.last - r.first >= g.lengthMillis && maxOf(r.first, s - g.lengthMillis) <= minOf(r.last - g.lengthMillis, end) }
        return rooms.any { it.first <= s - g.withinMillis && it.last >= end + g.lengthMillis }
    }

    private fun random(r: Random, goals: Int, several: Boolean): Case {
        val n = r.nextInt(3, 7)
        val names = (0 until n).map { "T$it" }
        val weights = names.map { r.nextDouble(0.2, 1.0) }
        val tasks = names.mapIndexed { i, t -> PlanTask(TaskId(t), weights[i] / weights.sum(), r.nextLong(1, 10) * 10 * min) }
        val now = 100 * hour
        val until = now + 48 * hour
        val windows = ArrayList<PlanWindow>()
        for (d in 0..2) windows += PlanWindow(now + (d * 24L + 10) * hour, now + (d * 24L + 18) * hour, emptyMap(), defaultMultiplier = 0.0)
        repeat(r.nextInt(0, 4)) {
            val s = now + r.nextLong(0, 40 * 60) * min
            windows += PlanWindow(s, s + r.nextLong(5, 180) * min, mapOf(TaskId(names.random(r)) to 0.0), defaultMultiplier = 1.0)
        }
        val blocks = ArrayList<PlanBlock>()
        repeat(r.nextInt(0, 3)) {
            val s = now + r.nextLong(0, 9 * 60) * min + r.nextLong(0, 2) * 24 * hour
            val b = PlanBlock(TaskId(names.random(r)), s, s + r.nextLong(20, 90) * min)
            if (blocks.none { it.startMillis < b.endMillis && b.startMillis < it.endMillis } && s % (24 * hour) >= 0 && windows.take(3).none { it.startMillis < b.endMillis }) blocks += b
        }
        val past = ArrayList<PlanBlock>()
        var t = now - r.nextLong(0, 300) * min
        while (t < now) { val e = minOf(now, t + r.nextLong(5, 90) * min); past += PlanBlock(TaskId(names.random(r)), t, e); t = e }
        val asked = names.shuffled(r).take(goals)
        return Case(tasks, windows, blocks, past, asked.map { name ->
            var g: WindowGoals.Goal
            do {
                val times = if (several) r.nextInt(2, 4) else 1
                val from = if (r.nextInt(3) == 0) listOf(names.filter { it != name }.random(r)) else emptyList()
                g = WindowGoals.Goal(r.nextLong(6, 40) * 10 * min, from, times, r.nextLong(1, 6) * 5 * min, listOf(name), "")
            } while (WindowGoals.problemOf(g.withinMillis, g.times, g.lengthMillis) != null || WindowGoals.evenlyApart(g.withinMillis, g.times, g.lengthMillis) < 30 * min * goals)
            g
        }, now, until)
    }

    private class Tally { var goals = 0; val bad = ArrayList<String>() }

    private fun judged(cases: Int, goals: Int, several: Boolean, plan: (ScoreModel) -> List<ScheduleOptimizer.Run>): Tally {
        val out = Tally()
        for (seed in 0 until cases) {
            val c = random(Random(seed), goals, several)
            val m = model(c)
            val line = line(m, c, plan(m))
            for (g in c.goals) {
                out.goals++
                val w = wrong(c, line, g)
                if (w.isNotEmpty()) out.bad += "seed $seed: ${w.size} min wrong from ${(w.first() - c.now) / min}, ${WindowGoals.lineOf(g.withinMillis, g.from, g.times, g.lengthMillis, g.elements)}"
            }
        }
        println("$cases cases, $goals goals, several $several: ${out.bad.size} of ${out.goals} wrong\n" + out.bad.take(12).joinToString("\n"))
        return out
    }

    private val big = { m: ScoreModel -> ScheduleOptimizer(m).plan(m.cursor(), m.uEnd, alternatives = false).runs }
    private val instant = { m: ScoreModel -> InstantSchedule(m).plan(m.cursor(), m.uEnd) }

    @Test
    fun the_big_scheduler_keeps_one_goal() = assertEquals(emptyList(), judged(60, 1, false, big).bad)

    @Test
    fun the_instant_scheduler_keeps_one_goal() = assertEquals(emptyList(), judged(400, 1, false, instant).bad)

    @Test
    fun both_keep_several_stretches_a_window() {
        // (what the past left too far behind for its own windows is caught up at the cost of a few later minutes)
        assertTrue(judged(40, 1, true, big).bad.size <= 1)
        assertTrue(judged(300, 1, true, instant).bad.size <= 6)
    }

    @Test
    fun both_keep_two_goals_at_once() {
        assertEquals(emptyList(), judged(40, 2, false, big).bad)
        // Two that clash: the instant schedule looks one stretch ahead, and the big scheduler's replaces it.
        assertTrue(judged(300, 2, false, instant).bad.size <= 6)
    }

    @Test
    fun without_the_goal_it_is_not_kept() {
        var short = 0
        for (seed in 0 until 60) {
            val c = random(Random(seed), 1, false)
            val free = Case(c.tasks, c.windows, c.blocks, c.past, emptyList(), c.now, c.until)
            val m = model(free)
            if (wrong(c, line(m, c, instant(m)), c.goals.single()).isNotEmpty()) short++
        }
        assertTrue(short > 15, "the judge says nothing: $short of 60")
    }

    @Test
    fun it_costs_the_schedulers_little() {
        fun millis(plan: (ScoreModel) -> List<ScheduleOptimizer.Run>, goals: Boolean): Double {
            val cases = (0 until 20).map { random(Random(it), 2, false) }.map { if (goals) it else Case(it.tasks, it.windows, it.blocks, it.past, emptyList(), it.now, it.until) }
            var best = Double.MAX_VALUE
            repeat(4) {
                val t = System.nanoTime()
                for (c in cases) plan(model(c))
                best = minOf(best, (System.nanoTime() - t) / 1e6 / cases.size)
            }
            return best
        }
        val said = listOf("instant" to instant, "big" to big).map { (name, plan) -> Triple(name, millis(plan, false), millis(plan, true)) }
        println(said.joinToString("\n") { "${it.first}: ${it.second} ms without, ${it.third} ms with" })
        for ((name, without, with) in said) assertTrue(with < 5 * without + 5, "$name: $with ms with two goals, $without ms without")
    }

    /** 300 tasks, a week, a break of 20 s every 20 min and one of 5 min every hour, two goals. (The big one, 2026-12-31: 34 s without, 13 s with.) */
    @Test
    fun it_costs_little_on_a_large_account() {
        val r = Random(1)
        val weights = (0 until 300).map { r.nextDouble(0.01, 1.0) }
        val tasks = weights.mapIndexed { i, w -> PlanTask(TaskId("T$i"), w / weights.sum(), r.nextLong(1, 10) * 10 * min) }
        val now = 100 * hour
        val windows = (0 until 7 * 24 * 3).map { k ->
            val s = now + (k + 1) * 20 * min
            PlanWindow(s, s + if (k % 3 == 2) 5 * min else 20_000L, emptyMap(), defaultMultiplier = 0.0)
        } + (0 until 7).map { PlanWindow(now + (it * 24 + 14) * hour, now + (it * 24 + 22) * hour, emptyMap(), defaultMultiplier = 0.0) }
        val goals = listOf(PlanWindowGoal(setOf(TaskId("T1")), null, 10 * min, 3 * hour), PlanWindowGoal(setOf(TaskId("T2"), TaskId("T3")), null, 20 * min, 6 * hour, 2))
        fun millis(plan: (ScoreModel) -> List<ScheduleOptimizer.Run>, of: List<PlanWindowGoal>, times: Int): Double = (0 until times).minOf {
            val t = System.nanoTime()
            plan(ScoreModel(tasks, emptyList(), windows, now, now + 7 * 24 * hour, windowGoals = of))
            (System.nanoTime() - t) / 1e6
        }
        val quick = millis(instant, emptyList(), 6) to millis(instant, goals, 6)
        println("large: instant ${quick.first} ms without, ${quick.second} with")
        assertTrue(quick.second < 100.0 && quick.second < 4 * quick.first + 5, "the instant schedule: $quick")
    }
}
