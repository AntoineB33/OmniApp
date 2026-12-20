package org.example.project

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.AddedActionHandlers
import org.example.project.ui.CustomMenuButton
import org.example.project.ui.LATERAL_MENU_SEARCH
import org.example.project.ui.LateralMenu
import org.example.project.ui.ListPart
import org.example.project.ui.ListPartKey
import org.example.project.ui.RowDepthKey
import org.example.project.ui.RowListKey
import org.example.project.ui.SearchRowOpeners
import org.example.project.ui.SearchWindow
import org.example.project.ui.UiContract
import org.example.project.ui.customMenuRows

/**
 * Anomaly 2026-12-17 (*"left-side menu > down arrow > down arrow … a pop-up window almost completely overlapping the
 * search configuration of the left-side menu, even though there is enough space on the right and the down arrow is on
 * the right end of the row"*), checked where it happened: on the real windows, by clicking the real ▾, the pop-ups placed
 * by the app's own rule ([org.example.project.ui.InWindowMenu] in a scene) — never on rectangles a test makes up.
 *
 * Each pop-up is judged by an INDEPENDENT reading of `docs/general/window_row.md` § *caller*, written here from the drawn scene alone
 * (the rows drawn, their levels, the lists, the controls inside the caller's row), never from what the placement code
 * was handed: of every spot touching the caller's row and not over it, the pop-up takes one no worse, in the order —
 * nearest the caller; the fewest rows of the caller's level in its list hidden, and those on the right; furthest from the
 * bottom right; made the least smaller.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
class CallerPopupsOnRealWindowsTest {
    private val width = 1400
    private val height = 900

    private fun scene(): ImageComposeScene {
        var account = SchedulerState.empty()
        val cell = account.lists[account.rootListId]!!.cellIds.last()
        account = SchedulerReducer.reduce(account, SchedulerIntent.SetCellTitle(cell, "Gardening"))
        val buttons = listOf(CustomMenuButton(id = "b0", windowId = "w0", title = "Alarms"))
        return onEdt {
            ImageComposeScene(width = width, height = height, density = Density(1f)) {
                MaterialTheme {
                    Box(Modifier.width(260.dp).fillMaxHeight()) {
                        LateralMenu(
                            page = OmniPage.TaskScheduler,
                            onPageSelected = {},
                            config = LATERAL_MENU_SEARCH,
                            items = { typed ->
                                customMenuRows(
                                    buttons = buttons, onClick = {}, editingId = null, onStartRename = {}, onRename = { _, _ -> },
                                    onEditDone = {}, onRemove = {}, query = typed,
                                )
                            },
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
        }
    }

    private var clock = 0L
    private fun ImageComposeScene.settle() = repeat(30) { clock += 16_000_000L; onEdt { render(clock) }; Thread.sleep(10) }
    private val judgeOf = org.example.project.general.SceneJudge(width, height)
    private fun ImageComposeScene.nodes() = with(judgeOf) { nodes() }
    private fun SemanticsNode.text(): String? = with(judgeOf) { text() }
    private fun surfaceOf(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): Rect = judgeOf.surfaceOf(nodes, layer)
    private fun arrowIn(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): SemanticsNode = judgeOf.arrowIn(nodes, layer)
    private fun judge(nodes: List<Pair<Int, SemanticsNode>>, layer: Int, caller: Rect, popup: Rect): List<String> = judgeOf.judge(nodes, layer, caller, popup)

    @Test
    fun left_side_menu_arrow_then_arrow_opens_off_the_row_not_over_the_window() {
        val scene = scene()
        try {
            UiContract.take()
            scene.settle()
            val first = scene.nodes()
            val arrow1 = arrowIn(first, 0)
            onEdt { arrow1.config[SemanticsActions.OnClick].action?.invoke() }
            scene.settle()
            val second = scene.nodes()
            val layer1 = second.map { it.first }.distinct().maxOrNull()!!
            assertTrue(layer1 > 0, "the ▾ opened a pop-up: layers ${second.map { it.first }.distinct()}")
            val popup1 = surfaceOf(second, layer1)
            val problems = judge(second, 0, arrow1.boundsInWindow, popup1).map { "1st ▾: $it" }.toMutableList()
            val arrow2 = arrowIn(second, layer1)
            onEdt { arrow2.config[SemanticsActions.OnClick].action?.invoke() }
            scene.settle()
            val third = scene.nodes()
            val layer2 = third.map { it.first }.distinct().maxOrNull()!!
            assertTrue(layer2 > layer1, "the 2nd ▾ opened a pop-up: layers ${third.map { it.first }.distinct()}")
            val popup2 = surfaceOf(third, layer2)
            problems += judge(third, layer1, arrow2.boundsInWindow, popup2).map { "2nd ▾: $it" }
            problems += UiContract.take().map { "contract: $it" }
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        } finally {
            onEdt { scene.close() }
        }
    }

    /**
     * Every ▾ of a Search window with its actions open (a timer added, every action row of it shown), the window in the
     * middle of the room: each pop-up it opens judged as above, then closed by a press outside.
     */
    @Test
    fun every_arrow_of_a_search_window_opens_by_the_order_of_general_md() {
        val account = SchedulerState.empty().copy(
            timers = listOf(org.example.project.scheduler.model.TimerEntry(id = "t", label = "tea", durationSeconds = 600)),
        )
        val config = org.example.project.scheduler.domain.SearchDomain.Config(
            kinds = setOf(org.example.project.scheduler.domain.SearchDomain.Kind.Timer), added = listOf("Timer/t"), actionsExpanded = true,
        )
        val scene = onEdt {
            ImageComposeScene(width = width, height = height, density = Density(1f)) {
                MaterialTheme {
                    var c by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(config) }
                    var splits by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(org.example.project.ui.SearchSplits()) }
                    Box(Modifier.fillMaxHeight().width(900.dp).then(Modifier.padding(start = 250.dp))) {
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
                            config = c, onConfigChange = { c = it },
                            splits = splits, onSplitsChange = { splits = it },
                            initialSize = androidx.compose.ui.geometry.Size(650f, height.toFloat()),
                        )
                    }
                }
            }
        }
        try {
            UiContract.take()
            scene.settle()
            val arrows = scene.nodes().filter { it.first == 0 && it.second.text()?.endsWith("▾") == true && it.second.config.contains(SemanticsActions.OnClick) }
                .map { it.second.boundsInWindow }
            assertTrue(arrows.size >= 3, "the bar's, the actions section's, the added elements': $arrows")
            val problems = ArrayList<String>()
            for ((i, at) in arrows.withIndex()) {
                val before = scene.nodes().map { it.first }.distinct().size
                val arrow = scene.nodes().firstOrNull { it.first == 0 && it.second.text()?.endsWith("▾") == true && it.second.boundsInWindow == at }?.second ?: continue
                onEdt { arrow.config[SemanticsActions.OnClick].action?.invoke() }
                scene.settle()
                val now = scene.nodes()
                val layers = now.map { it.first }.distinct()
                if (layers.size <= before) { problems += "▾ #$i at $at opened nothing"; continue }
                problems += judge(now, 0, at, surfaceOf(now, layers.max())).map { "▾ #$i at $at: $it" }
                // Closed by a press outside it, in the free room at the right.
                onEdt {
                    clock += 1_000_000L
                    val p = androidx.compose.ui.geometry.Offset(width - 10f, height - 10f)
                    sendPointerEvent(scene, p)
                }
                scene.settle()
            }
            problems += UiContract.take().map { "contract: $it" }
            assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        } finally {
            onEdt { scene.close() }
        }
    }

    private fun sendPointerEvent(scene: ImageComposeScene, at: androidx.compose.ui.geometry.Offset) {
        val t = clock / 1_000_000L
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, at, timeMillis = t)
        scene.sendPointerEvent(
            androidx.compose.ui.input.pointer.PointerEventType.Press, at, timeMillis = t + 1,
            buttons = androidx.compose.ui.input.pointer.PointerButtons(isPrimaryPressed = true), button = androidx.compose.ui.input.pointer.PointerButton.Primary,
        )
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at, timeMillis = t + 2, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
    }
}
