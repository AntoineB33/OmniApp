package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.PeriodCrossing
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/scheduler_requirements.md`: *"one line per account"*; *"Delays in syncing between devices can modify
 * data retroactively"*. Each device banks the breaks its line walked through, in the mode IT saw; once the account's
 * pauses reach it, the past is walked again from what every device shares
 * ([SchedulerDomain.replayScreenBreaks]) — so two devices hold the same breaks behind the line.
 */
class PastConvergesTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val DAY = 24 * HOUR
    private val t0 = (1_800_000_000_000L / DAY) * DAY
    private val now = t0 + 18 * HOUR
    private val from = t0 + 8 * HOUR
    private val breaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS
    private fun h(hour: Double) = t0 + (hour * HOUR).toLong()

    /** What both devices banked before [from] — the history they already agree on. */
    private val agreed = listOf(BankedBreak(DynamicPeriods.LABEL_20S, h(7.9), h(7.9) + 20_000), BankedBreak(DynamicPeriods.LABEL_5MIN, h(7.0), h(7.0) + 5 * MIN))

    private fun replay(record: FrozenScreenBreaks, pauses: List<TaskTimeRange>) =
        SchedulerDomain.replayScreenBreaks(breaks, record, from, now, emptyList(), pauses, DynamicPeriods.MODE_AT_SCREEN).record

    @Test
    fun two_devices_that_banked_different_pasts_hold_the_same_one_once_they_share_the_pauses() {
        // Device A saw itself at a screen all day; device B was asleep (locked) from 10:00 and banked nothing after.
        val a = FrozenScreenBreaks(agreed + BankedBreak(DynamicPeriods.LABEL_20S, h(11.0), h(11.0) + 20_000), now)
        val b = FrozenScreenBreaks(agreed + BankedBreak(DynamicPeriods.LABEL_15MIN, h(10.0), h(10.25)), now)
        val pauses = listOf(TaskTimeRange(h(10.0), h(12.5)))
        val ra = replay(a, pauses)
        val rb = replay(b, pauses)
        assertEquals(ra.breaks, rb.breaks)
        assertTrue(ra.breaks.containsAll(agreed), "what was banked before the walk stays")
    }

    @Test
    fun a_pause_learned_late_rewrites_the_breaks_behind_the_line() {
        val record = FrozenScreenBreaks(agreed, now)
        val atScreen = replay(record, emptyList())
        val paused = replay(record, listOf(TaskTimeRange(h(10.0), h(12.5))))
        fun lookAwaysIn(r: FrozenScreenBreaks, a: Double, b: Double) =
            r.breaks.count { it.label == DynamicPeriods.LABEL_20S && it.startMillis > h(a) && it.startMillis < h(b) }
        assertTrue(lookAwaysIn(atScreen, 10.0, 12.5) > 0, "at a screen all along, the look-aways fall every 20 minutes")
        assertEquals(0, lookAwaysIn(paused, 10.0, 12.5), "every device locked: no look-away (it is held for the return)")
        assertTrue(paused.breaks.any { it.label == DynamicPeriods.LABEL_20S && it.startMillis == h(12.5) }, "taken at the return")
    }

    /**
     * R126's own example: *"if the computer discovers that some time in the past flagged as "no screen" actually had a
     * phone the user was working on, then it will correct the state of the timeline"*. The computer alone: away from
     * 10:00 to 12:30, every device locked as far as it knows. The phone's session 10:30–11:30 arrives later: the account's
     * pauses (the complement of every device's activity, [SchedulerDomain.derivePauses]) lose that hour, and the past
     * walked again has the look-aways of an hour at a screen there.
     */
    @Test
    fun a_phone_session_learned_late_takes_its_hour_out_of_the_no_screen_behind_the_line() {
        val computer = listOf(TaskTimeRange(h(8.0), h(10.0)), TaskTimeRange(h(12.5), now))
        val phone = TaskTimeRange(h(10.5), h(11.5))
        val alone = SchedulerDomain.derivePauses(computer, from, now)
        val shared = SchedulerDomain.derivePauses(computer + phone, from, now)
        assertEquals(listOf(TaskTimeRange(h(10.0), h(12.5))), alone)
        assertEquals(listOf(TaskTimeRange(h(10.0), h(10.5)), TaskTimeRange(h(11.5), h(12.5))), shared)
        val record = FrozenScreenBreaks(agreed, now)
        fun lookAwaysIn(r: FrozenScreenBreaks, a: Double, b: Double) =
            r.breaks.count { it.label == DynamicPeriods.LABEL_20S && it.startMillis >= h(a) && it.startMillis < h(b) }
        assertEquals(0, lookAwaysIn(replay(record, alone), 10.0, 12.5), "the computer alone: no screen from 10:00")
        assertTrue(lookAwaysIn(replay(record, shared), 10.5, 11.5) > 0, "the phone's hour at a screen, corrected")
    }

    @Test
    fun a_week_walked_again_with_a_pause_every_hour_is_cheap() {
        // `docs/invariants/display-hot-path.md`: a derive may run on the thread that owes a frame — the walk over the
        // derive's week must stay well under one.
        val weekAgo = now - 7 * DAY
        val pauses = (0 until 7 * 24).map { k -> TaskTimeRange(weekAgo + k * HOUR + 40 * MIN, weekAgo + k * HOUR + 55 * MIN) }
        val record = FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_20S, weekAgo - MIN, weekAgo - 40_000)), now)
        SchedulerDomain.replayScreenBreaks(breaks, record, weekAgo, now, emptyList(), pauses, DynamicPeriods.MODE_AT_SCREEN)
        val t = kotlin.time.TimeSource.Monotonic.markNow()
        val r = SchedulerDomain.replayScreenBreaks(breaks, record, weekAgo, now, emptyList(), pauses, DynamicPeriods.MODE_AT_SCREEN)
        val took = t.elapsedNow().inWholeMilliseconds
        println("replay of a week, ${pauses.size} pauses: $took ms, ${r.record.breaks.size} breaks")
        assertTrue(r.record.breaks.size > 300, "the look-aways of a week: ${r.record.breaks.size}")
        assertTrue(took < 200, "$took ms")
    }

    @Test
    fun the_sleep_the_account_was_away_in_is_added_to_what_a_device_froze_and_the_users_stays() {
        val mine = TaskPanel("panel/1", null, "Sleep", h(1.0), h(3.0), sleep = true)
        val users = TaskPanel("panel/2", null, "Sleep", h(13.0), h(14.0), periodKind = "sleep", pins = PanelPins(existence = true))
        val before = SchedulerState.empty().copy(panels = listOf(mine, users), nextPanelCounter = 3)
        val after = SchedulerReducer.reduce(before, SchedulerIntent.MaterializePastSleep(listOf(TaskTimeRange(h(2.0), h(7.0)))))
        val sleeps = after.panels.filter { it.sleep }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.startEpochMillis }
        assertEquals(listOf(TaskTimeRange(h(1.0), h(3.0)), TaskTimeRange(h(3.0), h(7.0))), sleeps, "what it froze kept, the account's added")
        assertTrue(after.panels.contains(users))
        assertTrue(SchedulerReducer.reduce(after, SchedulerIntent.MaterializePastSleep(listOf(TaskTimeRange(h(2.0), h(7.0))))) === after, "asked again, nothing changes")
    }

    /** A "no screen" period the user stated at 9:00 over 8:00–16:00. */
    private fun withPeriod(crossings: Map<String, PeriodCrossing>): SchedulerState {
        val period = TaskPanel("panel/1", null, "No screen", h(8.0), h(16.0), periodKind = PeriodKinds.NO_SCREEN, pins = PanelPins(existence = true), statedAtMillis = h(9.0))
        return SchedulerState.empty().copy(panels = listOf(period), nextPanelCounter = 2, periodCrossings = crossings)
    }

    @Test
    fun what_the_line_crossed_of_a_period_is_the_same_on_the_device_that_stated_it_and_on_another() {
        // The editing device dated it locally and walked 9:00–10:00 at a screen; the other walked nothing of it.
        val editing = withPeriod(mapOf("panel/1" to PeriodCrossing(sinceMillis = h(9.0), ranges = listOf(TaskTimeRange(h(9.0), h(10.0))))))
        val other = withPeriod(emptyMap())
        val pauses = listOf(TaskTimeRange(h(10.0), h(12.0)))
        fun derived(s: SchedulerState) =
            SchedulerReducer.reduce(s, SchedulerIntent.RecordAtScreenCrossing(h(8.0), h(14.0), accountPauses = pauses)).periodCrossings
        assertEquals(derived(editing), derived(other))
        assertEquals(listOf(TaskTimeRange(h(9.0), h(10.0)), TaskTimeRange(h(12.0), h(14.0))), derived(other).getValue("panel/1").ranges, "at a screen from when it was stated, outside the pauses")
    }

    @Test
    fun when_a_period_was_stated_is_persisted_and_a_row_written_before_it_reads_as_unknown() {
        val state = withPeriod(emptyMap())
        val back = SchedulerStateCodec.decode(SchedulerStateCodec.encode(state))!!
        assertEquals(h(9.0), back.panels.single { it.id == "panel/1" }.statedAtMillis)
        val older = SchedulerStateCodec.encode(state).replace(Regex(""",?\s*"statedAtMillis"\s*:\s*-?\d+"""), "")
        assertTrue("statedAtMillis" !in older)
        assertEquals(null, SchedulerStateCodec.decode(older)!!.panels.single { it.id == "panel/1" }.statedAtMillis)
    }
}
