package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.MdDomain
import org.example.project.scheduler.domain.MdElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.CustomMenuButtons

/**
 * User rule 2026-11-20: *"By default, in 'Task Scheduler', add two buttons in the left-side menu: one that opens a search
 * window showing all the history units, one that opens a search window showing one single md file"* — the one called
 * Life context.
 */
class HistoryAndLifeContextButtonsTest {
    @Test
    fun the_scheduler_menu_holds_both_above_the_calendar_and_no_other_page_does() {
        val ids = CustomMenuButtons.DEFAULTS.map { it.id }
        val calendar = ids.indexOf("d-calendar")
        // Above the calendar's, the New task and Token limits buttons between them since 2026-12-01.
        assertEquals(listOf(CustomMenuButtons.HISTORY_SEARCH.id, CustomMenuButtons.LIFE_CONTEXT_SEARCH.id), ids.subList(calendar - 4, calendar - 2))
        for (page in listOf(CustomMenuButtons.CLAUDE_LOGS_DEFAULTS, CustomMenuButtons.SETTINGS_DEFAULTS)) {
            assertTrue(page.none { it.id == CustomMenuButtons.HISTORY_SEARCH.id || it.id == CustomMenuButtons.LIFE_CONTEXT_SEARCH.id })
        }
    }

    @Test
    fun an_older_menu_is_given_them_once_and_a_removal_stays() {
        val older = CustomMenuButtons.encode(CustomMenuButtons.DEFAULTS - CustomMenuButtons.HISTORY_SEARCH - CustomMenuButtons.LIFE_CONTEXT_SEARCH - CustomMenuButtons.NEW_TASK - CustomMenuButtons.TOKEN_LIMITS_SEARCH)
            .replace(",\"historyMdSeeded\":true", "").replace(",\"newTaskTokenSeeded\":true", "")
        val given = CustomMenuButtons.decode(older)
        assertEquals(CustomMenuButtons.DEFAULTS.map { it.id }, given.map { it.id })
        val removed = CustomMenuButtons.removed(given, CustomMenuButtons.HISTORY_SEARCH.id)
        assertEquals(removed, CustomMenuButtons.decode(CustomMenuButtons.encode(removed)))
        // A Reset brings them back.
        val reset = CustomMenuButtons.withPageReset(mapOf("" to removed), "")
        assertEquals(CustomMenuButtons.DEFAULTS.map { it.id }, reset.getValue("").map { it.id })
    }

    @Test
    fun the_history_button_lists_every_history_unit() {
        val config = SearchDomain.Config.decode(CustomMenuButtons.HISTORY_SEARCH.config)!!
        assertEquals(setOf(SearchDomain.Kind.HistoryUnit), config.kinds)
        assertEquals(SearchDomain.Filters(), config.filters)
        assertTrue(config.query.isEmpty())
    }

    /** User 2026-12-22: *"The default button 'life context' … must now open a window with this search configuration."* */
    @Test
    fun the_life_context_button_lists_every_md_element_by_category() {
        val config = SearchDomain.Config.decode(CustomMenuButtons.LIFE_CONTEXT_SEARCH.config)!!
        assertTrue(config.categoryTree)
        assertTrue(SearchDomain.Setting.CategoryTree in SearchDomain.activeSettings(config))
        val state = SchedulerState.empty().copy(mdElements = listOf(MdElement("md-1", "# One"), MdElement("md-2", "# Two")))
        val rows = SearchDomain.results(state, config.kinds, "", filters = config.filters)
        assertTrue(rows.map(SearchDomain::keyOf).containsAll(listOf("Md/md-1", "Md/md-2")))
    }

    @Test
    fun a_stored_life_context_button_is_turned_to_the_categories_once() {
        fun older(config: String) =
            CustomMenuButtons.encode(CustomMenuButtons.DEFAULTS.map { if (it.id == CustomMenuButtons.LIFE_CONTEXT_SEARCH.id) it.copy(config = config) else it })
        fun read(stored: String) = CustomMenuButtons.decode(stored).single { it.id == CustomMenuButtons.LIFE_CONTEXT_SEARCH.id }.config
        val single = SearchDomain.mdSearchConfig(MdDomain.LIFE_CONTEXT_ID).encode()
        val flag = ",\"lifeContextByCategory\":true"
        assertTrue(flag in older(single))
        assertEquals(CustomMenuButtons.LIFE_CONTEXT_SEARCH.config, read(older(single).replace(flag, "")))
        assertEquals(single, read(older(single)), "given once: the user's own afterwards")
        val own = SearchDomain.kindSearchConfig(SearchDomain.Kind.Alarm).encode()
        assertEquals(own, read(older(own).replace(flag, "")), "the user's own is theirs")
    }
}
