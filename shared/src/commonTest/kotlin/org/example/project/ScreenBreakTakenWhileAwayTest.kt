package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * The report: *"I got a notification for a 5min screen break, did the 5min break, woke the app up, and saw in the
 * calendar an inactivity period instead of the 5min break"*.
 *
 * With the break machine this is the line's own history: the pose starts where it falls due, whatever the mode, and what
 * the line entered is banked. Coming back re-derives nothing; the record is the past.
 */
class ScreenBreakTakenWhileAwayTest {

    private val MIN = 60_000L
    private val HOUR = 3_600_000L

    private val pose = listOf(DynamicPeriods.Spec(DynamicPeriods.LABEL_5MIN, 5 * MIN, 60 * MIN))

    /** At a screen until [walkedAway], away (mode 2) until [cameBack], at a screen again until [toMillis]; a 5min break due at 60 min. */
    private fun live(walkedAway: Long, cameBack: Long, toMillis: Long, events: MutableList<Event> = ArrayList()): BreakMachine.State {
        var s = BreakMachine.initial(0L, pose).copy(dues = mapOf(DynamicPeriods.LABEL_5MIN to listOf(60 * MIN)))
        s = BreakMachine.advance(s, walkedAway, emptyList(), pose, events)
        s = BreakMachine.switchMode(s, MODE_AWAY, emptyList(), pose, events)
        s = BreakMachine.advance(s, cameBack, emptyList(), pose, events)
        s = BreakMachine.switchMode(s, MODE_AT_SCREEN, emptyList(), pose, events)
        return BreakMachine.advance(s, toMillis, emptyList(), pose, events)
    }

    @Test
    fun the_pause_the_pose_was_taken_in_holds_the_pose() {
        val events = ArrayList<Event>()
        live(60 * MIN, 66 * MIN, 67 * MIN, events = events)
        val started = events.filterIsInstance<Event.Started>().single()
        assertEquals(60 * MIN, started.startMillis, "the pose starts where the pause did")
        assertEquals(5 * MIN, started.endMillis - started.startMillis, "and is not stretched to cover the rest of the pause")
    }

    @Test
    fun a_pause_too_short_for_the_pose_does_not_cut_it() {
        // Back at a screen two minutes in: the pose is on the line, and runs to its end.
        val events = ArrayList<Event>()
        live(60 * MIN, 62 * MIN, 66 * MIN, events = events)
        assertEquals(listOf(65 * MIN), events.filterIsInstance<Event.Ended>().map { it.endMillis })
    }

    @Test
    fun the_past_does_not_change_when_the_user_comes_back() {
        val t0 = 1_700_000_000_000L
        val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
        // The anchor: a 5min break an hour and five minutes before t0 + 1 h.
        var record: FrozenScreenBreaks? = FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_5MIN, t0 - 5 * MIN, t0)), t0, t0)
        fun at(t: Long, mode: Int) {
            record = SchedulerDomain.stepScreenBreaks(breaks, record, t, emptyList(), mode).record
        }
        at(t0 + HOUR, MODE_AT_SCREEN)
        at(t0 + HOUR, MODE_AWAY)
        at(t0 + HOUR + 6 * MIN, MODE_AWAY)
        val whileAway = record!!.breaks
        assertTrue(whileAway.any { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis == t0 + HOUR }, "$whileAway")
        at(t0 + HOUR + 6 * MIN, MODE_AT_SCREEN)
        at(t0 + 2 * HOUR, MODE_AT_SCREEN)
        assertEquals(whileAway, record!!.breaks.filter { it.startMillis < t0 + HOUR + 6 * MIN }, "the past is the record")
        val drawn = SchedulerDomain.takenScreenBreakPanels(breaks, t0, t0 + 2 * HOUR, record)
        val pose5 = breaks.single { it.key == SchedulerDomain.FIVE_MIN_BREAK_KEY }
        assertTrue(drawn.any { it.title == pose5.title && it.startEpochMillis == t0 + HOUR }, "$drawn")
    }

    @Test
    fun a_stretch_of_15_minutes_makes_a_pose_an_hour_after_it_and_a_shorter_one_does_not() {
        // A 16-minute stretch (with the pose in it): an hour after the latest of the two, the stretch.
        val s = live(60 * MIN, 76 * MIN, 77 * MIN)
        assertEquals(listOf(76 * MIN + HOUR), BreakMachine.duesOf(s)[DynamicPeriods.LABEL_5MIN])
        // A 6-minute one: the pose's own hour alone.
        val brief = live(60 * MIN, 66 * MIN, 67 * MIN)
        assertEquals(listOf(65 * MIN + HOUR), BreakMachine.duesOf(brief)[DynamicPeriods.LABEL_5MIN])
    }
}
