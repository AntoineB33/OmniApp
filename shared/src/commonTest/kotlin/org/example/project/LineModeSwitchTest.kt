package org.example.project

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ChipMode
import org.example.project.scheduler.domain.LineMode
import org.example.project.scheduler.domain.LineModes
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge
import org.example.project.time.AppClock

/**
 * `docs/scheduler/default constraints and optimization goals.md`: one mode on by default and four off, each the user's to switch, an edit of theirs
 * (`scheduler requirements.md`: *"Edits from the user (including mode switches) win over what is on the line"*).
 */
class LineModeSwitchTest {
    private val min = 60_000L
    private val hour = 60 * min
    private val t0 = 1_900_000_000_000L / hour * hour
    private var now = t0
    private lateinit var clockBefore: AppClock

    @BeforeTest
    fun setClock() {
        clockBefore = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock {
            override fun nowMillis(): Long = now
        }
    }

    @AfterTest
    fun giveBack() {
        SchedulerReducer.releaseEngineSeams()
        SchedulerReducer.clock = clockBefore
    }

    private fun r(state: SchedulerState, intent: SchedulerIntent) = SchedulerReducer.reduce(state, intent)

    private fun SchedulerState.switch(mode: LineMode, on: Boolean, at: Long): SchedulerState {
        now = at
        return r(this, SchedulerIntent.SetLineMode(mode, on))
    }

    private fun on(state: SchedulerState, at: Long) = LineModes.onAt(state.modeSwitches, at)

    @Test
    fun only_intensive_when_screen_on_is_on_before_the_user_touches_them() {
        val state = SchedulerState.empty()
        assertEquals(listOf(LineMode.IntensiveWhenScreenOn), on(state, t0))
        assertEquals(ChipMode.INTENSIVE, SchedulerDomain.tpMode(state, anyDeviceUnlocked = true, nowMillis = t0))
        assertEquals(ChipMode.NOTHING or ChipMode.LOCKED, SchedulerDomain.tpMode(state, anyDeviceUnlocked = false, nowMillis = t0))
    }

    @Test
    fun a_mode_is_as_the_user_switched_it_from_there_on_and_not_before() {
        val state = SchedulerState.empty().switch(LineMode.ReadingABook, true, t0 + hour).switch(LineMode.IntensiveWhenScreenOn, false, t0 + 2 * hour)
        assertEquals(listOf(LineMode.IntensiveWhenScreenOn), on(state, t0 + hour - 1))
        assertEquals(listOf(LineMode.IntensiveWhenScreenOn, LineMode.ReadingABook), on(state, t0 + hour))
        assertEquals(listOf(LineMode.ReadingABook), on(state, t0 + 3 * hour))
        assertTrue(ChipMode.refusesEveryBreak(SchedulerDomain.tpMode(state, true, t0 + 3 * hour)))
        // (switched to what it is: nothing changes, and there is nothing to undo)
        assertEquals(state, state.switch(LineMode.ReadingABook, true, t0 + 3 * hour))
    }

    @Test
    fun whether_a_device_is_unlocked_is_told_in_every_mode() {
        val modes = LineMode.entries
        for (mask in 0 until (1 shl modes.size)) {
            val on = modes.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            for (order in listOf(on, on.reversed())) {
                assertTrue(ChipMode.locked(LineModes.atChip(order, unlocked = false)), "$order")
                assertTrue(!ChipMode.locked(LineModes.atChip(order, unlocked = true)), "$order")
            }
        }
    }

    @Test
    fun a_switch_is_saved_and_a_save_from_before_the_modes_has_the_ones_on_by_default() {
        val state = SchedulerState.empty().switch(LineMode.LessIntensiveWhenScreenOn, true, t0).switch(LineMode.IntensiveWhenScreenOn, false, t0 + hour)
        val saved = SchedulerStateCodec.encode(state)
        assertEquals(state.modeSwitches, SchedulerStateCodec.decode(saved)!!.modeSwitches)
        val before = saved.replace(Regex(""","modeSwitches":\[[^]]*]"""), "")
        assertTrue(before != saved, "the field was found in the save")
        assertEquals(listOf(LineMode.IntensiveWhenScreenOn), on(SchedulerStateCodec.decode(before)!!, t0 + 2 * hour))
    }

    /** A build before 2026-12-27 had other modes: its switches are dropped, and the rest of its save is read. */
    @Test
    fun a_save_of_an_older_build_loses_its_old_modes_and_nothing_else() {
        val state = SchedulerState.empty().switch(LineMode.Inactivity, true, t0)
        val old = listOf("noBreak", "notRestingWhenUnlocked", "lookingWhenLocked", "restingWhenLocked").joinToString(",") { """{"mode":"$it","on":true,"atMillis":$t0}""" }
        val saved = SchedulerStateCodec.encode(state)
        val before = saved.replace("\"modeSwitches\":[", "\"modeSwitches\":[$old,")
        assertTrue(before != saved, "the field was found in the save")
        assertEquals(state.modeSwitches, SchedulerStateCodec.decode(before)!!.modeSwitches)
    }

    @Test
    fun what_two_devices_switched_is_all_there() {
        val base = SchedulerState.empty().switch(LineMode.ReadingABook, true, t0)
        val here = base.switch(LineMode.LessIntensive, true, t0 + hour)
        // (there, "reading a book" is taken back, and "intensive screen tasks when screen on" switched off)
        val there = r(base, SchedulerIntent.Undo).switch(LineMode.IntensiveWhenScreenOn, false, t0 + 2 * hour)
        for ((a, b) in listOf(here to there, there to here)) {
            val merged = SnapshotMerge.mergeStates(base, a, b)
            // ("less intensive screen tasks" switched the two it cannot be with off)
            assertEquals(listOf(LineMode.LessIntensive), on(merged, t0 + hour))
            assertEquals(listOf(LineMode.LessIntensive), on(merged, t0 + 3 * hour))
        }
    }

    /** User 2026-12-27: *"There are actions by default that switch some and some off"*. No default ends on a combination that cannot be. */
    @Test
    fun by_default_a_mode_switches_off_those_it_cannot_be_with_and_gives_back_the_default_one() {
        val less = SchedulerState.empty().switch(LineMode.ReadingABook, true, t0).switch(LineMode.LessIntensive, true, t0 + hour)
        assertEquals(listOf(LineMode.LessIntensive), on(less, t0 + hour))
        assertEquals(listOf(LineMode.IntensiveWhenScreenOn), on(less.switch(LineMode.LessIntensive, false, t0 + 2 * hour), t0 + 2 * hour))
        // One Ctrl+Z takes all of it back.
        assertEquals(setOf(LineMode.IntensiveWhenScreenOn, LineMode.ReadingABook), on(r(less, SchedulerIntent.Undo), t0 + hour).toSet())
        var seen = listOf(SchedulerState.empty())
        repeat(3) { step ->
            seen = seen.flatMap { s -> LineMode.entries.map { s.switch(it, !LineModes.isOn(s.modeSwitches, it), t0 + step * hour) } }
            for (s in seen) {
                assertEquals(emptyList(), LineModes.impossible(LineModes.onNow(s.modeSwitches)))
                assertEquals(null, s.editRefusal)
            }
        }
    }

    /** User 2026-12-27: *"but the user can customize it how they want with an error showing when there is an error"*. */
    @Test
    fun what_a_mode_switches_is_the_users_and_what_cannot_be_is_refused_and_said() {
        val mine = r(SchedulerState.empty(), SchedulerIntent.SetModeAction(LineMode.ReadingABook, true, mapOf(LineMode.Inactivity to true, LineMode.IntensiveWhenScreenOn to false)))
        assertEquals(listOf(LineMode.ReadingABook, LineMode.Inactivity), on(mine.switch(LineMode.ReadingABook, true, t0), t0))
        // It is saved, and merged with what another device changed.
        assertEquals(mine.modeActions, SchedulerStateCodec.decode(SchedulerStateCodec.encode(mine))!!.modeActions)
        val theirs = r(SchedulerState.empty(), SchedulerIntent.SetModeAction(LineMode.LessIntensive, false, emptyMap()))
        assertEquals(mine.modeActions + theirs.modeActions, SnapshotMerge.mergeStates(SchedulerState.empty(), mine, theirs).modeActions)
        // Back to the default: nothing is kept of it.
        assertEquals(emptyMap(), r(mine, SchedulerIntent.SetModeAction(LineMode.ReadingABook, true, null)).modeActions)

        // It leaves the default mode on: the two cannot be, nothing is switched, and it says why.
        val wrong = r(SchedulerState.empty(), SchedulerIntent.SetModeAction(LineMode.LessIntensive, true, emptyMap()))
        val refused = wrong.switch(LineMode.LessIntensive, true, t0)
        assertEquals(wrong.modeSwitches, refused.modeSwitches)
        assertTrue("cannot both be on" in refused.editRefusal!!.why, refused.editRefusal!!.why)
        assertEquals(null, LineModes.whyActionImpossible(wrong.modeActions, LineMode.LessIntensive, true))
        // One that switches both on itself is wrong before it is used.
        val never = r(wrong, SchedulerIntent.SetModeAction(LineMode.LessIntensive, true, mapOf(LineMode.ReadingABook to true)))
        assertTrue(LineModes.whyActionImpossible(never.modeActions, LineMode.LessIntensive, true) != null)
    }

    /** Mode "inactivity" switched off by another mode's action leaves its "inactivity" behind it all the same. */
    @Test
    fun inactivity_switched_off_by_an_action_leaves_its_period() {
        val s = r(SchedulerState.empty(), SchedulerIntent.SetModeAction(LineMode.ReadingABook, true, mapOf(LineMode.Inactivity to false)))
        val after = s.switch(LineMode.Inactivity, true, t0).switch(LineMode.ReadingABook, true, t0 + hour)
        assertEquals(listOf(TaskTimeRange(t0, t0 + hour)), after.panels.filter { it.restrictiveKind == PeriodKinds.INACTIVITY }.map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) })
        assertTrue(LineMode.ReadingABook in on(after, t0 + hour) && LineMode.Inactivity !in on(after, t0 + hour))
    }

    @Test
    fun each_switch_is_one_step_of_ctrl_z() {
        for (mode in LineMode.entries) {
            val state = SchedulerState.empty()
            val switched = state.switch(mode, !mode.onByDefault, t0)
            val back = r(switched, SchedulerIntent.Undo)
            assertEquals(on(state, t0 + hour), on(back, t0 + hour), mode.title)
            assertEquals(on(switched, t0 + hour), on(r(back, SchedulerIntent.Redo), t0 + hour), mode.title)
        }
    }

    /** *"Mode "inactivity" → "inactivity""*: the chip leaves it behind, over the work that was there, and one Ctrl+Z takes the switch back whole. */
    @Test
    fun mode_inactivity_leaves_inactivity_where_the_chip_went_in_it() {
        var state = SchedulerState.empty()
        state = r(state, SchedulerIntent.SetCellTitle(state.lists[state.rootListId]!!.cellIds[0], "Work"))
        val work = state.titleToTaskIds.getValue("Work").first()
        now = t0
        state = r(state, SchedulerIntent.AddTaskPanel(work, "Work", t0 - hour, t0 + 3 * hour, PanelPins(existence = true)))
        val switched = state.switch(LineMode.Inactivity, true, t0 + hour)
        // *"Mode rules win over user edits"*: a block put there while the mode is on gives way too.
        now = t0 + hour + 30 * min
        val during = r(switched, SchedulerIntent.AddTaskPanel(work, "Work", t0 + hour + 10 * min, t0 + hour + 50 * min, PanelPins(existence = true)))
        val after = during.switch(LineMode.Inactivity, false, t0 + 2 * hour)
        fun of(s: SchedulerState, what: (org.example.project.scheduler.model.TaskPanel) -> Boolean) =
            s.panels.filter(what).map { TaskTimeRange(it.startEpochMillis, it.endEpochMillis) }.sortedBy { it.startEpochMillis }
        assertEquals(listOf(TaskTimeRange(t0 + hour, t0 + 2 * hour)), of(after) { it.restrictiveKind == PeriodKinds.INACTIVITY })
        assertEquals(listOf(TaskTimeRange(t0 - hour, t0 + hour), TaskTimeRange(t0 + 2 * hour, t0 + 3 * hour)), of(after) { it.taskId == work })
        assertEquals(listOf(LineMode.IntensiveWhenScreenOn), on(after, t0 + 3 * hour))
        now = t0 + 2 * hour + min
        val undone = r(after, SchedulerIntent.Undo)
        assertEquals(during.modeSwitches, undone.modeSwitches)
        assertEquals(of(during) { true }, of(undone) { true })
        val redone = r(undone, SchedulerIntent.Redo)
        assertEquals(after.modeSwitches, redone.modeSwitches)
        assertEquals(of(after) { true }, of(redone) { true })
    }

    @Test
    fun each_mode_is_a_row_of_the_search_window_saying_where_it_stands() {
        val state = SchedulerState.empty().switch(LineMode.ReadingABook, true, t0)
        val rows = SearchDomain.results(state, setOf(SearchDomain.Kind.AppSetting), "mode").filterIsInstance<SearchDomain.ItemResult>()
        for (mode in LineMode.entries) {
            val row = rows.singleOrNull { it.name == "Mode \"${mode.title}\"" }
            assertEquals(if (mode == LineMode.ReadingABook || mode.onByDefault) "on" else "off", row?.detail, mode.title)
        }
    }

    /** A stretch with every screen off is known by the account's pauses too: a break begun there is told at the return, whichever is read first. */
    @Test
    fun the_stretches_with_every_screen_off_are_among_what_the_modes_left() {
        val off = org.example.project.scheduler.model.TaskTimeRange(100L, 200L)
        val none = LineModes.switched(emptyList(), LineMode.IntensiveWhenScreenOn, false, 0L)
        assertEquals(
            listOf(org.example.project.scheduler.domain.BreakMachine.Rest(100L, 200L, org.example.project.scheduler.domain.ChipMode.NOTHING or org.example.project.scheduler.domain.ChipMode.LOCKED)),
            LineModes.passed(none, listOf(off), 50L, 300L),
        )
    }
}
