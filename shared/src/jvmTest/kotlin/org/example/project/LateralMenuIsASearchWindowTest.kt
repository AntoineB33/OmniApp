package org.example.project

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.CustomMenuButton
import org.example.project.ui.LATERAL_MENU_SEARCH
import org.example.project.ui.LateralMenu
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchWindow
import org.example.project.ui.customMenuRows

/**
 * Anomaly 2026-11-19: *"The left-side menu doesn't seem like a normal search window, even though I asked that only the
 * background color is the only difference in the logic."* It was drawn over an empty account, with openers and handlers
 * that did nothing. Built by the app's one builder of an embedded Search window.
 *
 * User 2026-12-09 (docs/general/window_row.md): **what it lists is what its configuration says** — with "In the left-side menu of: this
 * page" on, its items; turned off, the account's elements of the types checked, as any window's, and none of its items.
 * Before, its items were drawn beside whatever its search found, whatever its configuration said.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class LateralMenuIsASearchWindowTest {
    private fun texts(config: SearchDomain.Config): List<String> {
        var account = SchedulerState.empty()
        val cell = account.lists[account.rootListId]!!.cellIds.last()
        account = SchedulerReducer.reduce(account, SchedulerIntent.SetCellTitle(cell, "Gardening"))
        val buttons = listOf(CustomMenuButton(id = "b0", windowId = "w0", title = "Alarms"))
        val scene = onEdt {
            ImageComposeScene(width = 188, height = 520, density = Density(1f)) {
                MaterialTheme {
                    LateralMenu(
                        page = OmniPage.TaskScheduler,
                        onPageSelected = {},
                        config = config,
                        items = { typed ->
                            customMenuRows(
                                buttons = buttons, onClick = {}, editingId = null, onStartRename = {}, onRename = { _, _ -> },
                                onEditDone = {}, onRemove = {}, query = typed,
                            )
                        },
                        // What App gives: a Search window over the account ([App]'s embeddedSearchOf).
                        search = { request, modifier ->
                            SearchWindow(
                                state = account,
                                openers = SearchRowOpeners({}, {}, {}, {}, {}),
                                onStartTaskNow = {}, onGoToTaskTree = { _, _ -> }, onDeepCopyCell = {},
                                actionHandlers = AddedActionHandlers(
                                    onStartNow = {}, onEdit = {}, onGoToTaskTree = {}, onDeepCopyCell = {}, onOpenResilienceSearch = {},
                                    onOpenKindSearch = {}, timerRun = { _, _ -> }, reminderEditor = {}, onCreate = {},
                                    onDuplicate = { _, _ -> emptyList() }, onPlaceOnCalendar = {},
                                ),
                                onIntent = {}, onDismiss = {},
                                config = request.config, onConfigChange = request.onConfigChange, openedConfig = request.openedConfig,
                                splits = request.splits, onSplitsChange = request.onSplitsChange,
                                embedded = true, menuList = request.menuList, relevantSettings = request.relevantSettings,
                                modifier = modifier,
                            )
                        },
                    )
                }
            }
        }
        try {
            repeat(30) { i -> onEdt { scene.render((i + 1) * 16_000_000L) }; Thread.sleep(20) }
            return onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } }
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    @Test
    fun the_menu_lists_its_items_while_its_configuration_says_so() {
        val texts = texts(LATERAL_MENU_SEARCH)
        assertTrue("Alarms" in texts, "its item: $texts")
        assertTrue("Task Scheduler" in texts, "its pinned page selector: $texts")
        assertFalse("Gardening" in texts, "nothing its configuration does not say: $texts")
    }

    @Test
    fun turned_off_it_lists_the_account_as_any_window() {
        val off = LATERAL_MENU_SEARCH.copy(kinds = setOf(SearchDomain.Kind.Task), filters = LATERAL_MENU_SEARCH.filters.copy(menuOf = null))
        val texts = texts(off)
        assertTrue("Gardening" in texts, "the account's task, its Task type checked: $texts")
        assertFalse("Alarms" in texts, "no item of the menu once \"In the left-side menu of\" is off: $texts")
        assertTrue("Task Scheduler" in texts, "the page selector stays pinned: the types start after it: $texts")
    }
}
