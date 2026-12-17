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
 * Each pop-up is judged by an INDEPENDENT reading of `docs/general.md` § *caller*, written here from the drawn scene alone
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

    /** Every node of every layer of the scene, with the layer it is in (the app's, or a pop-up's). */
    private fun ImageComposeScene.nodes(): List<Pair<Int, SemanticsNode>> = onEdt {
        semanticsOwners.withIndex().flatMap { (i, o) -> o.getAllSemanticsNodes(mergingEnabled = false).map { i to it } }
    }

    private fun SemanticsNode.text(): String? = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    private fun Rect.overlaps(o: Rect) = minOf(right, o.right) - maxOf(left, o.left) > 0.5f && minOf(bottom, o.bottom) - maxOf(top, o.top) > 0.5f
    private fun Rect.contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
    private fun Rect.area() = width * height

    /** Where a pop-up of [layer] is drawn: its largest node short of the layer's root, which spans the whole scene. */
    private fun surfaceOf(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): Rect =
        nodes.filter { it.first == layer }.map { it.second.boundsInWindow }
            .filter { it.width < width - 0.5f || it.height < height - 0.5f }.maxByOrNull { it.area() } ?: fail("nothing drawn in layer $layer")

    /** The ▾ of [layer] standing furthest right in its first row — the bar's. */
    private fun arrowIn(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): SemanticsNode =
        nodes.filter { it.first == layer && it.second.text() == "▾" && it.second.config.contains(SemanticsActions.OnClick) }
            .map { it.second }.minByOrNull { it.boundsInWindow.top } ?: fail("no ▾ in layer $layer: ${nodes.filter { it.first == layer }.mapNotNull { it.second.text() }}")

    /**
     * The independent judge of `docs/general.md` § *caller* for a pop-up drawn at [popup], opened by [caller] in [layer].
     * Returns what breaks the rule, empty when nothing does.
     */
    private fun judge(nodes: List<Pair<Int, SemanticsNode>>, layer: Int, caller: Rect, popup: Rect): List<String> {
        val here = nodes.filter { it.first == layer }.map { it.second }
        val cx = (caller.left + caller.right) / 2
        val cy = (caller.top + caller.bottom) / 2
        val rowNode = here.filter { it.config.getOrNull(ListPartKey) == ListPart.Row && it.boundsInWindow.contains(cx, cy) }
            .minByOrNull { it.boundsInWindow.area() } ?: return listOf("the caller is in no row")
        val listNode = here.filter { it.config.contains(RowListKey) && it.boundsInWindow.contains(cx, cy) }
            .minByOrNull { it.boundsInWindow.area() } ?: return listOf("the caller's row is in no list")
        val list = listNode.boundsInWindow
        val own = rowNode.boundsInWindow
        // The row as its list shows it: the list's width at the row's height.
        val row = Rect(list.left, minOf(own.top, caller.top), list.right, maxOf(own.bottom, caller.bottom))
        val depth = rowNode.config.getOrNull(RowDepthKey) ?: 0
        val level = here.filter {
            it.config.getOrNull(ListPartKey) == ListPart.Row && it.config.getOrNull(RowDepthKey) == depth && it.id != rowNode.id &&
                it.boundsInWindow.overlaps(list) && !it.boundsInWindow.contains(cx, cy)
        }.map { r -> Rect(maxOf(r.boundsInWindow.left, list.left), maxOf(r.boundsInWindow.top, list.top), minOf(r.boundsInWindow.right, list.right), minOf(r.boundsInWindow.bottom, list.bottom)) }
        // What of the row stands between the caller and each end of it: nothing drawn there, the caller ends the row.
        val inRow = here.filter { (it.text() != null || it.config.contains(SemanticsActions.OnClick)) && own.overlaps(it.boundsInWindow) && !caller.overlaps(it.boundsInWindow) && !it.boundsInWindow.contains(cx, cy) }
        val endsRight = inRow.none { it.boundsInWindow.left >= caller.right - 1 }
        val endsLeft = inRow.none { it.boundsInWindow.right <= caller.left + 1 }
        val reach = Rect(if (endsLeft) row.left else caller.left, caller.top, if (endsRight) row.right else caller.right, caller.bottom)
        val area = Rect(0f, 0f, width.toFloat(), height.toFloat())
        val wanted = popup.size
        fun gap(a: Float, b: Float, c: Float, d: Float) = maxOf(0f, maxOf(a, c) - minOf(b, d))
        fun key(r: Rect): List<Double> {
            val dx = gap(r.left, r.right, reach.left, reach.right).toDouble()
            val dy = gap(r.top, r.bottom, reach.top, reach.bottom).toDouble()
            val hidden = level.sumOf { o ->
                val w = minOf(r.right, o.right) - maxOf(r.left, o.left)
                val h = minOf(r.bottom, o.bottom) - maxOf(r.top, o.top)
                if (w <= 0f || h <= 0f) 0.0 else (w * h).toDouble()
            }
            val corner = (area.right - r.right).toDouble().let { it * it } + (area.bottom - r.bottom).toDouble().let { it * it }
            return listOf(dx * dx + dy * dy, hidden, if (hidden > 0) -r.left.toDouble() else 0.0, -corner, (wanted.width * wanted.height - r.width * r.height).toDouble())
        }
        val problems = ArrayList<String>()
        if (popup.overlaps(row)) problems += "over its caller's row: popup=$popup row=$row"
        val touches = (popup.right in row.left - 1..row.left + 1 || popup.left in row.right - 1..row.right + 1) && popup.bottom > row.top && popup.top < row.bottom ||
            (popup.bottom in row.top - 1..row.top + 1 || popup.top in row.bottom - 1..row.bottom + 1) && popup.right > row.left && popup.left < row.right
        if (!touches) problems += "not stuck to its caller's row: popup=$popup row=$row"
        // Every spot touching the row, beside it, at the size the room there allows: the best of them by the order.
        val spots = ArrayList<Rect>()
        val w = wanted.width
        val h = wanted.height
        for (side in 0..3) {
            val sw = when (side) { 0 -> minOf(w, row.left - area.left); 2 -> minOf(w, area.right - row.right); else -> minOf(w, area.width) }
            val sh = when (side) { 1 -> minOf(h, row.top - area.top); 3 -> minOf(h, area.bottom - row.bottom); else -> minOf(h, area.height) }
            if (sw < 1f || sh < 1f) continue
            if (side == 0 || side == 2) {
                val x = if (side == 0) row.left - sw else row.right
                var y = maxOf(area.top, row.top - sh + 1)
                while (y <= minOf(area.bottom - sh, row.bottom - 1)) { spots += Rect(x, y, x + sw, y + sh); y += 2f }
            } else {
                val y = if (side == 1) row.top - sh else row.bottom
                var x = maxOf(area.left, row.left - sw + 1)
                while (x <= minOf(area.right - sw, row.right - 1)) { spots += Rect(x, y, x + sw, y + sh); x += 2f }
            }
        }
        val order = Comparator<List<Double>> { a, b -> a.zip(b).map { (p, q) -> p.compareTo(q) }.firstOrNull { it != 0 } ?: 0 }
        val best = spots.map(::key).minWithOrNull(order)
        val got = key(popup)
        // The first two terms are what can be seen: nearer, or as near and hiding less (2 px of sliding is the brute
        // force's step; a px² of distance, the rounding of dp).
        if (best != null && (got[0] > best[0] + 4.0 || got[0] <= best[0] + 4.0 && best[0] <= got[0] + 4.0 && got[1] > best[1] + 2 * row.height)) {
            problems += "a better spot was free: got near=${got[0]} hidden=${got[1]}, best near=${best[0]} hidden=${best[1]} (popup=$popup row=$row caller=$caller)"
        }
        return problems
    }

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
