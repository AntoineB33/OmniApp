package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PlanTask
import org.example.project.scheduler.domain.ScheduleOptimizer
import org.example.project.scheduler.domain.ScoreModel
import org.example.project.scheduler.domain.Scores
import org.example.project.scheduler.model.TaskId

/**
 * `docs/scheduler/scheduler_requirements.md`: *"goals: G₁ ≫ G₂ means G₂ is only a tie-breaker of G₁, each goal being
 * reached as much as possible."* The score is its tiers, compared in order ([Scores]) — not a weighted sum.
 */
class GoalTiersTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val a = TaskId("A")
    private val b = TaskId("B")

    private fun plan(bTier: Int?, maximize: Boolean = false, minimumTierOffset: Int = 0): Pair<ScoreModel, List<ScheduleOptimizer.Run>> {
        val tasks = listOf(PlanTask(a, 0.5, 30 * min), PlanTask(b, 0.5, 30 * min, goalTier = bTier, goalMaximize = maximize))
        val m = ScoreModel(tasks, emptyList(), emptyList(), 0L, 24 * hour, minimumTierOffset = minimumTierOffset)
        return m to ScheduleOptimizer(m).plan(m.cursor(), m.uEnd, alternatives = false).runs
    }

    private fun of(m: ScoreModel, runs: List<ScheduleOptimizer.Run>, task: TaskId): Long {
        val i = m.indexOf.getValue(task)
        return runs.filter { it.task == i }.sumOf { it.toU - it.fromU }.toLong()
    }

    @Test
    fun a_goal_before_the_percentages_wins_outright() {
        val (m, runs) = plan(bTier = 1)
        assertEquals(2, m.tierCount)
        // Less of B before the percentages: wherever A may run, it does — B's share is only a tie-breaker now.
        assertTrue(of(m, runs, b) <= 1_000, "B has ${of(m, runs, b) / min} min")
    }

    @Test
    fun more_of_it_before_the_percentages_takes_everything() {
        val (m, runs) = plan(bTier = 1, maximize = true)
        assertTrue(of(m, runs, a) <= 1_000, "A has ${of(m, runs, a) / min} min")
    }

    @Test
    fun a_goal_after_the_percentages_only_breaks_their_ties() {
        val (m0, plain) = plan(bTier = null)
        val (m1, after) = plan(bTier = -1)
        // The percentages never tie between two plans that differ, so the goal after them changes nothing.
        assertEquals(of(m0, plain, b), of(m1, after, b))
        assertEquals(plain.map { Triple(it.task, it.fromU, it.toU) }, after.map { Triple(it.task, it.fromU, it.toU) })
    }

    @Test
    fun the_order_is_strict_however_large_a_later_tier() {
        assertTrue(Scores.better(doubleArrayOf(1.0, 1e300), doubleArrayOf(2.0, 0.0)))
        assertTrue(!Scores.better(doubleArrayOf(1.0, 5.0), doubleArrayOf(1.0, 5.0)))
        assertTrue(Scores.better(doubleArrayOf(1.0, 4.0), doubleArrayOf(1.0, 5.0)), "a tie of the first, the second decides")
    }

    @Test
    fun accounts_without_goals_have_one_tier() {
        assertEquals(1, plan(bTier = null).first.tierCount)
        assertEquals(1, plan(bTier = 0).first.tierCount, "a goal with the percentages is in their tier")
        assertEquals(2, plan(bTier = null, minimumTierOffset = -1).first.tierCount)
    }
}
