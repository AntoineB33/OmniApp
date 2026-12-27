package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.LivedLine
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler requirements.md`: the program asleep, *"the chip moves"* all the same: the line after a leap is
 * the one a continuous move leaves, nights crossed included. What the devices did meanwhile (locked or not) is not read.
 */
class ChipAfterSleepTest {
    private val sec = 1_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    @Test
    fun a_leap_over_a_stretch_leaves_the_line_continuous_movement_leaves() {
        val t0 = 1_900_800_000_000L / day * day
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
            .let { SchedulerReducer.reduce(it, SchedulerIntent.SetCellTitle(it.lists[it.rootListId]!!.cellIds[0], "Work")) }
        val work = state.tasks.values.single { it.title == "Work" }.id
        var compared = 0
        for (seed in 0 until 24) {
            val random = Random(seed)
            val mode = listOf(ChipMode.NOTHING, ChipMode.NOTHING or ChipMode.LOCKED, ChipMode.NOTHING)[seed % 3]
            val a = t0 + day + random.nextLong(day) / sec * sec
            val lived = LivedLine(state, work = work)
            for (t in a - 3 * hour..a step 30 * sec) lived.to(t)
            val b = a + (1 + random.nextLong(36 * hour / sec)) * sec
            val leap = LivedLine(lived.state, lived.record, work = work).also { it.to(b, mode) }.record!!
            val walking = LivedLine(lived.state, lived.record, work = work)
            for (t in a + sec..b step sec) walking.to(t)
            val walked = walking.record!!
            assertEquals(walked.lineMillis, leap.lineMillis, "seed $seed: the chip")
            assertEquals(walked.breaks.filter { it.startMillis >= a }, leap.breaks.filter { it.startMillis >= a }, "seed $seed, mode $mode: the breaks of the stretch")
            compared += leap.breaks.count { it.startMillis >= a }
        }
        println("$compared breaks compared")
        assertTrue(compared > 50, "too few breaks compared ($compared)")
    }
}
