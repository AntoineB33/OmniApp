package org.example.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.PressDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.TaskId

/**
 * User 2026-12-05 (`docs/new-user-walks.md` § *Two tasks at the right-click, a third an hour later*): *"a search
 * configuration on this context is by default on, which makes every click on an element of A add it to the added elements
 * list of A, and expand the elements in the action section of A to show the calendar actions directly. If the user clicks
 * on several elements in the search result of A, it does this but for the group involving as much row in the added
 * elements list of A as possible."*
 */
class CalendarAddClickAddsTest {
    private fun task(id: String) = SearchDomain.TaskResult(TaskId(id), id, emptyList(), inTaskTree = true)
    private val alarm = SearchDomain.ItemResult(Kind.Alarm, "1", "eat", "")
    private val newTask = SearchDomain.ItemResult(Kind.Creation, Kind.Task.name, "New task", "")

    private fun groupsOf(added: List<SearchDomain.Result>, config: SearchDomain.Config) =
        SearchDomain.shownActionGroups(
            SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added),
            added,
            config,
        )

    /** The rows the actions section lists once the pin has opened its path, and the row "Add to the calendar" is in. */
    private fun opened(added: List<SearchDomain.Result>): Pair<SearchDomain.ActionListRow, SearchDomain.Config> {
        val config = SearchDomain.calendarAddConfig(0L)
        val groups = groupsOf(added, config)
        val next = assertNotNull(SearchDomain.withPinnedActionRowOpen(config, groups), "the pin opens a path for $added")
        val rows = SearchDomain.actionListRows(groups, next)
        val row = rows.single { it.action == AddedAction.PlaceOnCalendar && it.id == SearchDomain.pinnedRowOf(next, groups) }
        assertTrue(row.open, "\"Add to the calendar\" is open, its fields shown")
        return row to next
    }

    @Test
    fun the_calendar_add_opens_with_a_click_adding_and_add_to_the_calendar_pinned() {
        val config = SearchDomain.calendarAddConfig(0L)
        assertTrue(config.clickAdds)
        assertEquals(SearchDomain.actionPin(AddedAction.PlaceOnCalendar), config.pinnedActionRow)
        assertTrue(SearchDomain.Setting.ClickAdds in SearchDomain.activeSettings(config), "listed in its ▾'s \"Currently on\"")
        // Every other window clicks as before.
        assertFalse(SearchDomain.pageDefaultConfig("").clickAdds)
    }

    @Test
    fun a_click_adds_a_second_takes_it_out_a_range_adds_all() {
        var added = emptyList<String>()
        added = SearchDomain.withClicked(added, listOf("Task/a"))
        added = SearchDomain.withClicked(added, listOf("Task/b"))
        assertEquals(listOf("Task/a", "Task/b"), added, "clicked one after another, both stay: no Ctrl needed")
        added = SearchDomain.withClicked(added, listOf("Task/a"))
        assertEquals(listOf("Task/b"), added, "a second click takes it out")
        added = SearchDomain.withClicked(added, listOf("Task/b", "Task/c", "Task/d"))
        assertEquals(listOf("Task/b", "Task/c", "Task/d"), added, "a Shift+click's range is added, never taken out")
    }

    @Test
    fun the_widest_group_holding_add_to_the_calendar_is_opened() {
        // One task: its own group, its "Calendar" category, the row.
        val (one, _) = opened(listOf(task("a")))
        assertEquals(listOf(task("a")), one.group.members)
        // Two tasks: the group of both, not either one's own.
        val (two, _) = opened(listOf(task("a"), task("b")))
        assertEquals(2, two.group.members.size)
        // A task and an alarm: the group of every element.
        val (mixed, _) = opened(listOf(task("a"), alarm))
        assertEquals(2, mixed.group.members.size)
        // "New task" alone: its group, the row at once.
        val (made, _) = opened(listOf(newTask))
        assertEquals(listOf<SearchDomain.Result>(newTask), made.group.members)
    }

    @Test
    fun the_pin_stays_the_actions_as_the_added_elements_change() {
        val (_, afterOne) = opened(listOf(task("a")))
        assertEquals(SearchDomain.actionPin(AddedAction.PlaceOnCalendar), afterOne.pinnedActionRow, "not the row of one group")
        // A second task clicked: what the pin opened for the first is closed, the group of both opened.
        val two = listOf(task("a"), task("b"))
        val groups = groupsOf(two, afterOne)
        val undone = SearchDomain.withPinOpeningsUndone(afterOne, groups)
        val next = assertNotNull(SearchDomain.withPinnedActionRowOpen(undone, groups))
        val rows = SearchDomain.actionListRows(groups, next)
        val row = rows.single { it.id == SearchDomain.pinnedRowOf(next, groups) }
        assertEquals(AddedAction.PlaceOnCalendar, row.action)
        assertEquals(2, row.group.members.size)
        assertTrue(row.open)
        // Nothing added: no row to open, nothing changed.
        assertEquals(null, SearchDomain.pinnedRowOf(next, groupsOf(emptyList(), next)))
    }

    /** Persisted-DB compatibility: a configuration stored before the setting takes its context's default. */
    @Test
    fun an_older_configuration_takes_its_contexts_default() {
        fun older(config: SearchDomain.Config) = config.encode().replace(Regex(""","?"clickAdds":(true|false),?""")) { m ->
            if (m.value.startsWith(",") && m.value.endsWith(",")) "," else ""
        }
        val add = SearchDomain.calendarAddConfig(0L)
        assertFalse("clickAdds" in older(add))
        assertTrue(assertNotNull(SearchDomain.Config.decode(older(add))).clickAdds, "the calendar's \"add…\": on")
        assertFalse(assertNotNull(SearchDomain.Config.decode(older(SearchDomain.Config()))).clickAdds, "elsewhere: off")
        // Stated, it is kept either way.
        assertEquals(add, SearchDomain.Config.decode(add.encode()))
        val off = add.copy(clickAdds = false)
        assertEquals(off, SearchDomain.Config.decode(off.encode()))
    }

    /** User 2026-12-05 (*"see the default search configuration of every contexts"*): what the walks of that day set. */
    @Test
    fun the_contexts_a_user_edits_in_open_the_group_of_what_is_clicked() {
        for (id in listOf(
            SearchDomain.ELEMENT_CONTEXT, SearchDomain.ALARMS_CONTEXT, SearchDomain.CATEGORIES_CONTEXT, SearchDomain.HISTORY_CONTEXT,
            SearchDomain.NOTIFICATIONS_CONTEXT, SearchDomain.CALENDAR_AT_CONTEXT,
        )) assertTrue(SearchDomain.contextDefault(id).actionsExpanded, id)
        // The pickers and the sections are not about their actions.
        for (id in listOf(SearchDomain.TASK_PICKER_CONTEXT, SearchDomain.ADD_PARENT_CONTEXT, SearchDomain.ACTIONS_SECTION_CONTEXT)) {
            assertFalse(SearchDomain.contextDefault(id).actionsExpanded, id)
        }
        // A list of several types is a tree to navigate.
        assertTrue(SearchDomain.contextDefault(SearchDomain.ALARMS_CONTEXT).navigationTree)
    }

    @Test
    fun edit_opens_the_blocks_of_what_is_clicked() {
        val config = SearchDomain.contextDefault(SearchDomain.CALENDAR_AT_CONTEXT)
        val added = listOf(task("a"))
        val groups = groupsOf(added, config)
        val next = assertNotNull(SearchDomain.withPinnedActionRowOpen(config, groups))
        val row = SearchDomain.actionListRows(groups, next).single { it.id == SearchDomain.pinnedRowOf(next, groups) }
        assertEquals(AddedAction.CalendarBlocks, row.action)
        assertTrue(row.open)
    }

    @Test
    fun clicks_and_keys_says_what_a_click_does() {
        fun click(kind: Kind, context: String) =
            PressDomain.behaviours(kind, context, SearchDomain.contextDefault(context)).first { it.press == PressDomain.Press.Click }.does
        assertEquals(PressDomain.CLICK_ADDS, click(Kind.Task, SearchDomain.CALENDAR_ADD_CONTEXT))
        assertEquals("selects it", click(Kind.Task, SearchDomain.ALARMS_CONTEXT))
        assertEquals(PressDomain.TYPE_NODE_OPENS, click(Kind.Type, SearchDomain.ALARMS_CONTEXT))
    }
}
