package org.example.project.general

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.example.project.ui.LeveledRow
import org.example.project.ui.MenuFit
import org.example.project.ui.pointFit
import org.example.project.ui.popupFit

/**
 * **`docs/general.md` § *caller*, the placement math fuzzed exhaustively** (user 2026-12-18: *"the placement math is
 * exhaustively fuzzed"*). On small random scenes — an area of a few units, a list of rows of random heights and levels, a
 * caller anywhere in a row (or a point), a pop-up of any size, a least size of any — an ORACLE written here alone tries
 * EVERY rectangle of whole units the pop-up could take and keeps the best by the doc's order:
 *
 *  0. sticking to the row of the caller (an edge shared or over it; a point: on it), inside the app, never larger than it
 *     wants, never smaller than its least where any rectangle allows it;
 *  1. hiding as little as possible of the row of the caller (not for a point);
 *  2. as close as possible to the caller (the squared gap; a caller ending its row reaches the row's end);
 *  3. hiding as little as possible of the rows of the caller's level in its list (a point: the row there included);
 *  4. hiding some, as far right as it goes;
 *  5. its bottom-right corner as far as possible from the app's;
 *  6. reduced as little as possible;
 *  then topmost, leftmost, narrowest, shortest — so the answer is ONE rectangle. The app's answer must be that rectangle.
 *
 * Nothing of the app's placement is called by the oracle: its reading of the order is its own.
 */
class PopupPlacementFuzzTest {

    private class Scene(
        val area: IntRect,
        val list: IntRect?,
        val rows: List<LeveledRow>,
        val wanted: IntSize,
        val least: IntSize,
    )

    private fun ov(a0: Int, a1: Int, b0: Int, b1: Int) = maxOf(0, minOf(a1, b1) - maxOf(a0, b0)).toLong()
    private fun hides(r: IntRect, o: IntRect) = ov(r.left, r.right, o.left, o.right) * ov(r.top, r.bottom, o.top, o.bottom)

    /** The oracle's row holding a caller's middle: the smallest of [Scene.rows] that has it. */
    private fun ownRow(s: Scene, cx: Int, cy: Int): LeveledRow? =
        s.rows.filter { cx >= it.rect.left && cx <= it.rect.right && cy >= it.rect.top && cy <= it.rect.bottom }
            .minByOrNull { it.rect.width.toLong() * it.rect.height }

    private fun levelOf(s: Scene, own: LeveledRow?, withOwn: Boolean): List<IntRect> {
        val list = s.list ?: return emptyList()
        if (own == null) return listOf(list)
        return s.rows.filter { (withOwn || it !== own) && it.depth == own.depth }.mapNotNull { r ->
            val c = IntRect(maxOf(r.rect.left, list.left), maxOf(r.rect.top, list.top), minOf(r.rect.right, list.right), minOf(r.rect.bottom, list.bottom))
            c.takeIf { it.width > 0 && it.height > 0 }
        }
    }

    /** The best rectangle by the doc's order, trying every one; [point] or [caller]. */
    private fun oracle(s: Scene, caller: IntRect?, point: IntOffset?): IntRect {
        val cx = point?.x ?: ((caller!!.left + caller.right) / 2)
        val cy = point?.y ?: ((caller!!.top + caller.bottom) / 2)
        val own = ownRow(s, cx, cy)
        val stick: IntRect
        val rowOfCaller: IntRect?
        val reach: IntRect
        if (point != null) {
            stick = IntRect(point.x, point.y, point.x, point.y)
            rowOfCaller = null
            reach = stick
        } else {
            val c = caller!!
            val list = s.list
            rowOfCaller = when {
                list == null -> c
                own == null -> IntRect(list.left, c.top, list.right, c.bottom)
                else -> IntRect(list.left, minOf(own.rect.top, c.top), list.right, maxOf(own.rect.bottom, c.bottom))
            }
            stick = rowOfCaller
            // A caller ending its own row (within 2 units) is as near what is off that end as the row lets it be.
            reach = if (own == null) c else IntRect(
                if (kotlin.math.abs(c.left - own.rect.left) <= 2) minOf(c.left, rowOfCaller.left) else c.left,
                if (kotlin.math.abs(c.top - own.rect.top) <= 2) minOf(c.top, rowOfCaller.top) else c.top,
                if (kotlin.math.abs(c.right - own.rect.right) <= 2) maxOf(c.right, rowOfCaller.right) else c.right,
                if (kotlin.math.abs(c.bottom - own.rect.bottom) <= 2) maxOf(c.bottom, rowOfCaller.bottom) else c.bottom,
            )
        }
        val level = levelOf(s, own, withOwn = point != null)
        fun sticks(r: IntRect): Boolean = sticksTo(r, stick)
        fun key(r: IntRect): List<Long> {
            val rowHidden = rowOfCaller?.let { hides(r, it) } ?: 0L
            val dx = maxOf(0, reach.left - r.right, r.left - reach.right).toLong()
            val dy = maxOf(0, reach.top - r.bottom, r.top - reach.bottom).toLong()
            val hidden = level.sumOf { hides(r, it) }
            val ex = (s.area.right - r.left).toLong()
            val ey = (s.area.bottom - r.top).toLong()
            return listOf(
                rowHidden, dx * dx + dy * dy, hidden, if (hidden > 0) -r.left.toLong() else 0L, -(ex * ex + ey * ey),
                s.wanted.width.toLong() * s.wanted.height - r.width.toLong() * r.height,
                r.top.toLong(), r.left.toLong(), r.width.toLong(), r.height.toLong(),
            )
        }
        val order = Comparator<List<Long>> { a, b -> a.zip(b).map { (x, y) -> x.compareTo(y) }.firstOrNull { it != 0 } ?: 0 }
        val minW = minOf(s.wanted.width, s.least.width)
        val minH = minOf(s.wanted.height, s.least.height)
        fun best(lw: Int, lh: Int): IntRect? {
            var bestKey: List<Long>? = null
            var best: IntRect? = null
            for (l in s.area.left..s.area.right) for (r in l + lw..minOf(s.area.right, l + s.wanted.width))
                for (t in s.area.top..s.area.bottom) for (b in t + lh..minOf(s.area.bottom, t + s.wanted.height)) {
                    val rect = IntRect(l, t, r, b)
                    if (!sticks(rect)) continue
                    val k = key(rect)
                    if (bestKey == null || order.compare(k, bestKey) < 0) { bestKey = k; best = rect }
                }
            return best
        }
        return best(maxOf(1, minW), maxOf(1, minH)) ?: best(1, 1) ?: fail("no rectangle at all in $s")
    }

    /**
     * The doc's "sticking", as this oracle reads it: a point on the rectangle; else the rectangle over the row (some
     * area shared), or against one of its sides with the whole of the shorter of the two edges shared.
     */
    private fun sticksTo(r: IntRect, s: IntRect): Boolean {
        if (s.width == 0 && s.height == 0) return s.left in r.left..r.right && s.top in r.top..r.bottom
        // Over it: crossing it on both axes (a row of no height is crossed by a rectangle reaching both sides of it).
        if (r.left < s.right && r.right > s.left && r.top < s.bottom && r.bottom > s.top) return true
        fun across(a0: Int, a1: Int, b0: Int, b1: Int) = a0 >= b0 && a1 <= b1 || a0 <= b0 && a1 >= b1
        return (r.right == s.left || r.left == s.right) && across(r.top, r.bottom, s.top, s.bottom) ||
            (r.bottom == s.top || r.top == s.bottom) && across(r.left, r.right, s.left, s.right)
    }

    private fun fail(m: String): Nothing = throw AssertionError(m)

    private fun MenuFit.rect() = IntRect(at.x, at.y, at.x + size.width, at.y + size.height)

    /** A small random scene: rows stacked in a list, of random heights, levels and indents. */
    private fun scene(random: Random, withList: Boolean): Scene {
        val w = random.nextInt(4, 19)
        val h = random.nextInt(4, 15)
        val area = IntRect(0, 0, w, h)
        val list = if (!withList) null else {
            val l = random.nextInt(0, w - 1); val t = random.nextInt(0, h - 1)
            IntRect(l, t, random.nextInt(l + 1, w + 1), random.nextInt(t + 1, h + 1))
        }
        val rows = ArrayList<LeveledRow>()
        if (list != null && random.nextInt(5) > 0) {
            var y = list.top - random.nextInt(0, 2)
            while (y < list.bottom) {
                val rh = random.nextInt(1, 4)
                val depth = random.nextInt(0, 3)
                val indent = minOf(depth, maxOf(0, list.width - 1))
                // A row is laid at least as wide as its list, sometimes wider (a menu's rows).
                rows += LeveledRow(IntRect(list.left + indent, y, list.right + random.nextInt(0, 2), y + rh), depth)
                y += rh
            }
        }
        val wanted = IntSize(random.nextInt(1, w + 4), random.nextInt(1, h + 4))
        val least = IntSize(random.nextInt(1, 8), random.nextInt(1, 8))
        return Scene(area, list, rows, wanted, least)
    }

    private fun callerIn(random: Random, s: Scene): IntRect {
        val list = s.list
        if (list == null || s.rows.isEmpty() && random.nextBoolean()) {
            val l = random.nextInt(s.area.left, s.area.right)
            val t = random.nextInt(s.area.top, s.area.bottom)
            return IntRect(l, t, random.nextInt(l, s.area.right + 1), random.nextInt(t, s.area.bottom + 1))
        }
        val row = s.rows.filter { it.rect.top >= list.top && it.rect.bottom <= list.bottom }.randomOrNull(random)?.rect
            ?: IntRect(list.left, list.top, list.right, list.bottom)
        val l = random.nextInt(maxOf(row.left, list.left), minOf(row.right, list.right).coerceAtLeast(maxOf(row.left, list.left) + 1))
        val r = random.nextInt(l, minOf(row.right, list.right).coerceAtLeast(l) + 1)
        return IntRect(l, row.top, maxOf(l, r), row.bottom)
    }

    @Test
    fun a_callers_pop_up_is_the_best_rectangle_of_all() {
        val random = Random(20261218)
        var overRow = 0
        var shrunk = 0
        repeat(6000) { i ->
            val s = scene(random, withList = i % 5 != 0)
            val caller = callerIn(random, s)
            val got = popupFit(caller, s.wanted, s.area, s.list, s.rows, s.least).rect()
            val want = oracle(s, caller, null)
            assertEquals(want, got, "scene #$i: area=${s.area} list=${s.list} rows=${s.rows} caller=$caller wanted=${s.wanted} least=${s.least}")
            if (s.list != null && got.overlaps(IntRect(s.list.left, caller.top, s.list.right, caller.bottom))) overRow++
            if (got.width < s.wanted.width || got.height < s.wanted.height) shrunk++
        }
        // The fuzz reached the cases the order turns on, not only the easy ones.
        assertTrue(overRow > 100, "scenes where the row had to be hidden: $overRow")
        assertTrue(shrunk > 1000, "scenes where it was made smaller: $shrunk")
    }

    @Test
    fun a_points_pop_up_is_the_best_rectangle_of_all() {
        val random = Random(1218)
        repeat(6000) { i ->
            val s = scene(random, withList = i % 5 != 0)
            val point = IntOffset(random.nextInt(s.area.left, s.area.right + 1), random.nextInt(s.area.top, s.area.bottom + 1))
            val got = pointFit(point, s.wanted, s.area, s.list, s.rows, s.least).rect()
            val want = oracle(s, null, point)
            assertEquals(want, got, "scene #$i: area=${s.area} list=${s.list} rows=${s.rows} point=$point wanted=${s.wanted} least=${s.least}")
        }
    }

    /**
     * At the app's own scale (a 1600 x 900 app, a list of up to 60 rows): every answer sticks to its caller's row, stays in
     * the app, keeps its size between the least and what it wants, no single move or resize of it by 1 to 64 units in any
     * direction is better by the order — and it is found within a frame's time.
     */
    @Test
    fun at_full_scale_no_neighbour_is_better_and_it_is_fast() {
        val random = Random(18)
        val app = IntRect(0, 0, 1600, 900)
        val took = ArrayList<Long>()
        repeat(1500) { i ->
            val l = random.nextInt(0, 1400); val t = random.nextInt(0, 800)
            val list = IntRect(l, t, random.nextInt(l + 100, 1601), random.nextInt(t + 60, 901))
            val rows = ArrayList<LeveledRow>()
            var y = list.top - random.nextInt(0, 20)
            while (y < list.bottom && rows.size < 60) {
                val rh = if (random.nextInt(6) == 0) random.nextInt(30, 120) else 30
                val depth = random.nextInt(0, 3)
                rows += LeveledRow(IntRect(list.left + 10 + 16 * depth, y, list.right - 10, y + rh), depth)
                y += rh
            }
            val row = rows.filter { it.rect.top >= list.top && it.rect.bottom <= list.bottom }.randomOrNull(random)?.rect ?: IntRect(list.left + 10, list.top, list.right - 10, list.top + 30)
            val cl = random.nextInt(row.left, maxOf(row.left + 1, row.right - 24))
            val caller = if (random.nextBoolean()) IntRect(row.right - 24, row.top + 3, row.right, row.top + 27) else IntRect(cl, row.top, minOf(row.right, cl + random.nextInt(24, 300)), row.bottom)
            val wanted = IntSize(random.nextInt(40, 1800), random.nextInt(40, 1000))
            val started = System.nanoTime()
            val fit = popupFit(caller, wanted, app, list, rows)
            if (i >= 100) took += System.nanoTime() - started
            val got = fit.rect()
            val s = Scene(app, list, rows, wanted, IntSize(240, 160))
            assertTrue(got.left >= 0 && got.top >= 0 && got.right <= 1600 && got.bottom <= 900, "#$i in the app: $got")
            assertTrue(got.width <= wanted.width && got.height <= wanted.height, "#$i never larger: $got")
            assertTrue(got.width >= minOf(240, wanted.width) && got.height >= minOf(160, wanted.height), "#$i never under its least: $got")
            val own = ownRow(s, (caller.left + caller.right) / 2, (caller.top + caller.bottom) / 2)
            val rowOfCaller = if (own == null) IntRect(list.left, caller.top, list.right, caller.bottom)
            else IntRect(list.left, minOf(own.rect.top, caller.top), list.right, maxOf(own.rect.bottom, caller.bottom))
            assertTrue(sticksTo(got, rowOfCaller), "#$i sticks: $got row=$rowOfCaller caller=$caller wanted=$wanted list=$list rows=$rows")
            // No neighbour is better: each edge moved, or the whole moved, by a step.
            val k = neighbourKey(s, caller, got)
            for (step in intArrayOf(1, 4, 16, 64)) for (dl in -1..1) for (dt in -1..1) for (dr in -1..1) for (db in -1..1) for (whole in listOf(false, true)) {
                val n = if (whole) IntRect(got.left + dl * step, got.top + dt * step, got.right + dl * step, got.bottom + dt * step)
                else IntRect(got.left + dl * step, got.top + dt * step, got.right + dr * step, got.bottom + db * step)
                if (n == got || n.left < 0 || n.top < 0 || n.right > 1600 || n.bottom > 900) continue
                if (n.width < minOf(240, wanted.width) || n.height < minOf(160, wanted.height) || n.width > wanted.width || n.height > wanted.height) continue
                if (!sticksTo(n, rowOfCaller)) continue
                val nk = neighbourKey(s, caller, n)
                val c = nk.zip(k).map { (a, b) -> a.compareTo(b) }.firstOrNull { it != 0 } ?: 0
                assertTrue(c >= 0, "#$i a neighbour is better: got $got key=$k, $n key=$nk (caller=$caller list=$list wanted=$wanted)")
            }
        }
        // Warm (the first hundred left out: the JIT), and read at the 99th percentile: a forked JVM is power-throttled at times.
        took.sort()
        val p99 = took[took.size * 99 / 100] / 1_000_000.0
        println("popupFit at full scale: median ${took[took.size / 2] / 1_000_000.0} ms, p99 $p99 ms, max ${took.last() / 1_000_000.0} ms")
        assertTrue(p99 < 16.0, "the 99th percentile placement took $p99 ms")
    }

    /** The oracle's key of [r] (its first six terms), as [oracle] reads the order. */
    private fun neighbourKey(s: Scene, caller: IntRect, r: IntRect): List<Long> {
        val cx = (caller.left + caller.right) / 2
        val cy = (caller.top + caller.bottom) / 2
        val own = ownRow(s, cx, cy)
        val list = s.list!!
        val rowOfCaller = if (own == null) IntRect(list.left, caller.top, list.right, caller.bottom)
        else IntRect(list.left, minOf(own.rect.top, caller.top), list.right, maxOf(own.rect.bottom, caller.bottom))
        val reach = if (own == null) caller else IntRect(
            if (kotlin.math.abs(caller.left - own.rect.left) <= 2) minOf(caller.left, rowOfCaller.left) else caller.left,
            if (kotlin.math.abs(caller.top - own.rect.top) <= 2) minOf(caller.top, rowOfCaller.top) else caller.top,
            if (kotlin.math.abs(caller.right - own.rect.right) <= 2) maxOf(caller.right, rowOfCaller.right) else caller.right,
            if (kotlin.math.abs(caller.bottom - own.rect.bottom) <= 2) maxOf(caller.bottom, rowOfCaller.bottom) else caller.bottom,
        )
        val level = levelOf(s, own, withOwn = false)
        val dx = maxOf(0, reach.left - r.right, r.left - reach.right).toLong()
        val dy = maxOf(0, reach.top - r.bottom, r.top - reach.bottom).toLong()
        val hidden = level.sumOf { hides(r, it) }
        val ex = (s.area.right - r.left).toLong()
        val ey = (s.area.bottom - r.top).toLong()
        return listOf(hides(r, rowOfCaller), dx * dx + dy * dy, hidden, if (hidden > 0) -r.left.toLong() else 0L, -(ex * ex + ey * ey), s.wanted.width.toLong() * s.wanted.height - r.width.toLong() * r.height)
    }
}
