package org.example.project

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.quota.QuotaScenario
import org.example.project.scheduler.domain.ElementLink
import org.example.project.scheduler.domain.ElementTree
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.model.ChronoEntry
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.ACTIONS_SECTION_OWN
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ArrowSearches
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow
import org.example.project.ui.SubRowSpec
import org.example.project.ui.subRowsCopyText
import org.example.project.ui.subRowsDeepestPath
import org.example.project.ui.actionRowTree

/**
 * User rule 2026-11-13: a row of the actions section is added to the section's own list, and its action there shows its
 * **contexts and states** — *"if the same state … is set the same for the task elements A, B and C, then the context
 * element will have the values A, B and C, and the state element will be the exact 'list of parents' element the user
 * would find in the action section of A, B or C."*
 */
class ActionContextsTest {
    private fun key(id: String) = "Chrono/$id"

    /** a, b and c under p; d under q; e under nothing. */
    private val account: SchedulerState =
        SchedulerState.empty().copy(
            chronos = listOf("a", "b", "c", "d", "e", "p", "q").map { ChronoEntry(id = it, label = it) },
            elementLinks = listOf("p" to "a", "p" to "b", "p" to "c", "q" to "d").map { (parent, child) ->
                ElementLink(ElementTree.linkId(key(parent), key(child)), key(parent), key(child))
            },
        )

    private fun rows(vararg ids: String) = SearchDomain.resolve(account, ids.map(::key), { emptyMap() })

    @Test
    fun the_elements_sharing_a_state_are_one_context() {
        val contexts = SearchDomain.actionContexts(account, AddedAction.ElementParents, rows("a", "d", "b", "e", "c"))
        assertEquals(listOf(listOf("a", "b", "c"), listOf("d"), listOf("e")), contexts.map { members -> members.map { it.name } })
    }

    @Test
    fun an_action_about_the_set_has_one_context_and_an_unread_one_a_context_each() {
        val all = rows("a", "d", "e")
        assertEquals(1, SearchDomain.actionContexts(account, AddedAction.OpenEach, all).size)
        // A run is a value (user 2026-12-09): three idle chronos share it.
        assertEquals(1, SearchDomain.actionContexts(account, AddedAction.ChronoRun, all).size)
    }

    /**
     * Anomaly 2026-11-14: *"'Contexts and states' groups elements only for 'Parents'"*. An element's own configuration is
     * read off the element: the elements holding the same value are one context.
     */
    @Test
    fun the_elements_holding_the_same_value_of_their_own_configuration_are_one_context() {
        val alarms = listOf(
            org.example.project.scheduler.model.AlarmEntry(id = "x", label = "wake", timeOfDayMinutes = 420),
            org.example.project.scheduler.model.AlarmEntry(id = "y", label = "wake", timeOfDayMinutes = 480),
            org.example.project.scheduler.model.AlarmEntry(id = "z", label = "pill", timeOfDayMinutes = 420, enabled = false),
        )
        val state = account.copy(alarms = alarms)
        val all = SearchDomain.resolve(state, alarms.map { "Alarm/" + it.id }, { emptyMap() })
        fun contexts(action: AddedAction) =
            SearchDomain.actionContexts(state, action, all).map { members -> members.map { (it as SearchDomain.ItemResult).id } }
        assertEquals(listOf(listOf("x", "y"), listOf("z")), contexts(AddedAction.AlarmTitle))
        assertEquals(listOf(listOf("x", "z"), listOf("y")), contexts(AddedAction.AlarmTime))
        assertEquals(listOf(listOf("x", "y"), listOf("z")), contexts(AddedAction.AlarmOnOff))
        assertEquals(listOf(listOf("x", "y", "z")), contexts(AddedAction.AlarmDays))
        // The chronos' titles: each its own here, two the same once renamed alike.
        assertEquals(3, SearchDomain.actionContexts(account, AddedAction.ChronoTitle, rows("a", "d", "e")).size)
        val renamed = account.copy(chronos = account.chronos.map { if (it.id == "d") it.copy(label = "a") else it })
        val chronos = SearchDomain.resolve(renamed, listOf("a", "d", "e").map(::key), { emptyMap() })
        assertEquals(2, SearchDomain.actionContexts(renamed, AddedAction.ChronoTitle, chronos).size)
    }

    @Test
    fun an_added_action_has_its_contexts_and_none_of_an_elements_actions() {
        val added = listOf(SearchDomain.ItemResult(Kind.Action, "some/row", "Parents", ""))
        val actions = SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
            .flatMap { it.second }
        assertTrue(AddedAction.ActionContexts in actions, actions.toString())
        assertFalse(AddedAction.ElementParents in actions, "an action row is no element of the account")
        // ...and an element's own list never offers it.
        val ofElements = SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(rows("a"))), rows("a"))
            .flatMap { it.second }
        assertFalse(AddedAction.ActionContexts in ofElements)
        assertTrue(AddedAction.ElementParents in ofElements)
    }


    private fun actionRows(added: List<SearchDomain.Result>, config: SearchDomain.Config): List<SearchDomain.ActionListRow> {
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(config.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        // Every row listed, open or not: "Parents" stands inside its category (2026-11-28).
        return SearchDomain.actionListRows(SearchDomain.shownActionGroups(sections, added, config, ClaudeLogCatalog.EMPTY), config, expandAll = true)
    }

    /**
     * The whole use case, drawn: "Parents" of five elements added to the actions section's own list, the section's own
     * actions shown, "Contexts and states" open. Laid out without throwing; its picture differs from the plain section's.
     */
    @Test
    fun the_section_shows_the_contexts_of_an_action_added_to_its_own_list() {
        val elements = listOf("a", "b", "c", "d", "e").map(::key)
        val five = rows("a", "b", "c", "d", "e")
        // "Parents" stands in "Categories, parents & notes" (2026-11-28): that row open, as a user opens it.
        val window = withActionRowOpen(
            SearchDomain.Config(kinds = setOf(Kind.Chrono), added = elements, actionsExpanded = true),
            SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(five)), five), five,
            AddedAction.ElementParents,
        )
        val parents = actionRows(five, window).first { it.action == AddedAction.ElementParents && it.group.members.size == 5 }
        val ownAdded = listOf(SearchDomain.ItemResult(Kind.Action, parents.key, parents.title, parents.detail))
        val contextsRow = actionRows(ownAdded, window).first { it.action == AddedAction.ActionContexts }
        val own = ACTIONS_SECTION_OWN.copy(added = listOf(Kind.Action.name + "/" + parents.key), toggledActionRows = setOf(contextsRow.id))
        val plain = draw(window)
        val shown = draw(window.copy(inside = mapOf("/actions" to own.encode())))
        assertTrue(!plain.contentEquals(shown), "the section's own actions are drawn")
    }

    /**
     * User rule 2026-11-26 (*"In 'Contexts and states', it doesn't really seem to be real rows … there should be three rows,
     * each with two children"*): each pair is a row of the section, with its "context" and "states" rows under it. Drawn on
     * "Title" of chronos where a, b, c are titled "x": their pair first, with its two rows — "Parents" is checked below by
     * its pairs, since its first pair, every element under nothing, has a title naming nearly the whole account (user rule
     * 2026-12-09: "Parents" is about every element of the account, each holding its own; no "no state" pair).
     */
    @Test
    fun each_pair_is_a_row_with_its_context_and_states_rows() {
        val titled = account.copy(chronos = account.chronos.map { if (it.id in setOf("a", "b", "c")) it.copy(label = "x") else it })
        val elements = listOf("a", "b", "c", "d", "e").map(::key)
        val five = SearchDomain.resolve(titled, elements, { emptyMap() })
        val window = SearchDomain.Config(kinds = setOf(Kind.Chrono), added = elements, actionsExpanded = true)
        val title = actionRows(five, window).first { it.action == AddedAction.ChronoTitle && it.group.members.size == 5 }
        val ownAdded = listOf(SearchDomain.ItemResult(Kind.Action, title.key, title.title, title.detail))
        val contextsRow = actionRows(ownAdded, window).first { it.action == AddedAction.ActionContexts }
        val own = ACTIONS_SECTION_OWN.copy(added = listOf(Kind.Action.name + "/" + title.key), toggledActionRows = setOf(contextsRow.id))
        val texts = drawnTexts(window.copy(inside = mapOf("/actions" to own.encode())), height = 2400, shown = titled)
        // User 2026-11-26: a pair's row is titled by every one of its contexts.
        assertTrue("x, x, x" in texts, "a, b and c, each titled x, one pair: $texts")
        // User 2026-12-09: *"they must not be expanded by default"* — a pair's "context" and "states" rows show once it is opened.
        assertEquals(0, texts.count { it == "context" }, texts.toString())
        assertEquals(0, texts.count { it == "states" }, texts.toString())
        assertFalse(SearchDomain.NEW_PAIR_TITLE in texts, texts.toString())
        assertFalse(texts.any { it.startsWith("context-state") }, texts.toString())
        assertFalse(texts.any { it.startsWith("not complete") }, "the derived pairs hold every element: $texts")
        // "Parents": every element of the account gathered by its parents — a, b, c one pair, d another, none empty.
        val every = SearchDomain.results(account, SearchDomain.CONTEXT_KINDS, "").filter { it.kind in SearchDomain.CONTEXT_KINDS }
        val pairs = SearchDomain.actionContextPairs(account, AddedAction.ElementParents, every)
        assertTrue(pairs.any { it.keys?.toSet() == setOf(key("a"), key("b"), key("c")) }, pairs.toString())
        assertTrue(pairs.any { it.keys == listOf(key("d")) }, pairs.toString())
        assertTrue(pairs.none { it.keys.isNullOrEmpty() }, "no \"no state\" pair, no empty one")
    }

    /**
     * User 2026-12-09 (*"Under the 'run' row, the row is on 3 lines when it could be 3 rows instead. And at the right of each
     * row, a button to show all pairs of element-value"*): a timer's open "Run" lists three rows — Countdown, Elapsed, Ends —
     * the two holding a value of their own with the button (Elapsed is the countdown read backwards: none).
     */
    @Test
    fun a_timer_s_run_is_three_rows_each_with_the_button() {
        val withTimer = account.copy(timers = listOf(org.example.project.scheduler.model.TimerEntry(id = "t", label = "tea")))
        val closed = SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true)
        val run = actionRows(SearchDomain.resolve(withTimer, listOf("Timer/t"), { emptyMap() }), closed).first { it.action == AddedAction.TimerRun }
        val window = closed.copy(toggledActionRows = setOf(run.id))
        val handlers = { config: SearchDomain.Config ->
            drawnTexts(
                config, height = 1600, shown = withTimer,
                timerRun = { _, _ -> androidx.compose.material3.Text("the whole run") },
                // The run's own editor draws its start and its reset through B (user 2026-12-10); this stand-in does the same.
                timerRunPart = { _, part ->
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.material3.Text("part " + part.name)
                        org.example.project.ui.RunButtonWithB(org.example.project.ui.RunButton.Start) { androidx.compose.material3.Text("start") }
                        org.example.project.ui.RunButtonWithB(org.example.project.ui.RunButton.Reset) { androidx.compose.material3.Text("reset") }
                    }
                },
            )
        }
        val before = handlers(closed)
        val texts = handlers(window)
        assertFalse("Ends" in actionRows(SearchDomain.resolve(withTimer, listOf("Timer/t"), { emptyMap() }), closed).map { it.title }, "never listed on its own")
        for (row in listOf("Countdown", "Elapsed", "Ends")) assertTrue(row in texts, "$row: $texts")
        // User 2026-12-10: *"you added the three rows after the 3 line tall row instead of replacing it"*.
        assertEquals(before.count { it == "the whole run" }, texts.count { it == "the whole run" }, "the three rows replace the run's three lines: $texts")
        for (part in listOf("Countdown", "Elapsed", "Ends")) assertEquals(1, texts.count { it == "part $part" }, "$part drawn on its row: $texts")
        // User 2026-12-16 (*"Replace the point buttons by a right-click option (a row in the right-click menu)"*): no B is
        // drawn on a row any more — each is a row of a right-click menu (ElementSelectorSceneTest presses them).
        for (b in listOf("every element's value", "on other elements")) assertEquals(0, texts.count { it == b }, "no point \"$b\": $texts")
        assertEquals(texts.count { it.startsWith("part ") }, texts.count { it == "start" }, "each part draws its start button, B or not: $texts")
    }

    /**
     * User 2026-12-10 (*"the hidden start button was squished and took space vertically. Even though there are lots of
     * space at the right of the 'every element's value' button"*): a run's row gives its line the row's width, the
     * button at the row's end.
     */
    @Test
    fun a_run_s_row_gives_its_line_the_row_s_width() {
        val withTimer = account.copy(timers = listOf(org.example.project.scheduler.model.TimerEntry(id = "t", label = "tea")))
        val closed = SearchDomain.Config(kinds = setOf(Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true)
        val run = actionRows(SearchDomain.resolve(withTimer, listOf("Timer/t"), { emptyMap() }), closed).first { it.action == AddedAction.TimerRun }
        val bounds = HashMap<String, androidx.compose.ui.geometry.Rect>()
        drawnTexts(
            closed.copy(toggledActionRows = setOf(run.id)), width = 1600, height = 1600, shown = withTimer, boundsOf = bounds,
            timerRunPart = { _, part -> androidx.compose.material3.Text("part " + part.name, modifier = androidx.compose.ui.Modifier.width(androidx.compose.ui.unit.Dp(500f))) },
        )
        val line = bounds.getValue("part Countdown")
        assertEquals(500f, line.width, "the countdown's line is given its width: $line")
        assertTrue(line.height <= bounds.getValue("Countdown").height + 2f, "one line tall: $line")
    }

    /** User 2026-12-09 (*"Names, then a count"*): as many whole names as fit on the line, then how many more. */
    @Test
    fun a_pair_s_names_fit_one_line_then_a_count() {
        val names = listOf("tea", "eggs", "bread", "rice")
        assertEquals("tea, eggs, bread, rice", SearchDomain.namesOnOneLine(names) { it.length <= 30 })
        assertEquals("tea, eggs and 2 more", SearchDomain.namesOnOneLine(names) { it.length <= 20 })
        assertEquals(null, SearchDomain.namesOnOneLine(names) { it.length <= 5 })
    }

    /**
     * User rule 2026-11-26: an element taken out of its pair's contexts is in no pair — the "Contexts and states" row warns
     * until another pair holds it again.
     */
    @Test
    fun an_element_in_no_pair_makes_the_pairs_incomplete() {
        val kind = listOf("Task/a", "Task/b", "Task/c")
        val pairs = SearchDomain.withNewPair(listOf(SearchDomain.ContextPair(kind, true), SearchDomain.ContextPair(null, false)))
        assertEquals(emptyList(), SearchDomain.contextsInNoPair(pairs, kind, listOf("Alarm/x")))
        assertEquals(emptyList(), SearchDomain.contextsInNoPair(pairs, kind, null), "the others not listed yet: the whole \"no state\" pair holds them")
        // "b" removed from the first pair: in no pair.
        val removed = SearchDomain.withPairValues(pairs, 0, listOf("Task/a", "Task/c"))
        assertEquals(listOf("Task/b"), SearchDomain.contextsInNoPair(removed, kind, listOf("Alarm/x")))
        assertEquals("not complete: b is in no context-state", SearchDomain.contextsIncompleteWarning(listOf("Task/b")) { it.substringAfter('/') })
        // A created pair given "b": complete again, and no other pair follows.
        val readded = SearchDomain.withPairValues(removed, 2, listOf("Task/b"))
        assertEquals(emptyList(), SearchDomain.contextsInNoPair(readded, kind, listOf("Alarm/x")))
        assertEquals(3, readded.size)
        // An element of the "no state" pair removed from it: in no pair.
        val noState = SearchDomain.withPairValues(pairs, 1, emptyList())
        assertEquals(listOf("Alarm/x"), SearchDomain.contextsInNoPair(noState, kind, listOf("Alarm/x")))
    }

    /**
     * Anomaly 2026-11-27 (*"right-clicking 'Action: Minimum time / Contexts and states' doesn't show available deep copy"*):
     * a row with rows under it copies them, closed ones included, a tab further in per level; cut at the deep copy depth.
     */
    @Test
    fun a_row_with_rows_under_it_deep_copies_them() {
        val specs = listOf(
            SubRowSpec("p0", "a, b", "45", listOf(SubRowSpec("context", "context", content = {}), SubRowSpec("states", "states", content = {})), ids = listOf("Alarm/a", "Alarm/b")),
            SubRowSpec("p1", "x, y", "no state", listOf(SubRowSpec("context", "context", content = {})), ids = listOf("Chrono/x", "Chrono/y")),
        )
        val root = SubRowSpec("root", "Contexts and states", children = specs)
        val all = Int.MAX_VALUE
        val text = subRowsCopyText(root, all, includeIds = false, excludeTitle = "")
        assertEquals("Contexts and states\n\ta, b \u2014 45\n\t\tcontext\n\t\tstates\n\tx, y \u2014 no state\n\t\tcontext\n", text)
        assertEquals("Contexts and states\n\ta, b \u2014 45\n\tx, y \u2014 no state\n", subRowsCopyText(root, 2, includeIds = false, excludeTitle = ""))
        // User 2026-11-27: the deep copy's rows choose the kind of copy \u2014 the ids under each row standing for elements \u2026
        assertEquals(
            "Contexts and states\n\ta, b \u2014 45\n\t\t- id: Alarm/a\n\t\t- id: Alarm/b\n\tx, y \u2014 no state\n\t\t- id: Chrono/x\n\t\t- id: Chrono/y\n",
            subRowsCopyText(root, 2, includeIds = true, excludeTitle = ""),
        )
        // \u2026 a title left out with what is under it, and the deepest path copied.
        assertEquals("Contexts and states\n\tx, y \u2014 no state\n\t\tcontext\n", subRowsCopyText(root, all, includeIds = false, excludeTitle = "a, b"))
        assertEquals(listOf("Contexts and states", "a, b", "context"), subRowsDeepestPath(root, all, ""))
        assertEquals(listOf("Contexts and states", "a, b"), subRowsDeepestPath(root, 2, ""))
        // User 2026-11-27 ("all the tree with only the id for each node"): titles off, a row standing for elements is
        // their ids alone; one standing for none keeps its title, so the tree keeps its shape.
        assertEquals(
            "Contexts and states\n\tAlarm/a, Alarm/b\n\tChrono/x, Chrono/y\n",
            subRowsCopyText(root, 2, includeIds = true, excludeTitle = "", includeTitles = false),
        )
    }

    /**
     * User 2026-11-27 (*"'deep copy' must work on any row in the app, right?"*): an action row's deep copy is it and every
     * row under it, closed ones included; a row of the tree standing for nothing still offers the entry, over itself.
     */
    @Test
    fun every_action_row_deep_copies_its_rows_open_or_not() {
        val window = SearchDomain.Config(kinds = setOf(Kind.Chrono), added = listOf(key("a")), actionsGrouped = true)
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), SearchDomain.actionKindsOf(rows("a"))), rows("a"))
        val groups = SearchDomain.shownActionGroups(sections, rows("a"), window, ClaudeLogCatalog.EMPTY)
        val shown = SearchDomain.actionListRows(groups, window)
        val all = SearchDomain.actionListRows(groups, window, expandAll = true)
        assertTrue(all.size > shown.size, "closed groups are walked too: ${shown.size} shown, ${all.size} in all")
        val top = all.first()
        val tree = actionRowTree(all, top)
        fun count(s: SubRowSpec): Int = 1 + s.children.sumOf(::count)
        assertEquals(1 + all.drop(1).takeWhile { it.depth > top.depth }.size, count(tree))
        assertTrue(count(tree) > 1, "the group copies the actions under it")
        assertEquals(listOf(key("a")), tree.ids, "a group of elements stands for them")
        // The menu entry: any row with no deep copy of its own shows the rows over itself \u2014 never greyed.
        val menu = org.example.project.scheduler.ui.taskCellMenuActions(
            org.example.project.scheduler.ui.TaskCellMenuActions(null, null, null, null, null, null, self = { SubRowSpec("x", "") }),
        )
        val entry = menu.first { it.label == org.example.project.scheduler.ui.DEEP_COPY_LABEL }
        assertTrue(entry.enabled && entry.hoverPopup != null)
        val bare = org.example.project.scheduler.ui.taskCellMenuActions(org.example.project.scheduler.ui.TaskCellMenuActions(null, null, null, null, null, null))
        assertFalse(bare.first { it.label == org.example.project.scheduler.ui.DEEP_COPY_LABEL }.enabled)
    }

    /** Anomaly 2026-11-26: an action row's "copy path" and "collapse sub-trees" were greyed. */
    @Test
    fun an_action_rows_path_and_the_open_rows_under_it() {
        val group = actionRows(rows("a"), SearchDomain.Config(kinds = setOf(Kind.Chrono), added = listOf(key("a")))).first().group
        fun row(id: String, depth: Int, open: Boolean = true) = SearchDomain.ActionListRow(id, id, id.uppercase(), "", depth, open, group, null)
        val list = listOf(row("g", 0), row("act", 1), row("pair", 2), row("ctx", 3), row("st", 3, open = false), row("pair2", 2), row("h", 0))
        assertEquals(listOf("G", "ACT", "PAIR", "CTX"), SearchDomain.actionRowPath(list, 3))
        assertEquals(listOf("pair", "ctx", "pair2"), SearchDomain.openActionRowsUnder(list, 1, keepLevels = 1))
        assertEquals(listOf("act", "pair", "ctx", "pair2"), SearchDomain.openActionRowsUnder(list, 1, keepLevels = 0))
        assertEquals(listOf("ctx"), SearchDomain.openActionRowsUnder(list, 1, keepLevels = 2))
        assertEquals(emptyList(), SearchDomain.openActionRowsUnder(list, 3, keepLevels = 1), "a leaf keeping itself has nothing to close")
    }

    /**
     * User rule 2026-11-26 (*"when it can be rows it must be rows"*): "Clicks and keys" lists its groups of contexts as rows,
     * each with its "context" row and a row per press, what it does beside — no longer text drawn under the action.
     */
    @Test
    fun clicks_and_keys_lists_its_groups_and_presses_as_rows() {
        val elements = listOf("a", "b", "c", "d", "e").map(::key)
        val window = SearchDomain.Config(kinds = setOf(Kind.Chrono), added = elements, actionsExpanded = true)
        val presses = actionRows(rows("a", "b", "c", "d", "e"), window).first { it.action == AddedAction.ElementPresses && it.group.members.size == 5 }
        val texts = drawnTexts(window.copy(toggledActionRows = window.toggledActionRows + presses.id), height = 2400, scrollActionsToEnd = true)
        val groups = org.example.project.scheduler.domain.PressDomain.groups(emptyList(), Kind.Chrono)
        assertEquals(groups.size, texts.count { it == "context" }, texts.toString())
        val first = groups.first().behaviours.first()
        assertTrue(first.press.label in texts && first.does in texts, "a press's row and what it does: $texts")
    }

    /** docs/general/window_row.md § *Caller* and § *Elements*: the windows a row opens, its elements, its priority and its timers are in its actions. */
    @Test
    fun an_element_s_windows_members_priority_and_timers_are_drawn_in_its_actions() {
        val window = SearchDomain.Config(kinds = setOf(Kind.Chrono), added = listOf(key("a")), actionsExpanded = true)
        val asked = setOf(
            AddedAction.ElementCallers, AddedAction.ElementInCategory, AddedAction.ElementAssociations, AddedAction.ElementAssociatedIn,
            AddedAction.ElementTitledLists, AddedAction.ElementPriority, AddedAction.ElementTimers, AddedAction.ElementNever, AddedAction.ElementQuickAdd,
        )
        val all = actionRows(rows("a"), window)
        val found = all.filter { it.action in asked }
        assertEquals(asked, found.mapNotNull { it.action }.toSet())
        for (row in found) {
            // The categories it stands in, opened too.
            var depth = row.depth
            val above = all.take(all.indexOf(row)).reversed().filter { if (it.depth < depth) { depth = it.depth; !it.open } else false }.map { it.id }
            val texts = drawnTexts(window.copy(toggledActionRows = window.toggledActionRows + row.id + above), height = 3200)
            val expected = when (row.action) {
                AddedAction.ElementCallers -> org.example.project.scheduler.domain.CallerWindows.of(emptyList(), key("a")).map { it.label.replaceFirstChar { c -> c.uppercase() } }
                AddedAction.ElementTimers -> listOf("Add a new timer")
                AddedAction.ElementTitledLists -> listOf("Add a list")
                AddedAction.ElementQuickAdd -> listOf("One added here has the formula \"my direct parent is\" this element: it stands under it wherever it is. With another direct parent, it is under both.")
                AddedAction.ElementNever -> listOf("Never above, among the categories:", "Never below, among what is in this category:")
                AddedAction.ElementPriority -> listOf(" (by default)")
                else -> listOf(row.action!!.label)
            }
            assertTrue(texts.containsAll(expected), "${row.action}: $expected in $texts")
        }
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    private fun drawnTexts(
        initial: SearchDomain.Config,
        width: Int = 1300,
        height: Int = 800,
        scrollActionsToEnd: Boolean = false,
        /** The account drawn: [account] unless a test gives its own. */
        shown: SchedulerState = account,
        /** What the section's run handlers draw: none unless a test gives them. */
        timerRun: @androidx.compose.runtime.Composable (Set<org.example.project.ui.AlarmWindowSubject>, Boolean) -> Unit = { _, _ -> },
        timerRunPart: @androidx.compose.runtime.Composable (Set<org.example.project.ui.AlarmWindowSubject>, org.example.project.ui.RunPart) -> Unit = { _, _ -> },
        /** Filled, when given, with each drawn text's bounds in the window. */
        boundsOf: MutableMap<String, androidx.compose.ui.geometry.Rect>? = null,
    ): List<String> {
        val scene = onEdt {
            ImageComposeScene(width, height, density = Density(1f)) {
                var config by remember { mutableStateOf(initial) }
                val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
                var splits by remember { mutableStateOf(SearchSplits(left = 0.3f, topRight = 0.8f)) }
                CompositionLocalProvider(LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search") {
                    SearchWindow(
                        state = shown,
                        openers = SearchRowOpeners(
                            onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {},
                        ),
                        onStartTaskNow = {},
                        onGoToTaskTree = { _, _ -> },
                        onDeepCopyCell = {},
                        actionHandlers = AddedActionHandlers(
                            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                            onOpenKindSearch = {}, timerRun = timerRun, timerRunPart = timerRunPart, reminderEditor = {}, onCreate = {},
                            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                        ),
                        onIntent = {},
                        onDismiss = {},
                        config = config,
                        onConfigChange = { config = it },
                        splits = splits,
                        onSplitsChange = { splits = it },
                        initialSize = Size(width.toFloat(), height.toFloat()),
                    )
                }
            }
        }
        try {
            var time = 0L
            fun frame() = onEdt { time += 16L; scene.render(time * 1_000_000L) }
            repeat(8) { frame() }
            if (scrollActionsToEnd) {
                val at = Offset(width * 0.75f, height * 0.55f)
                repeat(30) {
                    onEdt {
                        time += 1L
                        scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = time)
                        scene.sendPointerEvent(PointerEventType.Scroll, at, scrollDelta = Offset(0f, 20f), timeMillis = time)
                    }
                    frame()
                }
            }
            return onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .onEach { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }?.let { t -> boundsOf?.let { m -> m[if (t in m) t + "#" + m.keys.count { it.startsWith(t) } else t] = n.boundsInRoot } } }
                    // A point (user 2026-12-12) is read by its name.
                    .mapNotNull { n ->
                        n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }
                            ?: n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString()
                    }
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    private fun draw(initial: SearchDomain.Config, width: Int = 1300, height: Int = 800): ByteArray {
        val scene = onEdt {
            ImageComposeScene(width, height, density = Density(1f)) {
                var config by remember { mutableStateOf(initial) }
                val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
                var splits by remember { mutableStateOf(SearchSplits(left = 0.3f, topRight = 0.8f)) }
                CompositionLocalProvider(LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search") {
                    SearchWindow(
                        state = account,
                        openers = SearchRowOpeners(
                            onOpenTaskEdit = {}, onOpenCategory = {}, onOpenPeriodKind = {}, onEditAlarmOrTimer = {}, onEditReminder = {},
                        ),
                        onStartTaskNow = {},
                        onGoToTaskTree = { _, _ -> },
                        onDeepCopyCell = {},
                        actionHandlers = AddedActionHandlers(
                            onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                            onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
                            onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                        ),
                        onIntent = {},
                        onDismiss = {},
                        config = config,
                        onConfigChange = { config = it },
                        splits = splits,
                        onSplitsChange = { splits = it },
                        initialSize = Size(width.toFloat(), height.toFloat()),
                    )
                }
            }
        }
        try {
            var bytes = ByteArray(0)
            repeat(5) { onEdt { bytes = scene.render().encodeToData()!!.bytes } }
            return bytes
        } finally {
            onEdt { scene.close() }
        }
    }
}
