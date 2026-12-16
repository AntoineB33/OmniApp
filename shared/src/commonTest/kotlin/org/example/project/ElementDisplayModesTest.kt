package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.DisplayMode
import org.example.project.scheduler.domain.ElementDisplayMode
import org.example.project.scheduler.domain.ElementDisplayModes
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/**
 * User 2026-12-16: *"Every element defines display modes in the action section, like a 'check box' mode"*; *"As much
 * information as possible is sync between devices"*.
 */
class ElementDisplayModesTest {
    private val state = SchedulerState.empty().copy(
        timers = listOf(TimerEntry(id = "a", label = "A"), TimerEntry(id = "b", label = "B"), TimerEntry(id = "c", label = "C")),
    )

    private fun set(s: SchedulerState, mode: DisplayMode, vararg keys: String) =
        SchedulerReducer.reduce(s, SchedulerIntent.SetDisplayModes(keys.toList(), mode))

    @Test
    fun a_row_is_the_default_and_a_mode_set_is_stored() {
        assertEquals(DisplayMode.Row, ElementDisplayModes.modeOf(state, "Timer/a"))
        val checked = set(state, DisplayMode.CheckBox, "Timer/a", "Timer/b")
        assertEquals(DisplayMode.CheckBox, ElementDisplayModes.modeOf(checked, "Timer/a"))
        assertEquals(2, checked.displayModes.size)
        // A plain row is kept (user 2026-12-16: it is what an element holds over a default of another mode).
        assertEquals(DisplayMode.Row, ElementDisplayModes.modeOf(set(checked, DisplayMode.Row, "Timer/a"), "Timer/a"))
    }

    @Test
    fun an_older_payload_has_none_and_a_stored_one_heals() {
        assertEquals(emptyList(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(SchedulerState.empty()))!!.displayModes)
        val checked = set(state, DisplayMode.CheckBox, "Timer/a")
        assertEquals(checked.displayModes, SchedulerStateCodec.decode(SchedulerStateCodec.encode(checked))!!.displayModes)
        // A row this build cannot read, or a plain row stored by hand, is healed away.
        val text = SchedulerStateCodec.encode(checked).replace("\"mode\":\"CheckBox\"", "\"mode\":\"Unknown\"")
        assertEquals(emptyList(), SchedulerStateCodec.decode(text)!!.displayModes)
    }

    @Test
    fun two_devices_setting_two_elements_both_keep_theirs() {
        val base = SchedulerStateCodec.encodeSnapshot(state)
        val here = SchedulerStateCodec.encodeSnapshot(set(state, DisplayMode.CheckBox, "Timer/a"))
        val there = SchedulerStateCodec.encodeSnapshot(set(state, DisplayMode.CheckBox, "Timer/b"))
        val merged = SchedulerStateCodec.decodeSnapshot(SnapshotMerge.merge(base, here, there)!!)!!
        assertEquals(setOf("Timer/a", "Timer/b"), merged.displayModes.map { it.element }.toSet())
    }

    @Test
    fun it_is_a_value_of_every_element_read_and_given_as_every_value_is() {
        val action = AddedAction.ElementDisplayMode
        assertTrue(SearchDomain.isValueAction(action) && action in SearchDomain.ANY_ELEMENT_VALUE_ACTIONS)
        val checked = set(state, DisplayMode.CheckBox, "Timer/a")
        val rows = SearchDomain.resolve(checked, listOf("Timer/a", "Timer/b", "Timer/c"), { emptyMap() })
        assertTrue(SearchDomain.hasValuePairs(checked, action, rows), "its right-click has \"every element's value\"")
        assertEquals("check box", SearchDomain.actionValueText(checked, action, rows[0]))
        val writes = SearchDomain.actionStateWrites(checked, action, rows[0], rows.drop(1))!!
        var s = checked
        for (w in writes) for (i in SearchDomain.addedIntents(s, w.to, w.command, 0L)) s = SchedulerReducer.reduce(s, i)
        assertEquals(listOf(DisplayMode.CheckBox, DisplayMode.CheckBox), listOf("Timer/b", "Timer/c").map { ElementDisplayModes.modeOf(s, it) })
    }
}
