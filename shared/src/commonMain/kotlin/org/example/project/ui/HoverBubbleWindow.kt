package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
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
 * docs/general/window_row.md § caller (user 2026-12-21: *"The hover bubble does it but only once when appearing, then it keeps the
 * same position and size relative to the mouse position"*): **it is placed as it appears, then moves with the pointer over its
 * element** ([LocalFollowsCaller]). Its caller gives it **no search bar** ([ContextDomain.BUBBLE]).
 *
 * Composed where [at] is read from — [at] is in the coordinates of the layout this is composed in, at its top left.
 * [hover] holds it: the caller reports to it with `pinOnPress = false` (its own click is the caller's). **It can be neither
 * touched nor hovered over** (docs/general/window_row.md, user 2026-12-22: *"If the info bubble is too slow to follow the mouse, and
 * the mouse reaches it, the clicks and hovering behave like the info bubble doesn't exist"*): on Windows the pointer goes
 * through its window to what is under it (`AppDropdownMenu.jvm.kt`'s `ClickThrough`). Where it is drawn in the app's own
 * window (a phone, a browser, a scene), it steps from under the pointer as it is reached ([onPointerMoved]) and no press on
 * it reaches its rows ([untouchable]). It goes once the pointer has left its element ([MenuHoverTracker]), never takes the
 * keyboard as it opens, has **no scrollbar** and *"a style very space-optimized"* ([LocalInfoBubble]): as wide as its longest
 * line ([bubbleWidth]) and as tall as all it says.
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
    /** The colour of the mark before a row's text (its task's), by the row's id; a row with none has no mark. */
    marks: Map<String, Color> = emptyMap(),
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
    val width = bubbleWidth(rows, marks.keys)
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
                // Its rows are laid out at its own width: a text longer than the widest bubble wraps, none is cut.
                CompositionLocalProvider(LocalPopupChrome provides PopupChrome(rowsFrom = 0.dp), LocalFollowsCaller provides false, LocalPointRow provides null, LocalInfoBubble provides true) {
                    OptionSearchList(
                        name = "bubble:$name",
                        contextId = org.example.project.scheduler.domain.ContextDomain.menuContextId(org.example.project.scheduler.domain.ContextDomain.BUBBLE, rightClick = false),
                        options = SearchOptions(
                            options = rows, checked = null, onClick = {}, listName = name,
                            leading = if (marks.isEmpty()) null else { id -> marks[id]?.let { Box(Modifier.size(BUBBLE_MARK).background(it, RoundedCornerShape(2.dp))) } },
                        ),
                        onDismiss = onLeft,
                        // Shown by a hover: it leaves the keyboard where it is.
                        summoned = false,
                        // As tall as all it says: it has no scrollbar.
                        modifier = Modifier.untouchable().width(width),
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

/**
 * What is drawn here is an info bubble (docs/general/window_row.md § window attributes): *"it is the only window that can't be touched
 * or hovered over"*, *"no scrollbar, because the window can't be hovered over"*, *"a style very space-optimized"* — so no
 * scrollbar nor the room of one, no gap kept for what it does not show, no row shown as the selected one.
 */
internal val LocalInfoBubble = androidx.compose.runtime.staticCompositionLocalOf { false }

/** The widest a bubble opens: room for a sentence a line. A longer text wraps. */
internal val BUBBLE_MOST_WIDTH = 360.dp

/** The side of the colour mark before a bubble's text. */
private val BUBBLE_MARK = 10.dp

/**
 * How wide a bubble opens: **as wide as its longest line**, its mark ([marked]) and its row's padding with it, never wider than
 * [BUBBLE_MOST_WIDTH].
 */
@Composable
private fun bubbleWidth(rows: List<Pair<String, String>>, marked: Set<String>): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    return remember(rows, marked, style, density) {
        with(density) {
            val widest = rows.maxOf { (id, text) ->
                measurer.measure(text, style).size.width + (if (id in marked) BUBBLE_MARK + RESULT_ROW_GAP else 0.dp).roundToPx()
            }
            // A pixel over: a width rounded down would wrap the very line it is measured on.
            ((widest + 1).toDp() + RESULT_ROW_PADDING * 2).coerceAtMost(BUBBLE_MOST_WIDTH)
        }
    }
}

