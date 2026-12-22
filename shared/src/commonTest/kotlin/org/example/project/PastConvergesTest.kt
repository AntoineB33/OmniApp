package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.FrozenScreenBreaks
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.RestrictivePeriod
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
 * data retroactively"*. Each device banks the breaks its line walked through; once what the others did
 * reaches it, the past is walked again from what every device shares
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

    private fun replay(record: FrozenScreenBreaks, sleeps: List<TaskTimeRange>) =
        SchedulerDomain.replayScreenBreaks(
            breaks, record, from, now, sleeps.map { RestrictivePeriod(it.startEpochMillis, it.endEpochMillis, PeriodKinds.SLEEP) }, DynamicPeriods.MODE_AT_SCREEN,
        ).record

    /** The line's own history is the same for every device: the periods and the breaks before the walk. */
    @Test
    fun two_devices_that_banked_different_pasts_hold_the_same_one_once_they_share_the_periods() {
        val a = FrozenScreenBreaks(agreed + BankedBreak(DynamicPeriods.LABEL_20S, h(11.0), h(11.0) + 20_000), now)
        val b = FrozenScreenBreaks(agreed + BankedBreak(DynamicPeriods.LABEL_15MIN, h(10.0), h(10.25)), now)
        val sleeps = listOf(TaskTimeRange(h(10.0), h(12.5)))
        val ra = replay(a, sleeps)
        assertEquals(ra.breaks, replay(b, sleeps).breaks)
        assertTrue(ra.breaks.containsAll(agreed), "what was banked before the walk stays")
        fun inside(r: FrozenScreenBreaks) = r.breaks.count { it.startMillis > h(10.0) && it.startMillis < h(12.5) }
        assertEquals(0, inside(ra), "no break in a sleep learned late")
        assertTrue(inside(replay(a, emptyList())) > 0)
    }

    /** *"user action" → "exhausting the eyes"*, whichever device of the account it was on. */
    @Test
    fun an_action_learned_from_another_device_cuts_the_break_it_was_in() {
        val record = replay(FrozenScreenBreaks(agreed, now), emptyList())
        val five = record.breaks.first { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis > h(8.0) }
        val act = (five.startMillis + 2 * MIN) / 1000
        val cut = SchedulerDomain.replayScreenBreaks(breaks, record, from, now, emptyList(), DynamicPeriods.MODE_AT_SCREEN, listOf(act)).record.breaks
        // (a break taken again right of an action is one banked break, longer than its kind)
        assertEquals(act * 1000 + 1 + 5 * MIN, cut.single { it.label == DynamicPeriods.LABEL_5MIN && it.startMillis == five.startMillis }.endMillis, "taken again whole right after it: $cut")
        val outside = (h(8.0) / 1000 until h(18.0) / 1000 step 97).filter { s -> record.breaks.none { it.startMillis <= s * 1000 && s * 1000 < it.endMillis } }
        assertEquals(record.breaks, SchedulerDomain.replayScreenBreaks(breaks, record, from, now, emptyList(), DynamicPeriods.MODE_AT_SCREEN, outside).record.breaks, "elsewhere it changes nothing")
    }

    @Test
    fun a_week_acted_in_all_day_long_is_walked_again_in_bounded_time() {
        val weekAgo = now - 7 * DAY
        val record = FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_20S, weekAgo - MIN, weekAgo - 40_000)), now)
        val actions = (weekAgo / 1000 until now / 1000).filter { (it % 86_400) in 8 * 3600 until 20 * 3600 && it % 1800 > 60 }
        val t = kotlin.time.TimeSource.Monotonic.markNow()
        SchedulerDomain.replayScreenBreaks(breaks, record, weekAgo, now, emptyList(), DynamicPeriods.MODE_AT_SCREEN, actions)
        val took = t.elapsedNow().inWholeMilliseconds
        println("replay of a week, ${actions.size} seconds acted in: $took ms")
        assertTrue(took < 3_000, "$took ms")
    }

    @Test
    fun a_week_walked_again_with_a_rest_every_hour_is_cheap() {
        // `docs/invariants/display-hot-path.md`: a derive may run on the thread that owes a frame — the walk over the
        // derive's week must stay well under one.
        val weekAgo = now - 7 * DAY
        val rests = (0 until 7 * 24).map { k -> RestrictivePeriod(weekAgo + k * HOUR + 40 * MIN, weekAgo + k * HOUR + 55 * MIN, PeriodKinds.SLEEP) }
        val record = FrozenScreenBreaks(listOf(BankedBreak(DynamicPeriods.LABEL_20S, weekAgo - MIN, weekAgo - 40_000)), now)
        SchedulerDomain.replayScreenBreaks(breaks, record, weekAgo, now, rests, DynamicPeriods.MODE_AT_SCREEN)
        val t = kotlin.time.TimeSource.Monotonic.markNow()
        val r = SchedulerDomain.replayScreenBreaks(breaks, record, weekAgo, now, rests, DynamicPeriods.MODE_AT_SCREEN)
        val took = t.elapsedNow().inWholeMilliseconds
        println("replay of a week, ${rests.size} rests: $took ms, ${r.record.breaks.size} breaks")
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
    fun when_a_period_was_stated_is_persisted_and_a_row_written_before_it_reads_as_unknown() {
        val state = withPeriod(emptyMap())
        val back = SchedulerStateCodec.decode(SchedulerStateCodec.encode(state))!!
        assertEquals(h(9.0), back.panels.single { it.id == "panel/1" }.statedAtMillis)
        val older = SchedulerStateCodec.encode(state).replace(Regex(""",?\s*"statedAtMillis"\s*:\s*-?\d+"""), "")
        assertTrue("statedAtMillis" !in older)
        assertEquals(null, SchedulerStateCodec.decode(older)!!.panels.single { it.id == "panel/1" }.statedAtMillis)
    }
}
