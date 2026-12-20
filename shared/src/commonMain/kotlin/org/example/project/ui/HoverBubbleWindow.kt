package org.example.project.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

/**
 * User 2026-12-18 (*"hover bubbles must be windows like any other"*; docs/general/window_row.md § caller, the point exception taken
 * back the same day): **every hover bubble of the app is a pop-up window** — a Search window listing what the bubble says
 * as its rows ([OptionSearchList]), in a menu window ([AppDropdownMenu]) placed by docs/general/window_row.md § caller like every
 * other pop-up: its caller is the POINTER ([at], a caller of no size, [pointFit] through [popupFit]), so it sticks to
 * the row under the pointer and hides as little of it as possible, then stands as near the pointer as it can. The
 * calendar's bubble and [InfoHint] both draw it; there is no other.
 *
 * docs/general/window_row.md § caller (user 2026-12-20: *"the current position of the mouse (e.g. the info bubble)"*): its caller
 * is where the pointer is NOW, so **it is placed again at every move of the pointer over its element** ([LocalFollowsCaller]),
 * never left where it opened as other pop-ups are. Once the pointer has crossed into it, its element reports no move and
 * it stays where it is. Its caller gives it **no search bar** ([ContextDomain.BUBBLE]).
 *
 * Composed where [at] is read from — [at] is in the coordinates of the layout this is composed in, at its top left.
 * [hover] holds it: the caller reports to it with `pinOnPress = false` (its own click is the caller's), the bubble's
 * surface with a press pinning it — as a hover pop-up ([HoverPopupRow]), the pointer may cross from the caller into it
 * and it stays; it goes once the pointer has left both ([MenuHoverTracker]), or, pinned, once the keyboard goes to a
 * window not its own. It never takes the keyboard as it opens.
 */
@Composable
internal fun HoverBubbleWindow(
    /** What bubble this is, in a few words: the list's id ends with it. */
    name: String,
    at: Offset,
    /** Its rows: an id each and what it says. */
    rows: List<Pair<String, String>>,
    hover: MenuHoverTracker,
    onLeft: () -> Unit,
    /** A mark before a row's text (a task's colour), by its id; null, none. */
    leading: (@Composable (String) -> Unit)? = null,
    width: Dp = BUBBLE_WIDTH,
) {
    if (rows.isEmpty()) return
    // The caller: a point, of no size, at the pointer.
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(0.dp)) {
        CompositionLocalProvider(LocalBareMenu provides true, LocalMenuHover provides hover, LocalFollowsCaller provides true) {
            AppDropdownMenu(
                expanded = true,
                onDismissRequest = onLeft,
                modifier = Modifier.reportsHover(hover),
                properties = PopupProperties(focusable = false),
            ) {
                // What opens inside it (a row's menu) is placed as any pop-up: only the bubble follows its caller.
                CompositionLocalProvider(LocalPopupChrome provides PopupChrome(), LocalFollowsCaller provides false) {
                    val lines = rows.sumOf { (_, text) -> 1 + text.length / BUBBLE_CHARS_PER_LINE }
                    val height = (BUBBLE_FRAME_HEIGHT + RESULT_ROW_HEIGHT * lines).coerceAtMost(OPTION_MENU_MAX_HEIGHT)
                    OptionSearchList(
                        name = "bubble:$name",
                        contextId = org.example.project.scheduler.domain.ContextDomain.menuContextId(org.example.project.scheduler.domain.ContextDomain.BUBBLE, rightClick = false),
                        options = SearchOptions(options = rows, checked = null, onClick = {}, leading = leading, listName = name),
                        onDismiss = onLeft,
                        // Shown by a hover: it leaves the keyboard where it is.
                        summoned = false,
                        modifier = Modifier.width(width).height(height),
                    )
                }
            }
        }
    }
}

/** How wide a bubble's window opens: room for a sentence a line. */
internal val BUBBLE_WIDTH = 360.dp

/** Roughly how many characters a line of a bubble's row holds at [BUBBLE_WIDTH]: what its height is opened for. */
private const val BUBBLE_CHARS_PER_LINE = 42

/**
 * What a bubble's window takes above and below its rows: the Search window's own padding around its list (8 + 10 dp each
 * side, measured in a scene). With no search bar to take it, a height of its rows alone left them 2 px (`PopupRapidClickTest`).
 */
private val BUBBLE_FRAME_HEIGHT = 36.dp
