package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.engine.PROGRESSIVE_PACE_MILLIS
import org.example.project.scheduler.engine.pacedStepSearchMillis

/**
 * `docs/scheduler/scheduler_requirements.md` R91: *"When the user defines a set of rules that makes it difficult for the
 * two schedulers to satisfy those paces, then those two paces are modified accordingly. The default set of rules must
 * abide by those two paces."*
 *
 * The big scheduler's step is granted, for its search, what the ten-second pace leaves after the measured cost of the
 * step's own passes (`planHoursPerSecond`, measured on every step, the passes reading the user's rules included). So:
 * a cheap set keeps the pace with time to search; a set whose step costs the pace or more gets no search at all, and
 * each step is published at the rules' own cost — the pace becomes that cost, and nothing is spent beyond it.
 * (The default rules on the real account: a step every ~0.16 s, measured 2026-12-10, `docs/scheduler_compliance.md`.)
 */
class HardRulesPaceTest {
    private val tenMinutes = 10L * 60 * 1000

    /** Hours of plan per second of work for a step costing [costMillis]. */
    private fun rateOf(costMillis: Long) = (tenMinutes / 3_600_000.0) / (costMillis / 1000.0)

    @Test
    fun a_cheap_set_keeps_the_pace_with_time_left_to_search() {
        val cost = 160L
        val search = pacedStepSearchMillis(tenMinutes, rateOf(cost), q = 1.0)
        assertTrue(search > 0, "a cheap step is given search time")
        assertTrue(cost + search <= PROGRESSIVE_PACE_MILLIS, "a cheap step keeps the ten-second pace: ${cost + search} ms")
    }

    @Test
    fun a_set_whose_step_costs_the_pace_or_more_searches_nothing_and_steps_at_its_own_cost() {
        for (cost in listOf(PROGRESSIVE_PACE_MILLIS, 3 * PROGRESSIVE_PACE_MILLIS, 60_000L)) {
            for (q in listOf(0.0, 0.35, 1.0)) {
                assertEquals(0L, pacedStepSearchMillis(tenMinutes, rateOf(cost), q), "cost $cost ms at q=$q")
            }
        }
    }

    @Test
    fun the_grant_shrinks_as_the_rules_cost_more() {
        val grants = listOf(100L, 1_000L, 3_000L, 6_000L, 7_000L).map { pacedStepSearchMillis(tenMinutes, rateOf(it), q = 1.0) }
        assertEquals(grants.sortedDescending(), grants)
        assertEquals(0L, grants.last())
    }
}
