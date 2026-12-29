package org.example.project

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PlanBlock
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.PlanWindow
import org.example.project.scheduler.domain.ScheduleOptimizer
import org.example.project.scheduler.domain.ScoreModel
import org.example.project.scheduler.domain.SearchBudget
import org.example.project.scheduler.model.TaskId

/**
 * `docs/scheduler_score.md`: the score reproduces the requirements' own examples, and
 * the optimizer finds the continuation the score calls best.
 */
class ScheduleScoreTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN

    private fun task(name: String, priority: Double, minutes: Long) = PlanTask(TaskId(name), priority, minutes * MIN)

    private fun model(
        tasks: List<PlanTask>,
        hours: Long,
        blocks: List<PlanBlock> = emptyList(),
        windows: List<PlanWindow> = emptyList(),
    ) = ScoreModel(tasks, blocks, windows, 0L, hours * HOUR)

    /**
     * The steady score RATE of a cyclic pattern: repeated from zero lag for a warm-up, then measured over [periods]
     * more periods one minute at a time with the discount restarted every minute, so patterns of different
     * periods are compared on the same undiscounted footing. Returned per period of 2 hours.
     */
    private fun periodCost(m: ScoreModel, pattern: List<Pair<Int, Long>>, periods: Int): Double {
        val period = pattern.sumOf { it.second }
        var c = m.cursor()
        var u = 0.0
        repeat(periods) { for ((t, d) in pattern) { u += d * MIN; m.serve(c, t, u) } }
        var total = 0.0
        repeat(periods) {
            for ((t, d) in pattern) {
                repeat(d.toInt()) {
                    val fresh = m.rebase(c)
                    u += MIN
                    m.serve(fresh, t, u)
                    m.settle(fresh)
                    total += fresh.cost
                    c = fresh
                }
            }
        }
        return total / (periods * period) * 120
    }

    /** Consecutive runs of one task (split only where the alternative changes) as (task, whole minutes). */
    private fun merged(runs: List<ScheduleOptimizer.Run>): List<Pair<Int, Long>> {
        val out = ArrayList<Pair<Int, Double>>()
        for (r in runs) {
            val last = out.lastOrNull()
            if (last != null && last.first == r.task) out[out.size - 1] = r.task to last.second + (r.toU - r.fromU)
            else out += r.task to (r.toU - r.fromU)
        }
        return out.map { it.first to kotlin.math.round(it.second / MIN).toLong() }
    }

    @Test
    fun two_50_percent_tasks_alternate_at_their_minimum_not_at_an_hour() {
        val m = model(listOf(task("A", 0.5, 10), task("B", 0.5, 10)), 48)
        val ten = periodCost(m, listOf(0 to 10L, 1 to 10L), 30)
        val twenty = periodCost(m, listOf(0 to 20L, 1 to 20L), 15)
        val sixty = periodCost(m, listOf(0 to 60L, 1 to 60L), 5)
        val five = periodCost(m, listOf(0 to 5L, 1 to 5L), 60)
        assertTrue(ten < twenty, "10/10 ($ten) must beat 20/20 ($twenty)")
        assertTrue(twenty < sixty, "20/20 ($twenty) must beat 60/60 ($sixty)")
        assertTrue(ten < five, "10/10 ($ten) must beat 5/5 below the minimum ($five)")

        val plan = ScheduleOptimizer(m).plan(m.cursor(), 4.0 * HOUR)
        // With a lag remembered over hours (`ScoreModel.memory`, 2026-11-18), a cold start opens with one run that centers the lags' oscillation on zero — a quarter of the cost of a strict alternation from zero.
        val lengths = merged(plan.runs).drop(2).dropLast(1).map { it.second }
        assertTrue(lengths.all { it == 10L }, "the plan alternates every 10 min: $lengths")
    }

    @Test
    fun the_requirements_three_task_example_is_the_best_score() {
        val m = model(listOf(task("A", 1.0, 30), task("B", 1.0, 15), task("C", 1.0, 15)), 48)
        val expected = periodCost(m, listOf(0 to 30L, 1 to 15L, 2 to 15L, 1 to 15L, 2 to 15L), 20)
        val blocks = periodCost(m, listOf(0 to 30L, 1 to 30L, 2 to 30L), 20)
        val splitA = periodCost(m, listOf(0 to 15L, 1 to 15L, 2 to 15L), 40)
        val bc = periodCost(m, listOf(0 to 30L, 1 to 15L, 2 to 30L, 1 to 15L), 20)
        assertTrue(expected < blocks, "A30 B15 C15 B15 C15 ($expected) must beat A30 B30 C30 ($blocks)")
        assertTrue(expected < splitA, "… and splitting A below its minimum ($splitA)")
        assertTrue(expected < bc, "… and A30 B15 C30 B15 ($bc)")

        val plan = ScheduleOptimizer(m).plan(m.cursor(), 9.0 * HOUR)
        val seq = merged(plan.runs)
        // After the first A, the pattern repeats: A30 then B15 C15 B15 C15 (or C/B swapped).
        // With a lag remembered over hours (`ScoreModel.memory`, 2026-11-18), a cold start opens with one run that centers the lags' oscillation on zero — a quarter of the cost of a strict alternation from zero. Read from the SECOND A.
        val firstA = seq.withIndex().filter { it.value.first == 0 }.map { it.index }.getOrElse(1) { 0 }
        val steady = seq.drop(firstA).dropLast(5)
        for ((k, run) in steady.withIndex()) {
            if (run.first == 0) {
                assertEquals(30L, run.second, "A runs 30 min: $seq")
                val between = steady.drop(k + 1).take(4)
                if (between.size == 4) {
                    assertTrue(between.all { it.first != 0 && it.second == 15L }, "four 15-min B/C runs between two A: $seq")
                }
            }
        }
    }

    @Test
    fun every_instant_is_decided_and_resilience_zero_forbids() {
        // B may not run in [1h, 3h).
        val tasks = listOf(task("A", 0.5, 20), task("B", 0.5, 20))
        val w = PlanWindow(HOUR, 3 * HOUR, mapOf(TaskId("B") to 0.0))
        val m = model(tasks, 12, windows = listOf(w))
        val plan = ScheduleOptimizer(m).plan(m.cursor(), 6.0 * HOUR)
        var u = 0.0
        for (r in plan.runs) {
            // Every instant is a decision: a task, or nobody (an explicit run of [ScoreModel.IDLE]).
            assertEquals(u, r.fromU, 1e-3, "every instant of the continuation is decided")
            u = r.toU
            if (r.task == 1) assertTrue(r.toU <= HOUR + 1e-3 || r.fromU >= 3 * HOUR - 1e-3, "B inside its ban: $r")
        }
        assertEquals(6.0 * HOUR, u, 1e-3)
    }

    @Test
    fun nothing_is_left_to_nobody_where_leaving_it_cannot_score_lower() {
        // `docs/scheduler/scheduler requirements.md` requires no task anywhere, but criterion 1 asks for the percentages over
        // schedulable time, and they add up to 100 %: time left to nobody puts every task behind. With nothing
        // restricting anybody and no panel to cut short, it can only cost.
        for (tasks in listOf(listOf(task("A", 1.0, 30)), listOf(task("A", 0.5, 20), task("B", 0.5, 20)))) {
            val m = model(tasks, 12)
            val plan = ScheduleOptimizer(m).plan(m.cursor(), 6.0 * HOUR)
            assertTrue(plan.runs.none { it.task == ScoreModel.IDLE }, "no reason to leave time to nobody: ${plan.runs}")
        }
    }

    @Test
    fun a_sliver_before_a_pre_placed_task_goes_to_the_task_that_scores_lowest_and_never_to_nobody() {
        // Twelve minutes free, then an hour pre-placed for A. B there is a panel 18 minutes short of its minimum,
        // and A there only runs A's pre-placed hour longer. Left to nobody they would score lower than either since the
        // block counts towards A's share (2026-12-29), and that is no answer: where a task may run, one does (user rule
        // 2026-11-18, `docs/scheduler_score.md` § *Notation*).
        val tasks = listOf(task("A", 0.5, 30), task("B", 0.5, 30))
        val m = model(tasks, 6, blocks = listOf(PlanBlock(TaskId("A"), 12 * MIN, 72 * MIN)))
        val optimizer = ScheduleOptimizer(m)
        val plan = optimizer.plan(m.cursor(), 3.0 * HOUR, alternatives = false)
        val a = m.indexOf.getValue(TaskId("A"))
        val b = m.indexOf.getValue(TaskId("B"))
        val rest = plan.runs.filter { it.fromU >= 72.0 * MIN - 1e-3 }
        fun withHead(task: Int) = listOf(ScheduleOptimizer.Run(task, 0.0, 12.0 * MIN, -1), ScheduleOptimizer.Run(a, 12.0 * MIN, 72.0 * MIN, -1)) + rest
        val head = plan.runs.first()
        val chosen = optimizer.score(m.cursor(), plan.runs)
        assertTrue(!m.permitted(ScoreModel.IDLE, 0.0) && head.task != ScoreModel.IDLE, "nobody, where a task may run: $head")
        // Whichever has the first twelve minutes, it is the cheaper of the two over the same continuation.
        for (t in listOf(a, b)) {
            val other = optimizer.score(m.cursor(), withHead(t))
            assertTrue(chosen <= other * (1 + 1e-9), "head ${head.task} beats head $t")
        }
    }

    @Test
    fun a_run_left_to_nobody_would_score_worse_given_to_any_task() {
        // Wherever the plan leaves time to nobody, giving that run to any task that may run over it scores no lower.
        val tasks = listOf(task("T2", 3.0, 45), task("T1", 2.0, 30), task("T0", 1.0, 15))
        val windows = (0 until 8).map { k ->
            PlanWindow(k * 3 * HOUR + 2 * HOUR, k * 3 * HOUR + 2 * HOUR + 30 * MIN, mapOf(TaskId("T1") to 0.0, TaskId("T2") to 0.0))
        }
        val m = model(tasks, 24, blocks = listOf(PlanBlock(TaskId("T0"), 7 * HOUR, 8 * HOUR)), windows = windows)
        val optimizer = ScheduleOptimizer(m)
        val runs = optimizer.plan(m.cursor(), 24.0 * HOUR, alternatives = false).runs
        val cost = optimizer.score(m.cursor(), runs)
        for ((k, r) in runs.withIndex()) {
            if (r.task != ScoreModel.IDLE) continue
            for (j in 0 until m.n) {
                if (m.runLimit(j, r.fromU) < r.toU - 1e-3) continue
                val given = runs.toMutableList().also { it[k] = r.copy(task = j) }
                assertTrue(cost <= optimizer.score(m.cursor(), given) * (1 + 1e-9), "$r given to ${tasks[j].id} scores lower")
            }
        }
    }

    @Test
    fun a_stretch_nobody_may_run_in_is_invisible_to_the_score() {
        val tasks = listOf(task("A", 0.5, 30), task("B", 0.5, 30))
        val plain = model(tasks, 12)
        val gap = PlanWindow(HOUR, HOUR + 20_000, emptyMap(), defaultMultiplier = 0.0)
        val broken = model(tasks, 12, windows = listOf(gap))
        assertEquals(plain.uEnd - 20_000.0, broken.uEnd, 1e-6)
        val a = ScheduleOptimizer(plain).plan(plain.cursor(), 4.0 * HOUR, alternatives = false)
        val b = ScheduleOptimizer(broken).plan(broken.cursor(), 4.0 * HOUR, alternatives = false)
        assertEquals(a.runs.map { it.task }, b.runs.map { it.task })
        assertEquals(a.cost, b.cost, 1e-6 * abs(a.cost))
    }

    @Test
    fun compensation_decays_with_distance_and_is_bounded() {
        val tasks = listOf(task("A", 0.5, 30), task("B", 0.5, 30))
        fun targetAfter(banHours: Long, afterMinutes: Long): Double {
            val w = PlanWindow(10 * HOUR, (10 + banHours) * HOUR, mapOf(TaskId("B") to 0.0))
            val m = model(tasks, 60, windows = listOf(w))
            return m.targetAt(((10 + banHours) * HOUR + afterMinutes * MIN).toDouble())[1]
        }
        val near = targetAfter(24, 0)
        val far = targetAfter(24, 16 * 60)
        assertTrue(near > 0.6, "B is repaid right after its ban: $near")
        assertTrue(far < 0.51, "the repayment has decayed sixteen hours later: $far")
        // A ban twice as long (48h against 24h, both far longer than λ) buys almost no more at the edge.
        assertTrue(targetAfter(48, 0) - near < 0.02)
        // Before the ban, the influence reaches back too.
        val m = model(tasks, 60, windows = listOf(PlanWindow(10 * HOUR, 14 * HOUR, mapOf(TaskId("B") to 0.0))))
        assertTrue(m.targetAt((10 * HOUR - MIN).toDouble())[1] > 0.6)
        // A stretch that turns everybody away compensates nobody.
        val night = model(tasks, 60, windows = listOf(PlanWindow(10 * HOUR, 18 * HOUR, emptyMap(), defaultMultiplier = 0.0)))
        assertEquals(0.5, night.targetAt((10 * HOUR).toDouble())[1], 1e-9)
    }

    @Test
    fun a_longer_pre_placed_task_saturates_the_compensation_on_both_sides() {
        // a 48-hour pre-placed task
        // increases a deprived task's presence in the adjacent schedule, but not twice as much as a 24-hour one —
        // before the block as well as after it.
        val tasks = listOf(task("A", 0.5, 30), task("B", 0.5, 30))
        val start = 12 * HOUR
        val window = 12 * HOUR
        /** B's minutes in the [window] after (or before) a block of A lasting [blockHours] (0: no block), planned from before it. */
        fun presenceOfB(blockHours: Long, after: Boolean): Double {
            val end = start + blockHours * HOUR
            val blocks = if (blockHours > 0) listOf(PlanBlock(TaskId("A"), start, end)) else emptyList()
            val m = model(tasks, (end + window) / HOUR + 12, blocks = blocks)
            val from = m.uAt(if (after) end else start - window)
            val plan = ScheduleOptimizer(m).plan(m.cursor(), m.uEnd, alternatives = false)
            return plan.runs.filter { it.task == 1 }.sumOf { (minOf(it.toU, from + window) - maxOf(it.fromU, from)).coerceAtLeast(0.0) } / MIN
        }
        for (after in listOf(true, false)) {
            val side = if (after) "after" else "before"
            val none = presenceOfB(0, after)
            val day = presenceOfB(24, after)
            val twoDays = presenceOfB(48, after)
            assertTrue(day > none + 25, "B is compensated $side a 24h block: $day vs $none min")
            assertTrue(twoDays - none < 2 * (day - none), "48h ($twoDays) buys less than twice 24h ($day) $side")
        }
    }

    @Test
    fun the_exhaustive_search_certifies_the_best_continuation_on_a_small_case() {
        val tasks = listOf(task("A", 0.6, 20), task("B", 0.4, 20))
        val block = PlanBlock(TaskId("A"), 50 * MIN, 70 * MIN)
        val m = model(tasks, 6, blocks = listOf(block))
        val opt = ScheduleOptimizer(m, searchBudget = 2_000_000)
        val start = m.cursor()
        val until = 2.0 * HOUR
        val rolled = opt.plan(start, until, alternatives = false)
        val best = opt.certify(start, until)
        assertTrue(best.certified, "the search finishes on a case this small")
        assertTrue(best.cost <= rolled.cost * (1 + 1e-9), "certified ${best.cost} vs rollout ${rolled.cost}")
        assertEquals(best.cost, opt.score(start, best.runs), 1e-6 * best.cost)
        // The pre-placed block is kept.
        assertTrue(best.runs.any { it.task == 0 && it.fromU <= 50.0 * MIN + 1e-3 && it.toU >= 70.0 * MIN - 1e-3 })
    }

    @Test
    fun a_seed_that_scores_better_than_the_search_is_what_the_plan_returns() {
        // `docs/scheduler_score.md` § *Degradation*: the plan a re-plan replaces, or another device's plan for the
        // same rules, competes on the score — a re-plan never returns a continuation worse than one it was shown.
        val tasks = listOf(task("A", 0.6, 20), task("B", 0.4, 20))
        val m = model(tasks, 6, blocks = listOf(PlanBlock(TaskId("A"), 50 * MIN, 70 * MIN)))
        val until = 2.0 * HOUR
        val best = ScheduleOptimizer(m, searchBudget = 2_000_000).certify(m.cursor(), until)
        assertTrue(best.certified)
        val seeded = ScheduleOptimizer(m).plan(m.cursor(), until, alternatives = false, seeds = listOf(best.runs))
        assertTrue(seeded.cost <= best.cost * (1 + 1e-9), "the seed's score is reached: ${seeded.cost} vs ${best.cost}")
    }

    @Test
    fun a_seed_that_breaks_a_hard_constraint_is_cut_where_it_breaks_it() {
        // A seed laid under other rules: A over a stretch A may no longer run in. What is kept of it stops there and
        // the rest is searched, so the plan never puts a task where it may not run.
        val tasks = listOf(task("A", 0.5, 20), task("B", 0.5, 20))
        val ban = PlanWindow(HOUR, 2 * HOUR, mapOf(TaskId("A") to 0.0))
        val m = model(tasks, 6, windows = listOf(ban))
        val until = 3.0 * HOUR
        val stale = listOf(ScheduleOptimizer.Run(0, 0.0, until, -1))
        val plan = ScheduleOptimizer(m).plan(m.cursor(), until, alternatives = false, seeds = listOf(stale))
        assertTrue(plan.runs.none { it.task == 0 && it.fromU < 2.0 * HOUR && it.toU > HOUR + 1e-3 }, "A never runs inside its ban")
        var u = 0.0
        for (r in plan.runs.sortedBy { it.fromU }) {
            assertEquals(u, r.fromU, 1e-3, "every instant is decided")
            u = r.toU
        }
        assertEquals(until, u, 1e-3)
    }

    @Test
    fun with_the_time_to_finish_the_plan_is_the_certified_best() {
        val tasks = listOf(task("A", 0.6, 20), task("B", 0.4, 20))
        val m = model(tasks, 6, blocks = listOf(PlanBlock(TaskId("A"), 50 * MIN, 70 * MIN)))
        val until = 2.0 * HOUR
        val best = ScheduleOptimizer(m, searchBudget = 2_000_000).certify(m.cursor(), until)
        val plan = ScheduleOptimizer(m).plan(m.cursor(), until, alternatives = false, budget = SearchBudget.of(20_000))
        assertTrue(plan.certified, "${plan.report}")
        assertTrue(plan.cost <= best.cost * (1 + 1e-9), "${plan.cost} vs ${best.cost}")
        val untimed = ScheduleOptimizer(m).plan(m.cursor(), until, alternatives = false)
        assertTrue(!untimed.certified && !untimed.report.exhausted, "no time granted, nothing claimed: ${untimed.report}")
    }

    /**
     * 2026-11-26: a `q < 1` budget's patience counts from the SEARCH, not from the budget's creation. The full suite
     * once failed `SchedulerRunLogTest` because the step-bounded passes outlasted the `q²` patience on a loaded fork
     * and the search was never started — not certified, not exhausted, 0 ms.
     */
    @Test
    fun a_patience_spent_before_the_search_does_not_take_the_search_away() {
        val tasks = listOf(task("A", 0.6, 20), task("B", 0.4, 20))
        val m = model(tasks, 6, blocks = listOf(PlanBlock(TaskId("A"), 50 * MIN, 70 * MIN)))
        // q = 0.1: a patience of 1 % of the 20 s grant, 200 ms — and 300 ms go by before the plan is asked.
        val budget = SearchBudget.paced(20_000, 0.1)
        val since = kotlin.time.TimeSource.Monotonic.markNow()
        while (since.elapsedNow().inWholeMilliseconds < 300) Unit
        assertTrue(budget.expired() && budget.granted(), "the patience ran out, the deadline did not")
        val plan = ScheduleOptimizer(m).plan(m.cursor(), 2.0 * HOUR, alternatives = false, budget = budget)
        assertTrue(plan.certified, "${plan.report}")
    }

    @Test
    fun the_alternative_is_another_permitted_task() {
        val tasks = listOf(task("A", 0.5, 20), task("B", 0.3, 20), task("C", 0.2, 20))
        val m = model(tasks, 12)
        val plan = ScheduleOptimizer(m).plan(m.cursor(), 3.0 * HOUR)
        for (r in plan.runs) {
            assertTrue(r.alternative >= 0 && r.alternative != r.task, "every run names another task: $r")
        }
        val alone = model(listOf(task("A", 1.0, 20)), 12)
        assertTrue(ScheduleOptimizer(alone).plan(alone.cursor(), HOUR.toDouble()).runs.all { it.alternative == -1 })
    }

    /**
     * `docs/scheduler_score.md` § *The target share* (2026-11-07): each task's compensation length is
     * `λ + 3(τ_i − λ)⁺` — `λ` (4h) for a task recurring at least every 4h, about three of its own periods beyond.
     */
    @Test
    fun each_task_has_its_own_compensation_length() {
        // A: 10min at 50% (τ 20min) keeps 4h; B: 30min at 2.5% (τ 20h) gets 4h + 3·16h = 52h
        val m = model(listOf(task("A", 0.5, 10), task("B", 0.0125, 30)), 6)
        val share = ScoreModel.sharesOf(m.tasks)
        assertEquals(4.0 * HOUR, m.compLength[0], 1e-6)
        val tauB = 30.0 * MIN / share[1]
        assertEquals(4.0 * HOUR + 3.0 * (tauB - 4.0 * HOUR), m.compLength[1], 1e-6)
    }

    /**
     * § *Notation* (2026-11-07): a task with `τ_i` over 168h is RARE: discounted over its own window, and `Θ` is taken
     * over the ordinary tasks alone (a panel every few weeks no longer stretches every other task's discount).
     */
    @Test
    fun a_rare_task_is_discounted_over_its_own_window() {
        val m = model(listOf(task("A", 1.0, 30), task("B", 0.001, 30)), 6)
        val share = ScoreModel.sharesOf(m.tasks)
        val tauA = 30.0 * MIN / share[0]
        val tauB = 30.0 * MIN / share[1]
        assertTrue(tauB > ScoreModel.RARE_AFTER_MILLIS)
        assertEquals(tauA, m.theta, 1e-6)
        assertEquals(tauA, m.discount[0], 1e-6)
        assertEquals(tauB, m.discount[1], 1e-6)
    }

    /**
     * A window that ends in a stretch no task may run in, after a block of the user's: the last schedulable stretch (the
     * block) does not go on forever past the window — what comes after is the night. Read as forever, B was deprived by
     * A's hour forever and its target before the block rose with it; it must be the same as with a window reaching past
     * the night (found against line_manager's score, 2026-11-08).
     */
    @Test
    fun a_window_ending_in_a_night_after_a_block_does_not_read_the_block_forever() {
        val tasks = listOf(task("A", 0.5, 10), task("B", 0.5, 10))
        val block = listOf(PlanBlock(TaskId("A"), HOUR, 2 * HOUR))
        val night = listOf(PlanWindow(2 * HOUR, 10 * HOUR, emptyMap(), defaultMultiplier = 0.0))
        val ending = ScoreModel(tasks, block, night, 0L, 6 * HOUR)
        val past = ScoreModel(tasks, block, night, 0L, 30 * HOUR)
        val u = 0.5 * HOUR
        val short = ending.targetAt(u)[1]
        val long = past.targetAt(u)[1]
        assertTrue(abs(short - long) < 0.02 * long, "B's target before the block: $short read to the night, $long past it")
    }
}
