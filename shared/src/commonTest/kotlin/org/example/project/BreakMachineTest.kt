package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.BreakMachine.Event
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_15MIN
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_20S
import org.example.project.scheduler.domain.DynamicPeriods.LABEL_5MIN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AT_SCREEN
import org.example.project.scheduler.domain.DynamicPeriods.MODE_AWAY
import org.example.project.scheduler.domain.DynamicPeriods.MODE_ON_BREAK
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * `docs/scheduler/default_scheduler_rules.md` § *screen break constraints*, one clause at a time, against the break machine
 * ([BreakMachine]) — the one place the three screen breaks are placed, driven forward by the line.
 */
class BreakMachineTest {

    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val T0 = 1_000_000_000_000L

    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)
    private fun len(label: String) = specs.first { it.label == label }.durationMillis

    /**
     * The line moving to [to]. By default it takes each pose where it falls ([BreakMachine.Policy.TAKE_POSES], the path the
     * plan is built around), so the clauses on WHERE the breaks fall read the same at a screen as away; the line itself
     * holds a pose at a screen ([BreakMachine.Policy.HOLD]: `a_line_at_a_screen_holds_a_pose_at_the_line…`).
     */
    private fun run(
        state: BreakMachine.State,
        to: Long,
        chains: List<Span> = emptyList(),
        events: MutableList<Event> = ArrayList(),
        policy: BreakMachine.Policy = BreakMachine.Policy.TAKE_POSES,
    ): BreakMachine.State = BreakMachine.advance(state, to, chains, specs, events, policy)

    private fun started(events: List<Event>) = events.filterIsInstance<Event.Started>()

    /** A line at [at] in [mode] whose anchors made these dues. */
    private fun withDues(at: Long, vararg dues: Pair<String, Long>, mode: Int = MODE_AT_SCREEN) =
        BreakMachine.initial(at, specs, mode).copy(dues = dues.groupBy({ it.first }, { it.second }))

    @Test
    fun the_default_breaks_are_the_rules_lengths_and_gaps() {
        val byLabel = specs.associateBy { it.label }
        assertEquals(20 * SEC to 20 * MIN, byLabel.getValue(LABEL_20S).let { it.durationMillis to it.cadenceMillis })
        assertEquals(5 * MIN to HOUR, byLabel.getValue(LABEL_5MIN).let { it.durationMillis to it.cadenceMillis })
        assertEquals(15 * MIN to 2 * HOUR, byLabel.getValue(LABEL_15MIN).let { it.durationMillis to it.cadenceMillis })
    }

    @Test
    fun with_no_anchor_there_is_no_break() {
        // "The three screen breaks … can't be placed by the scheduler outside of those rules": no 20s break, no 5min
        // break, no 15 minutes of "no screen" behind the line — nothing to place one after.
        val s = BreakMachine.initial(T0, specs)
        for (label in listOf(LABEL_20S, LABEL_5MIN, LABEL_15MIN)) assertNull(BreakMachine.dueOf(s, label, emptyList(), specs), label)
        assertNull(BreakMachine.nextEventMillis(s, emptyList(), specs))
        val events = ArrayList<Event>()
        run(s, T0 + 10 * HOUR, events = events)
        assertTrue(events.isEmpty(), "$events")
    }

    @Test
    fun each_20s_break_makes_the_next_20_minutes_after_it_and_a_line_at_a_screen_is_covered_inside_it() {
        val events = ArrayList<Event>()
        val inside = run(withDues(T0, LABEL_20S to T0 + 20 * MIN), T0 + 20 * MIN + 5 * SEC, events = events)
        assertEquals(listOf(Event.Started(LABEL_20S, T0 + 20 * MIN, T0 + 20 * MIN + 20 * SEC)), started(events))
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(inside), "the three screen breaks induce 'no screen'")
        val after = run(inside, T0 + 21 * MIN)
        assertEquals(MODE_AT_SCREEN, BreakMachine.effectiveMode(after))
        assertEquals(T0 + 40 * MIN + 20 * SEC, BreakMachine.dueOf(after, LABEL_20S, emptyList(), specs))
        assertNull(BreakMachine.dueOf(after, LABEL_5MIN, emptyList(), specs), "a 20s break anchors no 5min break")
    }

    @Test
    fun a_line_at_a_screen_holds_a_pose_at_the_line_and_takes_it_where_it_leaves_the_screen() {
        // The mode rules at the chip (scheduler_requirements.md): a device in use puts neither "no computer unlocked" nor
        // "not on computer" there, so no "no screen" and no pose. Mode rules win: the pose gives way at the chip and stands
        // at `]line; line + 5min]` ("5min break" on [l, l + 5min] from what is left of it) — owed, announced once.
        val events = ArrayList<Event>()
        val held = run(withDues(T0, LABEL_5MIN to T0 + HOUR), T0 + HOUR + 3 * MIN, events = events, policy = BreakMachine.Policy.HOLD)
        assertEquals<List<Event>>(listOf(Event.Owed(LABEL_5MIN, T0 + HOUR)), events)
        assertEquals(LABEL_5MIN, held.drag?.label)
        assertEquals(MODE_AT_SCREEN, BreakMachine.effectiveMode(held), "the line is at the screen, never inside the pose")
        assertEquals(
            listOf(BreakMachine.Placed(LABEL_5MIN, T0 + HOUR + 3 * MIN, T0 + HOUR + 8 * MIN, openStart = true)),
            BreakMachine.predict(held, T0 + HOUR + 4 * MIN, emptyList(), specs).filter { it.label == LABEL_5MIN },
            "drawn ahead of the line",
        )
        // The device locks at 1 h 10: the pose is taken there, the first position "no screen" gives it.
        events.clear()
        val locked = BreakMachine.switchMode(run(held, T0 + HOUR + 10 * MIN, policy = BreakMachine.Policy.HOLD), MODE_AWAY, emptyList(), specs, events)
        assertEquals(listOf(Event.Started(LABEL_5MIN, T0 + HOUR + 10 * MIN, T0 + HOUR + 15 * MIN, fromDrag = true)), started(events))
        assertNull(locked.drag)
        val after = run(BreakMachine.switchMode(run(locked, T0 + HOUR + 15 * MIN), MODE_AT_SCREEN, emptyList(), specs), T0 + HOUR + 16 * MIN)
        assertEquals(T0 + HOUR + 15 * MIN + HOUR, BreakMachine.dueOf(after, LABEL_5MIN, emptyList(), specs), "every 5min break: one an hour after it")
    }

    @Test
    fun a_line_taking_each_pose_where_it_falls_enters_a_5min_break_there() {
        val events = ArrayList<Event>()
        val s = run(withDues(T0, LABEL_5MIN to T0 + HOUR), T0 + HOUR + 3 * MIN, events = events)
        assertEquals(listOf(Event.Started(LABEL_5MIN, T0 + HOUR, T0 + HOUR + 5 * MIN)), started(events))
        assertNull(s.drag)
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(s))
        val after = run(s, T0 + HOUR + 6 * MIN)
        assertEquals(T0 + HOUR + 5 * MIN + HOUR, BreakMachine.dueOf(after, LABEL_5MIN, emptyList(), specs), "every 5min break: one an hour after it")
        assertNull(BreakMachine.dueOf(after, LABEL_15MIN, emptyList(), specs), "five minutes of 'no screen' anchor no 15min break")
    }

    @Test
    fun a_15min_break_is_15_minutes_of_no_screen_so_a_5min_break_comes_an_hour_after_it_and_a_15min_one_two() {
        val events = ArrayList<Event>()
        val s = run(withDues(T0, LABEL_15MIN to T0 + HOUR), T0 + HOUR + 20 * MIN, events = events)
        val end = T0 + HOUR + 15 * MIN
        assertEquals(listOf(end + HOUR), BreakMachine.duesOf(s)[LABEL_5MIN])
        assertEquals(listOf(end + 2 * HOUR), BreakMachine.duesOf(s)[LABEL_15MIN])
    }

    @Test
    fun a_5min_and_a_15min_break_due_at_one_instant_both_start_there() {
        // No chain rule: an element type cannot be present twice at one position, two types can.
        val events = ArrayList<Event>()
        val s = run(withDues(T0, LABEL_15MIN to T0 + HOUR, LABEL_5MIN to T0 + HOUR), T0 + HOUR + MIN, events = events)
        assertEquals(setOf(LABEL_5MIN, LABEL_15MIN), started(events).map { it.label }.toSet())
        assertEquals(2, BreakMachine.activesOf(s).size, "the two overlap")
    }

    @Test
    fun a_20s_break_falling_inside_a_pose_waits_for_its_end() {
        // `"20s break" from x where not Locked at x`, and a 5min break is Locked (user 2026-12-05: the or tie-breaker's
        // leftmost operand): the 20s break due at 12 min starts where the pose ends, never inside it.
        val events = ArrayList<Event>()
        run(withDues(T0, LABEL_5MIN to T0 + 10 * MIN, LABEL_20S to T0 + 12 * MIN), T0 + 20 * MIN, events = events)
        assertEquals(listOf(LABEL_5MIN to T0 + 10 * MIN, LABEL_20S to T0 + 15 * MIN), started(events).map { it.label to it.startMillis })
    }

    @Test
    fun one_break_for_all_the_past_intervals_an_hour_after_the_latest() {
        // A 5min break ending at T0, then 15 minutes of "no screen" ending 20 minutes later: ONE 5min break, an hour after
        // the latest — and it is the next one's i in its turn.
        val s = BreakMachine.absorbHistory(
            BreakMachine.initial(T0 + 30 * MIN, specs), emptyList(), specs,
            banked = listOf(BankedBreak(LABEL_5MIN, T0 - 5 * MIN, T0)),
            stretches = listOf(Span(T0 + 5 * MIN, T0 + 20 * MIN)),
        )
        assertEquals(listOf(T0 + 80 * MIN), BreakMachine.duesOf(s)[LABEL_5MIN])
        val events = ArrayList<Event>()
        val after = run(s, T0 + 3 * HOUR, events = events)
        // The one due at 145 min falls inside the 15min break started at 140 min: its 15 minutes of "no screen" are in that
        // due's window, so it places nothing (R5); the 20s break due inside it waits for its end (Locked) and, being "no
        // screen" itself, carries the stretch on: it ends at 155 min 20 s, the latest i.
        assertEquals(listOf(T0 + 80 * MIN), started(events).filter { it.label == LABEL_5MIN }.map { it.startMillis })
        assertEquals(listOf(T0 + 215 * MIN + 20 * SEC), BreakMachine.duesOf(after)[LABEL_5MIN])
    }

    @Test
    fun a_20s_break_due_while_every_device_is_shut_is_held_and_taken_where_that_ends() {
        // "verifies not ('all computer shut' and 'all phone shut')": mode 2 is every device locked.
        val away = withDues(T0, LABEL_20S to T0 + 20 * MIN, mode = MODE_AWAY)
        val events = ArrayList<Event>()
        val s = run(away, T0 + 25 * MIN, events = events)
        assertTrue(started(events).isEmpty())
        assertEquals(LABEL_20S, s.drag?.label)
        val onBreak = BreakMachine.switchMode(s, MODE_ON_BREAK, emptyList(), specs, events)
        assertEquals(Event.Started(LABEL_20S, T0 + 25 * MIN, T0 + 25 * MIN + 20 * SEC), started(events).single())
        assertNotNull(onBreak.active)
    }

    @Test
    fun the_20s_break_taken_on_return_from_a_night_ends_the_rest_and_both_poses_follow_it_once() {
        val night = run(withDues(T0, LABEL_20S to T0 + 20 * MIN, mode = MODE_AWAY), T0 + 10 * HOUR)
        assertEquals(LABEL_20S, night.drag?.label)
        val back = BreakMachine.switchMode(night, MODE_AT_SCREEN, emptyList(), specs)
        assertEquals(LABEL_20S, back.active?.label)
        assertEquals(T0 + 10 * HOUR, back.active?.startMillis)
        val after = run(back, T0 + 10 * HOUR + MIN)
        val rested = T0 + 10 * HOUR + 20 * SEC
        // The 20s break is "no screen": the night and it are one stretch, anchoring each pose once, from its end.
        assertEquals(listOf(rested + HOUR), BreakMachine.duesOf(after)[LABEL_5MIN])
        assertEquals(listOf(rested + 2 * HOUR), BreakMachine.duesOf(after)[LABEL_15MIN])
        assertEquals(listOf(rested + 20 * MIN), BreakMachine.duesOf(after)[LABEL_20S])
    }

    @Test
    fun a_pose_due_in_a_long_no_screen_period_ahead_is_not_placed() {
        // (R5)/(R6): the night is "no screen" for 15 minutes and more inside (r, r + gap) — the `i` that made the due
        // places nothing, and the night's own end anchors the next break.
        val night = Span(T0 + 90 * MIN, T0 + 9 * HOUR)
        val chains = listOf(night)
        val s = withDues(T0, LABEL_20S to T0 + 20 * MIN, LABEL_5MIN to T0 + 2 * HOUR, LABEL_15MIN to T0 + 2 * HOUR)
        val placed = BreakMachine.predictExpected(s, T0 + 12 * HOUR, chains, specs)
        val inNight = placed.filter { it.startMillis >= night.startMillis && it.startMillis < night.endMillis }
        assertEquals(emptyList(), inNight, "$placed")
        // The 20s break falling in the night waits for it to end, and ends the rest: the poses an hour after it.
        val after = placed.filter { it.startMillis >= night.endMillis }
        assertEquals(night.endMillis, after.first { it.label == LABEL_20S }.startMillis)
        val rested = night.endMillis + len(LABEL_20S)
        assertEquals(rested + HOUR, after.first { it.label == LABEL_5MIN }.startMillis)
        assertEquals(rested + 2 * HOUR, after.first { it.label == LABEL_15MIN }.startMillis)
    }

    @Test
    fun a_line_staying_at_a_screen_into_a_long_no_screen_period_takes_each_pose_at_its_due() {
        // Account 3, 2026-11-30: the line at a screen walked into the hour before bed (a known "no screen" running into
        // the night) and a 15min break started at the first 20s break inside it — 21:00, then 22:01, 42 minutes after
        // the last 15min break ended. Behind a line at a screen that period has given way, so nothing of it is in
        // (r, r + gap): each pose falls at its own due, wherever the machine happens to step.
        val night = Span(T0 + 30 * MIN, T0 + 9 * HOUR)
        val chains = listOf(night)
        val s = withDues(T0, LABEL_20S to T0 + 31 * MIN, LABEL_5MIN to T0 + HOUR, LABEL_15MIN to T0 + 2 * HOUR)
        val events = ArrayList<Event>()
        val after = run(s, T0 + 2 * HOUR + MIN, chains, events)
        val poses = started(events).filter { it.label != LABEL_20S }.map { it.label to it.startMillis }
        assertEquals(listOf(LABEL_5MIN to T0 + HOUR, LABEL_15MIN to T0 + 2 * HOUR), poses, "$events")
        // Stepped one minute at a time, the same breaks.
        var stepped = s
        val stepEvents = ArrayList<Event>()
        var t = T0
        while (t < T0 + 2 * HOUR + MIN) {
            t += MIN
            stepped = run(stepped, t, chains, stepEvents)
        }
        assertEquals(started(events), started(stepEvents))
        assertEquals(BreakMachine.duesOf(after), BreakMachine.duesOf(stepped))
        // Still at a screen two hours on, the next 15min break comes two hours after this one's stretch ended: nothing
        // "took" it. (The 20s break due in the 15min break starts at its end and carries the stretch 20 s on.)
        val later = ArrayList<Event>()
        run(after, T0 + 4 * HOUR + 16 * MIN, chains, later)
        assertTrue(started(later).any { it.label == LABEL_15MIN && it.startMillis == T0 + 4 * HOUR + 15 * MIN + 20 * SEC }, "$later")
    }

    @Test
    fun the_probable_path_has_a_line_at_a_screen_inside_tonight_at_the_chip_only_then_away_in_each_night() {
        // User rule 2026-12-01: the plan is built on the probable path. A line at a screen INSIDE tonight is at a screen
        // at the chip only: the night ahead of it is the generated script's, Locked (default_scheduler_rules.md; until
        // 2026-12-05 it was held at a screen to the night's end, drawing poses all night and moving the next day's).
        // No pose in any night; the day after tonight starts its chain from tonight's end.
        val night = { d: Int -> Span(T0 + d * 24 * HOUR - HOUR, T0 + d * 24 * HOUR + 7 * HOUR) }
        val chains = (0..2).map(night)
        val s = withDues(T0, LABEL_5MIN to T0 + HOUR, LABEL_15MIN to T0 + 2 * HOUR)
        val placed = BreakMachine.predictExpected(s, T0 + 3 * 24 * HOUR, chains, specs).filter { it.label != LABEL_20S }
        val morning = placed.filter { it.startMillis >= night(0).endMillis }.map { it.label to it.startMillis }
        assertEquals(listOf(LABEL_5MIN to night(0).endMillis + HOUR, LABEL_15MIN to night(0).endMillis + 2 * HOUR), morning.take(2), "$placed")
        for (d in 0..2) {
            assertTrue(placed.none { it.startMillis >= night(d).startMillis && it.startMillis < night(d).endMillis }, "night $d: $placed")
        }
        // And what the plan is built around is what the calendar draws.
        assertTrue(placed.any { it.startMillis >= night(0).endMillis && it.startMillis < night(1).startMillis }, "the days have poses")
    }

    @Test
    fun a_line_shut_inside_a_long_no_screen_period_places_no_pose_there() {
        val night = Span(T0 + 30 * MIN, T0 + 9 * HOUR)
        val s = withDues(T0 + 40 * MIN, LABEL_5MIN to T0 + HOUR, LABEL_15MIN to T0 + 2 * HOUR, mode = MODE_AWAY)
        val events = ArrayList<Event>()
        run(s, T0 + 3 * HOUR, listOf(night), events)
        assertTrue(started(events).none { it.label != LABEL_20S }, "$events")
    }

    @Test
    fun a_pose_due_in_a_short_all_shut_period_ahead_starts_at_its_start() {
        // (R5): all shut at t, no longer than the break — the break goes to the period's start.
        val shut = Span(T0 + 117 * MIN, T0 + 122 * MIN)
        val s = withDues(T0, LABEL_5MIN to T0 + 2 * HOUR)
        val placed = BreakMachine.predictExpected(s, T0 + 3 * HOUR, listOf(shut), specs)
        assertEquals(shut.startMillis, placed.first { it.label == LABEL_5MIN }.startMillis, "$placed")
        // Longer than the break but under 15 minutes: pulled to its start too ("Check to roll back"; the 2026-12-01
        // "longer than the break cancels it" is no longer in the English).
        val longer = Span(T0 + 115 * MIN, T0 + 125 * MIN)
        val pulled = BreakMachine.predictExpected(s, T0 + 3 * HOUR, listOf(longer), specs)
        assertEquals(longer.startMillis, pulled.first { it.label == LABEL_5MIN }.startMillis, "$pulled")
    }

    @Test
    fun a_pose_falling_due_while_every_device_is_shut_for_15_minutes_is_not_placed() {
        // The line itself is the long "no screen": it is in (r, r + 1h), so the due places nothing; its end anchors.
        val s = withDues(T0, LABEL_5MIN to T0 + 20 * MIN, mode = MODE_AWAY)
        val events = ArrayList<Event>()
        val away = run(s, T0 + 40 * MIN, events = events)
        assertTrue(events.none { it is Event.Started }, "$events")
        val back = run(BreakMachine.switchMode(away, MODE_AT_SCREEN, emptyList(), specs), T0 + 41 * MIN)
        assertEquals(listOf(T0 + 40 * MIN + HOUR), BreakMachine.duesOf(back)[LABEL_5MIN])
    }

    @Test
    fun a_5min_break_due_inside_a_running_15min_break_is_not_placed() {
        // (R5): the 15min break is 15 minutes of "no screen" in the 5min due's window. Its end anchors the next one.
        val events = ArrayList<Event>()
        val s = withDues(T0, LABEL_15MIN to T0, LABEL_5MIN to T0 + 5 * MIN)
        val after = run(s, T0 + 16 * MIN, events = events)
        assertEquals(listOf(LABEL_15MIN), events.filterIsInstance<Event.Started>().map { it.label }, "$events")
        assertEquals(listOf(T0 + 15 * MIN + HOUR), BreakMachine.duesOf(after)[LABEL_5MIN])
    }

    @Test
    fun look_away_now_is_a_20s_break_and_makes_the_next_one() {
        val events = ArrayList<Event>()
        val s = BreakMachine.conduct(BreakMachine.initial(T0 + 5 * MIN, specs), emptyList(), specs, events)
        assertEquals(Event.Started(LABEL_20S, T0 + 5 * MIN, T0 + 5 * MIN + 20 * SEC, conducted = true), events.single())
        assertEquals(MODE_ON_BREAK, BreakMachine.effectiveMode(s))
        val after = run(s, T0 + 6 * MIN)
        assertEquals(listOf(T0 + 25 * MIN + 20 * SEC), BreakMachine.duesOf(after)[LABEL_20S])
    }

    @Test
    fun history_learned_of_late_adds_its_anchors_and_its_breaks_meet_their_dues() {
        val s = BreakMachine.initial(T0 + 3 * HOUR, specs)
        // A 7-minute pause is no anchor; a 16-minute one is.
        val short = BreakMachine.absorbHistory(s, emptyList(), specs, stretches = listOf(Span(T0, T0 + 7 * MIN)))
        assertTrue(BreakMachine.duesOf(short).keys.none { it != LABEL_20S }, "${BreakMachine.duesOf(short)}")
        val pause = Span(T0, T0 + 16 * MIN)
        val long = BreakMachine.absorbHistory(s, emptyList(), specs, stretches = listOf(pause))
        assertEquals(listOf(pause.endMillis + HOUR), BreakMachine.duesOf(long)[LABEL_5MIN])
        assertEquals(listOf(pause.endMillis + 2 * HOUR), BreakMachine.duesOf(long)[LABEL_15MIN])
        // A 5min break banked after that due met it — and is an anchor in its turn.
        val banked = listOf(BankedBreak(LABEL_5MIN, T0 + 80 * MIN, T0 + 85 * MIN))
        val met = BreakMachine.absorbHistory(s, emptyList(), specs, banked = banked, stretches = listOf(pause))
        assertEquals(listOf(T0 + 85 * MIN + HOUR), BreakMachine.duesOf(met)[LABEL_5MIN])
    }

    @Test
    fun a_rebuild_keeps_only_what_history_holds() {
        val carried = withDues(T0 + 3 * HOUR, LABEL_5MIN to T0 + 4 * HOUR, LABEL_20S to T0 + 3 * HOUR + 5 * MIN)
        val rebuilt = BreakMachine.rebuildFromHistory(carried, emptyList(), specs, banked = listOf(BankedBreak(LABEL_20S, T0 + 2 * HOUR, T0 + 2 * HOUR + 20 * SEC)))
        assertEquals(mapOf(LABEL_20S to listOf(T0 + 2 * HOUR + 20 * SEC + 20 * MIN)), BreakMachine.duesOf(rebuilt))
    }

    @Test
    fun a_row_an_older_build_wrote_reads_its_bars_as_dues() {
        val old = BreakMachine.State(T0, MODE_AT_SCREEN, bars = mapOf(LABEL_20S to T0 + MIN, LABEL_5MIN to Long.MIN_VALUE))
        assertEquals(mapOf(LABEL_20S to listOf(T0 + MIN)), BreakMachine.duesOf(old))
        val events = ArrayList<Event>()
        run(old, T0 + 2 * MIN, events = events)
        assertEquals(listOf(LABEL_20S), started(events).map { it.label })
    }

    @Test
    fun the_plan_for_a_line_staying_at_a_screen_meets_every_break() {
        // The plan's path: the line takes each pose where it falls (it holds one only at the screen it is at).
        val placed = BreakMachine.predict(
            withDues(T0, LABEL_20S to T0 + 20 * MIN, LABEL_5MIN to T0 + HOUR), T0 + 3 * HOUR, emptyList(), specs, BreakMachine.Policy.TAKE_POSES,
        )
        assertEquals(listOf(T0 + HOUR, T0 + 2 * HOUR + 5 * MIN), placed.filter { it.label == LABEL_5MIN }.map { it.startMillis })
        assertTrue(placed.count { it.label == LABEL_20S } >= 7, "$placed")
        assertTrue(placed.none { it.openStart })
    }

    @Test
    fun two_poses_held_at_a_screen_round_trip_and_a_5min_one_gives_way_to_the_15min_one_where_the_line_leaves() {
        val hold = BreakMachine.Policy.HOLD
        val events = ArrayList<Event>()
        val held = run(withDues(T0, LABEL_15MIN to T0 + HOUR, LABEL_5MIN to T0 + HOUR + MIN), T0 + HOUR + 5 * MIN, events = events, policy = hold)
        assertEquals(listOf(LABEL_15MIN, LABEL_5MIN), events.filterIsInstance<Event.Owed>().map { it.label })
        assertEquals(setOf(LABEL_15MIN, LABEL_5MIN), BreakMachine.dragsOf(held).map { it.label }.toSet())
        val json = Json { ignoreUnknownKeys = true }
        val back = json.decodeFromString(BreakMachine.State.serializer(), json.encodeToString(BreakMachine.State.serializer(), held))
        assertEquals(held, back)
        // An older row, without the field, holds none besides `drag`.
        val older = json.encodeToString(BreakMachine.State.serializer(), held).replace(Regex(""","moreDrags":\[[^\]]*\]"""), "")
        assertTrue("moreDrags" !in older, "the fixture must have written the field")
        assertEquals(emptyList(), json.decodeFromString(BreakMachine.State.serializer(), older).moreDrags)
        // `if "15min break" at u then nothing`: the line locks, the 15min break starts there and the 5min one is cancelled.
        events.clear()
        val locked = BreakMachine.switchMode(held, MODE_AWAY, emptyList(), specs, events)
        assertEquals(listOf(LABEL_15MIN to T0 + HOUR + 5 * MIN), started(events).map { it.label to it.startMillis })
        assertTrue(BreakMachine.dragsOf(locked).isEmpty())
    }

    @Test
    fun the_machine_round_trips_through_its_persisted_form() {
        val s = run(withDues(T0, LABEL_15MIN to T0 + HOUR, LABEL_5MIN to T0 + HOUR), T0 + HOUR + 3 * MIN)
        assertEquals(2, BreakMachine.activesOf(s).size)
        val json = Json.encodeToString(BreakMachine.State.serializer(), s)
        assertEquals(s, Json.decodeFromString(BreakMachine.State.serializer(), json))
    }

    @Test
    fun moving_the_line_in_steps_or_at_once_gives_the_same_state() {
        val start = withDues(T0, LABEL_20S to T0 + 20 * MIN, LABEL_5MIN to T0 + HOUR, LABEL_15MIN to T0 + 2 * HOUR)
        val once = run(start, T0 + 5 * HOUR)
        var stepped = start
        var t = T0
        while (t < T0 + 5 * HOUR) {
            t += 37 * SEC
            stepped = run(stepped, minOf(t, T0 + 5 * HOUR))
        }
        assertEquals(once, stepped)
    }
}
