package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * `docs/scheduler/default_scheduler_rules.md`: *"a 5 or 15 minute break placed at t … If at t there is a ('all computer
 * shut' and 'all phone shut') period, then the break is from the right as close as possible to the start of this period
 * and to the 'now line' chip"* — and the line going on in an away mode. A break is never placed behind the line (the
 * frozen past): one falling due while the user is away starts where the line meets it.
 */
class ScreenBreakChainPullBackTest {

    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L

    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)

    /** The line at a screen from 0 to [awayAt], then in [mode] up to [toMillis], with [dues] made by anchors before 0. */
    private fun walkAway(
        dues: Map<String, List<Long>>,
        awayAt: Long,
        mode: Int,
        toMillis: Long,
        chains: List<Span> = emptyList(),
        events: MutableList<Event> = ArrayList(),
    ): BreakMachine.State {
        var s = BreakMachine.advance(BreakMachine.initial(0L, specs).copy(dues = dues), awayAt, chains, specs, events)
        s = BreakMachine.switchMode(s, mode, chains, specs, events)
        return BreakMachine.advance(s, toMillis, chains, specs, events)
    }

    @Test
    fun a_break_falling_due_while_the_user_is_away_starts_where_the_line_meets_it() {
        val lookAway = mapOf(DynamicPeriods.LABEL_20S to listOf(25 * MIN))
        for (mode in listOf(MODE_ON_BREAK, MODE_AT_SCREEN)) {
            val events = ArrayList<Event>()
            walkAway(lookAway, 20 * MIN, mode, 26 * MIN, events = events)
            val started = events.filterIsInstance<Event.Started>().single()
            assertEquals(25 * MIN, started.startMillis, "mode $mode")
            assertEquals(20 * SEC, started.endMillis - started.startMillis, "and it is NOT stretched to reach the line")
        }
        // Every device shut: the 20s break waits.
        val events = ArrayList<Event>()
        val locked = walkAway(lookAway, 20 * MIN, MODE_AWAY, 26 * MIN, events = events)
        assertTrue(events.filterIsInstance<Event.Started>().isEmpty(), "$events")
        assertEquals(DynamicPeriods.LABEL_20S, locked.drag?.label)
    }

    @Test
    fun an_all_shut_period_ahead_pulls_a_pose_due_in_it_onto_its_start_but_not_a_20s_break() {
        // No longer than the break: a longer all-shut period cancels it (R5/R6's right side, 2026-12-01).
        val period = Span(20 * MIN, 24 * MIN)
        val s = BreakMachine.initial(0L, specs).copy(dues = mapOf(DynamicPeriods.LABEL_5MIN to listOf(22 * MIN), DynamicPeriods.LABEL_20S to listOf(22 * MIN)))
        assertEquals(20 * MIN, BreakMachine.dueOf(s, DynamicPeriods.LABEL_5MIN, listOf(period), specs))
        assertEquals(22 * MIN, BreakMachine.dueOf(s, DynamicPeriods.LABEL_20S, listOf(period), specs), "the pull is the 5 and 15 minute breaks' rule")
        // Exactly the break's length is not longer than it: pulled.
        val exact = Span(20 * MIN, 25 * MIN)
        assertEquals(20 * MIN, BreakMachine.dueOf(s, DynamicPeriods.LABEL_5MIN, listOf(exact), specs))
    }

    @Test
    fun an_all_shut_period_longer_than_the_break_cancels_it() {
        // `default_scheduler_rules.md` (R5): *"if this period is longer than the break the break is cancelled"*. Ten
        // minutes all shut cancel a 5min break due in it (shorter than the 15 minutes (R5)'s left side reads).
        val period = listOf(Span(20 * MIN, 30 * MIN))
        val due = mapOf(DynamicPeriods.LABEL_5MIN to listOf(25 * MIN))
        // Every device shut when the line gets there: no break.
        val events = ArrayList<Event>()
        walkAway(due, 20 * MIN, MODE_AWAY, 31 * MIN, chains = period, events = events)
        assertTrue(events.filterIsInstance<Event.Started>().none { it.label == DynamicPeriods.LABEL_5MIN }, "$events")
        assertEquals(null, BreakMachine.dueOf(BreakMachine.initial(22 * MIN, specs, MODE_AWAY).copy(dues = due), DynamicPeriods.LABEL_5MIN, period, specs))
        // Still at a screen there, the period gave way behind the line: the break falls at its due, never pulled back.
        assertEquals(25 * MIN, BreakMachine.dueOf(BreakMachine.initial(22 * MIN, specs).copy(dues = due), DynamicPeriods.LABEL_5MIN, period, specs))
        // The 15min break is not longer than ten minutes: the same period pulls it to its start.
        val fifteen = mapOf(DynamicPeriods.LABEL_15MIN to listOf(25 * MIN))
        assertEquals(20 * MIN, BreakMachine.dueOf(BreakMachine.initial(0L, specs).copy(dues = fifteen), DynamicPeriods.LABEL_15MIN, period, specs))
    }

    @Test
    fun a_line_shut_longer_than_the_break_before_its_due_places_none() {
        // The line's own all-shut stretch is such a period: seven minutes shut by the 5min due cancel it.
        val events = ArrayList<Event>()
        walkAway(mapOf(DynamicPeriods.LABEL_5MIN to listOf(27 * MIN)), 20 * MIN, MODE_AWAY, 28 * MIN, events = events)
        assertTrue(events.filterIsInstance<Event.Started>().none { it.label == DynamicPeriods.LABEL_5MIN }, "$events")
        // Three minutes shut: the break starts at the line.
        val short = ArrayList<Event>()
        walkAway(mapOf(DynamicPeriods.LABEL_5MIN to listOf(23 * MIN)), 20 * MIN, MODE_AWAY, 24 * MIN, events = short)
        assertEquals(listOf(23 * MIN), short.filterIsInstance<Event.Started>().filter { it.label == DynamicPeriods.LABEL_5MIN }.map { it.startMillis })
    }

    @Test
    fun a_line_already_in_the_period_takes_the_pose_at_the_line() {
        // "… and to the 'now line' chip": never behind it. (A period shorter than 15 minutes: a longer one is in (r, r + gap).)
        val period = Span(10 * MIN, 20 * MIN)
        val s = BreakMachine.initial(15 * MIN, specs, MODE_AWAY).copy(dues = mapOf(DynamicPeriods.LABEL_15MIN to listOf(18 * MIN)))
        assertEquals(15 * MIN, BreakMachine.dueOf(s, DynamicPeriods.LABEL_15MIN, listOf(period), specs))
        // In a period of 15 minutes or more, (R6)'s left side decides: shut there, no break; still at a screen, the period
        // has given way behind the line and the break falls at its due — never pulled back to the line (2026-11-30).
        val long = listOf(Span(10 * MIN, 40 * MIN))
        val due = mapOf(DynamicPeriods.LABEL_15MIN to listOf(30 * MIN))
        assertEquals(30 * MIN, BreakMachine.dueOf(BreakMachine.initial(15 * MIN, specs).copy(dues = due), DynamicPeriods.LABEL_15MIN, long, specs))
        assertEquals(null, BreakMachine.dueOf(BreakMachine.initial(15 * MIN, specs, MODE_AWAY).copy(dues = due), DynamicPeriods.LABEL_15MIN, long, specs))
    }

    @Test
    fun a_pose_entered_while_away_runs_to_its_end_whatever_the_line_does() {
        // No mode condition on the poses: a line coming back to a screen inside one is inside it, covered.
        val events = ArrayList<Event>()
        val away = walkAway(mapOf(DynamicPeriods.LABEL_5MIN to listOf(50 * MIN)), 49 * MIN, MODE_ON_BREAK, 52 * MIN, events = events)
        assertNotNull(away.active)
        val back = BreakMachine.switchMode(away, MODE_AT_SCREEN, emptyList(), specs, events)
        assertEquals(DynamicPeriods.MODE_ON_BREAK, BreakMachine.effectiveMode(back))
        val after = BreakMachine.advance(back, 56 * MIN, emptyList(), specs, events)
        assertEquals(listOf(DynamicPeriods.LABEL_5MIN to 55 * MIN), events.filterIsInstance<Event.Ended>().map { it.label to it.endMillis })
        assertEquals(MODE_AT_SCREEN, BreakMachine.effectiveMode(after))
    }

    @Test
    fun a_break_the_line_has_passed_stays_where_it_was_banked() {
        val t0 = 1_700_000_000_000L
        val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
        // The anchor: a 20s break twenty minutes before t0.
        var record: FrozenScreenBreaks? =
            FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_20S, t0 - 20 * MIN - 20 * SEC, t0 - 20 * MIN)), t0 - 20 * MIN, t0 - 20 * MIN)
        for (t in listOf(t0, t0 + 20 * MIN + SEC, t0 + 25 * MIN, t0 + 2 * HOUR)) {
            record = SchedulerDomain.stepScreenBreaks(breaks, record, t, emptyList(), MODE_AT_SCREEN).record
        }
        val first = record!!.breaks.first { it.startMillis >= t0 }
        assertEquals(t0, first.startMillis)
        val later = SchedulerDomain.stepScreenBreaks(breaks, record, t0 + 5 * HOUR, emptyList(), MODE_ON_BREAK).record
        assertEquals(first, later.breaks.first { it.startMillis >= t0 }, "a later mode does not move it")
    }

    @Test
    fun the_poses_happen_in_every_mode() {
        val t0 = 1_700_000_000_000L
        val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
        val poseLabels = setOf(DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)
        fun banked(mode: Int): List<BankedBreak> {
            var record: FrozenScreenBreaks? =
                FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_15MIN, t0 - 30 * MIN, t0 - 15 * MIN)), t0 - 15 * MIN, t0 - 15 * MIN)
            var t = t0
            while (t <= t0 + 6 * HOUR) {
                record = SchedulerDomain.stepScreenBreaks(breaks, record, t, emptyList(), mode).record
                t += MIN
            }
            return record!!.breaks.filter { it.label in poseLabels && it.startMillis >= t0 }
        }
        // (Not mode 2 held for hours: every device shut that long is itself 15 minutes of "no screen" in each pose's
        // window, so the rules place none — `a_pose_falling_due_while_every_device_is_shut_for_15_minutes_is_not_placed`.)
        for (mode in listOf(MODE_AT_SCREEN, MODE_ON_BREAK)) {
            val elapsed = banked(mode)
            assertTrue(elapsed.isNotEmpty(), "mode $mode: the poses are banked where they happened")
            assertTrue(elapsed.all { it.endMillis - it.startMillis in setOf(5 * MIN, 15 * MIN) }, "each keeps its length")
        }
    }
}
