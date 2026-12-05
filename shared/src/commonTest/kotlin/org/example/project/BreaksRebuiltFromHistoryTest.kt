package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.example.project.scheduler.domain.BankedBreak
import org.example.project.scheduler.domain.BreakMachine
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.DynamicPeriods.Span
import org.example.project.scheduler.domain.SchedulerDomain

/**
 * `docs/scheduler/scheduler_requirements.md`: a re-run of the scheduler drops what was deduced and not saved in history.
 * The break machine's dues are deduced — each is what an anchor of `docs/scheduler/default_scheduler_rules.md` made — and
 * history is the banked breaks, the breaks the app conducted and the "no screen" the devices observed
 * ([BreakMachine.rebuildFromHistory]).
 *
 * Account 3, 2026-09-30: a restart counted 37 minutes at an unlocked computer as "no screen" and held the 5-min break off
 * until 17:29:49. Nothing in history held that stretch, so the next re-run must drop what it made.
 */
class BreaksRebuiltFromHistoryTest {
    private val MIN = 60_000L
    private val HOUR = 60 * MIN
    private val T0 = 1_700_000_000_000L
    private val specs = SchedulerDomain.dynamicPeriodSpecs(SchedulerDomain.DEFAULT_SCREEN_BREAKS)

    private fun machine(vararg dues: Pair<String, Long>) =
        BreakMachine.State(atMillis = T0, baseMode = DynamicPeriods.MODE_AT_SCREEN, dues = dues.groupBy({ it.first }, { it.second }))

    @Test
    fun a_due_history_does_not_hold_is_dropped_for_the_ones_it_does() {
        // The last 5-min break ended two hours ago: history makes the next one an hour after it — already due.
        val banked = listOf(BankedBreak(DynamicPeriods.LABEL_5MIN, T0 - 2 * HOUR - 5 * MIN, T0 - 2 * HOUR))
        val carried = machine(DynamicPeriods.LABEL_20S to T0 + 5 * MIN, DynamicPeriods.LABEL_5MIN to T0 + HOUR - 10 * MIN)
        val rebuilt = BreakMachine.rebuildFromHistory(carried, emptyList(), specs, banked)
        assertEquals(listOf(T0 - HOUR), BreakMachine.duesOf(rebuilt)[DynamicPeriods.LABEL_5MIN])
        // Due behind the line, at a screen: it is held at the line where it stands.
        val events = ArrayList<BreakMachine.Event>()
        val after = BreakMachine.advance(rebuilt, T0, emptyList(), specs, events)
        assertEquals(listOf(DynamicPeriods.LABEL_5MIN), events.filterIsInstance<BreakMachine.Event.Owed>().map { it.label })
        assertEquals(listOf(DynamicPeriods.LABEL_5MIN), BreakMachine.dragsOf(after).map { it.label })
    }

    /**
     * `docs/scheduler/` (ADR 0018 § *The four writers*, 2026-12-04): a history rewrite re-derives the DUES, what lies
     * ahead of the line — never the banked breaks behind it, which only the user's edit may change.
     */
    @Test
    fun a_rebuild_or_an_absorb_never_moves_a_banked_break() {
        val banked = listOf(
            BankedBreak(DynamicPeriods.LABEL_5MIN, T0 - 2 * HOUR - 5 * MIN, T0 - 2 * HOUR),
            BankedBreak(DynamicPeriods.LABEL_15MIN, T0 - 5 * HOUR, T0 - 5 * HOUR + 15 * MIN, byHand = true),
        )
        val record = org.example.project.scheduler.domain.FrozenScreenBreaks(banked, T0, T0, machine(DynamicPeriods.LABEL_20S to T0 + 5 * MIN))
        val observed = listOf(org.example.project.scheduler.model.TaskTimeRange(T0 - 3 * HOUR, T0 - 2 * HOUR - 30 * MIN))
        val rebuilt = SchedulerDomain.rebuildScreenBreaksFromHistory(SchedulerDomain.DEFAULT_SCREEN_BREAKS, record, observed, emptyList())
        val absorbed = SchedulerDomain.absorbScreenBreakHistory(SchedulerDomain.DEFAULT_SCREEN_BREAKS, record, observed, emptyList())
        assertEquals(banked, rebuilt?.breaks)
        assertEquals(banked, absorbed?.breaks)
    }

    @Test
    fun with_nothing_in_history_only_the_20s_break_of_minus_infinity_is_due() {
        // `default_scheduler_rules.md`: *"i is -infinity or …"* — with no 20s break known, one is due at the line.
        val carried = machine(DynamicPeriods.LABEL_20S to T0 + 5 * MIN)
        assertEquals(mapOf(DynamicPeriods.LABEL_20S to listOf(T0)), BreakMachine.duesOf(BreakMachine.rebuildFromHistory(carried, emptyList(), specs, emptyList())))
    }

    @Test
    fun an_observed_stretch_of_no_screen_is_history() {
        // A 16-min pause observed twenty minutes ago: a 5min break an hour past its end, a 15min one two hours.
        val rebuilt = BreakMachine.rebuildFromHistory(machine(), emptyList(), specs, emptyList(), stretches = listOf(Span(T0 - 36 * MIN, T0 - 20 * MIN)))
        assertEquals(listOf(T0 + 40 * MIN), BreakMachine.duesOf(rebuilt)[DynamicPeriods.LABEL_5MIN])
        assertEquals(listOf(T0 + 100 * MIN), BreakMachine.duesOf(rebuilt)[DynamicPeriods.LABEL_15MIN])
        // A 10-min one is no anchor.
        val short = BreakMachine.rebuildFromHistory(machine(), emptyList(), specs, emptyList(), stretches = listOf(Span(T0 - 30 * MIN, T0 - 20 * MIN)))
        assertEquals(setOf(DynamicPeriods.LABEL_20S), BreakMachine.duesOf(short).keys)
    }

    @Test
    fun one_due_for_all_the_intervals_in_history_after_the_latest() {
        val stretch = Span(T0 - 3 * HOUR, T0 - 2 * HOUR)
        val banked = listOf(BankedBreak(DynamicPeriods.LABEL_15MIN, T0 - HOUR + 5 * MIN, T0 - HOUR + 20 * MIN))
        val rebuilt = BreakMachine.rebuildFromHistory(machine(), emptyList(), specs, banked, stretches = listOf(stretch))
        // The 15min break is 15 minutes of "no screen" itself: the latest i of both poses.
        assertEquals(listOf(T0 + 80 * MIN), BreakMachine.duesOf(rebuilt)[DynamicPeriods.LABEL_15MIN])
        assertEquals(listOf(T0 + 20 * MIN), BreakMachine.duesOf(rebuilt)[DynamicPeriods.LABEL_5MIN])
    }

    @Test
    fun a_20s_break_held_while_every_device_is_shut_stays_held_while_history_still_makes_it_due() {
        val banked = listOf(BankedBreak(DynamicPeriods.LABEL_20S, T0 - HOUR, T0 - HOUR + 20_000L))
        val held =
            machine().copy(baseMode = DynamicPeriods.MODE_AWAY, drag = BreakMachine.Drag(DynamicPeriods.LABEL_20S, T0 - 30 * MIN))
        val rebuilt = BreakMachine.rebuildFromHistory(held, emptyList(), specs, banked)
        assertEquals(held.drag, rebuilt.drag)
        // With no 20s break in history its `i` is −∞: still due, still held.
        assertEquals(DynamicPeriods.LABEL_20S, BreakMachine.rebuildFromHistory(held, emptyList(), specs, emptyList()).drag?.label)
        // A 20s break history holds that ended under 20 minutes ago: nothing makes it due any more.
        val recent = listOf(BankedBreak(DynamicPeriods.LABEL_20S, T0 - 5 * MIN, T0 - 5 * MIN + 20_000L))
        assertNull(BreakMachine.rebuildFromHistory(held, emptyList(), specs, recent).drag, "nothing makes it due any more")
    }
}
