package org.example.project.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties

/**
 * **Every menu of the app** — a right-click contextual menu, a drop-down — and the ONE way to open one
 * (`docs/invariants/popups.md`): material's `DropdownMenu`, with its parameters and its anchoring (the menu hangs
 * from the layout it is declared in, moved by [offset]).
 *
 * On the desktop a menu is an OS window of its own, owned by the app's window (`AppDropdownMenu.jvm.kt`): placed and sized
 * inside the app window's edges (user rule 2026-11-16, *"No window must appear outside the app"*), and it stands above the app and under whatever stands above the app — user rule
 * 2026-11-15, *"I want the search windows to never appear above what is supposed to be above the app (like the
 * Firefox's picture-in-picture)"*, which took back the 2026-10-13 rule that menus be over it too. Everywhere else (a phone, a browser, a
 * headless scene) it is drawn in the window ([InWindowMenu]), placed by the same rule.
 *
 * Never call material's `DropdownMenu` directly: a menu that does is bound by the app window's edges.
 */
@Composable
expect fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    properties: PopupProperties = PopupProperties(focusable = true),
    /**
     * Opens the menu AT THE POINTER, not on the layout it is declared in — a right-click menu of a row that is much
     * wider than the menu, where "under the row, at its left" is far from the hand ([LocalRowMenusAtPointer]). The
     * desktop's alone: where there is no pointer (a finger), the menu hangs from its layout as ever.
     */
    atPointer: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
)

/**
 * User rule 2026-10-13 (*"for the elements in the result list of the Search window, the menu still appears at the
 * left of the element instead of the mouse position"*): **whether the right-click menu of a ROW opens at the
 * pointer**. True inside the Search window, whose rows run the whole width of a list — a result's, an added
 * element's, and the task rows it borrows from the task tree. False elsewhere: a cell of the tree is hardly wider than
 * its menu, which stays under the cell.
 */
val LocalRowMenusAtPointer = androidx.compose.runtime.compositionLocalOf { false }

/**
 * docs/general/window_row.md § caller (user 2026-12-21: *"The hover bubble does it but only once when appearing, then it keeps the
 * same position and size relative to the mouse position"*): **a pop-up whose caller is the pointer is placed once and then
 * moves with its anchor** ([FollowedPlace]), for as long as it is open — where every other pop-up is placed while it opens
 * and then stays (anomaly 2026-11-27). True for the hover bubbles alone ([HoverBubbleWindow]): their anchor is the pointer,
 * moved by their element's own pointer moves.
 */
val LocalFollowsCaller = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * Where a pop-up that follows the pointer ([LocalFollowsCaller]) was placed as it appeared: how far from the pointer, and
 * the size it was given for the size it [wanted]. It stands there from the pointer until it wants another size — other
 * text, which its size no longer holds — and is then placed again. At a side of the app it stops there: *"It must never be
 * hidden by the sides of the app"*.
 */
internal class FollowedPlace {
    private var offset = androidx.compose.ui.unit.IntOffset.Zero
    private var given = androidx.compose.ui.unit.IntSize.Zero
    private var wanted: androidx.compose.ui.unit.IntSize? = null

    fun at(
        pointer: androidx.compose.ui.unit.IntOffset,
        wants: androidx.compose.ui.unit.IntSize,
        /** The app's: null where it cannot be read. */
        area: androidx.compose.ui.unit.IntRect?,
        place: () -> MenuFit,
    ): MenuFit {
        if (wanted == wants) {
            val at = pointer + offset
            if (area == null) return MenuFit(at, given)
            return MenuFit(
                androidx.compose.ui.unit.IntOffset(
                    at.x.coerceAtMost(area.right - given.width).coerceAtLeast(area.left),
                    at.y.coerceAtMost(area.bottom - given.height).coerceAtLeast(area.top),
                ),
                given,
            )
        }
        return place().also {
            offset = it.at - pointer
            given = it.size
            wanted = wants
        }
    }
}

/**
 * docs/general/window_row.md § caller: **the row a point caller stands in, where it is no row of a list** — in the pixels of the
 * window the pop-up hangs from (its content, as `boundsInWindow`): a hover bubble gives the element under the pointer
 * ([HoverBubbleWindow]), read as it is placed ([pointFit]'s `row`). Null: none given, the rows of the list are read.
 */
val LocalPointRow = androidx.compose.runtime.staticCompositionLocalOf<(() -> androidx.compose.ui.geometry.Rect?)?> { null }

/**
 * `docs/general/window_row.md` § *caller* (anomaly 2026-12-17: three clicks after a deploy found a pop-up over its caller's window,
 * and no test could have seen it — every menu drawn in a scene, on a phone or in a browser was material's, placed by
 * material's own rule): **a menu drawn inside its window, placed by the app's one rule** — [popupFit] for a caller's
 * pop-up, stuck to the caller's row and never over it; [pointFit] for a menu opened at a [point] (a right-click). The
 * room is the window it is drawn in; the list and the rows are the caller's ([LocalCallerList], [LocalCallerRows]), in
 * that window's pixels, as [popupFit] reads them on the desktop. Shrunk where the room makes it, its content laid out
 * within the size it is given (it scrolls, never cut).
 *
 * What every platform without menu windows draws ([AppDropdownMenu]'s actuals), and the desktop where there is no window
 * to hang a menu window from (a headless scene: what the tests see is what the app places).
 */
@Composable
internal fun InWindowMenu(
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    offset: DpOffset,
    properties: PopupProperties,
    /** A right-click's point, in the window's pixels (the right press just heard, [InWindowPresses]); null: a caller's pop-up. */
    point: androidx.compose.ui.geometry.Offset? = InWindowPresses.justRight(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val list = LocalCallerList.current
    val rows = LocalCallerRows.current
    val opener = LocalPopupOpener.current
    val dismiss = androidx.compose.runtime.rememberUpdatedState(onDismissRequest)
    val offsetPx = with(density) { androidx.compose.ui.unit.IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) }
    // The size it is given where the room makes it smaller than it wants, read by its content's layout.
    var cap by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.unit.IntSize?>(null) }
    // Read once, as it opens: a later press is no right-click of this menu. A pop-up following its caller (a hover
    // bubble, [LocalFollowsCaller]) is no right-click's, even one opened just after a right press: its anchor is its caller.
    val follows = LocalFollowsCaller.current
    val opened = androidx.compose.runtime.remember { point?.takeUnless { follows } }
    // The row the point stands in, where its caller gives it (a hover bubble: the element under the pointer).
    val pointRow = LocalPointRow.current
    val followed = androidx.compose.runtime.remember { FollowedPlace() }
    val provider = androidx.compose.runtime.remember(list, rows, opened, offsetPx, density, pointRow, follows) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                val area = androidx.compose.ui.unit.IntRect(0, 0, windowSize.width, windowSize.height)
                val toInt = { r: androidx.compose.ui.geometry.Rect -> androidx.compose.ui.unit.IntRect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()) }
                val listOn = list?.invoke()?.let(toInt)
                val rowsOn = rows?.shown(toInt).orEmpty()
                val wanted = androidx.compose.ui.unit.IntSize(maxOf(1, popupContentSize.width), maxOf(1, popupContentSize.height))
                val rowOn = pointRow?.invoke()?.let(toInt)
                val fit = if (opened != null) {
                    pointFit(androidx.compose.ui.unit.IntOffset(opened.x.toInt(), opened.y.toInt()), wanted, area, listOn, rowsOn, least = popupLeast(density.density))
                } else if (follows || rowOn != null) {
                    // Following the mouse (a hover bubble): a point caller, stuck to the point ([pointFit]) as it appears.
                    val at = anchorBounds.translate(offsetPx).let { androidx.compose.ui.unit.IntOffset(it.left, it.top) }
                    val place = { pointFit(at, wanted, area, listOn, rowsOn, least = popupLeast(density.density), row = rowOn) }
                    if (follows) followed.at(at, wanted, area, place) else place()
                } else {
                    popupFit(anchorBounds.translate(offsetPx), wanted, area, listOn, rowsOn, least = popupLeast(density.density))
                }
                val shrunk = fit.size.takeIf { it.width < wanted.width || it.height < wanted.height }
                if (shrunk != null && shrunk != cap) cap = shrunk
                return fit.at
            }
        }
    }
    androidx.compose.ui.window.Popup(
        popupPositionProvider = provider,
        // A press on its opener is that opener's click to answer (anomaly 2026-11-20, [PopupOpener]).
        onDismissRequest = { if (!PopupOpeners.pressAnsweredBy(opener)) dismiss.value() },
        properties = properties,
    ) {
        val capped = Modifier.recordsPresses().layout { measurable, constraints ->
            val c = cap
            val placeable = measurable.measure(
                if (c == null) constraints
                else constraints.copy(
                    minWidth = minOf(constraints.minWidth, c.width), maxWidth = minOf(constraints.maxWidth, c.width),
                    minHeight = minOf(constraints.minHeight, c.height), maxHeight = minOf(constraints.maxHeight, c.height),
                ),
            )
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalPopupOpener provides null, LocalInCallerRow provides false) {
            if (LocalBareMenu.current) {
                Box(capped.reportsHover(LocalMenuHover.current)) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalBareMenu provides false) {
                        Column(modifier = modifier, content = content)
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = capped.reportsHover(LocalMenuHover.current),
                ) {
                    // Material's own menu column: the caller's modifier, the menu's padding, as wide as its widest entry.
                    Column(
                        modifier = modifier.padding(vertical = 8.dp).width(IntrinsicSize.Max).verticalScrollWithBar(rememberScrollState()),
                        content = content,
                    )
                }
            }
        }
    }
}
