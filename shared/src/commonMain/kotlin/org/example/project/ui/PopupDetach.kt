package org.example.project.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * User rule 2026-11-15: *"I click on show the header for a pop-up window, but it doesn't show the usual header with the
 * buttons to save, duplicate, resize… When the user does this, they can drag it somewhere. When a pop-up window gets the
 * position of the side that is stuck to the caller change, it gets shown in the [window bar] and all its children
 * windows disappear."* — **a pop-up dragged by its head, or asked by one of its head's window buttons, becomes a window
 * of the app**: the window it is the pop-up form of, where the pop-up stood, listed in the window bar; its child pop-ups
 * close as the drag starts, and the pop-up itself as the window opens.
 *
 * **What the pop-up's own window can do** while its head is dragged — given by the platform's menu (the desktop's, a
 * window of its own); null where a menu is drawn in the app's window, and then the head has no window buttons.
 */
interface PopupWindowControl {
    /** The drag of the head starts: the pop-up stops being placed beside what opened it, and follows the pointer. */
    fun startDrag()

    /**
     * The drag of the head starts where no window of the app can take the pop-up's place: it stays one, moved by [drag] — by the
     * [travelled] the pointer has gone since the press already, in its window's px.
     */
    fun startMove(travelled: Offset)

    /** The pointer moved, the button held, or let it go ([ends]): the pop-up's window follows it (read off the screen, not the content). */
    fun drag(ends: Boolean = false)

    /**
     * How far the pointer moved on the screen since the drag started or since the last call, in the app window's px.
     * Anomaly 2026-11-15 (*"the focused window disappeared"*): the pop-up's window steps off screen as its drag makes it
     * its window, and the pointer read in it jumped by as much — the window it became was carried that far.
     */
    fun pointerMoved(): Offset

    /** Where the pop-up stands, in pixels of the app window's content; null where it cannot be told. */
    fun boundsInApp(): Rect?
}

/** An edge of a pop-up, the one a drag resizes it by ([PopupResizer.resizeBy]). */
enum class PopupEdge {
    Left, Top, Right, Bottom;

    /** The edge that stays while this one is dragged. */
    val opposite: PopupEdge
        get() = when (this) {
            Left -> Right
            Top -> Bottom
            Right -> Left
            Bottom -> Top
        }

    /** The size a pop-up [from] large is made by this edge dragged [dx], [dy]: never under [POPUP_HAND_LEAST_WIDTH] x [POPUP_HAND_LEAST_HEIGHT]. */
    fun dragged(from: androidx.compose.ui.unit.IntSize, dx: Int, dy: Int): androidx.compose.ui.unit.IntSize {
        fun wide(w: Int) = maxOf(w, minOf(from.width, POPUP_HAND_LEAST_WIDTH))
        fun tall(h: Int) = maxOf(h, minOf(from.height, POPUP_HAND_LEAST_HEIGHT))
        return when (this) {
            Left -> androidx.compose.ui.unit.IntSize(wide(from.width - dx), from.height)
            Right -> androidx.compose.ui.unit.IntSize(wide(from.width + dx), from.height)
            Top -> androidx.compose.ui.unit.IntSize(from.width, tall(from.height - dy))
            Bottom -> androidx.compose.ui.unit.IntSize(from.width, tall(from.height + dy))
        }
    }
}

/** The least the user's hand makes a pop-up ([PopupEdge.dragged]), a smaller one staying as it is. */
private const val POPUP_HAND_LEAST_WIDTH = 120
private const val POPUP_HAND_LEAST_HEIGHT = 80

/**
 * `docs/general/window_row.md`: *"Every window is resizable"* — **a pop-up resized where it stands**, given by what hosts it (the
 * desktop's menu window, the field pop-ups' layer).
 */
interface PopupResizer {
    /**
     * The edges of the pop-up that touch its caller (its caller's row, or a right-click's point): one dragged, the pop-up
     * comes off its caller and is a window (user rule 2026-11-15: *"When a pop-up window gets the position of the side that
     * is stuck to the caller change, it gets shown in the [window bar]"*).
     */
    fun stuckEdges(): Set<PopupEdge>

    /** A drag of one of its edges starts: the size it is dragged from is the one it is shown at. */
    fun resizeStarts() = Unit

    /** Its [edge] dragged by [delta] (pixels), the opposite edge staying: it stays a pop-up, at that size, where it is. */
    fun resizeBy(edge: PopupEdge, delta: Offset)

    /**
     * The size the user's hand gave it, in its content's pixels, read as it is laid out ([popupSize]): that wide, and at most
     * that tall — *"The pop-up window must never be bigger than its list."* Null: never resized.
     */
    val asked: androidx.compose.ui.unit.IntSize? get() = null
}

val LocalPopupResizer = staticCompositionLocalOf<PopupResizer?> { null }

/**
 * `docs/general/window_row.md` § *Pop-up windows* (*"The pop-up window must never be bigger than its list"*): **the size of a pop-up** —
 * [width] wide, as tall as the rows it lists now ([SectionsLayout]), at most [most] tall, past which its list scrolls. Resized
 * by the user ([PopupResizer.asked]), as wide and at most as tall as they made it.
 *
 * Its resizer is read where the size is asked for, the pop-up's host around it: the Search window the size is given to has
 * none for what it holds (`LocalPopupResizer provides null`), and a size read in there was never the hand's — widened by
 * an edge, a menu's window left an empty strip beside its list.
 */
@androidx.compose.runtime.Composable
internal fun androidx.compose.ui.Modifier.popupSize(
    width: androidx.compose.ui.unit.Dp,
    most: androidx.compose.ui.unit.Dp,
): androidx.compose.ui.Modifier {
    val resizer = LocalPopupResizer.current
    return then(
        androidx.compose.runtime.remember(resizer, width, most) {
            androidx.compose.ui.Modifier.layout { measurable, constraints ->
                val hand = resizer?.asked
                val w = (hand?.width ?: width.roundToPx()).coerceIn(constraints.minWidth, constraints.maxWidth)
                val h = (hand?.height ?: most.roundToPx()).coerceIn(constraints.minHeight, constraints.maxHeight)
                val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w, maxHeight = h))
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
        },
    )
}

/** [popupSize] at its context's size ([contextSize]): its width, and the most it is tall. */
@androidx.compose.runtime.Composable
internal fun androidx.compose.ui.Modifier.popupSize(size: org.example.project.scheduler.domain.SearchDomain.WindowSize): androidx.compose.ui.Modifier =
    popupSize(size.widthDp.dp, size.heightDp.dp)

/**
 * `docs/general/window_row.md`: *"Every window is resizable and movable"* — **the four edges of a pop-up**, each a strip a drag resizes
 * it by: an edge touching its caller ([PopupResizer.stuckEdges]) makes it a window, carried on by that drag
 * ([onStuckEdge] → [DetachedDrag.resizeBy]); any other resizes it where it stands ([PopupResizer.resizeBy]).
 *
 * A strip lies over the window's margin, which is its background still: § *Right-click menus*, *"a right-click on the background
 * gives the same right click menu"* ([onMenu]).
 */
@androidx.compose.runtime.Composable
internal fun androidx.compose.foundation.layout.BoxScope.PopupResizeEdges(
    resizer: PopupResizer,
    /** The screen's pointer move since the last call, where the pop-up is a window of its own ([PopupWindowControl.pointerMoved]). */
    screenPointer: (() -> Offset)?,
    /** A stuck edge's drag starts: the window it becomes, or null where it cannot become one (then it resizes in place). */
    onStuckEdge: (PopupEdge) -> DetachedDrag?,
    onMenu: () -> Unit,
) {
    val latest = androidx.compose.runtime.rememberUpdatedState(resizer)
    val latestPointer = androidx.compose.runtime.rememberUpdatedState(screenPointer)
    val latestStuck = androidx.compose.runtime.rememberUpdatedState(onStuckEdge)
    val latestMenu = androidx.compose.runtime.rememberUpdatedState(onMenu)
    val thickness = 5.dp
    for (edge in PopupEdge.entries) {
        val horizontal = edge == PopupEdge.Left || edge == PopupEdge.Right
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier
                .align(
                    when (edge) {
                        PopupEdge.Left -> androidx.compose.ui.Alignment.CenterStart
                        PopupEdge.Right -> androidx.compose.ui.Alignment.CenterEnd
                        PopupEdge.Top -> androidx.compose.ui.Alignment.TopCenter
                        PopupEdge.Bottom -> androidx.compose.ui.Alignment.BottomCenter
                    },
                )
                .then(
                    if (horizontal) androidx.compose.ui.Modifier.fillMaxHeight().width(thickness)
                    else androidx.compose.ui.Modifier.fillMaxWidth().height(thickness),
                )
                .pointerHoverIcon(if (horizontal) horizontalResizePointerIcon() else verticalResizePointerIcon())
                .then(org.example.project.scheduler.ui.contextMenuModifier(enabled = true, key = edge) { latestMenu.value() })
                .pointerInput(edge) {
                    var window: DetachedDrag? = null
                    detectDragGestures(
                        onDragStart = {
                            window = if (edge in latest.value.stuckEdges()) latestStuck.value(edge) else null
                            latest.value.resizeStarts()
                        },
                        onDrag = { change, delta ->
                            change.consume()
                            val made = window
                            if (made != null) made.resizeBy(edge, latestPointer.value?.invoke()?.takeIf { it != Offset.Zero } ?: delta)
                            else latest.value.resizeBy(edge, delta)
                        },
                        onDragEnd = {
                            // Let go: the pointer's last move, which a window moving with it does not say (its left and top edges).
                            if (window == null) latest.value.resizeBy(edge, Offset.Zero)
                            window?.done?.invoke()
                            window = null
                        },
                        onDragCancel = { window?.done?.invoke(); window = null },
                    )
                },
        )
    }
}

val LocalPopupWindowControl = staticCompositionLocalOf<PopupWindowControl?> { null }

/** What a pop-up's head asked the window it becomes to be ([PopupDetacher.detach]): the head's buttons, or a drag. */
enum class DetachedAs { Moved, Duplicated, FillWidth, FillHeight, Reduced, Maximized, AddedToMenu }

/**
 * `App`'s side of a pop-up becoming a window: whether the ▾ configurations tree of the Search window [canDetach] names
 * may become its Search configurations window, and [detach] — that window opened (or brought back) at [Rect] (pixels
 * of the app window's content), then as the head's button asked. [detachSearch]: a Search pop-up (a field's, the "List
 * of parents") opened as a Search window of the app with its configuration, there.
 */
class PopupDetacher(
    val canDetach: (searchId: String) -> Boolean,
    val detach: (searchId: String, bounds: Rect, how: DetachedAs, name: String?) -> DetachedDrag,
    val detachSearch: (config: org.example.project.scheduler.domain.SearchDomain.Config, bounds: Rect, how: DetachedAs, name: String?, parts: SearchSplits?) -> DetachedDrag,
    /**
     * Anomaly 2026-11-25 (*"I right-clicked on a md row, which opened window B, then … show header, but the header doesn't
     * have the buttons to maximize or save the window … and when I drag it it disappear"*): a pop-up whose rows are GIVEN
     * (a menu's entries, [SearchOptions]) becomes a Search window of the app listing those very rows, for as long as the app
     * runs ([detachSearch] for the rest).
     */
    val detachGiven: (config: org.example.project.scheduler.domain.SearchDomain.Config, options: androidx.compose.runtime.State<SearchOptions>, bounds: Rect, how: DetachedAs, name: String?, parts: SearchSplits?) -> DetachedDrag =
        { config, _, bounds, how, name, parts -> detachSearch(config, bounds, how, name, parts) },
)

/**
 * The window a pop-up became as its head's drag started ([DetachedAs.Moved]): the rest of the drag moves it
 * ([moveBy], the pointer's move in px), and [done] keeps where it was let go. Anomaly 2026-11-15: *"when I dragged a
 * window that previously had no tab …, it should immediately get a tab. Right now, it waits that I release the click"*.
 */
class DetachedDrag(
    val moveBy: (Offset) -> Unit,
    val done: () -> Unit,
    /** The rest of a drag of the pop-up's [PopupEdge] that made it a window: that window resized by that edge. */
    val resizeBy: (PopupEdge, Offset) -> Unit = { _, _ -> },
)

val LocalPopupDetacher = compositionLocalOf<PopupDetacher?> { null }

/**
 * What the head of the Search pop-up drawn here does as a window's ([PopupWindowHeadBar]), given by what hosts the pop-up
 * (a field's pop-up layer); null: a title and its ✕. Read by the Search window drawn in no frame, which gives its own
 * content null back — the Search windows inside it (its sections) are not the pop-up.
 */
val LocalSearchPopupWindow = compositionLocalOf<PopupWindowHead?> { null }

/**
 * The offset a window frame keeps ([WindowFrameState.offset]: from its centred resting place in the content area
 * [area]) for a window of [size] whose top-left stands at [topLeft], both in the app window's pixels.
 */
internal fun frameOffsetAt(topLeft: Offset, size: Size, area: Rect): Offset =
    Offset(
        topLeft.x - area.left - (area.width - size.width) / 2f,
        topLeft.y - area.top - (area.height - size.height) / 2f,
    )
