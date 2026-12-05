package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.WellKnownIds
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState

/**
 * User rule 2026-12-01: *"Add anything in the timeline. What do you think should appear in the 'add' window? The global
 * root, then a parent for the periods etc…?"* — the calendar's "add…" lays what it keeps out as a tree to navigate
 * ([SearchDomain.navigationTreeOf]): the global root, then a node per type, each holding its creation row first. Measured
 * on a real account: 168 rows flat (141 tasks first, the periods after them), 6 at the root of the tree.
 */
class AddWindowTreeTest {
    private val now = 4_000_000_000_000L

    private fun state(): SchedulerState {
        var s = SchedulerState.empty()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds[0], "Work"))
        return s
    }

    private fun addRows(s: SchedulerState): List<SearchDomain.Result> {
        val c = SearchDomain.calendarAddConfig(now)
        return SearchDomain.results(s, c.kinds, "", filters = c.filters, sorts = c.sorts, nowMillis = now)
    }

    @Test
    fun the_add_window_opens_as_a_tree() {
        assertTrue(SearchDomain.calendarAddConfig(now).navigationTree, "\"add…\" opens with \"Tree to navigate\" on")
    }

    @Test
    fun the_global_root_then_a_node_per_type() {
        val s = state()
        val rows = addRows(s)
        val tree = assertNotNull(SearchDomain.navigationTreeOf(s, rows))
        // User 2026-12-05: the tasks are one node, "Tasks", as every other type — the global root, then "New task", in it.
        val tasks = SearchDomain.typeNodeKey(Kind.Task)
        assertEquals(tasks, SearchDomain.keyOf(tree.roots.first()), "\"Tasks\" comes first: ${tree.roots}")
        assertEquals("Tasks", tree.roots.first().name)
        assertTrue(tree.roots.none { it.kind == Kind.Task || it.kind == Kind.Creation && (it as SearchDomain.ItemResult).id == Kind.Task.name }, "no task row at the root")
        val first = tree.rowsOf.getValue(tasks).first()
        assertTrue(first is SearchDomain.TaskResult && first.taskId == WellKnownIds.ROOT_TASK, "the global root first in it: ${tree.rowsOf[tasks]}")
        assertEquals(Kind.Creation, tree.rowsOf.getValue(tasks)[1].kind, "then New task")
        val periods = SearchDomain.typeNodeKey(Kind.RestrictivePeriod)
        assertTrue(tree.roots.any { SearchDomain.keyOf(it) == periods }, "a node holds the periods")
        val held = tree.rowsOf.getValue(periods)
        assertEquals(Kind.Creation, held.first().kind, "its creation row first")
        assertEquals(rows.filter { it.kind == Kind.RestrictivePeriod }, held.drop(1), "then every period the list keeps, in its order")
        // Every row the configuration keeps is reached: at the root, under a node, or under the global root.
        val reached = tree.roots + tree.rowsOf.values.flatten()
        rows.filterNot { it.kind == Kind.Task }.forEach { row -> assertTrue(row in reached, "${row.name} is reached") }
    }

    @Test
    fun one_type_stays_flat() {
        val s = state()
        val rows = addRows(s).filter { it.kind == Kind.Alarm || (it is SearchDomain.ItemResult && it.kind == Kind.Creation && it.id == Kind.Alarm.name) }
        assertNull(SearchDomain.navigationTreeOf(s, rows), "a tree of one node adds a click and says nothing")
    }

    @Test
    fun a_type_with_its_creation_row_alone_keeps_it_at_the_root() {
        val s = state()
        val rows = addRows(s).filter { it.kind != Kind.Alarm }
        val tree = assertNotNull(SearchDomain.navigationTreeOf(s, rows))
        assertTrue(tree.roots.any { it.kind == Kind.Creation && (it as SearchDomain.ItemResult).id == Kind.Alarm.name }, "\"New alarm\" at the root")
        assertTrue(SearchDomain.typeNodeKey(Kind.Alarm) !in tree.rowsOf, "no node of one row")
    }

    /** The tasks no tree reaches stand under their own node, inside "Tasks": nothing about tasks at the root but it. */
    @Test
    fun the_tasks_out_of_every_tree_are_under_tasks() {
        val s = SchedulerReducer.reduce(state(), SchedulerIntent.CreatePathlessTask("loose"))
        val tree = assertNotNull(SearchDomain.navigationTreeOf(s, addRows(s)))
        val held = tree.rowsOf.getValue(SearchDomain.typeNodeKey(Kind.Task))
        assertEquals(listOf(Kind.Task, Kind.Creation, Kind.Type), held.map { it.kind }, "the global root, New task, then the node: $held")
        assertEquals(SearchDomain.OUT_OF_TREE_KEY, SearchDomain.keyOf(held.last()))
        assertEquals(listOf("loose"), tree.rowsOf.getValue(SearchDomain.OUT_OF_TREE_KEY).map { it.name })
    }

    @Test
    fun no_node_is_listed_by_a_search() {
        assertTrue(SearchDomain.results(state(), Kind.entries.toSet(), "").none { it.kind == Kind.Type }, "a type node is no element of the account")
    }
}
