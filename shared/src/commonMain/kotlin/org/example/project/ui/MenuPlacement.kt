package org.example.project.ui

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.composed
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * **Where a menu of [size] opens beside what it is about, [anchor]** (a field, a row, or the point of a right-click),
 * inside [area] (the work area of the screen it opens on) — user rule 2026-10-14: *"The right-click menu is hiding
 * the field, even though there are spaces at the bottom. If there is no space below, it must be at the top, then at
 * the right, then at the left."* The first side, in the order of [sides], the WHOLE menu fits on:
 *  - below: its top on the anchor's bottom, its start on the anchor's start;
 *  - above: its bottom on the anchor's top;
 *  - at the right: its start on the anchor's end, its top on the anchor's top;
 *  - at the left: its end on the anchor's start.
 * Along the side it opens on, it slides to stay on the screen (a field near the right edge has its menu below it,
 * moved left), which never puts it over the anchor.
 *
 * Where no side has room for the whole menu, it goes on the side with the most room for its size (user rule
 * 2026-11-15: *"depending on the available space, then on its size"*), pushed back onto the screen.
 *
 * User rule 2026-11-16: *"When a row makes a window appear, it must never hide the list of rows the caller is in. The
 * positions below and above are only possible when it doesn't hide."* Given the [list] the anchor is a row of (its shown
 * bounds), a side at the left or the right stands off the LIST's edge, at the row's height; below or above, off the
 * list's bottom or top. [area] is the app's window since the same day (*"No window must appear outside the app"*).
 */
internal fun menuSpot(
    anchor: IntRect,
    size: IntSize,
    area: IntRect,
    sides: List<MenuSide> = MenuSide.DEFAULT,
    list: IntRect? = null,
): IntOffset {
    if (list == null) return spotOff({ anchor }, size, area, sides)
    // User rule 2026-11-21: *"Make sure every pop-up window that appears from a caller is stuck to the caller. Here, the
    // caller is the row, so if it is the last row the window can appear on the left, the right or the bottom."* The row as
    // the list SHOWS it ([shownRow]); below only from the last row shown, above only from the first — anywhere else, off
    // the list's bottom or top stood away from the row. Off the row's sides, it stays across the row ([acrossRow]).
    //
    // Same day: *"Sometimes the window appears on the caller. When the caller is a row, the window that appears must hide
    // as little as possible the other rows."* Every spot against the row that holds the pop-up whole is a candidate — at
    // its left or right (hiding no row), below or above it (hiding the rows there, none from the last or the first row) —
    // and the one hiding the least of the list wins, the sides' order breaking ties. Off the list's bottom or top from a
    // row in the middle stood away from it, and no spot at all slid the pop-up back over the row.
    val row = shownRow(anchor, list)
    fun hides(at: IntOffset): Long {
        val w = minOf(at.x + size.width, list.right) - maxOf(at.x, list.left)
        val h = minOf(at.y + size.height, list.bottom) - maxOf(at.y, list.top)
        return if (w <= 0 || h <= 0) 0L else w.toLong() * h
    }
    return spotOff({ row }, size, area, sides, acrossRow = true, pick = { spots -> spots.minByOrNull(::hides) })
}

/** Where a pop-up stands and the size it is shown at ([menuFit]): its own, or less where that keeps rows in view. */
internal data class MenuFit(val at: IntOffset, val size: IntSize)

/**
 * The least a pop-up is shrunk to rather than hide a row or leave its caller ([menuFit]), in screen units: smaller, it
 * would show too little to be used, and it covers rows at its own size instead.
 */
internal const val POPUP_MIN_WIDTH = 240
internal const val POPUP_MIN_HEIGHT = 160

/**
 * User rule 2026-11-21: *"Make sure the pop-up window is stuck to the caller (a row or a button). Its position and sizes
 * must be adjusted for the best. It must avoid as much as possible to hide the rows in the same section as the caller,
 * even if it means reducing the size of the pop-up window. It must prioritize appearing to the left and to the top."*
 * **Where a pop-up stands, and at what size** — a right-click's menu too since 2026-11-27, its caller the point or the
 * layout it was opened on, its [sides] its own — in this order:
 *  1. [menuSpot]'s spot, where it holds the pop-up WHOLE, stuck to its caller and hiding no row of its [list];
 *  2. else the pop-up made smaller, on a side of its caller where it hides no row: at the left or the right of the row
 *     as the list shows it, above the first row, below the last; of a field or a button, any side. The spot keeping the
 *     most of it wins, [sides]' order (left and top first) breaking ties. Never below [POPUP_MIN_WIDTH] x
 *     [POPUP_MIN_HEIGHT] (or its own size, when smaller). Beside its caller it reaches up first, above or below it left;
 *  3. else [menuSpot]'s spot at its own size, where it is stuck to its caller: the one hiding the fewest rows;
 *  4. else made smaller on a side of its caller over the fewest rows — above or below a row in the middle included —
 *     never under the least size; 5. else as large as a side of its caller holds it.
 * User rule 2026-11-27: *"Make sure the window appears only stuck to the caller. Make sure of that in the whole app."* — it
 * never leaves its caller: the last resort used to be [menuSpot]'s fallback, pushed back onto the screen off its caller.
 * Only a caller with no room on any side at all (it fills the app) leaves it there.
 */
internal fun menuFit(
    anchor: IntRect,
    size: IntSize,
    area: IntRect,
    sides: List<MenuSide> = MenuSide.POPUP,
    list: IntRect? = null,
): MenuFit {
    val spot = menuSpot(anchor, size, area, sides, list)
    val caller = if (list == null) anchor else shownRow(anchor, list)
    fun rect(at: IntOffset, s: IntSize) = IntRect(at.x, at.y, at.x + s.width, at.y + s.height)
    fun inArea(r: IntRect) = r.left >= area.left && r.top >= area.top && r.right <= area.right && r.bottom <= area.bottom
    fun hidesNone(r: IntRect) = list == null || !r.overlaps(list)
    fun hidden(r: IntRect): Long {
        if (list == null) return 0L
        val w = minOf(r.right, list.right) - maxOf(r.left, list.left)
        val h = minOf(r.bottom, list.bottom) - maxOf(r.top, list.top)
        return if (w <= 0 || h <= 0) 0L else w.toLong() * h
    }
    val shown = rect(spot, size)
    val stuckWhole = inArea(shown) && !shown.overlaps(caller) && stuckTo(shown, anchor, list)
    if (stuckWhole && hidesNone(shown)) return MenuFit(spot, size)
    // Above or below a row only from the first or the last: elsewhere the rows between would be hidden, or the pop-up
    // would stand away from its row.
    val first = list == null || caller.top <= list.top + 1
    val last = list == null || caller.bottom >= list.bottom - 1
    val minW = minOf(size.width, POPUP_MIN_WIDTH)
    val minH = minOf(size.height, POPUP_MIN_HEIGHT)
    // Along a side, inside the room and across the caller (its start at or before the caller's, its end at or after).
    fun along(preferred: Int, lo: Int, hi: Int, length: Int, callerStart: Int, callerEnd: Int): Int =
        preferred.coerceIn(lo, maxOf(lo, hi - length))
            .coerceIn(minOf(callerEnd - length, callerStart), maxOf(callerEnd - length, callerStart))
    // The pop-up shrunk against each side of its caller, at least [least]: hiding no row, or ([overRows]) any.
    fun shrunk(overRows: Boolean, least: IntSize): List<MenuFit> = sides.distinct().mapNotNull { side ->
        val left = side == MenuSide.Left || side == MenuSide.LeftTop
        val horizontal = left || side == MenuSide.Right || side == MenuSide.RightTop
        val above = side == MenuSide.Above || side == MenuSide.AboveEnd
        if (!overRows && !horizontal && (if (above) !first else !last)) return@mapNotNull null
        val w = minOf(size.width, if (!horizontal) area.width else if (left) caller.left - area.left else area.right - caller.right)
        val h = minOf(size.height, if (horizontal) area.height else if (above) caller.top - area.top else area.bottom - caller.bottom)
        if (w < least.width || h < least.height || w <= 0 || h <= 0) return@mapNotNull null
        val at =
            if (horizontal) {
                IntOffset(if (left) caller.left - w else caller.right, along(caller.bottom - h, area.top, area.bottom, h, caller.top, caller.bottom))
            } else {
                IntOffset(along(caller.right - w, area.left, area.right, w, caller.left, caller.right), if (above) caller.top - h else caller.bottom)
            }
        val r = rect(at, IntSize(w, h))
        if (inArea(r) && !r.overlaps(caller) && (overRows || hidesNone(r))) MenuFit(at, IntSize(w, h)) else null
    }
    fun MenuFit.area() = size.width.toLong() * size.height
    // The most of the pop-up kept; the sides' order breaks ties (maxBy keeps the first of equals).
    shrunk(overRows = false, IntSize(minW, minH)).maxByOrNull { it.area() }?.let { return it }
    if (stuckWhole) return MenuFit(spot, size)
    shrunk(overRows = true, IntSize(minW, minH))
        .minWithOrNull(compareBy<MenuFit> { hidden(rect(it.at, it.size)) }.thenByDescending { it.area() })
        ?.let { return it }
    shrunk(overRows = true, IntSize(1, 1)).maxByOrNull { it.area() }?.let { return it }
    return MenuFit(spot, size)
}

/**
 * Anomaly 2026-12-17 (*"left-side menu > down arrow > down arrow … a pop-up window almost completely overlapping the
 * search configuration of the left-side menu, even though there is enough space on the right and the down arrow is on
 * the right end of the row"*): **the caller as near a spot is measured from** (`docs/general.md` § *caller*, *"as close
 * as possible to the caller"*). A caller that ENDS its row — nothing of the row between it and the row's end, within
 * [ROW_END_TOLERANCE_PX] — reaches the [row] as its list shows it on that side: the list's own margin is no distance a
 * pop-up off that end of the row could close. Measured to the caller alone, a ▾ ending its bar stood 10 px from the spot
 * at the row's right and 0 px from the spot below the bar, which took the window's rows.
 */
internal fun reachOf(anchor: IntRect, row: IntRect, rows: List<LeveledRow>): IntRect {
    val own = ownRowOf(anchor, rows)?.rect ?: return anchor
    fun ends(a: Int, b: Int) = kotlin.math.abs(a - b) <= ROW_END_TOLERANCE_PX
    return IntRect(
        left = if (ends(anchor.left, own.left)) minOf(anchor.left, row.left) else anchor.left,
        top = if (ends(anchor.top, own.top)) minOf(anchor.top, row.top) else anchor.top,
        right = if (ends(anchor.right, own.right)) maxOf(anchor.right, row.right) else anchor.right,
        bottom = if (ends(anchor.bottom, own.bottom)) maxOf(anchor.bottom, row.bottom) else anchor.bottom,
    )
}

/** How far a caller may stand off its row's end and still end it ([reachOf]): the rounding of dp to the screen's units. */
internal const val ROW_END_TOLERANCE_PX = 2

/** A row of a caller's list as it is shown ([CallerRows]): its bounds and its level (0 at the top, 1 under an open row…). */
internal data class LeveledRow(val rect: IntRect, val depth: Int)

/**
 * `docs/general.md` § *caller*: **the row of the caller** — of the [rows] its [list] shows, the smallest holding the
 * caller's middle, at the list's width (a row is laid wider than the list that shows it, [shownRow]) and never shorter
 * than the caller; the caller's own height across the list where no row is known; the caller itself outside a list.
 */
internal fun callerRowOf(anchor: IntRect, list: IntRect?, rows: List<LeveledRow> = emptyList()): IntRect {
    if (list == null) return anchor
    val own = ownRowOf(anchor, rows) ?: return shownRow(anchor, list)
    return IntRect(list.left, minOf(own.rect.top, anchor.top), list.right, maxOf(own.rect.bottom, anchor.bottom))
}

private fun ownRowOf(anchor: IntRect, rows: List<LeveledRow>): LeveledRow? {
    val cx = (anchor.left + anchor.right) / 2
    val cy = (anchor.top + anchor.bottom) / 2
    return rows
        .filter { cx >= it.rect.left && cx <= it.rect.right && cy >= it.rect.top && cy <= it.rect.bottom }
        .minByOrNull { it.rect.width.toLong() * it.rect.height }
}

/**
 * `docs/general.md` § *caller*: **the rows at the caller's level** — the rows of [rows] as deep as the row holding the
 * point ([anchor]'s middle), cut to the [list] that shows them, that row itself only where [withOwn] (a pop-up that may
 * overlap it); the whole [list] where the caller's row is not known.
 */
private fun levelRows(anchor: IntRect, list: IntRect?, rows: List<LeveledRow>, withOwn: Boolean): List<IntRect> {
    if (list == null) return emptyList()
    val own = ownRowOf(anchor, rows) ?: return listOf(list)
    return rows.filter { (withOwn || it !== own) && it.depth == own.depth }.mapNotNull { r ->
        val top = maxOf(r.rect.top, list.top)
        val bottom = minOf(r.rect.bottom, list.bottom)
        val left = maxOf(r.rect.left, list.left)
        val right = minOf(r.rect.right, list.right)
        if (bottom > top && right > left) IntRect(left, top, right, bottom) else null
    }
}

private fun hiddenOf(r: IntRect, others: List<IntRect>): Long = others.sumOf { o ->
    val w = minOf(r.right, o.right) - maxOf(r.left, o.left)
    val h = minOf(r.bottom, o.bottom) - maxOf(r.top, o.top)
    if (w <= 0 || h <= 0) 0L else w.toLong() * h
}

/** A spot a pop-up may take and what `docs/general.md` § *caller* weighs it by, in its order ([byGeneralMd]). */
private data class Spot(val fit: MenuFit, val near: Long, val hidden: Long, val rightward: Int, val farFromCorner: Long, val lost: Long)

private fun spot(at: IntOffset, s: IntSize, wanted: IntSize, caller: IntRect, area: IntRect, others: List<IntRect>): Spot {
    fun gap(a: Int, b: Int, c: Int, d: Int): Long = maxOf(0, maxOf(a, c) - minOf(b, d)).toLong()
    val r = IntRect(at.x, at.y, at.x + s.width, at.y + s.height)
    val dx = gap(r.left, r.right, caller.left, caller.right)
    val dy = gap(r.top, r.bottom, caller.top, caller.bottom)
    val cx = (area.right - r.right).toLong()
    val cy = (area.bottom - r.bottom).toLong()
    val hidden = hiddenOf(r, others)
    // Hiding rows, it hides them on the right: slid right first. Hiding none, nothing pulls it right.
    return Spot(
        MenuFit(at, s), dx * dx + dy * dy, hidden, if (hidden > 0) -at.x else 0, cx * cx + cy * cy,
        wanted.width.toLong() * wanted.height - s.width.toLong() * s.height,
    )
}

/** `docs/general.md` § *caller*'s order: nearest the caller, the fewest rows of its level hidden (on the right), up and left, the least smaller. */
private val byGeneralMd: Comparator<Spot> =
    compareBy<Spot> { it.near }.thenBy { it.hidden }.thenBy { it.rightward }.thenByDescending { it.farFromCorner }.thenBy { it.lost }

/** Whether [s] is a size a pop-up wanting [size] can still be used at ([POPUP_MIN_WIDTH] x [POPUP_MIN_HEIGHT], or its own). */
private fun usable(s: IntSize, size: IntSize): Boolean =
    s.width >= minOf(size.width, POPUP_MIN_WIDTH) && s.height >= minOf(size.height, POPUP_MIN_HEIGHT)

/**
 * The spots against the four sides of [against] — touching it, never over it, as large as the room on that side lets the
 * pop-up be (never larger than [size]), across the [caller] along that side where it can.
 */
private fun spotsAround(against: IntRect, caller: IntRect, size: IntSize, area: IntRect, others: List<IntRect>): List<Spot> {
    // Along an axis: the starts of a span of [length] that touches [rs, re), stays in the room [lo, hi), and covers the
    // caller [cs, ce) where it can (else lies inside it) — the least and the greatest.
    fun along(length: Int, cs: Int, ce: Int, rs: Int, re: Int, lo: Int, hi: Int): IntRange? {
        val roomLo = maxOf(lo, rs - length + 1)
        val roomHi = minOf(hi - length, re - 1)
        if (roomLo > roomHi) return null
        val acrossLo = minOf(ce - length, cs)
        val acrossHi = maxOf(ce - length, cs)
        return when {
            acrossHi < roomLo -> roomLo..roomLo
            acrossLo > roomHi -> roomHi..roomHi
            else -> maxOf(acrossLo, roomLo)..minOf(acrossHi, roomHi)
        }
    }
    return listOf(MenuSide.Left, MenuSide.Above, MenuSide.Right, MenuSide.Below).flatMap { side ->
        val horizontal = side == MenuSide.Left || side == MenuSide.Right
        val w = minOf(size.width, when (side) {
            MenuSide.Left -> against.left - area.left
            MenuSide.Right -> area.right - against.right
            else -> area.width
        })
        val h = minOf(size.height, when (side) {
            MenuSide.Above -> against.top - area.top
            MenuSide.Below -> area.bottom - against.bottom
            else -> area.height
        })
        if (w <= 0 || h <= 0) return@flatMap emptyList()
        val ats: List<IntOffset> = if (horizontal) {
            val ys = along(h, caller.top, caller.bottom, against.top, against.bottom, area.top, area.bottom) ?: return@flatMap emptyList()
            val x = if (side == MenuSide.Left) against.left - w else against.right
            listOf(IntOffset(x, ys.first), IntOffset(x, ys.last)).distinct()
        } else {
            val xs = along(w, caller.left, caller.right, against.left, against.right, area.left, area.right) ?: return@flatMap emptyList()
            val y = if (side == MenuSide.Above) against.top - h else against.bottom
            // What it hides changes with its slide only at its two ends (each row's overlap is concave in it).
            listOf(IntOffset(xs.first, y), IntOffset(xs.last, y)).distinct()
        }
        ats.map { spot(it, IntSize(w, h), size, caller, area, others) }
    }
}

/**
 * User rule 2026-12-16 (`docs/general.md` § *caller*): *"When a caller opens a pop-up window, the pop-up window must be
 * sticking to the row of the caller without overlapping it, but, in this order of priority: as close as possible to the
 * caller, hiding as little as possible the rows at the same level as the caller's row in the same rows list, and if it
 * hides them, it must hide as much as possible on the right, as far away as possible from the bottom right, where the
 * pop-up window has to reduce its size as little as possible. […] It is also ignored if there is really not enough space
 * outside the caller's row."* **Where a pop-up a button or a field opens stands, and at what size** (a right-click's:
 * [pointFit]).
 *
 * The row of the caller is [callerRowOf]. The pop-up stands against one of the row's four sides, touching it and never
 * over it, as large as the room on that side lets it be (made smaller only where the room makes it); along a side it
 * covers the caller where it can. Of the spots where it can still be used ([usable]), by [byGeneralMd]: nearest the
 * caller, the fewest rows of its level hidden ([levelRows]) and those on the right, its bottom-right corner furthest from
 * the room's, the least made smaller. **Really not enough space outside the row** — no spot there it can be used in —
 * it may overlap the row: against the caller itself, its own row counted among those it hides; at a point at last.
 */
internal fun popupFit(
    anchor: IntRect,
    size: IntSize,
    area: IntRect,
    list: IntRect? = null,
    rows: List<LeveledRow> = emptyList(),
): MenuFit {
    val row = callerRowOf(anchor, list, rows)
    spotsAround(row, reachOf(anchor, row, rows), size, area, levelRows(anchor, list, rows, withOwn = false))
        .filter { usable(it.fit.size, size) }.minWithOrNull(byGeneralMd)?.let { return it.fit }
    val around = spotsAround(anchor, anchor, size, area, levelRows(anchor, list, rows, withOwn = true))
    (around.filter { usable(it.fit.size, size) }.ifEmpty { around }).minWithOrNull(byGeneralMd)?.let { return it.fit }
    val middle = IntOffset((anchor.left + anchor.right) / 2, (anchor.top + anchor.bottom) / 2)
    return pointFit(middle, size, area, list, rows)
}

/**
 * User rule 2026-12-16 (`docs/general.md` § *caller*): *"In the case of the caller being a mathematical point
 * (right-click), then the rule to not make the pop-up window overlap with the row of the caller is ignored."* **Where a
 * right-click's menu stands**: on the [point], a corner of it there — or, at its own size, slid along the room with the
 * point still on it — over the row it was opened in if it must. Every such spot touches the point; of them, by
 * [byGeneralMd]: the fewest rows of the point's level hidden, that row included ([levelRows]), and those on the right; its
 * bottom-right corner furthest from the room's; the least made smaller.
 */
internal fun pointFit(point: IntOffset, size: IntSize, area: IntRect, list: IntRect? = null, rows: List<LeveledRow> = emptyList()): MenuFit {
    val caller = IntRect(point.x, point.y, point.x, point.y)
    val others = levelRows(caller, list, rows, withOwn = true)
    val spots = ArrayList<Spot>()
    for (right in listOf(false, true)) for (down in listOf(false, true)) {
        val w = minOf(size.width, if (right) area.right - point.x else point.x - area.left)
        val h = minOf(size.height, if (down) area.bottom - point.y else point.y - area.top)
        if (w <= 0 || h <= 0) continue
        spots += spot(IntOffset(if (right) point.x else point.x - w, if (down) point.y else point.y - h), IntSize(w, h), size, caller, area, others)
    }
    // At its own size, the point on it, slid inside the room: the two ends of each axis.
    val xLo = maxOf(area.left, point.x - size.width)
    val xHi = minOf(area.right - size.width, point.x)
    val yLo = maxOf(area.top, point.y - size.height)
    val yHi = minOf(area.bottom - size.height, point.y)
    if (xLo <= xHi && yLo <= yHi) {
        for (x in listOf(xLo, xHi).distinct()) for (y in listOf(yLo, yHi).distinct()) spots += spot(IntOffset(x, y), size, size, caller, area, others)
    }
    // Anomaly 2026-12-17: as a caller's pop-up ([popupFit]), only where it can still be used ([usable]) — the size comes last
    // in the order, yet a corner a few rows tall hid fewer rows than the whole menu and took it, its entries out of view.
    return (spots.filter { usable(it.fit.size, size) }.ifEmpty { spots }).minWithOrNull(byGeneralMd)?.fit
        ?: MenuFit(IntOffset(point.x.coerceIn(area.left, maxOf(area.left, area.right - 1)), point.y.coerceIn(area.top, maxOf(area.top, area.bottom - 1))), IntSize(minOf(size.width, maxOf(1, area.width)), minOf(size.height, maxOf(1, area.height))))
}

/**
 * `docs/general.md` § *caller*: **the rows a list shows**, each with its level, written by the rows as they are laid out
 * ([callerRow]) and read by a pop-up its caller opens ([popupFit]) — in the window's pixels, as [LocalCallerList]. Only
 * the rows laid out are in it (a lazy list's visible ones): what a pop-up can hide.
 */
class CallerRows(
    /**
     * The rows of the list this one lies in, in the same window (anomaly 2026-12-17): a ▾ window's tree column is a part
     * of that window's list — its rows are the rows the ▾ in the window's bar would hide. Each row put here is put there.
     */
    private val within: CallerRows? = null,
) {
    private val rows = LinkedHashMap<Any, Pair<androidx.compose.ui.geometry.Rect, Int>>()
    internal fun put(key: Any, bounds: androidx.compose.ui.geometry.Rect, depth: Int) { rows[key] = bounds to depth; within?.put(key, bounds, depth) }
    internal fun remove(key: Any) { rows.remove(key); within?.remove(key) }
    /** The rows shown, each turned by [toInt] into the pixels its reader places in. */
    internal fun shown(toInt: (androidx.compose.ui.geometry.Rect) -> IntRect): List<LeveledRow> =
        rows.values.filter { it.first.width > 0f && it.first.height > 0f }.map { (r, d) -> LeveledRow(toInt(r), d) }
}

/** The rows of the list a caller stands in ([CallerRows]), given with [LocalCallerList]; null outside one. */
val LocalCallerRows = androidx.compose.runtime.compositionLocalOf<CallerRows?> { null }

/**
 * `docs/general.md` § *UI components*: **a row of a list, the one marker of one** (anomaly 2026-12-17). A row is what
 * "everything is in rows" checks ([ListPart.Row], [RowDepthKey]) AND what a pop-up its callers open sticks to and hides
 * the least of ([CallerRows]) — two markers before, set on different rows, so a lateral-menu item and a row with a drop
 * cross were rows to one rule and not to the other. A row drawn in no list ([LocalCallerRows]) is told to [UiContract].
 */
internal fun androidx.compose.ui.Modifier.callerRow(depth: Int): androidx.compose.ui.Modifier = composed {
    val marked = androidx.compose.ui.Modifier.semantics { this[ListPartKey] = ListPart.Row; this[RowDepthKey] = depth }
    val registry = LocalCallerRows.current
    if (registry == null) {
        androidx.compose.runtime.SideEffect { UiContract.report("a row drawn in no list of rows") }
        return@composed marked
    }
    val key = androidx.compose.runtime.remember { Any() }
    androidx.compose.runtime.DisposableEffect(registry, key) { onDispose { registry.remove(key) } }
    marked.onGloballyPositioned { registry.put(key, it.boundsInWindow(), depth) }
}

/** The level of a row ([callerRow]), for a check of a scene to read: 0 at the top of its list, 1 under an open row… */
val RowDepthKey: androidx.compose.ui.semantics.SemanticsPropertyKey<Int> = androidx.compose.ui.semantics.SemanticsPropertyKey("RowDepth")

/** A list of rows ([callerList]), for a check of a scene to read. */
val RowListKey: androidx.compose.ui.semantics.SemanticsPropertyKey<Unit> = androidx.compose.ui.semantics.SemanticsPropertyKey("RowList")

/**
 * `docs/general.md` § *UI components*: **a list of rows** — its shown bounds ([LocalCallerList]) and its rows
 * ([LocalCallerRows]) — given to what it holds by [ProvideCallerList], its bounds read off the layout [callerList] is set on.
 */
class CallerList {
    internal val rows = CallerRows()
    internal var bounds: androidx.compose.ui.geometry.Rect? = null
}

@androidx.compose.runtime.Composable
internal fun rememberCallerList(): CallerList = androidx.compose.runtime.remember { CallerList() }

/** The layout whose bounds are [list]'s ([CallerList]). */
internal fun androidx.compose.ui.Modifier.callerList(list: CallerList): androidx.compose.ui.Modifier =
    semantics { this[RowListKey] = Unit }.onGloballyPositioned { list.bounds = it.boundsInWindow() }

/** [content] stands in [list]: its rows register there ([callerRow]), its callers' pop-ups read it ([popupFit]). */
@androidx.compose.runtime.Composable
internal fun ProvideCallerList(list: CallerList, content: @androidx.compose.runtime.Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalCallerList provides { list.bounds },
        LocalCallerRows provides list.rows,
        content = content,
    )
}

/**
 * User rule 2026-11-21: **the row a pop-up hangs from, as its [list] shows it** — the list's width at the row's height. A
 * row may be laid out wider than the list that shows it (a menu's rows are, their end out of view): its sides are the
 * list's edges, never the row's own far end.
 */
internal fun shownRow(anchor: IntRect, list: IntRect): IntRect = IntRect(list.left, anchor.top, list.right, anchor.bottom)


private fun spotOff(
    anchorOf: (MenuSide) -> IntRect,
    size: IntSize,
    area: IntRect,
    sides: List<MenuSide>,
    /**
     * A row's pop-up (user rule 2026-11-21): sliding along the side it stands on, it never leaves the row — at its left or
     * right it keeps the row's height within its own, below or above the row's width within its own ([acrossRow]).
     */
    acrossRow: Boolean = false,
    /** Which of the spots that hold it whole, in the order of [sides], it takes: the first by default. */
    pick: (List<IntOffset>) -> IntOffset? = { it.firstOrNull() },
): IntOffset {
    fun slideX(x: Int): Int {
        val slid = x.coerceIn(area.left, maxOf(area.left, area.right - size.width))
        if (!acrossRow) return slid
        val row = anchorOf(MenuSide.Left)
        // Its left at or before the row's, its right at or after the row's (one narrower than the row: inside it).
        return slid.coerceIn(minOf(row.right - size.width, row.left), maxOf(row.right - size.width, row.left))
    }
    fun slideY(y: Int): Int {
        val slid = y.coerceIn(area.top, maxOf(area.top, area.bottom - size.height))
        if (!acrossRow) return slid
        val row = anchorOf(MenuSide.Left)
        // Its top at or above the row's, its bottom at or below the row's (one that is not as tall as the row: inside it).
        val lo = minOf(row.bottom - size.height, row.top)
        val hi = maxOf(row.bottom - size.height, row.top)
        return slid.coerceIn(lo, hi)
    }
    // User rule 2026-11-21: *"It must prioritize appearing to the left and to the top"* (a picture-in-picture video in the
    // screen's bottom right corner): a row's pop-up beside its row reaches up from it, its bottom on the row's bottom,
    // sliding down only where the top of the room stops it.
    fun sideTop(anchor: IntRect): Int = if (acrossRow) anchor.bottom - size.height else anchor.top
    fun whole(x: Int, y: Int): IntOffset? =
        if (x >= area.left && y >= area.top && x + size.width <= area.right && y + size.height <= area.bottom) IntOffset(x, y) else null
    fun on(side: MenuSide): IntOffset? {
        val anchor = anchorOf(side)
        return when (side) {
            MenuSide.Below -> if (anchor.bottom + size.height <= area.bottom) IntOffset(slideX(anchor.left), maxOf(anchor.bottom, area.top)) else null
            MenuSide.Above -> if (anchor.top - size.height >= area.top) IntOffset(slideX(anchor.left), minOf(anchor.top - size.height, area.bottom - size.height)) else null
            MenuSide.Right -> if (anchor.right + size.width <= area.right) IntOffset(maxOf(anchor.right, area.left), slideY(sideTop(anchor))) else null
            MenuSide.Left -> if (anchor.left - size.width >= area.left) IntOffset(minOf(anchor.left - size.width, area.right - size.width), slideY(sideTop(anchor))) else null
            // A pop-up's four spots hold it whole where they stand, unslid — sliding is only the fallback below.
            MenuSide.LeftTop -> whole(anchor.left - size.width, anchor.top)
            MenuSide.AboveEnd -> whole(anchor.right - size.width, anchor.top - size.height)
            MenuSide.BelowEnd -> whole(anchor.right - size.width, anchor.bottom)
            MenuSide.RightTop -> whole(anchor.right, anchor.top)
        }
    }
    pick(sides.mapNotNull(::on))?.let { return it }
    // No side holds it whole: the side with the most room for its size, the menu pushed back onto the screen.
    // A pop-up's side is weighed on both axes: the room off the anchor for its depth, and the screen along the side for
    // its length (it may slide along that side, never off the anchor).
    fun fit(room: Int, need: Int) = minOf(1f, room.toFloat() / need.coerceAtLeast(1))
    val room = sides.maxByOrNull { side ->
        val anchor = anchorOf(side)
        when (side) {
            MenuSide.Below -> (area.bottom - anchor.bottom).toFloat() / size.height.coerceAtLeast(1)
            MenuSide.Above -> (anchor.top - area.top).toFloat() / size.height.coerceAtLeast(1)
            MenuSide.Right -> (area.right - anchor.right).toFloat() / size.width.coerceAtLeast(1)
            MenuSide.Left -> (anchor.left - area.left).toFloat() / size.width.coerceAtLeast(1)
            MenuSide.BelowEnd -> fit(area.bottom - anchor.bottom, size.height) * fit(area.width, size.width)
            MenuSide.AboveEnd -> fit(anchor.top - area.top, size.height) * fit(area.width, size.width)
            MenuSide.RightTop -> fit(area.right - anchor.right, size.width) * fit(area.height, size.height)
            MenuSide.LeftTop -> fit(anchor.left - area.left, size.width) * fit(area.height, size.height)
        }
    } ?: MenuSide.Below
    val anchor = anchorOf(room)
    // Along the side it slides as little as it must from its spot: the anchor at the top of a vertical side, at the
    // right end of a horizontal one.
    return when (room) {
        MenuSide.Below -> IntOffset(slideX(anchor.left), slideY(anchor.bottom))
        MenuSide.Above -> IntOffset(slideX(anchor.left), slideY(anchor.top - size.height))
        MenuSide.Right -> IntOffset(slideX(anchor.right), slideY(anchor.top))
        MenuSide.Left -> IntOffset(slideX(anchor.left - size.width), slideY(anchor.top))
        MenuSide.BelowEnd -> IntOffset(slideX(anchor.right - size.width), slideY(anchor.bottom))
        MenuSide.AboveEnd -> IntOffset(slideX(anchor.right - size.width), slideY(anchor.top - size.height))
        MenuSide.RightTop -> IntOffset(slideX(anchor.right), slideY(anchor.top))
        MenuSide.LeftTop -> IntOffset(slideX(anchor.left - size.width), slideY(anchor.top))
    }
}

/**
 * Anomaly 2026-11-11: **an open menu whose content changes size stays where it is** while it still fits on the screen
 * ([area]) and stays off its [anchor]. Placed again, a menu pushed up to fit slid back down as a search typed in it
 * shrank its list: the field left the pointer, which was then over nothing, and the configurations tree vanished
 * ([MenuHoverTracker]). Where it no longer fits, or would cover its anchor, it is placed again ([menuSpot]).
 */
internal fun keepsSpot(
    current: IntOffset,
    size: IntSize,
    anchor: IntRect,
    area: IntRect,
    list: IntRect? = null,
    /** User rule 2026-11-19: a pop-up (not a right-click's menu) stays only where it still touches its caller ([stuckTo]). */
    stuck: Boolean = false,
): Boolean {
    val at = IntRect(current.x, current.y, current.x + size.width, current.y + size.height)
    val onScreen = at.left >= area.left && at.top >= area.top && at.right <= area.right && at.bottom <= area.bottom
    // A row's pop-up (user rule 2026-11-21): never on the row as the list shows it — over other rows only where [menuSpot]
    // found no spot that hides fewer, which a pop-up stuck to the row keeps.
    val caller = if (list == null) anchor else shownRow(anchor, list)
    return onScreen && !at.overlaps(caller) && (!stuck || stuckTo(at, anchor, list))
}

/**
 * Anomaly 2026-11-19 (*"sometimes I click on the down arrow, hovers over the newly open window which rapidly closes"*): **a
 * pop-up whose size changed, put back against its caller by the edge that touched it** — the edge the pointer crosses
 * coming from the caller — the rest of it growing or shrinking away. Placed afresh ([menuSpot]) it could move from under the
 * pointer, and a hover pop-up the pointer has left closes ([MenuHoverTracker]). [current] is where it stands, [size] its new
 * size. Null where that spot does not hold it (off the screen, over its caller or its list): it is then placed afresh.
 */
internal fun reStuck(current: IntOffset, size: IntSize, anchor: IntRect, area: IntRect, list: IntRect? = null): IntOffset? {
    val row = list?.let { shownRow(anchor, it) } ?: anchor
    val at =
        when {
            // At its caller's left: its right edge back on the caller's left edge.
            current.x < row.left && current.y < row.bottom && current.y + size.height > row.top -> IntOffset(row.left - size.width, current.y)
            // Above it: its bottom edge back on the caller's top edge.
            current.y < row.top -> IntOffset(current.x, row.top - size.height)
            // At its right, or below: the touching edge (its left, its top) has not moved.
            else -> current
        }
    return at.takeIf { keepsSpot(it, size, anchor, area, list, stuck = true) }
}

/**
 * Anomaly 2026-11-27 (*"I click on one check box and the window moves. The window must not move, even if the caller
 * doesn't stick anymore to the new window, which must be verified only when the window opens."*): **the size an open
 * pop-up is shown at once it has opened** — where it stands, [at], never moved: the [size] its content wants, cut only
 * where it would leave the app's [area] from there (never below one pixel). Where it stands it stays, stuck to its caller
 * or not: whether it is stuck was settled as it opened ([menuFit]).
 */
internal fun keptInPlace(at: IntOffset, size: IntSize, area: IntRect): IntSize =
    IntSize(
        minOf(size.width, area.right - at.x).coerceAtLeast(minOf(size.width, 1)),
        minOf(size.height, area.bottom - at.y).coerceAtLeast(minOf(size.height, 1)),
    )

/** A side of its anchor a menu opens on ([menuSpot]), tried in the order a menu is given. */
enum class MenuSide {
    Below, Above, Right, Left,

    /**
     * A pop-up's four spots (user rule 2026-11-15, [POPUP]): named by the pop-up's side stuck to the anchor and where on
     * that side the anchor is. Each holds the pop-up whole where it stands or not at all — no slide before the fallback.
     */
    LeftTop, AboveEnd, BelowEnd, RightTop;

    companion object {
        /** Every menu's (user rule 2026-10-14): below, then above, then at the right, then at the left. */
        val DEFAULT: List<MenuSide> = listOf(Below, Above, Right, Left)

        /**
         * User rule 2026-11-04, the configurations tree's: a category's children open at its left, else at its right, else
         * below, else above — over its grandparents' pop-ups if that is where there is room. User rule 2026-11-21: *"It must
         * prioritize appearing to the left and to the top"* — at its left, else above, else at its right, else below (a row's
         * pop-up still takes the spot hiding the fewest rows first, [menuFit]).
         */
        val SUBMENU: List<MenuSide> = listOf(Left, Above, Right, Below)

        /**
         * User rule 2026-11-15 (second of the day), a pop-up opened from a field or a button (a click, a hover, a key —
         * not a right-click): *"First it checks if there is enough space when choosing the right side to the top, then
         * bottom side to the right, then top side to the right, then left side to the top."* The pop-up's right side
         * on the anchor, the anchor at its top (at the anchor's left, hanging down); its bottom side, the anchor at its
         * right end (above, reaching left); its top side, the same (below, reaching left); its left side, the anchor at
         * its top (at the anchor's right). Supersedes *"left then bottom then top then right"* of the same day. Where
         * none holds it whole, the side with the most room on both axes, slid along it. A right-click's menu keeps
         * [DEFAULT]; a call site that names its sides ([SUBMENU]) keeps them.
         */
        val POPUP: List<MenuSide> = listOf(LeftTop, AboveEnd, BelowEnd, RightTop)
    }
}

/**
 * The sides the menus opened inside it try ([MenuSide]), read by the desktop's menus as they open; where a platform
 * draws material's menu, material places it. A menu's own content is given back the default.
 */
val LocalMenuSides = androidx.compose.runtime.compositionLocalOf { MenuSide.DEFAULT }

/**
 * User rule 2026-11-16: **the list of rows a pop-up's caller stands in**, in the window's pixels as shown (cut where its
 * section cuts it) — what a pop-up opened from a row must not hide ([menuSpot]'s `list`). Given by a list (a Search
 * window's result list, a column of the configurations tree); null outside one.
 */
val LocalCallerList = androidx.compose.runtime.compositionLocalOf<(() -> androidx.compose.ui.geometry.Rect?)?> { null }

/**
 * User rule 2026-11-19: *"Make sure every window that appears by hovering over something, the caller, is always stuck to the
 * caller."* **Whether a pop-up at [at] still touches what it hangs from**: one of its sides on one of [anchor]'s — a row of a
 * [list]: of the row as the list shows it ([shownRow], user rule 2026-11-21) — the two overlapping along that side. A pixel of
 * rounding is no gap.
 */
internal fun stuckTo(at: IntRect, anchor: IntRect, list: IntRect? = null): Boolean {
    fun near(a: Int, b: Int) = kotlin.math.abs(a - b) <= 1
    fun touches(r: IntRect): Boolean {
        val acrossY = at.top < r.bottom && r.top < at.bottom || (r.height == 0 && at.top <= r.top && r.top <= at.bottom)
        val acrossX = at.left < r.right && r.left < at.right || (r.width == 0 && at.left <= r.left && r.left <= at.right)
        return (acrossY && (near(at.right, r.left) || near(at.left, r.right))) || (acrossX && (near(at.bottom, r.top) || near(at.top, r.bottom)))
    }
    // User rule 2026-11-21: a row of a list is the row as the list shows it ([shownRow]) — its own far end may be out of
    // view, and the list's bottom or top is the row's only for the last or the first row shown.
    return touches(if (list == null) anchor else shownRow(anchor, list))
}

/** The side of a pop-up furthest from what it hangs from ([farSideOf]): where the ▾ of its search bar stands. */
enum class FarSide { Left, Right }

/**
 * User rule 2026-11-19: the down arrow of a window that appears stands on its left or its right side, **whichever is further
 * from the caller** — the side of [popup] further from the middle of its [anchor]: a pop-up at its caller's left reads
 * Left, at its right Right; below or above, the side further from the caller's middle. (The same rule for the hover arrow
 * of a row was asked and cancelled the same day: that arrow stays at the row's end.)
 */
fun farSideOf(popup: IntRect, anchor: IntRect): FarSide {
    val middle = (anchor.left + anchor.right) / 2
    return if (kotlin.math.abs(popup.left - middle) > kotlin.math.abs(popup.right - middle)) FarSide.Left else FarSide.Right
}

/**
 * User rule 2026-11-19: **the far side of the pop-up a search bar stands in** ([farSideOf]), given by the pop-up as it is
 * placed; null where it is not known (outside a pop-up, or a platform drawing material's menu): the ▾ then at the bar's right.
 */
val LocalPopupFarSide = androidx.compose.runtime.compositionLocalOf<FarSide?> { null }

/**
 * The sides the ▾'s own tree tries from a bar whose ▾ stands at [far]: on that side first, away from the caller, then a
 * pop-up's own order ([MenuSide.POPUP]).
 */
fun arrowTreeSides(far: FarSide?): List<MenuSide> =
    when (far) {
        FarSide.Right -> listOf(MenuSide.RightTop) + MenuSide.POPUP.filter { it != MenuSide.RightTop }
        FarSide.Left, null -> MenuSide.POPUP
    }

/**
 * `docs/general.md` § *caller*: **whether what is composed here is inside a row of a list** ([callerRow]) — given by the
 * rows themselves (a result row, a task row, a search bar), taken back by what a pop-up draws (its own rows say so again).
 */
val LocalInCallerRow = androidx.compose.runtime.compositionLocalOf { false }

/**
 * `docs/general.md` § *caller*: a caller's pop-up opening ([shown]) where no row holds its caller is said to [UiContract]
 * — every scene test fails on it. A right-click's menu is opened at a point, inside a row or on a list's background.
 */
@androidx.compose.runtime.Composable
internal fun CallerMustBeInARow(shown: Boolean, what: String) {
    val inRow = LocalInCallerRow.current
    if (shown && !inRow) androidx.compose.runtime.SideEffect { UiContract.report("$what opened from a caller in no row") }
}

/**
 * A row standing alone in its section — the note an empty section shows — drawn as the one row of a list of its own,
 * since every text of a window is in a row of a list (docs/general.md: *"The UI of the app is composed of rows … and
 * windows that display those rows"*). [content] gets the modifier that makes its root that row.
 */
@androidx.compose.runtime.Composable
internal fun LoneRow(content: @androidx.compose.runtime.Composable (androidx.compose.ui.Modifier) -> Unit) {
    val list = rememberCallerList()
    ProvideCallerList(list) { content(androidx.compose.ui.Modifier.callerList(list).callerRow(0)) }
}
