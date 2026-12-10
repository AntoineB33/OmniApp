package org.example.project.spec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.SchedulerDomain.PanelOutline
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.SleepSchedule
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * `docs/scheduler/calendar_requirements.md`:
 *  - *"If the user wants to remove B at [20, 70], under the hood it actually doesn't remove B but places a period x
 *    outlined in blue with 'x -> no B'. The generated script can't remove x [20, 70]."*
 *  - *"If the user unpins a block outlined in blue, it is not outlined in blue anymore and the generated script can
 *    remove it."*
 */
class RemovalPeriodTest {
    private val day = 86_400_000L
    private val h = 3_600_000L
    private val t0 = 1_900_800_000_000L / day * day
    private val now = t0 + 9 * h

    private fun planned(state: SchedulerState): SchedulerState {
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val first = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        SchedulerReducer.frozenScreenBreaks = { first }
        SchedulerReducer.scheduleHorizonEndMillis = { it + 3 * day }
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        return try {
            SchedulerReducer.reduce(state, SchedulerIntent.RefreshSchedule(now, horizonCapMillis = now + 3 * day))
        } finally {
            SchedulerReducer.releaseEngineSeams()
            java.util.TimeZone.setDefault(zone)
        }
    }

    private fun account(): SchedulerState {
        DefaultRulesOracle.zone = java.time.ZoneOffset.UTC
        val state = SchedulerState.empty().copy(sleep = SleepSchedule(anchorEpochDay = t0 / day), screenBreaks = SchedulerDomain.DEFAULT_SCREEN_BREAKS)
        return SchedulerReducer.reduce(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
    }

    @Test
    fun removing_a_block_the_plan_laid_places_a_blue_period_the_plan_keeps_it_out_of() {
        var state = planned(account())
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        val removed = state.panels.first { it.taskId == work && it.auto && it.startEpochMillis > now + h }
        state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(removed.id))
        val x = state.panels.single { it.periodKind == PeriodKinds.noTaskKind(work) }
        assertEquals(removed.startEpochMillis to removed.endEpochMillis, x.startEpochMillis to x.endEpochMillis, "x is not over B's span")
        assertEquals(PanelOutline.User, SchedulerDomain.panelOutline(x), "x is not outlined in blue")
        assertEquals("no Work", x.title)

        // The generated script runs again: x stays, and B is nowhere in it.
        state = planned(state)
        assertTrue(state.panels.any { it.id == x.id }, "the plan removed x")
        val inX = state.panels.filter { it.taskId == work && it.endEpochMillis > x.startEpochMillis && it.startEpochMillis < x.endEpochMillis }
        assertTrue(inX.isEmpty(), "B laid again in x: $inX")
        // …and only there: the rest of the day is planned as before.
        val after = state.panels.filter { it.taskId == work && it.startEpochMillis >= x.endEpochMillis && it.startEpochMillis < x.endEpochMillis + 3 * h }
        assertTrue(after.isNotEmpty(), "nothing planned in the three hours after x: ${state.panels.filter { it.taskId == work }.map { DefaultRulesOracle.clock(it.startEpochMillis) + ".." + DefaultRulesOracle.clock(it.endEpochMillis) + " auto=" + it.auto }}")
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val record = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        val broken = DefaultRulesOracle.check(DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, record)).filter { it.rule.startsWith("a removed task") }
        assertTrue(broken.isEmpty(), broken.joinToString(", "))
    }

    @Test
    fun removing_a_block_the_user_placed_places_x_too() {
        var state = account()
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", now + 2 * h, now + 3 * h, PanelPins(existence = true)))
        val placed = state.panels.single { it.taskId == work }
        state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(placed.id))
        assertTrue(state.panels.none { it.id == placed.id }, "the block is still there")
        val x = state.panels.single { it.periodKind == PeriodKinds.noTaskKind(work) }
        assertEquals(now + 2 * h to now + 3 * h, x.startEpochMillis to x.endEpochMillis)
        // Every other task may run in x: the period refuses B alone.
        assertEquals(0.0, state.tasks.getValue(work).resilienceFor(x.restrictiveKind))
        assertEquals(1.0, PeriodKinds.resilienceFor(emptyMap(), x.restrictiveKind, org.example.project.scheduler.model.TaskId("another")))
        // Saved and loaded (and so synced) as any period the user drew: no new field, its kind names B.
        val loaded = org.example.project.scheduler.persistence.SchedulerStateCodec.decode(org.example.project.scheduler.persistence.SchedulerStateCodec.encode(state))!!
        val back = loaded.panels.single { it.id == x.id }
        assertEquals(x.restrictiveKind, back.restrictiveKind)
        assertEquals(PanelOutline.User, SchedulerDomain.panelOutline(back))
        assertTrue(PeriodKinds.noTaskKind(work) !in loaded.allPeriodKinds, "x's kind offered among the kinds the user picks")
    }

    /** `consequences.md`: *"If a user edit forbids "20s break" on [now, +∞), then there is no 20s break in the future."* */
    @Test
    fun a_user_edit_forbidding_the_20s_break_ahead_leaves_none() {
        var state = planned(account())
        val far = now + 3 * day
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.noPeriodKind(PeriodKinds.BREAK_20S), now, far))
        state = planned(state)
        val env = SchedulerDomain.breakEnvironment(state, now, far, TimeZone.UTC)
        val record = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        val line = DrawnLine.of(state, now, far, TimeZone.UTC, record)
        // (far stands for +∞: a 20s break may start where the edit ends)
        val twenties = line.breaks20.filter { it.end > now && it.start < far }
        assertTrue(twenties.isEmpty(), "20s breaks ahead: ${twenties.take(5).map { DefaultRulesOracle.clock(it.start) }}")
        // and the other breaks still stand (the edit is no "no screen")
        assertTrue(line.breaks5.any { it.start > now }, "no 5min break left either")
    }

    @Test
    fun removing_a_period_places_x_and_the_rules_lay_nothing_of_its_kind_there() {
        // `calendar_requirements.md` names no kind of block: B a period, "x -> no B" refuses B's kind. Here B is a "no
        // screen" period the user drew over tonight's bedtime: removed, neither the night, nor the hour before bed, nor a
        // 5min or 15min break (each "→ no screen") is laid in x.
        var state = planned(account())
        val night = SchedulerDomain.projectedSleepPeriods(state, now, now + day, TimeZone.UTC).first { it.kind == PeriodKinds.SLEEP }
        val from = night.startMillis - 2 * h
        val to = night.startMillis + 2 * h
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, from, to))
        val drawn = state.panels.single { it.isRestrictivePeriod && it.restrictiveKind == PeriodKinds.NO_SCREEN && it.startEpochMillis == from }
        state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(drawn.id))
        assertTrue(state.panels.none { it.id == drawn.id }, "the period is still there")
        val x = state.panels.single { it.restrictiveKind == PeriodKinds.noPeriodKind(PeriodKinds.NO_SCREEN) }
        assertEquals(from to to, x.startEpochMillis to x.endEpochMillis)
        assertEquals(PanelOutline.User, SchedulerDomain.panelOutline(x), "x is not outlined in blue")
        assertEquals("no " + drawn.title, x.title)
        // Every task may run in it: it says nothing of tasks.
        assertEquals(1.0, state.tasks.values.first { it.title == "Work" }.resilienceFor(x.restrictiveKind))
        assertTrue(x.restrictiveKind !in state.allPeriodKinds, "x's kind offered among the kinds the user picks")

        state = planned(state)
        val rest = SchedulerDomain.projectedSleepPeriods(state, now, now + day, TimeZone.UTC)
            .filter { it.kind == PeriodKinds.SLEEP || it.kind == PeriodKinds.BEFORE_BED || it.kind == PeriodKinds.NO_SCREEN }
        assertTrue(rest.none { it.startMillis < to && from < it.endMillis }, "the night laid in x: ${rest.map { DefaultRulesOracle.clock(it.startMillis) + ".." + DefaultRulesOracle.clock(it.endMillis) + " " + it.kind }}")
        assertTrue(rest.any { it.kind == PeriodKinds.SLEEP && it.startMillis == to }, "the night does not resume at x's end")
        val env = SchedulerDomain.breakEnvironment(state, now, now + 3 * day, TimeZone.UTC)
        val record = SchedulerDomain.stepScreenBreaks(state.screenBreaks, null, now, env.periods, DynamicPeriods.MODE_AT_SCREEN).record
        val broken = DefaultRulesOracle.check(DrawnLine.of(state, now, now + 3 * day, TimeZone.UTC, record))
        assertTrue(broken.isEmpty(), broken.joinToString(", "))

        // Removing x takes the removal back (a reading): no "no x" is placed.
        state = SchedulerReducer.reduce(state, SchedulerIntent.RemoveTaskPanel(x.id))
        assertTrue(state.panels.none { it.isRestrictivePeriod && PeriodKinds.isRemovalKind(it.restrictiveKind) }, "a removal of x placed something")
    }

    @Test
    fun an_unpinned_block_is_not_blue_and_not_the_users_edit() {
        var state = account()
        val work = state.tasks.entries.first { it.value.title == "Work" }.key
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddTaskPanel(work, "Work", now + 2 * h, now + 3 * h, PanelPins(existence = true)))
        val placed = state.panels.single { it.taskId == work }
        assertEquals(PanelOutline.User, SchedulerDomain.panelOutline(placed))
        val unpinned = placed.copy(pinned = false, pins = PanelPins())
        assertEquals(PanelOutline.None, SchedulerDomain.panelOutline(unpinned), "an unpinned block is still outlined in blue")
        assertTrue(!SchedulerDomain.isUsersEdit(unpinned), "an unpinned block is still read as the user's edit")
        // Unpinned by the switch, the generated script removes it (it lays its own blocks where the score says).
        state = SchedulerReducer.reduce(state, SchedulerIntent.UpdateTaskPanel(placed.id, work, "Work", placed.startEpochMillis, placed.endEpochMillis, PanelPins()))
        assertEquals(PanelOutline.None, SchedulerDomain.panelOutline(state.panels.single { it.id == placed.id }))
        state = planned(state)
        assertTrue(state.panels.none { it.id == placed.id }, "the generated script kept the unpinned block")
    }

    @Test
    fun an_unpinned_period_is_not_blue_survives_a_reload_and_the_generated_script_removes_it() {
        var state = account()
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, now + 2 * h, now + 3 * h))
        state = SchedulerReducer.reduce(state, SchedulerIntent.AddRestrictivePeriod(PeriodKinds.NO_SCREEN, now + 5 * h, now + 6 * h))
        val (kept, period) = state.panels.filter { it.isRestrictivePeriod }.sortedBy { it.startEpochMillis }.let { it[1] to it[0] }
        assertEquals(PanelOutline.User, SchedulerDomain.panelOutline(period))
        assertTrue(SchedulerDomain.pinsOf(period).existence, "a period the user drew does not show its pin")

        // The pin switched off (the Search window's Pins action: `SearchDomain.blockPanelIntent`).
        state = SchedulerReducer.reduce(state, SchedulerIntent.UpdateTaskPanel(period.id, null, period.title, period.startEpochMillis, period.endEpochMillis, SchedulerDomain.pinsOf(period).copy(existence = false)))
        val unpinned = state.panels.single { it.id == period.id }
        assertEquals(PanelOutline.None, SchedulerDomain.panelOutline(unpinned), "an unpinned period is still outlined in blue")
        assertTrue(!SchedulerDomain.isUsersEdit(unpinned))
        assertTrue(!SchedulerDomain.pinsOf(unpinned).existence)

        // Saved and loaded: still unpinned; a payload written before the flag (none on the wire) is pinned.
        val codec = org.example.project.scheduler.persistence.SchedulerStateCodec
        val json = codec.encode(state)
        assertTrue(codec.decode(json)!!.panels.single { it.id == period.id }.periodUnpinned, "unpinning lost on reload")
        val before = json.replace("\"periodUnpinned\":true,", "").replace(",\"periodUnpinned\":true", "")
        assertTrue(before != json, "the flag is not on the wire")
        assertEquals(PanelOutline.User, SchedulerDomain.panelOutline(codec.decode(before)!!.panels.single { it.id == period.id }))

        // The generated script removes it; the period still pinned stays.
        state = planned(state)
        assertTrue(state.panels.none { it.id == period.id }, "the generated script kept the unpinned period")
        assertTrue(state.panels.any { it.id == kept.id }, "the generated script removed a pinned period")
    }
}
