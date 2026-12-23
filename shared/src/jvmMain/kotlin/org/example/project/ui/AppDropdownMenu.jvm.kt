package org.example.project.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.currentCompositeKeyHash
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.PopupProperties
import java.awt.Dialog
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import java.awt.Point
import java.awt.Window as AwtWindow
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.RootPaneContainer
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Desktop: **a menu is an OS window of its own, owned by the app's window** — above the app, free of its bounds (a field
 * near the bottom of a small window still has its menu below it), and under whatever stands above the app: user rule
 * 2026-11-15, *"I want the search windows to never appear above what is supposed to be above the app (like the
 * Firefox's picture-in-picture)"*. From 2026-10-13 it was always on top, over that too.
 *
 * Why not Compose's own way to the same thing (`compose.layers.type=WINDOW`, which makes every `Popup` such a
 * window): it was shipped on 2026-10-13 and **crashed the app at the first right-click** — in Compose 1.11.0 a layer
 * window resizes itself from inside its own draw (`WindowComposeSceneLayer.onDrawBoundsChanged` → `setSize` →
 * `SkiaLayer.reshape` → `renderImmediately` → the draw again), without end, until the native stack is gone. Hence
 * the first rule this file keeps: **the window is sized and placed from a task of its own on the event queue, never
 * from inside a layout or a draw**.
 *
 * The other two are the day's other anomalies:
 *  - **it opens BESIDE what it is about, never over it** ([menuPlacement]): below, else above, else at the right,
 *    else at the left, on the screen (user rule 2026-10-14). Material's own rule, ported here on 2026-10-13, fitted
 *    the menu in the app's window and fell back to centring it on the anchor, which hid the field it was about;
 *  - **it opens in as few turns of the event queue as there are** ([MenuSession]): the anchor is known in one, the
 *    window is shown at the size the same menu had last time in the next. Going through Compose's `DialogWindow`
 *    took half a dozen, each waiting for a frame of an app window that has its own work to do.
 *
 * `-Domniapp.menuWindows=false` puts every menu back inside the app's window (material's own), to compare.
 */
@Composable
actual fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    offset: DpOffset,
    properties: PopupProperties,
    atPointer: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    // The window the menu is opened in: the one the user is acting in. Where there is none — a scene rendered with no
    // window at all, as the render tests do — the menu is material's, drawn in the scene: it must still open.
    // A menu opened inside a menu hangs from THAT menu's window (user rule 2026-11-04, the configurations tree's columns):
    // the active window may be a sibling menu about to close, and the anchor is in the window that draws it.
    // And a menu opened in an app window hangs from THAT window, never from the active one (anomaly 2026-11-04: once the
    // configurations tree had vanished on a hover out, the active window was one of its hidden menu windows, and the
    // next tree opened from wherever that one had stood — elsewhere at every try).
    val inMenu = LocalMenuWindow.current
    val here = LocalAppWindow.current
    val owner = remember { if (MENUS_ARE_WINDOWS) inMenu ?: here ?: owningWindow() else null }
    if (owner == null) {
        // Anomaly 2026-12-17: drawn in the scene and placed by the app's one rule ([InWindowMenu]) — material's own
        // placement here meant no test ever saw where a pop-up stands.
        InWindowMenu(onDismissRequest, modifier, offset, properties, content = content)
        return
    }
    HangingMenu(owner, at = null, offset, properties.focusable, onDismissRequest, modifier, atPointer || ROW_MENUS_AT_POINTER_EVERYWHERE, content)
}

/**
 * Left of and above it, a menu is out of sight, measured before it is shown ([MenuSession]'s first open, at -32000,
 * which Windows clamps to -16384): never a place to keep.
 */
private const val OFF_SCREEN = -16000

private val MENUS_ARE_WINDOWS: Boolean = System.getProperty("omniapp.menuWindows") != "false"

/**
 * The app window a composable is drawn in — what its menus hang from — given by the desktop's `main`; null where nothing
 * gives it (a test window), and the active window is asked instead.
 */
val LocalAppWindow = androidx.compose.runtime.staticCompositionLocalOf<AwtWindow?> { null }

/** The menu window a composable is drawn in, null outside one ([MenuSurface] provides it). */
private val LocalMenuWindow = androidx.compose.runtime.staticCompositionLocalOf<AwtWindow?> { null }

/**
 * A dev run's switch (`-Pomniapp.menusAtPointer=true`): every menu opens at the pointer, as the Search window's rows
 * do ([LocalRowMenusAtPointer]) — to see that rule on a window whose rows are at hand. Never set by the release.
 */
private val ROW_MENUS_AT_POINTER_EVERYWHERE: Boolean = System.getProperty("omniapp.menusAtPointer") == "true"

/** The app's window the user is acting in — the active one, else any of its frames that is on screen. */
private fun owningWindow(): AwtWindow? =
    KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
        ?: java.awt.Frame.getFrames().firstOrNull { it.isShowing }

/**
 * A menu as a window of its own, hung from the layout it is declared in — or, with [at], opened AT that point of it
 * (pixels from its top left corner: the pointer, for a text field's own menu).
 */
@Composable
private fun HangingMenu(
    owner: AwtWindow,
    at: Offset?,
    offset: DpOffset,
    focusable: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    /** Opens at the pointer, wherever the menu is declared ([AppDropdownMenu]'s `atPointer`). */
    atPointer: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val offsetPx = with(LocalDensity.current) { Offset(offset.x.roundToPx().toFloat(), offset.y.roundToPx().toFloat()) }
    val dismiss = rememberUpdatedState(onDismissRequest)
    val shownModifier = rememberUpdatedState(modifier)
    val shownContent = rememberUpdatedState(content)
    // Every composition local the menu's entries read is the one they would read inside the window.
    val locals = rememberUpdatedState(currentCompositionLocalContext)
    // The same menu, wherever it is opened from (every row of a list): what its last size is remembered under.
    val site = currentCompositeKeyHash
    // User rule 2026-11-16: the list of rows the menu's caller is in, which a pop-up opened from a row must not hide.
    val callerList = rememberUpdatedState(LocalCallerList.current)
    // docs/general/window_row.md § caller: the rows of that list, each with its level ([CallerRows]).
    val callerRows = rememberUpdatedState(LocalCallerRows.current)
    // The control that opens it, whose click a press on it is (anomaly 2026-11-20, [PopupOpener]).
    val opener = rememberUpdatedState(LocalPopupOpener.current)
    // User rule 2026-11-15: *"Right-click must open the right-click menu even if a right-click menu was already open."*
    // A right-click outside an open menu that leaves it open — the same row's again, another row whose menu is the
    // same one, a row of the pop-up it hangs from — opens it AFRESH: a new session, at the new pointer. Before, the
    // menu stood on where the first right-click had put it, as if the second had done nothing.
    val rightPress = RightPresses.count
    val opening = remember(owner) { intArrayOf(rightPress, 0) }
    // Anomaly 2026-11-21 (*"every pop-up window that appears from a caller is stuck to the caller"*): a right-click's menu
    // hangs from the window the right press landed in. A pop-up a hover opened in a menu just after the right-click that
    // opened that menu (the pointer is often on its row already) hangs from the menu's window: it is no right-click's
    // menu, and is stuck to its row like any other pop-up.
    // A pop-up following its caller (a hover bubble) is no right-click's, even one opened just after a right press.
    val follows = LocalFollowsCaller.current
    // The row its point stands in (a hover bubble: the element under the pointer), read as it is placed.
    val pointRow = rememberUpdatedState(LocalPointRow.current)
    val leastWidth = rememberUpdatedState(LocalPopupLeastWidth.current)
    val openedOnRight = remember(owner) { !follows && RightPresses.justPressed() && RightPresses.window === owner }
    val current = remember(owner) { arrayOfNulls<MenuSession>(1) }
    // Anomaly 2026-11-25 (*"right-click on A which opens B > right-click on B > show header > right-click on a row in B, no
    // pop-up opens"*): the right press is looked at once it has been answered — two frames on — and the menu opens afresh
    // only if it is still open then. A right-click on ANOTHER row with a menu of its own (a row of the pop-up this menu
    // hangs from) closes this one as that one opens ([TransientMenuHost.open]): reopened at once here, as it was, the two
    // fought and neither stayed.
    var generation by remember(owner) { androidx.compose.runtime.mutableIntStateOf(0) }
    if (openedOnRight && rightPress != opening[0]) {
        androidx.compose.runtime.LaunchedEffect(rightPress) {
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            if (rightPress == RightPresses.count && rightPress != opening[0]) {
                opening[0] = rightPress
                if (current[0]?.contains(RightPresses.window) != true) generation++
            }
        }
    }
    val session = remember(owner, generation) {
        MenuSession(owner, focusable, site, dismiss, shownModifier, shownContent, locals, openedOnRight, callerList, opener, callerRows, follows, pointRow, leastWidth).also { current[0] = it }
    }
    DisposableEffect(session) { onDispose { session.close() } }
    // The pointer is read ONCE, as the menu opens — where the right-click was. Read at every layout of the anchor (a
    // row's hover, a scroll, a recomposition of the list), it sent the open menu after the hand moving to it (anomaly
    // 2026-10-14: *"appears, then teleports to the new position of the mouse"*).
    val pointer = remember(session) { if (atPointer || openedOnRight) pointerIn(owner) else null }
    // What the menu hangs from: the layout it is declared in, exactly as material's menu reads it (`Popup`: a node of
    // no size, there only while the menu is open, that reports its parent's place in the window).
    // Keyed on the session: a menu opened afresh (a second right-click) is a new node, whose place is reported again.
    androidx.compose.runtime.key(session) {
    Layout(
        content = {},
        modifier = Modifier.onGloballyPositioned { own ->
            own.parentCoordinates?.let { parent ->
                val origin = parent.positionInWindow()
                session.hangFrom(
                    when {
                        pointer != null -> Rect(pointer, Size.Zero)
                        at == null -> Rect(origin, parent.size.toSize())
                        else -> Rect(origin + at, Size.Zero)
                    },
                    if (pointer != null) Offset.Zero else offsetPx,
                )
            }
        },
    ) { _, _ -> layout(0, 0) {} }
    }
}

/**
 * **One menu, from the moment its anchor is known to the moment it is closed** — plain code on the event queue, not
 * a composable, because every composable in the way was a turn of the queue the user waited for.
 *
 * [hangFrom] is called from the layout pass that placed the anchor, so it only notes where and posts [open]; the
 * window is taken, sized, placed and shown there, in one task. Its size is the one the same menu ([site]) had last
 * time — right away, for the menus that never change — and, the first time, nothing is shown until the content has
 * been measured ([fit]): a window is never seen at a wrong size, nor moved under the eye.
 */
private class MenuSession(
    private val owner: AwtWindow,
    private val focusable: Boolean,
    private val site: Int,
    private val dismiss: State<() -> Unit>,
    private val modifier: State<Modifier>,
    private val content: State<@Composable ColumnScope.() -> Unit>,
    private val locals: State<CompositionLocalContext>,
    /** Opened by a right-click ([RightPresses]): a right-click's menu, not a pop-up of a field or a button. */
    openedOnRight: Boolean = true,
    /** The list of rows its caller is in ([LocalCallerList]), in [owner]'s pixels. */
    private val callerList: State<(() -> Rect?)?>? = null,
    /** What opens it ([LocalPopupOpener]): a press on it is its click's to answer, never a loss of the keyboard's. */
    private val opener: State<PopupOpener?>? = null,
    /** The rows of [callerList] ([LocalCallerRows]), in [owner]'s pixels. */
    private val callerRows: State<CallerRows?>? = null,
    /** Its caller is the pointer's current position ([LocalFollowsCaller]): placed again at every move of its anchor. */
    private val follows: Boolean = false,
    /** The row its point stands in, in [owner]'s pixels, where its caller gives it ([LocalPointRow]). */
    private val pointRow: State<(() -> Rect?)?>? = null,
    /** The least width its rows need ([LocalPopupLeastWidth]). */
    private val leastWidth: State<androidx.compose.ui.unit.Dp>? = null,
) {
    /**
     * Anomaly 2026-11-20 (*"when I rapidly click on a down arrow, it appears and disappears in a blink"*): **every way this
     * window hears the keyboard leave it for a window of the app goes through here** — its loss, another window active,
     * its hover pop-up's tracker told. A press on its opener is that opener's click to answer ([PopupOpeners.keyboardLeft]):
     * the keyboard is given back if the click keeps it, [act] is dropped if the click closes it, and done as ever when
     * no click comes ([PopupOpener.SAME_GESTURE], or the pointer leaving the opener).
     */
    private fun keyboardLeft(act: () -> Unit) {
        val handle = PopupOpeners.keyboardLeft(
            opener?.value,
            lost = { if (!closed) act() },
            kept = { if (!closed) dialog?.giveKeyboard() },
        ) ?: return
        javax.swing.Timer(PopupOpener.SAME_GESTURE.inWholeMilliseconds.toInt()) { PopupOpeners.expire(handle) }
            .apply { isRepeats = false }
            .start()
    }

    /**
     * User rule 2026-11-16: *"When a row makes a window appear, it must never hide the list of rows the caller is in."* A
     * pop-up of a field or a button stands off the list; a right-click's menu is a question about one row, at the pointer.
     */
    private val avoidsList: Boolean = !openedOnRight
    // docs/general/window_row.md § caller (2026-12-16): a right-click's menu, at its point, weighs the rows of its list as any pop-up does.
    private fun listNow(): Rect? = callerList?.value?.invoke()
    private fun rowsNow(): CallerRows? = callerRows?.value
    private fun pointRowNow(): Rect? = pointRow?.value?.invoke()

    /** Whether [window] is this menu's, or a menu opened from it. */
    fun contains(window: AwtWindow?): Boolean = ours(window)

    /**
     * User rule 2026-11-15: a pop-up whose head's drag makes it a window ([PopupWindowControl.startDrag]) is no longer
     * placed by its anchor — neither as its content changes size nor as the app moves.
     */
    private var heldByHand = false
    private val carried = CarriedWindow()
    private val headPointer = PointerSteps()
    /** Dragged, it is made invisible over every screen (not sent off the screen): it keeps the pointer, unseen. */
    private var hiddenInPlace = false



    val control = object : PopupWindowControl {
        override fun startDrag() {
            val window = dialog ?: return
            heldByHand = true
            headPointer.starts()
            // Anomaly 2026-11-25, measured on the desktop — every other way broke the drag: sent off the screen, it let the
            // window under the pointer take the moves (a row there was selected); wholly transparent, the pointer went
            // through it; moved along with the pointer, it saw the pointer never move; left where it stood, or turned
            // invisible only a moment later, the pointer left it and the drag stopped for good. So at once it turns
            // invisible (not 0: a wholly transparent window is one the pointer goes through) over every screen, the pointer
            // moving in it wherever the hand goes. Until the window it becomes is drawn — a frame — nothing stands there.
            // Off the screen only where the platform cannot make it so.
            hiddenInPlace = runCatching {
                window.opacity = 0.01f
                val screens = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                    .map { it.defaultConfiguration.bounds }
                    .reduce { all, one -> all.union(one) }
                window.bounds = screens
            }.isSuccess
            if (!hiddenInPlace) window.location = Point(-32000, -32000)
        }

        override fun startMove(travelled: Offset) {
            val window = dialog ?: return
            leftByHand = true
            carried.starts(window, travelled)
            standing.movedTo(window.bounds.toIntRect())
        }

        override fun drag(ends: Boolean) {
            val window = dialog ?: return
            if (carried.follows(window, ends) != null) standing.movedTo(window.bounds.toIntRect())
        }

        override fun pointerMoved(): Offset {
            val scale = generateSequence(owner) { it.owner }.last().graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
            return (headPointer.step() ?: Offset.Zero) * scale.toFloat()
        }

        override fun boundsInApp(): Rect? {
            val window = dialog ?: return null
            return runCatching {
                val app = generateSequence(owner) { it.owner }.last()
                val origin = ((app as? RootPaneContainer)?.contentPane ?: app).locationOnScreen
                val at = window.locationOnScreen
                val scale = app.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
                Rect(
                    ((at.x - origin.x) * scale).toFloat(), ((at.y - origin.y) * scale).toFloat(),
                    ((at.x - origin.x + window.width) * scale).toFloat(), ((at.y - origin.y + window.height) * scale).toFloat(),
                )
            }.getOrNull()
        }
    }

    /**
     * User rule 2026-11-15: *"as the app gets resized"* and *"as the user moves the app"* — the window the menu hangs
     * from moving or changing size places it again, afresh: its anchor went with it. (A resize lays the anchor out
     * again too, which reports it; a move alone does not, the anchor being said in the window.)
     */
    private val ownerMoves = object : java.awt.event.ComponentAdapter() {
        // A pop-up it hangs from moves only with the app's window now ([placing]): it follows.
        override fun componentMoved(event: java.awt.event.ComponentEvent) = placeAfresh()
        // Anomaly 2026-11-27 (*"I click on one check box and the window moves"*): a pop-up it hangs from changing size with
        // its content (the ▾ tree gaining "Currently on") is no reason to move; the app's window resized is.
        override fun componentResized(event: java.awt.event.ComponentEvent) {
            if (owner.owner == null && owner !in WINDOWS_OVER_ALL) placeAfresh()
        }
    }


    private fun placeAfresh() {
        val window = dialog
        if (closed || window == null || heldByHand) return
        // Resized or moved by the user: it goes with the app's window, as large as they made it, still inside it.
        if (leftByHand) {
            appArea(owner)?.let { standing.movedWith(it) }?.let { applyPlacement(window, it.placed()) }
            return
        }
        // Placed afresh as when it opened: its anchor, laid out again for the app's new size, is followed for as long.
        placingSince = System.nanoTime()
        place()
    }

    /**
     * Anomaly 2026-11-27 (*"I click on one check box and the window moves. The window must not move, even if the caller
     * doesn't stick anymore to the new window, which must be verified only when the window opens."*): **a pop-up is placed
     * while it opens, then stays where it stands.** For [SETTLE_NANOS] after it opens (or after the app's window moved or
     * changed size, [ownerMoves]) its anchor moving and its content measuring place it against its caller ([popupFit],
     * [reStuck]); after, its caller moving does not move it, and its content changing adjusts its size where it stands
     * ([standing]). Until this day every change of its anchor placed it afresh, and
     * every change of its size placed it again where it no longer touched its caller: a tick in the Types drop-down added
     * "Currently on" to the ▾ tree, which moved the tree, the Types pop-up hanging from it, and the drop-down.
     */
    private var placingSince = 0L

    /**
     * docs/general/window_row.md § *Pop-up windows*: where it stands, in AWT units, and what its place becomes when its content
     * changes ([StandingPopup]) — this session says when: the first moments are its own ([placing]).
     */
    private val standing = StandingPopup()

    private fun placing(): Boolean = System.nanoTime() - placingSince < SETTLE_NANOS
    private var anchor: Rect? = null
    private var offsetPx = Offset.Zero
    private var dialog: ComposeDialog? = null
    /** The size the content wants (AWT units) — what the menu is placed for. */
    private var size: Dimension? = null

    /**
     * User rule 2026-11-21 (*"even if it means reducing the size of the pop-up window"*): the size the window is shown at,
     * less than [size] where [popupFit] shrank it to keep rows in view; null while it is [size].
     */
    private var shrunkTo: Dimension? = null

    /** The most [shrunkTo] gives its content, in the window's pixels ([cutTo]), read as it is laid out ([MenuSurface]). */
    private val cap = androidx.compose.runtime.mutableStateOf<IntSize?>(null)

    /**
     * `docs/general/window_row.md`: *"Every window is resizable"* — the size the user gave it by an edge, in pixels: that wide, and at
     * most that tall ([PopupResizer.asked]). Null: its content's.
     */
    private val handSize = androidx.compose.runtime.mutableStateOf<IntSize?>(null)

    /** The edge the user drags, until the window has the size its content takes for it ([fit]). */
    private var dragged: PopupEdge? = null

    /** Its far edges dragged ([PopupResizeEdges]): resized where it stands, the opposite edge staying, never re-placed. */
    val resizer = object : PopupResizer {
        override fun stuckEdges(): Set<PopupEdge> {
            val window = dialog?.takeIf { it.isShowing } ?: return emptySet()
            val shown = IntRect(window.x, window.y, window.x + window.width, window.y + window.height)
            val on = rectOnScreen(owner, anchor ?: Rect.Zero, offsetPx)
            val listOn = listNow()?.let { rectOnScreen(owner, it, Offset.Zero) }
            val rowsOn = rowsNow()?.shown { rectOnScreen(owner, it, Offset.Zero) }.orEmpty()
            val row = if (avoidsList) callerRowOf(on, listOn, rowsOn) else on
            return stuckEdgesOf(shown, row)
        }

        private val drag = PopupDrag()
        /** The pointer on the screen: the window the drag is said in moves with its left and top edges. */
        private val pointer = PointerSteps()
        override fun resizeStarts() {
            drag.starts()
            pointer.forgets()
        }

        // Its content is laid out for the size asked, and the window then takes the size it says: never larger than its list.
        override fun resizeBy(edge: PopupEdge, delta: Offset) {
            val window = dialog ?: return
            val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
            val next = drag.by(edge, pointer.step() ?: (delta / scale.toFloat())) { IntSize(window.width, window.height) } ?: return
            val pixels = IntSize((next.width * scale).roundToInt(), (next.height * scale).roundToInt())
            if (pixels == handSize.value) return
            leftByHand = true
            dragged = edge
            // As large as the hand makes it, whatever kept it smaller before.
            shrunkTo = null
            cap.value = null
            handSize.value = pixels
        }

        override val asked: IntSize? get() = handSize.value
    }

    /** Resized ([resizer]) or moved ([control]) by the user: it stays where and as large as the hand left it. */
    private var leftByHand = false
    private var closed = false

    /**
     * User rule 2026-11-15: *"when I click on a pop-up window to pin it, make sure it doesn't disappear when click outside
     * the app, like dragging the pip away for example"* — **a pinned pop-up stays while the keyboard is in ANOTHER
     * application** (AWT names no window of ours then: [opposite] null). A press elsewhere in the app still closes it
     * ([activeListener], [MenuHoverTracker.windowLeft]). Since 2026-11-11 the user going to another application closed it.
     */
    private fun pinnedAway(opposite: AwtWindow?): Boolean {
        // Anomaly 2026-11-15 (4, *"I right-clicked, which opened a window, then I clicked outside the app, then came back
        // on the app, but the right-click menu disappeared"*): every menu stays while the user is in another application,
        // a right-click's included; but a hover pop-up not pinned, which the pointer leaving closes anyway.
        val stays = opposite == null && (hover == null || hover?.pinned == true)
        if (stays && awayPresses == null) awayPresses = RightPresses.presses
        return stays
    }

    /** The presses heard when the user went to another application with the menu open ([pinnedAway]); null: not away. */
    private var awayPresses: Long? = null

    /**
     * Anomaly 2026-11-15 (8, *"Sometimes, even when there is no right-click menu open it needs a second right-click to open
     * the menu"*): **the keyboard settling after the menu opened is no reason to close it.** The right press activates the
     * app's window as Windows answers it, and that can land after the menu took the keyboard: the menu lost it to a window
     * of the app with no press since, and closed — the right-click had done nothing. For [SETTLE_NANOS] after it opens,
     * a change to a window of the app ([to] non-null) with no press since ([RightPresses.presses]) leaves it open; a press,
     * another application, or the time gone, and it is the change it always was.
     */
    private var openedAt = 0L
    private var pressesAtOpen = 0L

    private fun settling(to: AwtWindow?): Boolean =
        // Dragged by its head, it is a window of the app being placed: nothing closes it until the drag ends.
        heldByHand || (to != null && RightPresses.presses == pressesAtOpen && System.nanoTime() - openedAt < SETTLE_NANOS)

    private val ownerListener = object : WindowAdapter() {
        override fun windowDeactivated(event: WindowEvent) {
            if (!ours(event.oppositeWindow) && !pinnedAway(event.oppositeWindow) && !settling(event.oppositeWindow)) {
                dismiss.value()
            }
        }
    }
    private var heldKeyboard = false
    /**
     * Anomaly 2026-11-21 (*"the right-click must work, even if the right-click menu is already open"*): **a right-click in the
     * app's window is the app's to answer** — its root observer closes the open menus on that press, and what was
     * right-clicked opens its menu there, in the same event. The keyboard leaving this window is told after that event: closing
     * the menu then closed the one the right-click had just opened (the calendar's: one menu, its anchor moved). So the loss of
     * the keyboard to the app's window by a right press since this menu opened does nothing here.
     */
    private fun rightPressedInApp(): Boolean =
        RightPresses.presses != pressesAtOpen && RightPresses.justPressed() &&
            // Anomaly 2026-11-25 (*"right-clicking twice doesn't open a window, which is not the case on A"*): the window the
            // menu hangs from, or any it hangs from in turn — a menu's own window (a pop-up's background menu) as the
            // app's: the right-click there answers, never the loss of the keyboard to it.
            generateSequence(owner) { it.owner }.any { it === RightPresses.window }

    private val focusListener = object : WindowFocusListener {
        override fun windowGainedFocus(event: WindowEvent) {
            heldKeyboard = true
        }
        override fun windowLostFocus(event: WindowEvent) {
            if (rightPressedInApp()) return
            if (focusable && !ours(event.oppositeWindow) && !pinnedAway(event.oppositeWindow) && !settling(event.oppositeWindow)) {
                keyboardLeft { dismiss.value() }
            }
        }
    }

    /**
     * User rule 2026-11-11: a menu that holds the keyboard stays only while a window of ITS tree is the active one (it,
     * or a menu opened from it). A pinned hover pop-up whose child held the keyboard never lost it itself, so the user
     * going to another application left it on screen; now any change of the active window is asked, once the queue has
     * settled (between two of the app's windows there is a moment with none).
     */
    private val activeListener = java.beans.PropertyChangeListener {
        EventQueue.invokeLater {
            // Not before it has held the keyboard once: opening, the app's window is still the active one.
            if (closed || dialog == null || !heldKeyboard) return@invokeLater
            val active = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            // Another application active: a pinned pop-up stays ([pinnedAway]).
            if (pinnedAway(active)) return@invokeLater
            // Back in the app with no press in it (the taskbar, Alt+Tab, the menu itself): it is there as it was left.
            // A press in the app is a press outside the menu, which closes it as ever.
            val away = awayPresses
            awayPresses = null
            if (!ours(active) && away != null && RightPresses.presses == away) return@invokeLater
            // The keyboard settling as it opens ([settling]): nothing to close. Never taken back: two pop-ups that did took it
            // from each other without end (anomaly 2026-11-15, *"a window that blinks continuously"*).
            if (!ours(active) && settling(active)) return@invokeLater
            // A right-click in the app's window: the app closed the menus and opened the right-clicked one ([rightPressedInApp]).
            if (!ours(active) && rightPressedInApp()) return@invokeLater
            if (!ours(active)) {
                // Back in the app by a press on another of its windows — which no loss of the keyboard told the pop-up,
                // having lost it to the other application: it closes as a press elsewhere in the app closes it.
                // Anomaly 2026-11-16 (*"clicked on Parents and Children, and instead of pinning the children window … it
                // removed the window that appeared from the down arrow"*, the `[popup]` trace): the press on a row of the ▾
                // tree made the tree's own window the active one. Told nothing of where the keyboard went, the pinned
                // branch closed every pop-up up to the tree's root. Gone to a pop-up it hangs from, only what stands
                // below that one closes — the keyboard's loss says the same ([gone]).
                keyboardLeft {
                    if (hover?.pinned == true) hover?.windowLeft(gone(active))
                    dismiss.value()
                }
            }
        }
    }

    /** What the app makes of a key its windows would have heard ([LocalMenuKeyForward]): the chords that walk every window. */
    var keyForward: ((Key, Boolean, Boolean, Boolean) -> Boolean)? = null

    /** The hover pop-up this menu is, or is opened in ([LocalMenuHover]): what a key typed in it pins. */
    private var hover: MenuHoverTracker? = null

    /**
     * Anomaly 2026-11-11 (*"it still didn't close it"*, measured): a pop-up brought back holds the keyboard with nothing
     * of it focused, and then no key reaches its content, nor the window's own key handler — Ctrl+Alt+← struck there was
     * heard by nothing. So the keys the app walks its positions with are taken here, from AWT, for this window, before
     * Compose: the arrows, handed to [keyForward] with their modifiers.
     */
    private val keyDispatcher = java.awt.KeyEventDispatcher { event ->
        if (event.id != java.awt.event.KeyEvent.KEY_PRESSED || dialog == null) return@KeyEventDispatcher false
        val source = event.component
        val window = source as? AwtWindow ?: source?.let { javax.swing.SwingUtilities.getWindowAncestor(it) }
        if (window !== dialog) return@KeyEventDispatcher false
        val key = when (event.keyCode) {
            java.awt.event.KeyEvent.VK_LEFT -> Key.DirectionLeft
            java.awt.event.KeyEvent.VK_RIGHT -> Key.DirectionRight
            else -> return@KeyEventDispatcher false
        }
        keyForward?.invoke(key, event.isControlDown || event.isMetaDown, event.isShiftDown, event.isAltDown) ?: false
    }

    /**
     * Where the keyboard went, as [MenuHoverTracker.windowLeft] asks it: whether [to] is one of a pop-up's windows or a
     * menu opened from one — the one test for both ways the keyboard is heard leaving (its loss, another window active).
     */
    private fun gone(to: AwtWindow?): (Set<Any>) -> Boolean = { windows -> generateSequence(to) { it.owner }.any { it in windows } }

    /** A menu opened from this one is not "outside" it. */
    private fun ours(other: AwtWindow?): Boolean = generateSequence(other) { it.owner }.any { it === dialog }

    fun hangFrom(rect: Rect, offset: Offset) {
        if (rect == anchor && offset == offsetPx) return
        anchor = rect
        offsetPx = offset
        EventQueue.invokeLater {
            if (closed) return@invokeLater
            // Opened, it stays where it stands: its caller moving no longer moves it ([placing]).
            // A pop-up following its caller ([follows]) moves with it ([followed]).
            if (dialog == null) open() else if (placing() || follows) place()
        }
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun open() {
        // A hover bubble's ([follows]): a window the pointer goes through.
        val window = MenuWindows.take(owner, clickThrough = follows)
        dialog = window
        openedAt = System.nanoTime()
        placingSince = openedAt
        pressesAtOpen = RightPresses.presses
        window.focusableWindowState = focusable
        size = MenuWindows.lastSize[site]
        window.size = size ?: Dimension(2, 2)
        // A size not known yet: composed and measured out of sight, shown where it belongs once it is ([fit]).
        if (size == null) window.location = Point(-32000, -32000) else applyPlacement(window, location())
        window.compositionLocalContext = locals.value
        window.setContent(
            // A focusable menu is material's: Escape closes it. A non-focusable one never sees a key.
            onPreviewKeyEvent = { event ->
                if (focusable && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    dismiss.value()
                    true
                } else {
                    // User rule 2026-11-14: typing in a hover pop-up pins it, as a press in it does.
                    if (event.type == KeyEventType.KeyDown) hover?.pin()
                    false
                }
            },
        ) {
            keyForward = LocalMenuKeyForward.current
            // The pop-up as a position of the app (user rule 2026-11-11): what its tracker hears of the keyboard coming to
            // it, and how a walk through the positions brings the keyboard back to it ([MenuHoverTracker.focusWindow]).
            val tracker = LocalMenuHover.current
            hover = tracker
            DisposableEffect(tracker) {
                if (tracker == null) return@DisposableEffect onDispose { }
                val focus = object : WindowFocusListener {
                    override fun windowGainedFocus(event: WindowEvent) = tracker.windowFocused()

                    // User rule 2026-11-14: the keyboard gone to a window that is none of the pop-up's own nor of its
                    // descendants — a press elsewhere in the app, or in another application.
                    override fun windowLostFocus(event: WindowEvent) {
                        val inside = generateSequence(event.oppositeWindow) { it.owner }.any { it in tracker.windows }
                        // Gone to another application, pinned: it stays (user rule 2026-11-15, [pinnedAway]).
                        // Gone to a pop-up this one hangs from: what is below that one closes, it stays.
                        if (!inside && !(event.oppositeWindow == null && tracker.pinned) && !heldByHand) {
                            val opposite = event.oppositeWindow
                            keyboardLeft { tracker.windowLeft(gone(opposite)) }
                        }
                    }
                }
                tracker.windows += window
                tracker.focusWindow = { window.giveKeyboard() }
                // The app's window at the root of the menus it hangs from.
                tracker.focusAppWindow = { generateSequence(window.owner) { it.owner }.lastOrNull()?.giveKeyboard() }
                window.addWindowFocusListener(focus)
                if (window.isFocused) tracker.windowFocused()
                onDispose {
                    window.removeWindowFocusListener(focus)
                    tracker.windows -= window
                    tracker.focusWindow = null
                    tracker.focusAppWindow = null
                }
            }
            androidx.compose.runtime.CompositionLocalProvider(
                LocalMenuWindow provides window,
                // Its rows are in no list of the caller's: a list inside it says so itself.
                LocalCallerList provides null,
                LocalCallerRows provides null,
                LocalInCallerRow provides false,
                LocalPopupWindowControl provides control,
                LocalPopupResizer provides resizer,
                LocalPopupFarSide provides farSide.value,
                // A menu opened inside it is not opened by what opened it.
                LocalPopupOpener provides null,
            ) {
                MenuSurface(owner, modifier.value, content.value, cap, ::fit, handSize)
            }
        }
        // `popups.md`: a menu leaves on the first press outside it. A press in the app is the root observer's to see;
        // a press in ANOTHER application is seen here, as the window the menu hangs from losing the foreground — or,
        // for a menu that holds the keyboard, as the menu losing it.
        owner.addWindowListener(ownerListener)
        owner.addComponentListener(ownerMoves)
        window.addWindowFocusListener(focusListener)
        if (focusable) {
            KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("activeWindow", activeListener)
            KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher)
        }
        window.isVisible = true
        if (focusable) {
            window.toFront()
            window.requestFocus()
        }
    }

    /**
     * The content measured [wanted] (this window's pixels), laid out for the user's size [hand] if they resized it: reported
     * from its layout, so applied in a task of its own.
     */
    private fun fit(wanted: IntSize, hand: IntSize?) {
        EventQueue.invokeLater {
            val window = dialog ?: return@invokeLater
            val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
            // User rule 2026-11-16: no window outside the app — never larger than the app's window either.
            val app = appArea(owner)
            val reported = Dimension(
                ceil(wanted.width / scale).toInt().coerceAtLeast(1).let { if (app != null) it.coerceAtMost(app.width.coerceAtLeast(1)) else it },
                ceil(wanted.height / scale).toInt().coerceAtLeast(1).let { if (app != null) it.coerceAtMost(app.height.coerceAtLeast(1)) else it },
            )
            // Laid out for a size the user has already dragged on from: the next report is the one to answer.
            if (hand != handSize.value) return@invokeLater
            // Laid out within a shrunk size, the content says that size, not the one it wants ([wantedWithin]).
            val capped = shrunkTo
            val before = size?.let { IntSize(it.width, it.height) }
            val wants = wantedWithin(IntSize(reported.width, reported.height), if (before == null) null else capped?.let { cutTo(IntSize(it.width, it.height), before) }, before)
            val fitted = Dimension(wants.width, wants.height)
            size = fitted
            // Resized or moved by the user ([leftByHand]): as wide and at most as tall as they made it, where they left it.
            if (leftByHand) {
                val edge = dragged
                dragged = null
                standing.resized(wants, appArea(owner), holds = edge?.opposite)?.let { applyPlacement(window, it.placed()) }
                return@invokeLater
            }
            MenuWindows.lastSize[site] = fitted
            // Shown already: it stays where it is if it can ([standing]) — a menu never moves under the eye. Not while it
            // settles: a pop-up fitted to its content in its first moments (the ▾ tree) is placed for the size it ends
            // at, never left where its first size put it (anomaly 2026-11-15: *"appear too far to the top"*).
            val shown = window.location.takeIf { window.isShowing && it.x > OFF_SCREEN && it.y > OFF_SCREEN }
            // Opened: it stays where it stands, its size adjusted there ([placing], [standing]).
            if (shown != null && !placing() && !heldByHand && !follows) {
                applyPlacement(window, standing.resized(wants)?.placed() ?: Placed(shown, fitted))
                return@invokeLater
            }
            if (capped == null && window.size != fitted) window.size = fitted
            // Settling, it is not kept where its first size put it — but a pop-up is put back against its caller by the edge
            // the pointer crossed rather than placed afresh, which moved it from under the pointer (anomaly 2026-11-19).
            // A pop-up following its caller stands where it was from it, or is placed afresh for a new size ([followed]).
            place(keeping = if (follows) null else shown)
        }
    }

    /** Placed by its anchor, or put back against its caller from [keeping] (where it is shown, [reStuck]). */
    private fun place(keeping: Point? = null) {
        val window = dialog ?: return
        if (size == null) return
        // Where the hand left it, or on its way to being a window ([control]).
        if ((heldByHand || leftByHand) && window.isShowing) return
        applyPlacement(window, placement(keeping))
    }

    private fun location(): Placed = placement()

    private fun placement(keeping: Point? = null): Placed {
        val wants = size ?: Dimension(0, 0)
        fun afresh() =
            menuPlacement(
                owner, anchor ?: Rect.Zero, offsetPx, wants, standing, keeping.takeIf { shrunkTo == null }, listNow(),
                fromCaller = avoidsList, rows = rowsNow(), pointRow = pointRowNow(), followsPoint = follows,
                leastWidth = leastWidth?.value ?: POPUP_LEAST_WIDTH,
            )
        if (!follows) return afresh()
        val pointer = rectOnScreen(owner, anchor ?: Rect.Zero, offsetPx).let { IntOffset(it.left, it.top) }
        val fit = followed.at(pointer, IntSize(wants.width, wants.height), appArea(owner)) {
            afresh().let { MenuFit(IntOffset(it.at.x, it.at.y), IntSize(it.size.width, it.size.height)) }
        }
        return Placed(Point(fit.at.x, fit.at.y), Dimension(fit.size.width, fit.size.height))
    }

    /** Where a pop-up that [follows] the pointer stands from it (docs/general/window_row.md § caller: placed once, as it appears). */
    private val followed = FollowedPlace()

    /** The window at [placed]: its place, and its size — the content's, or less where [popupFit] shrank it ([cap]). */
    private fun applyPlacement(window: ComposeDialog, placed: Placed) {

        val wanted = size ?: placed.size
        val shrunk = placed.size.takeIf { it.width < wanted.width || it.height < wanted.height }
        shrunkTo = shrunk
        val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        fun pixels(most: Int) = if (most == Int.MAX_VALUE) most else (most * scale).toInt()
        val capPx = shrunk?.let { cutTo(IntSize(it.width, it.height), IntSize(wanted.width, wanted.height)) }?.let { IntSize(pixels(it.width), pixels(it.height)) }
        if (cap.value != capPx) cap.value = capPx
        if (window.size != placed.size) window.size = placed.size
        if (window.location != placed.at) window.location = placed.at
        noteFarSide(placed.at)
    }

    /**
     * User rule 2026-11-19: the side of this pop-up furthest from its caller ([farSideOf]), told to what it holds
     * ([LocalPopupFarSide]): where the ▾ of its search bar stands, and the side that ▾'s tree opens on first.
     */
    private val farSide = androidx.compose.runtime.mutableStateOf<FarSide?>(null)

    private fun noteFarSide(at: Point) {
        val shown = shrunkTo ?: size ?: return
        if (at.x <= OFF_SCREEN || at.y <= OFF_SCREEN) return
        val caller = rectOnScreen(owner, anchor ?: Rect.Zero, offsetPx)
        val next = farSideOf(IntRect(at.x, at.y, at.x + shown.width, at.y + shown.height), caller)
        if (farSide.value != next) farSide.value = next
    }

    fun close() {
        closed = true
        val window = dialog ?: return
        dialog = null
        owner.removeWindowListener(ownerListener)
        owner.removeComponentListener(ownerMoves)
        window.removeWindowFocusListener(focusListener)
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("activeWindow", activeListener)
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher)
        // A menu closed while it holds the keyboard (a hover pop-up vanishing, which no press outside ended) gives it back
        // to the nearest window still on screen: hidden with the keyboard, it left none of the app's windows active.
        val hadFocus = focusable && window.isActive
        MenuWindows.give(owner, window, clickThrough = follows)
        if (hadFocus) generateSequence(owner) { it.owner }.firstOrNull { it.isShowing }?.toFront()
    }
}

/**
 * The keyboard given to this window: to the front, and the keyboard to what held it last in it. Anomaly 2026-11-11
 * (measured): `requestFocus()` on the window itself made the bare frame the focus owner, not the Compose surface in it,
 * and from then on no key reached the app — the walk through the positions stopped after giving the app's window back
 * the keyboard.
 */
private fun AwtWindow.giveKeyboard() {
    toFront()
    (mostRecentFocusOwner ?: this).requestFocus()
}

/** What a menu's window shows: material's menu surface, measured without bounds so that it says the size it wants. */
@Composable
private fun MenuSurface(
    owner: AwtWindow,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
    /** The size it is shown at where it was shrunk ([popupFit]), in pixels: it is laid out within it, never cut. */
    cap: State<IntSize?>,
    /** Told the size it is laid out at, and the user's ([handSize]) it is laid out for. */
    onLaidOut: (IntSize, hand: IntSize?) -> Unit,
    /** The size the user gave it by its edges ([PopupResizer.asked]), in pixels: laid out that wide, at most that tall. */
    handSize: State<IntSize?>,
) {
    val said = remember { arrayOfNulls<Pair<IntSize, IntSize?>>(1) }
    val within = Modifier.givesSelectionBack().layout { measurable, constraints ->
        val hand = handSize.value
        val placeable = measurable.measure(popupRoom(constraints, cap.value, hand))
        val laidOut = IntSize(placeable.width, placeable.height) to hand
        if (said[0] != laidOut) {
            said[0] = laidOut
            onLaidOut(laidOut.first, hand)
        }
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
    // Never taller than the screen it is on: past that the menu scrolls, as material's does.
    val tallest = remember(owner) { (workAreaAt(ScreenPoint(owner.x, owner.y))?.height ?: 2000).dp }
    // A menu opened inside a hover pop-up is one of its descendants ([LocalMenuHover]): the pointer over it holds the pop-up.
    // A Search window's menu ([LocalBareMenu]) is shown bare: it wears a window's surface itself (anomaly 2026-11-15, 5).
    if (LocalBareMenu.current) {
        Box(Modifier.reportsHover(LocalMenuHover.current).wrapContentSize(align = Alignment.TopStart, unbounded = true).then(within)) {
            androidx.compose.runtime.CompositionLocalProvider(LocalBareMenu provides false) {
                Column(modifier = modifier.heightIn(max = tallest), content = content)
            }
        }
        return
    }
    Box(Modifier.reportsHover(LocalMenuHover.current).wrapContentSize(align = Alignment.TopStart, unbounded = true).then(within)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.heightIn(max = tallest),
        ) {
            // Material's own menu column: the caller's modifier, the menu's padding, as wide as its widest entry.
            Column(
                modifier = modifier.padding(vertical = 8.dp).width(IntrinsicSize.Max).verticalScrollWithBar(rememberScrollState()),
                content = content,
            )
        }
    }
}

/**
 * **The menu windows are kept and used again** (anomaly 2026-10-13, the day they became windows: *"it takes a moment
 * for the menu to appear after the right-click"*). Making an OS window — its peer, its Direct3D surface — is what the
 * moment was; a menu is opened many times a minute and never two at once per window, so each window that opens menus
 * keeps ONE dialog, hidden between two menus and handed back to the next. The first is made ahead ([warm]), so the
 * first menu does not pay for it either.
 */
internal object MenuWindows {
    // Weak on the owner: a window that is gone takes its spare with it (AWT disposes of what it owns).
    private val spare = java.util.WeakHashMap<AwtWindow, ComposeDialog>()

    /** The bubbles' own: a window the pointer goes through ([ClickThrough]) is never a menu's. */
    private val spareBubble = java.util.WeakHashMap<AwtWindow, ComposeDialog>()

    /** The size each menu had the last time it was open, by where it is declared — what the next one opens at. */
    val lastSize = HashMap<Int, Dimension>()

    private fun make(owner: AwtWindow): ComposeDialog =
        ComposeDialog(owner, Dialog.ModalityType.MODELESS).apply {
            isUndecorated = true
            isResizable = false
            // User rule 2026-11-15: *"I want the search windows to never appear above what is supposed to be above the
            // app (like the Firefox's picture-in-picture)"* — owned by the app's window, a menu stands above IT and
            // nothing more: never always-on-top. (It was, from 2026-10-13: "even above Firefox's picture-in-picture".)
            type = AwtWindow.Type.POPUP
        }

    fun take(owner: AwtWindow, clickThrough: Boolean = false): ComposeDialog =
        ((if (clickThrough) spareBubble else spare).remove(owner)?.takeIf { it.isDisplayable } ?: make(owner).also { if (clickThrough) ClickThrough.apply(it) })
            .also(::hideOwned).also(::shownWhole)

    /**
     * Anomaly 2026-11-25 (*"when a pop-up window becomes a window …, the right-click doesn't work anymore anywhere"*): a
     * window that carried a pop-up's drag was left all but transparent ([PopupWindowControl.startDrag]), and the next menu
     * reusing it opened unseen — every right-click's menu after a pop-up became a window. A window is opaque again as it
     * is given back and as it is taken.
     */
    private fun shownWhole(window: AwtWindow) {
        runCatching { if (window.opacity < 1f) window.opacity = 1f }
    }

    /** Every window [window] owns, at any depth, hidden while it is still on screen: none comes back with it. */
    private fun hideOwned(window: AwtWindow) {
        for (owned in window.ownedWindows) {
            hideOwned(owned)
            if (owned.isVisible) owned.isVisible = false
        }
    }

    /** The menu closed: its content is let go, and the window is kept hidden for the next one — one per owner. */
    fun give(owner: AwtWindow, dialog: ComposeDialog, clickThrough: Boolean = false) {
        // Gone with the window it hung from, which AWT disposes of after what it owns (the task picker leaving with a menu
        // open in it, the app closing): there is nothing left to keep, and its content cannot be let go twice.
        if (!dialog.isDisplayable) return
        val spare = if (clickThrough) spareBubble else spare
        // Its own menus first (a menu opened in this menu, the configurations tree's next column): hidden WITH their
        // owner, AWT shows them again when that window is next shown — reused for another menu, it brought back an
        // empty grey window where the closed child had been (seen on screen, 2026-11-04).
        hideOwned(dialog)
        dialog.isVisible = false
        shownWhole(dialog)
        dialog.setContent { }
        if (owner.isDisplayable && spare[owner] == null) spare[owner] = dialog else dialog.dispose()
    }

    /** Makes [owner]'s menu window ahead of its first menu, native peer included. Never shown here. */
    fun warm(owner: AwtWindow) {
        if (!MENUS_ARE_WINDOWS || spare[owner] != null) return
        runCatching {
            spare[owner] = make(owner).apply {
                setSize(2, 2)
                addNotify()
            }
        }
    }
}

/** What the desktop's `main` calls once its window is up: see [MenuWindows.warm]. */
fun warmMenuWindows(owner: AwtWindow) {
    RightPresses.install()
    MenuWindows.warm(owner)
}

/**
 * **A text field's own right-click menu** (cut, copy, paste, select all) as a window of its own too — Compose draws
 * it through whatever `LocalContextMenuRepresentation` holds, which the desktop's `main` sets to this. It opens at the
 * pointer, leaves the keyboard with the field it is about, and is a menu like the others: registered with the host,
 * closed by the first press outside it ([transientMenuDismissal]).
 */
object OwnWindowContextMenuRepresentation : androidx.compose.foundation.ContextMenuRepresentation {
    @Composable
    override fun Representation(
        state: androidx.compose.foundation.ContextMenuState,
        items: () -> List<androidx.compose.foundation.ContextMenuItem>,
    ) {
        val open = state.status is androidx.compose.foundation.ContextMenuState.Status.Open
        val close = { state.status = androidx.compose.foundation.ContextMenuState.Status.Closed }
        val rowsHere = LocalOthersRows.current(null)
        // Anomaly 2026-12-10 (*"the right-click menu in the field of the elapsed row of a timer doesn't seem to be a normal
        // window"*): it was a bare list of items. User rule 2026-11-12: every menu is a Search window of its entries
        // ([ActionMenu]) — this one too, at the pointer, closed once its entry has acted on the field.
        ActionMenu(
            org.example.project.scheduler.domain.ContextDomain.TEXT_FIELD_MENU,
            open = open,
            onDismiss = close,
            // User 2026-12-16: the rows of the value or the action the field stands in first ([LocalOthersRows]).
            actions = if (!open) emptyList() else rowsHere.map { row -> MenuAction(row.label, id = row.id) { row.onClick(); close() } } +
                items().map { item -> MenuAction(item.label) { item.onClick(); close() } },
            atPointer = true,
        )
    }
}

/**
 * **The right-clicks of the app, as AWT sees them** — before any of its components handles one, so a menu composed after
 * the press can tell a right-click came ([count]) and where ([window]), and a menu as it opens whether a right-click
 * opened it ([justPressed]). Decided per input event (`docs/PLATFORMS.md`): the button of the press itself.
 */
internal object RightPresses {
    /** How many right presses the app has heard: read in composition, so a new one recomposes the open menus. */
    var count: Int by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** The window the last right press landed in. */
    var window: AwtWindow? = null
        private set

    /** Whether the last press of any button was the right one. */
    private var lastWasRight: Boolean = false

    /** How many presses of any button the app has heard ([MenuSession.settling]). */
    var presses: Long = 0L
        private set

    /** When the last right press was heard ([System.nanoTime]). */
    private var lastRightAt: Long = 0L

    /**
     * Whether a menu opening now was opened by a right-click: the last press was the right button's, and a moment ago — a
     * right-click's menu opens a frame or two after it, where a pop-up opened by a hover long after one is not its menu.
     */
    fun justPressed(): Boolean = lastWasRight && System.nanoTime() - lastRightAt < RIGHT_CLICK_OPENS_WITHIN_NANOS

    init {
        runCatching {
            java.awt.Toolkit.getDefaultToolkit().addAWTEventListener({ event ->
                if (event is java.awt.event.MouseEvent && event.id == java.awt.event.MouseEvent.MOUSE_PRESSED) {
                    presses++
                    lastWasRight = javax.swing.SwingUtilities.isRightMouseButton(event)
                    if (lastWasRight) {
                        val source = event.component
                        window = source as? AwtWindow ?: source?.let { javax.swing.SwingUtilities.getWindowAncestor(it) }
                        lastRightAt = System.nanoTime()
                        count++
                    }
                }
            }, java.awt.AWTEvent.MOUSE_EVENT_MASK)
        }
    }

    /** Installs the listener ahead of the first menu: the press that opens it must already be heard. */
    fun install() = Unit

    private const val RIGHT_CLICK_OPENS_WITHIN_NANOS = 750_000_000L
}

/** Where the pointer is, in pixels of [owner]'s content — what an anchor is said in. Null where it cannot be asked. */
private fun pointerIn(owner: AwtWindow): Offset? =
    runCatching {
        val at = pointerOnScreen() ?: return@runCatching null
        val origin = ((owner as? RootPaneContainer)?.contentPane ?: owner).locationOnScreen
        val scale = owner.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        Offset(((at.x - origin.x) * scale).toFloat(), ((at.y - origin.y) * scale).toFloat())
    }.getOrNull()

/** Where a menu window stands and the size it is shown at ([menuPlacement]), in AWT units. */
private class Placed(val at: Point, val size: Dimension)

private fun MenuFit.placed() = Placed(Point(at.x, at.y), Dimension(size.width, size.height))

/**
 * **Where a menu of [size] (AWT units) opens, on the screen**, by `docs/general/window_row.md` § *caller* ([popupFit], [pointFit]).
 * [anchor], [list] and [offsetPx] are pixels in [owner]'s content; the offset moves the anchor (the window bar's menu: the
 * bar, at the pointer's x). User rule 2026-11-16: *"No window must appear outside the app."* The room it has is the APP's
 * window (its content, as shown on the screen's work area).
 */

private fun menuPlacement(
    owner: AwtWindow,
    anchor: Rect,
    offsetPx: Offset,
    size: Dimension,
    /** The menu, told where it is placed and by what: it stays there once it has opened ([StandingPopup]). */
    standing: StandingPopup,
    /** Where it is shown whole, in its first moments: put back against its caller by the edge that touched it ([reStuck]). Null: placed afresh. */
    keeping: Point? = null,
    list: Rect? = null,
    /** Opened by a caller (a field, a button, an arrow), not a right-click: placed by [popupFit] (user rule 2026-12-16). */
    fromCaller: Boolean = false,
    /** The rows of [list] ([CallerRows]), in [owner]'s pixels. */
    rows: CallerRows? = null,
    /** The row its point stands in ([LocalPointRow]), in [owner]'s pixels: placed against it, nearest the point ([pointFit]). */
    pointRow: Rect? = null,
    /** Following the mouse ([LocalFollowsCaller], a hover bubble): its anchor is a point it sticks to ([pointFit]). */
    followsPoint: Boolean = false,
    /** The least width its rows need ([LocalPopupLeastWidth]). */
    leastWidth: androidx.compose.ui.unit.Dp = POPUP_LEAST_WIDTH,
): Placed {
    // A right-click's menu: opened at a point, placed by [pointFit] (docs/general/window_row.md § caller).
    val atPoint = !fromCaller
    val on = rectOnScreen(owner, anchor, offsetPx)
    val listOn = list?.let { rectOnScreen(owner, it, Offset.Zero) }
    val area = appArea(owner)
        ?: workAreaAt(ScreenPoint(on.left, on.top))?.let { IntRect(it.x, it.y, it.x + it.width, it.y + it.height) }
        ?: return Placed(keeping ?: Point(on.left, on.bottom), size)
    // docs/general/window_row.md § caller: a caller's pop-up is put back against the caller's ROW ([callerRowOf]).
    val rowsOn = if (fromCaller || atPoint) rows?.shown { rectOnScreen(owner, it, Offset.Zero) }.orEmpty() else emptyList()
    // A point in a row its caller gives (a hover bubble's element under the pointer): that row is the caller's.
    val pointRowOn = pointRow?.let { rectOnScreen(owner, it, Offset.Zero) }
    val held = pointRowOn ?: if (fromCaller) callerRowOf(on, listOn, rowsOn) else on
    // docs/general/window_row.md § caller: THE placement of every menu — a caller's by [popupFit], a right-click's at its point by
    // [pointFit], both [placeByGeneralMd]. No other answer is reachable from here (`PopupPlacementFunnelTest`).
    // AWT units are dp (AWT applies the screen's scale): the least is [popupLeast] of 1.
    standing.opens()
    val fit = if (followsPoint || pointRowOn != null) pointFit(IntOffset(on.left, on.top), IntSize(size.width, size.height), area, listOn, rowsOn, least = popupLeast(1f, leastWidth), row = pointRowOn, standing = standing)
    else if (fromCaller) popupFit(on, IntSize(size.width, size.height), area, listOn, rowsOn, least = popupLeast(1f, leastWidth), standing = standing)
    else pointFit(IntOffset(on.left, on.top), IntSize(size.width, size.height), area, listOn, rowsOn, least = popupLeast(1f, leastWidth), standing = standing)
    // A pop-up come off its caller by a change of size: back against it by the edge the pointer crossed (anomaly 2026-11-19).
    val back = keeping?.let { reStuck(IntOffset(it.x, it.y), IntSize(size.width, size.height), held, area, if (atPoint) null else listOn) }
    if (back != null) {
        standing.standsAt(IntRect(back.x, back.y, back.x + size.width, back.y + size.height))
        return Placed(Point(back.x, back.y), size)
    }
    return fit.placed()
}

/** [r] (pixels of [owner]'s content, moved by [by]) on the screen, in AWT units. */
private fun rectOnScreen(owner: AwtWindow, r: Rect, by: Offset): IntRect {
    val pane = (owner as? RootPaneContainer)?.contentPane
    val origin = runCatching { (pane ?: owner).locationOnScreen }.getOrNull() ?: owner.location
    val scale = owner.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    fun screen(px: Float) = (px / scale).roundToInt()
    return IntRect(
        left = origin.x + screen(r.left + by.x),
        top = origin.y + screen(r.top + by.y),
        right = origin.x + screen(r.right + by.x),
        bottom = origin.y + screen(r.bottom + by.y),
    )
}

/**
 * User rule 2026-11-16: **the room every menu and pop-up has — the app's window**, its content on the screen (the window
 * at the root of the menus [owner] hangs from), cut to the work area of the screen it is on. Null where it cannot be read.
 */
private fun appArea(owner: AwtWindow): IntRect? = runCatching {
    val app = generateSequence(owner) { it.owner }.last()
    if (!app.isShowing) return@runCatching null
    // Opened from a window over the other applications: that window's screen is its room, not the window.
    if (app in WINDOWS_OVER_ALL) return@runCatching workAreaAt(ScreenPoint(app.x + app.width / 2, app.y + app.height / 2))?.toIntRect()
    val pane = (app as? RootPaneContainer)?.contentPane ?: app
    val at = pane.locationOnScreen
    val own = IntRect(at.x, at.y, at.x + pane.width, at.y + pane.height)
    val work = workAreaAt(ScreenPoint(own.left + own.width / 2, own.top + own.height / 2))
    if (work == null) own
    else IntRect(maxOf(own.left, work.x), maxOf(own.top, work.y), minOf(own.right, work.x + work.width), minOf(own.bottom, work.y + work.height))
        .takeIf { it.width > 0 && it.height > 0 } ?: own
}.getOrNull()

internal fun java.awt.Rectangle.toIntRect() = IntRect(x, y, x + width, y + height)

/**
 * The app's windows that stand over the other applications, outside its own (the task picker, [TaskPickerOverlay]): a pop-up
 * opened from one has that screen for its room, where any other stays in the app's window.
 */
internal val WINDOWS_OVER_ALL: MutableSet<AwtWindow> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

/** Where the pointer is on the screen (AWT units), null where it is not said; a check of real windows moves it itself. */
internal var pointerOnScreen: () -> Point? = { runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull() }

/** How far the pointer goes on the screen (AWT units), step by step: a drag said in a window that moves with it says nothing of that. */
internal class PointerSteps {
    private var last: Point? = null

    fun starts() {
        last = pointerOnScreen()
    }

    /**
     * A drag starts that has already gone some way (it is one only once the pointer has moved): what hears it says that first move,
     * its window not moved yet ([step] null), and the screen the next ones.
     */
    fun forgets() {
        last = null
    }

    /** Its move since the last step; null where the screen does not say, or at the first after [forgets]. */
    fun step(): Offset? {
        val before = last
        val now = pointerOnScreen()
        last = now
        return if (before == null || now == null) null else Offset((now.x - before.x).toFloat(), (now.y - before.y).toFloat())
    }
}

/** A window carried by the pointer, read off the screen ([PopupWindowControl.drag]). */
internal class CarriedWindow {
    /** Where the pointer holds it, from its corner; null while it holds nothing. */
    private var grip: Point? = null

    /** The pointer, having gone [travelled] (its px) since it took it: it follows from there on. */
    fun starts(window: AwtWindow, travelled: Offset) {
        val pointer = pointerOnScreen() ?: return
        val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        grip = Point(pointer.x - window.x - (travelled.x / scale).roundToInt(), pointer.y - window.y - (travelled.y / scale).roundToInt())
        follows(window)
    }

    /**
     * Held, it follows the pointer, whole on the pointer's screen (docs/general/window_row.md § caller: *"It must never be hidden by the
     * sides"*): the work area it is in then, null while nothing holds it. [ends]: let go there.
     */
    fun follows(window: AwtWindow, ends: Boolean = false): IntRect? {
        val held = grip ?: return null
        if (ends) grip = null
        val pointer = pointerOnScreen() ?: return null
        val screen = (workAreaAt(ScreenPoint(pointer.x, pointer.y)) ?: window.graphicsConfiguration.bounds).toIntRect()
        window.location = Point(
            (pointer.x - held.x).coerceIn(screen.left, maxOf(screen.left, screen.right - window.width)),
            (pointer.y - held.y).coerceIn(screen.top, maxOf(screen.top, screen.bottom - window.height)),
        )
        return screen
    }
}

/** How long after a menu opens the keyboard settling is not taken for the user going elsewhere ([MenuSession]). */
private val SETTLE_NANOS = POPUP_SETTLES.inWholeNanoseconds
