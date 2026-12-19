package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * Presence ratio targets that evolve along the timeline — each weight's own formula of the instant (`TimeFormula`).
 * `docs/scheduler/scheduler_requirements.md` § *expected result from a specific example*: the targets are matched as much
 * as possible in every window, a window's target being the evolution integrated over it, and a past is not caught up.
 * (The rule this file tested until 2026-12-19 — each stretch planned under the rule state in force there alone, a new
 * state catching up on the past — was removed from the requirements on 2026-11-12.)
 */
class RuleStateEvolutionTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val t0 = 1_700_000_000_000L

    /** [millis] as a formula's `t` (days). */
    private fun d(millis: Long) = (millis / 86_400_000.0).toString()

    /** [titles] at the top, each place's weight given by [weights] (title → formula; absent: constant 1). */
    private fun account(titles: List<String>, weights: Map<String, String>): SchedulerState {
        var s = SchedulerState.empty().copy(sleep = null)
        for (title in titles) s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), title))
        for ((title, formula) in weights) {
            val cell = s.cells.values.first { s.tasks[it.taskId]?.title == title }.id
            s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellWeightFormula(cell, formula))
        }
        return s
    }

    /** A discrete switch at [ts]: A throughout, B before it, C from it ([afterSwitch] false: B throughout, never C). */
    private fun switchScenario(ts: Long, afterSwitch: Boolean = true): SchedulerState =
        account(
            listOf("A", "B", "C"),
            if (afterSwitch) mapOf("B" to "step(${d(ts)}, 1, 0)", "C" to "step(${d(ts)}, 0, 1)") else mapOf("C" to "0"),
        )

    private fun runs(state: SchedulerState, now: Long, horizon: Long) =
        SchedulerDomain.fillSchedule(state, now, horizonMillis = now + horizon)
            .filter { it.taskId != null && !it.isRestrictivePeriod && it.auto }
            .sortedBy { it.startEpochMillis }

    /** Each task's share of what [plan] runs over `[from, to)`, by title. */
    private fun shares(plan: List<org.example.project.scheduler.model.TaskPanel>, from: Long, to: Long): Map<String, Double> {
        val by = HashMap<String, Long>()
        for (p in plan) {
            val a = maxOf(p.startEpochMillis, from)
            val b = minOf(p.endEpochMillis, to)
            if (b > a) by[p.title] = (by[p.title] ?: 0L) + (b - a)
        }
        val total = by.values.sum().toDouble()
        return by.mapValues { it.value / total }
    }

    @Test
    fun across_a_switch_each_side_matches_its_own_targets() {
        val ts = t0 + 6 * hour
        val plan = runs(switchScenario(ts), t0, 12 * hour)
        // An hour clear of the switch on each side: the windows there lie under one state.
        val before = shares(plan, t0, ts - hour)
        val after = shares(plan, ts + hour, ts + 6 * hour)
        assertEquals(0.5, before["A"] ?: 0.0, 0.1, "A before: $before")
        assertEquals(0.5, before["B"] ?: 0.0, 0.1, "B before: $before")
        assertTrue((before["C"] ?: 0.0) < 0.05, "C has no target before the switch: $before")
        assertEquals(0.5, after["A"] ?: 0.0, 0.1, "A after: $after")
        assertEquals(0.5, after["C"] ?: 0.0, 0.1, "C after: $after")
        assertTrue((after["B"] ?: 0.0) < 0.05, "B has no target after it: $after")
    }

    @Test
    fun a_new_target_is_not_caught_up_on_the_past() {
        // C, never served, has a target from the switch: it gets its share from there, not the six hours it "missed".
        val ts = t0 + 6 * hour
        val plan = runs(switchScenario(ts), t0, 12 * hour)
        val first = shares(plan, ts, ts + 3 * hour)
        assertTrue((first["C"] ?: 0.0) <= 0.65, "no catch-up for C right after the switch: $first")
        assertTrue((first["A"] ?: 0.0) >= 0.35, "A keeps its share: $first")
    }

    /** B holds everything at [t0]; A's share rises to [endPercent] over [spanMinutes], at the same slope whatever the span. */
    private fun rampScenario(endPercent: Int, spanMinutes: Long): SchedulerState {
        val end = endPercent / 100.0
        val t1 = t0 + spanMinutes * minute
        return account(
            listOf("A", "B"),
            mapOf("A" to "ramp(${d(t0)}, ${d(t1)}, 0, $end)", "B" to "ramp(${d(t0)}, ${d(t1)}, 1, ${1.0 - end})"),
        )
    }

    @Test
    fun inside_a_transition_the_shares_follow_the_target_integrated_over_each_stretch() {
        // A's target rises from 0 to 100 % over ten hours: over each third of it, A gets about the target's mean there.
        val s = rampScenario(endPercent = 100, spanMinutes = 600)
        val plan = runs(s, t0, 10 * hour)
        for (k in 0 until 3) {
            val from = t0 + k * 200 * minute
            val to = from + 200 * minute
            val mean = (k + 0.5) / 3.0
            val a = shares(plan, from, to)["A"] ?: 0.0
            assertEquals(mean, a, 0.15, "A over third $k (target mean $mean)")
        }
    }

    /**
     * The same slope is the same target while the two ramps overlap (`TimeFormula`). The schedules may differ there: the
     * windows reaching past the overlap see different targets, and every window counts.
     */
    @Test
    fun the_same_slope_gives_the_same_target_while_they_overlap() {
        val slow = rampScenario(endPercent = 100, spanMinutes = 10)
        val fast = rampScenario(endPercent = 50, spanMinutes = 5)
        fun idOf(s: SchedulerState, title: String) = s.tasks.values.first { it.title == title }.id
        for (tenth in 0..50) {
            val now = t0 + tenth * minute / 10
            val slowP = SchedulerDomain.absoluteTaskPriorities(slow, now)
            val fastP = SchedulerDomain.absoluteTaskPriorities(fast, now)
            assertEquals(0.1 * tenth / 10.0, slowP.getValue(idOf(slow, "A")), 1e-9, "slow A at ${tenth / 10.0} min")
            assertEquals(slowP.getValue(idOf(slow, "A")), fastP.getValue(idOf(fast, "A")), 1e-9, "A at ${tenth / 10.0} min")
        }
    }
}
