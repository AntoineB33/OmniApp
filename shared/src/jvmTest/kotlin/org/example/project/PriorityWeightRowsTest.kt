package org.example.project

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.claudelogs.ClaudeLogCatalog
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.state.projectDefaultSubtree
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.ArrowSearches
import org.example.project.ui.LocalArrowOwner
import org.example.project.ui.LocalArrowRoot
import org.example.project.ui.LocalArrowSearches
import org.example.project.ui.SUB_ROW_ACTIONS
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchSplits
import org.example.project.ui.SearchWindow

/**
 * User rule 2026-12-01 (*"when it can be rows it must be rows"*, asked of the weight table): an open "Priority weights"
 * lists the table of the sub-list its task stands in as rows — the columns, a row per task with its share beside it, "add
 * a task", "default" and "Cancel" — and no longer draws the floating window's table and chart inside the action.
 */
class PriorityWeightRowsTest {
    /** P under the root, A and B under P. */
    private val account: SchedulerState = run {
        var s = SchedulerState.empty()
        val parentCell = s.lists[s.rootListId]!!.cellIds.first()
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(parentCell, "Parent"))
        val parent = s.cells[parentCell]!!.taskId!!
        val listId = s.tasks[parent]!!.childListId!!
        s = SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(s.lists[listId]!!.cellIds.first(), "Alpha"))
        val second = s.lists[listId]!!.cellIds.first { s.cells[it]!!.taskId == null || s.tasks[s.cells[it]!!.taskId!!]!!.title.isBlank() }
        SchedulerReducer.reduce(s, SchedulerIntent.SetCellTitle(second, "Beta"))
    }

    private val alpha = account.tasks.values.first { it.title == "Alpha" }.id

    @Test
    fun priority_weights_lists_rows_under_it() {
        assertTrue(AddedAction.TaskPriorityWeights in SUB_ROW_ACTIONS)
        val added = SearchDomain.resolve(account, listOf(Kind.Task.name + "/" + alpha.value), { emptyMap() })
        assertEquals(1, added.size, "the task resolves")
        val window = SearchDomain.Config(kinds = setOf(Kind.Task), added = added.map(SearchDomain::keyOf))
        val sections = SearchDomain.actionsFor(SearchDomain.addedActions(window.actionQuery, Kind.entries.toSet(), SearchDomain.actionKindsOf(added)), added)
        val all = SearchDomain.actionListRows(SearchDomain.shownActionGroups(sections, added, window, ClaudeLogCatalog.EMPTY), window, expandAll = true)
        val weights = all.first { it.action == AddedAction.TaskPriorityWeights }
        val path = all.filter { it.action == null }.map { it.id } + weights.id
        val opened = window.copy(toggledActionRows = window.toggledActionRows + path)
        val texts = drawnTexts(opened, height = 3000).map { it.first }
        for (said in listOf("columns", "Alpha", "Beta", "add a task", "default", "Cancel", "chart", "add to the right", "move right", "reset to default")) {
            assertTrue(said in texts, "$said: $texts")
        }
        assertTrue(texts.any { it.endsWith("% of the sub-list") }, "a task's share beside it: $texts")
        // User 2026-12-01: *"Texts in the priority weights table are horizontally squished"* — in a narrow window, every label
        // of the rows keeps its one line: wider than tall.
        val narrow = drawnTexts(opened, width = 700, height = 3000)
        // A label scrolled out of the row's view is clipped to nothing: it is reached by scrolling the row, not squeezed.
        val shown = narrow.filter { (label, at) ->
            label in setOf("add to the right", "move left", "move right", "reset to default", "delete", "add", "Cancel") && !at.isEmpty
        }
        assertTrue(shown.isNotEmpty(), "some label shown: $narrow")
        for ((label, at) in shown) assertTrue(at.width > at.height, "\"$label\" squished: $at")
    }

    /**
     * User 2026-12-01: a task row's percentage opens its weights in a POP-UP WINDOW (`popups.md` § *Vocabulary*): no header,
     * the actions section alone, the task added and its "Priority weights" row pinned.
     */
    @Test
    fun the_percentage_opens_the_weights_in_a_pop_up_window_of_the_actions_alone() {
        val parts = org.example.project.ui.WEIGHTS_POPUP_PARTS
        assertTrue(parts.headerRemoved && parts.searchRemoved && parts.addedRemoved && !parts.actionsRemoved && !parts.actionsHidden, "$parts")
        val cell = account.cells.values.first { it.taskId == alpha }.id
        var asked: org.example.project.ui.EmbeddedSearchRequest? = null
        val scene = onEdt {
            ImageComposeScene(400, 300, density = Density(1f)) {
                CompositionLocalProvider(org.example.project.ui.LocalEmbeddedSearch provides { request, _ -> asked = request }) {
                    org.example.project.ui.WeightsPopup(account, cell)
                }
            }
        }
        try {
            onEdt { scene.render() }
        } finally {
            onEdt { scene.close() }
        }
        val request = asked ?: error("no Search window asked")
        assertEquals(parts, request.splits)
        assertEquals(listOf(Kind.Task.name + "/" + alpha.value), request.config.added)
        val added = SearchDomain.resolve(account, request.config.added, { emptyMap() })
        val groups = SearchDomain.actionGroups(SearchDomain.actionsFor(SearchDomain.addedActions("", Kind.entries.toSet(), setOf(Kind.Task)), added), added)
        assertEquals(SearchDomain.actionRowId(added, AddedAction.TaskPriorityWeights), SearchDomain.pinnedRowOf(request.config, groups))
    }

    /**
     * User 2026-12-01: the default sub-tree's rows open their table in a pop-up window too — the account's own, over the
     * template: no header, its rows in place of the table (*"when it can be rows it must be rows"*), and no other action,
     * since those are about the account's tasks.
     */
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test
    fun the_templates_percentage_opens_its_table_in_rows_and_edits_the_template_alone() {
        var state = SchedulerState.empty()
        fun inTemplate(intent: SchedulerIntent) { state = SchedulerReducer.reduce(state, SchedulerIntent.InDefaultSubtree(intent)) }
        fun rootCells() = state.projectDefaultSubtree().let { s -> s.lists[s.rootListId]!!.cellIds }
        inTemplate(SchedulerIntent.SetCellTitle(rootCells().last(), "Gamma"))
        inTemplate(SchedulerIntent.SetCellTitle(rootCells().last(), "Delta"))
        val cell = rootCells().first { state.projectDefaultSubtree().let { s -> s.tasks[s.cells[it]?.taskId]?.title } == "Gamma" }
        val account = state
        var has = false
        val scene = onEdt {
            ImageComposeScene(900, 900, density = Density(1f)) {
                androidx.compose.material3.MaterialTheme {
                    var rootConfig by remember { mutableStateOf(SearchDomain.Config()) }
                    val arrowSearches = remember { ArrowSearches(read = { rootConfig.inside }, write = { _, inside -> rootConfig = rootConfig.copy(inside = inside) }) }
                    CompositionLocalProvider(LocalArrowSearches provides arrowSearches, LocalArrowOwner provides "Search", LocalArrowRoot provides "Search") {
                        val popups = org.example.project.ui.rememberTemplateWeightsPopups(
                            state.projectDefaultSubtree(), ::inTemplate, nowMillis = { 0L }, windows = { emptyList() },
                            claudeLogs = { ClaudeLogCatalog.EMPTY }, onPickOnCalendar = { _, _ -> { _ -> } },
                        )
                        has = popups.has(cell)
                        popups.draw(cell)
                    }
                }
            }
        }
        var time = 0L
        fun nodes() = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
        fun texts() = onEdt { nodes().mapNotNull { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text } } }
        try {
            repeat(12) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            assertTrue(has, "the cell's table is known")
            val shown = texts()
            for (said in listOf("Task: Gamma", "Priority weights", "columns", "add a column", "Gamma", "Delta", "default")) assertTrue(said in shown, "$said: $shown")
            assertEquals(1, shown.count { it == "Priority weights" }, "no header, the row alone: $shown")
            for (other in listOf("Relative priority", "Start now", "Edit task", "Blocks on the calendar", "Open or remove from the list")) assertTrue(other !in shown, "$other: $shown")
            // A column added by its row: the template's table has it, the account's own root table does not.
            val add = onEdt {
                val label = nodes().first { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.any { it.text == "add" } == true && n.boundsInRoot.width > 0 }
                generateSequence(label) { it.parent }.first { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null }
            }
            onEdt { add.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!.invoke() }
        } finally {
            onEdt { scene.close() }
        }
        fun columnsOf(s: SchedulerState) = s.lists[s.rootListId]!!.weightColumns.size
        assertEquals(columnsOf(account.projectDefaultSubtree()) + 1, columnsOf(state.projectDefaultSubtree()), "the template's table has the column")
        assertEquals(account.lists, state.lists, "the account's tables are as they were")
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    private fun drawnTexts(initial: SearchDomain.Config, width: Int = 1300, height: Int = 800): List<Pair<String, androidx.compose.ui.geometry.Rect>> {
        val scene = onEdt {
            ImageComposeScene(width, height, density = Density(1f)) {
                var config by remember { mutableStateOf(initial) }
                val inside = remember { ArrowSearches(read = { config.inside }, write = { _, next -> config = config.copy(inside = next) }) }
                var splits by remember { mutableStateOf(SearchSplits(left = 0.2f, topRight = 0.9f)) }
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
            var time = 0L
            repeat(8) { onEdt { time += 16L; scene.render(time * 1_000_000L) } }
            return onEdt {
                scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                    .mapNotNull { n -> n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }?.let { it to n.boundsInRoot } }
            }
        } finally {
            onEdt { scene.close() }
        }
    }
}
