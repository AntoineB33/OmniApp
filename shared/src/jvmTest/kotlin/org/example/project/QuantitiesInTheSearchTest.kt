package org.example.project

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.InstantSchedule
import org.example.project.scheduler.domain.PlanQuantity
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.PlanWindow
import org.example.project.scheduler.domain.ScheduleOptimizer
import org.example.project.scheduler.domain.ScoreModel
import org.example.project.scheduler.domain.SearchBudget
import org.example.project.scheduler.model.TaskId

/**
 * User 2026-12-09: *"It would be great if I have ultra-optimized schedulers even if I want to add the constraint that
 * some tasks must appear at least some time in an interval."* `docs/scheduler_score.md` § *Quantities by a date*: the
 * total is a constraint of the SEARCH ([ScoreModel.quantities]) — every pass keeps it, and its raised target spreads it —
 * not blocks laid beside the score.
 *
 * Two tasks at 50 %, a night (14 h → 22 h) nobody may run in, and B asked 12 h of the 16 h free in the first day: at its
 * share B would get 8.
 */
class QuantitiesInTheSearchTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val a = TaskId("A")
    private val b = TaskId("B")
    private val tasks = listOf(PlanTask(a, 0.5, 30 * min), PlanTask(b, 0.5, 30 * min))
    private val night = PlanWindow(14 * hour, 22 * hour, emptyMap(), defaultMultiplier = 0.0)

    private fun model(amount: Long?) = ScoreModel(
        tasks, emptyList(), listOf(night), 0L, 48 * hour,
        quantities = listOfNotNull(amount?.let { PlanQuantity(setOf(b), it, 0L, 24 * hour, 0L, 0L) }),
    )

    /** Task [task]'s time in `[from, to)` of the wall clock, from runs on [m]'s schedulable clock. */
    private fun presence(m: ScoreModel, runs: List<ScheduleOptimizer.Run>, task: TaskId, from: Long, to: Long): Long {
        val i = m.indexOf.getValue(task)
        val uf = m.uAt(from)
        val ut = m.uAt(to)
        return runs.filter { it.task == i }.sumOf { (minOf(it.toU, ut) - maxOf(it.fromU, uf)).coerceAtLeast(0.0) }.toLong()
    }

    private fun bigPlan(m: ScoreModel) = ScheduleOptimizer(m).plan(m.cursor(), m.uEnd, alternatives = false).runs

    @Test
    fun the_search_keeps_the_total_and_gives_no_more_than_it_needs() {
        val free = presence(model(null), bigPlan(model(null)), b, 0L, 24 * hour)
        assertTrue(free < 11 * hour, "the test means something: B had ${free / min} min at its share")
        val m = model(12 * hour)
        val runs = bigPlan(m)
        val got = presence(m, runs, b, 0L, 24 * hour)
        assertTrue(got >= 12 * hour - 1_000, "B has ${got / min} min of the 720 asked")
        assertTrue(got <= 13 * hour, "B has ${got / min} min: no more than the total and a run's rounding")
    }

    @Test
    fun the_total_is_spread_by_the_score_not_left_to_its_end() {
        val m = model(12 * hour)
        val runs = bigPlan(m)
        // Left to its end, B would take the last 12 h free (from 4 h on): none of the first four hours.
        val early = presence(m, runs, b, 0L, 4 * hour)
        assertTrue(early >= 90 * min, "B has ${early / min} min of the first four hours: the raised target spreads it")
    }

    @Test
    fun a_total_that_takes_all_the_free_time_takes_all_of_it() {
        val m = model(16 * hour)
        val runs = bigPlan(m)
        assertTrue(presence(m, runs, b, 0L, 24 * hour) >= 16 * hour - 1_000)
        assertTrue(presence(m, runs, a, 0L, 24 * hour) <= 1_000, "nothing else fits")
    }

    @Test
    fun the_instant_scheduler_keeps_it_too() {
        val m = model(12 * hour)
        val runs = InstantSchedule(m).plan(m.cursor(), m.uEnd)
        val got = presence(m, runs, b, 0L, 24 * hour)
        assertTrue(got >= 12 * hour - 1_000, "the instant schedule gives B ${got / min} min of the 720 asked")
    }

    @Test
    fun the_exhaustive_search_keeps_it() {
        val m = model(12 * hour)
        val until = m.uAt(24 * hour)
        val plan = ScheduleOptimizer(m).certify(m.cursor(), until, budget = SearchBudget.of(3_000))
        val got = presence(m, plan.runs, b, 0L, 24 * hour)
        assertTrue(got >= 12 * hour - 1_000, "the exhaustive search gives B ${got / min} min of the 720 asked")
    }

    @Test
    fun a_continuation_that_breaks_it_is_no_legal_continuation() {
        val m = model(12 * hour)
        val ia = m.indexOf.getValue(a)
        val onlyA = listOf(ScheduleOptimizer.Run(ia, 0.0, m.uEnd, -1))
        assertFalse(ScheduleOptimizer(m).isLegalContinuation(m.cursor(), onlyA, m.uEnd), "all A leaves B nothing")
        assertTrue(ScheduleOptimizer(model(null)).isLegalContinuation(model(null).cursor(), onlyA, model(null).uEnd))
    }

    @Test
    fun what_the_past_gave_is_counted() {
        // 10 h already had before the plan counts from: 2 h are missing, and B's share gives them.
        val m = ScoreModel(
            tasks, emptyList(), listOf(night), 0L, 48 * hour,
            quantities = listOf(PlanQuantity(setOf(b), 12 * hour, 0L, 24 * hour, 0L, 10 * hour)),
        )
        val got = presence(m, bigPlan(m), b, 0L, 24 * hour)
        assertTrue(got in 2 * hour..10 * hour, "B has ${got / min} min: its share, which covers the 2 h missing")
    }

    /**
     * § *Quantities by a date*: *"it keeps raising the target over [a_k, b_k] when that interval is past: the time it
     * took is not read as a surplus afterwards."* B was given 12 h of the first day's 16 free, the total kept: replayed,
     * that day leaves B no surplus — its lag is what it would be had its target been the share it took.
     */
    @Test
    fun the_time_a_past_total_took_is_no_surplus_after_it() {
        fun lagAfter(withTotal: Boolean): Double {
            val m = ScoreModel(
                tasks, emptyList(), listOf(night), 0L, 48 * hour,
                quantities = if (withTotal) listOf(PlanQuantity(setOf(b), 12 * hour, 0L, 24 * hour, 24 * hour, 12 * hour)) else emptyList(),
            )
            // The lived first day: B 12 h, A 4 h, the night nobody.
            val c = m.cursor()
            m.serve(c, m.indexOf.getValue(b), m.uAt(12 * hour))
            m.serve(c, m.indexOf.getValue(a), m.uAt(24 * hour))
            m.settle(c)
            return c.lag[m.indexOf.getValue(b)]
        }
        val surplus = lagAfter(withTotal = false)
        val kept = lagAfter(withTotal = true)
        assertTrue(kept < surplus, "B's lag ${kept / min} min with the total, ${surplus / min} min read as a surplus")
    }
}
