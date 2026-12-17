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
 * **An independent reading of `docs/general.md`, applied to a drawn scene** of [width] x [height]: what it judges is read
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

    /** The ▾ of [layer] standing furthest right in its first row — the bar's. */
    fun arrowIn(nodes: List<Pair<Int, SemanticsNode>>, layer: Int): SemanticsNode =
        nodes.filter { it.first == layer && it.second.text() == "▾" && it.second.config.contains(SemanticsActions.OnClick) }
            .map { it.second }.minByOrNull { it.boundsInWindow.top } ?: fail("no ▾ in layer $layer: ${nodes.filter { it.first == layer }.mapNotNull { it.second.text() }}")

    /**
     * The independent judge of `docs/general.md` § *caller* for a pop-up drawn at [popup], opened by [caller] in [layer].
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
        // The footnote's *"really not enough space outside the caller's row"*: a spot too small to read a pop-up in
        // (under 240 × 160 dp, or the pop-up's own size if smaller) is no space. A reading of a subjective word, the
        // same the placement makes — set here apart, so a change of one is seen by the other.
        val usable = spots.filter { it.width >= minOf(240f, w) - 0.5f && it.height >= minOf(160f, h) - 0.5f }.ifEmpty { spots }
        spots.retainAll(usable.toSet())
        val best = spots.map(::key).minWithOrNull(order)
        val got = key(popup)
        // The first two terms are what can be seen: nearer, or as near and hiding less (2 px of sliding is the brute
        // force's step; a px² of distance, the rounding of dp).
        if (best != null && (got[0] > best[0] + 4.0 || got[0] <= best[0] + 4.0 && best[0] <= got[0] + 4.0 && got[1] > best[1] + 2 * row.height)) {
            val bestSpot = spots.minWithOrNull(compareBy(order, ::key))
            problems += "a better spot was free: got near=${got[0]} hidden=${got[1]}, best near=${best[0]} hidden=${best[1]} at $bestSpot (popup=$popup row=$row list=$list caller=$caller hides ${level.filter { it.overlaps(popup) }})"
        }
        return problems
    }
}

/** [n]'s ancestors in its semantics tree, the nearest first. */
internal fun ancestorsOf(n: SemanticsNode): List<SemanticsNode> = generateSequence(n.parent) { it.parent }.toList()
