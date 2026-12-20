package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.Setting
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-12-09 (docs/general/window_row.md: *"the state of the search configuration row defines the search configuration of A"*):
 * **a window's rows are its configuration's answer** — the left-side menu's included. Before, its items were handed to its
 * window as options by their titles, under "Types: option", which said nothing true of them; and "Types" took the search
 * bar's row away with the rest (*"Types: … should be something like 'Types from row [2]: [type]'"*).
 */
class ConfigurationSaysTheRowsTest {
    private val state = SchedulerState.empty()
    private val menu = SearchDomain.LATERAL_MENU_DEFAULT

    private val items = listOf("Search", "Alarms", "Life plan").mapIndexed { i, title -> SearchDomain.ItemResult(Kind.MenuItem, "b$i", title, "") }
    private val selector = SearchDomain.ItemResult(Kind.MenuItem, SearchDomain.PAGE_SELECTOR_ITEM, "Task Scheduler", "")

    private fun rows(config: SearchDomain.Config): List<SearchDomain.Result> =
        SearchDomain.results(
            state, config.searchedKinds, config.query, { emptyMap() }, config.filters, config.sorts,
            menuItemsOf = { menu, q -> items.takeIf { menu == SearchDomain.MENU_OF_THIS_PAGE }?.filter { q.isBlank() || SearchDomain.matchRank(it.name, q) != null } },
        )

    private fun pinned(config: SearchDomain.Config): List<SearchDomain.Result> =
        SearchDomain.pinnedRows(state, config, rowOf = { key -> selector.takeIf { key == SearchDomain.PAGE_SELECTOR_KEY } })

    @Test
    fun the_menu_lists_what_in_the_left_side_menu_of_says_and_sets_no_type() {
        assertEquals(items, rows(menu))
        val on = SearchDomain.activeSettings(menu)
        assertTrue(Setting.MenuOf in on, "where its rows come from is a configuration that is on: $on")
        assertTrue(Setting.PinnedRows in on, "the bar's row and the page selector are rows of its configuration: $on")
        assertFalse(Setting.Types in on, "no type is set: the menu's items are what its filter says, not \"option\": $on")
    }

    @Test
    fun the_configuration_changes_the_rows_not_only_what_it_says() {
        // Its type unchecked, none of its items stands.
        assertEquals(emptyList(), rows(menu.copy(kinds = menu.kinds - Kind.MenuItem)))
        // The filter turned off, the window searches the account as any window: no menu item, whatever the menu holds.
        val off = menu.copy(filters = menu.filters.copy(menuOf = null))
        assertTrue(rows(off).none { it.kind == Kind.MenuItem }, "off, the menu's items are not listed")
        // The bar finds among its items.
        assertEquals(listOf("Alarms"), rows(menu.copy(query = "alar")).map { it.name })
    }

    @Test
    fun a_filter_starts_after_the_pinned_rows_unless_its_row_says_otherwise() {
        assertEquals(2, menu.pinned.size)
        assertEquals(3, SearchDomain.fromRowOf(menu, Setting.Types), "Types from row 3: after the bar and the selector")
        assertEquals(2, SearchDomain.fromRowOf(menu, Setting.SearchText), "the bar finds the selector: from row 2")
        assertEquals(2, SearchDomain.fromRowOf(menu, Setting.MatchCase), "the bar's settings start where its text does")
        // A plain window: its bar alone pinned, every filter from row 2.
        assertEquals(2, SearchDomain.fromRowOf(SearchDomain.Config(), Setting.Types))
        assertEquals(listOf(SearchDomain.PINNED_SEARCH_BAR), SearchDomain.Config().pinned)
    }

    @Test
    fun a_pinned_row_is_kept_or_dropped_only_by_the_filters_starting_at_or_above_it() {
        assertEquals(listOf(selector), pinned(menu))
        // The types start after it: a type set leaves it alone.
        assertEquals(listOf(selector), pinned(menu.copy(kinds = setOf(Kind.Task))))
        // From row 2, the types take it off.
        assertEquals(emptyList(), pinned(SearchDomain.withFromRow(menu.copy(kinds = setOf(Kind.Task)), Setting.Types, 2)))
        // The bar starts at its row: what finds none of it drops it, what finds it keeps it.
        assertEquals(emptyList(), pinned(menu.copy(query = "zzz")))
        assertEquals(listOf(selector), pinned(menu.copy(query = "sched")))
        // The bar moved below it: it stays whatever is typed.
        assertEquals(listOf(selector), pinned(SearchDomain.withFromRow(menu.copy(query = "zzz"), Setting.SearchText, 3)))
        // A filter starting at its row asks it: no element is excluded but this one.
        val excluded = menu.copy(filters = menu.filters.copy(excludedElements = setOf(SearchDomain.PAGE_SELECTOR_KEY)))
        assertEquals(listOf(selector), pinned(excluded))
        assertEquals(emptyList(), pinned(SearchDomain.withFromRow(excluded, Setting.ExcludedElements, 1)))
    }

    @Test
    fun the_from_row_right_after_the_pinned_rows_is_no_news() {
        assertEquals(menu, SearchDomain.withFromRow(SearchDomain.withFromRow(menu, Setting.Types, 1), Setting.Types, 3))
    }

    @Test
    fun one_filter_turned_off_leaves_the_others() {
        val f = SearchDomain.Filters(menuOf = SearchDomain.MENU_OF_THIS_PAGE, excludedElements = setOf("Task/x"), matchCase = true)
        val only = SearchDomain.filtersOnly(f, listOf(Setting.ExcludedElements))
        assertEquals(setOf("Task/x"), only.excludedElements)
        assertEquals(null, only.menuOf)
        assertFalse(only.matchCase)
        // Every filter that can be on comes back to "any" alone.
        for (setting in Setting.entries) {
            val on = SearchDomain.Filters(
                menuOf = "this", addedIn = "this", actionsOf = "this", excludedElements = setOf("a"), includedElements = setOf("a"),
                childrenOf = setOf("a"), parentsOf = setOf("a"), datedFrom = 1L, letters = mapOf(1 to 'a'),
            )
            if (on.isOn(setting)) assertFalse(on.without(setting).isOn(setting), "$setting is off once taken off")
        }
    }

    /** Persisted-DB compatibility: a menu configuration an older build stored is healed; a new one comes back as written. */
    @Test
    fun the_menu_configuration_an_older_build_stored_is_healed() {
        val old = SearchDomain.Config.decode("""{"kinds":["Option"],"query":""}""")!!
        assertEquals(listOf(SearchDomain.PINNED_SEARCH_BAR), old.pinned, "absent: the bar's row alone")
        assertEquals(emptyMap(), old.filtersFrom)
        assertEquals(null, old.filters.menuOf)
        val healed = SearchDomain.healedLateralMenu(old)
        assertEquals(menu.kinds, healed.kinds)
        assertEquals(SearchDomain.MENU_OF_THIS_PAGE, healed.filters.menuOf)
        assertEquals(menu.pinned, healed.pinned)
        assertEquals(2, SearchDomain.fromRowOf(healed, Setting.SearchText))
        // Stored with no type at all (2026-11-21), the same.
        assertEquals(SearchDomain.MENU_OF_THIS_PAGE, SearchDomain.healedLateralMenu(SearchDomain.Config(kinds = emptySet())).filters.menuOf)
        // The user turned it off since: it stays off.
        val off = menu.copy(filters = menu.filters.copy(menuOf = null))
        val back = SearchDomain.Config.decode(off.encode())!!
        assertEquals(null, back.filters.menuOf)
        assertEquals(back, SearchDomain.healedLateralMenu(back))
    }

    @Test
    fun the_pinned_rows_and_the_from_rows_are_kept_as_written() {
        val config = SearchDomain.withFromRow(menu.copy(pinned = listOf(SearchDomain.PAGE_SELECTOR_KEY)), Setting.Types, 1)
        val back = SearchDomain.Config.decode(config.encode())!!
        assertEquals(config.pinned, back.pinned)
        assertEquals(config.filtersFrom, back.filtersFrom)
        assertEquals(config.filters.menuOf, back.filters.menuOf)
        assertFalse(SearchDomain.hasBarRow(back), "the bar's row taken off: the window has no bar")
    }

    /**
     * A field that picks a task opens its window on "Can be picked here" ([SearchDomain.Filters.pickable]): its rows are
     * that filter's answer, said in its ▾, and the user can turn it off — every task then, and turned off it stays off.
     */
    @Test
    fun a_picker_lists_what_can_be_picked_here_says() {
        fun task(id: String) = SearchDomain.TaskResult(org.example.project.scheduler.model.TaskId(id), id, emptyList(), inTaskTree = true)
        val all = listOf(task("a"), task("b"), task("c"))
        val eligible = setOf(org.example.project.scheduler.model.TaskId("b"))
        val opened = SearchDomain.withCallerDefaults(SearchDomain.Config(kinds = setOf(Kind.Task)), picks = true)
        assertEquals(true, opened.filters.pickable)
        assertTrue(Setting.Pickable in SearchDomain.activeSettings(opened))
        fun listed(config: SearchDomain.Config) = SearchDomain.results(
            state, config.searchedKinds, "", { emptyMap() }, config.filters, SearchDomain.DEFAULT_SORTS, given = all, pickableTasks = eligible,
        ).map { it.name }
        assertEquals(listOf("b"), listed(opened))
        val off = opened.copy(filters = opened.filters.without(Setting.Pickable))
        assertEquals(listOf("a", "b", "c"), listed(off).sorted())
        assertEquals(off, SearchDomain.withCallerDefaults(off, picks = true), "the user's off stays off")
        assertFalse(SearchDomain.withCallerDefaults(SearchDomain.Config(), picks = false).filters.pickable == true)
    }
}
