package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.Associations
import org.example.project.scheduler.domain.DefaultLevels
import org.example.project.scheduler.domain.DisplayMode
import org.example.project.scheduler.domain.ElementDefaults
import org.example.project.scheduler.domain.ElementDisplayModes
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/**
 * User 2026-12-16: *"By default, a task element is associated with an md file"*; *"even the default value has a default
 * value and so on…"* — the defaults of the values every element has ([ElementDefaults]).
 */
class ElementDefaultsTest {
    private val newTask = ElementDefaults.keyAt(Kind.Task, 1)
    private val newTimer = ElementDefaults.keyAt(Kind.Timer, 1)
    private val state = SchedulerState.empty().copy(
        timers = listOf(TimerEntry(id = "t", label = "tea")),
        categories = SchedulerState.empty().categories + org.example.project.scheduler.model.Category(id = org.example.project.scheduler.model.CategoryId("p"), title = "Home"),
    )

    private fun run(s: SchedulerState, intents: List<SchedulerIntent>) = intents.fold(s) { acc, i -> SchedulerReducer.reduce(acc, i) }
    private fun run(s: SchedulerState, vararg intents: SchedulerIntent) = run(s, intents.toList())
    private fun newTaskKey(before: SchedulerState, after: SchedulerState) =
        SearchDomain.taskKey(after.tasks.keys.first { it !in before.tasks })

    @Test
    fun a_task_has_an_md_file_of_its_own_by_default_made_when_first_written() {
        val s = run(state, SchedulerIntent.CreateTask("gym"))
        val gym = newTaskKey(state, s)
        val notes = ElementDefaults.notesOf(s, gym)
        assertTrue(notes.followed && notes.mds.size == 1 && notes.mds.single().text.isEmpty(), "an md file of its own, empty: $notes")
        assertEquals(state.mdElements.size, s.mdElements.size, "none stored before it is written")
        assertEquals(emptyList(), ElementDefaults.notesOf(s, "Timer/t").mds, "a timer: none")
        // Written: its own, associated with it alone.
        val written = run(s, SchedulerIntent.SetMdElements(ElementDefaults.ownNotes(s, listOf(gym), listOf("legs"))))
        assertEquals(listOf("legs"), MdDomain.associatedWith(written, gym).map { it.text })
        assertTrue(!ElementDefaults.notesOf(written, gym).followed)
        // Its ✕: none, though the default has one.
        assertEquals(emptyList(), ElementDefaults.notesOf(run(s, SchedulerIntent.SetHeld(ElementDefaults.heldId(gym, AddedAction.ElementMd), true)), gym).mds)
    }

    @Test
    fun the_new_task_row_s_notes_are_the_texts_every_task_follows_each_its_own_copy() {
        val s0 = run(state, SchedulerIntent.SetMdElements(MdDomain.added(state.mdElements, "m", listOf(newTask), "## Why")))
        val s = run(s0, SchedulerIntent.CreateTask("a"))
        val a = newTaskKey(s0, s)
        assertEquals(listOf("## Why"), ElementDefaults.notesOf(s, a).mds.map { it.text })
        val written = run(s, SchedulerIntent.SetMdElements(ElementDefaults.ownNotes(s, listOf(a), listOf("## Why: strength"))))
        assertEquals(listOf("## Why"), MdDomain.associatedWith(written, newTask).map { it.text }, "the default untouched")
        // Its default's default: level 2's, which level 1 follows once it holds none.
        val two = ElementDefaults.keyAt(Kind.Task, 2)
        val s2 = run(state, SchedulerIntent.SetMdElements(MdDomain.added(state.mdElements, "d", listOf(two), "deep")))
        assertEquals(listOf("deep"), ElementDefaults.notesOf(s2, newTask).mds.map { it.text })
    }

    @Test
    fun display_mode_follows_its_default_until_the_element_has_its_own() {
        val s = run(state, SchedulerIntent.SetDisplayModes(listOf(ElementDefaults.keyAt(Kind.Timer, 2)), DisplayMode.CheckBox))
        assertEquals(DisplayMode.CheckBox, ElementDisplayModes.modeOf(s, newTimer), "level 1 follows level 2")
        assertEquals(DisplayMode.CheckBox, ElementDisplayModes.modeOf(s, "Timer/t"), "an element follows level 1")
        val own = run(s, SchedulerIntent.SetDisplayModes(listOf("Timer/t"), DisplayMode.Row))
        assertEquals(DisplayMode.Row, ElementDisplayModes.modeOf(own, "Timer/t"), "a plain row kept over the default")
        assertEquals(DisplayMode.CheckBox, ElementDisplayModes.modeOf(run(own, SchedulerIntent.SetDisplayModes(listOf("Timer/t"), null)), "Timer/t"), "back to it")
        assertEquals(DisplayMode.Row, ElementDisplayModes.modeOf(state, "Timer/t"))
    }

    @Test
    fun a_new_element_is_given_its_kind_s_associations_and_parents() {
        val s0 = run(
            state,
            SchedulerIntent.SetAssociated(newTimer, listOf("Category/c")),
            *ElementTree.parentIntents(state, listOf(newTimer), "Category/p", on = true).toTypedArray(),
        )
        assertEquals(setOf("Category/c"), ElementDefaults.associationsOf(s0, newTimer))
        val s = run(s0, SchedulerIntent.SetTimers(s0.timers + TimerEntry(id = "u", label = "nap")))
        assertEquals(setOf("Category/c"), Associations.of(s, "Timer/u"))
        assertTrue("Category/p" in ElementTree.parentsOf(s, "Timer/u"), "its parent: ${ElementTree.parentsOf(s, "Timer/u")}")
        assertEquals(emptySet(), Associations.of(s, "Timer/t"), "an element that was there keeps its own")
        // Set to none by hand, level 1 holds none, though level 2 has some.
        val two = ElementDefaults.keyAt(Kind.Timer, 2)
        val s2 = run(state, SchedulerIntent.SetAssociated(two, listOf("Category/d")))
        assertEquals(setOf("Category/d"), ElementDefaults.associationsOf(s2, newTimer))
        assertEquals(emptySet(), ElementDefaults.associationsOf(run(s2, SchedulerIntent.SetAssociated(newTimer, emptyList())), newTimer))
    }

    @Test
    fun made_its_default_and_back_along_the_chain() {
        val timer = SearchDomain.resolve(state, listOf("Timer/t"), { emptyMap() }).single()
        val modes = run(state, SchedulerIntent.SetDisplayModes(listOf("Timer/t"), DisplayMode.CheckBox))
        val action = AddedAction.ElementDisplayMode
        assertEquals(Kind.Timer, DefaultLevels.defaultKindOf(action, listOf(timer)))
        val s = run(modes, DefaultLevels.makeDefaultValue(modes, Kind.Timer, action, 0, timer, 0L))
        assertEquals(DisplayMode.CheckBox, ElementDisplayModes.modeOf(s, newTimer))
        val row = SearchDomain.resolve(s, listOf(newTimer), { emptyMap() }).single()
        val back = run(s, DefaultLevels.backToDefaultValue(s, Kind.Timer, action, 1, listOf(row), 0L))
        assertEquals(DisplayMode.Row, ElementDisplayModes.modeOf(back, newTimer), "level 1 follows the app's again")
    }

    @Test
    fun held_marks_round_trip_and_merge_and_an_older_payload_has_none() {
        assertEquals(emptyList(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(SchedulerState.empty()))!!.heldValues)
        val s = run(state, SchedulerIntent.SetAssociated(newTimer, emptyList()))
        assertEquals(listOf(ElementDefaults.heldId(newTimer, AddedAction.ElementAssociations)), s.heldValues)
        assertEquals(s.heldValues, SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))!!.heldValues)
        val base = SchedulerStateCodec.encodeSnapshot(state)
        val here = SchedulerStateCodec.encodeSnapshot(s)
        val there = SchedulerStateCodec.encodeSnapshot(run(state, SchedulerIntent.SetHeld("Creation/Task|ElementMd", true)))
        assertEquals(2, SchedulerStateCodec.decodeSnapshot(SnapshotMerge.merge(base, here, there)!!)!!.heldValues.size)
        // A plain row stored by an older build is kept now: it is what an element holds over a default.
        val plain = run(state, SchedulerIntent.SetDisplayModes(listOf("Timer/t"), DisplayMode.Row))
        assertEquals(plain.displayModes, SchedulerStateCodec.decode(SchedulerStateCodec.encode(plain))!!.displayModes)
    }
}
