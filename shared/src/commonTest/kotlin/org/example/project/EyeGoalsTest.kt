package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BlinkSet
import org.example.project.scheduler.domain.EyeGoals
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.BlinkGoal
import org.example.project.scheduler.model.EyeGoal
import org.example.project.scheduler.model.EyeRest
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/**
 * *"Those constraints and optimization goals are the default ones. Any change of those set of rules and goals from real life contexts must naturally
 * be included in what the two schedulers are able to solve efficiently"*: the goals of the eye breaks and of the squeeze-blinks are the account's.
 */
class EyeGoalsTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val mine = listOf(EyeGoal(light = false, withinMillis = 40 * min, rests = listOf(EyeRest(1, 3 * min))), EyeGoal(true, 90 * min, listOf(EyeRest(2, 4 * min))))

    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    private fun back(s: SchedulerState) = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))

    @Test
    fun an_account_that_changed_nothing_writes_nothing_and_an_older_one_reads_as_the_text() {
        val written = SchedulerStateCodec.encode(SchedulerState.empty())
        assertFalse("eyeGoals" in written || "blinkGoal" in written)
        val read = assertNotNull(SchedulerStateCodec.decode(written))
        assertNull(read.eyeGoals)
        assertEquals(BlinkGoal(3, 3 * hour, 8 * hour), read.blinkGoal)
        assertEquals(
            listOf(EyeGoal(false, hour, listOf(EyeRest(1, 5 * min))), EyeGoal(true, 2 * hour, listOf(EyeRest(1, 15 * min), EyeRest(2, 5 * min)))).map { it.copy(rests = it.rests.sortedBy { r -> r.count }) },
            EyeGoals.DEFAULT.map { it.copy(rests = it.rests.sortedBy { r -> r.count }) },
        )
    }

    @Test
    fun they_are_stored_undone_and_reset() {
        val changed = r(r(SchedulerState.empty(), SchedulerIntent.SetEyeGoals(mine)), SchedulerIntent.SetBlinkGoal(BlinkGoal(5, hour, 4 * hour)))
        assertEquals(mine to BlinkGoal(5, hour, 4 * hour), back(changed).let { it.eyeGoals to it.blinkGoal })
        val once = r(back(changed), SchedulerIntent.Undo)
        assertEquals(mine to BlinkGoal(), once.eyeGoals to once.blinkGoal)
        val twice = r(once, SchedulerIntent.Undo)
        assertNull(twice.eyeGoals)
        assertEquals(mine, r(twice, SchedulerIntent.Redo).eyeGoals)
        // No goal at all is a choice, kept as one; the text's own are none.
        assertEquals(emptyList(), back(r(changed, SchedulerIntent.SetEyeGoals(emptyList()))).eyeGoals)
        assertNull(r(changed, SchedulerIntent.SetEyeGoals(EyeGoals.DEFAULT)).eyeGoals)
        val reset = r(changed, SchedulerIntent.ResetPeriodKinds(listOf(PeriodKinds.BREAK_5MIN)))
        assertEquals(null to BlinkGoal(), reset.eyeGoals to reset.blinkGoal)
        assertEquals(mine, r(changed, SchedulerIntent.ResetPeriodKinds(listOf(PeriodKinds.SLEEP))).eyeGoals)
    }

    @Test
    fun two_devices_each_change_one_of_them() {
        val base = SchedulerState.empty()
        val merged = SnapshotMerge.mergeStates(base, r(base, SchedulerIntent.SetEyeGoals(mine)), r(base, SchedulerIntent.SetBlinkGoal(BlinkGoal(2, hour, 9 * hour))))
        assertEquals(mine to BlinkGoal(2, hour, 9 * hour), merged.eyeGoals to merged.blinkGoal)
    }

    @Test
    fun the_breaks_are_placed_for_them() {
        val s = SchedulerState.empty().copy(screenBreaks = SchedulerDomain.effectiveDefaultScreenBreaks())
        fun spec(of: SchedulerState) = SchedulerDomain.dynamicPeriodSpecs(of.eyeBreaks).firstOrNull { it.goals.isNotEmpty() }
        assertEquals(5 * min, spec(s)?.durationMillis)
        assertEquals(mine, spec(r(s, SchedulerIntent.SetEyeGoals(mine)))?.goals)
        assertNull(spec(r(s, SchedulerIntent.SetEyeGoals(emptyList()))), "no goal, no break")
        // What cannot be had is kept as typed, and asks for nothing.
        val never = EyeGoal(false, 10 * min, listOf(EyeRest(3, 9 * min)))
        assertNotNull(EyeGoals.problemOf(never.rests[0], never.withinMillis))
        assertEquals(mine, spec(r(s, SchedulerIntent.SetEyeGoals(mine + never)))?.goals)
        assertEquals(mine + never, r(s, SchedulerIntent.SetEyeGoals(mine + never)).eyeGoals)
    }

    @Test
    fun the_blinks_are_as_many_and_as_far_apart_as_said() {
        val places = (1..15).map { it * hour }
        fun chosen(goal: BlinkGoal) = BlinkSet.chosen(0, 16 * hour, emptyList(), places, goal = goal)
        assertEquals(3, chosen(BlinkGoal()).size)
        val five = chosen(BlinkGoal(5, hour, 4 * hour))
        assertEquals(5, five.size)
        assertTrue(five.zipWithNext().all { (a, b) -> b - a in hour..4 * hour }, "$five")
        assertEquals(1, chosen(BlinkGoal(1, 5 * hour, 12 * hour)).size)
    }
}
