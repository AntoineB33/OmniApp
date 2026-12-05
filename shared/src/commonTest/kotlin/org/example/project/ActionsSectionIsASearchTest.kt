package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-05: *"the three lists of a search window are supposed to be a single unified code, with simply different
 * contexts associated to them"* — the actions section lists its rows through the one search ([SearchDomain.results]), its
 * context turning on "Actions of the elements added in window: this window" ([SearchDomain.Filters.actionsOf]), as the
 * added elements list's turns on "Added in window". Before, its rows were made outside and handed to it.
 */
class ActionsSectionIsASearchTest {
    private fun task(id: String) = SearchDomain.TaskResult(TaskId(id), id, emptyList(), inTaskTree = true)
    private val section = SearchDomain.contextDefault(SearchDomain.ACTIONS_SECTION_CONTEXT)

    private fun listed(config: SearchDomain.Config, source: SearchDomain.ActionsSource?) =
        SearchDomain.results(
            SchedulerState.empty(), config.searchedKinds, "", { emptyMap() }, config.filters, config.sorts,
            actionsOf = { id -> source.takeIf { id == SearchDomain.ADDED_IN_THIS_WINDOW } },
        ).map { (it as SearchDomain.ItemResult).id }

    @Test
    fun the_section_lists_its_rows_by_its_own_filter() {
        assertEquals(SearchDomain.ADDED_IN_THIS_WINDOW, section.filters.actionsOf)
        assertTrue(SearchDomain.Setting.ActionsOf in SearchDomain.activeSettings(section), "said in its ▾'s \"Currently on\"")
        val window = SearchDomain.Config(actionsExpanded = true)
        val source = SearchDomain.ActionsSource(listOf(task("a"), task("b")), window)
        // The same rows, in the same order, as the layout makes them.
        assertEquals(source.rows.map { it.key }, listed(section, source))
        assertTrue(source.rows.size > 1)
        // Off: no window's actions — the actions are not elements of the account.
        assertEquals(emptyList(), listed(section.copy(filters = section.filters.copy(actionsOf = null)), source))
        // A filter of the section narrows them as any list's: excluded rows go.
        val first = source.rows.first().key
        val narrowed = section.copy(filters = section.filters.copy(excludedElements = setOf(Kind.Action.name + "/" + first)))
        assertEquals(source.rows.map { it.key } - first, listed(narrowed, source))
    }

    @Test
    fun what_an_open_action_lists_under_it_is_laid_in_the_rows() {
        val source = SearchDomain.ActionsSource(listOf(task("a")), SearchDomain.Config(actionsExpanded = true))
        val extra = source.baseRows.first().copy(key = "extra", id = "extra", title = "under it")
        val decorated = source.decorated { rows -> listOf(rows.first(), extra) + rows.drop(1) }
        assertEquals(source.groups, decorated.groups, "made once")
        assertEquals("extra", listed(section, decorated)[1])
    }

    /** Persisted-DB compatibility: a section stored before reads its context's filter; one turned off stays off. */
    @Test
    fun an_older_section_takes_its_contexts_filter() {
        val older = section.encode().replace(Regex(""","?"actionsOf":"[^"]*",?""")) { m -> if (m.value.startsWith(",") && m.value.endsWith(",")) "," else "" }
        assertTrue("actionsOf" !in older)
        assertEquals(SearchDomain.ADDED_IN_THIS_WINDOW, assertNotNull(SearchDomain.Config.decode(older)).filters.actionsOf)
        val off = section.copy(filters = section.filters.copy(actionsOf = null))
        assertNull(assertNotNull(SearchDomain.Config.decode(off.encode())).filters.actionsOf)
        assertEquals(section, SearchDomain.Config.decode(section.encode()))
        // A plain window writes nothing of it.
        assertTrue("actionsOf" !in SearchDomain.Config().encode())
    }
}
