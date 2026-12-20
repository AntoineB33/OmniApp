package org.example.project

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.ui.MenuSide
import org.example.project.ui.keepsSpot
import org.example.project.ui.keptInPlace
import org.example.project.ui.MenuFit
import org.example.project.ui.popupFit
import org.example.project.ui.pointFit
import org.example.project.ui.POPUP_MIN_WIDTH
import org.example.project.ui.POPUP_MIN_HEIGHT
import org.example.project.ui.LeveledRow
import org.example.project.ui.callerRowOf
import org.example.project.ui.menuSpot
import org.example.project.ui.stuckTo
import org.example.project.ui.reStuck
import org.example.project.ui.shownRow
import org.example.project.ui.FarSide
import org.example.project.ui.farSideOf

/**
 * User rule 2026-10-14: *"The right-click menu is hiding the field, even though there are spaces at the bottom. If
 * there is no space below, it must be at the top, then at the right, then at the left."* — [menuSpot], where every
 * desktop menu opens.
 */
class MenuPlacementTest {
    private val screen = IntRect(0, 0, 1000, 800)
    private val menu = IntSize(150, 300)

    @Test
    fun a_menu_opens_below_else_above_else_at_the_right_else_at_the_left_never_over_its_field() {
        // Room below: under the field, at its start.
        assertEquals(IntOffset(100, 130), menuSpot(IntRect(100, 100, 200, 130), menu, screen))
        // None below, room above.
        assertEquals(IntOffset(100, 300), menuSpot(IntRect(100, 600, 200, 630), menu, screen))
        // A screen too short for above and below: at the right, its top on the field's top.
        val short = IntRect(0, 0, 1000, 400)
        assertEquals(IntOffset(200, 100), menuSpot(IntRect(100, 200, 200, 230), menu, short))
        // …and at the left where the right has no room.
        assertEquals(IntOffset(750, 100), menuSpot(IntRect(900, 200, 1000, 230), menu, short))
        // Along its side it slides onto the screen: a field at the right edge has its menu below it, moved left.
        assertEquals(IntOffset(850, 130), menuSpot(IntRect(950, 100, 1000, 130), menu, screen))
        // A right-click is a point: below and right of it.
        assertEquals(IntOffset(400, 300), menuSpot(IntRect(400, 300, 400, 300), menu, screen))
    }

    /** User rule 2026-11-01: *"the menu must always adapt its position for the available space"*. */
    @Test
    fun a_menu_at_the_pointer_stays_whole_on_the_screen_at_every_edge_and_corner() {
        fun at(x: Int, y: Int) = menuSpot(IntRect(x, y, x, y), menu, screen)
        assertEquals(IntOffset(850, 300), at(990, 300), "the right edge: moved left")
        assertEquals(IntOffset(400, 490), at(400, 790), "the bottom edge: above")
        assertEquals(IntOffset(850, 490), at(990, 790), "the bottom right corner")
        assertEquals(IntOffset(0, 0), at(0, 0), "the top left corner")
        for (x in listOf(0, 1, 500, 849, 850, 999, 1000)) {
            for (y in listOf(0, 1, 400, 499, 500, 799, 800)) {
                val spot = at(x, y)
                val inside = spot.x >= 0 && spot.y >= 0 && spot.x + menu.width <= 1000 && spot.y + menu.height <= 800
                assertEquals(true, inside, "a click at ($x, $y) put the menu at $spot")
            }
        }
    }
    /**
     * Anomaly 2026-11-11: a letter typed in the search field of a configuration pop-up shrank its list, and the pop-up,
     * placed again, slid down from under the pointer (y 177 → 285, the pointer at 230): the tree vanished. An open menu
     * that changes size stays where it is while it fits on the screen and keeps off its anchor ([keepsSpot]).
     */
    @Test
    fun an_open_menu_that_changes_size_stays_where_it_is_while_it_may() {
        val row = IntRect(703, 400, 903, 430)
        val shown = IntOffset(503, 177)
        assertTrue(keepsSpot(shown, IntSize(200, 457), row, screen), "shrunk: it stays")
        assertTrue(keepsSpot(shown, IntSize(200, 600), row, screen), "grown, still on the screen: it stays")
        assertFalse(keepsSpot(shown, IntSize(200, 700), row, screen), "off the screen's bottom: placed again")
        assertFalse(keepsSpot(shown, IntSize(250, 300), row, screen), "over its anchor: placed again")
    }

    /**
     * User rule 2026-11-19: *"Make sure every window that appears by hovering over something, the caller, is always stuck to
     * the caller."* A pop-up whose size changed stays only where it still touches its caller ([stuckTo]): at its left, a
     * narrower one left a gap between it and the row, and is placed again.
     */
    @Test
    fun a_pop_up_stays_only_where_it_still_touches_its_caller() {
        val row = IntRect(703, 400, 903, 430)
        val shown = IntOffset(503, 177)
        assertTrue(keepsSpot(shown, IntSize(200, 457), row, screen, stuck = true), "shrunk in height, against the row still: it stays")
        assertFalse(keepsSpot(shown, IntSize(150, 457), row, screen, stuck = true), "narrower: a gap off the row, placed again")
        assertFalse(keepsSpot(IntOffset(503, 500), IntSize(200, 100), row, screen, stuck = true), "below the row's height: not against it")
        assertTrue(stuckTo(IntRect(703, 430, 853, 730), row), "below it")
        // A row of a list: against the list's edge, at the row's height.
        val list = IntRect(600, 100, 950, 700)
        assertTrue(stuckTo(IntRect(450, 400, 600, 700), row, list))
        assertFalse(stuckTo(IntRect(440, 400, 590, 700), row, list))
        // Placed again, it is.
        val placed = menuSpot(row, IntSize(150, 300), screen, listOf(MenuSide.Left, MenuSide.Above, MenuSide.Right, MenuSide.Below))
        assertTrue(stuckTo(IntRect(placed.x, placed.y, placed.x + 150, placed.y + 300), row))
    }

    /**
     * User rule 2026-11-19: the down arrow of a window that appears stands on its left or right side, whichever is further
     * from the caller, and what it opens tries that side first.
     */
    @Test
    fun the_down_arrow_of_an_appearing_window_stands_on_its_side_furthest_from_the_caller() {
        val caller = IntRect(500, 100, 520, 120)
        assertEquals(FarSide.Left, farSideOf(IntRect(300, 100, 500, 400), caller), "at its caller's left")
        assertEquals(FarSide.Right, farSideOf(IntRect(520, 100, 720, 400), caller), "at its right")
        assertEquals(FarSide.Left, farSideOf(IntRect(320, 120, 515, 400), caller), "below, reaching left")
    }

    /**
     * Anomaly 2026-11-19: *"sometimes I click on the down arrow, hovers over the newly open window which rapidly closes"*. A
     * pop-up at its caller's left that grew narrower is put back by its right edge — the one the pointer crossed — not
     * placed afresh, which could move it from under the pointer.
     */
    @Test
    fun a_pop_up_whose_size_changed_stays_against_its_caller_by_the_edge_the_pointer_crossed() {
        val arrow = IntRect(700, 100, 720, 120)
        val shown = IntOffset(400, 100) // 300 wide: its right edge on the arrow's left
        val narrower = reStuck(shown, IntSize(250, 400), arrow, screen)
        assertEquals(IntOffset(450, 100), narrower, "its right edge kept on the arrow")
        assertEquals(IntOffset(720, 100), reStuck(IntOffset(720, 100), IntSize(250, 400), arrow, screen), "at its right: unmoved")
        val above = reStuck(IntOffset(600, 0), IntSize(200, 80), IntRect(600, 200, 700, 230), screen)
        assertEquals(IntOffset(600, 120), above, "above: its bottom edge kept on the caller's top")
        assertEquals(null, reStuck(IntOffset(400, 100), IntSize(250, 900), arrow, screen), "no longer on the screen: placed afresh")
    }

    /**
     * Anomaly 2026-11-27: *"I click on one check box and the window moves. The window must not move, even if the caller
     * doesn't stick anymore to the new window, which must be verified only when the window opens."* Opened, a pop-up whose
     * content changes size stays where it stands — its caller gone from beside it or not — cut only where the app ends.
     */
    @Test
    fun an_opened_pop_up_keeps_its_place_whatever_its_size_becomes() {
        val at = IntOffset(400, 100)
        assertEquals(IntSize(250, 400), keptInPlace(at, IntSize(250, 400), screen), "it fits: its own size, where it is")
        assertEquals(IntSize(600, 700), keptInPlace(at, IntSize(900, 900), screen), "too big: cut by the app's right and bottom, never moved")
        assertEquals(IntSize(1, 1), keptInPlace(IntOffset(1000, 800), IntSize(50, 50), screen), "never below a pixel")
    }


    /** Rows of 30 px filling [list] from its top, the depth of each given by [depthAt] (its top). */
    private fun rowsOf(list: IntRect, depthAt: (Int) -> Int = { 0 }): List<LeveledRow> =
        (list.top until list.bottom step 30).map { top -> LeveledRow(IntRect(list.left, top, list.right, minOf(top + 30, list.bottom)), depthAt(top)) }

    /**
     * `docs/general/window_row.md` § *caller* (2026-12-18): *"the pop-up window must be sticking to the row of the caller, but, from
     * biggest to lowest priority: hiding as little as possible the row of the caller …, as close as possible to the caller, hiding as little as
     * possible the other rows at the same level as the caller's row in the same rows list, and if it hides them, it must
     * hide as much as possible on the right, as far away as possible from the bottom right, where the pop-up window has to
     * reduce its size as little as possible."*
     */
    @Test
    fun a_callers_pop_up_sticks_to_its_row_by_the_order_of_general_md() {
        val app = IntRect(0, 0, 1000, 800)
        val list = IntRect(200, 100, 900, 700)
        val pop = IntSize(200, 150)
        val field = IntRect(500, 400, 600, 430)
        // Nearest the caller: above or below the field (no gap), not off the list's edge (300 px away). Both hide as much of
        // the rows; hiding them, slid right as far as it still touches the field; then the one further from the bottom right.
        assertEquals(MenuFit(IntOffset(600, 250), pop), popupFit(field, pop, app, list, rowsOf(list)), "above, as far right as it still touches the field")
        // The rows above are of a deeper level, those below of the field's: above, it hides none of its level.
        assertEquals(
            MenuFit(IntOffset(300, 250), pop), popupFit(field, pop, app, list, rowsOf(list) { if (it < 400) 1 else 0 }),
            "above, hiding none of its level: nothing pulls it right, as far left as it still touches the field",
        )
        // The rows above are of the field's level, those below deeper: below, it hides none of its level.
        assertEquals(
            MenuFit(IntOffset(300, 430), pop), popupFit(field, pop, app, list, rowsOf(list) { if (it <= 400) 0 else 1 }),
            "below: no row of its level hidden",
        )
        // A field at the list's left edge: at the row's left is as near, and hides no row.
        assertEquals(MenuFit(IntOffset(0, 280), pop), popupFit(IntRect(200, 400, 300, 430), pop, app, list, rowsOf(list)), "at the row's left")
        // The row of the caller is the row, not the field: a field shorter than its row has the pop-up off the row's edges.
        val tallList = IntRect(200, 100, 900, 700)
        val tallRows = listOf(LeveledRow(IntRect(200, 390, 900, 440), 0))
        val inTall = popupFit(field, pop, app, tallList, tallRows)
        assertEquals(MenuFit(IntOffset(300, 240), pop), inTall, "its bottom on the row's top, not the field's")
        // Outside a list: at the button's left, reaching up — the spot furthest from the bottom right.
        assertEquals(MenuFit(IntOffset(300, 270), pop), popupFit(IntRect(500, 400, 520, 420), pop, app))
        // Its size comes last, among the sides it can still be used on: at the button's left it would be 100 px wide (under
        // POPUP_MIN_WIDTH), so above it, the spot furthest from the bottom right of those left.
        val big = popupFit(IntRect(100, 300, 200, 330), IntSize(900, 700), app)
        assertEquals(MenuFit(IntOffset(0, 0), IntSize(900, 300)), big)
        // No room outside the row (a row as tall as the app, a list as wide): over the row, as little of it as it can (its own
        // size, under its least), touching the caller, at the top left.
        val whole = IntRect(0, 0, 1000, 800)
        val cramped = popupFit(IntRect(400, 380, 500, 410), pop, app, whole, listOf(LeveledRow(whole, 0)))
        assertEquals(MenuFit(IntOffset(200, 230), pop), cramped, "over the row, against the field's top-left corner")
    }

    /**
     * Anomaly 2026-12-17 (*"left-side menu > down arrow > down arrow … a pop-up window almost completely overlapping the
     * search configuration of the left-side menu, even though there is enough space on the right and the down arrow is
     * on the right end of the row"*). The ▾ ends its bar row; the list's own margin (10 dp) lies between it and the list's
     * edge. Measured to the arrow alone, the spot at the row's right stood 10 px off it and lost to the spot below the bar
     * (0 px) — over every row of the configuration window. A caller ending its row is as near any spot off that end of
     * the row as the row lets a pop-up be.
     */
    @Test
    fun a_caller_at_its_rows_end_opens_off_that_end_not_over_its_list() {
        val app = IntRect(0, 0, 1600, 900)
        // The first ▾ window, right of the left-side menu: its list 300..700 with a 10 px margin, its bar the first row.
        val list = IntRect(300, 30, 700, 860)
        val bar = IntRect(310, 36, 690, 66)
        val rows = listOf(LeveledRow(bar, 0)) + (70 until 850 step 30).map { LeveledRow(IntRect(310, it, 690, it + 30), 0) }
        val arrow = IntRect(666, 39, 690, 63)
        val pop = IntSize(420, 560)
        val fit = popupFit(arrow, pop, app, list, rows)
        val shown = IntRect(fit.at.x, fit.at.y, fit.at.x + fit.size.width, fit.at.y + fit.size.height)
        assertEquals(700, fit.at.x, "off the row's right end, where the arrow is: $fit")
        assertEquals(pop, fit.size, "the whole of it: there is room on the right")
        assertFalse(rows.any { shown.overlaps(it.rect) }, "over none of the window's rows: $fit")
        // The same at the left end (a ▾ on a window's far side, the left).
        val leftArrow = IntRect(310, 39, 334, 63)
        val farList = IntRect(900, 30, 1300, 860)
        val farRows = rows.map { LeveledRow(IntRect(910, it.rect.top, 1290, it.rect.bottom), 0) }
        val left = popupFit(IntRect(leftArrow.left + 600, 39, leftArrow.right + 600, 63), pop, app, farList, farRows)
        assertEquals(900 - pop.width, left.at.x, "off the row's left end: $left")
        // The second half of the anomaly: the ▾ window's tree rows were registered in their column alone, so its bar's
        // list held the bar and nothing else — below the bar hid "no row of its level" and reached left, furthest from
        // the bottom right: over almost the whole window. A column's rows are its window's list's rows too.
        val windowRows = org.example.project.ui.CallerRows()
        val column = org.example.project.ui.CallerRows(windowRows)
        column.put("a", androidx.compose.ui.geometry.Rect(310f, 70f, 690f, 100f), 0)
        column.put("b", androidx.compose.ui.geometry.Rect(310f, 100f, 690f, 130f), 0)
        val toInt = { r: androidx.compose.ui.geometry.Rect -> IntRect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()) }
        assertEquals(2, windowRows.shown(toInt).size, "the column's rows are the window's")
        column.remove("a")
        assertEquals(1, windowRows.shown(toInt).size, "and leave it with the column")
        // A caller in the middle of its row keeps its spot above or below it.
        assertEquals(MenuFit(IntOffset(600, 250), IntSize(200, 150)), popupFit(IntRect(500, 400, 600, 430), IntSize(200, 150), app.let { IntRect(0, 0, 1000, 800) }, IntRect(200, 100, 900, 700), rowsOf(IntRect(200, 100, 900, 700))))
    }

    /**
     * `docs/general/window_row.md` § *caller* (user 2026-12-20, 18cf5377: *"sticking to the row of the caller (or the right-click
     * position or follows the mouse)"*): **a right-click's menu sticks to the point** — the point on its edge or inside —
     * hiding as little as possible of the row under the point, then nearest it, then the rest of the order.
     */
    @Test
    fun a_right_clicks_menu_sticks_to_its_point_by_the_order_of_general_md() {
        val app = IntRect(0, 0, 1000, 800)
        val list = IntRect(200, 100, 900, 700)
        val pop = IntSize(200, 150)
        // On the line between two rows: the row above it is the point's; below it, touching the point, hiding none of that
        // row; it hides rows of its level below, so on the right — its left on the point.
        assertEquals(MenuFit(IntOffset(500, 400), pop), pointFit(IntOffset(500, 400), pop, app, list, rowsOf(list)), "below the row, on the right")
        // Inside a row whose rows above are deeper: on the point, above it or below it hides half the row's height either way;
        // above hides none of its level, so above — its bottom on the point — as far left as it still has the point.
        assertEquals(MenuFit(IntOffset(300, 265), pop), pointFit(IntOffset(500, 415), pop, app, list, rowsOf(list) { if (it < 390) 1 else 0 }), "above, left")
        // Outside a list, near the bottom right corner: up and left of it.
        assertEquals(MenuFit(IntOffset(790, 640), pop), pointFit(IntOffset(990, 790), pop, app))
        // Too big for a corner at its size: its own size slid along the room with the point on it, at the top left — the
        // furthest from the bottom right, made no smaller.
        assertEquals(MenuFit(IntOffset(0, 0), IntSize(900, 700)), pointFit(IntOffset(500, 400), IntSize(900, 700), app))
        val random = kotlin.random.Random(1217)
        repeat(3000) {
            val point = IntOffset(random.nextInt(0, 1001), random.nextInt(0, 801))
            val size = IntSize(random.nextInt(20, 1100), random.nextInt(20, 900))
            val fit = pointFit(point, size, app, list, rowsOf(list) { random.nextInt(0, 3) })
            val r = IntRect(fit.at.x, fit.at.y, fit.at.x + fit.size.width, fit.at.y + fit.size.height)
            if (point.x in list.left..list.right && point.y in list.top until list.bottom) {
                val top = list.top + (point.y - list.top) / 30 * 30
                val rowTops = if ((point.y - list.top) % 30 == 0 && top > list.top) listOf(top - 30, top) else listOf(top)
                assertTrue(rowTops.any { t -> r.bottom >= t && r.top <= t + 30 && r.right >= list.left && r.left <= list.right }, "stuck to its row: $point $size -> $fit")
            }
            assertTrue(r.left >= 0 && r.top >= 0 && r.right <= 1000 && r.bottom <= 800, "in the app: $fit")
            assertTrue(fit.size.width <= size.width && fit.size.height <= size.height, "never larger: $fit")
        }
    }

}
