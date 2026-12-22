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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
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
 * [hover] holds it: the caller reports to it with `pinOnPress = false` (its own click is the caller's). **It can be neither
 * touched nor hovered over** (docs/general/window_row.md, user 2026-12-22: *"If the info bubble is too slow to follow the mouse, and
 * the mouse reaches it, the clicks and hovering behave like the info bubble doesn't exist"*): on Windows the pointer goes
 * through its window to what is under it (`AppDropdownMenu.jvm.kt`'s `ClickThrough`). Where it is drawn in the app's own
 * window (a phone, a browser, a scene), it steps from under the pointer as it is reached ([onPointerMoved]) and no press on
 * it reaches its rows ([untouchable]). It goes once the pointer has left its element ([MenuHoverTracker]), never takes the
 * keyboard as it opens, and has **no scrollbar** ([LocalListScrollbarShown]): opened at the height of all it says.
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
    /**
     * The pointer moved over the bubble itself, at this point of the layout [at] is read in: the caller takes it as its
     * new [at]. Anomaly 2026-12-20 (*"the info bubble in the calendar is not following the mouse"*): standing against the
     * pointer, the bubble is under it after any move toward it, and its element then hears no move — it stood still.
     */
    onPointerMoved: (Offset) -> Unit,
    /**
     * docs/general/window_row.md § caller: **the row the pointer is in**, in the coordinates [at] is read in, where it is no row
     * of a list (a calendar block: the element under the pointer). The bubble sticks to it, hiding the least of it, then
     * stands nearest the pointer ([pointFit]). Null: the row under the pointer is read off the list it stands in.
     */
    row: androidx.compose.ui.geometry.Rect? = null,
) {
    if (rows.isEmpty()) return
    // The layout [at] is said in, to read a move over the bubble (another window, on the desktop) in its terms.
    val callerSpace = androidx.compose.runtime.remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val bubbleSpace = androidx.compose.runtime.remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    val moved = androidx.compose.runtime.rememberUpdatedState(onPointerMoved)
    val rowNow = androidx.compose.runtime.rememberUpdatedState(row)
    // [row] in the pixels of the window the bubble hangs from, read as it is placed ([LocalPointRow]).
    val rowInWindow: () -> androidx.compose.ui.geometry.Rect? = {
        val r = rowNow.value
        val caller = callerSpace[0]?.takeIf { it.isAttached }
        if (r == null || caller == null) null
        else androidx.compose.ui.geometry.Rect(caller.localToWindow(r.topLeft), caller.localToWindow(r.bottomRight))
    }
    val movedOver = { local: Offset ->
        val bubble = bubbleSpace[0]?.takeIf { it.isAttached }
        val caller = callerSpace[0]?.takeIf { it.isAttached }
        val mapped = if (bubble != null && caller != null) runCatching { caller.screenToLocal(bubble.localToScreen(local)) } else null

        mapped?.getOrNull()?.let { moved.value(it) }
    }
    // The caller: a point, of no size, at the pointer.
    Box(
        Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(0.dp)
            .onGloballyPositioned { callerSpace[0] = it.parentLayoutCoordinates },
    ) {
        CompositionLocalProvider(
            LocalBareMenu provides true, LocalMenuHover provides hover, LocalFollowsCaller provides true,
            LocalPointRow provides rowInWindow.takeIf { row != null },
        ) {
            AppDropdownMenu(
                expanded = true,
                onDismissRequest = onLeft,
                // docs/general/window_row.md (user 2026-12-20): *"The info bubble is the only window that can't be touched"* — a
                // press on it pins nothing ([untouchable] below takes the rest).
                modifier = Modifier.reportsHover(hover, pinOnPress = false)
                    .onGloballyPositioned { bubbleSpace[0] = it }
                    // docs/general/window_row.md § caller: its caller is where the pointer is NOW, over the bubble too.
                    // Entering it is the first move over it: both are a move of its caller.
                    .onPointerEventCompat(PointerEventType.Enter) { event -> movedOver(event.changes.first().position) }
                    .onPointerEventCompat(PointerEventType.Move) { event -> movedOver(event.changes.first().position) },
                properties = PopupProperties(focusable = false),
            ) {
                // What opens inside it (a row's menu) is placed as any pop-up: only the bubble follows its caller.
                CompositionLocalProvider(LocalPopupChrome provides PopupChrome(), LocalFollowsCaller provides false, LocalPointRow provides null, LocalListScrollbarShown provides false) {
                    val lines = rows.sumOf { (_, text) -> 1 + text.length / BUBBLE_CHARS_PER_LINE }
                    val height = BUBBLE_FRAME_HEIGHT + RESULT_ROW_HEIGHT * lines
                    OptionSearchList(
                        name = "bubble:$name",
                        contextId = org.example.project.scheduler.domain.ContextDomain.menuContextId(org.example.project.scheduler.domain.ContextDomain.BUBBLE, rightClick = false),
                        options = SearchOptions(options = rows, checked = null, onClick = {}, leading = leading, listName = name),
                        onDismiss = onLeft,
                        // Shown by a hover: it leaves the keyboard where it is.
                        summoned = false,
                        modifier = Modifier.untouchable().width(width).height(height),
                    )
                }
            }
        }
    }
}

/**
 * docs/general/window_row.md (user 2026-12-20): *"The info bubble is the only window that can't be touched (in case it is too slow
 * to follow the mouse)"* — **no press, release or wheel on a bubble reaches anything in it**: no row's click or menu, no
 * background menu (so no "Show the header"), no edge's resize or head's drag. Taken on the way down ([PointerEventPass.Initial]),
 * before any of its rows hears it; the pointer's moves go on, the bubble following them ([HoverBubbleWindow]'s `onPointerMoved`).
 */
internal fun Modifier.untouchable(): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press || event.type == PointerEventType.Release || event.type == PointerEventType.Scroll) {
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }

/** Whether a Search window's list shows its scrollbar: not a bubble's, *"because the window can't be hovered over"*. */
internal val LocalListScrollbarShown = androidx.compose.runtime.staticCompositionLocalOf { true }

/** How wide a bubble's window opens: room for a sentence a line. */
internal val BUBBLE_WIDTH = 360.dp

/** Roughly how many characters a line of a bubble's row holds at [BUBBLE_WIDTH]: what its height is opened for. */
private const val BUBBLE_CHARS_PER_LINE = 42

/**
 * What a bubble's window takes above and below its rows: the Search window's own padding around its list (8 + 10 dp each
 * side, measured in a scene). With no search bar to take it, a height of its rows alone left them 2 px (`PopupRapidClickTest`).
 */
private val BUBBLE_FRAME_HEIGHT = 36.dp
