package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.RestrictivePeriod
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * **where the 20 s, the 5 min and the 15 min breaks
 * go**, as the app reads it — the break machine's placement ([SchedulerDomain.screenBreakPanels] for what is drawn,
 * [SchedulerDomain.breaksTheLineWillMeet] for what the plan is built around), the banked record behind the line and
 * the cues. The machine's own transitions, one requirement each, are `BreakMachineTest`.
 */
class DynamicPeriodsTest {

    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val NOW = 1_000_000_000_000L

    private val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
    private val lookAway = breaks.first { it.durationMillis == 20 * SEC }.title
    private val pose5 = breaks.first { it.durationMillis == 5 * MIN }.title
    private val pose15 = breaks.first { it.durationMillis == 15 * MIN }.title

    /**
     * The breaks as drawn from a line at [NOW] whose record is [frozen] — by default one break of each kind ending at
     * [NOW] ([anchoredRecord]): the rules place none without an `i` to count from.
     */
    private fun place(
        toMillis: Long = NOW + 6 * HOUR,
        periods: List<RestrictivePeriod> = emptyList(),
        sides: List<ScreenBreak> = breaks,
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        frozen: FrozenScreenBreaks? = anchoredRecord(NOW, sides),
    ): List<TaskPanel> = SchedulerDomain.screenBreakPanels(sides, NOW, toMillis, periods, mode, frozen = frozen)

    private fun starts(panels: List<TaskPanel>, title: String) =
        panels.filter { it.title == title }.map { it.startEpochMillis - NOW }

    /** The line moved from [fromMillis] to [toMillis] in [mode], one step every [stepMillis]: the record it banks and every transition. */
    private fun walkLine(
        fromMillis: Long,
        toMillis: Long,
        mode: Int = DynamicPeriods.MODE_AT_SCREEN,
        sides: List<ScreenBreak> = breaks,
        stepMillis: Long = 10 * SEC,
    ): Pair<FrozenScreenBreaks?, List<BreakMachine.Event>> {
        var record: FrozenScreenBreaks? = anchoredRecord(fromMillis, sides)
        val events = ArrayList<BreakMachine.Event>()
        var t = fromMillis
        while (t <= toMillis) {
            val step = SchedulerDomain.stepScreenBreaks(sides, record, t, emptyList(), mode)
            record = step.record
            events += step.events
            t += stepMillis
        }
        return record to events
    }

    // ----- the three bars -----------------------------------------------------------------------

    /** Twenty minutes after the last one, or where the rest those twenty minutes end in begins (*"Check to roll back"*). */
    @Test
    fun after_a_20s_period_there_is_no_20s_period_for_twenty_minutes() {
        val panels = place()
        assertTrue(panels.isNotEmpty(), "the placement must produce something to be about")
        val rests = panels.filter { it.title != lookAway }
        for (i in panels.indices) {
            for (j in i + 1 until panels.size) {
                // Only the end of a 20 s period bars the next one (requirements 2026-10-05), not the end of a pose.
                if (panels[j].title != lookAway || panels[i].title != lookAway) continue
                val gap = panels[j].startEpochMillis - panels[i].endEpochMillis
                val due = panels[i].endEpochMillis + DynamicPeriods.BAR_20S_AFTER_20S_MILLIS
                assertTrue(
                    gap >= DynamicPeriods.BAR_20S_AFTER_20S_MILLIS || gap < 0 || rests.any { it.startEpochMillis == panels[j].startEpochMillis && due <= it.endEpochMillis },
                    "a 20 s period fell ${gap / 1000}s after a 20 s period ending at " +
                        "${(panels[i].endEpochMillis - NOW) / 1000}s",
                )
            }
        }
    }

    @Test
    fun after_a_five_minute_rest_stretch_there_is_no_5min_period_for_an_hour() {
        val panels = place()
        val fiveMinStarts = starts(panels, pose5)
        assertTrue(fiveMinStarts.isNotEmpty(), "the 5 min period must appear at all")
        for (panel in panels) {
            val length = panel.endEpochMillis - panel.startEpochMillis
            // A 5 min break, or a 15 minute "no screen" (default_scheduler_rules.md) bars it.
            if (length < DynamicPeriods.STRETCH_LONG_MILLIS && panel.title != pose5) continue
            for (start in fiveMinStarts.map { it + NOW }) {
                if (start <= panel.endEpochMillis) continue
                assertTrue(
                    start - panel.endEpochMillis >= DynamicPeriods.BAR_5MIN_AFTER_STRETCH_MILLIS,
                    "a 5 min period fell ${(start - panel.endEpochMillis) / 60000}min after a rest stretch",
                )
            }
        }
    }

    @Test
    fun after_a_fifteen_minute_rest_stretch_there_is_no_15min_period_for_two_hours() {
        val panels = place(toMillis = NOW + 12 * HOUR)
        val long = panels.filter { it.title == pose15 }.map { it.startEpochMillis }
        assertTrue(long.size >= 2, "the case needs two 15 min periods to be about")
        for (i in 0 until long.size - 1) {
            val end = long[i] + 15 * MIN
            assertTrue(
                long[i + 1] - end >= DynamicPeriods.BAR_15MIN_AFTER_LONG_MILLIS,
                "two 15 min periods only ${(long[i + 1] - end) / 60000}min apart",
            )
        }
    }

    @Test
    fun a_sleep_ahead_holds_no_break_and_the_poses_count_from_its_end() {
        val nap = RestrictivePeriod(NOW + 10 * MIN, NOW + 40 * MIN, PeriodKinds.SLEEP, "Sleep")
        val panels = place(periods = listOf(nap))
        assertTrue(starts(panels, lookAway).none { it in 10 * MIN until 40 * MIN })
        // The sleep stands for a 20s break: the next is 20 minutes after its end.
        val restEnd = 40 * MIN
        assertEquals(restEnd + 20 * MIN, starts(panels, lookAway).minOrNull())
        assertEquals(restEnd + HOUR, starts(panels, pose5).minOrNull())
        assertEquals(restEnd + DynamicPeriods.BAR_15MIN_AFTER_LONG_MILLIS, starts(panels, pose15).minOrNull())
    }

    // ----- one element type at a position -------------------------------------------------------

    @Test
    fun no_two_breaks_of_one_kind_ever_overlap() {
        // An element type cannot be present twice at one position (breaks of two kinds may: there is no chain rule).
        val panels = place(toMillis = NOW + 24 * HOUR)
        for ((_, same) in panels.groupBy { it.title }) {
            for ((a, b) in same.sortedBy { it.startEpochMillis }.zipWithNext()) {
                assertTrue(b.startEpochMillis > a.endEpochMillis, "overlap at $a / $b")
            }
        }
    }

    // ----- the kind -----------------------------------------------------------------------------

    @Test
    fun each_of_the_three_is_a_period_of_the_kind_of_its_role() {
        val panels = place(toMillis = NOW + 6 * HOUR)
        assertEquals(
            setOf(PeriodKinds.BREAK_20S, PeriodKinds.BREAK_5MIN, PeriodKinds.BREAK_15MIN),
            panels.map { it.restrictiveKind }.toSet(),
        )
    }

    // ----- the t_p modes, as the app reads them --------------------------------------------------

    /** *"The chip is excluded if in mode "rest""* (`default_scheduler_rules_english.md`, 2026-12-23). */
    @Test
    fun a_pose_is_entered_where_it_falls_but_in_mode_rest() {
        fun entered(mode: Int) =
            walkLine(NOW, NOW + 70 * MIN, mode = mode).first!!.breaks.filter { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis >= NOW }.map { it.startMillis }
        assertEquals(listOf(NOW + HOUR), entered(DynamicPeriods.MODE_AT_SCREEN))
        assertEquals(emptyList(), entered(DynamicPeriods.MODE_AWAY))
    }

    @Test
    fun mode_one_enters_the_look_away_and_it_stays_where_it_happened() {
        val (record, _) = walkLine(NOW, NOW + 30 * MIN)
        val drawn = SchedulerDomain.takenScreenBreakPanels(breaks, NOW, NOW + 30 * MIN, record).filter { it.startEpochMillis >= NOW }
        assertEquals(listOf(NOW + 20 * MIN), drawn.filter { it.title == lookAway }.map { it.startEpochMillis })
        assertTrue(drawn.all { it.endEpochMillis - it.startEpochMillis == 20 * SEC }, "it lasts exactly its length")
    }

    @Test
    fun the_plan_is_built_around_every_break_the_line_will_meet() {
        val met = SchedulerDomain.breaksTheLineWillMeet(breaks, NOW, NOW + 6 * HOUR, emptyList(), DynamicPeriods.MODE_AT_SCREEN, anchoredRecord(NOW))
        assertEquals(NOW + HOUR, met.first { it.title == pose5 }.startEpochMillis, "a line at a screen meets the pose")
        assertEquals(NOW + 2 * HOUR, met.first { it.title == pose15 }.startEpochMillis)
        assertTrue(met.count { it.title == lookAway } >= 10)
    }

    @Test
    fun the_cue_is_the_whole_of_what_tells_mode_two_from_mode_three() {
        assertTrue(DynamicPeriods.breaksAreNotifiedAt(DynamicPeriods.MODE_AT_SCREEN))
        assertTrue(!DynamicPeriods.breaksAreNotifiedAt(DynamicPeriods.MODE_AWAY))
        assertTrue(DynamicPeriods.breaksAreNotifiedAt(DynamicPeriods.MODE_ON_BREAK))
        val events =
            listOf(
                BreakMachine.Event.Started(DynamicPeriods.LABEL_20S, NOW - 30 * MIN, NOW - 30 * MIN + 20 * SEC),
                BreakMachine.Event.Started(DynamicPeriods.LABEL_5MIN, NOW - 5 * MIN, NOW),
            )
        fun crossings(mode: Int) =
            SchedulerDomain.cueCrossings(
                screenBreaks = breaks,
                breakEvents = events,
                mode = mode,
                windDownInstants = listOf(NOW - MIN),
                automaticSchedule = true,
                alreadyNotifiedPoseDues = emptyMap(),
                fromMillis = NOW - 6 * HOUR,
                toMillis = NOW,
            )
        assertTrue(crossings(DynamicPeriods.MODE_AT_SCREEN).any { it.kind != SchedulerDomain.CueKind.WindDown })
        assertTrue(crossings(DynamicPeriods.MODE_ON_BREAK).any { it.kind != SchedulerDomain.CueKind.WindDown })
        assertEquals(
            listOf(SchedulerDomain.CueKind.WindDown),
            crossings(DynamicPeriods.MODE_AWAY).map { it.kind },
            "mode 2 announces no screen break at all; the wind-down is not one",
        )
    }

    @Test
    fun a_pose_is_announced_where_it_falls_due_and_a_look_away_where_the_line_enters_it() {
        // The cues are the machine's own transitions: nothing is re-derived to find them.
        val (record, events) = walkLine(NOW, NOW + 90 * MIN)
        val crossings =
            SchedulerDomain.cueCrossings(
                screenBreaks = breaks,
                breakEvents = events,
                mode = DynamicPeriods.MODE_AT_SCREEN,
                windDownInstants = emptyList(),
                automaticSchedule = true,
                alreadyNotifiedPoseDues = emptyMap(),
                fromMillis = NOW,
                toMillis = NOW + 90 * MIN,
            )
        assertEquals(
            listOf(NOW + HOUR),
            crossings.filter { it.kind == SchedulerDomain.CueKind.RestPoseDue }.map { it.instant },
            "the 5 min pose falls due at the hour",
        )
        assertEquals(
            record!!.breaks.filter { it.label == DynamicPeriods.LABEL_20S && it.startMillis >= NOW }
                .filter { b -> record.breaks.none { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis <= b.startMillis && it.endMillis > b.endMillis } }
                .map { it.startMillis },
            crossings.filter { it.kind == SchedulerDomain.CueKind.LookAwayStart }.map { it.instant },
            "every look-away the line entered — and banked — is announced, but one inside the pose, and nothing else is",
        )
    }

    // ----- what follows from the bars -----------------------------------------------------------

    @Test
    fun the_mode_follows_whether_any_device_is_unlocked() {
        val unlocked = SchedulerDomain.anyDeviceUnlockedAt(emptyList(), null, null, NOW)
        assertTrue(unlocked, "no pause anywhere means somebody is at a screen")
        assertEquals(DynamicPeriods.MODE_AT_SCREEN, SchedulerDomain.tpMode(unlocked))
        val locked = SchedulerDomain.anyDeviceUnlockedAt(emptyList(), NOW - 10 * MIN, null, NOW)
        assertTrue(!locked, "an ongoing pause covers the line, so no device is unlocked")
        assertEquals(DynamicPeriods.MODE_AWAY, SchedulerDomain.tpMode(locked))
        assertTrue(SchedulerDomain.anyDeviceUnlockedAt(emptyList(), NOW - 10 * MIN, NOW - MIN, NOW))
        val banked = listOf(TaskTimeRange(NOW - HOUR, NOW - 30 * MIN))
        assertTrue(SchedulerDomain.anyDeviceUnlockedAt(banked, null, null, NOW))
    }

    @Test
    fun the_line_in_a_20s_break_it_entered_at_a_screen_is_in_mode_3() {
        // § *Mode switching*: "can't go in mode 1 during a '20s screen break'".
        val (record, _) = walkLine(NOW, NOW + 20 * MIN + 10 * SEC)
        assertEquals(
            DynamicPeriods.MODE_ON_BREAK,
            SchedulerDomain.effectiveTpMode(record, DynamicPeriods.MODE_AT_SCREEN, NOW + 20 * MIN + 10 * SEC),
        )
        assertEquals(
            DynamicPeriods.MODE_AT_SCREEN,
            SchedulerDomain.effectiveTpMode(record, DynamicPeriods.MODE_AT_SCREEN, NOW + 21 * MIN),
            "and back in mode 1 once it has left it",
        )
    }

    // ----- a break the app CONDUCTED is a dynamic period, and bars like one -----------------------

    @Test
    fun a_break_the_app_conducted_bars_the_20s_period_for_twenty_minutes() {
        // The reported anomaly (2026-09-03): the user pressed "Look away now" and the instant it finished another 20 s
        // period was owed at the line. A conducted break is a 20 s break: "after the end of a 20s break, no 20s break in
        // the next 20 minutes".
        val earlier =
            SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.RecordConductedBreak(lookAway, NOW - 10 * MIN - 20 * SEC, NOW - 10 * MIN)).panels
        val earlierRest = SchedulerDomain.restrictivePeriodsOf(earlier, PeriodKindConfig.DEFAULT)
        assertTrue(
            starts(place(periods = earlierRest, frozen = null), lookAway).any { it in 0 until DynamicPeriods.BAR_20S_AFTER_20S_MILLIS },
            "the scenario must be one where a 20 s period falls due inside the next twenty minutes",
        )
        val conducted =
            SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.RecordConductedBreak(lookAway, NOW - 20 * SEC, NOW)).panels
        assertTrue(conducted.single().conductedBreak, "the recorded break must say it was one of the three")
        val periods = SchedulerDomain.restrictivePeriodsOf(conducted, PeriodKindConfig.DEFAULT)
        assertTrue(periods.any { it.dynamic }, "…and reach the machine as a DYNAMIC period")
        val offending = starts(place(periods = earlierRest + periods, frozen = null), lookAway).filter { it < DynamicPeriods.BAR_20S_AFTER_20S_MILLIS }
        assertTrue(offending.isEmpty(), "a 20 s period fell ${offending.firstOrNull()?.div(1000)}s after a conducted look-away")
    }

    @Test
    fun a_hand_drawn_twenty_second_inactivity_is_not_a_dynamic_period() {
        val earlierRest = RestrictivePeriod(NOW - 50 * MIN, NOW - 30 * MIN, PeriodKinds.INACTIVITY, "Inactivity")
        val drawn = RestrictivePeriod(NOW - 20 * SEC, NOW, PeriodKinds.INACTIVITY, "Inactivity")
        assertEquals(
            starts(place(periods = listOf(earlierRest)), lookAway),
            starts(place(periods = listOf(earlierRest, drawn)), lookAway),
            "a hand-drawn 20 s inactivity bars nothing",
        )
    }
}
