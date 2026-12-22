package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.SearchDomain.Setting
import org.example.project.scheduler.domain.SearchDomain.SortKey
import org.example.project.scheduler.domain.SearchDomain.SortMethod
import org.example.project.scheduler.model.AlarmEntry
import org.example.project.scheduler.state.ExternalDelta
import org.example.project.scheduler.state.ExternalKeys
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.HistoryUnit
import org.example.project.scheduler.state.SchedulerHistory
import org.example.project.scheduler.state.SchedulerState

/**
 * User 2026-11-28: *"I want proper tree architectures to ensure very intuitive navigation for a new user … think of any
 * random search the user wants to do"*, then *"start walks"*. **A batch of requests a new user makes, one or more per
 * top category of the ▾ tree, each with the categories they hover in order and the configuration they set**
 * (`docs/new-user-walks.md` tells each walk's thinking). A walk that stops leading where it led fails here; a request
 * the tree cannot answer is fixed in the tree, then added here.
 */
class NewUserWalksTest {
    /** One request: the user's words, the categories hovered from the ▾'s root, the configuration set there. */
    private data class Walk(val request: String, val path: List<String>, val setting: Setting)

    private val walks = listOf(
        // Find by text
        Walk("tasks whose description mentions the dentist", listOf("Find by text", "Where to search"), Setting.SearchInDescription),
        Walk("the word run, not running", listOf("Find by text", "Matching"), Setting.WholeWord),
        Walk("tasks with gym or sport in them", listOf("Find by text"), Setting.SearchBars),
        Walk("tasks whose subtasks say buy", listOf("Find by text", "Where to search", "In children"), Setting.SearchInChildren),
        // Which elements
        Walk("only the alarms and the timers", listOf("Which elements"), Setting.Types),
        Walk("everything but one task", listOf("Which elements", "Include & exclude"), Setting.ExcludedElements),
        Walk("what I changed yesterday", listOf("Which elements", "Date & calendar"), Setting.DatedFrom),
        Walk("what is on my calendar tomorrow at 3 pm", listOf("Which elements", "Date & calendar"), Setting.CalendarAt),
        Walk("the tasks with no parent task", listOf("Which elements", "By parent or child"), Setting.NoParentOfKinds),
        Walk("the subtasks of Work", listOf("Which elements", "By parent or child"), Setting.ChildrenOf),
        Walk("the child notes of Home", listOf("Which elements", "By parent or child"), Setting.ChildrenOf),
        Walk("the subtasks of Work, looked for under Tasks", listOf("Tasks & targets", "Tasks"), Setting.ChildrenOf),
        // Two steps across types: the day a timer ran, from its history; then the alarms changed that day.
        Walk("the alarms changed on a day a timer ran, step 1", listOf("App & history", "History"), Setting.HistoryChangedElementSetting),
        Walk("the alarms changed on a day a timer ran, step 2", listOf("Which elements", "Date & calendar"), Setting.ChangedFrom),
        // Order
        Walk("everything by name", listOf("Order"), Setting.SortResults),
        Walk("the alarms by their time, looked for under Order", listOf("Order"), Setting.SortResults),
        Walk("the alarms by their time, looked for under Alarms", listOf("Alarms, timers & alerts", "Alarms"), Setting.AlarmSort),
        // Display
        Walk("this window bigger when it opens", listOf("Display"), Setting.Size),
        Walk("the results opened on their children", listOf("Display"), Setting.ExpandResults),
        Walk("expanded result rows show their children", listOf("Display"), Setting.ShowExpandedChildren),
        Walk("my notes by category instead of by parent", listOf("Display"), Setting.CategoryTree),
        // Tasks & targets
        Walk("the tasks I took out of every tree", listOf("Tasks & targets", "Tasks"), Setting.TaskInTree),
        Walk("the tasks the scheduler can place", listOf("Tasks & targets", "Tasks"), Setting.TaskSchedulable),
        Walk("the tasks of one category", listOf("Tasks & targets", "Tasks"), Setting.TaskCategory),
        Walk("the tasks with no category", listOf("Tasks & targets", "Tasks"), Setting.HasCategory),
        // 2026-11-29: "every row I gave a custom category, sorted by when I gave it, displayed my way".
        Walk("every row I gave a category", listOf("Which elements", "By category"), Setting.HasCategory),
        Walk("the rows of one category, whatever their type", listOf("Which elements", "By category"), Setting.ChildrenOf),
        Walk("those rows by when they got their category", listOf("Order"), Setting.SortResults),
        Walk("what a row shows, whatever its type", listOf("Display"), Setting.RowLayout),
        // 2026-11-29: "the rows in any added elements list right now, then remove them from one of those lists".
        Walk("the rows in any added elements list right now", listOf("Which elements", "Include & exclude"), Setting.AddedIn),
        Walk("which lists hold each row", listOf("Display"), Setting.RowLayout),
        // 2026-11-29: the added elements list is a list like any other.
        Walk("the elements added in another Search window", listOf("Which elements", "Include & exclude"), Setting.AddedIn),
        Walk("the rows act as the window's added elements", listOf("Display", "Interaction & menus"), Setting.AddedListMode),
        // 2026-11-29: "the first-level rows of every added list; those of hidden lists in open windows with no tab under a
        // row hello!, second; a row yo, ninth".
        Walk("the first-level rows of every added elements list", listOf("Which elements", "Include & exclude"), Setting.AddedIn),
        Walk("only those of open pop-ups whose added list is hidden", listOf("Which elements", "Include & exclude"), Setting.AddedIn),
        Walk("a row I made, in the list though no filter keeps it", listOf("Which elements", "Include & exclude"), Setting.IncludedElements),
        Walk("the rows now under hello!, out of the top level", listOf("Which elements", "Include & exclude"), Setting.ExcludedElements),
        Walk("hello! second, yo ninth: drag them there", listOf("Display", "Interaction & menus"), Setting.MenuCustomizing),
        Walk("why the rows keep the order I dragged", listOf("Order"), Setting.SortResults),
        // Calendar
        Walk("the restrictive periods I made myself", listOf("Calendar", "Restrictive periods"), Setting.PeriodOriginSetting),
        Walk("the periods never put on the calendar", listOf("Calendar", "Restrictive periods"), Setting.PeriodOnCalendar),
        // Alarms, timers & alerts
        Walk("the alarms that are off", listOf("Alarms, timers & alerts", "Alarms"), Setting.AlarmStateSetting),
        Walk("the alarms ringing at the weekend", listOf("Alarms, timers & alerts", "Alarms"), Setting.AlarmDays),
        Walk("the timers running now", listOf("Alarms, timers & alerts", "Timers"), Setting.TimerStateSetting),
        Walk("the repeating reminders", listOf("Alarms, timers & alerts", "Reminders"), Setting.ReminderRepeatsSetting),
        Walk("the screen-break notifications", listOf("Alarms, timers & alerts", "Notifications"), Setting.NotificationSourceSetting),
        Walk("the notifications of the last 7 days", listOf("Alarms, timers & alerts", "Notifications"), Setting.DatedFrom),
        // App & history
        Walk("the history units about a window opening or closing", listOf("App & history", "History"), Setting.HistoryWindowChangeSetting),
        Walk("the same, looked for under Windows", listOf("App & history", "Windows"), Setting.HistoryWindowChangeSetting),
        Walk("the history, newest first", listOf("App & history", "History"), Setting.HistorySort),
        Walk("what I undid", listOf("App & history", "History"), Setting.HistoryUndoneSetting),
        Walk("every change to my alarm Wake up", listOf("App & history", "History"), Setting.HistoryChangedElementSetting),
        Walk("yesterday's history", listOf("App & history", "History"), Setting.DatedFrom),
        Walk("the windows minimized now", listOf("App & history", "Windows"), Setting.WindowStatusSetting),
        Walk("the keyboard shortcuts I changed", listOf("App & history", "Keyboard shortcuts"), Setting.ShortcutReboundSetting),
        // 2026-12-01: "pizza" - the ▾ contexts of the lists holding 3 to 54 rows; the lists whose ▾ is pizza; row 2's text.
        Walk("the down arrows of the lists holding 3 to 54 rows", listOf("App & history", "Contexts (where lists open)"), Setting.RowsListed),
        Walk("the same, looked for under Which elements", listOf("Which elements"), Setting.RowsListed),
        Walk("the lists whose down arrow is a pizza context", listOf("App & history", "Contexts (where lists open)"), Setting.ArrowCategory),
        Walk("the same, looked for by category", listOf("Which elements", "By category"), Setting.ArrowCategory),
        Walk("a text at the left of the second row", listOf("Display"), Setting.RowText),
        // Other pages
        Walk("my Claude prompts in one project", listOf("Other pages", "Claude Code logs", "Prompts"), Setting.PromptProject),
    )

    /** The configurations at [path] in the ▾ tree as the default Search window draws it; null where a category is missing. */
    private fun leavesAt(path: List<String>): List<Setting>? {
        var nodes: List<SearchDomain.ConfigurationNode> = SearchDomain.configurationTree(SearchDomain.pageDefaultConfig("scheduler"))
        for (label in path) {
            nodes = nodes.filterIsInstance<SearchDomain.ConfigurationCategory>().firstOrNull { it.label == label }?.children ?: return null
        }
        return nodes.filterIsInstance<SearchDomain.ConfigurationLeaf>().map { it.setting }
    }

    @Test
    fun every_walk_reaches_its_configuration_in_at_most_three_hovers() {
        val broken = walks.filter { leavesAt(it.path)?.contains(it.setting) != true }
        assertEquals(emptyList(), broken.map { "${it.request}: ${it.path.joinToString(" › ")} › ${it.setting.label}" })
        assertTrue(walks.all { it.path.size <= 3 }, "a walk longer than three hovers")
    }

    /** Every top category of the tree has at least one walk: the batch covers the tree. */
    @Test
    fun the_batch_walks_every_top_category() {
        val tops = SearchDomain.CONFIGURATION_LAYOUT.map { it.label }
        assertEquals(emptyList(), tops.filter { top -> walks.none { it.path.first() == top } })
    }

    // The requests the batch found unanswered, now answered — each by what the list holds.

    private val zone = TimeZone.UTC

    private fun at(y: Int, m: Int, d: Int, h: Int = 12): Long = LocalDateTime(y, m, d, h, 0).toInstant(zone).toEpochMilliseconds()

    /** "What I changed yesterday": "Dated from" › yesterday — not "Dated on"'s weekday, which every other week shares. */
    @Test
    fun what_i_changed_yesterday() {
        fun unit(time: Long) = HistoryUnit(timeMillis = time, delta = ExternalDelta(ExternalKeys.TAB_ORDER, "a", "b", "Tabs"), deviceId = "desk", deviceSeq = time)
        val now = at(2026, 11, 28, 9)
        val units = listOf(unit(at(2026, 11, 20)), unit(at(2026, 11, 27, 0)), unit(at(2026, 11, 27, 23)), unit(at(2026, 11, 28, 8)))
        val state = SchedulerState.empty().let { s -> s.copy(histories = s.histories.withCategory(HistoryCategory.Main, SchedulerHistory(pointer = units.size - 1, units = units))) }
        val (from, until) = SearchDomain.datedRangeOf(SearchDomain.DatedRange.Yesterday, now, zone)
        assertEquals(at(2026, 11, 27, 0) to at(2026, 11, 28, 0) - 1, from to until)
        val config = SearchDomain.pageDefaultConfig("scheduler").let { it.copy(filters = it.filters.copy(datedFrom = from, datedUntil = until)) }
        val found = SearchDomain.results(state, config.searchedKinds, "", filters = config.filters, sorts = config.sorts, timeZone = zone)
        assertEquals(listOf(units[1], units[2]).map { Kind.HistoryUnit.name + "/" + SearchDomain.historyUnitId(HistoryCategory.Main, it) }.toSet(), found.map(SearchDomain::keyOf).toSet())
        // The last 7 days end today; today alone is today.
        assertEquals(at(2026, 11, 22, 0), SearchDomain.datedRangeOf(SearchDomain.DatedRange.Last7Days, now, zone).first)
        assertEquals(at(2026, 11, 28, 0), SearchDomain.datedRangeOf(SearchDomain.DatedRange.Today, now, zone).first)
        // Stored and read back; an older build's shape reads as no bound.
        assertEquals(from to until, SearchDomain.Config.decode(config.encode())!!.filters.let { it.datedFrom to it.datedUntil })
        val old = SearchDomain.Config.decode(SearchDomain.Config(kinds = setOf(Kind.Task)).encode().replace(Regex(""","?dated(From|Until)Millis":(null|-?\d+)"""), ""))!!.filters
        assertEquals(null to null, old.datedFrom to old.datedUntil)
    }

    /** "The alarms by their time", looked for under Order: the whole list's Sort by offers "alarm: time". */
    @Test
    fun the_alarms_by_their_time_from_order() {
        val method = SearchDomain.sortMethodsOffered(null).single { it.key == SortKey.AlarmTime }
        assertEquals(SortMethod(Kind.Alarm, SortKey.AlarmTime), method)
        assertEquals("alarm: time", method.label)
        assertEquals(true, SearchDomain.sortMethodsOffered(Kind.Alarm).none { it.kind == null && it.key == SortKey.AlarmTime })
    }

    /** The ▾'s bar finds the new rows by the request's words. */
    @Test
    fun the_arrow_bar_finds_the_batch_fixes_by_their_words() {
        val tree = SearchDomain.configurationTree(SearchDomain.Config(kinds = Kind.entries.toSet()))
        val rows = SearchDomain.ConfigurationTreeRows(tree)
        fun typed(q: String) = SearchDomain.shownConfigurationNodes(SchedulerState.empty(), rows, SearchDomain.CONFIGURATION_SEARCH.copy(query = q))
            .filterIsInstance<SearchDomain.ConfigurationLeaf>().map { it.setting }.toSet()
        assertTrue(Setting.DatedFrom in typed("yesterday"), typed("yesterday").toString())
        assertTrue(Setting.DatedFrom in typed("last 7 days"))
        assertTrue(Setting.SortResults in typed("sort by time"))
        assertTrue(Setting.PeriodOriginSetting in typed("yours"))
    }

    /** A mixed list with "alarm: time" from Order: the alarms ordered by time among the places they hold. */
    @Test
    fun alarm_time_set_from_order_orders_the_alarms() {
        val state = SchedulerState.empty().copy(
            alarms = listOf(
                AlarmEntry(id = "a", label = "Late", timeOfDayMinutes = 22 * 60),
                AlarmEntry(id = "b", label = "Early", timeOfDayMinutes = 6 * 60),
            ),
        )
        val config = SearchDomain.Config(kinds = setOf(Kind.Alarm), sorts = listOf(SortMethod(Kind.Alarm, SortKey.AlarmTime)))
        val found = SearchDomain.results(state, config.searchedKinds, "", filters = config.filters, sorts = config.sorts, timeZone = zone)
            .filter { it.kind == Kind.Alarm }.map { (it as SearchDomain.ItemResult).id }
        assertEquals(listOf("b", "a"), found)
    }

    /** "The subtasks of Work": Children of › Work — its direct children alone, not theirs. */
    @Test
    fun children_of_one_element() {
        val alarms = listOf(AlarmEntry(id = "a", label = "Work"), AlarmEntry(id = "b", label = "Child"), AlarmEntry(id = "c", label = "Grandchild"))
        val state = SchedulerState.empty().copy(
            alarms = alarms,
            elementLinks = listOf(
                org.example.project.scheduler.domain.ElementLink("l1", "Alarm/a", "Alarm/b"),
                org.example.project.scheduler.domain.ElementLink("l2", "Alarm/b", "Alarm/c"),
            ),
        )
        val config = SearchDomain.Config(kinds = setOf(Kind.Alarm), filters = SearchDomain.Filters(childrenOf = setOf("Alarm/a")))
        val found = SearchDomain.results(state, config.searchedKinds, "", filters = config.filters, sorts = config.sorts, timeZone = zone)
        assertEquals(listOf("Alarm/b"), found.map(SearchDomain::keyOf))
        assertEquals(config.filters.childrenOf, SearchDomain.Config.decode(config.encode())!!.filters.childrenOf)
    }

    /** "The tasks with no category": Tasks › Has a category › no. */
    @Test
    fun tasks_with_no_category() {
        val with = org.example.project.scheduler.model.Task(id = org.example.project.scheduler.model.TaskId("t-with"), title = "With", categoryIds = listOf(org.example.project.scheduler.model.CategoryId("c")))
        val without = org.example.project.scheduler.model.Task(id = org.example.project.scheduler.model.TaskId("t-without"), title = "Without")
        val state = SchedulerState.empty().let { it.copy(tasks = it.tasks + (with.id to with) + (without.id to without)) }
        fun found(tri: SearchDomain.Tri) = SearchDomain.Config(kinds = setOf(Kind.Task), filters = SearchDomain.Filters(hasCategory = tri)).let { c ->
            SearchDomain.results(state, c.searchedKinds, "", filters = c.filters, sorts = c.sorts, timeZone = zone).map(SearchDomain::keyOf)
        }
        assertTrue(SearchDomain.taskKey(without.id) in found(SearchDomain.Tri.No) && SearchDomain.taskKey(with.id) !in found(SearchDomain.Tri.No))
        assertTrue(SearchDomain.taskKey(with.id) in found(SearchDomain.Tri.Yes) && SearchDomain.taskKey(without.id) !in found(SearchDomain.Tri.Yes))
        val stored = SearchDomain.Config(kinds = setOf(Kind.Task), filters = SearchDomain.Filters(hasCategory = SearchDomain.Tri.No))
        assertEquals(SearchDomain.Tri.No, SearchDomain.Config.decode(stored.encode())!!.filters.hasCategory)
        assertEquals(SearchDomain.Tri.Any, SearchDomain.Config.decode(SearchDomain.Config(kinds = setOf(Kind.Task)).encode().replace(Regex(""","?hasCategory":("[^"]*"|null)"""), ""))!!.filters.hasCategory)
    }

    /** "The alarms changed on a day a timer ran", step 2: Changed from › the day — the alarm changed then, not the one changed before. */
    @Test
    fun alarms_changed_on_a_day() {
        val wake = AlarmEntry(id = "wake", label = "Wake up")
        val gym = AlarmEntry(id = "gym", label = "Gym")
        fun unit(time: Long, before: List<AlarmEntry>, after: List<AlarmEntry>) =
            HistoryUnit(timeMillis = time, delta = org.example.project.scheduler.state.AlarmsDelta(before, after), deviceId = "desk", deviceSeq = time)
        val units = listOf(
            unit(at(2026, 11, 20), emptyList(), listOf(gym)),
            unit(at(2026, 11, 25), listOf(gym), listOf(gym, wake)),
        )
        val state = SchedulerState.empty().let { s ->
            s.copy(alarms = listOf(gym, wake), histories = s.histories.withCategory(HistoryCategory.Main, SchedulerHistory(pointer = units.size - 1, units = units)))
        }
        val day = at(2026, 11, 25, 0) to at(2026, 11, 26, 0) - 1
        val config = SearchDomain.Config(kinds = setOf(Kind.Alarm), filters = SearchDomain.Filters(changedFrom = day.first, changedUntil = day.second))
        val found = SearchDomain.results(state, config.searchedKinds, "", filters = config.filters, sorts = config.sorts, timeZone = zone)
        assertEquals(listOf("Alarm/wake"), found.map(SearchDomain::keyOf))
        assertEquals(day, SearchDomain.Config.decode(config.encode())!!.filters.let { it.changedFrom to it.changedUntil })
    }

    /**
     * User 2026-12-09 (*"run every timer created earlier that day"*, from W whose added elements stay as they are, timer T
     * among them; then *"T › Run › Start. T runs. What?"*: T need not be one of today's). Every timer idle, T made
     * yesterday: T's Run › every element's value › + › the new pair's context › B: Types timer, Dated from today › add ›
     * the new pair's states row › Start. Today's timers run; T, not asked for, stays idle.
     */
    @Test
    fun timers_created_today_run_from_one_timer_s_row() {
        val tee = org.example.project.scheduler.model.TimerEntry(id = "t3", label = "bread")
        val t1 = org.example.project.scheduler.model.TimerEntry(id = "t1", label = "tea")
        val t2 = org.example.project.scheduler.model.TimerEntry(id = "t2", label = "eggs")
        fun made(time: Long, before: List<org.example.project.scheduler.model.TimerEntry>, after: List<org.example.project.scheduler.model.TimerEntry>) =
            HistoryUnit(timeMillis = time, delta = org.example.project.scheduler.state.TimersDelta(before, after), deviceId = "desk", deviceSeq = time)
        val units = listOf(
            made(at(2026, 12, 8), emptyList(), listOf(tee)),
            made(at(2026, 12, 9, 9), listOf(tee), listOf(tee, t1)),
            made(at(2026, 12, 9, 10), listOf(tee, t1), listOf(tee, t1, t2)),
        )
        var state = SchedulerState.empty().let { s ->
            s.copy(timers = listOf(tee, t1, t2), histories = s.histories.withCategory(HistoryCategory.Main, SchedulerHistory(pointer = units.size - 1, units = units)))
        }
        val now = at(2026, 12, 9, 11)
        val action = SearchDomain.AddedAction.TimerRun
        val timers = SearchDomain.results(state, setOf(Kind.Timer), "").filter { it.kind == Kind.Timer }
        val tRow = timers.single { SearchDomain.keyOf(it) == "Timer/t3" }
        // Step 1: T's Run row has the button; its pairs: one, every timer idle — no "no state" pair.
        assertTrue(SearchDomain.hasValuePairs(state, action, listOf(tRow)))
        val pairs = SearchDomain.actionContextPairs(state, action, timers, first = setOf("Timer/t3"))
        assertEquals(listOf(setOf("Timer/t1", "Timer/t2", "Timer/t3")), pairs.map { it.keys.orEmpty().toSet() })
        // Step 2: + makes an empty pair.
        val withNew = SearchDomain.withNewPair(pairs)
        // Step 3: B lists the timers created today.
        val today = SearchDomain.datedRangeOf(SearchDomain.DatedRange.Today, now, zone)
        val config = SearchDomain.Config(kinds = setOf(Kind.Timer), filters = SearchDomain.Filters(datedFrom = today.first, datedUntil = today.second))
        val found = SearchDomain.results(state, config.searchedKinds, "", filters = config.filters, sorts = config.sorts, timeZone = zone).map(SearchDomain::keyOf)
        assertEquals(setOf("Timer/t1", "Timer/t2"), found.toSet())
        // Step 4: added to the new pair — moved out of the first; nothing to write, nothing red.
        val moved = SearchDomain.withPairValues(withNew, 1, found)
        assertEquals(listOf("Timer/t3"), moved[0].keys)
        val byKey = timers.associateBy(SearchDomain::keyOf)
        assertEquals(SearchDomain.PairsOutcome.Writes(emptyList()), SearchDomain.contextPairsOutcome(state, action, Kind.Timer, moved, pairs, byKey, others = null) { it })
        // Step 5: the new pair's states row is Run's own controls over its timers: Start.
        val members = moved[1].keys.orEmpty().map(byKey::getValue)
        SearchDomain.addedIntents(state, members, SearchDomain.AddedCommand.TimersRun(SearchDomain.RunStep.Start), now).forEach {
            state = org.example.project.scheduler.state.SchedulerReducer.reduce(state, it)
        }
        assertEquals(mapOf("t1" to true, "t2" to true, "t3" to false), state.timers.associate { it.id to it.running })
        // Had B added an alarm, the row would be red and say why at length; nothing written.
        val foreign = SearchDomain.withPairValues(withNew, 1, found + "Alarm/x")
        val red = SearchDomain.contextPairsOutcome(state, action, Kind.Timer, foreign, pairs, byKey, others = null) { it } as SearchDomain.PairsOutcome.Problem
        assertTrue("not timers" in red.problem.warning && red.problem.info.isNotEmpty(), red.toString())
        // The fact a row is searched by says when it was created.
        val t2Row = SearchDomain.results(state, setOf(Kind.Timer), "").single { SearchDomain.keyOf(it) == "Timer/t2" }
        assertTrue(SearchDomain.factsOf(state, t2Row, now, zone).any { it.first == "Created" }, "a Created fact")
    }
}
