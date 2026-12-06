package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock
import org.example.project.ui.PlacedRecord

/**
 * `docs/scheduler/calendar_requirements.md`: any block can be dragged — a screen break too, behind the line or ahead of
 * it — and *"each new position of the mouse … removes A and place x where A no longer is, and places A in the new
 * position"*. A dragged break is the user's edit: their period of the break's kind where it is released, and "x -> no
 * <break>" where it no longer is — synced as any edit (*"one line per account"*), and read by the break machine as that
 * break ([DynamicPeriods.Spec.placed]) on every device.
 */
class DraggedBreakTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val DAY = 24 * HOUR
    private val t0 = (1_800_000_000_000L / DAY) * DAY
    private val now = t0 + 9 * HOUR

    private fun h(hour: Double) = t0 + (hour * HOUR).toLong()

    private fun <T> withClock(body: () -> T): T {
        val previous = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now
        }
        try {
            return body()
        } finally {
            SchedulerReducer.clock = previous
        }
    }

    private fun account(): SchedulerState =
        SchedulerState.empty().copy(sleep = SleepSchedule(sleepDurationMinutes = 0), automaticSchedule = false, focusedWindow = HistoryWindow.Calendar)

    /** The band a break the machine placed is drawn as. */
    private fun band(from: Double, to: Double, kind: String = PeriodKinds.BREAK_5MIN) =
        PlacedRecord(
            title = kind,
            startHour = 0f,
            endHour = 0f,
            scheduled = true,
            manual = false,
            entryId = "side/1/" + h(from),
            entryIds = listOf("side/1/" + h(from)),
            screenBreak = true,
            breakKind = kind,
            restrictiveKind = kind,
            fullStartMillis = h(from),
            fullEndMillis = h(to),
        )

    private fun spans(s: SchedulerState, kind: String) =
        s.panels.filter { it.restrictiveKind == kind }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.startEpochMillis }

    /** A break ahead of the line, dragged from 10:00 to 10:30 through 10:10 and 10:20. */
    private fun dragged(): SchedulerState = withClock {
        val block = band(10.0, 10.0 + 5.0 / 60)
        val swept = listOf(10.0, 10.0, 10.5).zipWithNext().map { (a, b) -> TaskTimeRange(h(a), h(b + 5.0 / 60)) } +
            TaskTimeRange(h(10.0), h(10.0 + 5.0 / 60))
        val move = assertNotNull(calendarMoveOf(account(), block, h(10.5), h(10.5 + 5.0 / 60), true, now, TimeZone.UTC, swept = swept))
        SchedulerReducer.reduce(account(), assertIs<CalendarMove.Dispatch>(move).intent)
    }

    @Test
    fun a_break_ahead_dragged_is_the_users_period_of_its_kind_with_no_break_where_it_left() {
        val s = dragged()
        assertEquals(listOf(TaskTimeRange(h(10.5), h(10.5 + 5.0 / 60))), spans(s, PeriodKinds.BREAK_5MIN))
        val period = s.panels.single { it.restrictiveKind == PeriodKinds.BREAK_5MIN }
        assertTrue(SchedulerDomain.isUserPlaced(period), "blue: the user's")
        assertTrue(!period.screenBreak, "a period the state holds, not a band the machine draws")
        assertEquals(listOf(TaskTimeRange(h(10.0), h(10.5))), spans(s, PeriodKinds.noPeriodKind(PeriodKinds.BREAK_5MIN)))
    }

    @Test
    fun the_dragged_break_and_its_x_are_synced_and_another_device_reads_them_as_the_break() {
        val s = dragged()
        // What reaches the other device: the wire keeps both (nothing derived about them).
        val pulled = assertNotNull(SchedulerStateCodec.decodeSnapshot(SchedulerStateCodec.syncFingerprint(s)))
        assertEquals(spans(s, PeriodKinds.BREAK_5MIN), spans(pulled, PeriodKinds.BREAK_5MIN))
        assertEquals(spans(s, PeriodKinds.noPeriodKind(PeriodKinds.BREAK_5MIN)), spans(pulled, PeriodKinds.noPeriodKind(PeriodKinds.BREAK_5MIN)))
        // Its machine reads the user's break where it was put, and its removal where it was.
        val env = SchedulerDomain.breakEnvironment(pulled, now, h(12.0), TimeZone.UTC)
        val spec = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS, env.periods).single { it.label == DynamicPeriods.LABEL_5MIN }
        assertEquals(listOf(Span(h(10.5), h(10.5 + 5.0 / 60))), spec.placed)
        assertEquals(listOf(Span(h(10.0), h(10.5))), spec.removed)
        // And places none of its own in the hour after it: the user's is the anchor.
        val drawn = SchedulerDomain.screenBreakPanels(SchedulerDomain.DEFAULT_SCREEN_BREAKS, now, h(12.0), env.periods)
        assertTrue(
            drawn.none { it.restrictiveKind == PeriodKinds.BREAK_5MIN && it.startEpochMillis in h(10.0)..h(11.5) },
            drawn.filter { it.restrictiveKind == PeriodKinds.BREAK_5MIN }.map { (it.startEpochMillis - t0) / MIN }.toString(),
        )
    }

    @Test
    fun a_past_break_dragged_away_is_drawn_on_no_device_where_it_was_whatever_each_banked() {
        val past = withClock {
            val block = band(7.0, 7.25, PeriodKinds.BREAK_15MIN)
            val move = assertNotNull(
                calendarMoveOf(account(), block, h(8.0), h(8.25), true, now, TimeZone.UTC, swept = listOf(TaskTimeRange(h(7.0), h(8.25)))),
            )
            SchedulerReducer.reduce(account(), assertIs<CalendarMove.Dispatch>(move).intent)
        }
        val label = DynamicPeriods.LABEL_15MIN
        // Each device banked the break the line took at 7:00 — this one, and another that pulls the edit.
        val banked = FrozenScreenBreaks(breaks = listOf(BankedBreak(label, h(7.0), h(7.25)), BankedBreak(label, h(5.0), h(5.25))), untilMillis = now)
        val drawn = SchedulerDomain.takenScreenBreakPanels(SchedulerDomain.DEFAULT_SCREEN_BREAKS, h(0.0), now - 1, banked, panels = past.panels)
        assertEquals(listOf(h(5.0)), drawn.map { it.startEpochMillis }, "the break at 7:00 is where the user removed it")
        assertEquals(listOf(TaskTimeRange(h(8.0), h(8.25))), spans(past, PeriodKinds.BREAK_15MIN))
    }
}
