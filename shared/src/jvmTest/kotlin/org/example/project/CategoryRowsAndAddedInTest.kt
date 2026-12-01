package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.AddedWindowTrait as t
import org.example.project.scheduler.domain.SearchDomain.Setting
import org.example.project.scheduler.domain.SearchDomain.SortKey
import org.example.project.scheduler.domain.SearchDomain.SortMethod
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.model.Category
import org.example.project.scheduler.model.CategoryId
import org.example.project.scheduler.model.Task
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.ElementLinksDelta
import org.example.project.scheduler.state.EntryChanges
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.HistoryUnit
import org.example.project.scheduler.state.SchedulerHistory
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.TreeDiff
import org.example.project.scheduler.state.TreeMutationDelta
import org.example.project.scheduler.domain.CategoryTime
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.time.AppClock
import org.example.project.ui.ADDED_LIST_SEARCH

/**
 * User 2026-11-29, a new user's request: *"customize the display of every row that the user would have given a custom
 * category, and get a list of all those rows sorted by the time the user gave them this category"* — and *"since the
 * list in the added elements list section is a list like any other, what is in the list only depends on its search
 * configurations"*. `docs/new-user-walks.md` § *Categories, whatever the type* and § *The added elements list*.
 */
class CategoryRowsAndAddedInTest {
    private val urgent = Category(CategoryId("urgent"), "Urgent")
    private val dentist = Task(id = TaskId("dentist"), title = "Dentist")
    private val gym = Task(id = TaskId("gym"), title = "Gym")
    private val plain = Task(id = TaskId("plain"), title = "Plain")
    private val wake = AlarmEntry(id = "wake", label = "Wake up")
    private val tea = AlarmEntry(id = "tea", label = "Tea")
    private val urgentKey = ElementTree.categoryKey(urgent.id)
    private val wakeLink = ElementLink(ElementTree.linkId(urgentKey, "Alarm/wake"), urgentKey, "Alarm/wake")

    private fun taskGiven(time: Long, task: Task): HistoryUnit {
        val after = task.copy(categoryIds = listOf(urgent.id))
        val diff = TreeDiff(EntryChanges(emptyMap(), emptyMap()), EntryChanges(emptyMap(), emptyMap()), EntryChanges(mapOf(task.id to task), mapOf(task.id to after)), 0, 0, 0, 0)
        return HistoryUnit(timeMillis = time, delta = TreeMutationDelta(diff), deviceId = "desk", deviceSeq = time)
    }

    /** Gym given "Urgent" first (t=100), then the alarm Wake up (t=200), then Dentist (t=300); Plain and Tea none. */
    private val state: SchedulerState by lazy {
        val units = listOf(
            taskGiven(100, gym),
            HistoryUnit(timeMillis = 200, delta = ElementLinksDelta(emptyList(), listOf(wakeLink)), deviceId = "desk", deviceSeq = 200),
            taskGiven(300, dentist),
        )
        val s = SchedulerState.empty()
        s.copy(
            categories = listOf(urgent),
            tasks = s.tasks + listOf(dentist, gym, plain).associate { t -> t.id to if (t == plain) t else t.copy(categoryIds = listOf(urgent.id)) },
            alarms = listOf(wake, tea),
            elementLinks = listOf(wakeLink),
            histories = s.histories.withCategory(HistoryCategory.Main, SchedulerHistory(pointer = units.size - 1, units = units)),
        )
    }

    private fun listed(config: SearchDomain.Config, addedRowsOf: (String) -> List<SearchDomain.Result>? = { null }) =
        SearchDomain.results(state, config.searchedKinds, config.query, { emptyMap() }, config.filters, config.sorts, addedRowsOf = addedRowsOf)
            .map(SearchDomain::keyOf)

    @Test
    fun has_a_category_keeps_every_type_carrying_one() {
        val config = SearchDomain.Config(kinds = setOf(Kind.Task, Kind.Alarm), filters = SearchDomain.Filters(hasCategory = SearchDomain.Tri.Yes))
        val found = listed(config).toSet()
        assertEquals(setOf("Task/dentist", "Task/gym", "Alarm/wake"), found)
        val none = listed(config.copy(filters = SearchDomain.Filters(hasCategory = SearchDomain.Tri.No))).toSet()
        assertTrue("Task/plain" in none && "Alarm/tea" in none && "Alarm/wake" !in none)
        // A filter of every type: it lists no type alone.
        assertEquals(null, Setting.HasCategory.section)
    }

    @Test
    fun the_rows_sorted_by_when_they_were_given_their_category() {
        val config = SearchDomain.Config(
            kinds = setOf(Kind.Task, Kind.Alarm),
            filters = SearchDomain.Filters(hasCategory = SearchDomain.Tri.Yes),
            sorts = listOf(SortMethod(null, SortKey.CategoryGiven)),
            sortFollowsDefault = false,
        )
        assertEquals(listOf("Task/gym", "Alarm/wake", "Task/dentist"), listed(config))
        assertEquals(listOf("Task/dentist", "Alarm/wake", "Task/gym"), listed(config.copy(sorts = listOf(SortMethod(null, SortKey.CategoryGiven, descending = true)))))
        // Offered where the whole list is sorted, and kept.
        assertTrue(SearchDomain.sortMethodsOffered(null).any { it.key == SortKey.CategoryGiven })
        assertEquals(config.sorts, SearchDomain.Config.decode(config.encode())!!.sorts)
    }

    @Test
    fun an_undone_unit_gave_no_category() {
        val undone = state.histories.forCategory(HistoryCategory.Main).let { h -> h.copy(units = h.units.map { if (it.timeMillis == 300L) it.copy(undone = true) else it }) }
        val s = state.copy(histories = state.histories.withCategory(HistoryCategory.Main, undone))
        assertEquals(null, SearchDomain.categoryGivenAt(s, "Task/dentist", setOf(urgentKey)))
        assertEquals(100L, SearchDomain.categoryGivenAt(s, "Task/gym", setOf(urgentKey)))
    }

    /**
     * *"what is in the list only depends on its search configurations, which here would be: filter to only the rows that got
     * added in window [window id]; sort on the date the user added it in window [window id]; activate the mode 'added
     * elements list' for those rows."*
     */
    @Test
    fun the_added_elements_list_is_its_three_configurations() {
        val opened = ADDED_LIST_SEARCH
        assertEquals(SearchDomain.ADDED_IN_THIS_WINDOW, opened.filters.addedIn)
        assertEquals(listOf(SortMethod(null, SortKey.AddedOrder)), opened.sorts)
        assertTrue(opened.addedListMode)
        // Each is a configuration of its own, said in "Currently on" and "Default for this".
        val on = SearchDomain.activeSettings(opened)
        assertTrue(Setting.AddedIn in on && Setting.SortResults in on && Setting.AddedListMode in on, "$on")
        assertFalse(Setting.ListedFrom in on, "no row given beside the configuration")
    }

    @Test
    fun added_in_window_lists_that_windows_added_elements_in_the_order_added() {
        val added = SearchDomain.resolve(state, listOf("Alarm/tea", "Task/dentist", "Alarm/wake"), { emptyMap() })
        val windows = mapOf(SearchDomain.ADDED_IN_THIS_WINDOW to added, "Search#2" to added.take(1))
        val of = { id: String -> windows[id] }
        assertEquals(listOf("Alarm/tea", "Task/dentist", "Alarm/wake"), listed(ADDED_LIST_SEARCH, of))
        // Another window's, by its id.
        assertEquals(listOf("Alarm/tea"), listed(ADDED_LIST_SEARCH.copy(filters = ADDED_LIST_SEARCH.filters.copy(addedIn = "Search#2")), of))
        // Narrowed and sorted by the rest of its configuration, as any list.
        assertEquals(
            listOf("Task/dentist", "Alarm/wake"),
            listed(ADDED_LIST_SEARCH.copy(filters = ADDED_LIST_SEARCH.filters.copy(hasCategory = SearchDomain.Tri.Yes)), of),
        )
        // Off, the list is the account's: it depends on its configuration alone.
        val off = ADDED_LIST_SEARCH.copy(filters = ADDED_LIST_SEARCH.filters.copy(addedIn = null), sorts = SearchDomain.DEFAULT_SORTS)
        assertTrue(listed(off, of).containsAll(listOf("Task/gym", "Task/plain")))
        // Any Search window may ask it: a plain window's "Added in window".
        val plainWindow = SearchDomain.Config(kinds = Kind.entries.toSet(), filters = SearchDomain.Filters(addedIn = "Search#2"))
        assertEquals(listOf("Alarm/tea"), listed(plainWindow, of))
        assertEquals("Search#2", SearchDomain.Config.decode(plainWindow.encode())!!.filters.addedIn)
    }

    /** Persisted-DB compatibility: an added elements list stored before 2026-11-29 said nothing of where its rows come from. */
    @Test
    fun a_list_stored_before_reads_its_added_elements() {
        val legacy = SearchDomain.Config(kinds = Kind.entries.toSet(), query = "te", dropButtons = true).encode()
            .replace(Regex(""","?addedListMode":(true|false|null)"""), "")
        assertFalse("addedListMode" in legacy)
        val healed = SearchDomain.healedAddedList(legacy, SearchDomain.Config.decode(legacy)!!, ADDED_LIST_SEARCH)
        assertEquals(SearchDomain.ADDED_IN_THIS_WINDOW, healed.filters.addedIn)
        assertTrue(healed.addedListMode)
        assertEquals(ADDED_LIST_SEARCH.sorts, healed.sorts)
        assertEquals("te", healed.query, "what the user set is kept")
        // One written since is read as it is: the user may have turned them off.
        val since = ADDED_LIST_SEARCH.copy(addedListMode = false, filters = ADDED_LIST_SEARCH.filters.copy(addedIn = null)).encode()
        val read = SearchDomain.Config.decode(since)!!
        assertEquals(read, SearchDomain.healedAddedList(since, read, ADDED_LIST_SEARCH))
        // A default of the context the account saved before: its change takes none of the three away.
        val saved = org.example.project.scheduler.domain.ContextDefault(SearchDomain.ADDED_LIST_CONTEXT, legacy)
        val fromAccount = org.example.project.scheduler.domain.ContextDomain.configOf(listOf(saved), SearchDomain.ADDED_LIST_CONTEXT)
        assertEquals(SearchDomain.ADDED_IN_THIS_WINDOW, fromAccount.filters.addedIn)
        assertTrue(fromAccount.addedListMode)
        val opened = org.example.project.scheduler.domain.ContextDomain.opened(listOf(saved), ADDED_LIST_SEARCH)
        assertEquals(SearchDomain.ADDED_IN_THIS_WINDOW, opened.filters.addedIn)
        assertEquals("te", opened.query)
        // "Has a category" of before, the tasks' alone, reads as the one of every type.
        val older = SearchDomain.Config(kinds = setOf(Kind.Task)).encode().replace(Regex(""","?hasCategory":("[^"]*"|null)"""), "")
            .removeSuffix("}") + ""","taskHasCategory":"No"}"""
        assertEquals(SearchDomain.Tri.No, SearchDomain.Config.decode(older)!!.filters.hasCategory)
    }

    private fun <T> at(now: Long, block: () -> T): T {
        val before = SchedulerReducer.clock
        SchedulerReducer.clock = object : AppClock { override fun nowMillis(): Long = now }
        try {
            return block()
        } finally {
            SchedulerReducer.clock = before
        }
    }

    /**
     * User 2026-11-29: *"What do you mean 'before the history began'?"* The history keeps 1000 units a category: the time a
     * category was given is kept beside it ([CategoryTime]), written by the commit that gives it.
     */
    @Test
    fun the_time_a_category_is_given_is_kept_with_it() {
        val teaLink = ElementLink(ElementTree.linkId(urgentKey, "Alarm/tea"), urgentKey, "Alarm/tea")
        val given = at(5_000) { SchedulerReducer.reduce(state, SchedulerIntent.SetElementLinks(listOf(wakeLink, teaLink))) }
        assertEquals(listOf(CategoryTime(teaLink.id, 5_000)), given.categoryTimes)
        assertEquals(5_000L, SearchDomain.categoryGivenAt(given, "Alarm/tea", setOf(urgentKey)))
        // Undone, it is not carried, so its time says nothing; done again, the same time (an undo is no new gift).
        val undone = SchedulerReducer.reduce(given, SchedulerIntent.Undo)
        assertEquals(null, SearchDomain.categoryGivenOrder(undone, "Alarm/tea", ElementTree.parentIndex(undone)["Alarm/tea"].orEmpty()))
        assertEquals(given.categoryTimes, undone.categoryTimes)
        // Kept by the store, and an older payload without them reads none.
        assertEquals(given.categoryTimes, SchedulerStateCodec.decode(SchedulerStateCodec.encode(given))!!.categoryTimes)
        val older = SchedulerStateCodec.encode(state.copy(histories = SchedulerState.empty().histories))
        assertFalse("categoryTimes\":[{" in older)
        assertEquals(emptyList(), SchedulerStateCodec.decode(older)!!.categoryTimes)
        // The times of a category deleted go with it, the next time one is given.
        val other = Category(CategoryId("home"), "Home")
        val homeKey = ElementTree.categoryKey(other.id)
        val homeLink = ElementLink(ElementTree.linkId(homeKey, "Alarm/tea"), homeKey, "Alarm/tea")
        val gone = at(6_000) {
            SchedulerReducer.reduce(given.copy(categories = listOf(other)), SchedulerIntent.SetElementLinks(listOf(homeLink)))
        }
        assertEquals(listOf(CategoryTime(homeLink.id, 6_000)), gone.categoryTimes)
    }

    /** A unit leaving the history (the 1000-unit cap) leaves the times of what it gave behind. */
    @Test
    fun a_unit_the_history_forgets_leaves_its_category_times() {
        val me = SchedulerReducer.LOCAL_DEVICE_ID
        val first = HistoryUnit(timeMillis = 10, delta = ElementLinksDelta(emptyList(), listOf(wakeLink)), deviceId = me, deviceSeq = 10)
        val filler = (1 until 1000).map { i ->
            val link = ElementLink(ElementTree.linkId("Alarm/tea", "Alarm/f$i"), "Alarm/tea", "Alarm/f$i")
            HistoryUnit(timeMillis = 10L + i, delta = ElementLinksDelta(emptyList(), listOf(link)), deviceId = me, deviceSeq = 10L + i)
        }
        val units = listOf(first) + filler
        val full = state.copy(
            categoryTimes = emptyList(),
            histories = SchedulerState.empty().histories.withCategory(HistoryCategory.Main, SchedulerHistory(pointer = units.size - 1, units = units)),
        )
        assertEquals(10L, SearchDomain.categoryGivenAt(full, "Alarm/wake", setOf(urgentKey)), "the history still says it")
        val next = at(9_000) { SchedulerReducer.reduce(full, SchedulerIntent.SetElementLinks(full.elementLinks)) }
        // Any commit: one that keeps "wake" in "urgent" (2026-12-01: a time whose element no longer carries its category goes).
        val other = ElementLink(ElementTree.linkId("Alarm/tea", "Alarm/other"), "Alarm/tea", "Alarm/other")
        val after = at(9_001) { SchedulerReducer.reduce(full, SchedulerIntent.SetElementLinks(full.elementLinks + other)) }
        assertTrue(after.histories.forCategory(HistoryCategory.Main).units.none { it.timeMillis == 10L }, "the cap took the first unit")
        assertEquals(listOf(CategoryTime(wakeLink.id, 10)), after.categoryTimes)
        assertEquals(full, next, "nothing changed: no unit, no time")
        // ...and once "wake" is taken out of "urgent", its time goes with it: the rows are bounded by what is carried.
        val taken = at(9_002) { SchedulerReducer.reduce(after, SchedulerIntent.SetElementLinks(after.elementLinks.filterNot { it.id == wakeLink.id })) }
        assertTrue(taken.categoryTimes.none { it.id == wakeLink.id })
    }

    /** A category no time dates is older than every one: first in ascending order, said "before" the oldest unit. */
    @Test
    fun a_category_older_than_every_time_comes_first() {
        val undated = state.copy(histories = SchedulerState.empty().histories, categoryTimes = emptyList())
        val config = SearchDomain.Config(
            kinds = setOf(Kind.Task, Kind.Alarm),
            filters = SearchDomain.Filters(hasCategory = SearchDomain.Tri.Yes),
            sorts = listOf(SortMethod(null, SortKey.CategoryGiven)),
            sortFollowsDefault = false,
        )
        val dated = undated.copy(categoryTimes = listOf(CategoryTime(wakeLink.id, 500)))
        val keys = SearchDomain.results(dated, config.searchedKinds, "", { emptyMap() }, config.filters, config.sorts).map(SearchDomain::keyOf)
        assertEquals("Alarm/wake", keys.last(), "the dated one after the two given before anything dates them: $keys")
        assertEquals(SearchDomain.GIVEN_BEFORE_ANY_TIME, SearchDomain.categoryGivenOrder(dated, "Task/gym", setOf(urgentKey)))
        assertEquals("category given before this device's history", SearchDomain.categoryGivenLabel(dated, SearchDomain.GIVEN_BEFORE_ANY_TIME))
        assertTrue(SearchDomain.categoryGivenLabel(state, SearchDomain.GIVEN_BEFORE_ANY_TIME)!!.startsWith("category given before 19"))
    }

    /**
     * User 2026-11-29, a new user: *"get the list of rows that are in any added elements list right now, and decide which one
     * to remove them from a specific added elements list."* - then *"Any pop-up window is a search window."*: a field's
     * pop-up's list is one of them, its removal its own change (for a field whose list is its caller's value, that value).
     */
    @Test
    fun the_rows_of_every_added_list_and_the_lists_holding_each() {
        var parents = listOf("Task/gym", "Alarm/wake")
        fun window(id: String, title: String, added: List<String>, set: ((SearchDomain.Config) -> Unit)?) =
            SearchDomain.SearchWindowState(id, title, SearchDomain.Config(added = added), open = true, set = set)
        val frames = mutableMapOf("Search" to listOf("Alarm/tea", "Task/gym"))
        val windows = listOf(
            window("Search", "Search", frames.getValue("Search")) { frames["Search"] = it.added },
            // A field's pop-up inside Search#2: its added elements are its caller's value (the task's parents).
            window("Search#2/field:parents", "list of parents", parents) { parents = it.added },
            // Shown, not written from here: a menu button's saved window.
            window("button:b1", "My list", listOf("Task/gym"), null),
            window("Search#3", "Search", emptyList()) {},
        )
        val lists = SearchDomain.addedListsOf(windows)
        assertEquals(listOf("Search", "Search#2/field:parents", "button:b1"), lists.map { it.id }, "every Search window holding any, pop-ups too")
        val own = SearchDomain.resolve(state, listOf("Task/dentist"), { emptyMap() })
        val any = SearchDomain.addedInAnyWindow(own, lists) { keys -> SearchDomain.resolve(state, keys, { emptyMap() }) }
        assertEquals(listOf("Task/dentist", "Alarm/tea", "Task/gym", "Alarm/wake"), any.map(SearchDomain::keyOf))
        val config = ADDED_LIST_SEARCH.copy(filters = ADDED_LIST_SEARCH.filters.copy(addedIn = SearchDomain.ADDED_IN_ANY_WINDOW))
        assertEquals(any.map(SearchDomain::keyOf), listed(config) { if (it == SearchDomain.ADDED_IN_ANY_WINDOW) any else null })
        // Which lists hold each: what "Row layout › in the added elements of" says and "remove from …" offers.
        val holders = SearchDomain.addedHolders(lists)
        assertEquals(listOf("Search", "Search#2/field:parents", "button:b1"), holders.getValue("Task/gym").map { it.id })
        assertEquals("list of parents (Search#2/field:parents)", SearchDomain.addedInLabel("Search#2/field:parents", lists))
        assertEquals("any window", SearchDomain.addedInLabel(SearchDomain.ADDED_IN_ANY_WINDOW, lists))
        // Removed from the pop-up: its own setter, which writes the caller's value; the other lists keep it.
        holders.getValue("Task/gym").first { it.id == "Search#2/field:parents" }.remove!!.invoke(setOf("Task/gym"))
        assertEquals(listOf("Alarm/wake"), parents)
        assertEquals(listOf("Alarm/tea", "Task/gym"), frames.getValue("Search"))
        assertEquals(null, lists.first { it.id == "button:b1" }.remove, "a saved window is shown, not written from here")
    }

    /**
     * User request 2026-11-29 (walked): *"Get every row that appears by default in the first level of an added elements list
     * everywhere in the app. Take those that appear in 'added elements' list sections that are hidden but in an open window
     * that doesn't have a tab in the system tray"* - "Added in window › any window" and its check boxes: open, without a
     * tab, its added elements hidden. Two of one group are either one; none checked, every window.
     */
    @Test
    fun any_window_narrowed_to_the_open_pop_ups_whose_added_list_is_hidden() {
        fun window(id: String, added: List<String>, open: Boolean, tab: Boolean, addedShown: Boolean) =
            SearchDomain.SearchWindowState(id, id, SearchDomain.Config(added = added), open = open, tab = tab, addedShown = addedShown)
        val windows = listOf(
            // The frame the list stands in: a tab, its added elements shown.
            window("Search", listOf("Task/dentist"), open = true, tab = true, addedShown = true),
            // A field's pop-up, open, its added list taken off as a field's opens: what is asked.
            window("Search#2/field:parents", listOf("Task/gym", "Alarm/wake"), open = true, tab = false, addedShown = false),
            // A field's pop-up whose added list the user showed.
            window("Search#2/field:children", listOf("Alarm/tea"), open = true, tab = false, addedShown = true),
            // A ▾ window kept but not open, its list hidden.
            window("Search▾", listOf("Task/plain"), open = false, tab = false, addedShown = false),
        )
        val lists = SearchDomain.addedListsOf(windows)
        val resolve = { keys: List<String> -> SearchDomain.resolve(state, keys, { emptyMap() }) }
        val own = resolve(listOf("Task/dentist"))
        fun any(vararg traits: SearchDomain.AddedWindowTrait) =
            SearchDomain.addedInAnyWindow(own, lists, ownId = "Search", traits = traits.toSet(), resolveKeys = resolve).map(SearchDomain::keyOf)
        assertEquals(listOf("Task/dentist", "Task/gym", "Alarm/wake", "Alarm/tea", "Task/plain"), any(), "none checked: every window, its own first")
        assertEquals(listOf("Task/gym", "Alarm/wake"), any(t.Open, t.NoTab, t.AddedHidden), "the request: its own window has a tab, so it is not read")
        assertEquals(listOf("Task/gym", "Alarm/wake", "Task/plain"), any(t.NoTab, t.AddedHidden), "open or not")
        assertEquals(listOf("Task/dentist", "Task/gym", "Alarm/wake", "Alarm/tea"), any(t.Open), "open: the ▾ window kept is left out")
        assertEquals(listOf("Task/dentist", "Alarm/tea"), any(t.AddedShown, t.Open), "its own first when its window is asked")
        assertEquals(any(), any(t.AddedShown, t.AddedHidden), "both of one group: either one")
        // The row says what is checked.
        assertEquals("every window", SearchDomain.addedWindowTraitsLabel(emptySet()))
        assertEquals("open, without a tab, its added elements hidden", SearchDomain.addedWindowTraitsLabel(setOf(t.AddedHidden, t.NoTab, t.Open)))
        // The ▾'s bar finds the configuration by the request's words.
        val labels = SearchDomain.settingButtonLabels(Setting.AddedIn).joinToString(" ")
        for (word in listOf("tab", "hidden", "pop-up", "any window")) assertTrue(word in labels, word)
    }

    /** The check boxes are kept with the window's configuration; one stored before them reads as every window. */
    @Test
    fun the_windows_checked_are_stored_and_an_older_configuration_reads_every_window() {
        val config = SearchDomain.Config(filters = SearchDomain.Filters(addedIn = SearchDomain.ADDED_IN_ANY_WINDOW, addedInWindows = setOf(t.Open, t.NoTab, t.AddedHidden)))
        val read = SearchDomain.Config.decode(config.encode())!!
        assertEquals(setOf(t.Open, t.NoTab, t.AddedHidden), read.filters.addedInWindows)
        val before = SearchDomain.Config(filters = SearchDomain.Filters(addedIn = SearchDomain.ADDED_IN_ANY_WINDOW)).encode()
        assertEquals(emptySet(), SearchDomain.Config.decode(before)!!.filters.addedInWindows)
        assertEquals(SearchDomain.ADDED_IN_ANY_WINDOW, SearchDomain.Config.decode(before)!!.filters.addedIn)
    }

    /**
     * User request 2026-11-29 (walked: *"a row named 'hello!' appearing as the second row … 'yo' as the 9th row"*): rows
     * dragged into place keep it once "Arrange by dragging" is off — the drop puts "the order dragged into" first in the
     * sorts. It was read only while dragging was on, when a press on a row (its arrow, its button) does nothing.
     */
    @Test
    fun the_order_dragged_into_stays_once_dragging_is_off() {
        val base = SearchDomain.Config(kinds = setOf(Kind.Task, Kind.Alarm), menuCustomizing = true, sorts = listOf(SortMethod(null, SortKey.Name)), sortFollowsDefault = false)
        val shown = listed(base, emptyList())
        assertEquals(listOf("Task/dentist", "Task/gym", "Task/plain", "Alarm/tea", "Alarm/wake"), shown)
        // "Tea" dragged before the second row, then "Plain" to the end.
        val once = SearchDomain.withArrangedDrop(base, shown, listOf("Alarm/tea"), "Task/gym")
        val twice = SearchDomain.withArrangedDrop(once, listed(once.copy(menuCustomizing = false), once.arranged), listOf("Task/plain"), null)
        assertEquals(listOf(SortMethod(null, SortKey.Arranged), SortMethod(null, SortKey.Name)), twice.sorts, "its sort first, once")
        val off = twice.copy(menuCustomizing = false)
        assertEquals(listOf("Task/dentist", "Alarm/tea", "Task/gym", "Alarm/wake", "Task/plain"), listed(off, off.arranged))
        // Taken out of "Sort by": the list's own order is back.
        assertEquals(shown, listed(off.copy(sorts = listOf(SortMethod(null, SortKey.Name))), off.arranged))
        assertTrue(SortKey.Arranged in SearchDomain.sortKeysOf(null), "offered under Order › Sort by")
    }

    private fun listed(config: SearchDomain.Config, arranged: List<String>) =
        SearchDomain.results(state, config.searchedKinds, config.query, { emptyMap() }, config.filters, config.sorts, arranged = arranged)
            .filter { it.kind != Kind.Creation }.map(SearchDomain::keyOf)
}
