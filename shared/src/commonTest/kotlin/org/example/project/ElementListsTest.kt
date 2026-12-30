package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementList
import org.example.project.scheduler.domain.ElementLists
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/** `docs/general/window_row.md` § *Elements*: *"any element can get a priority value, any lists of elements with any title, a row for timers etc..."* */
class ElementListsTest {
    private val a = "Md/md-1"
    private val b = "Md/md-2"
    private val account = SchedulerState.empty().copy(mdElements = (1..3).map { MdElement("md-$it", "# Note $it") })

    private fun SchedulerState.then(vararg intents: SchedulerIntent) = intents.fold(this) { s, i -> SchedulerReducer.reduce(s, i) }

    /** [element] given one more list, as the "Add a list" button and its two fields do. */
    private fun SchedulerState.withList(element: String, title: String, vararg members: String, at: Long = 1_000L): SchedulerState {
        val list = ElementList(ElementLists.idOf(element, at, elementLists.map { it.id }), element, title, members.toList())
        return then(SchedulerIntent.SetElementLists(element, ElementLists.of(this, element) + list))
    }

    @Test
    fun an_element_gets_lists_of_any_elements_with_any_title() {
        val s = account.withList(a, "To buy", b, "Task/t").withList(a, "", "Category/c", a)
        assertEquals(listOf("To buy" to listOf(b, "Task/t"), "" to listOf("Category/c", a)), ElementLists.of(s, a).map { it.title to it.members })
        assertEquals(2, s.elementLists.map { it.id }.toSet().size, "two made at the same instant are two")
        assertEquals(emptyList(), ElementLists.of(s, b))
        // Its title and its elements changed, then the list gone.
        val (first, second) = ElementLists.of(s, a)
        val changed = s.then(SchedulerIntent.SetElementLists(a, listOf(first.copy(title = "Bought", members = first.members - b), second)))
        assertEquals(listOf("Bought" to listOf("Task/t"), "" to listOf("Category/c", a)), ElementLists.of(changed, a).map { it.title to it.members })
        val gone = changed.then(SchedulerIntent.SetElementLists(a, listOf(second)))
        assertEquals(listOf(second), ElementLists.of(gone, a))
        // Each one step back, and forward, after a load too.
        for ((before, after) in listOf(account to account.withList(a, "To buy"), s to changed, changed to gone)) {
            assertEquals(before.elementLists.toSet(), after.then(SchedulerIntent.Undo).elementLists.toSet())
            assertEquals(after.elementLists.toSet(), after.then(SchedulerIntent.Undo, SchedulerIntent.Redo).elementLists.toSet())
            assertEquals(before.elementLists.toSet(), SchedulerStateCodec.decode(SchedulerStateCodec.encode(after))!!.then(SchedulerIntent.Undo).elementLists.toSet())
        }
        assertEquals(account.elementLists, account.withList("Creation/Task", "none").elementLists, "a \"New …\" row is no element")
    }

    @Test
    fun they_are_stored_healed_merged_and_absent_in_what_was_written_before() {
        val s = account.withList(a, "To buy", b)
        val written = SchedulerStateCodec.encode(s)
        assertEquals(s.elementLists, SchedulerStateCodec.decode(written)!!.elementLists)
        val before = written.replace(Regex(""","elementLists":\[[^]]*][^]]*]"""), "")
        assertTrue("elementLists\":[" !in before && before != written)
        assertEquals(emptyList(), SchedulerStateCodec.decode(before)!!.elementLists)
        assertEquals(
            listOf(ElementList("x", a, "t", listOf(b))),
            ElementLists.healed(listOf(ElementList("x", a, "t", listOf(b, b, "")), ElementList("x", b), ElementList("", a), ElementList("y", ""))),
        )
        // Two devices: one names it, the other fills it; each makes one of its own.
        val base = SchedulerStateCodec.encodeSnapshot(s)
        val list = ElementLists.of(s, a).single()
        val here = s.then(SchedulerIntent.SetElementLists(a, listOf(list.copy(title = "Shopping")))).withList(a, "here", at = 2_000L)
        val there = s.then(SchedulerIntent.SetElementLists(a, listOf(list.copy(members = list.members + "Task/t")))).withList(a, "there", at = 3_000L)
        val merged = SchedulerStateCodec.decodeSnapshot(SnapshotMerge.merge(base, SchedulerStateCodec.encodeSnapshot(here), SchedulerStateCodec.encodeSnapshot(there))!!)!!
        assertEquals(
            setOf("Shopping" to listOf(b, "Task/t"), "here" to emptyList(), "there" to emptyList()),
            ElementLists.of(merged, a).map { it.title to it.members }.toSet(),
        )
    }

    @Test
    fun they_are_a_value_read_and_given_to_others_as_every_value_is() {
        val s0 = account.withList(a, "To buy", b, "Task/t").withList(b, "old", "Task/u")
        val rows = SearchDomain.resolve(s0, listOf(a, b), { emptyMap() })
        val action = AddedAction.ElementTitledLists
        assertTrue(SearchDomain.isValueAction(action) && action in SearchDomain.ANY_ELEMENT_VALUE_ACTIONS)
        assertTrue(SearchDomain.actionValueText(s0, action, rows[0]).orEmpty().startsWith("To buy: "), "${SearchDomain.actionValueText(s0, action, rows[0])}")
        val s = SearchDomain.actionStateWrites(s0, action, rows[0], rows.drop(1))!!.fold(s0) { s, w ->
            SearchDomain.addedIntents(s, w.to, w.command, 0L).fold(s) { acc, i -> SchedulerReducer.reduce(acc, i) }
        }
        assertEquals(listOf("To buy" to listOf(b, "Task/t")), ElementLists.of(s, b).map { it.title to it.members })
        assertEquals(ElementLists.of(s0, a), ElementLists.of(s, a), "the first keeps its own")
        assertEquals(2, s.elementLists.map { it.id }.toSet().size)
    }
}
