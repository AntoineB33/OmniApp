package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.Associations
import org.example.project.scheduler.domain.ElementAssociation
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.model.TimerEntry
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/** User 2026-12-16: *"The user can associate any element with any other element … in the actions of a timer, the user can associate categories, tasks, windows, a category with another category"*. */
class AssociationsTest {
    private val state = SchedulerState.empty().copy(
        timers = listOf(TimerEntry(id = "t", label = "tea"), TimerEntry(id = "u", label = "nap")),
        mdElements = listOf(MdElement("n", "note")),
    )

    private fun set(s: SchedulerState, key: String, vararg keys: String) = SchedulerReducer.reduce(s, SchedulerIntent.SetAssociated(key, keys.toList()))

    @Test
    fun any_two_elements_both_ways_and_an_md_pair_stays_the_md_elements() {
        val s = set(state, "Timer/t", "Category/c", "Window/Search#2", "Md/n")
        assertEquals(setOf("Category/c", "Window/Search#2", "Md/n"), Associations.of(s, "Timer/t"))
        assertEquals(setOf("Timer/t"), Associations.of(s, "Category/c"), "both ways")
        assertEquals(listOf("Timer/t"), s.mdElements.single().of, "the md element keeps its own")
        assertEquals(2, s.associations.size, "the others are rows")
        // A category with another category.
        assertEquals(setOf("Category/d"), Associations.of(set(state, "Category/c", "Category/d"), "Category/c"))
        // Taken out where it is stored.
        val none = set(s, "Timer/t")
        assertEquals(emptySet(), Associations.of(none, "Timer/t"))
        assertEquals(emptyList(), none.mdElements.single().of)
        assertEquals(emptyList(), none.associations)
        // Never with itself.
        assertEquals(emptySet(), Associations.of(set(state, "Timer/t", "Timer/t"), "Timer/t"))
    }

    @Test
    fun synced_rows_round_trip_heal_and_merge_row_by_row() {
        assertEquals(emptyList(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(SchedulerState.empty()))!!.associations)
        val s = set(state, "Timer/t", "Category/c")
        assertEquals(s.associations, SchedulerStateCodec.decode(SchedulerStateCodec.encode(s))!!.associations)
        assertEquals(
            listOf(ElementAssociation("A", "B")),
            Associations.healed(listOf(ElementAssociation("B", "A"), ElementAssociation("A", "B"), ElementAssociation("A", "A"), ElementAssociation("", "B"))),
        )
        val base = SchedulerStateCodec.encodeSnapshot(state)
        val here = SchedulerStateCodec.encodeSnapshot(set(state, "Timer/t", "Category/c"))
        val there = SchedulerStateCodec.encodeSnapshot(set(state, "Timer/u", "Category/c"))
        val merged = SchedulerStateCodec.decodeSnapshot(SnapshotMerge.merge(base, here, there)!!)!!
        assertEquals(setOf("Timer/t", "Timer/u"), Associations.of(merged, "Category/c"))
    }

    @Test
    fun it_is_a_value_of_every_element_given_as_every_value_is() {
        val action = AddedAction.ElementAssociations
        assertTrue(SearchDomain.isValueAction(action) && action in SearchDomain.ANY_ELEMENT_VALUE_ACTIONS)
        val s0 = set(state, "Timer/t", "Category/c", "Md/n")
        val rows = SearchDomain.resolve(s0, listOf("Timer/t", "Timer/u"), { emptyMap() })
        assertTrue(SearchDomain.hasValuePairs(s0, action, rows))
        var s = s0
        for (w in SearchDomain.actionStateWrites(s0, action, rows[0], rows.drop(1))!!) {
            for (i in SearchDomain.addedIntents(s, w.to, w.command, 0L)) s = SchedulerReducer.reduce(s, i)
        }
        assertEquals(setOf("Category/c", "Md/n"), Associations.of(s, "Timer/u"))
    }
}
