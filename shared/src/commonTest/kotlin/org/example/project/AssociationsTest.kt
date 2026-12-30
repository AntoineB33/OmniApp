package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.Associations
import org.example.project.scheduler.domain.ElementAssociation
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/**
 * `docs/general/window_row.md` § *Elements*: *"Every element has the lists "categories" and "associations" that can contain any
 * element. A list shows all the elements that have this element as a category, and a list shows which have this element in
 * associations."*
 */
class AssociationsTest {
    private val state = SchedulerState.empty().copy(
        timers = listOf(TimerEntry(id = "t", label = "tea"), TimerEntry(id = "u", label = "nap")),
        mdElements = listOf(MdElement("n", "note"), MdElement("m", "other note")),
    )

    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }
    private fun set(s: SchedulerState, key: String, vararg keys: String) = s.then(SchedulerIntent.SetAssociated(key, keys.toList()))

    @Test
    fun any_element_has_a_list_of_any_and_what_is_in_it_does_not_have_it_in_theirs() {
        val s = set(state, "Timer/t", "Category/c", "Window/Search#2", "Md/n")
        assertEquals(setOf("Category/c", "Window/Search#2", "Md/n"), Associations.of(s, "Timer/t"))
        for (other in listOf("Category/c", "Window/Search#2", "Md/n")) {
            assertEquals(emptySet(), Associations.of(s, other), "one way: $other")
            assertEquals(setOf("Timer/t"), Associations.having(s, other), "and the list of those that have it: $other")
        }
        // A note has its own the same way.
        val note = set(s, "Md/n", "Timer/t", "Md/m")
        assertEquals(setOf("Timer/t", "Md/m"), Associations.of(note, "Md/n"))
        assertEquals(setOf("Md/n"), Associations.having(note, "Timer/t"))
        assertEquals(setOf("Md/n"), Associations.having(note, "Md/m"))
        assertEquals(setOf("Category/c", "Window/Search#2", "Md/n"), Associations.of(note, "Timer/t"), "its own as it was")
        // Emptied, and never with itself.
        assertEquals(emptySet(), Associations.of(set(note, "Timer/t"), "Timer/t"))
        assertEquals(setOf("Timer/t", "Md/m"), Associations.of(set(note, "Timer/t"), "Md/n"), "what the other has stays")
        assertEquals(emptySet(), Associations.of(set(state, "Timer/t", "Timer/t"), "Timer/t"))
    }

    @Test
    fun the_list_of_those_that_have_it_is_edited_too_and_each_change_is_one_step_back() {
        val before = set(state, "Timer/t", "Category/c")
        val s = before.then(SchedulerIntent.SetAssociatedIn("Category/c", listOf("Md/n", "Timer/u")))
        assertEquals(setOf("Md/n", "Timer/u"), Associations.having(s, "Category/c"))
        assertEquals(emptySet(), Associations.of(s, "Timer/t"), "taken out of its list")
        assertEquals(setOf("Category/c"), Associations.of(s, "Md/n"), "a note's own list, whose text is as it was")
        assertEquals(before.mdElements.map { it.text }, s.mdElements.map { it.text })
        for (one in listOf(s, before.then(SchedulerIntent.Dissociate("Category/c", listOf("Timer/t"))), set(before, "Md/n", "Timer/t"))) {
            val back = one.then(SchedulerIntent.Undo)
            assertEquals(before.associations.toSet() to before.mdElements, back.associations.toSet() to back.mdElements)
            val again = back.then(SchedulerIntent.Redo)
            assertEquals(one.associations.toSet() to one.mdElements, again.associations.toSet() to again.mdElements)
            val loaded = SchedulerStateCodec.decode(SchedulerStateCodec.encode(one))!!.then(SchedulerIntent.Undo)
            assertEquals(before.associations.toSet() to before.mdElements, loaded.associations.toSet() to loaded.mdElements, "after a load")
        }
    }

    @Test
    fun its_notes_and_its_timers_are_those_on_either_side_and_taken_off_from_both() {
        val s = set(set(state, "Category/c", "Md/n", "Timer/t"), "Md/m", "Category/c").then(SchedulerIntent.SetAssociatedIn("Category/c", listOf("Md/m", "Timer/u")))
        assertEquals(listOf("n", "m"), MdDomain.associatedWith(s, "Category/c").map { it.id })
        assertEquals(setOf("Timer/t", "Timer/u"), SearchDomain.timersOf(s, "Category/c").toSet())
        val less = s.then(SchedulerIntent.Dissociate("Category/c", listOf("Md/n", "Md/m")), *SearchDomain.timersIntents(s, "Category/c", listOf("Timer/t")).toTypedArray())
        assertEquals(emptyList(), MdDomain.associatedWith(less, "Category/c"))
        assertEquals(listOf("Timer/t"), SearchDomain.timersOf(less, "Category/c"))
        assertEquals(state.mdElements, less.mdElements, "the notes stay")
        val more = less.then(*SearchDomain.timersIntents(less, "Category/c", listOf("Timer/t", "Timer/u")).toTypedArray())
        assertEquals(setOf("Timer/t", "Timer/u"), Associations.of(more, "Category/c"))
    }

    @Test
    fun rows_are_stored_and_merged_and_an_older_one_said_both() {
        assertEquals(emptyList(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(SchedulerState.empty()))!!.associations)
        val s = set(state, "Timer/t", "Category/c")
        val written = SchedulerStateCodec.encode(s)
        assertEquals(s.associations, SchedulerStateCodec.decode(written)!!.associations)
        // The shape before 2026-12-30: two elements associated with each other, no way said.
        val older = written.replace(",\"oneWay\":true", "")
        assertTrue(older != written)
        val healed = SchedulerStateCodec.decode(older)!!
        assertEquals(setOf("Category/c"), Associations.of(healed, "Timer/t"))
        assertEquals(setOf("Timer/t"), Associations.of(healed, "Category/c"))
        assertEquals(healed.associations, SchedulerStateCodec.decode(SchedulerStateCodec.encode(healed))!!.associations, "read once")
        // …and one of a "New …" row, what a new element is given, is that row's alone.
        assertEquals(listOf(ElementAssociation("Creation/Timer", "Category/c")), Associations.eachOther("Category/c", "Creation/Timer"))
        assertEquals(
            listOf(ElementAssociation("B", "A"), ElementAssociation("A", "B")),
            Associations.healed(
                listOf(
                    ElementAssociation("B", "A"), ElementAssociation("A", "B"), ElementAssociation("A", "B"),
                    ElementAssociation("A", "A"), ElementAssociation("", "B"), ElementAssociation("Md/n", "B"),
                ),
            ),
        )
        val base = SchedulerStateCodec.encodeSnapshot(state)
        val here = SchedulerStateCodec.encodeSnapshot(set(state, "Timer/t", "Category/c"))
        val there = SchedulerStateCodec.encodeSnapshot(set(state, "Timer/u", "Category/c"))
        val merged = SchedulerStateCodec.decodeSnapshot(SnapshotMerge.merge(base, here, there)!!)!!
        assertEquals(setOf("Timer/t", "Timer/u"), Associations.having(merged, "Category/c"))
    }

    @Test
    fun both_lists_are_values_of_every_element_given_as_every_value_is() {
        val s0 = set(set(state, "Timer/t", "Category/c", "Md/n"), "Md/m", "Timer/t")
        val rows = SearchDomain.resolve(s0, listOf("Timer/t", "Timer/u"), { emptyMap() })
        for (action in listOf(AddedAction.ElementAssociations, AddedAction.ElementAssociatedIn)) {
            assertTrue(SearchDomain.isValueAction(action) && action in SearchDomain.ANY_ELEMENT_VALUE_ACTIONS)
            assertTrue(SearchDomain.hasValuePairs(s0, action, rows))
        }
        fun given(action: AddedAction) = SearchDomain.actionStateWrites(s0, action, rows[0], rows.drop(1))!!.fold(s0) { s, w ->
            SearchDomain.addedIntents(s, w.to, w.command, 0L).fold(s) { acc, i -> SchedulerReducer.reduce(acc, i) }
        }
        assertEquals(setOf("Category/c", "Md/n"), Associations.of(given(AddedAction.ElementAssociations), "Timer/u"))
        assertEquals(setOf("Md/m"), Associations.having(given(AddedAction.ElementAssociatedIn), "Timer/u"))
    }
}
