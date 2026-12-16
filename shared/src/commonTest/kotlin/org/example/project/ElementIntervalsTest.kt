package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.ElementIntervals
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskPanel
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-16: *"in the timeline, there are intervals of elements, so there are infinite sub intervals of those elements
 * … in W, there is an infinite amount of intervals of element rows, and bounds"*; *"filter for only intervals of elements …
 * only those that are not included in others, which result in a finite list"*.
 */
class ElementIntervalsTest {
    private val hour = 3_600_000L
    private val read = TaskId("read")
    private val gym = TaskId("gym")
    private val state = SchedulerState.empty().let { s ->
        s.copy(
            tasks = s.tasks + (read to Task(read, "Read")) + (gym to Task(gym, "Gym")),
            panels = listOf(
                // Two touching runs of Read: one stretch, 10:00 → 12:00.
                TaskPanel("p1", read, "Read", 10 * hour, 11 * hour),
                TaskPanel("p2", read, "Read", 11 * hour, 12 * hour),
                TaskPanel("p3", gym, "Gym", 13 * hour, 14 * hour),
                // A later run of Read: a stretch of its own.
                TaskPanel("p4", read, "Read", 15 * hour, 16 * hour),
            ),
        )
    }

    @Test
    fun the_stretches_are_the_runs_of_an_element_merged_where_they_touch() {
        val stretches = ElementIntervals.maximal(state)
        assertEquals(
            listOf(Triple("Read", 10 * hour, 12 * hour), Triple("Gym", 13 * hour, 14 * hour), Triple("Read", 15 * hour, 16 * hour)),
            stretches.map { Triple(it.ownerName, it.startMillis, it.endMillis) },
        )
    }

    @Test
    fun every_sub_interval_comes_once_and_the_list_has_no_end() {
        val first = ElementIntervals.endless(state, 500)
        assertEquals(500, first.size, "as many as asked: no end")
        assertEquals(first.size, first.map { it.id }.toSet().size, "each once")
        val stretches = ElementIntervals.maximal(state)
        assertEquals(stretches, first.take(3), "the stretches first")
        // Depth 1 of 10:00 → 12:00: its two halves and nothing else new (the whole is the stretch).
        val read = first.filter { it.owner == stretches[0].owner && it.startMillis >= 10 * hour && it.endMillis <= 12 * hour }
        assertTrue(read.any { it.startMillis == 10 * hour && it.endMillis == 11 * hour } && read.any { it.startMillis == 11 * hour && it.endMillis == 12 * hour })
        // Every one lies inside a stretch of its element.
        assertTrue(first.all { i -> stretches.any { s -> s.owner == i.owner && s.startMillis <= i.startMillis && i.endMillis <= s.endMillis && i.startMillis < i.endMillis } })
        // More asked, the same first ones then more.
        assertEquals(first, ElementIntervals.endless(state, 900).take(500))
    }

    @Test
    fun not_included_in_others_is_the_stretches_alone_a_finite_list() {
        val kinds = setOf(Kind.Interval)
        val filters = SearchDomain.Filters(notIncludedInOthers = true)
        assertTrue(!SearchDomain.isEndless(kinds, filters))
        assertTrue(SearchDomain.isEndless(kinds, SearchDomain.Filters()))
        val rows = SearchDomain.results(state, kinds, "", { emptyMap() }, filters, timeZone = TimeZone.UTC)
        assertEquals(listOf("Read", "Gym", "Read"), rows.map { it.name })
        assertEquals(3, SearchDomain.results(state, kinds, "", { emptyMap() }, filters, timeZone = TimeZone.UTC, endlessCount = 10_000).size)
        val endless = SearchDomain.results(state, kinds, "", { emptyMap() }, SearchDomain.Filters(), timeZone = TimeZone.UTC, endlessCount = 300)
        assertEquals(300, endless.size)
    }

    @Test
    fun the_bounds_are_the_stretches_ends_then_every_cut() {
        assertEquals(
            listOf(10 * hour, 12 * hour, 13 * hour, 14 * hour, 15 * hour, 16 * hour),
            ElementIntervals.endlessBounds(state, 100, onlyMaximal = true).map { it.atMillis },
        )
        val more = ElementIntervals.endlessBounds(state, 50)
        assertEquals(50, more.size)
        assertTrue(11 * hour in more.map { it.atMillis }, "the first cut of 10:00 → 12:00")
    }

    @Test
    fun an_endless_kind_is_listed_after_every_other_row() {
        val rows = SearchDomain.results(state, setOf(Kind.Task, Kind.Interval), "", { emptyMap() }, timeZone = TimeZone.UTC)
        val firstInterval = rows.indexOfFirst { it.kind == Kind.Interval }
        assertTrue(firstInterval > 0 && rows.drop(firstInterval).all { it.kind == Kind.Interval }, rows.map { it.kind }.toString())
    }

    @Test
    fun a_row_id_names_its_interval_again() {
        val i = ElementIntervals.endless(state, 10)[5]
        assertEquals(i, ElementIntervals.intervalOf(state, i.id))
        val b = ElementIntervals.endlessBounds(state, 10)[3]
        assertEquals(b, ElementIntervals.boundOf(state, b.id))
    }

    @Test
    fun check_boxes_survive_a_stored_configuration() {
        val config = SearchDomain.Config(kinds = setOf(Kind.Interval), checkBoxes = true, filters = SearchDomain.Filters(notIncludedInOthers = true))
        val back = SearchDomain.Config.decode(config.encode())!!
        assertTrue(back.checkBoxes && back.filters.notIncludedInOthers)
        assertTrue(SearchDomain.Setting.CheckBoxes in SearchDomain.activeSettings(config))
    }
}
