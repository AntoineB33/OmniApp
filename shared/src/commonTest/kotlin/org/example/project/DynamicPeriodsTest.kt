package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.RestrictivePeriod
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.ScreenBreak
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerState

/**
 * **where "away from screen and moving" goes**, as the app reads it — the break machine's placement ([SchedulerDomain.screenBreakPanels] for what is drawn,
 * [SchedulerDomain.breaksTheLineWillMeet] for what the plan is built around), the banked record behind the line and
 * the cues. The machine's own transitions, one requirement each, are `BreakMachineTest`.
 */
class DynamicPeriodsTest {

    private val SEC = 1_000L
    private val MIN = 60_000L
    private val HOUR = 3_600_000L
    private val NOW = 1_000_000_000_000L

    private val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
    private val away = breaks.single().title

    /**
     * The breaks as drawn from a line at [NOW] whose record is [frozen] — by default a break ending at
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

    // ----- where they are -----------------------------------------------------------------------

    /** With work all along: no hour without one, and none sooner than an hour after the last. */
    @Test
    fun a_break_is_an_hour_after_the_end_of_the_last_one() {
        assertEquals((0 until 5).map { HOUR + it * 65 * MIN }, starts(place(), away))
    }

    @Test
    fun a_sleep_ahead_holds_no_break_and_the_hour_counts_from_its_end() {
        val nap = RestrictivePeriod(NOW + 10 * MIN, NOW + 40 * MIN, PeriodKinds.SLEEP, "Sleep")
        assertEquals(40 * MIN + HOUR, starts(place(periods = listOf(nap)), away).first())
    }

    // ----- one element type at a position -------------------------------------------------------

    @Test
    fun no_two_breaks_of_one_kind_ever_overlap() {
        // An element type cannot be present twice at one position.
        val panels = place(toMillis = NOW + 24 * HOUR)
        for ((_, same) in panels.groupBy { it.title }) {
            for ((a, b) in same.sortedBy { it.startEpochMillis }.zipWithNext()) {
                assertTrue(b.startEpochMillis > a.endEpochMillis, "overlap at $a / $b")
            }
        }
    }

    // ----- the kind -----------------------------------------------------------------------------

    @Test
    fun it_is_a_period_of_the_kind_of_its_role() {
        assertEquals(setOf(PeriodKinds.BREAK_5MIN), place(toMillis = NOW + 6 * HOUR).map { it.restrictiveKind }.toSet())
    }

    // ----- the t_p modes, as the app reads them --------------------------------------------------

    /** *"intensive screen tasks when screen on"* keeps the break ahead of the chip; with nothing asked there, it is taken where it falls. */
    @Test
    fun the_break_is_entered_where_it_falls_unless_the_mode_refuses_it() {
        fun entered(mode: Int) =
            walkLine(NOW, NOW + 70 * MIN, mode = mode).first!!.breaks.filter { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis >= NOW }.map { it.startMillis }
        assertEquals(emptyList(), entered(ChipMode.INTENSIVE))
        assertEquals(listOf(NOW + HOUR), entered(ChipMode.NOTHING))
        assertEquals(listOf(NOW + HOUR), entered(ChipMode.NOTHING or ChipMode.LOCKED))
    }

    @Test
    fun a_break_the_line_entered_stays_where_it_happened() {
        val (record, _) = walkLine(NOW, NOW + 90 * MIN)
        val drawn = SchedulerDomain.takenScreenBreakPanels(breaks, NOW, NOW + 90 * MIN, record).filter { it.startEpochMillis >= NOW }
        assertEquals(listOf(NOW + HOUR to NOW + HOUR + 5 * MIN), drawn.map { it.startEpochMillis to it.endEpochMillis })
    }

    @Test
    fun the_plan_is_built_around_every_break_the_line_will_meet() {
        val met = SchedulerDomain.breaksTheLineWillMeet(breaks, NOW, NOW + 6 * HOUR, emptyList(), DynamicPeriods.MODE_AT_SCREEN, anchoredRecord(NOW))
        assertEquals((0 until 5).map { HOUR + it * 65 * MIN }, met.map { it.startEpochMillis - NOW })
    }

    @Test
    fun the_cue_is_the_whole_of_what_tells_mode_two_from_mode_three() {
        assertTrue(DynamicPeriods.breaksAreNotifiedAt(DynamicPeriods.MODE_AT_SCREEN))
        assertTrue(!DynamicPeriods.breaksAreNotifiedAt(DynamicPeriods.MODE_AWAY))
        assertTrue(DynamicPeriods.breaksAreNotifiedAt(DynamicPeriods.MODE_ON_BREAK))
        val events =
            listOf(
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
    fun the_break_is_announced_once_where_it_falls_due() {
        // The cues are the machine's own transitions: nothing is re-derived to find them.
        // (one a mode keeps ahead of the line is told by the engine, where it falls due: [ModesInTheEngineTest])
        for (mode in listOf(ChipMode.NOTHING)) {
            val crossings =
                SchedulerDomain.cueCrossings(
                    screenBreaks = breaks,
                    breakEvents = walkLine(NOW, NOW + 90 * MIN, mode = mode).second,
                    mode = mode,
                    windDownInstants = emptyList(),
                    automaticSchedule = true,
                    alreadyNotifiedPoseDues = emptyMap(),
                    fromMillis = NOW,
                    toMillis = NOW + 90 * MIN,
                )
            assertEquals(listOf(SchedulerDomain.CueKind.RestPoseDue to NOW + HOUR), crossings.map { it.kind to it.instant })
        }
    }

    // ----- the mode ----------------------------------------------------------------------------

    @Test
    fun the_mode_follows_whether_any_device_is_unlocked() {
        val unlocked = SchedulerDomain.anyDeviceUnlockedAt(emptyList(), null, null, NOW)
        assertTrue(unlocked, "no pause anywhere means somebody is at a screen")
        assertEquals(ChipMode.INTENSIVE, SchedulerDomain.tpMode(SchedulerState.empty(), unlocked, NOW))
        val locked = SchedulerDomain.anyDeviceUnlockedAt(emptyList(), NOW - 10 * MIN, null, NOW)
        assertTrue(!locked, "an ongoing pause covers the line, so no device is unlocked")
        assertEquals(ChipMode.NOTHING or ChipMode.LOCKED, SchedulerDomain.tpMode(SchedulerState.empty(), locked, NOW))
        assertTrue(SchedulerDomain.anyDeviceUnlockedAt(emptyList(), NOW - 10 * MIN, NOW - MIN, NOW))
        val banked = listOf(TaskTimeRange(NOW - HOUR, NOW - 30 * MIN))
        assertTrue(SchedulerDomain.anyDeviceUnlockedAt(banked, null, null, NOW))
    }
}
