package org.example.project

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.ui.CustomMenuButtons
import org.example.project.ui.FollowedPlace
import org.example.project.ui.MenuFit
import org.example.project.ui.PlacementProblem
import org.example.project.ui.placeByGeneralMd

/**
 * docs/general/window_row.md § *caller* (user 2026-12-21): *"as far away as possible from the bottom right (this one can be
 * activated or not via a switch button by default in the left-side menu of "task scheduler")"*, and *"The hover bubble does
 * it but only once when appearing, then it keeps the same position and size relative to the mouse position"*.
 */
class PopupsFarFromBottomRightTest {
    private val app = IntRect(0, 0, 1000, 800)

    @Test
    fun off_a_pop_up_no_longer_flees_the_bottom_right_and_every_other_rule_stands() {
        val row = IntRect(300, 390, 700, 410)
        val size = IntSize(200, 150)
        fun fit(far: Boolean, at: IntRect = row) = placeByGeneralMd(
            PlacementProblem(app, size, IntSize(50, 50), stick = at, ownRow = at, reach = at, level = emptyList(), farFromBottomRight = far),
        )
        val on = fit(true)
        val off = fit(false)
        fun distance(f: MenuFit) = (app.right - f.at.x).let { it * it } + (app.bottom - f.at.y).let { it * it }
        assertTrue(distance(on) > distance(off), "on, as far as can be from the bottom right: $on; off, no reason to be: $off")
        val shown = IntRect(on.at, on.size)
        assertTrue(shown.right <= row.left || shown.bottom <= row.top, "hiding none of the caller's row: $on")
        // Off, where a menu usually opens: whole, under its caller from its start; at a point, below and right of it.
        assertEquals(MenuFit(IntOffset(300, 410), size), off)
        assertEquals(MenuFit(IntOffset(500, 400), size), fit(false, IntRect(500, 400, 500, 400)))
        // Every other rule stands: no room below, it opens above, hiding none of the row.
        assertEquals(MenuFit(IntOffset(300, 600), size), fit(false, IntRect(300, 750, 700, 770)))
    }

    @Test
    fun the_bubble_is_placed_once_then_keeps_its_place_and_size_from_the_pointer() {
        val followed = FollowedPlace()
        var placed = 0
        fun at(x: Int, y: Int, wants: IntSize) = followed.at(IntOffset(x, y), wants, app) {
            placed++
            MenuFit(IntOffset(x - 100, y - 40), IntSize(100, 40))
        }
        val text = IntSize(120, 40)
        assertEquals(MenuFit(IntOffset(400, 260), IntSize(100, 40)), at(500, 300, text))
        assertEquals(MenuFit(IntOffset(870, 5), IntSize(100, 40)), at(970, 45, text))
        assertEquals(MenuFit(IntOffset(0, 300), IntSize(100, 40)), at(10, 340, text), "never hidden by the app's side")
        assertEquals(MenuFit(IntOffset(400, 260), IntSize(100, 40)), at(500, 300, text), "back, its place from the pointer is the same")
        assertEquals(1, placed)
        // Another text wants another size: it is another bubble, placed as it appears.
        at(10, 340, IntSize(80, 60))
        assertEquals(2, placed)
    }

    @Test
    fun the_switch_is_this_devices_kept_on_it_on_by_default_and_undone_as_one_unit() {
        val state = SchedulerState.empty()
        assertTrue(state.popupsFarFromBottomRight)
        val off = SchedulerReducer.reduce(state, SchedulerIntent.SetPopupsFarFromBottomRight(false))
        assertFalse(SchedulerStateCodec.decode(SchedulerStateCodec.encode(off))!!.popupsFarFromBottomRight)
        // A payload written before it existed: on, as pop-ups were placed.
        val older = SchedulerStateCodec.encode(state.copy(popupsFarFromBottomRight = false)).replace(Regex(",?\"popupsFarFromBottomRight\":false"), "")
        assertFalse("popupsFarFromBottomRight" in older)
        assertTrue(SchedulerStateCodec.decode(older)!!.popupsFarFromBottomRight)
        assertEquals(SchedulerStateCodec.syncFingerprint(state), SchedulerStateCodec.syncFingerprint(state.copy(popupsFarFromBottomRight = false)))
        assertFalse(state.withLocalViewStateFrom(off).popupsFarFromBottomRight)
    }

    @Test
    fun it_is_in_the_schedulers_menu_and_given_once_to_a_menu_made_before() {
        val id = CustomMenuButtons.POPUPS_SWITCH.id
        assertTrue(CustomMenuButtons.POPUPS_SWITCH in CustomMenuButtons.DEFAULTS)
        assertFalse(CustomMenuButtons.POPUPS_SWITCH in CustomMenuButtons.CLAUDE_LOGS_DEFAULTS + CustomMenuButtons.SETTINGS_DEFAULTS)
        val before = CustomMenuButtons.encode(CustomMenuButtons.DEFAULTS.filterNot { it.id == id }).replace(",\"popupsSwitchSeeded\":true", "")
        val given = CustomMenuButtons.decode(before)
        assertEquals(CustomMenuButtons.DEFAULTS.map { it.id }, given.map { it.id })
        val removed = CustomMenuButtons.removed(given, id)
        assertEquals(removed, CustomMenuButtons.decode(CustomMenuButtons.encode(removed)), "removed, it stays removed")
    }
}
