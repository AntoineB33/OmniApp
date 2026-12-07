package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.ModeProbability
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.TaskTimeRange

/**
 * R94: *"The 'probability finder' program is used to find probability rules in the mode transitions pattern. This helps
 * the rules generator be more performant with a low q."* — the finder learns how long each mode lasts from the
 * account's transitions, and a re-plan after a flip waits for the new mode to be likely to hold, the longer the lower q.
 */
class ModeProbabilityTest {
    private val min = 60_000L
    private val now = 1_900_800_000_000L

    /** Six pauses of 10 min, an hour apart: 50 min at a screen between them. */
    private val pattern = (1..6).map { i -> TaskTimeRange(now - i * 60 * min, now - i * 60 * min + 10 * min) }

    @Test
    fun the_finder_learns_how_long_each_mode_lasts() {
        assertEquals(10 * min, ModeProbability.usualLengthMillis(pattern, now, DynamicPeriods.MODE_AWAY))
        assertEquals(50 * min, ModeProbability.usualLengthMillis(pattern, now, DynamicPeriods.MODE_AT_SCREEN))
        assertNull(ModeProbability.usualLengthMillis(emptyList(), now, DynamicPeriods.MODE_AWAY), "nothing to learn from")
    }

    @Test
    fun a_low_q_waits_for_the_mode_to_hold_and_q_one_does_not() {
        val flip = now
        val usual = 50 * min
        // q = 0.25: three quarters of the usual 50 min, past the q-only wait (15 min).
        assertEquals(flip + (usual * 0.75).toLong(), SchedulerDomain.flipReplanDueMillis(flip, 0.25, null, 0L, usual))
        // q = 1: the generator uses all it may: no wait from the finder.
        assertEquals(SchedulerDomain.flipReplanDueMillis(flip, 1.0, null, 0L), SchedulerDomain.flipReplanDueMillis(flip, 1.0, null, 0L, usual))
        // Never past the longest wait.
        assertEquals(flip + SchedulerDomain.FLIP_REPLAN_MAX_MILLIS, SchedulerDomain.flipReplanDueMillis(flip, 0.0, null, 0L, 10 * 60 * min))
        // Nothing learned: the wait is q's alone, as before.
        assertEquals(SchedulerDomain.flipReplanDueMillis(flip, 0.25, null, 0L), SchedulerDomain.flipReplanDueMillis(flip, 0.25, null, 0L, null))
    }
}
