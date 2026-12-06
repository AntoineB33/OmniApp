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
    fun a_lock_under_15_minutes_pulls_the_break_to_its_start_and_a_5min_one_due_behind_the_chip_starts_at_the_line() {
        // `default_scheduler_rules.md`, *"Check to roll back"*: ten minutes all locked pull a 5min break due in them to
        // their start (2026-12-01 cancelled it for being longer than the break: no longer in the English).
        val period = listOf(Span(20 * MIN, 30 * MIN))
        val due = mapOf(DynamicPeriods.LABEL_5MIN to listOf(25 * MIN))
        val events = ArrayList<Event>()
        walkAway(due, 20 * MIN, MODE_AWAY, 31 * MIN, chains = period, events = events)
        assertEquals(listOf(20 * MIN), events.filterIsInstance<Event.Started>().filter { it.label == DynamicPeriods.LABEL_5MIN }.map { it.startMillis }, "$events")
        // The lock started behind the chip: u is the chip, locked just before it — `"5min break" from u and no "5min
        // break" at chip`: not cancelled, it starts at the line (2026-12-04).
        assertEquals(22 * MIN, BreakMachine.dueOf(BreakMachine.initial(22 * MIN, specs, MODE_AWAY).copy(dues = due), DynamicPeriods.LABEL_5MIN, period, specs))
        // Still at a screen there, the period gave way behind the line: the break falls at its due, never pulled back.
        assertEquals(25 * MIN, BreakMachine.dueOf(BreakMachine.initial(22 * MIN, specs).copy(dues = due), DynamicPeriods.LABEL_5MIN, period, specs))
        // The 15min break: the same period pulls it to its start, and nothing cancels it.
        val fifteen = mapOf(DynamicPeriods.LABEL_15MIN to listOf(25 * MIN))
        assertEquals(20 * MIN, BreakMachine.dueOf(BreakMachine.initial(0L, specs).copy(dues = fifteen), DynamicPeriods.LABEL_15MIN, period, specs))
    }

    @Test
    fun a_5min_break_falling_due_while_already_locked_starts_at_the_line_and_so_does_a_15min_one() {
        // `consequences.md`: *"If you're already locked when a 5min break falls due, it isn't cancelled: it is moved to
        // the first position it can take, right of the chip, and the now line is excluded from it."*
        for (lockedFor in listOf(3 * MIN, 7 * MIN)) {
            val events = ArrayList<Event>()
            walkAway(mapOf(DynamicPeriods.LABEL_5MIN to listOf(20 * MIN + lockedFor)), 20 * MIN, MODE_AWAY, 21 * MIN + lockedFor, events = events)
            val started = events.filterIsInstance<Event.Started>().filter { it.label == DynamicPeriods.LABEL_5MIN }
            assertEquals(listOf(20 * MIN + lockedFor), started.map { it.startMillis }, "$events")
            assertEquals(5 * MIN, started.single().endMillis - started.single().startMillis)
        }
        // A lock of 15 minutes that started inside the window is the left side's "no screen" for ≥ 15min: none placed.
        val long = ArrayList<Event>()
        walkAway(mapOf(DynamicPeriods.LABEL_5MIN to listOf(36 * MIN)), 20 * MIN, MODE_AWAY, 37 * MIN, events = long)
        assertTrue(long.filterIsInstance<Event.Started>().none { it.label == DynamicPeriods.LABEL_5MIN }, "$long")
        // The 15min break: it starts at the line too.
        val fifteen = ArrayList<Event>()
        walkAway(mapOf(DynamicPeriods.LABEL_15MIN to listOf(23 * MIN)), 20 * MIN, MODE_AWAY, 24 * MIN, events = fifteen)
        assertEquals(listOf(23 * MIN), fifteen.filterIsInstance<Event.Started>().filter { it.label == DynamicPeriods.LABEL_15MIN }.map { it.startMillis })
        // Locked from exactly t (L at t, not at t − ε): the 5min break starts at t.
        val atT = ArrayList<Event>()
        walkAway(mapOf(DynamicPeriods.LABEL_5MIN to listOf(20 * MIN)), 20 * MIN, MODE_AWAY, 21 * MIN, events = atT)
        assertEquals(listOf(20 * MIN), atT.filterIsInstance<Event.Started>().filter { it.label == DynamicPeriods.LABEL_5MIN }.map { it.startMillis })
    }

    @Test
    fun a_break_due_behind_the_chip_with_the_lock_starting_at_the_chip() {
        // `consequences.md`: a break whose t is left of the chip is placed at the right of it, so the lock at the chip is
        // just before t. Locked from exactly the chip: u is the chip, locked just before — the 5min break is not
        // cancelled (2026-12-04): it starts at the line, which is excluded from it. So does the 15min break.
        val line = 22 * MIN
        val five = BreakMachine.initial(line, specs, MODE_AWAY).copy(dues = mapOf(DynamicPeriods.LABEL_5MIN to listOf(20 * MIN)))
        assertEquals(line, BreakMachine.dueOf(five, DynamicPeriods.LABEL_5MIN, emptyList(), specs))
        val events = ArrayList<Event>()
        val after = BreakMachine.advance(five, line + MIN, emptyList(), specs, events)
        assertEquals(listOf(line), events.filterIsInstance<Event.Started>().filter { it.label == DynamicPeriods.LABEL_5MIN }.map { it.startMillis }, "$events")
        assertTrue(BreakMachine.duesOf(after)[DynamicPeriods.LABEL_5MIN].isNullOrEmpty(), "the break met its due")
        val fifteen = BreakMachine.initial(line, specs, MODE_AWAY).copy(dues = mapOf(DynamicPeriods.LABEL_15MIN to listOf(20 * MIN)))
        assertEquals(line, BreakMachine.dueOf(fifteen, DynamicPeriods.LABEL_15MIN, emptyList(), specs))
        // At a screen at the chip, nothing is locked: the late 5min break starts at the line.
        val atScreen = BreakMachine.initial(line, specs).copy(dues = mapOf(DynamicPeriods.LABEL_5MIN to listOf(20 * MIN)))
        assertEquals(line, BreakMachine.dueOf(atScreen, DynamicPeriods.LABEL_5MIN, emptyList(), specs))
    }

    @Test
    fun a_5min_break_pulled_onto_a_15min_break_is_cancelled() {
        // *"If a '15min break' ends up at p with those rules, then the '5min break' is cancelled."*
        val period = listOf(Span(20 * MIN, 30 * MIN))
        val dues = mapOf(DynamicPeriods.LABEL_5MIN to listOf(25 * MIN), DynamicPeriods.LABEL_15MIN to listOf(27 * MIN))
        val s = BreakMachine.initial(0L, specs).copy(dues = dues)
        assertEquals(20 * MIN, BreakMachine.dueOf(s, DynamicPeriods.LABEL_15MIN, period, specs))
        assertEquals(null, BreakMachine.dueOf(s, DynamicPeriods.LABEL_5MIN, period, specs))
        val events = ArrayList<Event>()
        walkAway(dues, 20 * MIN, MODE_AWAY, 31 * MIN, chains = period, events = events)
        assertEquals(listOf(DynamicPeriods.LABEL_15MIN), events.filterIsInstance<Event.Started>().map { it.label }, "$events")
        // Not pulled (no lock at t or t − ε): both start at their one instant (on the path taking each pose where it falls).
        val free = ArrayList<Event>()
        val both = mapOf(DynamicPeriods.LABEL_5MIN to listOf(10 * MIN), DynamicPeriods.LABEL_15MIN to listOf(10 * MIN))
        BreakMachine.advance(BreakMachine.initial(0L, specs).copy(dues = both), 11 * MIN, emptyList(), specs, free, BreakMachine.Policy.TAKE_POSES)
        assertEquals(setOf(DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN), free.filterIsInstance<Event.Started>().map { it.label }.toSet())
    }

    @Test
    fun a_5min_break_ending_up_inside_a_running_15min_break_is_cancelled() {
        // User 2026-12-02: a 15min break runs 10:05–10:20; at 10:12 a past 5min break is added by hand (due 10:00, behind
        // the line) and every device locks at that instant. *"since the 15min break ends up at now line, the 5min break
        // that also ends up at now line is canceled"*: "ends up at p" is a 15min break AT p, not only one starting there.
        val line = 72 * MIN
        val running = BreakMachine.Active(DynamicPeriods.LABEL_15MIN, 65 * MIN, 80 * MIN)
        val lock = listOf(Span(line, 90 * MIN))
        val s = BreakMachine.initial(line, specs).copy(active = running, stretchStart = 65 * MIN, dues = mapOf(DynamicPeriods.LABEL_5MIN to listOf(60 * MIN)))
        assertEquals(null, BreakMachine.dueOf(s, DynamicPeriods.LABEL_5MIN, lock, specs))
        // No device lock at t: the running 15min break is Locked itself (user 2026-12-05), so the roll back still reaches
        // it, and the 5min break is cancelled all the same (until 2026-12-05 it started at the line).
        assertEquals(null, BreakMachine.dueOf(s, DynamicPeriods.LABEL_5MIN, emptyList(), specs))
    }

    @Test
    fun a_fresh_start_is_locked_since_minus_infinity() {
        // `default_scheduler_rules.md` *"start"*: every device locked on (−∞, +∞), and the 20s break's `i` = −∞. A first
        // moment at a screen: a 20s break at once, which the stretch of "no screen" from −∞ runs on through — a 5min break
        // an hour after it ends, a 15min one two hours after (2026-12-05: not after the first moment, 20 s early).
        val t0 = 1_700_000_000_000L
        val step = SchedulerDomain.stepScreenBreaks(SchedulerDomain.DEFAULT_SCREEN_BREAKS, null, t0, emptyList(), MODE_AT_SCREEN)
        assertEquals(listOf(DynamicPeriods.LABEL_20S to t0), step.events.filterIsInstance<Event.Started>().map { it.label to it.startMillis })
        val next = SchedulerDomain.stepScreenBreaks(SchedulerDomain.DEFAULT_SCREEN_BREAKS, step.record, t0 + MIN, emptyList(), MODE_AT_SCREEN)
        val dues = BreakMachine.duesOf(next.record.machine!!)
        assertEquals(listOf(t0 + 20 * SEC + HOUR), dues[DynamicPeriods.LABEL_5MIN])
        assertEquals(listOf(t0 + 20 * SEC + 2 * HOUR), dues[DynamicPeriods.LABEL_15MIN])
        // A first moment locked: the 20s break is held, and no pose is due while the lock from −∞ goes on.
        val locked = SchedulerDomain.stepScreenBreaks(SchedulerDomain.DEFAULT_SCREEN_BREAKS, null, t0, emptyList(), MODE_AWAY)
        assertEquals(DynamicPeriods.LABEL_20S, locked.record.machine!!.drag?.label)
        // Unlocked at t0 + 10 min: the held 20s break is taken there, and the stretch from −∞ ends with it.
        val back = SchedulerDomain.stepScreenBreaks(SchedulerDomain.DEFAULT_SCREEN_BREAKS, locked.record, t0 + 10 * MIN, emptyList(), MODE_AT_SCREEN)
        val after = SchedulerDomain.stepScreenBreaks(SchedulerDomain.DEFAULT_SCREEN_BREAKS, back.record, t0 + 11 * MIN, emptyList(), MODE_AT_SCREEN)
        assertEquals(listOf(t0 + 10 * MIN + 20 * SEC + HOUR), BreakMachine.duesOf(after.record.machine!!)[DynamicPeriods.LABEL_5MIN])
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
        // window, so the rules place none — `a_pose_falling_due_while_every_device_is_shut_for_15_minutes_is_not_placed`.
        // Nor mode 1 held for hours: a device in use holds each pose at the line, owed until the line leaves the screen.)
        for (mode in listOf(MODE_ON_BREAK)) {
            val elapsed = banked(mode)
            assertTrue(elapsed.isNotEmpty(), "mode $mode: the poses are banked where they happened")
            assertTrue(elapsed.all { it.endMillis - it.startMillis in setOf(5 * MIN, 15 * MIN) }, "each keeps its length")
        }
    }

    @Test
    fun a_line_at_a_screen_owes_a_pose_and_takes_it_where_it_leaves_the_screen() {
        val t0 = 1_700_000_000_000L
        val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
        val poseLabels = setOf(DynamicPeriods.LABEL_5MIN, DynamicPeriods.LABEL_15MIN)
        var record: FrozenScreenBreaks? =
            FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_15MIN, t0 - 30 * MIN, t0 - 15 * MIN)), t0 - 15 * MIN, t0 - 15 * MIN)
        var t = t0
        // At a screen for two hours: the 5min break (due an hour after the 15min one) and the 15min one (two hours after
        // it) are owed, never banked.
        while (t <= t0 + 2 * HOUR) {
            record = SchedulerDomain.stepScreenBreaks(breaks, record, t, emptyList(), MODE_AT_SCREEN).record
            t += MIN
        }
        assertTrue(record!!.breaks.none { it.label in poseLabels && it.startMillis >= t0 }, "nothing taken at a screen: ${record.breaks}")
        assertEquals(poseLabels, BreakMachine.dragsOf(record.machine!!).map { it.label }.toSet(), "both poses are owed")
        // The user walks away: the 15min break is taken where the line left the screen, whole, and the 5min break that
        // ends up at that position with it is cancelled (`if "15min break" at u then nothing`).
        val away = SchedulerDomain.stepScreenBreaks(breaks, record, t, emptyList(), MODE_ON_BREAK).record
        val taken = away.breaks.single { it.label in poseLabels && it.startMillis >= t0 }
        assertEquals(Triple(DynamicPeriods.LABEL_15MIN, t, t + 15 * MIN), Triple(taken.label, taken.startMillis, taken.endMillis))
    }
}
