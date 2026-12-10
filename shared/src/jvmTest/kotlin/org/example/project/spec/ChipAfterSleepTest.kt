package org.example.project.spec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md` R3: *"If the program was put to sleep, when it wakes up, the chip is at
 * the position it would have been if it had moved continuously while the program was asleep."*
 *
 * The line's one walker ([SchedulerDomain.stepScreenBreaks]) carried over a stretch in ONE leap — what a wake does —
 * leaves the same line behind it as the chip moved over it a second at a time, in the same mode: the same breaks
 * banked, the chip at the same position. Random pasts, random stretches up to a day and a half, each mode.
 */
class ChipAfterSleepTest {
    private val sec = 1_000L
    private val hour = 3_600_000L
    private val day = 24 * hour

    @Test
    fun a_leap_over_a_stretch_leaves_the_line_continuous_movement_leaves() {
        val t0 = 1_900_800_000_000L / day * day
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        fun step(frozen: FrozenScreenBreaks?, now: Long, mode: Int): FrozenScreenBreaks {
            val env = SchedulerDomain.breakEnvironment(state, now, now + day, TimeZone.UTC, mode = mode, frozen = frozen, tasks = emptyList())
            return SchedulerDomain.stepScreenBreaks(state.screenBreaks, frozen, now, env.periods, mode).record
        }
        var compared = 0
        for (seed in 0 until 24) {
            val random = Random(seed)
            val mode = listOf(DynamicPeriods.MODE_AT_SCREEN, DynamicPeriods.MODE_AWAY, DynamicPeriods.MODE_ON_BREAK)[seed % 3]
            // A past lived at a screen, then the program asleep from a to b.
            val a = t0 + day + random.nextLong(day) / sec * sec
            var lived: FrozenScreenBreaks? = null
            var t = a - 3 * hour
            while (t < a) { lived = step(lived, t, DynamicPeriods.MODE_AT_SCREEN); t += 30 * sec }
            lived = step(lived, a, DynamicPeriods.MODE_AT_SCREEN)
            // The machine walks a stretch in the mode it holds and takes a new one where it is told to: the wake's
            // sweep tells it the mode at the start of the stretch (`SchedulerEngine.sweepNowLineTo`), and so does this.
            lived = step(lived, a, mode)
            val b = a + (1 + random.nextLong(36 * hour / sec)) * sec
            val leap = step(lived, b, mode)
            var walked = lived
            t = a
            while (t < b) { t = minOf(b, t + sec); walked = step(walked, t, mode) }
            assertEquals(walked!!.lineMillis, leap.lineMillis, "seed $seed: the chip")
            assertEquals(walked.breaks.filter { it.startMillis >= a }, leap.breaks.filter { it.startMillis >= a }, "seed $seed, mode $mode: the breaks of the stretch")
            compared += leap.breaks.count { it.startMillis >= a }
        }
        println("$compared breaks compared")
        kotlin.test.assertTrue(compared > 50, "too few breaks compared ($compared)")
    }

    /**
     * `consequences.md`: *"A 20s screen break can happen as soon as the user unlocks the computer"* — the one due while
     * every device was locked is held at the line (mode 2) and taken at the unlock.
     */
    @Test
    fun the_20s_break_due_during_a_lock_is_taken_at_the_unlock() {
        val t0 = 1_900_800_000_000L / day * day
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        fun step(frozen: FrozenScreenBreaks?, now: Long, mode: Int): FrozenScreenBreaks {
            val env = SchedulerDomain.breakEnvironment(state, now, now + day, TimeZone.UTC, mode = mode, frozen = frozen, tasks = emptyList())
            return SchedulerDomain.stepScreenBreaks(state.screenBreaks, frozen, now, env.periods, mode).record
        }
        for (lockMinutes in listOf(25L, 40L, 90L)) {
            val a = t0 + day + 10 * hour
            var lived: FrozenScreenBreaks? = null
            var t = a - hour
            while (t < a) { lived = step(lived, t, DynamicPeriods.MODE_AT_SCREEN); t += 30 * sec }
            lived = step(lived, a, DynamicPeriods.MODE_AT_SCREEN)
            lived = step(lived, a, DynamicPeriods.MODE_AWAY)
            val b = a + lockMinutes * 60 * sec
            while (t < b) { t = minOf(b, t + 30 * sec); lived = step(lived, t, DynamicPeriods.MODE_AWAY) }
            lived = step(lived, b, DynamicPeriods.MODE_AT_SCREEN)
            t = b
            while (t < b + 60 * sec) { t += sec; lived = step(lived, t, DynamicPeriods.MODE_AT_SCREEN) }
            val twenty = lived!!.breaks.filter { it.label == DynamicPeriods.LABEL_20S && it.startMillis >= a }
            assertEquals(listOf(b), twenty.map { it.startMillis }.take(1), "a lock of $lockMinutes min: the 20s break at the unlock")
        }
    }
}
