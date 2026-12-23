package org.example.project.general

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlin.test.fail
import org.example.project.onEdt
import org.example.project.ui.ListPart
import org.example.project.ui.ListPartKey
import org.example.project.ui.RowDepthKey
import org.example.project.ui.RowListKey

/**
 * **An independent reading of `docs/general/window_row.md`, applied to a drawn scene** of [width] x [height]: what it judges is read
 * off the scene's semantics alone (the rows drawn, their levels, the lists, the windows, the controls), never from what the
 * app's code was handed — so a rule the code reads wrongly, or is fed wrongly, shows here.
 */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
internal class SceneJudge(val width: Int, val height: Int) {

    /** Every node of every layer of the scene, with the layer it is in (the app's, or a pop-up's). */
    fun ImageComposeScene.nodes(): List<Pair<Int, SemanticsNode>> = onEdt {
        semanticsOwners.withIndex().flatMap { (i, o) -> o.getAllSemanticsNodes(mergingEnabled = false).map { i to it } }
    }

    fun SemanticsNode.text(): String? = config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }

    fun Rect.overlaps(o: Rect) = minOf(right, o.right) - maxOf(left, o.left) > 0.5f && minOf(bottom, o.bottom) - maxOf(top, o.top) > 0.5f
    fun Rect.contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
    fun Rect.area() = width * height

    /** Where a pop-up of [layer] is drawn: its largest node short of the layer's root, which spans the whole scene. */
    fun surfaceOf(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): Rect =
        nodes.filter { it.first == layer }.map { it.second.boundsInWindow }
            .filter { it.width < width - 0.5f || it.height < height - 0.5f }.maxByOrNull { it.area() } ?: fail("nothing drawn in layer $layer")

    /**
     * § *Pop-up windows*: *"The pop-up window must never be bigger than its list."* What breaks it for the pop-up of [layer]
     * drawn at [popup], empty when nothing does: under the last row of all its lists stand its margins and nothing more
     * ([MARGINS]). A list too long for the pop-up has rows down to its end, and breaks nothing.
     */
    fun biggerThanItsList(nodes: List<Pair<Int, SemanticsNode>>, layer: Int, popup: Rect): List<String> {
        val rows = nodes.filter { it.first == layer && it.second.config.getOrNull(ListPartKey) != null }.map { it.second.boundsInWindow }
            .filter { it.width > 0f && it.height > 0f }
        val last = rows.maxOfOrNull { it.bottom } ?: return listOf("a pop-up of no row: $popup")
        val empty = popup.bottom - last
        return if (empty <= MARGINS) emptyList() else listOf("bigger than its list: ${empty.toInt()} px of its ${popup.height.toInt()} stand under its last row, at $last (popup=$popup)")
    }

    /** What a pop-up's surface may have under its last row: its border and paddings (a sensible value: a row is 26 dp). */
    private val MARGINS = 24f

    /** The ▾ of [layer] standing furthest right in its first row — the bar's. */
    fun arrowIn(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): SemanticsNode =
        nodes.filter { it.first == layer && it.second.text() == "▾" && it.second.config.contains(SemanticsActions.OnClick) }
            .map { it.second }.minByOrNull { it.boundsInWindow.top } ?: fail("no ▾ in layer $layer: ${nodes.filter { it.first == layer }.mapNotNull { it.second.text() }}")

    /**
     * The independent judge of `docs/general/window_row.md` § *caller* for a pop-up drawn at [popup], opened by [caller] in [layer].
     * Returns what breaks the rule, empty when nothing does.
     */
    fun judge(nodes: List<Pair<Int, SemanticsNode>>, layer: Int, caller: Rect, popup: Rect, callerNode: SemanticsNode? = null): List<String> {
        val here = nodes.filter { it.first == layer }.map { it.second }
        val cx = (caller.left + caller.right) / 2
        val cy = (caller.top + caller.bottom) / 2
        // Read off the tree where the caller node is known: its row and its list are what it is IN — never a row of
        // another window drawn over the same place. Else off the geometry: the smallest holding the caller.
        val up = callerNode?.let { ancestorsOf(it) }
        val rowNode = (up?.firstOrNull { it.config.getOrNull(ListPartKey) == ListPart.Row }
            ?: here.filter { it.config.getOrNull(ListPartKey) == ListPart.Row && it.boundsInWindow.contains(cx, cy) }.minByOrNull { it.boundsInWindow.area() })
            ?: return listOf("the caller is in no row")
        val listNode = (up?.firstOrNull { it.config.contains(RowListKey) }
            ?: here.filter { it.config.contains(RowListKey) && it.boundsInWindow.contains(cx, cy) }.minByOrNull { it.boundsInWindow.area() })
            ?: return listOf("the caller's row is in no list")
        fun inList(n: SemanticsNode) = if (up == null) n.boundsInWindow.overlaps(listNode.boundsInWindow) else ancestorsOf(n).any { it.id == listNode.id }
        fun inOwnRow(n: SemanticsNode) = if (up == null) rowNode.boundsInWindow.overlaps(n.boundsInWindow) else ancestorsOf(n).any { it.id == rowNode.id }
        val list = listNode.boundsInWindow
        val own = rowNode.boundsInWindow
        // The row as its list shows it: the list's width at the row's height.
        val row = Rect(list.left, minOf(own.top, caller.top), list.right, maxOf(own.bottom, caller.bottom))
        val depth = rowNode.config.getOrNull(RowDepthKey) ?: 0
        val level = here.filter {
            it.config.getOrNull(ListPartKey) == ListPart.Row && it.config.getOrNull(RowDepthKey) == depth && it.id != rowNode.id &&
                inList(it) && !it.boundsInWindow.contains(cx, cy)
        }.map { r -> Rect(maxOf(r.boundsInWindow.left, list.left), maxOf(r.boundsInWindow.top, list.top), minOf(r.boundsInWindow.right, list.right), minOf(r.boundsInWindow.bottom, list.bottom)) }
        // What of the row stands between the caller and each end of it: nothing drawn there, the caller ends the row.
        val inRow = here.filter { (it.text() != null || it.config.contains(SemanticsActions.OnClick)) && inOwnRow(it) && callerNode?.id != it.id && !caller.overlaps(it.boundsInWindow) && !it.boundsInWindow.contains(cx, cy) }
        val endsRight = inRow.none { it.boundsInWindow.left >= caller.right - 1 }
        val endsLeft = inRow.none { it.boundsInWindow.right <= caller.left + 1 }
        val reach = Rect(if (endsLeft) row.left else caller.left, caller.top, if (endsRight) row.right else caller.right, caller.bottom)
        val area = Rect(0f, 0f, width.toFloat(), height.toFloat())
        val wanted = popup.size
        fun gap(a: Float, b: Float, c: Float, d: Float) = maxOf(0f, maxOf(a, c) - minOf(b, d))
        fun key(r: Rect): List<Double> {
            fun ovl(o: Rect): Double {
                val w = minOf(r.right, o.right) - maxOf(r.left, o.left)
                val h = minOf(r.bottom, o.bottom) - maxOf(r.top, o.top)
                return if (w <= 0f || h <= 0f) 0.0 else (w * h).toDouble()
            }
            val dx = gap(r.left, r.right, reach.left, reach.right).toDouble()
            val dy = gap(r.top, r.bottom, reach.top, reach.bottom).toDouble()
            val hidden = level.sumOf(::ovl)
            val corner = (area.right - r.left).toDouble().let { it * it } + (area.bottom - r.top).toDouble().let { it * it }
            return listOf(ovl(row), dx * dx + dy * dy, hidden, if (hidden > 0) -r.left.toDouble() else 0.0, -corner, (wanted.width * wanted.height - r.width * r.height).toDouble())
        }
        val problems = ArrayList<String>()
        // Sticking to its row (2026-12-18: hiding the row is ranked, first): over it, or against one of its sides with the whole
        // of the shorter of the two edges shared — a pixel of rounding is no gap.
        fun across(a0: Float, a1: Float, b0: Float, b1: Float) = a0 >= b0 - 1 && a1 <= b1 + 1 || a0 <= b0 + 1 && a1 >= b1 - 1
        fun near(a: Float, b: Float) = kotlin.math.abs(a - b) <= 1f
        fun sticksTo(r: Rect) = r.overlaps(row) || (near(r.right, row.left) || near(r.left, row.right)) && across(r.top, r.bottom, row.top, row.bottom) ||
            (near(r.bottom, row.top) || near(r.top, row.bottom)) && across(r.left, r.right, row.left, row.right)
        val sticks = sticksTo(popup)
        if (!sticks) problems += "not stuck to its caller's row: popup=$popup row=$row"
        // Every spot sticking to the row — beside it or over it — at a usable size no larger than the one drawn, on a grid
        // of 8 px (and each range's far end): the best of them by the order. The sizes tried: the one drawn, the least
        // usable (240 x 160, a value set here apart from the app's), and what the room off each side of the row leaves.
        val w = wanted.width
        val h = wanted.height
        val minW = minOf(240f, w)
        val minH = minOf(160f, h)
        val widths = listOf(w, minW, row.left - area.left, area.right - row.right).filter { it >= minW - 0.5f && it <= w + 0.5f }.distinct()
        val heights = listOf(h, minH, row.top - area.top, area.bottom - row.bottom).filter { it >= minH - 0.5f && it <= h + 0.5f }.distinct()
        fun steps(lo: Float, hi: Float): List<Float> = if (hi < lo) emptyList() else (generateSequence(lo) { it + 8f }.takeWhile { it < hi } + hi).toList()
        val spots = ArrayList<Rect>()
        for (sw in widths) for (sh in heights) {
            for (x in steps(maxOf(area.left, row.left - sw), minOf(area.right - sw, row.right))) {
                for (y in steps(maxOf(area.top, row.top - sh), minOf(area.bottom - sh, row.bottom))) {
                    val r = Rect(x, y, x + sw, y + sh)
                    if (sticksTo(r)) spots += r
                }
            }
        }
        val order = Comparator<List<Double>> { a, b -> a.zip(b).map { (p, q) -> p.compareTo(q) }.firstOrNull { it != 0 } ?: 0 }
        val best = spots.map(::key).minWithOrNull(order)
        val got = key(popup)
        // The first three terms are what can be seen: hiding its row less; as much and nearer; as near and hiding fewer
        // rows of its level. Tolerances: the rounding of dp to px along the row, a px² of distance.
        val tol = 2.0 * maxOf(row.width, row.height)
        val worse = best != null && (
            got[0] > best[0] + tol ||
                got[0] <= best[0] + tol && best[0] <= got[0] + tol && (got[1] > best[1] + 4.0 ||
                    got[1] <= best[1] + 4.0 && best[1] <= got[1] + 4.0 && got[2] > best[2] + tol)
            )
        if (worse) {
            val bestSpot = spots.minWithOrNull(compareBy(order, ::key))
            problems += "a better spot was free: got row=${got[0]} near=${got[1]} hidden=${got[2]}, best row=${best!![0]} near=${best[1]} hidden=${best[2]} at $bestSpot (popup=$popup row=$row list=$list caller=$caller hides ${level.filter { it.overlaps(popup) }})"
        }
        return problems
    }
}

/** [n]'s ancestors in its semantics tree, the nearest first. */
internal fun ancestorsOf(n: SemanticsNode): List<SemanticsNode> = generateSequence(n.parent) { it.parent }.toList()
