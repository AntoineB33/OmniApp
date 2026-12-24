package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.time.AppClock
import org.example.project.ui.PlacedRecord
import org.example.project.ui.overlapLayout

/**
 * PRD §8, as `docs/scheduler_input_requirements.md` now states it (2026-10-10): **two overlapping "No screen"
 * periods never share a stretch of the timeline — the one positioned last stands above the other, which shows only
 * where it sticks out** (*"the included block loses its blue/orange outlines"*). Together they still cover their
 * union, so everything that reads "no screen was in use here" reads what it always did, and they never come out as
 * two blocks splitting the day column's width (Overlap Mode's `overlapLayout`).
 *
 * Until then the two were FUSED into one period ([SchedulerDomain.unifyNoScreenPeriods]), which lost the period
 * underneath for good. The fusion is still what [SchedulerStateCodec]'s decode heals an older build's overlapping
 * periods with (docs/invariants/persistence.md § *Persisted-DB compatibility*); the reducer hides instead
 * ([org.example.project.scheduler.domain.TimelineLevels]).
 */
class NoScreenPeriodUnifyTest {

    private val HOUR = 3_600_000L
    private val NOW = 1_000_000_000_000L // fixed reference instant

    private class FixedClock(var now: Long) : AppClock {
        override fun nowMillis(): Long = now
    }

    /** Runs [body] with the reducer's clock pinned at [NOW] (the record strip refills the schedule off it). */
    private fun withClock(body: () -> Unit) {
        val previous = SchedulerReducer.clock
        SchedulerReducer.clock = FixedClock(NOW)
        try {
            body()
        } finally {
            SchedulerReducer.clock = previous
        }
    }

    private fun noScreenPeriods(s: SchedulerState): List<TaskPanel> =
        s.panels.filter { it.noScreen }.sortedBy { it.startEpochMillis }

    private fun span(p: TaskPanel): Pair<Long, Long> = p.startEpochMillis to p.endEpochMillis

    /** A single leaf task "Solo", on screen. */
    private fun stateWithOneTask(): Pair<SchedulerState, TaskId> {
        var s = SchedulerState.empty()
        val c0 = s.lists[s.rootListId]!!.cellIds[0]
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(c0, "Solo"))
        val solo = s.tasks.keys.first { s.tasks[it]!!.title == "Solo" }
        return s to solo
    }

    /** Banks `[start, end]` as completed work for [taskId], bypassing the advance tick. */
    private fun withRecord(s: SchedulerState, taskId: TaskId, start: Long, end: Long): SchedulerState {
        val task = s.tasks.getValue(taskId)
        return s.copy(tasks = s.tasks + (taskId to task.copy(record = task.record + TaskTimeRange(start, end))))
    }

    // ----- laying one over another ------------------------------------------------------------

    @Test
    fun a_no_screen_period_added_over_another_takes_the_stretch_they_share() {
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + 2 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + HOUR, NOW + 3 * HOUR))
        // The one just laid is whole; the other shows up to it. Their union is covered, nothing twice.
        assertEquals(listOf(NOW to NOW + HOUR, NOW + HOUR to NOW + 3 * HOUR), noScreenPeriods(s).map(::span))
        for (period in noScreenPeriods(s)) {
            assertEquals("No screen", period.title)
            assertEquals(PeriodKinds.NO_SCREEN, period.restrictiveKind)
            assertTrue(period.pins.existence)
        }
    }

    @Test
    fun a_period_added_inside_another_stands_in_it_and_removing_it_leaves_no_b_over_its_stretch() = withClock {
        // (At the reducer's clock: a hidden piece more than 90 days behind the line is not kept.)
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + 4 * HOUR))
        val wide = noScreenPeriods(s).single()
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + HOUR, NOW + 2 * HOUR))
        assertEquals(
            listOf(NOW to NOW + HOUR, NOW + HOUR to NOW + 2 * HOUR, NOW + 2 * HOUR to NOW + 4 * HOUR),
            noScreenPeriods(s).map(::span),
        )
        val inner = noScreenPeriods(s).single { span(it) == (NOW + HOUR to NOW + 2 * HOUR) && it.tmBlockId != wide.id }
        s = SchedulerReducer.reduce(s, SchedulerIntent.RemoveTaskPanel(inner.id))
        // `calendar_requirements.md`: removing B places "x -> no B" over it, the newest edit — so the wider "no screen"
        // stands only where x is not (it is whole underneath, and so is B, which *"it actually doesn't remove"*).
        assertEquals(listOf(NOW to NOW + HOUR, NOW + 2 * HOUR to NOW + 4 * HOUR), noScreenPeriods(s).map(::span))
        val x = s.panels.single { it.restrictiveKind == PeriodKinds.noPeriodKind(PeriodKinds.NO_SCREEN) }
        assertEquals(NOW + HOUR to NOW + 2 * HOUR, span(x))
        // Removing x gives both back.
        s = SchedulerReducer.reduce(s, SchedulerIntent.RemoveTaskPanel(x.id))
        assertEquals(
            listOf(NOW to NOW + HOUR, NOW + HOUR to NOW + 2 * HOUR, NOW + 2 * HOUR to NOW + 4 * HOUR),
            noScreenPeriods(s).map(::span),
        )
        assertEquals(listOf(inner.id), noScreenPeriods(s).filter { it.tmBlockId != wide.id }.map { it.id })
        // Neither there, B unpinned is the generated script's to remove, and the wider one, an edit still, takes its place.
        val unpinned = SchedulerIntent.UpdateTaskPanel(inner.id, null, inner.title, inner.startEpochMillis, inner.endEpochMillis, inner.pins.copy(existence = false))
        s = SchedulerReducer.reduce(s, unpinned)
        assertEquals(NOW to NOW + 4 * HOUR, span(noScreenPeriods(s).single()))
        assertEquals(wide.id, noScreenPeriods(s).single().id)
        assertTrue(s.hiddenPanels.isEmpty(), "nothing shows it: it is removed")
    }

    @Test
    fun a_period_laid_across_two_others_stands_over_both() {
        // The newcomer overlaps A and B, which do not overlap each other: each shows where it sticks out.
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + 4 * HOUR, NOW + 5 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + 30 * 60_000, NOW + 4 * HOUR + 30 * 60_000))
        assertEquals(
            listOf(NOW to NOW + 30 * 60_000, NOW + 30 * 60_000 to NOW + 4 * HOUR + 30 * 60_000, NOW + 4 * HOUR + 30 * 60_000 to NOW + 5 * HOUR),
            noScreenPeriods(s).map(::span),
        )
    }

    @Test
    fun two_periods_that_only_abut_stay_two_periods() {
        // They already draw full-width (no time slice holds both), and each is still an object the user can
        // remove on its own — so nothing is fused away.
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + HOUR, NOW + 2 * HOUR))
        assertEquals(
            listOf(NOW to NOW + HOUR, NOW + HOUR to NOW + 2 * HOUR),
            noScreenPeriods(s).map(::span),
        )
    }

    @Test
    fun a_disjoint_period_is_untouched() {
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + 3 * HOUR, NOW + 4 * HOUR))
        assertEquals(
            listOf(NOW to NOW + HOUR, NOW + 3 * HOUR to NOW + 4 * HOUR),
            noScreenPeriods(s).map(::span),
        )
    }

    @Test
    fun an_inactivity_period_overlapping_a_no_screen_one_is_not_fused() {
        // Different kinds say different things (grey refuses everybody; no-screen only the on-screen tasks),
        // so there is no union to take — they are two periods and the calendar shows them as two.
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + 2 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.INACTIVITY, NOW + HOUR, NOW + 3 * HOUR))
        assertEquals(NOW to NOW + 2 * HOUR, span(noScreenPeriods(s).single()))
        assertEquals(NOW + HOUR to NOW + 3 * HOUR, span(s.panels.single { it.inactivity }))
    }

    @Test
    fun the_fuse_is_one_undo_step() {
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + 2 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + HOUR, NOW + 3 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCalendarFocus(true))
        val undone = SchedulerReducer.reduce(s, SchedulerIntent.Undo)
        assertEquals(NOW to NOW + 2 * HOUR, span(noScreenPeriods(undone).single()))
    }

    // ----- dragging one onto another ----------------------------------------------------------

    @Test
    fun a_period_dragged_onto_another_stands_over_it() {
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + 2 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + 6 * HOUR, NOW + 7 * HOUR))
        val dragged = noScreenPeriods(s).last()
        s = SchedulerReducer.reduce(
            s,
            SchedulerIntent.UpdateTaskPanel(
                id = dragged.id,
                taskId = null,
                title = dragged.title,
                startEpochMillis = NOW + HOUR,
                endEpochMillis = NOW + 3 * HOUR,
                pins = dragged.pins,
            ),
        )
        assertEquals(listOf(NOW to NOW + HOUR, NOW + HOUR to NOW + 3 * HOUR), noScreenPeriods(s).map(::span))
        // The panel the user was holding is whole where they put it — the drag must not vanish under them.
        assertEquals(dragged.id, noScreenPeriods(s).last().id)
    }

    // ----- the union is what the other §8 rules then apply to -----------------------------------

    @Test
    fun the_override_and_the_record_strip_run_over_the_whole_union() = withClock {
        val (s0, solo) = stateWithOneTask()
        // Work banked over the hour that only the FUSED span covers, and an on-screen panel over it too.
        var s = withRecord(s0, solo, NOW - 3 * HOUR, NOW - 2 * HOUR)
        s = SchedulerReducer.reduce(
            s,
            SchedulerIntent.AddTaskPanel(solo, "Solo", NOW - 3 * HOUR, NOW - 2 * HOUR, PanelPins(existence = true)),
        )
        // An existing period over the earlier hours, then one laid so that the two fuse across the work.
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW - 6 * HOUR, NOW - 4 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW - 5 * HOUR, NOW - 2 * HOUR))

        assertEquals(
            listOf(NOW - 6 * HOUR to NOW - 5 * HOUR, NOW - 5 * HOUR to NOW - 2 * HOUR),
            noScreenPeriods(s).map(::span),
        )
        assertTrue(
            s.tasks.getValue(solo).record.isEmpty(),
            "the work under the union must go the way it would under a period drawn that wide",
        )
        assertTrue(
            s.panels.none { it.taskId == solo && !it.auto },
            "and so must the on-screen panel it covers",
        )
    }

    // ----- what the user actually sees ---------------------------------------------------------

    @Test
    fun overlapping_periods_each_take_the_whole_day_column_width() {
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + 2 * HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + HOUR, NOW + 3 * HOUR))
        // The blocks the calendar would slice: one per no-screen panel, laid out over the same hours.
        val blocks =
            noScreenPeriods(s).map { p ->
                PlacedRecord(
                    title = p.title,
                    startHour = (p.startEpochMillis - NOW).toFloat() / HOUR,
                    endHour = (p.endEpochMillis - NOW).toFloat() / HOUR,
                    scheduled = false,
                    manual = true,
                    entryId = p.id,
                    noScreen = true,
                )
            }
        val slices = overlapLayout(blocks).values.flatten()
        assertEquals(2, slices.size, "two periods end to end — not a stepped, shared-width shape")
        for (slice in slices) {
            assertEquals(0f, slice.xFraction, 1e-3f)
            assertEquals(1f, slice.widthFraction, 1e-3f)
        }
    }

    // ----- healing what an older build wrote ----------------------------------------------------

    @Test
    fun decode_heals_overlapping_periods_an_older_build_persisted() {
        // Persisted-DB rule: a payload written before this rule existed holds the two panels the user drew,
        // and it must load as the one period the invariant now says they are.
        val json =
            """
            {"rootListId":"L","lists":[{"id":"L","parentCellId":null,"cellIds":["c0"]}],
             "cells":[{"id":"c0","parentListId":"L","taskId":null}],
             "tasks":[],
             "panels":[
               {"id":"panel/0","taskId":null,"title":"No screen","start":0,"end":7200000,"noScreen":true},
               {"id":"panel/1","taskId":null,"title":"No screen","start":3600000,"end":10800000,"noScreen":true}]}
            """.trimIndent()
        val decoded = SchedulerStateCodec.decode(json)
        assertNotNull(decoded)
        val period = decoded.panels.single { it.noScreen }
        assertEquals(0L to 10_800_000L, span(period))
        assertEquals("panel/0", period.id, "the run's earliest keeps its id when no panel is being edited")
    }

    @Test
    fun decode_leaves_a_state_that_already_holds_the_rule_untouched() {
        var s = SchedulerReducer.reduce(SchedulerState.empty(), SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW, NOW + HOUR))
        s = SchedulerReducer.reduce(s, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, NOW + 3 * HOUR, NOW + 4 * HOUR))
        val decoded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))
        assertNotNull(decoded)
        assertEquals(
            listOf(NOW to NOW + HOUR, NOW + 3 * HOUR to NOW + 4 * HOUR),
            noScreenPeriods(decoded).map(::span),
        )
    }

    // ----- the funnel itself ---------------------------------------------------------------------

    @Test
    fun the_domain_rule_touches_nothing_but_the_overlapping_periods() {
        val other = TaskPanel(id = "p/task", taskId = TaskId("t"), title = "T", startEpochMillis = 0, endEpochMillis = 99)
        val a = TaskPanel(id = "p/a", taskId = null, title = "No screen", startEpochMillis = 0, endEpochMillis = 10, noScreen = true)
        val b = TaskPanel(id = "p/b", taskId = null, title = "No screen", startEpochMillis = 5, endEpochMillis = 20, noScreen = true)
        val panels = listOf(other, a, b)

        val fused = SchedulerDomain.unifyNoScreenPeriods(panels)
        assertEquals(listOf("p/task", "p/a"), fused.map { it.id }, "order and the untouched panels are kept")
        assertEquals(0L to 20L, span(fused.single { it.noScreen }))

        // `keepId` names the survivor: the panel the caller is about to apply the override rule for.
        assertEquals("p/b", SchedulerDomain.unifyNoScreenPeriods(panels, keepId = "p/b").single { it.noScreen }.id)

        // Identity-stable when there is nothing to fuse — the common case, on every edit.
        val disjoint = listOf(other, a, b.copy(startEpochMillis = 50, endEpochMillis = 60))
        assertTrue(SchedulerDomain.unifyNoScreenPeriods(disjoint) === disjoint)
    }
}
