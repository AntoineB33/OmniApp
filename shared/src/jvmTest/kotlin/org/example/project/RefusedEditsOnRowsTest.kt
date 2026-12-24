package org.example.project

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.TimeTotals
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ArrowSearches
import org.example.project.ui.EditRefusals
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.LocalEditRefusals
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow

/**
 * `docs/general/window_row.md` § *user edit errors*, in a Search window: the direct parent row P of the row A a refused change
 * was made from is red, whichever list P is a row of — a result row over the first level of its sub-tree, an action's row
 * over what it draws — and the change is drawn as made while nothing is written.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class RefusedEditsOnRowsTest {
    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    private inner class Window(account: SchedulerState, initial: SearchDomain.Config, splits: SearchSplits, height: Int) {
        var live by mutableStateOf(account)
        val refusals = EditRefusals(read = { live }, dismissNotice = { live = r(live, SchedulerIntent.DismissCategoryRuleError) })
        var config by mutableStateOf(initial)
        private var time = 0L
        val scene = onEdt {
            ImageComposeScene(1300, height, density = Density(1f)) {
                val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
                var held by remember { mutableStateOf(splits) }
                CompositionLocalProvider(
                    LocalArrowSearches provides inside, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search",
                    LocalEditRefusals provides refusals,
                ) {
                    SearchWindow(
                        state = live,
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
                        onIntent = { live = r(live, it) },
                        onDismiss = {},
                        config = config,
                        onConfigChange = { config = it },
                        splits = held,
                        onSplitsChange = { held = it },
                        initialSize = Size(1300f, height.toFloat()),
                    )
                }
            }
        }

        fun settle(n: Int = 8) = repeat(n) { onEdt { time += 16_000_000L; scene.render(time) }; Thread.sleep(15) }
        fun nodes(): List<SemanticsNode> = onEdt { scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) } }
        fun textOf(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        fun at(text: String): Rect? = nodes().firstOrNull { textOf(it) == text }?.boundsInRoot
        fun starting(text: String): Rect? = nodes().firstOrNull { textOf(it)?.startsWith(text) == true }?.boundsInRoot
        fun key(key: Key) {
            onEdt {
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyDown))
                scene.sendKeyEvent(KeyEvent(key = key, type = KeyEventType.KeyUp))
            }
            settle()
        }

        /** The clickable [text] whose middle is the nearest to [y]. */
        fun click(text: String, y: Float) {
            val node = nodes().filter { textOf(it) == text && it.config.contains(SemanticsActions.OnClick) }
                .minBy { kotlin.math.abs(it.boundsInRoot.center.y - y) }
            onEdt { node.config[SemanticsActions.OnClick].action?.invoke() }
            settle()
        }
    }

    @Test
    fun a_result_row_is_red_for_a_change_refused_on_the_first_level_of_its_sub_tree() {
        // "AI" holding "Kid", carrying a category that must be half of AI, and "Brother", the other half: deleting Brother is refused.
        var s = SchedulerState.empty()
        val aiCell = s.lists[s.rootListId]!!.cellIds.last()
        s = r(s, SchedulerIntent.SetCellTitle(aiCell, "AI"))
        val ai = s.cells[aiCell]!!.taskId!!
        fun free(): CellId = s.lists[s.tasks[ai]!!.childListId!!]!!.cellIds.last()
        val kid = free(); s = r(s, SchedulerIntent.SetCellTitle(kid, "Kid"))
        val brother = free(); s = r(s, SchedulerIntent.SetCellTitle(brother, "Brother"))
        s = r(s, SchedulerIntent.AddTaskCategory(s.cells[kid]!!.taskId!!, "deep"))
        s = r(s, SchedulerIntent.SetCategoryRule(s.categories.single { it.title == "deep" }.id, aiCell, null, 0.5))
        assertNull(s.categoryRuleError)

        val w = Window(s, SearchDomain.Config(kinds = setOf(Kind.Task), query = "AI"), SearchSplits(expandedResults = setOf(ai.value)), 620)
        try {
            w.settle(35) // searched off the UI thread
            var steps = 0
            while (w.live.cellsOfTheSection.main != brother && steps++ < 7) w.key(Key.DirectionDown)
            assertEquals(brother, w.live.cellsOfTheSection.main)
            w.key(Key.Delete)
            val shown = assertNotNull(w.refusals.shown, "claimed by the row the sub-tree hangs under")
            assertEquals(ai.value, shown.parentP)
            assertNull(w.live.categoryRuleError, "no notice beside it")
            assertEquals("Brother", w.live.cells[brother]?.taskId?.let { w.live.tasks[it]?.title }, "nothing written")
            // In the list of results: the added elements, beside it, list the account.
            val kidAt = assertNotNull(w.at("Kid"))
            assertTrue(w.nodes().none { w.textOf(it) == "Brother" && it.boundsInRoot.left < kidAt.right }, "drawn as made")
            val red = w.nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { d -> d.startsWith("red row: ") } == true }
            assertEquals(1, red.size, "one red row")
            assertTrue(red.single().boundsInRoot.contains(assertNotNull(w.at(shown.refusal.warning)).center))
            assertTrue(red.single().boundsInRoot.bottom <= assertNotNull(w.at("Kid")).top + 1f, "AI's own row, not its sub-tree")
            // A selection moved changes nothing: it stays.
            w.key(Key.DirectionUp)
            assertNotNull(w.refusals.shown)
        } finally {
            onEdt { w.scene.close() }
        }
    }

    @Test
    fun an_actions_row_is_red_for_a_change_refused_in_what_it_draws() {
        // A rule no parser takes beside a total of time (written by another version): the text without the total is refused too.
        var s = SchedulerState.empty()
        s = r(s, SchedulerIntent.SetCellTitle(s.lists[s.rootListId]!!.cellIds.last(), "Alpha"))
        val alpha: TaskId = s.tasks.values.first { it.title == "Alpha" }.id
        val tz = kotlinx.datetime.TimeZone.currentSystemDefault()
        val line = TimeTotals.lineOf(4 * 3_600_000L, listOf("Alpha"), TimeTotals.parseInstant("2027-01-01 00:00", tz)!!, TimeTotals.parseInstant("2027-01-09 00:00", tz)!!, tz)
        s = s.copy(userRules = "- no rule at all\n$line\n")
        val added = SearchDomain.resolve(s, listOf(Kind.Task.name + "/" + alpha.value), { emptyMap() })
        val config = SearchDomain.Config(kinds = setOf(Kind.Task), added = added.map(SearchDomain::keyOf))
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(config.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        val opened = withActionRowOpen(config, sections, added, AddedAction.TaskTimeTotal)

        val w = Window(s, opened, SearchSplits(left = 0.2f, topRight = 0.9f), 2600)
        try {
            w.settle()
            val total = assertNotNull(w.starting("at least 4h of Alpha"), "the total listed by the form")
            w.click("✕", total.center.y)
            val shown = assertNotNull(w.refusals.shown, "claimed by the action's row")
            assertEquals("Rules not saved", shown.refusal.warning)
            assertEquals(SearchDomain.actionRowId(added, AddedAction.TaskTimeTotal), shown.parentP)
            assertNull(w.live.categoryRuleError, "no notice beside it")
            assertTrue(line in w.live.userRules, "nothing written")
            assertNull(w.starting("at least 4h of Alpha"), "drawn as made")
            val warning = assertNotNull(w.at("Rules not saved"), "on the action's row")
            val title = assertNotNull(w.at(AddedAction.TaskTimeTotal.label), "the action's row")
            assertTrue(warning.top < title.bottom + 30f && warning.bottom > title.top - 1f, "$warning beside $title")
            // The row closed: what was changed from is hidden, the change is no longer shown.
            w.config = config
            w.settle()
            assertNull(w.refusals.shown, "hidden, it goes")
            assertNull(w.at("Rules not saved"))
        } finally {
            onEdt { w.scene.close() }
        }
    }
}
