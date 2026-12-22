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

/** Where a pop-up stands and the size it is shown at ([placeByGeneralMd]): its own, or less where that keeps rows in view. */
internal data class MenuFit(val at: IntOffset, val size: IntSize)

/**
 * The least a pop-up is shrunk to rather than hide more ([placeByGeneralMd], a sensible value of docs/general/window_row.md § caller), in dp ([popupLeast] in the units it is placed in): smaller, it
 * would show too little to be used, and it covers rows at its own size instead.
 */
internal const val POPUP_MIN_WIDTH = 240
internal const val POPUP_MIN_HEIGHT = 160

/**
 * Anomaly 2026-12-17 (*"left-side menu > down arrow > down arrow … a pop-up window almost completely overlapping the
 * search configuration of the left-side menu, even though there is enough space on the right and the down arrow is on
 * the right end of the row"*): **the caller as near a spot is measured from** (`docs/general/window_row.md` § *caller*, *"as close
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
 * `docs/general/window_row.md` § *caller*: **the row of the caller** — of the [rows] its [list] shows, the smallest holding the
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
 * `docs/general/window_row.md` § *caller*: **the rows at the caller's level** — the rows of [rows] as deep as the row holding the
 * point ([anchor]'s middle), cut to the [list] that shows them, that row itself apart (rule 1 weighs it); the whole [list] where the caller's row is not known.
 */
private fun levelRows(anchor: IntRect, list: IntRect?, rows: List<LeveledRow>): List<IntRect> {
    if (list == null) return emptyList()
    val own = ownRowOf(anchor, rows) ?: return listOf(list)
    return rows.filter { it !== own && it.depth == own.depth }.mapNotNull { r ->
        val top = maxOf(r.rect.top, list.top)
        val bottom = minOf(r.rect.bottom, list.bottom)
        val left = maxOf(r.rect.left, list.left)
        val right = minOf(r.rect.right, list.right)
        if (bottom > top && right > left) IntRect(left, top, right, bottom) else null
    }
}

/** The least a pop-up is made rather than hide more (`docs/general/window_row.md` § *caller*): [POPUP_MIN_WIDTH] x [POPUP_MIN_HEIGHT]. */
internal val POPUP_LEAST = IntSize(POPUP_MIN_WIDTH, POPUP_MIN_HEIGHT)

/**
 * The least a pop-up is shrunk to, [POPUP_MIN_WIDTH] x [POPUP_MIN_HEIGHT] DP on every device, in the units it is placed in:
 * [unitsPerDp] of them a dp — 1 on the desktop, whose menu windows are placed in AWT units (a dp each, the screen's scale
 * applied by AWT), the density on the platforms placing in the window's pixels ([InWindowMenu], a field's window). Every
 * call of [popupFit] / [pointFit] in the app names its least (`PopupPlacementFunnelTest`): a phone at 3x placed in pixels
 * against a least of 240 px gave its pop-ups a third of the room the desktop does.
 */
internal fun popupLeast(unitsPerDp: Float): IntSize =
    IntSize(kotlin.math.round(POPUP_MIN_WIDTH * unitsPerDp).toInt(), kotlin.math.round(POPUP_MIN_HEIGHT * unitsPerDp).toInt())

/**
 * `docs/general/window_row.md` § *caller* (user rule 2026-12-18): *"When a caller opens a pop-up window, the pop-up window must be
 * sticking to the row of the caller, but, from biggest to lowest priority: hiding as little as possible the row of the
 * caller, as close as possible to the caller, hiding as little as possible the rows at the same level as the caller's row in the same rows
 * list, and if it hides them, it must hide as much as possible on the right, as far away as possible from the bottom
 * right, where the pop-up window has to reduce its size as little as possible."*
 *
 * **Where a pop-up a button, a field or an arrow opens stands, and at what size** — THE answer for one opened from a
 * rectangle, and through [pointFit] for one opened at a point; both reach [placeByGeneralMd], the one funnel. The row of the caller is
 * [callerRowOf]; near is measured from [reachOf]; the rows of its level are [levelRows] (its own row apart: rule 1).
 */
internal fun popupFit(
    anchor: IntRect,
    size: IntSize,
    area: IntRect,
    list: IntRect? = null,
    rows: List<LeveledRow> = emptyList(),
    least: IntSize = POPUP_LEAST,
): MenuFit {
    val row = callerRowOf(anchor, list, rows)
    return placeByGeneralMd(
        PlacementProblem(area, size, least, stick = row, ownRow = row, reach = reachOf(anchor, row, rows), level = levelRows(anchor, list, rows)),
    )
}

/**
 * `docs/general/window_row.md` § *caller*, a caller that is **a mathematical point** (a right-click's position, the pointer a hover
 * bubble follows): the pop-up sticks to the point itself (since 2026-12-20, user 18cf5377), hiding the least of the row
 * under the point, then nearest it — the rest of the order as for any caller ([popupFit]).
 */
internal fun pointFit(
    point: IntOffset,
    size: IntSize,
    area: IntRect,
    list: IntRect? = null,
    rows: List<LeveledRow> = emptyList(),
    least: IntSize = POPUP_LEAST,
    /**
     * **The row under the point, where its caller knows it** — the element under the pointer that is no row of a list
     * ([rows]): a calendar's block. The least of it is hidden first (docs/general/window_row.md § caller). Null: read off [rows].
     */
    row: IntRect? = null,
): MenuFit {
    // docs/general/window_row.md § caller (user 2026-12-20, 18cf5377): *"the pop-up window must be sticking to the row of the caller
    // (or the right-click position or follows the mouse)"* — **a point's pop-up sticks to the POINT** (it has it on its
    // edge or inside), then by the same order: the least of the row under the point hidden, nearest the point, the
    // least of the rows of that level hidden, … The 2026-12-18 reading stuck it to the row under the point instead: the
    // calendar's bubble went to the corner of the row holding the whole calendar.
    val at = IntRect(point.x, point.y, point.x, point.y)
    val own = row ?: callerRowOf(at, list, rows)
    return placeByGeneralMd(PlacementProblem(area, size, least, stick = at, ownRow = own, reach = at, level = levelRows(at, list, rows)))
}

/**
 * docs/general/window_row.md § *caller*: *"as far away as possible from the bottom right (this one can be activated or not
 * via a switch button by default in the left-side menu of "task scheduler")"* — on or off on this device
 * ([org.example.project.scheduler.state.SchedulerState.popupsFarFromBottomRight]), written by `App`; read as a pop-up is
 * placed, by the platforms' menu windows too, which are placed outside any composition.
 */
internal object PopupPlacementSwitch {
    @kotlin.concurrent.Volatile
    var farFromBottomRight: Boolean = true
}

/**
 * What `docs/general/window_row.md` § *caller* places a pop-up by: the [area] it must stay in (the app's window), the size it
 * [wanted], the [least] it is made rather than hide more (a sensible value, below which a pop-up shows too little to be
 * used: it is not made smaller than that where any spot holds it so), what it must [stick] to (the row of its caller; a
 * point: a degenerate rectangle it must have on it), the row it hides the least of first ([ownRow]),
 * what "near" is measured from ([reach]), and the rows of the caller's level ([level], cut to their list).
 */
internal data class PlacementProblem(
    val area: IntRect,
    val wanted: IntSize,
    val least: IntSize,
    val stick: IntRect,
    val ownRow: IntRect,
    val reach: IntRect,
    val level: List<IntRect>,
    /** Whether the fifth term is weighed ([PopupPlacementSwitch]). */
    val farFromBottomRight: Boolean = PopupPlacementSwitch.farFromBottomRight,
)

/**
 * **THE placement of a pop-up by `docs/general/window_row.md` § *caller*** — exactly the best rectangle, of every one with whole
 * edges that sticks to [PlacementProblem.stick] (over it, or against one of its sides with the whole of the shorter of
 * the two edges shared — a value of "sticking" set here: a corner or a pixel of contact is not stuck; a point: on it), lies inside
 * the area, is no larger than wanted and no smaller than [PlacementProblem.least] (or what it wants, where less; where no
 * rectangle is that large, any size), by this key, term after term, the smaller first:
 *  1. the area of [PlacementProblem.ownRow] it hides;
 *  2. the squared gap between it and [PlacementProblem.reach];
 *  3. the area of the [PlacementProblem.level] rows it hides;
 *  4. hiding some, its left edge negated (as far right as it goes); else nothing;
 *  5. the squared distance of its top-left corner from the area's bottom-right corner, negated (where switched off, nothing);
 *  6. the area it lost from what it wanted;
 * then topmost, leftmost, narrowest, shortest — itself away from the bottom right, so with that term switched off:
 * its start nearest its caller's, lowest (under it, as a menu usually opens), widest, tallest ([usualTieBefore]).
 *
 * Exact without trying every rectangle: each term, on one axis with the other held, is linear between the edges of the
 * area, the row, the reach and the rows of its level, or a convex function of a linear one — so the best left and right
 * edges (for any top and bottom) are among those edges and the edges one least or one wanted width from them, and the
 * same for the top and bottom. `PopupPlacementFuzzTest` checks it against every rectangle of thousands of small scenes.
 */
internal fun placeByGeneralMd(p: PlacementProblem): MenuFit {
    val min = IntSize(minOf(p.wanted.width, p.least.width).coerceAtLeast(1), minOf(p.wanted.height, p.least.height).coerceAtLeast(1))
    return solve(p, min.width, min.height) ?: solve(p, 1, 1) ?: MenuFit(
        IntOffset(p.area.left, p.area.top),
        IntSize(minOf(p.wanted.width, p.area.width).coerceAtLeast(1), minOf(p.wanted.height, p.area.height).coerceAtLeast(1)),
    )
}

private fun solve(p: PlacementProblem, minW: Int, minH: Int): MenuFit? {
    val a = p.area
    val s = p.stick
    val maxW = minOf(p.wanted.width, a.width)
    val maxH = minOf(p.wanted.height, a.height)
    if (maxW < minW || maxH < minH) return null
    fun edges(vararg fixed: Int, rows: (IntRect) -> Pair<Int, Int>): IntArray {
        val set = HashSet<Int>()
        fixed.forEach { set += it }
        p.ownRow.let { val (lo, hi) = rows(it); set += lo; set += hi }
        p.level.forEach { val (lo, hi) = rows(it); set += lo; set += hi }
        return set.toIntArray().also { it.sort() }
    }
    val bx = edges(a.left, a.right, s.left, s.left + 1, s.right, s.right - 1, p.reach.left, p.reach.right) { it.left to it.right }
    val by = edges(a.top, a.bottom, s.top, s.top + 1, s.bottom, s.bottom - 1, p.reach.top, p.reach.bottom) { it.top to it.bottom }
    // The spans an axis may take: two edges, or an edge and the least or the most it may measure from it.
    fun spans(b: IntArray, lo: Int, hi: Int, minLen: Int, maxLen: Int, sLo: Int, sHi: Int): List<Long> {
        val out = HashSet<Long>()
        fun add(x0: Int, x1: Int) {
            val len = x1 - x0
            if (x0 >= lo && x1 <= hi && len in minLen..maxLen && x0 <= sHi && x1 >= sLo) out += (x0.toLong() shl 32) or (x1.toLong() and 0xffffffffL)
        }
        for (x0 in b) for (x1 in b) add(x0, x1)
        for (e in b) for (d in intArrayOf(minLen, maxLen)) { add(e, e + d); add(e - d, e) }
        return out.toList()
    }
    val xs = spans(bx, a.left, a.right, minW, maxW, s.left, s.right)
    val ys = spans(by, a.top, a.bottom, minH, maxH, s.top, s.bottom)
    if (xs.isEmpty() || ys.isEmpty()) return null
    fun ov(a0: Int, a1: Int, b0: Int, b1: Int): Long = maxOf(0, minOf(a1, b1) - maxOf(a0, b0)).toLong()
    // Each axis' terms computed once per span; the rows of the level grouped by their stretch across (rows of one level
    // share it), so what a rectangle hides is a sum over the few groups.
    val groups = p.level.groupBy { it.left to it.right }.entries.toList()
    val nx = xs.size
    val ny = ys.size
    val g = groups.size
    val xL = IntArray(nx); val xR = IntArray(nx); val xOwn = LongArray(nx); val xNear = LongArray(nx)
    val xOver = BooleanArray(nx); val xAcross = BooleanArray(nx); val xTouch = BooleanArray(nx)
    val xG = LongArray(nx * g)
    for (i in 0 until nx) {
        val l = (xs[i] shr 32).toInt(); val r = xs[i].toInt()
        xL[i] = l; xR[i] = r
        xOwn[i] = ov(l, r, p.ownRow.left, p.ownRow.right)
        val d = maxOf(0, p.reach.left - r, l - p.reach.right).toLong(); xNear[i] = d * d
        xOver[i] = l < s.right && r > s.left
        xAcross[i] = l >= s.left && r <= s.right || l <= s.left && r >= s.right
        xTouch[i] = r == s.left || l == s.right
        for (k in 0 until g) xG[i * g + k] = ov(l, r, groups[k].key.first, groups[k].key.second)
    }
    val yT = IntArray(ny); val yB = IntArray(ny); val yOwn = LongArray(ny); val yNear = LongArray(ny)
    val yOver = BooleanArray(ny); val yAcross = BooleanArray(ny); val yTouch = BooleanArray(ny)
    val yG = LongArray(ny * g)
    for (j in 0 until ny) {
        val t = (ys[j] shr 32).toInt(); val b = ys[j].toInt()
        yT[j] = t; yB[j] = b
        yOwn[j] = ov(t, b, p.ownRow.top, p.ownRow.bottom)
        val d = maxOf(0, p.reach.top - b, t - p.reach.bottom).toLong(); yNear[j] = d * d
        yOver[j] = t < s.bottom && b > s.top
        yAcross[j] = t >= s.top && b <= s.bottom || t <= s.top && b >= s.bottom
        yTouch[j] = b == s.top || t == s.bottom
        for (k in 0 until g) yG[j * g + k] = groups[k].value.sumOf { ov(t, b, it.top, it.bottom) }
    }
    val point = s.width == 0 && s.height == 0
    val wantedArea = p.wanted.width.toLong() * p.wanted.height
    var found = false
    val best = LongArray(6)
    var bi = -1; var bj = -1
    val before = if (p.farFromBottomRight) ::tieBefore else { r: IntRect, o: IntRect -> usualTieBefore(r, o, p.reach.left) }
    for (j in 0 until ny) {
        val t = yT[j]; val b = yB[j]
        val cy = (a.bottom - t).toLong()
        for (i in 0 until nx) {
            // Sticking: over the row, or against one of its sides sharing the whole of the shorter of the two edges.
            if (!point && !(xOver[i] && yOver[j] || xTouch[i] && yAcross[j] || yTouch[j] && xAcross[i])) continue
            val l = xL[i]; val r = xR[i]
            val k0 = xOwn[i] * yOwn[j]
            if (found && k0 > best[0]) continue
            val k1 = xNear[i] + yNear[j]
            if (found && k0 == best[0] && k1 > best[1]) continue
            var k2 = 0L
            for (k in 0 until g) k2 += xG[i * g + k] * yG[j * g + k]
            val cx = (a.right - l).toLong()
            val key0 = k0; val key1 = k1; val key2 = k2
            val key3 = if (k2 > 0) -l.toLong() else 0L
            val key4 = if (p.farFromBottomRight) -(cx * cx + cy * cy) else 0L
            val key5 = wantedArea - (r - l).toLong() * (b - t)
            val c = if (!found) -1 else cmp6(key0, key1, key2, key3, key4, key5, best)
            if (c < 0 || c == 0 && before(IntRect(l, t, r, b), IntRect(xL[bi], yT[bj], xR[bi], yB[bj]))) {
                found = true
                best[0] = key0; best[1] = key1; best[2] = key2; best[3] = key3; best[4] = key4; best[5] = key5
                bi = i; bj = j
            }
        }
    }
    if (!found) return null
    return MenuFit(IntOffset(xL[bi], yT[bj]), IntSize(xR[bi] - xL[bi], yB[bj] - yT[bj]))
}

private fun cmp6(a0: Long, a1: Long, a2: Long, a3: Long, a4: Long, a5: Long, b: LongArray): Int = when {
    a0 != b[0] -> a0.compareTo(b[0])
    a1 != b[1] -> a1.compareTo(b[1])
    a2 != b[2] -> a2.compareTo(b[2])
    a3 != b[3] -> a3.compareTo(b[3])
    a4 != b[4] -> a4.compareTo(b[4])
    else -> a5.compareTo(b[5])
}

/** The tie-break of [placeByGeneralMd]: topmost, leftmost, narrowest, shortest. */
internal fun tieBefore(r: IntRect, o: IntRect): Boolean =
    if (r.top != o.top) r.top < o.top else if (r.left != o.left) r.left < o.left else if (r.width != o.width) r.width < o.width else r.height < o.height

/** The tie-break where nothing keeps a pop-up from the bottom right: its start nearest [start], lowest, widest, tallest. */
private fun usualTieBefore(r: IntRect, o: IntRect, start: Int): Boolean {
    val a = kotlin.math.abs(r.left - start)
    val b = kotlin.math.abs(o.left - start)
    return if (a != b) a < b else if (r.top != o.top) r.top > o.top else if (r.width != o.width) r.width > o.width else r.height > o.height
}

/**
 * `docs/general/window_row.md` § *caller*: **the rows a list shows**, each with its level, written by the rows as they are laid out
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
 * `docs/general/window_row.md` § *UI components*: **a row of a list, the one marker of one** (anomaly 2026-12-17). A row is what
 * "everything is in rows" checks ([ListPart.Row], [RowDepthKey]) AND what a pop-up its callers open sticks to and hides
 * the least of ([CallerRows]) — two markers before, set on different rows, so a lateral-menu item and a row with a drop
 * cross were rows to one rule and not to the other. A row drawn in no list ([LocalCallerRows]) is told to [UiContract].
 */
internal fun androidx.compose.ui.Modifier.callerRow(depth: Int, id: String): androidx.compose.ui.Modifier = composed {
    val marked = androidx.compose.ui.Modifier.semantics { this[ListPartKey] = ListPart.Row; this[RowDepthKey] = depth; this[RowIdKey] = id }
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

/**
 * docs/general/window_row.md § *row attributes*: *"A row has an id"* — **the id of a row** ([callerRow], an element's row its key),
 * for a check of a scene to read: the same id may stand in several windows at once.
 */
val RowIdKey: androidx.compose.ui.semantics.SemanticsPropertyKey<String> = androidx.compose.ui.semantics.SemanticsPropertyKey("RowId")

/** A list of rows ([callerList]), for a check of a scene to read. */
val RowListKey: androidx.compose.ui.semantics.SemanticsPropertyKey<Unit> = androidx.compose.ui.semantics.SemanticsPropertyKey("RowList")

/**
 * `docs/general/window_row.md` § *UI components*: **a list of rows** — its shown bounds ([LocalCallerList]) and its rows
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
 * or not: whether it is stuck was settled as it opened ([placeByGeneralMd]).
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
     * A pop-up's four spots (user rule 2026-11-15, taken back by docs/general/window_row.md § caller: only [menuSpot] reads them): named by the pop-up's side stuck to the anchor and where on
     * that side the anchor is. Each holds the pop-up whole where it stands or not at all — no slide before the fallback.
     */
    LeftTop, AboveEnd, BelowEnd, RightTop;

    companion object {
        /** Every menu's (user rule 2026-10-14): below, then above, then at the right, then at the left. */
        val DEFAULT: List<MenuSide> = listOf(Below, Above, Right, Left)
    }
}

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
 * `docs/general/window_row.md` § *caller*: **whether what is composed here is inside a row of a list** ([callerRow]) — given by the
 * rows themselves (a result row, a task row, a search bar), taken back by what a pop-up draws (its own rows say so again).
 */
val LocalInCallerRow = androidx.compose.runtime.compositionLocalOf { false }

/**
 * `docs/general/window_row.md` § *caller*: a caller's pop-up opening ([shown]) where no row holds its caller is said to [UiContract]
 * — every scene test fails on it. A right-click's menu is opened at a point, inside a row or on a list's background.
 */
@androidx.compose.runtime.Composable
internal fun CallerMustBeInARow(shown: Boolean, what: String) {
    val inRow = LocalInCallerRow.current
    if (shown && !inRow) androidx.compose.runtime.SideEffect { UiContract.report("$what opened from a caller in no row") }
}

/**
 * A row standing alone in its section — the note an empty section shows — drawn as the one row of a list of its own,
 * since every text of a window is in a row of a list (docs/general/window_row.md: *"The UI of the app is composed of rows … and
 * windows that display those rows"*). [content] gets the modifier that makes its root that row.
 */
@androidx.compose.runtime.Composable
internal fun LoneRow(
    /** The row's id (docs/general/window_row.md: *"A row has an id"*). */
    id: String,
    content: @androidx.compose.runtime.Composable (androidx.compose.ui.Modifier) -> Unit) {
    val list = rememberCallerList()
    ProvideCallerList(list) { content(androidx.compose.ui.Modifier.callerList(list).callerRow(0, id)) }
}
