package org.example.project.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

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
 * against a least of 240 px gave its pop-ups a third of the room the desktop does. [width]: the least of a pop-up whose rows
 * need more ([LocalPopupLeastWidth]).
 */
internal fun popupLeast(unitsPerDp: Float, width: androidx.compose.ui.unit.Dp = POPUP_LEAST_WIDTH): IntSize =
    IntSize(kotlin.math.round(width.value * unitsPerDp).toInt(), kotlin.math.round(POPUP_MIN_HEIGHT * unitsPerDp).toInt())

/** [POPUP_MIN_WIDTH], as a width. */
internal val POPUP_LEAST_WIDTH: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp(POPUP_MIN_WIDTH.toFloat())

/**
 * The least width of the menu drawn here ([popupLeast]): more than [POPUP_LEAST_WIDTH] where its rows also say the kind of what
 * they name ([OptionSearchMenu]) — the kind and the row's controls took all of a menu shrunk to it, the name one letter a line.
 */
internal val LocalPopupLeastWidth = androidx.compose.runtime.compositionLocalOf { POPUP_LEAST_WIDTH }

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
    /** The open pop-up placed: its place kept, and its size adjusted there, once it has opened ([StandingPopup]). Null: placed afresh. */
    standing: StandingPopup? = null,
): MenuFit {
    val row = callerRowOf(anchor, list, rows)
    val problem = PlacementProblem(area, size, least, stick = row, ownRow = row, reach = reachOf(anchor, row, rows), level = levelRows(anchor, list, rows))
    return standing?.place(problem) ?: placeByGeneralMd(problem)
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
    /** As [popupFit]'s. */
    standing: StandingPopup? = null,
): MenuFit {
    // docs/general/window_row.md § caller (user 2026-12-20, 18cf5377): *"the pop-up window must be sticking to the row of the caller
    // (or the right-click position or follows the mouse)"* — **a point's pop-up sticks to the POINT** (it has it on its
    // edge or inside), then by the same order: the least of the row under the point hidden, nearest the point, the
    // least of the rows of that level hidden, … The 2026-12-18 reading stuck it to the row under the point instead: the
    // calendar's bubble went to the corner of the row holding the whole calendar.
    val at = IntRect(point.x, point.y, point.x, point.y)
    val own = row ?: callerRowOf(at, list, rows)
    val problem = PlacementProblem(area, size, least, stick = at, ownRow = own, reach = at, level = levelRows(at, list, rows))
    return standing?.place(problem) ?: placeByGeneralMd(problem)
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
 * `docs/general/window_row.md` § *Pop-up windows*: *"If the number of rows in the pop-up changes, the size is adjusted, but doesn't
 * move, except if it is impossible otherwise (e.g. the pop-up is sticking to the caller by its bottom)."* — **the rectangle
 * an open pop-up takes when it wants another size** ([PlacementProblem.wanted], [before] the one it wanted): from where it
 * stands ([now]), for what it was placed by as it opened ([p]). Each axis by itself, one it wants no other size on unchanged:
 *  - an edge that touches its caller stays, the other one moves: standing above its caller it grows and shrinks at its top;
 *  - touching its caller by no edge of that axis (at its caller's side, its height; over it), its start stays. It moves
 *    back only where the app's side would cut it, and on only where it would leave its caller: as little as it must.
 *
 * It is as large as it wants, within the app and hiding no more rows than the least size does ([PlacementProblem.least]) — § *caller*'s
 * order, where the rows it hides come before the size it loses. [holds]: the user resizes it, that edge staying: as large as they
 * made it, whatever it hides.
 */
internal fun resizedInPlace(p: PlacementProblem, now: IntRect, before: IntSize, holds: PopupEdge? = null, byHand: Boolean = holds != null): MenuFit {
    fun over(a0: Int, a1: Int, b0: Int, b1: Int): Long = maxOf(0, minOf(a1, b1) - maxOf(a0, b0)).toLong()
    /** What it hides, its caller's row then the rows of that level; by hand, nothing counts. */
    fun hides(l: Int, t: Int, r: Int, b: Int): LongArray {
        fun of(o: IntRect) = over(l, r, o.left, o.right) * over(t, b, o.top, o.bottom)
        return if (byHand) longArrayOf(0L, 0L) else longArrayOf(of(p.ownRow), p.level.sumOf(::of))
    }
    val point = p.stick.width == 0 && p.stick.height == 0
    var l = now.left
    var r = now.right
    var t = now.top
    var b = now.bottom
    if (p.wanted.width != before.width) {
        val x = resizedOn(
            l, r, p.area.left, p.area.right, p.stick.left, p.stick.right, p.wanted.width, p.least.width,
            overCaller = !point && t < p.stick.bottom && b > p.stick.top && l < p.stick.right && r > p.stick.left,
            holdsStart = holds == PopupEdge.Left, holdsEnd = holds == PopupEdge.Right,
        ) { x0, x1 -> hides(x0, t, x1, b) }
        l = x.first
        r = x.second
    }
    if (p.wanted.height != before.height) {
        val y = resizedOn(
            t, b, p.area.top, p.area.bottom, p.stick.top, p.stick.bottom, p.wanted.height, p.least.height,
            overCaller = !point && t < p.stick.bottom && b > p.stick.top && l < p.stick.right && r > p.stick.left,
            holdsStart = holds == PopupEdge.Top, holdsEnd = holds == PopupEdge.Bottom,
        ) { y0, y1 -> hides(l, y0, r, y1) }
        t = y.first
        b = y.second
    }
    return MenuFit(IntOffset(l, t), IntSize(r - l, b - t))
}

/** [resizedInPlace] on one axis: from [lo]..[hi], what it takes to be as near [wanted] as it may. [hides]: what a span hides, by rank. */
private fun resizedOn(
    lo: Int,
    hi: Int,
    areaLo: Int,
    areaHi: Int,
    stickLo: Int,
    stickHi: Int,
    wanted: Int,
    least: Int,
    /** It is over its caller, not off one of its sides: it sticks to it as long as it overlaps it. */
    overCaller: Boolean,
    holdsStart: Boolean,
    holdsEnd: Boolean,
    hides: (Int, Int) -> LongArray,
): Pair<Int, Int> {
    fun near(a: Int, b: Int) = kotlin.math.abs(a - b) <= 1
    val end = hi.coerceIn(minOf(areaLo + 1, areaHi), areaHi)
    val start = lo.coerceIn(areaLo, maxOf(areaLo, areaHi - 1))
    val endStays = holdsEnd || !holdsStart && !overCaller && near(hi, stickLo) && lo < stickLo
    val startStays = holdsStart || !endStays && !overCaller && near(lo, stickHi) && hi > stickHi
    /** Where it stands when it is [length] long. */
    fun span(length: Int): Pair<Int, Int> = when {
        endStays -> end - length to end
        startStays -> start to start + length
        else -> {
            // The starts at which it still sticks to its caller: over it, or sharing the whole of the shorter of the two edges.
            val a = if (overCaller) stickLo - length + 1 else stickHi - length
            val b = if (overCaller) stickHi - 1 else stickLo
            val sticking = minOf(start, areaHi - length).coerceIn(minOf(a, b), maxOf(a, b))
            sticking.coerceIn(areaLo, maxOf(areaLo, areaHi - length)).let { it to it + length }
        }
    }
    val room = when {
        endStays -> end - areaLo
        startStays -> areaHi - start
        else -> areaHi - areaLo
    }
    val most = minOf(wanted, room).coerceAtLeast(1)
    val min = minOf(wanted, least, most).coerceAtLeast(1)
    val hidden = span(min).let { hides(it.first, it.second) }
    fun hidesNoMore(length: Int): Boolean {
        val more = span(length).let { hides(it.first, it.second) }
        return more.indices.all { more[it] <= hidden[it] }
    }
    // A longer one covers a shorter one: the longest that hides no more is found by halves.
    var fits = min
    var tooLong = most + 1
    while (tooLong - fits > 1) {
        val middle = (fits + tooLong) / 2
        if (hidesNoMore(middle)) fits = middle else tooLong = middle
    }
    return span(fits)
}

/** How long after it opens a pop-up is still placed by its caller ([StandingPopup]): what it holds and its caller's list settle. */
internal val POPUP_SETTLES: kotlin.time.Duration = 600.milliseconds

/**
 * `docs/general/window_row.md` § *caller* and § *Pop-up windows*: **an open pop-up where it stands** — what a host places it by ([popupFit],
 * [pointFit]'s `standing`), its content's sizes one after the other:
 *  - as it opens, and for [POPUP_SETTLES] after, it is placed by its caller at every change ([placeByGeneralMd]);
 *  - then it stays where it is, its size adjusted there ([resizedInPlace]) — its caller's row or the app's window moving
 *    places it by its caller again;
 *  - resized by the user ([resizer]), it is as wide and at most as tall as they made it, where they left it.
 *
 * One in the window (a phone's or a browser's menu, a field's window, a cell's Edit Mode) is laid out by it too ([within],
 * [fitted]), in the window's pixels. The desktop's menu windows, in AWT units, keep their own sizes and ask it where they stand.
 */
internal class StandingPopup(private val clock: kotlin.time.TimeSource = kotlin.time.TimeSource.Monotonic) {
    private var placedFor: PlacementProblem? = null
    private var since: kotlin.time.TimeMark? = null
    private var byHand = false

    /**
     * The sizes it was placed by its caller for since it opened: one coming back is adjusted in place. Cut narrower its rows
     * wrap, and it wants to be taller; two places whose widths ask for each other's height would take turns, a window that blinks.
     */
    private val tried = HashSet<IntSize>()

    /** Where it stands; null before it is placed. */
    var shown: IntRect? = null
        private set

    /** The next one is placed by its caller, as it opens: it is opened again, or the app's window moved. */
    fun opens() {
        since = null
        placedFor = null
        tried.clear()
    }

    /** It is where another rule of its host kept it, for what it was last placed by. */
    fun standsAt(rect: IntRect) {
        shown = rect
    }

    /** Moved by the user to [rect]: it stays there, stuck to nothing, its size adjusted there. */
    fun movedTo(rect: IntRect) {
        shown = rect
        byHand = true
        // It sticks to where it stands: no caller to come back to.
        placedFor = placedFor?.copy(stick = rect)
    }

    internal fun place(p: PlacementProblem): MenuFit {
        val was = placedFor
        val now = shown
        if (was != null && now != null) {
            val settling = since?.let { it.elapsedNow() < POPUP_SETTLES } ?: true
            val sameCaller = byHand || p.stick == was.stick && p.area == was.area && p.least == was.least
            if (p == was || sameCaller && !settling && p.wanted == was.wanted && p.area == was.area) return MenuFit(IntOffset(now.left, now.top), IntSize(now.width, now.height))
            if (sameCaller && (byHand || !settling || p.wanted != was.wanted && p.wanted in tried)) return resized(p.wanted, p.area)!!
            if (!sameCaller) opens()
        }
        if (since == null) since = clock.markNow()
        tried += p.wanted
        return placed(p, placeByGeneralMd(p))
    }

    /** It wants the size [wanted] now: its place kept, its size adjusted there. Null before it is placed. */
    fun resized(wanted: IntSize, area: IntRect? = null, holds: PopupEdge? = null): MenuFit? {
        val was = placedFor ?: return null
        val now = shown ?: return null
        if (holds != null) byHand = true
        val next = was.copy(wanted = wanted, area = area ?: was.area)
        // The app's window made smaller under one the user resized: it wants its size there again.
        val before = if (next.area == was.area) was.wanted else IntSize(-1, -1)
        return placed(next, resizedInPlace(next, now, before, holds, byHand = byHand))
    }

    private fun placed(p: PlacementProblem, fit: MenuFit): MenuFit {
        placedFor = p
        shown = IntRect(fit.at.x, fit.at.y, fit.at.x + fit.size.width, fit.at.y + fit.size.height)
        return fit
    }

    /** The app's window is [area] now: resized by the user, it goes with it, still in it. Null before it is placed. */
    fun movedWith(area: IntRect): MenuFit? {
        val was = placedFor ?: return null
        val by = IntOffset(area.left - was.area.left, area.top - was.area.top)
        placedFor = was.copy(stick = was.stick.translate(by), ownRow = was.ownRow.translate(by), reach = was.reach.translate(by), level = was.level.map { it.translate(by) })
        shown = shown?.translate(by)
        return resized(was.wanted, area)
    }

    /** Which of its edges touch its caller where it stands ([PopupResizer.stuckEdges]). */
    fun stuckEdges(): Set<PopupEdge> {
        val at = shown ?: return emptySet()
        return stuckEdgesOf(at, placedFor?.stick ?: return emptySet())
    }

    // --- One laid out in the window --------------------------------------------------------------------

    /** The most its content is given on an axis where its place holds less than it wants; read by its layout. */
    private var cut by androidx.compose.runtime.mutableStateOf<IntSize?>(null)

    /** The size its content wanted when it was last laid out ([wantedWithin]). */
    private var lastWanted: IntSize? = null

    /** The size the user gave it, the edge they drag, and whether [shown] answers it. */
    private var asked by androidx.compose.runtime.mutableStateOf<IntSize?>(null)
    private var dragged: PopupEdge? = null
    private val drag = PopupDrag()

    /** The room its content is laid out in, out of the window's ([room]). */
    fun within(room: androidx.compose.ui.unit.Constraints): androidx.compose.ui.unit.Constraints = popupRoom(room, cut, asked)

    /**
     * Its content [measured] in that room: where it stands, by [place] ([popupFit] or [pointFit], this one their `standing`)
     * for the size it wants. A place that holds less cuts it: its content is laid out again within it, and scrolls.
     */
    fun fitted(measured: IntSize, place: (IntSize) -> MenuFit): MenuFit {
        val wanted = wantedWithin(measured, cut, lastWanted)
        lastWanted = wanted
        val edge = dragged
        dragged = null
        val fit = edge?.let { resized(wanted, holds = it.opposite) } ?: place(wanted)
        val less = cutTo(fit.size, wanted)
        if (cut != less) cut = less
        return fit
    }

    /** What its content is drawn in: its place, until it is laid out again within it ([fitted]). */
    fun cutToItsPlace(): androidx.compose.ui.Modifier = androidx.compose.ui.Modifier.drawWithContent {
        val at = shown
        if (at == null || at.width >= size.width && at.height >= size.height) drawContent()
        else clipRect(right = at.width.toFloat(), bottom = at.height.toFloat()) { this@drawWithContent.drawContent() }
    }

    val resizer: PopupResizer = object : PopupResizer {
        override fun stuckEdges() = this@StandingPopup.stuckEdges()
        override fun resizeStarts() = drag.starts()
        override fun resizeBy(edge: PopupEdge, delta: androidx.compose.ui.geometry.Offset) {
            val next = drag.by(edge, delta) { shown?.let { IntSize(it.width, it.height) } } ?: return
            if (next != this@StandingPopup.asked) {
                dragged = edge
                this@StandingPopup.asked = next
                // As large as the hand makes it, whatever kept it smaller before.
                cut = null
            }
        }
        override val asked: IntSize? get() = this@StandingPopup.asked
    }
}

/**
 * One drag of a pop-up's edge: the size it asks for, from the one the pop-up was shown at as the drag started — as far as the
 * pointer went, whatever of it the pop-up could follow (its list's end, the app's side), so the edge is under the pointer again
 * when it comes back.
 */
internal class PopupDrag {
    private var from: IntSize? = null
    private var moved = androidx.compose.ui.geometry.Offset.Zero

    fun starts() {
        from = null
        moved = androidx.compose.ui.geometry.Offset.Zero
    }

    /** The size asked for once [edge] moved by [delta] more; [shown], the size it is shown at. Null: not shown. */
    fun by(edge: PopupEdge, delta: androidx.compose.ui.geometry.Offset, shown: () -> IntSize?): IntSize? {
        val start = from ?: shown()?.also { from = it } ?: return null
        moved += delta
        return edge.dragged(start, moved.x.roundToInt(), moved.y.roundToInt())
    }
}

/** The room a pop-up's content is laid out in, out of [room]: within its place where that cuts it ([cutTo]), at the user's width and at most their height ([hand]). */
internal fun popupRoom(room: androidx.compose.ui.unit.Constraints, cut: IntSize?, hand: IntSize?): androidx.compose.ui.unit.Constraints {
    val w = minOf(room.maxWidth, cut?.width ?: Int.MAX_VALUE, hand?.width ?: Int.MAX_VALUE)
    val h = minOf(room.maxHeight, cut?.height ?: Int.MAX_VALUE, hand?.height ?: Int.MAX_VALUE)
    return androidx.compose.ui.unit.Constraints(minWidth = if (hand != null) w else minOf(room.minWidth, w), maxWidth = w, minHeight = 0, maxHeight = h)
}

/** The most a pop-up's content is given, its place [given] large where it [wanted] more: no bound on an axis that holds it whole. Null: whole. */
internal fun cutTo(given: IntSize, wanted: IntSize): IntSize? =
    IntSize(
        if (given.width < wanted.width) given.width else Int.MAX_VALUE,
        if (given.height < wanted.height) given.height else Int.MAX_VALUE,
    ).takeIf { it.width != Int.MAX_VALUE || it.height != Int.MAX_VALUE }

/**
 * The size a pop-up wants, its content [measured] within [cut] ([cutTo]): what it measures, but on an axis it fills up to the
 * cut, where it wants what it [wanted] before, or more.
 */
internal fun wantedWithin(measured: IntSize, cut: IntSize?, wanted: IntSize?): IntSize {
    fun on(measured: Int, cut: Int, wanted: Int) = if (measured < cut - 1) measured else maxOf(measured, wanted)
    return if (cut == null || wanted == null) measured
    else IntSize(on(measured.width, cut.width, wanted.width), on(measured.height, cut.height, wanted.height))
}

/** The edges of a pop-up at [at] that touch the row of its caller, or its point ([PopupResizer.stuckEdges]). A pixel of rounding is no gap. */
internal fun stuckEdgesOf(at: IntRect, row: IntRect): Set<PopupEdge> {
    fun near(a: Int, b: Int) = kotlin.math.abs(a - b) <= 1
    val acrossX = at.left <= row.right && row.left <= at.right
    val acrossY = at.top <= row.bottom && row.top <= at.bottom
    return buildSet {
        if (acrossX && near(at.bottom, row.top)) add(PopupEdge.Bottom)
        if (acrossX && near(at.top, row.bottom)) add(PopupEdge.Top)
        if (acrossY && near(at.right, row.left)) add(PopupEdge.Right)
        if (acrossY && near(at.left, row.right)) add(PopupEdge.Left)
    }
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
 *
 * And what a click is in, for the selection of its section ([rowOfSection]): whether the row is [selected] in it, and what
 * leaves it [alone] selected of several.
 */
internal fun androidx.compose.ui.Modifier.callerRow(
    depth: Int,
    id: String,
    selected: Boolean = false,
    alone: (() -> Unit)? = null,
): androidx.compose.ui.Modifier = rowOfSection(selected, alone).composed {
    // Held while the row is the same: a tree's rows are drawn again at every change of the state.
    val marked = androidx.compose.runtime.remember(depth, id) {
        androidx.compose.ui.Modifier.semantics { this[ListPartKey] = ListPart.Row; this[RowDepthKey] = depth; this[RowIdKey] = id }
    }
    val registry = LocalCallerRows.current
    if (registry == null) {
        androidx.compose.runtime.SideEffect { UiContract.report("a row drawn in no list of rows") }
        return@composed marked
    }
    val key = androidx.compose.runtime.remember { Any() }
    androidx.compose.runtime.DisposableEffect(registry, key) { onDispose { registry.remove(key) } }
    androidx.compose.runtime.remember(registry, marked) { marked.onGloballyPositioned { registry.put(key, it.boundsInWindow(), depth) } }
}

/**
 * `docs/general/window_row.md` § *caller*, *"the rows at the same level as the caller's row in the same rows list"*: **the level of
 * the first rows of a tree drawn inside a row** (a task's sub-tree, [TaskTreeRow]) — 0 at the top of a list ([ProvideCallerList]),
 * one more in what a row holds under its line. A tree says its rows' own levels from there.
 */
internal val LocalRowsLevel = androidx.compose.runtime.compositionLocalOf { 0 }

/**
 * **A row of a task tree drawn inside a list of rows** — a row of that list as the others ([callerRow]), [depth] levels under the
 * tree's first ones ([LocalRowsLevel]). Until 2026-12-23 a sub-tree's rows were none: a pop-up opened from one took the whole
 * list for the rows of its level, and hid some of the row it was opened from. Outside a list, [content] alone.
 */
@androidx.compose.runtime.Composable
internal fun TaskTreeRow(
    depth: Int,
    id: String,
    /** As [callerRow]'s. */
    selected: Boolean = false,
    alone: (() -> Unit)? = null,
    content: @androidx.compose.runtime.Composable () -> Unit,
) {
    if (LocalCallerRows.current == null) return content()
    val level = LocalRowsLevel.current + depth
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.callerRow(level, id, selected, alone), propagateMinConstraints = true) {
        androidx.compose.runtime.CompositionLocalProvider(LocalInCallerRow provides true, content = content)
    }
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
        LocalRowsLevel provides 0,
        content = content,
    )
}

/**
 * User rule 2026-11-21: **the row a pop-up hangs from, as its [list] shows it** — the list's width at the row's height. A
 * row may be laid out wider than the list that shows it (a menu's rows are, their end out of view): its sides are the
 * list's edges, never the row's own far end.
 */
internal fun shownRow(anchor: IntRect, list: IntRect): IntRect = IntRect(list.left, anchor.top, list.right, anchor.bottom)

/**
 * Anomaly 2026-11-11: **an open menu whose content changes size stays where it is** while it still fits on the screen
 * ([area]) and stays off its [anchor]. Placed again, a menu pushed up to fit slid back down as a search typed in it
 * shrank its list: the field left the pointer, which was then over nothing, and the configurations tree vanished
 * ([MenuHoverTracker]). Where it no longer fits, or would cover its anchor, it is placed again.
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
    // A row's pop-up (user rule 2026-11-21): never on the row as the list shows it — over other rows only where no spot
    // hides fewer, which a pop-up stuck to the row keeps.
    val caller = if (list == null) anchor else shownRow(anchor, list)
    return onScreen && !at.overlaps(caller) && (!stuck || stuckTo(at, anchor, list))
}

/**
 * Anomaly 2026-11-19 (*"sometimes I click on the down arrow, hovers over the newly open window which rapidly closes"*): **a
 * pop-up whose size changed, put back against its caller by the edge that touched it** — the edge the pointer crosses
 * coming from the caller — the rest of it growing or shrinking away. Placed afresh it could move from under the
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
 * User rule 2026-11-16: **the list of rows a pop-up's caller stands in**, in the window's pixels as shown (cut where its
 * section cuts it) — whose rows a pop-up opened from one of them hides the least of ([popupFit]'s `list`). Given by a list (a Search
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
