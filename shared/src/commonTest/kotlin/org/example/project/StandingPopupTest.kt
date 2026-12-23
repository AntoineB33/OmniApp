package org.example.project

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.example.project.ui.LeveledRow
import org.example.project.ui.MenuFit
import org.example.project.ui.PlacementProblem
import org.example.project.ui.PopupEdge
import org.example.project.ui.StandingPopup
import org.example.project.ui.cutTo
import org.example.project.ui.placeByGeneralMd
import org.example.project.ui.popupFit
import org.example.project.ui.popupRoom
import org.example.project.ui.resizedInPlace
import org.example.project.ui.wantedWithin

/**
 * `docs/general/window_row.md` § *Pop-up windows*: *"The pop-up window must never be bigger than its list. If the number of rows in the
 * pop-up changes, the size is adjusted, but doesn't move, except if it is impossible otherwise (e.g. the pop-up is sticking to
 * the caller by its bottom)."* — [StandingPopup], what every host of a pop-up places it by once it is open.
 */
class StandingPopupTest {
    private val app = IntRect(0, 0, 1000, 800)
    private val list = IntRect(200, 100, 900, 700)
    private val field = IntRect(500, 400, 600, 430)
    private val clock = TestTimeSource()

    private fun rowsOf(depthAt: (Int) -> Int = { 0 }): List<LeveledRow> =
        (list.top until list.bottom step 30).map { top -> LeveledRow(IntRect(list.left, top, list.right, minOf(top + 30, list.bottom)), depthAt(top)) }

    /** A pop-up open for longer than it settles, first wanting [size]. */
    private inner class Opened(size: IntSize, val anchor: IntRect = field, val rows: List<LeveledRow> = rowsOf()) {
        val standing = StandingPopup(clock)
        fun wants(size: IntSize, anchor: IntRect = this.anchor, area: IntRect = app): MenuFit = popupFit(anchor, size, area, list, rows, standing = standing)
        val first = wants(size)
        init { clock += 700.milliseconds }
    }

    private fun fit(x: Int, y: Int, w: Int, h: Int) = MenuFit(IntOffset(x, y), IntSize(w, h))

    @Test
    fun under_its_caller_it_takes_the_height_of_its_rows_and_does_not_move() {
        val opened = Opened(IntSize(200, 150), rows = rowsOf { if (it <= 400) 0 else 1 })
        assertEquals(fit(300, 430, 200, 150), opened.first, "it opened under its caller")
        assertEquals(fit(300, 430, 200, 60), opened.wants(IntSize(200, 60)), "fewer rows: shorter, where it is")
        assertEquals(fit(300, 430, 200, 250), opened.wants(IntSize(200, 250)), "more: taller, where it is")
        assertEquals(fit(300, 430, 200, 370), opened.wants(IntSize(200, 500)), "too many for the room under its caller: down to the app's end")
        assertEquals(fit(300, 430, 200, 150), opened.wants(IntSize(200, 150)))
    }

    @Test
    fun above_its_caller_it_stays_on_it_by_its_bottom() {
        val opened = Opened(IntSize(200, 150), rows = rowsOf { if (it < 400) 1 else 0 })
        assertEquals(fit(300, 250, 200, 150), opened.first, "it opened above its caller")
        assertEquals(fit(300, 340, 200, 60), opened.wants(IntSize(200, 60)), "fewer rows: its top comes down, its bottom on its caller")
        assertEquals(fit(300, 100, 200, 300), opened.wants(IntSize(200, 300)))
        assertEquals(fit(300, 0, 200, 400), opened.wants(IntSize(200, 500)), "up to the app's top, never over its caller")
    }

    @Test
    fun at_its_callers_side_it_moves_only_as_much_as_it_must() {
        val opened = Opened(IntSize(200, 150), anchor = IntRect(200, 400, 300, 430))
        assertEquals(fit(0, 280, 200, 150), opened.first, "it opened at its row's left")
        assertEquals(fit(0, 280, 200, 400), opened.wants(IntSize(200, 400)), "taller: its top stays")
        assertEquals(fit(0, 200, 200, 600), opened.wants(IntSize(200, 600)), "too tall from there: up by what the app's bottom would cut")
        assertEquals(fit(0, 370, 200, 60), opened.wants(IntSize(200, 60)), "too short to reach its caller from there: down by what it misses")
        assertEquals(fit(50, 370, 150, 60), opened.wants(IntSize(150, 60)), "narrower: its edge on its caller stays")
    }

    /** § *caller*: *"hiding as little as possible the rows at the same level as the caller's row"* comes before the size it loses. */
    @Test
    fun growing_it_hides_no_more_rows_of_its_callers_level_than_its_least_size_does() {
        val opened = Opened(IntSize(200, 60))
        assertEquals(fit(600, 340, 200, 60), opened.first, "above, over rows of its caller's level")
        assertEquals(fit(600, 240, 200, 160), opened.wants(IntSize(200, 400)), "its least size, no more")
        assertEquals(placeByGeneralMd(PlacementProblem(app, IntSize(200, 400), IntSize(240, 160), IntRect(200, 400, 900, 430), IntRect(200, 400, 900, 430), field, rowsOf().filter { it.rect.top != 400 }.map { it.rect })).size, IntSize(200, 160), "as one opened at that size")
    }

    @Test
    fun it_is_placed_by_its_caller_while_it_opens_and_when_its_caller_or_the_app_moves() {
        val standing = StandingPopup(clock)
        val rows = rowsOf { if (it <= 400) 0 else 1 }
        fun wants(size: IntSize, anchor: IntRect = field, area: IntRect = app) = popupFit(anchor, size, area, list, rows, standing = standing)
        wants(IntSize(200, 20))
        clock += 100.milliseconds
        // Opening: as one opened at that size.
        assertEquals(popupFit(field, IntSize(200, 150), app, list, rows), wants(IntSize(200, 150)))
        clock += 700.milliseconds
        val moved = IntRect(500, 460, 600, 490)
        assertEquals(popupFit(moved, IntSize(200, 150), app, list, rows), wants(IntSize(200, 150), anchor = moved), "its caller scrolled: it goes with it")
        clock += 700.milliseconds
        val smaller = IntRect(0, 0, 900, 560)
        assertEquals(popupFit(moved, IntSize(200, 150), smaller, list, rows), wants(IntSize(200, 150), anchor = moved, area = smaller), "the app's window resized")
    }

    /** Cut, its content is laid out again in the room it is given, and says that size: it wants what it wanted. */
    @Test
    fun a_pop_up_cut_by_its_place_scrolls_in_it_and_grows_back_only_when_it_wants_less_than_the_cut() {
        assertEquals(null, cutTo(IntSize(200, 300), IntSize(200, 300)))
        val cut = cutTo(IntSize(200, 160), IntSize(200, 400))
        assertEquals(IntSize(Int.MAX_VALUE, 160), cut)
        assertEquals(IntSize(200, 400), wantedWithin(IntSize(200, 160), cut, IntSize(200, 400)), "it fills its room: as much as before")
        assertEquals(IntSize(200, 90), wantedWithin(IntSize(200, 90), cut, IntSize(200, 400)), "it does not: that is all it wants")
        assertEquals(IntSize(180, 400), wantedWithin(IntSize(180, 160), cut, IntSize(200, 400)), "the axis it is not cut on says what it wants")
        assertEquals(Constraints(maxWidth = 1000, maxHeight = 160), popupRoom(Constraints(maxWidth = 1000, maxHeight = 800), cut, null))

        // In the window: laid out in the room it says, then where that content is put.
        val rows = rowsOf()
        val standing = StandingPopup(clock)
        val room = Constraints(maxWidth = 1000, maxHeight = 800)
        /** Lays out a list [tall] in all, until nothing changes. */
        fun lays(tall: Int): MenuFit {
            var last: MenuFit? = null
            repeat(10) {
                val within = standing.within(room)
                val now = standing.fitted(IntSize(200, minOf(tall, within.maxHeight))) { popupFit(field, it, app, list, rows, standing = standing) }
                if (now == last && standing.within(room) == within) return now
                last = now
            }
            error("a pop-up of $tall px never settles")
        }
        assertEquals(fit(600, 240, 200, 160), lays(400))
        clock += 700.milliseconds
        assertEquals(160, standing.within(room).maxHeight, "its list scrolls in what it was given")
        assertEquals(fit(600, 310, 200, 90), lays(90), "a list shorter than that: as tall as the list")
        assertEquals(800, standing.within(room).maxHeight)
        assertEquals(fit(600, 240, 200, 160), lays(300))
    }

    /** § *window attributes*: *"Every window is resizable"* — and § *Pop-up windows*: *"never be bigger than its list"*. */
    @Test
    fun the_users_hand_makes_it_smaller_or_as_tall_as_its_list_and_no_taller() {
        val rows = rowsOf { if (it <= 400) 0 else 1 }
        val standing = StandingPopup(clock)
        val room = Constraints(maxWidth = 1000, maxHeight = 800)
        fun lays(tall: Int, wide: Int = 200): MenuFit {
            var last: MenuFit? = null
            repeat(10) {
                val within = standing.within(room)
                val w = standing.resizer.asked?.width ?: wide
                val now = standing.fitted(IntSize(minOf(w, within.maxWidth), minOf(tall, within.maxHeight))) { popupFit(field, it, app, list, rows, standing = standing) }
                if (now == last) return now
                last = now
            }
            error("never settles")
        }
        assertEquals(fit(300, 430, 200, 150), lays(150))
        clock += 700.milliseconds
        assertEquals(setOf(PopupEdge.Top), standing.resizer.stuckEdges(), "it hangs under its caller")
        fun drag(edge: PopupEdge, by: List<Offset>) {
            standing.resizer.resizeStarts()
            by.forEach { standing.resizer.resizeBy(edge, it) }
        }
        drag(PopupEdge.Bottom, listOf(Offset(0f, 30f), Offset(0f, 30f)))
        assertEquals(fit(300, 430, 200, 150), lays(150), "pulled past its last row: as tall as its list")
        drag(PopupEdge.Bottom, listOf(Offset(0f, -40f), Offset(0f, -20f)))
        assertEquals(fit(300, 430, 200, 90), lays(150), "shorter, its list scrolling in it")
        assertEquals(fit(300, 430, 200, 90), lays(400), "more rows: as tall as the user made it")
        assertEquals(fit(300, 430, 200, 50), lays(50), "fewer than that: as tall as its list")
        assertEquals(fit(300, 430, 200, 90), lays(150))
        drag(PopupEdge.Right, listOf(Offset(45f, 0f)))
        assertEquals(fit(300, 430, 245, 90), lays(150), "wider, its left edge staying")
        drag(PopupEdge.Left, listOf(Offset(-50f, 0f)))
        assertEquals(fit(250, 430, 295, 90), lays(150), "wider by its left, its right edge staying")
        // Past what the pop-up can follow and back again: the edge is under the pointer again.
        drag(PopupEdge.Bottom, listOf(Offset(0f, 500f)))
        assertEquals(150, lays(150).size.height)
        standing.resizer.resizeBy(PopupEdge.Bottom, Offset(0f, -480f))
        assertEquals(110, lays(150).size.height)
        // The caller scrolled: it stays where the user left it.
        assertEquals(fit(250, 430, 295, 110), popupFit(IntRect(500, 460, 600, 490), IntSize(295, 110), app, list, rows, standing = standing))
        // The app's window made smaller: it stays inside.
        val shrunk = popupFit(field, IntSize(295, 110), IntRect(0, 0, 520, 480), list, rows, standing = standing)
        assertTrue(shrunk.at.x >= 0 && shrunk.at.x + shrunk.size.width <= 520 && shrunk.at.y + shrunk.size.height <= 480, "$shrunk")
    }

    @Test
    fun a_pop_up_whose_two_places_ask_for_each_others_height_does_not_blink() {
        val rows = rowsOf()
        val standing = StandingPopup(clock)
        val seen = ArrayList<MenuFit>()
        // Its first moments: narrower it wraps, and wants to be taller; taller it is placed where it is wide, and wants less.
        repeat(20) { i -> seen += popupFit(field, if (i % 2 == 0) IntSize(300, 120) else IntSize(300, 260), app, list, rows, standing = standing) }
        assertTrue(seen.drop(4).map { it.at.x }.distinct().size == 1, "it stands still: ${seen.distinct()}")
    }

    /** What [resizedInPlace] never does, on thousands of small scenes. */
    @Test
    fun resized_in_place_it_stays_in_the_app_on_its_caller_and_hides_no_more() {
        val random = Random(20261223)
        fun ov(a: IntRect, b: IntRect): Long {
            val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
            val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
            return if (w <= 0 || h <= 0) 0L else w.toLong() * h
        }
        repeat(20_000) { n ->
            val area = IntRect(0, 0, 40 + random.nextInt(60), 40 + random.nextInt(60))
            val top = random.nextInt(area.bottom - 6)
            val left = random.nextInt(area.right / 2)
            val row = IntRect(left, top, left + 5 + random.nextInt(area.right - left - 5), top + 5)
            val level = (0 until random.nextInt(5)).map { i -> val y = random.nextInt(area.bottom - 5); IntRect(row.left, y, row.right, y + 5) }.filter { ov(it, row) == 0L }
            val least = IntSize(8, 6)
            fun size() = IntSize(3 + random.nextInt(50), 3 + random.nextInt(50))
            val before = size()
            val p = PlacementProblem(area, before, least, stick = row, ownRow = row, reach = row, level = level)
            val fit = placeByGeneralMd(p)
            val now = IntRect(fit.at.x, fit.at.y, fit.at.x + fit.size.width, fit.at.y + fit.size.height)
            val wanted = if (random.nextInt(4) == 0) IntSize(before.width, size().height) else size()
            val next = p.copy(wanted = wanted)
            val got = resizedInPlace(next, now, before)
            val at = IntRect(got.at.x, got.at.y, got.at.x + got.size.width, got.at.y + got.size.height)
            val said = "scene $n: $p was $now wants $wanted: $at"
            assertTrue(at.left >= area.left && at.top >= area.top && at.right <= area.right && at.bottom <= area.bottom, "out of the app, $said")
            assertTrue(at.width in 1..maxOf(wanted.width, 1) && at.height in 1..maxOf(wanted.height, 1), "larger than it wants, $said")
            if (wanted.width == before.width) assertEquals(now.left to now.right, at.left to at.right, "its width it wanted no other, $said")
            if (wanted.height == before.height) assertEquals(now.top to now.bottom, at.top to at.bottom, "its height it wanted no other, $said")
            // Off its caller's edge as it was: that edge stays, and none of its caller's row is hidden.
            if (ov(now, row) == 0L) {
                if (now.bottom == row.top) assertEquals(row.top, at.bottom, "its bottom left its caller, $said")
                if (now.top == row.bottom) assertEquals(row.bottom, at.top, "its top left its caller, $said")
                if (now.right == row.left && now.bottom > row.top && now.top < row.bottom) assertEquals(row.left, at.right, "its right left its caller, $said")
                assertEquals(0L, ov(at, row), "over its caller's row, $said")
            }
            // The same again changes nothing.
            assertEquals(got, resizedInPlace(next, at, wanted), said)
        }
    }
}
