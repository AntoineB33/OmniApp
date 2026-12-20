package org.example.project.ui

/**
 * **THE pinned parent row** — the one reading every list of the app makes (the tree's three drawings, the Search window's
 * result list and actions section, the menu's folders). User requirement (`docs/general/window_row.md`, 2026-12-07): *"the parent of
 * the highest row that has its upper bound at or under the upper bound of the scrolling window is frozen at the top in
 * standard row height."* **One row, never a stack of its ancestors.**
 *
 * The row read is the first whose TOP lies at or under [top] — a row the top cuts is not it, however much of it is still
 * shown (a tall row, an open action with its fields, is one row). A row that [holdsRows] (the rows shown beneath an
 * expanded row, drawn inside one item of a lazy list: a task's sub-tree, an element's children) is read as the rows it
 * holds: it is the one read while any of it is still under [top], since one of its rows then starts there.
 *
 * [bandOf] is a row's band in the same coordinates as [top] — null for a row not laid out yet (nothing is pinned on
 * it), and a band wholly above [top] for a row known to be scrolled off above. [band] (one standard row height) is
 * where the frozen copy is drawn; it decides nothing of which row is frozen.
 */
internal fun <R : Any> pinnedParent(
    rows: List<R>,
    top: Float,
    @Suppress("UNUSED_PARAMETER") band: Float,
    bandOf: (R) -> ClosedFloatingPointRange<Float>?,
    parentOf: (R) -> R?,
    holdsRows: (R) -> Boolean = { false },
): R? {
    val first = rows.firstOrNull { row ->
        val b = bandOf(row) ?: return@firstOrNull false
        if (holdsRows(row)) b.endInclusive > top + 0.5f else b.start >= top - 0.5f
    } ?: return null
    val parent = parentOf(first) ?: return null
    // A parent at or under the top would itself be the highest row there: rows come in order, so this only guards a
    // band not laid out as the list says.
    val parentTop = bandOf(parent)?.start ?: return null
    if (parentTop >= top - 0.5f) return null
    return parent
}

/** An item of a lazy list as laid out: its [index], its top [offset] in the viewport and its [size]. */
internal class PinItem(val index: Int, val offset: Int, val size: Int)

/**
 * [pinnedParent] over a LAZY list: each item is a row hanging under the nearest item above of a smaller [depthOf] (null:
 * a list of no nesting). An item that [holdsRows] draws, under its head of one [band], the rows shown beneath it (an
 * expanded task row's sub-tree, an open element's children, a "Children" action's trees), which hang under that head;
 * any other item is ONE row however tall (an open action and its fields). An ancestor scrolled out of the laid-out items
 * is above the top. The pinned item's index, or null.
 */
internal fun pinnedListRow(
    items: List<PinItem>,
    top: Int,
    band: Float,
    depthOf: (Int) -> Int?,
    holdsRows: (Int) -> Boolean,
): Int? {
    class Row(val index: Int, val content: Boolean)
    val byIndex = items.associateBy { it.index }
    val rows = ArrayList<Row>()
    val holding = HashSet<Int>()
    for (item in items) {
        val holds = holdsRows(item.index) && item.size > band + 0.5f
        rows += Row(item.index, content = false)
        if (holds) {
            rows += Row(item.index, content = true)
            holding += item.index
        }
    }
    val above = Float.NEGATIVE_INFINITY..Float.NEGATIVE_INFINITY
    fun bandOf(row: Row): ClosedFloatingPointRange<Float> {
        val item = byIndex[row.index] ?: return above
        val start = item.offset.toFloat()
        // The head of an item holding rows is its first band; any other item is its whole height.
        return when {
            row.content -> (start + band)..(start + item.size)
            row.index in holding -> start..(start + band)
            else -> start..(start + item.size)
        }
    }
    fun parentOf(row: Row): Row? {
        if (row.content) return Row(row.index, content = false)
        val depth = depthOf(row.index) ?: return null
        var i = row.index - 1
        while (i >= 0 && depth > 0) {
            val d = depthOf(i)
            if (d != null && d < depth) return Row(i, content = false)
            i--
        }
        return null
    }
    return pinnedParent(rows, top.toFloat(), band, ::bandOf, ::parentOf, holdsRows = { it.content })?.index
}
