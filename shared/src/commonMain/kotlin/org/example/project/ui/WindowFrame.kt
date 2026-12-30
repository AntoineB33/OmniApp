package org.example.project.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Color
import org.example.project.scheduler.domain.WindowColorSpace
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.SearchDomain
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

/*
 * # Every window in the app wears this frame
 *
 * `docs/invariants/popups.md`. A window of this app — a lateral-menu window, a task's edit window, a
 * period's, a notice — is one thing with one set of manners, and they are all here rather than in each
 * window's own file:
 *
 *  - **it stays until it is closed.** No window leaves because a press landed somewhere else. The single
 *    exception is a right-click contextual MENU or a drop-down, which is not a window and still closes on
 *    the first press outside it ([TransientMenuHost]);
 *  - **it has a head**, which is the handle it is dragged by and carries the five buttons below;
 *  - **fill width / fill height / reduce / maximize / close**, in that order. Maximize is exactly "fill
 *    both axes" ([WindowFill.Both]) rather than a sixth, separate state — pressing the two fill buttons in
 *    turn therefore lands on the same window as pressing maximize, and un-maximizing puts back the size and
 *    position the window had before the first of them;
 *  - **double-clicking the head** maximizes it, and un-maximizes it when it already is;
 *  - **it is resized by any edge or corner** — the top ones kept inside the head's top padding, so they never
 *    cover a head button, and growing upward stopping at the content area's top, so the head stays reachable;
 *  - **reduced windows go to the bar along the bottom of the app** ([WindowBar]), which is drawn
 *    over the lateral menu because a window reduced while the menu is open must not be filed behind it.
 *
 * Why one composable instead of a shared "header" helper: the five buttons and the three edges are not
 * decoration, they are the *same* geometry ([WindowFrameState]) read five ways. A second copy of that
 * arithmetic is how two windows come to disagree about what "maximized" means — the mistake
 * `AGENTS.md`'s *one rule, one funnel* names.
 */

/** A half of the content area the app holds a window in, across its whole width ([WindowFrameState.holdHalf]). */
enum class WindowHalf { Top, Bottom }

/** Which axes a window has been told to fill. [Both] is what "maximized" means. */
enum class WindowFill {
    None,
    Width,
    Height,
    Both,
    ;

    val fillsWidth: Boolean get() = this == Width || this == Both
    val fillsHeight: Boolean get() = this == Height || this == Both

    fun withWidth(on: Boolean): WindowFill = of(on, fillsHeight)
    fun withHeight(on: Boolean): WindowFill = of(fillsWidth, on)

    companion object {
        fun of(width: Boolean, height: Boolean): WindowFill =
            when {
                width && height -> Both
                width -> Width
                height -> Height
                else -> None
            }
    }
}

/** Smallest a window may be dragged down to, in px at a 1× density — below this the head stops fitting. */
const val MIN_WINDOW_WIDTH_PX: Float = 220f

/** …and its vertical counterpart: the head plus a usable sliver of content. */
const val MIN_WINDOW_HEIGHT_PX: Float = 120f

/**
 * The geometry of ONE window, and every gesture that can move it.
 *
 * Deliberately a plain observable class rather than a bundle of `remember`s inside each window: the
 * reduce bar at the bottom of the app has to see every window's [minimized] flag, the frame has to see
 * the same numbers the resize edges write, and `App` has to be able to persist them. It is also the whole
 * of the arithmetic, so it can be tested without a UI (`WindowFrameStateTest`).
 *
 * [offset] is the drag offset from the window's centred resting position, in px — the same quantity
 * `WindowPlacement` has always persisted. [size] is the window's size in px; `0` on an axis means "not
 * measured yet", filled in from the first layout pass ([measured]).
 *
 * The **normal** geometry (position and size with no axis filled) is remembered separately, because
 * filling an axis overwrites what is on screen and un-filling has to put it back — per axis, so that
 * releasing "fill width" on a window that is also filling its height restores only its width.
 */
class WindowFrameState(
    val id: String,
    initialOffset: Offset = Offset.Zero,
    initialSize: Size = Size.Zero,
    val minWidth: Float = MIN_WINDOW_WIDTH_PX,
    val minHeight: Float = MIN_WINDOW_HEIGHT_PX,
    /**
     * The chrome state the window was last left in ([WindowChromeMemory]), or null for none. [initialOffset]
     * and [initialSize] are then its NORMAL geometry, which is what un-filling an axis goes back to.
     */
    initialChrome: WindowChrome? = null,
) {
    var offset: Offset by mutableStateOf(initialOffset)
        private set

    var size: Size by mutableStateOf(initialSize)
        private set

    var fill: WindowFill by mutableStateOf(initialChrome?.fill ?: WindowFill.None)
        private set

    var minimized: Boolean by mutableStateOf(initialChrome?.minimized ?: false)
        private set

    /** What [WindowChromeMemory] keeps of this window: its filled axes, and whether it is reduced. */
    val chrome: WindowChrome get() = WindowChrome(fill, minimized)

    private var normalOffset: Offset = initialOffset
    private var normalSize: Size = initialSize

    /** Maximized is not a state of its own: it is both axes filled. */
    val maximized: Boolean get() = fill == WindowFill.Both

    /**
     * Anomaly 2026-11-15 (*"it jumps away from where I placed it"*): the container the window is centred in, as its last
     * layout found it (the app window's px) — what a top-left asked of it ([placeTopLeftAt]) is read against. It was
     * read against whatever window had last been laid out, in a container that need not be this one's.
     */
    internal var parentInWindow: Rect? = null

    /** A top-left asked before the container was known: taken at the next layout. */
    internal var pendingTopLeft: Offset? = null

    /** The geometry to be kept once [pendingTopLeft] is taken. */
    internal var commitWhenPlaced: Boolean = false

    /** Its top-left put at [topLeft] (the app window's px): now if its container is known, else at its next layout. */
    fun placeTopLeftAt(topLeft: Offset) {
        val parent = parentInWindow
        if (parent == null) {
            pendingTopLeft = topLeft
            return
        }
        pendingTopLeft = null
        val target = frameOffsetAt(topLeft, size, parent)
        half = null
        offset = target
        normalOffset = target
    }

    /**
     * The offset actually applied. A filled axis is pinned to the container, so the drag offset on that
     * axis is not applied — but it is not *forgotten* either, which is what lets un-filling restore it.
     */
    val appliedOffset: Offset
        get() = Offset(if (fill.fillsWidth) 0f else offset.x, if (fill.fillsHeight) 0f else offset.y)

    /**
     * The size the first layout pass measured, adopted for any axis that has none yet. Called from the
     * frame's `onGloballyPositioned`, so a window that has never been resized still knows the numbers the
     * resize edges do arithmetic on. A filled axis is skipped: what it measures is the container, not the
     * window's own size, and adopting it would make un-filling a no-op.
     */
    fun measured(measured: Size) {
        val width = if (size.width <= 0f && !fill.fillsWidth) measured.width else size.width
        val height = if (size.height <= 0f && !fill.fillsHeight) measured.height else size.height
        if (width != size.width || height != size.height) {
            size = Size(width, height)
            normalSize = Size(
                if (normalSize.width <= 0f && !fill.fillsWidth) width else normalSize.width,
                if (normalSize.height <= 0f && !fill.fillsHeight) height else normalSize.height,
            )
        }
    }

    /** A drag of the head. A filled axis does not move: the window is pinned to the container on it. */
    fun moveBy(delta: Offset) {
        val dx = if (fill.fillsWidth) 0f else delta.x
        val dy = if (fill.fillsHeight) 0f else delta.y
        if (dx == 0f && dy == 0f) return
        half = null
        offset = Offset(offset.x + dx, offset.y + dy)
        normalOffset = Offset(normalOffset.x + dx, normalOffset.y + dy)
    }

    /**
     * The LEFT edge dragged by [dx] px. The window is centred, so growing it leftwards by `d` moves its
     * centre by `-d/2` — that is what keeps the *other* edge where the user left it, which is the whole
     * point of grabbing this one rather than the opposite one. Clamped at [minWidth], and the offset moves
     * by the width actually applied, so a clamped drag does not slide the window sideways.
     */
    fun resizeLeftBy(dx: Float) {
        if (fill.fillsWidth) return
        val width = (size.width - dx).coerceAtLeast(minWidth)
        val applied = size.width - width
        if (applied == 0f) return
        setNormalWidth(width)
        setNormalOffsetX(offset.x + applied / 2f)
    }

    /** The RIGHT edge dragged by [dx] px: the left edge stays, so the centre moves by half of it. */
    fun resizeRightBy(dx: Float) {
        if (fill.fillsWidth) return
        val width = (size.width + dx).coerceAtLeast(minWidth)
        val applied = width - size.width
        if (applied == 0f) return
        setNormalWidth(width)
        setNormalOffsetX(offset.x + applied / 2f)
    }

    /** The BOTTOM edge dragged by [dy] px: the head stays where it is, so the centre moves by half of it. */
    fun resizeBottomBy(dy: Float) {
        if (fill.fillsHeight) return
        val height = (size.height + dy).coerceAtLeast(minHeight)
        val applied = height - size.height
        if (applied == 0f) return
        half = null
        setNormalHeight(height)
        setNormalOffsetY(offset.y + applied / 2f)
    }

    /**
     * The TOP edge dragged by [dy] px: the bottom edge stays, so the centre moves by half of it — the bottom
     * edge's mirror. Growing upward stops at the top of the content area (the height [clampVertical] last
     * saw), never beyond: past it the head would leave the screen, and the clamp would then push the whole
     * window down — the bottom edge moving instead of the top.
     */
    fun resizeTopBy(dy: Float) {
        if (fill.fillsHeight) return
        var height = (size.height - dy).coerceAtLeast(minHeight)
        if (containerHeight > 0f) {
            val top = (containerHeight - size.height) / 2f + offset.y
            height = height.coerceAtMost(size.height + top.coerceAtLeast(0f))
        }
        val applied = size.height - height
        if (applied == 0f) return
        half = null
        setNormalHeight(height)
        setNormalOffsetY(offset.y + applied / 2f)
    }

    /** The content area's height as [clampVertical] last saw it — what bounds [resizeTopBy]. */
    private var containerHeight: Float = 0f

    /**
     * Keeps the **head reachable**: whatever the window's size and wherever it was dragged, its head stays
     * between the top of the content area and its lowest row. An over-tall window (a small screen, a window
     * dragged up) would otherwise put its own head — and with it every one of its five buttons — out of
     * reach, which is the one state a window manager must not allow.
     *
     * Called from the frame's layout with the container's and the window's measured heights. Clamping a
     * fixed point converges, so re-applying it on every layout pass is safe.
     */
    fun clampVertical(containerHeight: Float, windowHeight: Float, headHeight: Float) {
        if (containerHeight > 0f) this.containerHeight = containerHeight
        if (minimized || fill.fillsHeight) return
        if (containerHeight <= 0f || windowHeight <= 0f || headHeight <= 0f) return
        val restingTop = (containerHeight - windowHeight) / 2f
        val lowestTop = (containerHeight - headHeight).coerceAtLeast(0f)
        // The two ends, as offsets: the head's top at 0, and at the lowest row it may occupy. Which is the
        // lower number depends on whether the window is taller than the container, so they are ordered.
        val atTop = -restingTop
        val atBottom = lowestTop - restingTop
        // What the window was asked to stand at, not what the last clamp left (anomaly 2026-10-14): at launch the
        // content area is laid out at the app window's small restored size before it is maximized, and a clamp that
        // forgot the asked place left a window put in the top half ~80 dp down for good. While nothing else has moved
        // it since the clamp, it goes back toward that place as the content area grows.
        val wanted = clampedFrom?.takeIf { offset.y == clampedTo } ?: offset.y
        val y = wanted.coerceIn(minOf(atTop, atBottom), maxOf(atTop, atBottom))
        clampedFrom = wanted.takeIf { it != y }
        clampedTo = y
        if (y != offset.y) setNormalOffsetY(y)
    }

    /** The offset [clampVertical] last moved the window away from, and the one it moved it to. */
    private var clampedFrom: Float? = null
    private var clampedTo: Float = 0f

    /**
     * The half of the content area the app put this window in ([holdHalf]), held until the hand moves, resizes or
     * fills it — or null. In memory only.
     */
    var half: WindowHalf? = null
        private set

    /**
     * **The app puts the window in the top or the bottom half of the content area, across its whole width**
     * (user rule 2026-10-13, the "unfocused notif" window and its calendar). A RULE, fitted at every layout
     * ([fitHalf]), never a size worked out once: anomaly 2026-10-14 — the halves were measured at launch off the app
     * window's restored 800 × 600 before it was maximized, and stayed that small.
     */
    fun holdHalf(which: WindowHalf) {
        minimized = false
        applyFill(WindowFill.Width)
        half = which
    }

    /**
     * The held [half] fitted to a content area [containerHeight] px tall: half its height, against its top or its
     * bottom. True when that moved or resized the window — a geometry to keep.
     */
    fun fitHalf(containerHeight: Float): Boolean {
        val which = half ?: return false
        if (containerHeight <= 0f || minimized || fill.fillsHeight) return false
        val height = containerHeight / 2f
        val y = if (which == WindowHalf.Top) -containerHeight / 4f else containerHeight / 4f
        if (size.height == height && offset.y == y) return false
        setNormalHeight(height)
        setNormalOffsetY(y)
        return true
    }

    fun setFillWidth(on: Boolean) = applyFill(fill.withWidth(on))

    fun setFillHeight(on: Boolean) = applyFill(fill.withHeight(on))

    /**
     * A drag of a MAXIMIZED window's head (user rule 2026-10-01): the window goes back to its normal size and is
     * carried by the pointer — as a desktop's own windows are. [pointer] is where the pointer is, in the head's
     * coordinates, which are the content area's while the window is maximized ([containerWidth] its width). The
     * pointer keeps its place across the head proportionally — a grab at a third of the way along is a third of the
     * way along the normal width — and its height, so the head stays under it; the drag then moves the window
     * ([moveBy]). [fallbackSize] is the size the window opens at when it has never had one of its own (it was opened
     * maximized). Anything but a maximized window is left alone.
     */
    fun unmaximizeUnder(pointer: Offset, containerWidth: Float, fallbackSize: Size) {
        if (!maximized || containerWidth <= 0f) return
        val width = normalSize.width.takeIf { it > 0f } ?: fallbackSize.width
        val height = normalSize.height.takeIf { it > 0f } ?: fallbackSize.height
        val fraction = (pointer.x / containerWidth).coerceIn(0f, 1f)
        // The window is centred, so an offset is measured from where it would rest.
        val left = pointer.x - fraction * width
        val x = left - (containerWidth - width) / 2f
        val y = if (containerHeight > 0f) -(containerHeight - height) / 2f else normalOffset.y
        normalOffset = Offset(x, y)
        applyFill(WindowFill.None)
    }

    /**
     * PRD §6 (user rule 2026-10-01): a window's layout put back by an undo or a redo — its normal geometry, its filled
     * axes and whether it is reduced, all at once, as they were recorded. A size of zero on an axis is "never
     * resized", the window's default.
     */
    fun applyLayout(offset: Offset, size: Size, fill: WindowFill, minimized: Boolean) {
        half = null
        normalOffset = offset
        normalSize = size
        this.offset = offset
        this.size = size
        this.fill = fill
        this.minimized = minimized
    }

    /** The maximize button, and the head's double-click: both axes, or back to the normal geometry. */
    fun toggleMaximize() = applyFill(if (maximized) WindowFill.None else WindowFill.Both)

    fun minimize() {
        minimized = true
    }

    /** Back from the reduce bar. The window returns exactly as it was, filled axes included. */
    fun restore() {
        minimized = false
    }

    private fun applyFill(next: WindowFill) {
        val previous = fill
        if (next == previous) return
        half = null
        if (previous == WindowFill.None) {
            normalOffset = offset
            normalSize = size
        }
        fill = next
        if (previous.fillsWidth && !next.fillsWidth) {
            offset = Offset(normalOffset.x, offset.y)
            size = Size(normalSize.width, size.height)
        }
        if (previous.fillsHeight && !next.fillsHeight) {
            offset = Offset(offset.x, normalOffset.y)
            size = Size(size.width, normalSize.height)
        }
    }

    private fun setNormalWidth(width: Float) {
        half = null
        size = Size(width, size.height)
        normalSize = Size(width, normalSize.height)
    }

    private fun setNormalHeight(height: Float) {
        size = Size(size.width, height)
        normalSize = Size(normalSize.width, height)
    }

    private fun setNormalOffsetX(x: Float) {
        offset = Offset(x, offset.y)
        normalOffset = Offset(x, normalOffset.y)
    }

    private fun setNormalOffsetY(y: Float) {
        offset = Offset(offset.x, y)
        normalOffset = Offset(normalOffset.x, y)
    }
}

/**
 * Every framed window that is currently composed, so the app can draw the reduce bar, answer "which window
 * has the keyboard", and know **what is drawn over what**.
 *
 * The three questions are here together because they are the same registry read three times, and because
 * all of them outlive the window's own file: the bar is drawn at the app root (it has to cross the lateral
 * menu), the tree reads the keyboard answer through a composition local, exactly as it used to read
 * [TransientMenuHost.anyOpen], and the stacking order has to compare a lateral-menu window against a
 * per-object one.
 */
class WindowFrameHost {
    /** A half asked for ([holdHalf]) before its window's frame exists — taken by the frame as it is made. */
    private val pendingHalves = HashMap<String, WindowHalf>()

    /**
     * The window [id] is put in [which] half of the content area and held there ([WindowFrameState.holdHalf]) — at
     * once if it is up, else as its frame is made: a window the app has just opened has no frame until the next
     * composition.
     */
    fun holdHalf(id: String, which: WindowHalf) {
        val frame = entries.firstOrNull { it.id == id }?.state
        if (frame != null) frame.holdHalf(which) else pendingHalves[id] = which
    }

    /** The half asked for [id] before its frame was made, handed over once. */
    internal fun takePendingHalf(id: String): WindowHalf? = pendingHalves.remove(id)

    /**
     * The content area the windows stand in, in the app window's pixels, as the last window laid out saw it — what a
     * pop-up becoming a window is placed against ([frameOffsetAt], [PopupDetacher]). Plain, read on demand.
     */
    var area: androidx.compose.ui.geometry.Rect? = null
        internal set

    /** A layout asked for [id] before its frame was made ([placeAt]), handed over once. */
    private val pendingLayouts = HashMap<String, (WindowFrameState) -> Unit>()

    /**
     * The window [id] put at [topLeft] (the app window's pixels) at [size], then [then] done to it — at once if it is up,
     * else as its frame is made. A pop-up becoming a window ([PopupDetacher]): it opens where the pop-up stood, and follows
     * the hand while the drag that made it goes on. The top-left is read against the window's OWN container, by the frame
     * ([WindowFrameState.placeTopLeftAt]); [commit] keeps the geometry once placed (the end of a drag, a button).
     */
    fun placeAt(
        id: String,
        topLeft: androidx.compose.ui.geometry.Offset,
        size: androidx.compose.ui.geometry.Size,
        commit: Boolean = true,
        then: (WindowFrameState) -> Unit = {},
    ) {
        val apply = { frame: WindowFrameState ->
            frame.applyLayout(frame.offset, size, WindowFill.None, minimized = false)
            frame.placeTopLeftAt(topLeft)
            then(frame)
            if (commit) {
                if (frame.pendingTopLeft == null) entries.firstOrNull { it.id == id }?.commit?.invoke()
                else frame.commitWhenPlaced = true
            }
        }
        val frame = entries.firstOrNull { it.id == id }?.state
        if (frame != null) apply(frame) else pendingLayouts[id] = apply
    }

    internal fun takePendingLayout(id: String): ((WindowFrameState) -> Unit)? = pendingLayouts.remove(id)

    class Registration(
        val id: String,
        title: String,
        val state: WindowFrameState,
        /** Whether this window takes the keyboard off the task tree while it is the focused one. */
        val claimsKeyboard: Boolean,
        /**
         * What a lateral-menu button made from this window's ☆ names it by: the frame id of a lateral-menu
         * window, the [WindowInstance.menuKey] of a per-object one, null for a window no button can reopen.
         */
        menuKey: String?,
        val onClose: () -> Unit,
    ) {
        /**
         * The default window whose part of the colour cube this window takes its colour in, where the frame id does
         * not say it ([WindowColorSpace.kindOf]): the "unfocused notif" window is a Search window by its id. Read
         * once, as the window opens ([register]).
         */
        var colorKind: String? = null

        /** Observable for the reason [title] is: a per-object window moves on to another object while it stands. */
        var menuKey: String? by mutableStateOf(menuKey)

        /** What keeps the window's geometry, as the end of a drag does ([placeAt]). */
        var commit: (() -> Unit)? = null

        /**
         * What the reduce bar's chip reads. Observable and mutable rather than a `val` re-registered on
         * every change: a window titled after its subject (a task's edit window is titled with the task)
         * is re-titled while it stands there, and re-registering would take the keyboard back off whatever
         * the user had moved to.
         */
        var title: String by mutableStateOf(title)
    }

    private val entries = mutableStateListOf<Registration>()

    /**
     * PRD §7 (user rule 2026-10-01): **a window's own name**, by frame id — what its tab AND its head read instead of
     * the window's title: the name of the lateral-menu button the user made that created the window, or the one typed
     * after the head's "Rename" (user rule 2026-10-15). A name the user gave is never overwritten by the title a window
     * works out for itself (a Search window's, [SearchDomain.windowTitle]). Dropped when the window closes
     * ([unregister]); kept by `App` on a placement row of its own so a window that comes back after a restart comes back
     * with it.
     */
    val tabTitles = mutableStateMapOf<String, String>()

    /** `App` writes [tabTitles] down whenever [rename] changes them. */
    var onTabTitlesChanged: (() -> Unit)? = null

    /** What the window bar's tab of [registration] reads: its own name ([tabTitles]), else the window's title. */
    fun tabTitleOf(registration: Registration): String = tabTitles[registration.id] ?: registration.title

    /**
     * The head's "Rename" (user rule 2026-10-15): [name] becomes [id]'s own name. Blank — or the very title the window
     * gives itself ([ownTitle]) — gives the name back: the window is called what it says again, and follows it.
     */
    fun rename(id: String, name: String, ownTitle: String) {
        val trimmed = name.trim()
        val before = tabTitles[id]
        if (trimmed.isEmpty() || trimmed == ownTitle) tabTitles.remove(id) else tabTitles[id] = trimmed
        if (tabTitles[id] != before) {
            onTabTitlesChanged?.invoke()
            onRenamed?.invoke(id, before, tabTitles[id])
        }
    }

    /** The user renamed a window: its name before and after, null being the window's own. A History Unit in `App`. */
    var onRenamed: ((id: String, before: String?, after: String?) -> Unit)? = null

    /**
     * User rule 2026-10-06: **every window's colour**, `0xRRGGBB` by frame id — the background of its head and of its
     * tab ([WindowColorSpace]). Given ONCE, as the window opens ([register]), and kept until it closes ([unregister]):
     * nothing that changes afterwards moves it. Kept by `App` on a placement row of its own ([onColorAssigned]), so a
     * window that comes back after a restart comes back in its colour.
     */
    val colors = mutableStateMapOf<String, Int>()

    /** A window that opened was given a colour: `App` writes [colors] down. */
    var onColorAssigned: (() -> Unit)? = null

    val registrations: List<Registration> get() = entries

    /** The reduced windows, in the order they were opened — the order the bar lists them in. */
    val minimizedWindows: List<Registration> get() = entries.filter { it.state.minimized }

    /** Whether the bar has anything to show. Read by `App` to inset the content area above it. */
    val hasMinimized: Boolean get() = entries.any { it.state.minimized }

    /** The window the last press landed in, or null for the task tree behind them. */
    var focusedId: String? by mutableStateOf(null)
        private set

    /**
     * The app's ONE stacking order, bottom first.
     *
     * It lives here because this class already sees the only two events that decide it: a window OPENING
     * ([register] puts it on top) and a press landing inside one ([focus]). Before that, `App` kept a
     * stacking order of its own for the lateral-menu windows and every per-object window was pinned above
     * the lot of it on a fixed `zIndex(100f)` — correct only while such a window was a thing that left on
     * the next press. A window that STAYS has to be able to go **under** the one the user has moved to, or
     * the priority-weight table stands over every window opened after it (ADR 0014).
     *
     * Deliberately a second list beside [entries] rather than a re-ordering of it: [entries] is the order
     * windows were *opened* in, which is what the reduce bar lists, and a chip must not jump along the bar
     * because its window was raised.
     */
    private val stack = mutableStateListOf<String>()

    /** The stacking order, bottom first. */
    val stackOrder: List<String> get() = stack

    /**
     * The window at the very TOP of it, or null when none is open — what "the front window" means.
     *
     * Every window is in the one stack, so this answers a per-object window standing over a lateral-menu
     * one, which is the case a "topmost lateral-menu window" answer gets wrong: `App`'s lateral-menu
     * button closes the window it names only when that window is already the front one, and with the
     * priority-weight table over the Alarms window it must bring Alarms **back** instead.
     */
    val frontId: String? get() = stack.lastOrNull()

    /** The front window once [id] is gone. Never one still [closing]. */
    fun frontIdExcluding(id: String): String? = stack.lastOrNull { it != id && it !in closing }

    /**
     * **Where the focus goes when [id] closes**: nowhere new while another window has it — closing a window that does
     * not have the focus leaves the focus where it is — else the window that had the focus most recently ([recent]),
     * not reduced and not [closing], and only without one the front window ([frontIdExcluding]). Anomaly 2026-10-14:
     * "timers Search" focused, the app rebuilt, the "unfocused notif" window closed, and the focus went to "Claude
     * quota" — the front of a stack the restart had rebuilt in the order the windows came back, not the window the user
     * had been in. Null: the focus stays as it is.
     */
    fun focusHeirOf(id: String): String? {
        focusedId?.let { if (it != id && it !in closing) return null }
        return recent.firstOrNull { other ->
            other != id && other !in closing && entries.any { it.id == other && !it.state.minimized }
        } ?: frontIdExcluding(id)
    }

    /**
     * The windows a [closeWindows] call has closed that have not unregistered yet. A window leaves the stack only when
     * it leaves composition, a frame later, so without this the focus handed on by the first close of a batch went to
     * a window closing in the same batch — and the state's focus then named a closed window, which `App` opens again
     * (the bar's Reset and "close selection" each left a window open, 2026-10-01).
     */
    private val closing = mutableSetOf<String>()

    /**
     * **Several windows closed at once** — the bar's Reset and "close selection": each one's own close, over a
     * snapshot, with all of them marked [closing] first, so the focus each close hands on goes to a window that STAYS
     * ([frontIdExcluding]) or nowhere. The one way to close more than one window.
     */
    fun closeWindows(rows: List<Registration>) {
        val snapshot = rows.toList()
        closing += snapshot.map { it.id }
        grouped("Close windows") { snapshot.forEach { it.onClose() } }
    }

    /**
     * Anomaly 2026-11-04 (the bar's Reset undone window by window): **[block], one action on several windows, is ONE
     * History Unit** — `App` gathers what it changes of their layouts ([closeWindows], [minimizeSelection], the bar's Reset).
     */
    var grouped: (label: String, block: () -> Unit) -> Unit = { _, block -> block() }

    /**
     * Where [id] sits in the stack, as a `zIndex`. A window not in it yet — one composing for the first
     * time, whose [register] runs after this pass — reads as the **top**, because a window that has just
     * opened is on top; that is also what keeps it from being drawn under its neighbours for one frame.
     */
    fun zOf(id: String): Float {
        val index = stack.indexOf(id)
        return if (index < 0) stack.size.toFloat() else index.toFloat()
    }

    /**
     * Where a **pair** sits — a window and the companion window it opens beside itself (the History window
     * and its row info, the task-trees list and a tree's detail). The two are drawn in ONE wrapper `Box`, so
     * the pair stands among the app's windows as a single thing, and that thing sits where its **topmost**
     * member does: a press in the companion raises the companion, and the pair has to come forward with it.
     * Reading the first window's z alone is what left the History row-info window unable to bring its pair
     * back over whatever the user had moved to — the press landed in a window and nothing came forward.
     *
     * [companion] is null while the companion is not open. Never its id: an id that is not in the stack
     * reads as the TOP (see [zOf]), so a closed companion would pin the pair over every other window.
     */
    fun zOf(id: String, companion: String?): Float =
        if (companion == null) zOf(id) else maxOf(zOf(id), zOf(companion))

    /** Puts [id] on top. Called when a window opens, on every press inside one, and by `App`'s raises. */
    fun raise(id: String) {
        if (stack.lastOrNull() == id) return
        stack.remove(id)
        stack += id
        rememberedOrder.remove(id)
        rememberedOrder += id
    }

    /**
     * User rule 2026-10-31: **which window stood over which, bottom first, kept across a close** (anomaly 2026-10-14: a
     * restart rebuilt the stack in the order the windows came back). Unlike [stack] it holds the windows of the other
     * pages, and a window that left the screen: `App` keeps it on [AppViewState] and drops the ones closed.
     */
    val rememberedOrder = mutableStateListOf<String>()

    /** What [rememberedOrder] held when the app closed. */
    fun restoreOrder(order: List<String>) {
        rememberedOrder.clear()
        rememberedOrder.addAll(order)
    }

    /** [id] put back in the stack where [rememberedOrder] has it: under the windows remembered over it. */
    private fun placeByMemory(id: String) {
        val rank = rememberedOrder.indexOf(id)
        stack.remove(id)
        val above = stack.indexOfFirst { other -> rememberedOrder.indexOf(other).let { it < 0 || it > rank } }
        if (above < 0) stack += id else stack.add(above, id)
    }

    private fun rememberAtBack(id: String) {
        rememberedOrder.remove(id)
        rememberedOrder.add(0, id)
    }

    /**
     * Whether the focused window answers the keyboard itself, which is what makes the task tree go **deaf**
     * (`TaskTreeView`'s `keyboardOwned`). PRD §4's "type a letter on the selected cell and it starts
     * renaming" would otherwise fire behind the window being typed into.
     *
     * Focus-based, not open-based: a window that no longer leaves on an outside press would otherwise hold
     * the keyboard for as long as it stayed open, and the tree could never be typed in again without
     * closing it. A window that claims the keyboard takes the focus when it opens, and gives it back on the
     * first press in the tree.
     */
    val keyboardClaimed: Boolean
        get() = keyboardClaimedFrom(null)

    /**
     * [keyboardClaimed], for a tree drawn IN the window [frameId] ([LocalFrameId]; null: in none): **another window takes the
     * keyboard off it, never its own** — every Search window answers keystrokes, and the trees of the app are drawn in them.
     */
    fun keyboardClaimedFrom(frameId: String?): Boolean = entries.any { it.id == focusedId && it.claimsKeyboard && it.id != frameId }

    /**
     * User rule 2026-10-18 (*"when the two windows showing the last unfocused notifications automatically appear, they
     * appear at the bottom of the focus rank"*): the windows to open at the BACK — under every other window, last of the
     * windows that had the focus, and not focused — instead of on top, as they register ([register]). The app asks for
     * them; nobody pressed anything.
     */
    private val openingAtBack = mutableSetOf<String>()

    /** [id], about to open, opens at the back ([openingAtBack]). */
    fun openAtBack(id: String) {
        openingAtBack += id
        rememberAtBack(id)
    }

    /**
     * [id], already open, goes to the back: under every other window and last of those that had the focus, brought back
     * from the bar if it was reduced — with no move of the focus. One not open yet opens there ([openAtBack]).
     */
    fun sendToBack(id: String) {
        val entry = entries.firstOrNull { it.id == id } ?: return openAtBack(id)
        entry.state.restore()
        stack.remove(id)
        stack.add(0, id)
        rememberAtBack(id)
        recent.remove(id)
        recent += id
    }

    /** Registers [registration]; true when it opened at the back ([openAtBack]) — it then claims no focus. */
    fun register(registration: Registration): Boolean {
        closing -= registration.id
        entries.removeAll { it.id == registration.id }
        entries += registration
        // Its colour, unless it came back with one: its kind's own while no open window has it, else the one of its
        // kind's part furthest from those in use ([WindowColorSpace.pick]).
        if (registration.id !in colors) {
            val part = WindowColorSpace.partOf(registration.colorKind ?: registration.id)
            colors[registration.id] = WindowColorSpace.pick(part, colors.values)
            onColorAssigned?.invoke()
        }
        // A window that has just opened is the one the user asked for, so it opens on top — unless the app opened it at
        // the back ([openAtBack]).
        if (openingAtBack.remove(registration.id)) {
            stack.remove(registration.id)
            stack.add(0, registration.id)
            recent.remove(registration.id)
            recent += registration.id
            return true
        }
        // Put back by the app (a launch, a change of page), not asked for: it goes where it stood.
        if (!claimOnOpen && registration.id in rememberedOrder) placeByMemory(registration.id) else raise(registration.id)
        return false
    }

    /** The window's title changed. Not a re-registration — see [Registration.title]. */
    fun retitle(id: String, title: String) {
        entries.firstOrNull { it.id == id }?.title = title
    }

    /** The window's ☆ key changed (it moved on to another object) — see [Registration.menuKey]. */
    fun rekey(id: String, menuKey: String?) {
        entries.firstOrNull { it.id == id }?.menuKey = menuKey
    }

    fun unregister(id: String) {
        entries.removeAll { it.id == id }
        recent.remove(id)
        stack.remove(id)
        if (focusedId == id) focusedId = null
        selectedTabs = selectedTabs - id
        if (tabAnchor == id) tabAnchor = null
        closing -= id
    }

    /**
     * The window bar's **selected tabs**, by frame id (user rule 2026-10-01): a click selects its tab alone,
     * Shift+click every tab from the last one clicked to it, Ctrl+click adds or takes one tab ([ClickSelection]).
     * Local view state held in memory only, like the other windows' selections; a closed window leaves it.
     */
    var selectedTabs: Set<String> by mutableStateOf(emptySet())
        private set

    /** The tab the last plain or Ctrl click landed on — where a Shift+click's range starts. */
    private var tabAnchor: String? = null

    /**
     * The window [id] was opened from, by frame id — what puts its tab beside that one's ([WindowTabGroups]). `App`
     * answers it off what the windows hold (a configurations window's Search window, the calendar for a Search window
     * its right-click opened); null for a window that stands alone.
     */
    var tabParentOf: (String) -> String? = { null }

    /**
     * User rule 2026-10-15: *"When the 'unfocused notif' window gets the focus, the linked calendar window must also get
     * the focus, but in second position. The opposite is also true."* — the window that comes with [id] whenever [id]
     * takes the focus ([focus]): `App` answers it for the notifications window and the calendar of its notifications,
     * each the other's. Null for a window that stands alone.
     */
    var focusPartnerOf: (String) -> String? = { null }

    /**
     * User rule 2026-10-06: **a window that closes takes the windows opened from it with it** ([tabParentOf]) — a
     * Search window its configurations windows, the calendar the Search windows its right-click opened. Called by
     * `App` as [id] closes, BEFORE the close hands the focus on: [id] and the windows opened from it are all
     * [closing], so that focus goes to a window that stays. Each of them closes by its own close, which is what
     * takes the windows opened from IT in turn.
     */
    fun closeOpenedFrom(id: String) {
        val opened = entries.filter { it.id != id && it.id !in closing && tabParentOf(it.id) == id }
        if (opened.isEmpty()) return
        closing += id
        closeWindows(opened)
    }

    /**
     * User rule 2026-11-01: **the order the user dragged the tabs into**, by frame id: read before the order of opening,
     * and held through a change of page, which takes tabs out of [entries] and back ([forgetTabPlace] ends it, at a close).
     * Kept by `App` on the `TabOrder` row, like the tabs' names.
     */
    var tabOrder: List<String> by mutableStateOf(emptyList())

    /** The user dragged the tabs: their order before and after. A History Unit in `App`. */
    var onTabOrderChanged: ((before: List<String>, after: List<String>) -> Unit)? = null

    /** The bar: the tabs in the order it draws them, and the lines under them ([WindowTabGroups.layout]). */
    internal val tabLayout: WindowTabGroups.Layout get() = WindowTabGroups.layout(entries.map { it.id }, tabOrder, tabParentOf)

    /** The tab [id] dragged, with all that is linked to it, to stand before the group of [beforeId] (null: at the end). */
    fun moveTab(id: String, beforeId: String?) {
        val layout = tabLayout
        val after = WindowTabGroups.moved(layout, id, beforeId)
        if (after == layout.order) return
        val before = tabOrder
        tabOrder = after
        onTabOrderChanged?.invoke(before, after)
    }

    /**
     * The window [id] closed: its frame id may be another window's tomorrow, which must not stand in its place, nor wear its
     * name or its colour. **Here and not in [unregister]** (anomaly 2026-11-01: *"I opened 'Claude quota', restarted the app,
     * and its title became 'all quotas'"*): a window also unregisters as a change of page takes it off the screen, and the
     * next write of the names then left it out of the row for good.
     */
    fun windowClosed(id: String) {
        if (id in tabOrder) tabOrder = tabOrder - id
        tabTitles.remove(id)
        colors.remove(id)
    }

    /** The selected windows, in bar order — what the bar's menu acts on. */
    private val selectedEntries: List<Registration>
        get() {
            val byId = entries.associateBy { it.id }
            return tabLayout.order.filter { it in selectedTabs }.mapNotNull(byId::get)
        }

    /** Whether the bar menu's "minimize selection" has anything to reduce. */
    val selectionHasShown: Boolean get() = selectedEntries.any { !it.state.minimized }

    /** The bar menu's **close selection**: every selected window closed at once ([closeWindows]). */
    fun closeSelection() {
        closeWindows(selectedEntries)
    }

    /**
     * The bar menu's **minimize selection**: every selected window is reduced; the focused one among them gives the
     * focus up, as a reduce from its tab does, so no hidden window keeps the keyboard. The selection stays.
     */
    fun minimizeSelection() {
        val selected = selectedEntries
        grouped("Minimize windows") { selected.forEach { it.state.minimize() } }
        if (selected.any { it.id == focusedId }) blur()
    }

    /**
     * The bar menu's **open selection**: every selected window comes back and to the top, in bar order, and the last
     * of them takes the focus — one focus change, not one per window. The selection stays ([focus] keeps it).
     */
    fun openSelection() {
        val selected = selectedEntries
        grouped("Open windows") {
            for (entry in selected) {
                entry.state.restore()
                raise(entry.id)
            }
        }
        selected.lastOrNull()?.let { focus(it.id) }
    }

    /**
     * A press on [id]'s tab, with the modifiers held. A plain click is ALSO the taskbar's toggle ([onTabClicked]);
     * a Shift or Ctrl click only changes the selection, so selecting several tabs never reduces or raises a window.
     */
    fun onTabPressed(id: String, shift: Boolean, ctrl: Boolean) {
        // The range is over the tabs as the bar draws them, which is not the order they were opened in.
        val next = ClickSelection.click(tabLayout.order, selectedTabs, tabAnchor, id, shift, ctrl)
        selectedTabs = next.selected
        tabAnchor = next.anchor
        if (!shift && !ctrl) onTabClicked(id)
    }

    /**
     * Told the frame id of every window that TAKES the focus — `App` turns it into the window the user is in
     * (`FocusWindow`), so whatever the press goes on to change is stamped with that window. Called synchronously from
     * [focus], i.e. on the Initial pass of the press, before the press's own handlers commit anything.
     */
    var onFocus: (String) -> Unit = {}

    /**
     * Whether a window that answers keystrokes takes the focus as it OPENS ([WindowFrame]'s registration).
     *
     * True for the whole life of the app but its start: the windows a launch RESTORES were not asked for by
     * anyone, and letting each of them claim the focus as it registered handed it to whichever happened to be
     * composed last (the Search window, in practice) — and recorded that as a move of the focus, so the window
     * the user had left the app on never had it again (anomaly 2026-10-02). `App` turns it off while it puts
     * the windows back, gives the focus to the window the state names, and turns it on.
     */
    var claimOnOpen: Boolean = true

    /**
     * **The windows in the order they last had the focus**, the most recent first — where the focus goes when the
     * focused window closes ([focusHeirOf]). Kept here because [focus] is the one place the focus moves. In memory
     * only: a launch starts with none.
     */
    private val recent = ArrayList<String>()

    /**
     * **The next tab of the window bar in the BAR's order** ([step] `+1` to the right, `-1` to the left, wrapping) —
     * `Ctrl + Tab` / `Ctrl + Shift + Tab`, Chrome's ([TabWalk]):
     * its window comes back if it was reduced and takes the focus ([present]). From no focused window, the first
     * tab to the right, the last to the left. False where the bar has no tab.
     */
    fun walkTabsInBarOrder(step: Int): Boolean {
        val next = TabWalk.next(tabLayout.order, focusedId, step) ?: return false
        present(next)
        return true
    }

    /** A press landed inside [id]: it takes the focus AND comes to the top of the stack. */
    fun focus(id: String) {
        val moved = focusedId != id
        focusedId = id
        recent.remove(id)
        recent.add(0, id)
        raise(id)
        // Its partner in SECOND position — just under it in the stack and the next one in the recent order (what a close
        // hands the focus to) — with no move of the focus of its own. Reduced, it comes back (user rule 2026-10-15: "If
        // one of them got minimized, it must open when one of them gets the focus").
        focusPartnerOf(id)?.takeIf { it != id }?.let { partner -> entries.firstOrNull { it.id == partner } }?.let { entry ->
            val partner = entry.id
            entry.state.restore()
            recent.remove(partner)
            recent.add(1, partner)
            stack.remove(partner)
            stack.add(stack.indexOf(id), partner)
        }
        // The focused window's tab is selected (user rule 2026-10-01). Already among the selected tabs, the selection
        // stands — "open selection" focuses one of its own windows; outside it, the tab is selected alone, the way a
        // plain click on it would.
        if (id !in selectedTabs) {
            selectedTabs = setOf(id)
            tabAnchor = id
        }
        if (moved) onFocus(id)
    }

    /**
     * The user asked for [id] again — pressed the control that opens it while it is already open. It must come
     * back to them however it had been put away: out of the reduce bar, to the top of the stack, and into the
     * focus. Opening it the first time needs none of this ([register] raises it), but asking a second time
     * changes no state of the caller's, so without this the window stays wherever it was, under whatever the
     * user had moved to. Safe before the window registers: the focus and the stack slot are simply taken early.
     */
    fun present(id: String) {
        entries.firstOrNull { it.id == id }?.state?.restore()
        focus(id)
    }

    /**
     * A click on [id]'s tab in the window bar (the app's system tray): a reduced window comes back and takes the
     * focus, a window that does not have the focus takes it (and comes to the top), and the window that HAS the
     * focus is reduced — the taskbar's toggle. A reduced window gives the focus up, so no hidden window keeps
     * the keyboard.
     */
    fun onTabClicked(id: String) {
        val entry = entries.firstOrNull { it.id == id } ?: return
        if (!entry.state.minimized && focusedId == id) {
            entry.state.minimize()
            blur()
        } else {
            present(id)
        }
    }

    /**
     * `Ctrl + W` (user rule 2026-10-15): **the focused window closes**, exactly as its ✕ closes it — its own close, so
     * the focus is handed on as by every close (`App`'s `focusAfterClose`). A reduced window has given the focus up;
     * with none focused nothing closes. False then.
     */
    fun closeFocused(): Boolean {
        val focused = entries.firstOrNull { it.id == focusedId && !it.state.minimized } ?: return false
        focused.onClose()
        return true
    }

    /** The task tree took a press: no framed window is focused any more. */
    fun blur() {
        focusedId = null
    }
}

/**
 * **The window bar's tabs and the moves of the focus, from the keyboard** (user rule 2026-10-15: *"Ctrl + tab and ctrl +
 * shift + tab must do the same as in Chrome, and ctrl + PgUp must do the same as Ctrl + Z but only on history units
 * about change of focus between windows"*) — the chords, and the arithmetic of the bar's walk, which `TabWalkTest`
 * holds. It replaced the walk in the order the windows last had the focus (user rule 2026-10-11), whose chords these
 * were.
 */
object TabWalk {
    /** The chords, as the keyboard-shortcuts window prints them and `App` answers them ([moveFor]). */
    const val BAR_NEXT = "Ctrl + Tab"
    const val BAR_PREVIOUS = "Ctrl + Shift + Tab"
    const val FOCUS_UNDO = "Ctrl + Page Up (or numpad 9)"
    const val FOCUS_REDO = "Ctrl + Page Down (or numpad 3)"
    const val CLOSE_WINDOW = "Ctrl + W"

    /** What a key stroke asks: a tab of the bar, a move of the focus walked back or forward, or the window closed. */
    enum class Move { BarNext, BarPrevious, FocusUndo, FocusRedo, CloseWindow }

    /**
     * The move the stroke is — on the facts that decide it, like the history chords' rule
     * (`undoRedoIntentFor`): Ctrl (or Cmd) down, Alt up; Tab the bar's next tab (Shift: the previous one), as in
     * Chrome; Page Up the last move of the focus undone, as Ctrl+Z undoes a change, and Page Down redone.
     */
    fun moveFor(key: Key, keyDown: Boolean, ctrlOrMeta: Boolean, shift: Boolean, alt: Boolean): Move? {
        if (!keyDown || !ctrlOrMeta || alt) return null
        return when {
            sameKey(key, Key.Tab) -> if (shift) Move.BarPrevious else Move.BarNext
            // The numeric pad's 3 and 9 ARE Page Down and Page Up — with Num Lock off they send those very keys, from
            // the pad; with it on, the digits. Both are taken: on a keyboard whose only Page keys are the pad's, the
            // chord must not depend on a lock (anomaly 2026-10-11: "I type ctrl + 9/3, with or without num lk, but
            // it doesn't do anything").
            sameKey(key, Key.PageDown) || sameKey(key, Key.NumPad3) -> Move.FocusRedo.takeIf { !shift }
            sameKey(key, Key.PageUp) || sameKey(key, Key.NumPad9) -> Move.FocusUndo.takeIf { !shift }
            // User rule 2026-10-15: "Add ctrl + W to close the current window" — as in a browser.
            sameKey(key, Key.W) -> Move.CloseWindow.takeIf { !shift }
            else -> null
        }
    }

    /**
     * Whether [key] is the key [named] WHEREVER it is on the keyboard. On the desktop a [Key] carries its location —
     * the numeric pad's Page Up is not `Key.PageUp`, which is the one of the block above the arrows — in the high half
     * of its code; the low half is the key. (Elsewhere the high half is empty, and this is plain equality.)
     */
    fun sameKey(key: Key, named: Key): Boolean = (key.keyCode and 0xFFFFFFFFL) == (named.keyCode and 0xFFFFFFFFL)

    /** The tab [step] places from [focused] in [order], wrapping; from no focused tab, the first or the last. */
    fun next(order: List<String>, focused: String?, step: Int): String? {
        if (order.isEmpty()) return null
        val at = order.indexOf(focused)
        if (at < 0) return if (step >= 0) order.first() else order.last()
        return order[step(order.size, at, step)]
    }

    /** [index] moved by [step] round a list of [size]. */
    fun step(size: Int, index: Int, step: Int): Int = (((index + step) % size) + size) % size
}

val LocalWindowFrameHost = staticCompositionLocalOf<WindowFrameHost?> { null }

/**
 * A window's place in the app's ONE stacking order ([WindowFrameHost.stackOrder]).
 *
 * It goes on the window's **outermost** element — [AppWindowFrame] applies it to itself, and a window that
 * is drawn inside a wrapper (the `Box` a window pairs itself with a companion window in, the layer a
 * per-object window is centred in) applies it there as well, because `zIndex` only orders a node among its
 * own siblings and the wrapper is what stands beside the other windows.
 *
 * A wrapper holding a PAIR — a window and the companion window it opens beside itself — names the companion
 * in [companion] while that companion is open, so that a press in either half brings the pair forward
 * ([WindowFrameHost.zOf]).
 *
 * Never a constant: a fixed z passed in from outside is exactly how the priority-weight table and every
 * other per-object window came to stand over whatever the user moved to afterwards. They could, while a
 * window about one object was a thing that left on the next press; nothing leaves any more (ADR 0014).
 */
@Composable
fun Modifier.windowStackZ(id: String, companion: String? = null): Modifier {
    val host = LocalWindowFrameHost.current
    return this.zIndex(host?.zOf(id, companion) ?: 0f)
}

/**
 * The frame's state, remembered for as long as the window is composed. [id] must be unique among the
 * windows that can be open at once — it is the key the reduce bar and the focus answer are kept under.
 * A window [WindowChromeMemory] knows comes back filled and reduced as it was left.
 */
@Composable
fun rememberWindowFrameState(
    id: String,
    initialOffset: Offset = Offset.Zero,
    initialSize: Size = Size.Zero,
    /** How the window opens when nothing was kept for it — the task tree's maximized first opening. */
    defaultChrome: WindowChrome? = null,
): WindowFrameState {
    val memory = LocalWindowChromeMemory.current
    // A COPY of a window ([LocalWindowInstance]) is the same window under an id of its own, placed where its
    // copy says, never where the original's caller says.
    val instance = LocalWindowInstance.current
    val fullId = id + (instance?.suffix ?: "")
    val offset = instance?.copy?.initialOffset ?: initialOffset
    val size = instance?.copy?.initialSize ?: initialSize
    val host = LocalWindowFrameHost.current
    return remember(fullId) {
        WindowFrameState(fullId, offset, size, initialChrome = memory?.saved(fullId) ?: defaultChrome)
            // A half the app asked for before this frame existed ([WindowFrameHost.holdHalf]).
            .also { frame -> host?.takePendingHalf(fullId)?.let(frame::holdHalf) }
            // Where a pop-up that became this window stood ([WindowFrameHost.placeAt]).
            .also { frame -> host?.takePendingLayout(fullId)?.invoke(frame) }
    }
}

/**
 * Which copy of a window is being composed — the head's **duplicate** button (`docs/invariants/popups.md`,
 * *Duplicating a window*). Provided by whoever opens the window: `App` for the lateral-menu windows and the
 * per-object ones ([ObjectWindowsHost]).
 *
 * [suffix] makes every frame id composed under it unique ("" for the original, `#2`, `#3`… for copies), so a
 * copy has a place of its own in the stacking order, the reduce bar and the chrome memory — the windows nested
 * in a copy included, which inherit it. [onDuplicate] is what the head's button does; null = no button. [copy]
 * is non-null for a copy, and replaces what the ORIGINAL's caller wired to the frame: the copy's placement, and
 * its close / geometry / raise, which would otherwise close, move or raise the original.
 *
 * [menuKey] is what the head's ☆ makes a button for, for a per-object window ([ObjectWindows]): the window kind
 * and its object, which `App` reopens it from. Null = the frame id itself, which `App` can reopen only for a
 * lateral-menu window. [presentRequests] counts the times the window was asked for again while open: each one
 * brings it back ([WindowFrameHost.present]).
 */
class WindowInstance(
    val suffix: String,
    val onDuplicate: (() -> Unit)?,
    val copy: WindowCopy?,
    val menuKey: String? = null,
    val presentRequests: Int = 0,
)

/**
 * PRD §7: the head's ☆ — a button for THIS window (the copy, for a copy) at the bottom of the lateral menu. `App`
 * answers which frame ids it can reopen from a button ([canAdd]: the lateral-menu windows and their copies, the
 * ones it opens by id) and makes the button ([add], handed the window's key and its title as its first name). A
 * per-object window names itself by its [WindowInstance.menuKey] instead, and needs no [canAdd]: its
 * [ObjectWindows] made the key because `App` can reopen it. One host for every window, so no window has to be
 * wired for it and none can be forgotten.
 */
class MenuButtonHost(
    val canAdd: (frameId: String) -> Boolean,
    /** A button for the window [frameId] — opening [key] — named [title] (the head's ☆). */
    val add: (key: String, title: String, frameId: String) -> Unit,
    /** Whether a button of the lateral menu is this window's: it opened it, or the ☆ made it from it. */
    val has: (frameId: String) -> Boolean = { false },
    /** The head's "Remove from menu" (user rule 2026-10-15): that button, or those, taken off the menu. */
    val remove: (frameId: String) -> Unit = {},
)

val LocalMenuButtonHost = staticCompositionLocalOf<MenuButtonHost?> { null }

/**
 * A copy's own frame wiring — see [WindowInstance.copy]. [number] is put after the title (`Search (2)`) — null
 * for a per-object window that is no one's copy, only one of several open on different objects.
 */
class WindowCopy(
    val initialOffset: Offset,
    val initialSize: Size,
    val onClose: () -> Unit,
    val onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
    val onRaise: () -> Unit = {},
    val number: Int? = null,
)

val LocalWindowInstance = compositionLocalOf<WindowInstance?> { null }

/** The id of the window of the app this is drawn in ([WindowFrameState.id]), its pop-ups included; null outside any. */
val LocalFrameId = compositionLocalOf<String?> { null }

/** [base] as the window composed here names it — with the copy's suffix, like its frame id. */
@Composable
fun windowInstanceId(base: String): String = base + (LocalWindowInstance.current?.suffix ?: "")

/**
 * A companion window drawn beside its window, in the same wrapper (the History row info, a task tree's
 * detail): it keeps the id suffix of the window it belongs to, but none of that window's copy wiring — its
 * close is its own — and it has no duplicate button: duplicating the window duplicates the pair.
 */
@Composable
fun CompanionWindowScope(content: @Composable () -> Unit) {
    val suffix = LocalWindowInstance.current?.suffix ?: ""
    CompositionLocalProvider(LocalWindowInstance provides WindowInstance(suffix, null, null), content = content)
}

/**
 * The open windows of ONE kind of per-object window — the edit window of a task, of a category, of an alarm… —
 * each about one object (PRD §7, `popups.md`). **Opening one on another object opens a second window**: the
 * one already open stays. Asking again for an object whose window is open brings that window back instead of
 * opening a second on it ([open]); the head's ⧉ is the one way to have two on the same object.
 *
 * Plain state, held by `App` (`remember`) and drawn by [ObjectWindowsHost]. [menuKeyOf] is the ☆'s key for a
 * window on that object (the kind and the object's id, which `App` reopens it from), or null for a kind no button
 * can reopen — a window about something transient. A window WITH a key is also kept across restarts, in
 * [memory] under its frame id: open, where it stands and how big it is (the chrome goes through
 * [WindowChromeMemory] like any window's), and `App` reopens it on its object at startup ([restore]). One
 * without — a calendar draft — lives for the session.
 */
@Stable
class ObjectWindows<T : Any>(
    private val menuKeyOf: ((T) -> String?)? = null,
    private val memory: ObjectWindowMemory? = null,
) {
    /** One open window. [subject] follows the window when it moves on to another object ([retarget]). */
    inner class Window internal constructor(val number: Int, subject: T, internal val duplicated: Boolean) {
        var subject: T by mutableStateOf(subject)
            private set
        internal var presentRequests: Int by mutableIntStateOf(0)

        fun close() {
            if (windows.remove(this)) frameId?.let { memory?.closed(it) }
        }

        /** The window now shows [to] (an alarm window's "+ New" moved it on): what [open] and the ☆ now name. */
        fun retarget(to: T) {
            if (to == subject) return
            subject = to
            val key = menuKey ?: return
            frameId?.let { memory?.retargeted(it, key) }
        }

        internal val menuKey: String? get() = menuKeyOf?.invoke(subject)

        /** Its frame id (`TaskEdit#3`) — the row it is kept under — for a window with a key. */
        internal val frameId: String?
            get() = menuKey?.let(ObjectWindowKey::decode)?.let { "${it.kind.frameBase}#$number" }

        /** Set off the centre by its number, so two windows opened afresh do not sit exactly over each other. */
        internal val cascade: Offset
            get() = (COPY_CASCADE_PX * ((number - 1) % 6)).let { Offset(it, it) }

        /** Where it opens: where it was left, for one kept across restarts, else [cascade] at its default size. */
        internal val initialPlacement: Pair<Offset, Size>
            get() = frameId?.let { memory?.placement(it) } ?: (cascade to Size.Zero)

        internal fun moved(offset: Offset, size: Size) {
            frameId?.let { memory?.moved(it, offset, size) }
        }
    }

    private val windows = mutableStateListOf<Window>()
    private var next = 1

    internal val open: List<Window> get() = windows

    /** The objects the open windows are about, in the order they were opened. */
    val subjects: List<T> get() = windows.map { it.subject }

    /** Open a window on [subject], or bring back the one already open on it. */
    fun open(subject: T) {
        val existing = windows.firstOrNull { it.subject == subject }
        if (existing != null) existing.presentRequests++ else add(Window(newNumber(), subject, duplicated = false))
    }

    /**
     * A number no window has had (user rule 2026-11-22, [WindowIds]): the memory's, which knows every number the device
     * gave, else this session's own count.
     */
    private fun newNumber(): Int = memory?.newNumber(next)?.also { next = maxOf(next, it + 1) } ?: next++

    /**
     * Reopen, at startup, the window numbered [number] on [subject] that was open when the app last stopped — under
     * the same frame id, so it comes back where it was left and as it was left.
     */
    fun restore(number: Int, subject: T) {
        if (windows.any { it.number == number }) return
        windows.add(Window(number, subject, duplicated = false))
        next = maxOf(next, number + 1)
    }

    /** Close every window on an object [which] names — every window, by default. */
    fun closeAll(which: (T) -> Boolean = { true }) {
        windows.filter { which(it.subject) }.forEach { it.close() }
    }

    internal fun duplicate(of: Window) {
        add(Window(newNumber(), of.subject, duplicated = true), copiedFrom = of)
    }

    private fun add(window: Window, copiedFrom: Window? = null) {
        windows.add(window)
        val frameId = window.frameId ?: return
        val key = window.menuKey ?: return
        val sourceFrameId = copiedFrom?.frameId
        if (sourceFrameId == null) memory?.opened(frameId, key, window.cascade)
        else memory?.duplicated(frameId, sourceFrameId, key, window.cascade)
    }
}

/**
 * Where the per-object windows with a key are kept between runs — `App`'s placement rows, local-only view state
 * like a lateral-menu window's (`popups.md`, *Geometry is local-only view state*). Keyed by frame id.
 */
interface ObjectWindowMemory {
    /** Where the window was left and its size (`Size.Zero` = never resized), or null when it has no open row. */
    fun placement(frameId: String): Pair<Offset, Size>?

    /** A window opened afresh, at [offset]: its row starts over, open, naming [menuKey]. */
    fun opened(frameId: String, menuKey: String, offset: Offset)

    /** A duplicate starts with the source window's saved configuration. */
    fun duplicated(frameId: String, sourceFrameId: String, menuKey: String, offset: Offset) =
        opened(frameId, menuKey, offset)

    /** The window moved on to another object (its "+ New …"): the row names [menuKey] now. */
    fun retargeted(frameId: String, menuKey: String)

    /** The end of a move or resize gesture. */
    fun moved(frameId: String, offset: Offset, size: Size)

    /** Closed by the user (not by the app stopping): it does not come back. */
    fun closed(frameId: String)

    /**
     * User rule 2026-11-22: a number for a new window that no window of the device has ever had ([WindowIds]), at least
     * [atLeast]; null leaves the count to the window list.
     */
    fun newNumber(atLeast: Int): Int? = null
}

/**
 * Draws every open window of [windows], each under a frame id of its own (`TaskEdit#3`) so it has its own place
 * in the stacking order and the reduce bar — where it was left, for one kept across restarts, else cascaded off
 * the centre so two do not sit exactly over each other.
 * [window] draws one; it must close through [ObjectWindows.Window.close] (its Save, bin and ✕), and read its
 * object off [ObjectWindows.Window.subject].
 */
@Composable
fun <T : Any> ObjectWindowsHost(
    windows: ObjectWindows<T>,
    window: @Composable (ObjectWindows<T>.Window) -> Unit,
) {
    val parentSuffix = LocalWindowInstance.current?.suffix ?: ""
    for (w in windows.open.toList()) {
        key(w.number) {
            val (offset, size) = remember { w.initialPlacement }
            CompositionLocalProvider(
                LocalWindowInstance provides WindowInstance(
                    suffix = "$parentSuffix#${w.number}",
                    onDuplicate = { windows.duplicate(w) },
                    copy = WindowCopy(
                        offset,
                        size,
                        onClose = { w.close() },
                        onGeometryChange = w::moved,
                        number = w.number.takeIf { w.duplicated },
                    ),
                    menuKey = w.menuKey,
                    presentRequests = w.presentRequests,
                ),
            ) { window(w) }
        }
    }
}

/** How far each copy is set off the one before it. */
const val COPY_CASCADE_PX: Float = 32f

/** A window's chrome state: which axes it fills (both = maximized), and whether it is reduced to the bar. */
data class WindowChrome(val fill: WindowFill, val minimized: Boolean)

/**
 * Where a window's [WindowChrome] is kept LOCALLY between one opening and the next, and across restarts —
 * local-only view state, never synced (`docs/invariants/popups.md`). `App` provides it for the lateral-menu
 * windows, whose placement it already persists; a window it does not know (a per-object window) gets null
 * from [saved] and has [save] ignored, so it opens at its normal size, as it always did.
 */
interface WindowChromeMemory {
    fun saved(id: String): WindowChrome?

    fun save(id: String, chrome: WindowChrome)
}

val LocalWindowChromeMemory = staticCompositionLocalOf<WindowChromeMemory?> { null }

/**
 * Where something drawn over every window stands, in ROOT coordinates — the lateral menu's collapse toggle. A
 * window head that runs under it moves its title out from under it ([WindowHead]), live, as the window is moved
 * or resized, and back when it no longer does. Null = nothing stands over the heads.
 */
val LocalHeadObstacle = staticCompositionLocalOf<State<Rect?>?> { null }

/** Height reserved for [WindowBar]; `App` insets the content area by it while it has rows. */
val MINIMIZED_BAR_HEIGHT: Dp = 38.dp

/** The system tray's window ([WindowBar]): its row of tabs and no margin (docs/general/window_row.md § *UI components*). */
val WINDOW_TRAY_HEIGHT: Dp = MINIMIZED_BAR_HEIGHT

/** What the tray's row keeps for its name, beside its tabs ([WindowBar]). */
private val WINDOW_TRAY_NAME_ROOM: Dp = 120.dp

/** How close two presses on the head must be to count as the double-click that maximizes it. */
private const val HEAD_DOUBLE_CLICK_MILLIS: Long = 350

private val HEAD_BUTTON_SIZE: Dp = 24.dp

/** The outline of the focused window's tab in the window bar, and the less thick one of a selected tab. */
private val TAB_FOCUSED_OUTLINE: Dp = 3.dp
private val TAB_SELECTED_OUTLINE: Dp = 1.5.dp

/** The very thin line of the window's colour outside a tab's outline ([MinimizedChip]). */
private val TAB_OUTER_LINE: Dp = 1.dp

/** The lines under the tabs of windows opened one from another: their weight, the gap under a tab, and a level's step. */
private val TAB_LINE_WIDTH: Dp = 1.5.dp
private val TAB_LINE_GAP: Dp = 2.dp
private val TAB_LINE_PITCH: Dp = 3.dp

/** Where a head's title starts, from the window's left edge. */
private val HEAD_TITLE_START: Dp = 14.dp
private val RESIZE_EDGE_THICKNESS: Dp = 6.dp

/** The square each resizable corner takes — larger than the edges' thickness, so a corner is easy to hit. */
private val RESIZE_CORNER_SIZE: Dp = 14.dp

/**
 * Draws [content] inside the app's one window frame. Put the caller's `align` in [modifier]; the frame
 * owns everything else about the window's shape and position — **including where it sits in the stack**,
 * which it reads off [WindowFrameHost.zOf] so that no caller can pin a window above the order.
 *
 * [sizeContext] is the context whose size the window opens at (user rule 2026-11-27, [ContextDomain.sizeOf]: a
 * Search window's own context, else [ContextDomain.frameContextId] of its name), cut to the room the app gives it
 * ([ContextDomain.fitted]). Both sides are explicit — never "as tall as the content" — because a window whose height
 * is its content's cannot be given a *different* height by dragging its bottom edge. [content] is laid out in a column below the head, so a scrolling list inside
 * it takes `Modifier.weight(1f)` and follows the window's height instead of a `heightIn(max = …)` cap.
 *
 * docs/general/window_row.md (anomalies 2026-12-10): **a window's content is [rows]**, drawn as a Search window's ([WindowRows]) —
 * no window draws anything outside a row. [contentModifier] is put on that Search window (a window's own key handlers).
 */
@Composable
fun AppWindowFrame(
    title: String,
    state: WindowFrameState,
    onClose: () -> Unit,
    sizeContext: String,
    modifier: Modifier = Modifier,
    onRaise: () -> Unit = {},
    onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
    claimsKeyboard: Boolean = false,
    keyboardFocus: FocusRequester? = null,
    canMinimize: Boolean = true,
    headTrailing: @Composable RowScope.() -> Unit = {},
    headMenu: List<HeadMenuEntry> = emptyList(),
    colorKind: String? = null,
    contentModifier: Modifier = Modifier,
    rows: List<WindowRow>,
) {
    // docs/general/window_row.md: *"Every window has a header top, shown or hidden"* — hidden by its rows' Search window's own
    // background menu ("Header"), which is this window's: the frame draws the header that Search window takes off.
    val head = androidx.compose.runtime.remember(state.id) { FrameHead(androidx.compose.runtime.mutableStateOf(false), WindowMenu()) }
    AppWindowFrameContent(
        title = title, state = state, onClose = onClose, sizeContext = sizeContext, modifier = modifier, onRaise = onRaise,
        onGeometryChange = onGeometryChange, claimsKeyboard = claimsKeyboard, keyboardFocus = keyboardFocus, canMinimize = canMinimize,
        headTrailing = headTrailing, headMenu = headMenu, colorKind = colorKind, showHead = !head.removed.value, menu = head.menu,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalFrameHead provides head) {
            WindowRows(sizeContext, rows, onClose, Modifier.weight(1f).fillMaxWidth().then(contentModifier))
        }
    }
}

/** The header of the [AppWindowFrame] a Search window draws the rows of ([FrameHead]). */
internal val LocalFrameHead = androidx.compose.runtime.compositionLocalOf<FrameHead?> { null }

/**
 * The frame around free [content]: **a Search window's own frame alone** ([SearchWindow], whose content is its sections of
 * rows) — every other window gives rows ([AppWindowFrame]). `PopupsAreSearchWindowsTest` holds it so.
 */
@Composable
internal fun AppWindowFrameContent(
    title: String,
    state: WindowFrameState,
    onClose: () -> Unit,
    sizeContext: String,
    modifier: Modifier = Modifier,
    /** Raise this window in `App`'s stack — fired on a press anywhere inside it, as it always was. */
    onRaise: () -> Unit = {},
    /** Persisted (locally only) at the end of a move or resize gesture. Never mid-drag. */
    onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
    /** True for a window that answers keystrokes itself: it takes the keyboard off the tree while focused. */
    claimsKeyboard: Boolean = false,
    /**
     * The node holding the window's own key handlers, given the keyboard EVERY time the window becomes the focused one
     * ([WindowFrameHost.focusedId]) — by a press inside it, its window-bar tab, a lateral-menu button, `Shift+Alt`
     * navigation or the launch alike. A press inside used to be the only route that reached it, so a window focused any
     * other way showed as focused while its keys went nowhere (the calendar's Space, 2026-10-03). Null: the window has
     * no handlers of its own above its content.
     */
    keyboardFocus: FocusRequester? = null,
    /** A notice has nothing to come back to, so it is not reducible. */
    canMinimize: Boolean = true,
    /** Extra head controls, drawn between the title and the five buttons. */
    headTrailing: @Composable RowScope.() -> Unit = {},
    /**
     * The BUTTONS among [headTrailing], as entries of the head's right-click menu (user rule 2026-10-15: *"one option
     * for each button in the right side of the header"*) — a status drawn there ("Calculating…") is no button.
     */
    headMenu: List<HeadMenuEntry> = emptyList(),
    /** The default window whose colours this one takes its own among, where its id does not say it ([WindowFrameHost.Registration.colorKind]). */
    colorKind: String? = null,
    /**
     * False: the window is drawn without its head (user rule 2026-11-11, the Search window's background menu) — its
     * content the whole frame. The window bar, the chords and the edges still reach it.
     */
    showHead: Boolean = true,
    /** The window's right-click menu ([WindowMenu]): its content's Search window gives it the window's parts. */
    menu: WindowMenu = remember { WindowMenu() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = LocalWindowFrameHost.current
    val density = LocalDensity.current
    // A copy closes, moves and raises ITSELF — the caller's wiring is the original's ([WindowInstance.copy]).
    val instance = LocalWindowInstance.current
    val copy = instance?.copy
    val onClose = copy?.onClose ?: onClose
    val onGeometryChange = copy?.onGeometryChange ?: onGeometryChange
    val onRaise = copy?.onRaise ?: onRaise
    val title = copy?.number?.let { "$title ($it)" } ?: title
    // The ☆'s key: a per-object window's own, else the frame id where `App` can reopen the window by it.
    val menuButtons = LocalMenuButtonHost.current
    val menuKey = instance?.menuKey ?: state.id.takeIf { id -> menuButtons?.canAdd?.invoke(id) == true }
    val latestClose by rememberUpdatedState(onClose)
    val latestTitle by rememberUpdatedState(title)
    // What keeps the geometry, given to the registration ([WindowFrameHost.Registration.commit]); set below.
    val commitRef = remember(state.id) { arrayOfNulls<() -> Unit>(1) }
    DisposableEffect(host, state.id, claimsKeyboard) {
        val atBack =
            host?.register(
                WindowFrameHost.Registration(state.id, latestTitle, state, claimsKeyboard, menuKey) { latestClose() }
                    .also {
                        it.colorKind = colorKind
                        it.commit = { commitRef[0]?.invoke() }
                    },
            ) == true
        // A window that answers keystrokes takes the keyboard the moment it OPENS — the press that opened
        // it landed in the tree, so nothing else would hand it over, and PRD §4's "type a letter to rename"
        // would fire behind it. Only on opening: the title is deliberately not a key of this effect, so a
        // window re-titled while it stands there does not snatch the keyboard back.
        // (Not the windows a launch puts back: [WindowFrameHost.claimOnOpen].)
        // …nor one the app opened at the back ([WindowFrameHost.openAtBack]).
        if (claimsKeyboard && host != null && host.claimOnOpen && !atBack) host.focus(state.id)
        onDispose { host?.unregister(state.id) }
    }
    SideEffect {
        host?.retitle(state.id, title)
        host?.rekey(state.id, menuKey)
    }
    // The focused window holds the keyboard, however it came to be focused ([keyboardFocus]). Keyed on the reduce too: a
    // window brought back from the bar is placed again, and only a placed node can take the focus — hence the frame wait.
    val holdsFocus = host != null && host.focusedId == state.id && !state.minimized
    // A window with no key handlers of its own still holds the keyboard ([ownKeyboard], the frame's content): the
    // app's own chords (`Ctrl + W`, `Ctrl + Tab`…) are answered on the root's preview pass, which only a key reaching
    // SOME node of the app passes through (anomaly 2026-10-15: Ctrl + W did nothing in the "unfocused notif" window,
    // focused when the calendar holding the keyboard closed — nothing held it any more). Only where nothing inside has
    // it already: a field the press landed in keeps its caret.
    val ownKeyboard = remember { FocusRequester() }
    var keyboardInside by remember { mutableStateOf(false) }
    LaunchedEffect(holdsFocus, keyboardFocus) {
        if (!holdsFocus) return@LaunchedEffect
        withFrameNanos { }
        when {
            keyboardFocus != null -> runCatching { keyboardFocus.requestFocus() }
            !keyboardInside -> runCatching { ownKeyboard.requestFocus() }
        }
    }
    // Asked for again while open (a per-object window re-opened on its object): it comes back to the user.
    val presentRequests = instance?.presentRequests ?: 0
    LaunchedEffect(host, presentRequests) { if (presentRequests > 0) host?.present(state.id) }
    val headObstacle = LocalHeadObstacle.current?.value
    // Every change of the chrome state is kept at once — the buttons, the head's double-click, the reduce
    // bar's chip — so the window comes back as it was left, whatever closes it or the app.
    val chromeMemory = LocalWindowChromeMemory.current
    LaunchedEffect(chromeMemory, state, state.fill, state.minimized) { chromeMemory?.save(state.id, state.chrome) }

    // The head's measured height, for the clamp that keeps it reachable. Written from the layout phase and
    // read from another layout pass, so deliberately not Compose state — nothing should recompose on it.
    val headHeight = remember(state.id) { FloatArray(1) }
    // User rule 2026-11-27: the size the window opens at is its context's, as the account has it — the one funnel.
    val opensAt = ContextDomain.sizeOf(LocalContextDefaults.current, sizeContext)
    val sizeWriter = LocalContextSizeWriter.current
    val commit = { onGeometryChange(state.offset, state.size) }
    commitRef[0] = commit

    Box(
        modifier = Modifier
            // Where this window is in the app's one stacking order — the frame's own business, never the
            // caller's ([windowStackZ]).
            .windowStackZ(state.id)
            // Reduced: still composed (a half-typed edit survives being put down and picked up again), but
            // measured into nothing and never placed, so it neither draws nor takes a press.
            .unplaced(state.minimized)
            .offset { IntOffset(state.appliedOffset.x.roundToInt(), state.appliedOffset.y.roundToInt()) }
            // Its own size, not the content area's where that is narrower ([frameSized]); a FILLED axis is exactly
            // the opposite request.
            .frameSized(state, opensAt)
            // THE CALLER'S MODIFIER GOES INSIDE THE OFFSET AND THE SIZE, never around them. `offset`
            // reports its child's size *at its own position* and merely places the child elsewhere, so
            // anything hung outside it keeps the bounds the window would have had undragged: a hit region
            // at the centre of the content area that nothing draws, standing at this window's z over every
            // window behind it. The Reminders window's "a press on bare chrome leaves Edit mode"
            // `detectTapGestures` was exactly that, and it ate every press aimed at the window underneath
            // (the Alarms window could not be brought forward at all, 2026-09-21). `align` is parent data
            // and is read from anywhere in the chain, so nothing is lost by moving the caller down here.
            .then(modifier)
            // docs/general/window_row.md: a window of the app, said for a check of the drawn scene ([GeneralMdMarks]).
            .semantics { this[GeneralMdMarks.Frame] = title }
            // Raise AFTER the offset so the hit region tracks the (possibly dragged) window.
            .raiseOnPress {
                host?.focus(state.id)
                onRaise()
            }
            // Measure the window and the content area around it, so a window can never be left with its
            // head — and its five buttons — off the top or the bottom of the app.
            .onGloballyPositioned { coordinates ->
                coordinates.parentLayoutCoordinates?.let {
                    val parent = it.boundsInWindow()
                    host?.area = parent
                    state.parentInWindow = parent
                }
                // A top-left asked before the container was known ([WindowFrameHost.placeAt]): taken now, then kept.
                state.pendingTopLeft?.let { topLeft ->
                    state.placeTopLeftAt(topLeft)
                    if (state.commitWhenPlaced) {
                        state.commitWhenPlaced = false
                        commit()
                    }
                }
                // A window the app holds in a half of the content area is fitted to the area as it is NOW — it grows
                // with the maximize at launch, the window bar coming and going — and the place it is fitted to is kept
                // as its geometry. Its height was just set, so this pass's measure is stale: the clamp waits for the next.
                if (state.fitHalf(coordinates.parentLayoutCoordinates?.size?.height?.toFloat() ?: 0f)) {
                    commit()
                    return@onGloballyPositioned
                }
                state.clampVertical(
                    containerHeight = coordinates.parentLayoutCoordinates?.size?.height?.toFloat() ?: 0f,
                    windowHeight = coordinates.size.height.toFloat(),
                    headHeight = headHeight[0],
                )
            },
    ) {
        // No head: none to keep reachable either ([WindowFrameState.clampVertical] skips a zero height).
        if (!showHead) headHeight[0] = 0f
        val shownTitle = host?.tabTitles?.get(state.id) ?: title
        val headActions = frameHeadActions(state, commit) { opensAtPx(state, opensAt, density) }
        val addToMenu: ((String) -> Unit)? = menuKey?.let { key -> menuButtons?.let { { title: String -> it.add(key, title, state.id) } } }
        WindowMenuDrawn(menu) {
            windowHeadEntries(
                title = shownTitle, menu = menu, headShown = showHead, windowId = state.id,
                inMenu = menuButtons?.has?.invoke(state.id) == true, onRemoveFromMenu = { menuButtons?.remove?.invoke(state.id) },
                // User rule 2026-11-27: the window's size, written as its context's ([ContextDomain.withSize]).
                headMenu = headMenu + listOfNotNull(
                    sizeWriter?.let { use ->
                        HeadMenuEntry(ContextDomain.USE_SIZE_ENTRY, enabled = state.size.width > 0f && state.size.height > 0f) {
                            with(density) { use(sizeContext, state.size.width.toDp().value.roundToInt(), state.size.height.toDp().value.roundToInt()) }
                        }
                    },
                ),
                actions = headActions, windowButtons = true, canMinimize = canMinimize, onAddToMenu = addToMenu, onDuplicate = instance?.onDuplicate, onClose = onClose,
            )
        }
        WindowSurface(
            modifier = Modifier
                .fillMaxSize()
                .onWindowFrameMeasured(state),
            contentModifier =
                if (keyboardFocus != null) Modifier
                else Modifier.onFocusChanged { keyboardInside = it.hasFocus }.focusRequester(ownKeyboard).focusable(),
            head = if (!showHead) null else { {
                WindowHead(
                    // The user's name for the window, where it has one: a menu button's, or "Rename"'s.
                    title = shownTitle,
                    onRename = { name -> host?.rename(state.id, name, title) },
                    menu = menu,
                    actions = headActions,
                    // The window's own colour; a frame outside any host (a preview) keeps the theme's.
                    color = host?.colors?.get(state.id)?.let(::windowColor) ?: MaterialTheme.colorScheme.surfaceVariant,
                    obstacle = headObstacle,
                    onClose = onClose,
                    onDuplicate = instance?.onDuplicate,
                    onAddToMenu = addToMenu,
                    canMinimize = canMinimize,
                    onHeadHeight = { headHeight[0] = it },
                    headTrailing = headTrailing,
                )
            } },
        ) {
            // What is drawn inside keeps the suffix (a window nested in a copy is that copy's) but not the
            // copy's wiring or its button, which are this frame's alone.
            CompositionLocalProvider(
                LocalWindowInstance provides instance?.let { WindowInstance(it.suffix, null, null) },
                LocalFrameId provides state.id,
            ) { content() }
        }

        // A strip lies over the window's margin, its background still: docs/general/window_row.md § Right-click menus, "a right-click on the
        // background gives the same right click menu".
        val openMenu = { menu.open = true }
        // The three resizable edges. A filled axis offers none: the window is pinned to the container on
        // it, so there is nothing an edge could do but fight the fill.
        if (!state.fill.fillsWidth) {
            ResizeEdge(
                modifier = Modifier.align(Alignment.CenterStart).fillMaxHeight().width(RESIZE_EDGE_THICKNESS),
                icon = horizontalResizePointerIcon(),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta -> state.resizeLeftBy(delta.x) }
            ResizeEdge(
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(RESIZE_EDGE_THICKNESS),
                icon = horizontalResizePointerIcon(),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta -> state.resizeRightBy(delta.x) }
        }
        if (!state.fill.fillsHeight) {
            ResizeEdge(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(RESIZE_EDGE_THICKNESS),
                icon = verticalResizePointerIcon(),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta -> state.resizeBottomBy(delta.y) }
        }
        // The TOP edge. Only as thick as the head's own top padding, so it never covers a head button (the
        // head is still the drag handle everywhere below it); growing upward stops at the content area's top
        // ([WindowFrameState.resizeTopBy]), so the head stays reachable.
        if (!state.fill.fillsHeight) {
            ResizeEdge(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(RESIZE_EDGE_THICKNESS),
                icon = verticalResizePointerIcon(),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta -> state.resizeTopBy(delta.y) }
        }
        // The four corners resize both axes at once, under the oblique double arrow. Drawn after the edges so
        // they win the square the edges overlap in; offered only while neither axis is filled (a filled axis
        // has nothing to resize, and the remaining edge already does the other). The TOP two are a strip as
        // thin as the top edge rather than a square: a square there would cover the head's ✕.
        if (!state.fill.fillsWidth && !state.fill.fillsHeight) {
            ResizeEdge(
                modifier = Modifier.align(Alignment.TopStart).width(RESIZE_CORNER_SIZE).height(RESIZE_EDGE_THICKNESS),
                icon = diagonalResizePointerIcon(bottomRight = true),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta ->
                state.resizeLeftBy(delta.x)
                state.resizeTopBy(delta.y)
            }
            ResizeEdge(
                modifier = Modifier.align(Alignment.TopEnd).width(RESIZE_CORNER_SIZE).height(RESIZE_EDGE_THICKNESS),
                icon = diagonalResizePointerIcon(bottomRight = false),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta ->
                state.resizeRightBy(delta.x)
                state.resizeTopBy(delta.y)
            }
            ResizeEdge(
                modifier = Modifier.align(Alignment.BottomStart).size(RESIZE_CORNER_SIZE),
                icon = diagonalResizePointerIcon(bottomRight = false),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta ->
                state.resizeLeftBy(delta.x)
                state.resizeBottomBy(delta.y)
            }
            ResizeEdge(
                modifier = Modifier.align(Alignment.BottomEnd).size(RESIZE_CORNER_SIZE),
                icon = diagonalResizePointerIcon(bottomRight = true),
                onCommit = commit,
                onMenu = openMenu,
            ) { delta ->
                state.resizeRightBy(delta.x)
                state.resizeBottomBy(delta.y)
            }
        }
    }
}

/**
 * The head: the drag handle, the title, and the five buttons — fill width, fill height, reduce, maximize,
 * close. Their order is fixed here rather than per window, so every window's close button is under the
 * same pixel.
 */
@Composable
private fun WindowHead(
    title: String,
    onRename: (String) -> Unit,
    /** The window's right-click menu: a right-click here opens it, its "Rename" turns the title into a field. */
    menu: WindowMenu,
    /** What its drag and its buttons do ([HeadActions]): a window's frame, or a pop-up becoming its window. */
    actions: HeadActions,
    /** The head's background — the window's colour; what is drawn on it takes [TaskPalette.foreground]. */
    color: Color,
    /** [LocalHeadObstacle]'s bounds, in root coordinates. */
    obstacle: Rect?,
    onClose: () -> Unit,
    /** The duplicate button, left of the five; null = none. */
    onDuplicate: (() -> Unit)?,
    /** The ☆ left of the duplicate button: a lateral-menu button for this window, named [title]; null = none. */
    onAddToMenu: ((String) -> Unit)?,
    canMinimize: Boolean,
    onHeadHeight: (Float) -> Unit,
    headTrailing: @Composable RowScope.() -> Unit,
    /** False: a pop-up with no window form — the same head, its title and its ✕ alone. */
    windowButtons: Boolean = true,
    /** Whether its drag does something ([HeadActions.drag]). */
    movable: Boolean = windowButtons,
) {
    // Where the title must START so none of it is hidden: the head's first point that is both visible (a window
    // dragged past the content area's edge is cut there) and not under the obstacle, plus a small gap. The title
    // then takes everything from there to the buttons.
    //
    // Measured against the head's REAL left edge ([headLeft], unclipped): the visible bounds ([headVisible]) stop
    // at the content area's edge, which is exactly where the toggle stands — measured from those, the shift came
    // out as the toggle's width minus the title margin, a nudge that left the title under the toggle.
    //
    // Worked out whenever the head moves (a drag, a resize, a fill) and whenever the obstacle does (the menu
    // folding away moves the toggle); only the result is state, so a drag recomposes the head only when it changes.
    val density = LocalDensity.current
    val titleStartPx = with(density) { HEAD_TITLE_START.toPx() }
    val gapPx = with(density) { 6.dp.toPx() }
    val headVisible = remember { arrayOfNulls<Rect>(1) }
    val headLeft = remember { FloatArray(1) }
    var titleShiftPx by remember { mutableStateOf(0f) }
    val latestObstacle by rememberUpdatedState(obstacle)
    fun updateShift() {
        val visible = headVisible[0] ?: return
        val left = headLeft[0]
        var start = left + titleStartPx
        // Cut by the content area's edge: start at the first visible point.
        if (visible.left > left + 0.5f) start = maxOf(start, visible.left + gapPx)
        // Under the obstacle: start past it.
        val o = latestObstacle
        if (o != null && o.bottom > visible.top && o.top < visible.bottom && o.right > visible.left && o.left < visible.right) {
            start = maxOf(start, o.right + gapPx)
        }
        val shift = (start - (left + titleStartPx)).coerceAtLeast(0f)
        if (shift != titleShiftPx) titleShiftPx = shift
    }
    LaunchedEffect(obstacle) { updateShift() }

    // The title, the head's buttons and whatever a window adds to its head are all drawn in the colour of highest
    // contrast with the window's own, like what is drawn on a task's.
    CompositionLocalProvider(LocalContentColor provides TaskPalette.foreground(color)) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this[GeneralMdMarks.Head] = Unit }
            .onSizeChanged { onHeadHeight(it.height.toFloat()) }
            .onGloballyPositioned {
                headVisible[0] = it.boundsInRoot()
                headLeft[0] = it.positionInRoot().x
                updateShift()
            }
            .background(color)
            .then(
                if (!movable) Modifier
                else Modifier.windowHeadGestures(
                    onDragStart = { pointer, headWidth -> actions.dragStart(pointer, headWidth) },
                    onDrag = { actions.drag(it) },
                    onDragEnd = { actions.dragEnd() },
                    onDoubleClick = { actions.toggleMaximize() },
                ),
            )
            // After the drag in the chain, so it sees a right-click first and consumes it: the head's menu, at the
            // pointer — a long-press for a finger. The head's buttons let a right-click through: still the head.
            .then(org.example.project.scheduler.ui.contextMenuModifier(enabled = true) { menu.open = true })
            // `end` clears the right resize edge and `top` the top one, so neither covers a head button.
            .padding(start = HEAD_TITLE_START, end = RESIZE_EDGE_THICKNESS + 2.dp, top = RESIZE_EDGE_THICKNESS, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val titleModifier = Modifier.weight(1f).padding(start = with(density) { titleShiftPx.toDp() })
        if (menu.renaming) {
            HeadTitleField(title, titleModifier) { name ->
                menu.renaming = false
                name?.let(onRename)
            }
        } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                modifier = titleModifier,
            )
        }

        headTrailing()
        onAddToMenu?.let { WindowHeadButton("☆", "Add a button for this window to the left menu") { it(title) } }
        onDuplicate?.let { WindowHeadButton("⧉", "Duplicate", it) }
        if (windowButtons) {
            WindowHeadButton("↔", "Fill the width") { actions.toggleFillWidth() }
            WindowHeadButton("↕", "Fill the height") { actions.toggleFillHeight() }
            if (canMinimize) WindowHeadButton("—", "Reduce") { actions.minimize() }
            WindowHeadButton(if (actions.maximized) "❐" else "▢", "Maximize") { actions.toggleMaximize() }
        }
        WindowHeadButton("✕", "Close", onClose)
    }
    }
}

/**
 * User rule 2026-10-15 (*"The user can modify the title of a window by right-clicking on the header of the window. It opens
 * a menu with 'rename', 'remove from menu' and one option for each button in the right side of the header."*): **what a
 * window's header gives its right-click menu** ([WindowMenuDrawn]), the header shown or not.
 */
internal fun windowHeadEntries(
    title: String,
    menu: WindowMenu,
    /** Hidden, it has no title to type a name in: "Rename" greyed. */
    headShown: Boolean,
    /**
     * User rule 2026-11-22: the window's id (its frame id, `Search#3`) — what its menu's "Copy id" puts on the clipboard,
     * the id its Search row, "Made in window" and its history units name. Null: no window of its own.
     */
    windowId: String?,
    /** A button of the lateral menu is this window's ([MenuButtonHost.has]): "Remove from menu" can take it off. */
    inMenu: Boolean,
    onRemoveFromMenu: () -> Unit,
    headMenu: List<HeadMenuEntry>,
    actions: HeadActions,
    windowButtons: Boolean,
    canMinimize: Boolean,
    onAddToMenu: ((String) -> Unit)?,
    onDuplicate: (() -> Unit)?,
    onClose: () -> Unit,
): List<MenuAction> =
    buildList {
        add(HeadMenuEntry("Rename", enabled = headShown) { menu.renaming = true })
        windowId?.let { id -> add(HeadMenuEntry("Copy id") { org.example.project.scheduler.platform.writeSystemClipboardText(id) }) }
        add(HeadMenuEntry("Remove from menu", enabled = inMenu, onClick = onRemoveFromMenu))
        // One per button on the right of the head, in their order.
        addAll(headMenu)
        onAddToMenu?.let { add(HeadMenuEntry("Add a button for this window to the left menu") { it(title) }) }
        onDuplicate?.let { add(HeadMenuEntry("Duplicate", onClick = it)) }
        if (windowButtons) {
            add(HeadMenuEntry(if (actions.fillsWidth) "Stop filling the width" else "Fill the width", id = "Fill the width") { actions.toggleFillWidth() })
            add(HeadMenuEntry(if (actions.fillsHeight) "Stop filling the height" else "Fill the height", id = "Fill the height") { actions.toggleFillHeight() })
            if (canMinimize) add(HeadMenuEntry("Reduce") { actions.minimize() })
            add(HeadMenuEntry(if (actions.maximized) "Restore" else "Maximize", id = "Maximize") { actions.toggleMaximize() })
        }
        add(HeadMenuEntry("Close", onClick = onClose))
    }.map { entry -> MenuAction(entry.label, enabled = entry.enabled, id = entry.id, onClick = entry.onClick) }

/**
 * **What a window's head does** ([WindowHead], the ONE drawing of a head): its drag and its buttons. A window's frame
 * ([frameHeadActions]); or a pop-up whose head is shown, each of them making the pop-up its window first
 * ([PopupWindowHead], user rule 2026-11-15: *"the header is not the same as the header of the default search window"* —
 * a pop-up had a look-alike head of its own).
 */
internal interface HeadActions {
    val fillsWidth: Boolean
    val fillsHeight: Boolean
    val maximized: Boolean
    fun dragStart(pointer: Offset, headWidth: Float)
    fun drag(delta: Offset)
    fun dragEnd()
    fun toggleFillWidth()
    fun toggleFillHeight()
    fun minimize()
    fun toggleMaximize()
}

/** A window frame's head: [state] moved, filled, reduced, maximized; [onCommit] keeps the geometry. */
private fun frameHeadActions(state: WindowFrameState, onCommit: () -> Unit, defaultSizePx: () -> Size): HeadActions =
    object : HeadActions {
        override val fillsWidth get() = state.fill.fillsWidth
        override val fillsHeight get() = state.fill.fillsHeight
        override val maximized get() = state.maximized
        // A maximized window comes back to its normal size under the pointer, then follows it.
        override fun dragStart(pointer: Offset, headWidth: Float) = state.unmaximizeUnder(pointer, headWidth, defaultSizePx())
        override fun drag(delta: Offset) = state.moveBy(delta)
        override fun dragEnd() = onCommit()
        override fun toggleFillWidth() {
            state.setFillWidth(!state.fill.fillsWidth)
            onCommit()
        }
        override fun toggleFillHeight() {
            state.setFillHeight(!state.fill.fillsHeight)
            onCommit()
        }
        override fun minimize() = state.minimize()
        override fun toggleMaximize() {
            state.toggleMaximize()
            onCommit()
        }
    }

/**
 * User rule 2026-11-15: **the head of a pop-up that is a window's pop-up form, shown** — the very head of a window
 * ([WindowHead]): its title, ☆, ⧉, ↔, ↕, —, ▢, ✕, its right-click menu, its drag, in the colour of the window it becomes
 * ([PopupWindowHead.windowId]). Each button and the drag make it that window first ([PopupWindowHead.detach]). Rename
 * names the window it becomes.
 */
@Composable
internal fun PopupWindowHeadBar(title: String, head: PopupHeadState, onClose: () -> Unit) {
    val host = LocalWindowFrameHost.current
    val window = head.window
    WindowHead(
        title = head.named ?: title,
        onRename = { name -> head.named = name.takeIf { it.isNotBlank() && it != title } },
        menu = head.menu,
        actions = head.actions,
        color = window?.windowId?.let { host?.colors?.get(it) }?.let(::windowColor) ?: MaterialTheme.colorScheme.surfaceVariant,
        obstacle = null,
        onClose = onClose,
        onDuplicate = head.onDuplicate,
        onAddToMenu = head.onAddToMenu,
        canMinimize = true,
        onHeadHeight = {},
        headTrailing = {},
        windowButtons = window?.becomesWindow == true,
        movable = window != null,
    )
}

/**
 * What the header of a Search window drawn in no frame does, shown or hidden: the window's right-click menu offers it either
 * way ([entries]).
 */
internal class PopupHeadState(val window: PopupWindowHead?, val menu: WindowMenu) {
    /** "Rename"'s name, the window's it becomes. */
    var named by mutableStateOf<String?>(null)
    private val becomesWindow = window?.becomesWindow == true
    val onDuplicate: (() -> Unit)? = window?.takeIf { becomesWindow }?.let { w -> { w.detach(DetachedAs.Duplicated, named) } }
    val onAddToMenu: ((String) -> Unit)? = window?.takeIf { becomesWindow }?.let { w -> { _: String -> w.detach(DetachedAs.AddedToMenu, named) } }

    fun entries(title: String, headShown: Boolean, onClose: () -> Unit): List<MenuAction> =
        windowHeadEntries(
            title = named ?: title, menu = menu, headShown = headShown, windowId = null, inMenu = false, onRemoveFromMenu = {},
            headMenu = emptyList(), actions = actions, windowButtons = becomesWindow, canMinimize = true,
            onAddToMenu = onAddToMenu, onDuplicate = onDuplicate, onClose = onClose,
        )

    val actions: HeadActions =
        if (window == null) NO_HEAD_ACTIONS
        else object : HeadActions {
            // The pointer's move from the press until the drag starts ([windowHeadGestures] reports it before): the window
            // the pop-up becomes is moved by it, as a frame follows the pointer from its first move.
            private var beforeStart = Offset.Zero
            private var started = false
            // The drag is known on a move ([windowHeadGestures] then reports that move): the window opens with it counted.
            private var opening = false
            override val fillsWidth get() = false
            override val fillsHeight get() = false
            override val maximized get() = false
            // The drag makes it its window at once (anomaly 2026-11-15: *"it should immediately get a tab"*), which the
            // rest of the drag carries; let go, the pop-up is gone.
            override fun dragStart(pointer: Offset, headWidth: Float) {
                opening = true
            }
            override fun drag(delta: Offset) {
                when {
                    opening -> {
                        opening = false
                        started = true
                        window.onDragStart(named, beforeStart + delta)
                        beforeStart = Offset.Zero
                    }
                    started -> window.onDrag(delta)
                    else -> beforeStart += delta
                }
            }
            override fun dragEnd() {
                started = false
                opening = false
                beforeStart = Offset.Zero
                window.onDragEnd()
            }
            override fun toggleFillWidth() = window.detach(DetachedAs.FillWidth, named)
            override fun toggleFillHeight() = window.detach(DetachedAs.FillHeight, named)
            override fun minimize() = window.detach(DetachedAs.Reduced, named)
            override fun toggleMaximize() = window.detach(DetachedAs.Maximized, named)
        }
}

/** A head with no window behind it: nothing to move, fill, reduce or maximize ([PopupWindowHeadBar] without a window). */
private val NO_HEAD_ACTIONS = object : HeadActions {
    override val fillsWidth get() = false
    override val fillsHeight get() = false
    override val maximized get() = false
    override fun dragStart(pointer: Offset, headWidth: Float) = Unit
    override fun drag(delta: Offset) = Unit
    override fun dragEnd() = Unit
    override fun toggleFillWidth() = Unit
    override fun toggleFillHeight() = Unit
    override fun minimize() = Unit
    override fun toggleMaximize() = Unit
}

/**
 * **The surface of a window: its rounded body, its border and shadow, its head at its top edge and the line under it** —
 * [AppWindowFrame]'s, and a Search window's drawn as a pop-up ([LocalPopupChrome]): anomaly 2026-11-15 (5, *"only a
 * colored band inside the window with a margin"*) — each pop-up host drew a surface of its own, padded, and the head
 * stood inside it. ONE drawing; never a surface of its own around a Search window again.
 */
@Composable
internal fun WindowSurface(
    modifier: Modifier,
    /** On the column inside the surface (the frame's keyboard handling). */
    contentModifier: Modifier = Modifier,
    head: (@Composable () -> Unit)?,
    /** As tall as what it holds, within the room it is given (a pop-up, docs/general/window_row.md § *Pop-up windows*); false: all of it. */
    fitted: Boolean = false,
    /** Drawn over the whole surface, head included (a pop-up's resize edges). */
    over: (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Box(propagateMinConstraints = true) {
            Column((if (fitted) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).then(contentModifier)) {
                if (head != null) {
                    head()
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                }
                content()
            }
            if (over != null) Box(Modifier.matchParentSize(), content = over)
        }
    }
}

/**
 * **A Search window drawn as a pop-up wears a window's surface** ([WindowSurface]) — given by what hosts it (a field's
 * pop-up, a cell's Edit Mode, the ▾ tree, a drop-down's list), which then draws none of its own; [top] is what that host
 * shows inside it above the search (the cell's rename / switch task). Null: a Search window inside another's section.
 *
 * [rowsFrom]: the width its rows are laid out at where it is narrower, cut then ([keepsWidthAbove]) — a section the user narrows
 * hides its content rather than wrap it. A menu gives the least it is opened at: its width is none the user chose, and an entry too
 * long for it wraps (user rule 2026-11-04: no text of the app is cut).
 */
class PopupChrome(val top: (@Composable () -> Unit)? = null, val rowsFrom: Dp = COMPACT_SECTION_MIN_WIDTH)

val LocalPopupChrome = compositionLocalOf<PopupChrome?> { null }

/**
 * A menu whose content is a window of its own drawing ([LocalPopupChrome]): its menu window shows it bare — no menu
 * surface, no menu padding (the desktop's `MenuSurface`). Provided around the [AppDropdownMenu] call.
 */
val LocalBareMenu = compositionLocalOf { false }

/** One entry of a window head's right-click menu ([AppWindowFrame]'s `headMenu`, and the frame's own). */
class HeadMenuEntry(val label: String, val enabled: Boolean = true, val id: String = label, val onClick: () -> Unit)


/**
 * The head's title while it is renamed: the name typed in place of the title, all of it selected. Enter or leaving
 * it gives [onDone] the name; Escape gives null — nothing renamed.
 */
@Composable
private fun HeadTitleField(title: String, modifier: Modifier, onDone: (String?) -> Unit) {
    var value by remember {
        mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(title, androidx.compose.ui.text.TextRange(0, title.length)))
    }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    fun finish(name: String?) {
        if (done) return
        done = true
        onDone(name)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val color = LocalContentColor.current
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleSmall.copy(color = color),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(color),
        modifier = modifier
            .focusRequester(focus)
            .onFocusChanged {
                if (focused && !it.isFocused) finish(value.text)
                focused = it.isFocused
            }
            .onPreviewKeyEvent { event ->
                if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        finish(value.text)
                        true
                    }
                    Key.Escape -> {
                        finish(null)
                        true
                    }
                    else -> false
                }
            },
    )
}

/** A window's colour ([WindowFrameHost.colors], `0xRRGGBB`) to paint with: opaque, like a task's. */
internal fun windowColor(rgb: Int): Color = Color(0xFF000000.toInt() or rgb)

/**
 * One head button. [label] is what it does, carried for accessibility rather than drawn: the head has five
 * of them and only the glyph fits.
 */
@Composable
internal fun WindowHeadButton(glyph: String, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(HEAD_BUTTON_SIZE)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelLarge,
            color = LocalContentColor.current,
        )
    }
}

/** One resizable edge. The drag is consumed, so it never also scrolls or selects what is under it. */
@Composable
private fun ResizeEdge(
    modifier: Modifier,
    icon: PointerIcon,
    onCommit: () -> Unit,
    /** The window's right-click menu asked for. */
    onMenu: () -> Unit,
    onDrag: (Offset) -> Unit,
) {
    val latestDrag by rememberUpdatedState(onDrag)
    val latestCommit by rememberUpdatedState(onCommit)
    val latestMenu by rememberUpdatedState(onMenu)
    Box(
        modifier = modifier
            .pointerHoverIcon(icon)
            .then(org.example.project.scheduler.ui.contextMenuModifier(enabled = true) { latestMenu() })
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = { latestCommit() }) { change, delta ->
                    change.consume()
                    latestDrag(delta)
                }
            },
    )
}

/**
 * The head's own gesture: a drag moves the window, and two presses inside [HEAD_DOUBLE_CLICK_MILLIS]
 * maximize it (or put it back).
 *
 * One gesture detector, not a drag one beside a tap one: two `pointerInput`s on the same head race for the
 * press, and whichever wins it decides whether the other ever sees the gesture.
 *
 * The window follows the pointer from its FIRST movement — there is no dead zone around the press. The touch
 * slop only decides, once the pointer is up, whether the press was a click: one that travelled past it was a
 * drag, so a slow drag can never be read as a double-click. The head takes an **unconsumed** press only, so
 * its buttons (which consume theirs) never move the window; nothing else interactive belongs in the head.
 */
private fun Modifier.windowHeadGestures(
    /**
     * The drag has gone past the touch slop — it is a drag and not a click — with the pointer at this point of the
     * head, the head being this wide. Once per drag, before its first move past the slop. Past the slop so that the
     * tremor of a double-click (which maximizes and restores) never drags a maximized window out instead.
     */
    onDragStart: (pointer: Offset, headWidth: Float) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDoubleClick: () -> Unit,
): Modifier = pointerInput(Unit) {
    var previousPressMillis = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        var travelled = Offset.Zero
        var moved = false
        var started = false
        val completed = drag(down.id) { change ->
            val delta = change.positionChange()
            travelled += delta
            if (delta != Offset.Zero) {
                moved = true
                if (!started && travelled.getDistance() > viewConfiguration.touchSlop) {
                    started = true
                    onDragStart(change.position, size.width.toFloat())
                }
                onDrag(delta)
            }
            change.consume()
        }
        if (moved && completed) onDragEnd()
        if (!completed) return@awaitEachGesture
        if (travelled.getDistance() > viewConfiguration.touchSlop) {
            // A drag: it is not a click at all, so it also breaks any double-click in progress.
            previousPressMillis = 0L
            return@awaitEachGesture
        }
        val pressMillis = down.uptimeMillis
        if (previousPressMillis != 0L && pressMillis - previousPressMillis <= HEAD_DOUBLE_CLICK_MILLIS) {
            previousPressMillis = 0L
            onDoubleClick()
        } else {
            previousPressMillis = pressMillis
        }
    }
}

/** Publishes the card's measured size to the state, so the resize edges have numbers to work from. */
/**
 * User rule 2026-11-27: **how the head's "Use this size as the default here" writes a window's size as its context's** —
 * the context, the width and the height in dp ([ContextDomain.withSize]). Null where nothing can be written (a preview, a
 * test): the entry is not offered. Provided by `App`; what a size is read from is [LocalContextDefaults].
 */
val LocalContextSizeWriter = compositionLocalOf<((contextId: String, widthDp: Int, heightDp: Int) -> Unit)?> { null }

/**
 * User rule 2026-11-27: **the size a pop-up of the window [name] opens at** ([ContextDomain.FRAMES]) — the one funnel
 * ([ContextDomain.sizeOf]) a pop-up of a fixed size reads, as a window's frame reads it. Laid out with [fittedPx].
 */
@Composable
internal fun contextSize(name: String): SearchDomain.WindowSize =
    ContextDomain.sizeOf(LocalContextDefaults.current, ContextDomain.frameContextId(name))

/** The size [opensAt] gives the window in its container as last laid out ([WindowFrameState.parentInWindow]), in px. */
private fun opensAtPx(state: WindowFrameState, opensAt: SearchDomain.WindowSize, density: Density): Size =
    with(density) {
        val room = state.parentInWindow
        val (w, h) = ContextDomain.fitted(opensAt, room?.width?.toDp()?.value, room?.height?.toDp()?.value)
        Size(w.dp.toPx().coerceAtLeast(state.minWidth), h.dp.toPx().coerceAtLeast(state.minHeight))
    }

/**
 * **The window's size on each axis**: the container's on a filled axis; the size it has ([WindowFrameState.size]); and,
 * before its first layout gave it one, its context's ([ContextDomain.fitted] in the room it is laid out in — user rule
 * 2026-11-27, the room's own size where it is smaller), never under the frame's least. A side larger than the container
 * stays its own (the window is not squeezed into the content area), centred as `requiredWidth` would centre it.
 */
private fun Modifier.frameSized(state: WindowFrameState, opensAt: SearchDomain.WindowSize): Modifier =
    layout { measurable, constraints ->
        val room = { max: Int -> if (max == Constraints.Infinity) null else max.toDp().value }
        val (fitW, fitH) = ContextDomain.fitted(opensAt, room(constraints.maxWidth), room(constraints.maxHeight))
        fun side(fills: Boolean, max: Int, has: Float, fit: Float, least: Float): Int = when {
            fills && max != Constraints.Infinity -> max
            has > 0f -> has.roundToInt()
            else -> fit.dp.roundToPx().coerceAtLeast(least.roundToInt())
        }
        val w = side(state.fill.fillsWidth, constraints.maxWidth, state.size.width, fitW, state.minWidth)
        val h = side(state.fill.fillsHeight, constraints.maxHeight, state.size.height, fitH, state.minHeight)
        val placeable = measurable.measure(Constraints.fixed(w, h))
        layout(w, h) { placeable.place(0, 0) }
    }

private fun Modifier.onWindowFrameMeasured(state: WindowFrameState): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        state.measured(Size(placeable.width.toFloat(), placeable.height.toFloat()))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

/**
 * Measures the window but never places it — what "reduced" is. The alternative, not composing it at all,
 * throws away everything half-typed in it, which is not what pressing *reduce* asks for.
 */
private fun Modifier.unplaced(active: Boolean): Modifier =
    if (!active) {
        this
    } else {
        this.layout { measurable, constraints ->
            measurable.measure(constraints)
            layout(0, 0) {}
        }
    }

/**
 * The app's **window bar** along the bottom — its system tray. It appears whenever a window is open and has a
 * TAB for each one, the reduced ones included, in the order they were opened — a window opened from another beside
 * that one, a line under the two ([WindowTabGroups]); drawn at the app ROOT, over the lateral menu, so a window
 * reduced while the menu is open is not filed behind it.
 *
 * A tab is a taskbar's ([WindowFrameHost.onTabClicked]); its ✕ closes its window outright. **The bar's own ✕**, at
 * its right corner, closes every window at once and opens none (user rule 2026-12-01; it was "Reset", which then
 * reopened the page's first window, before that "Close all", and before that the lateral menu's "Close windows").
 */
/**
 * docs/general/window_row.md § *UI components*: *"The system tray in the app is actually a row in a window with no margin or header."* — **the system tray**,
 * a Search window ([OptionSearchList], its context [ContextDomain.WINDOW_BAR]: no search bar row, no header) whose one row
 * ([WINDOW_BAR_ROW]) holds the tabs ([WindowBarTabs]) after its name. Drawn whenever a window is open.
 */
@Composable
fun WindowBar(
    host: WindowFrameHost,
    modifier: Modifier = Modifier,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    isGlobal: (String) -> Boolean = { false },
    canBeGlobal: (String) -> Boolean = { false },
    onSetGlobal: (ids: List<String>, global: Boolean) -> Unit = { _, _ -> },
) {
    if (host.registrations.isEmpty()) return
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth().height(WINDOW_TRAY_HEIGHT)) {
    // On the row's line, after its name: the room the row leaves it (a control as wide as the row is put on a line of its own).
    val tabsWidth = (maxWidth - WINDOW_TRAY_NAME_ROOM).coerceAtLeast(0.dp)
    val tabs: @Composable () -> Unit = { WindowBarTabs(host, Modifier.width(tabsWidth), onUndo, onRedo, isGlobal, canBeGlobal, onSetGlobal) }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shadowElevation = 12.dp, modifier = Modifier.fillMaxSize()) {
        OptionSearchList(
            name = "window bar",
            contextId = org.example.project.scheduler.domain.ContextDomain.WINDOW_BAR,
            options = SearchOptions(
                options = listOf(WINDOW_BAR_ROW to "Windows"),
                checked = null,
                onClick = {},
                listName = "window bar",
                trailing = { id -> if (id == WINDOW_BAR_ROW) tabs else null },
                rowsAlone = true,
            ),
            onDismiss = {},
            summoned = false,
            modifier = Modifier.fillMaxSize(),
        )
    }
    }
}

/** The id of the system tray's one row ([WindowBar]). */
internal const val WINDOW_BAR_ROW: String = "windows"

@Composable
private fun WindowBarTabs(
    host: WindowFrameHost,
    modifier: Modifier,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    /**
     * User rule 2026-10-18: whether a window (by frame id) is GLOBAL — drawn, and its tab in this bar, on every feature
     * page — whether it can be, and the bar menu's "Global" setting the selected tabs' windows so or not.
     */
    isGlobal: (String) -> Boolean,
    canBeGlobal: (String) -> Boolean,
    onSetGlobal: (ids: List<String>, global: Boolean) -> Unit,
) {
    val rows = host.registrations
    if (rows.isEmpty()) return
    // Where the right-click landed, in the bar; null while the bar's menu is closed.
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    val density = LocalDensity.current
    val tabs = host.tabLayout
    val rowsById = rows.associateBy { it.id }
    // Where each tab stands in the row of tabs (left, right, bottom): what the lines under them are drawn from.
    val tabBounds = remember { mutableStateMapOf<String, Rect>() }
    val lineColor = MaterialTheme.colorScheme.onSurface
    // User rule 2026-11-01: the tab held and how far the hand has it. Its whole group follows; a line says where it lands.
    var draggedTab by remember { mutableStateOf<String?>(null) }
    var dragX by remember { mutableStateOf(0f) }
    val draggedGroup = draggedTab?.let(tabs::groupOf).orEmpty()
    fun dropBefore(): String? {
        val first = tabBounds[draggedGroup.firstOrNull()] ?: return null
        val last = tabBounds[draggedGroup.last()] ?: return null
        val others =
            tabs.groups.filter { it != draggedGroup }.mapNotNull { group ->
                val left = tabBounds[group.first()] ?: return@mapNotNull null
                val right = tabBounds[group.last()] ?: return@mapNotNull null
                group.first() to (left.left + right.right) / 2f
            }
        return WindowTabGroups.dropBefore(others, (first.left + last.right) / 2f + dragX)
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .height(MINIMIZED_BAR_HEIGHT)
            // A right-click anywhere on the bar — a tab included, which it neither selects nor focuses — opens
            // the menu over the selected tabs, at the pointer. Main pass, after the tabs, which leave it unconsumed.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type != PointerEventType.Press) continue
                        if (event.changes.any { it.isConsumed }) continue
                        if (!event.buttons.isSecondaryPressed) {
                            // A finger's right-click is a long-press (`docs/PLATFORMS.md`).
                            val down = event.changes.singleOrNull() ?: continue
                            if (awaitTouchLongPress(down) == TouchPressOutcome.Held) {
                                menuAt = down.position
                                consumeUntilUp()
                            }
                            continue
                        }
                        event.changes.forEach { it.consume() }
                        menuAt = event.changes.first().position
                    }
                }
            },
    ) {
        // The bar's menu (user rule 2026-10-01): it acts on the SELECTED tabs ([WindowFrameHost.selectedTabs]).
        // Non-focusable and closed by the app root's observer, like every menu (`popups.md` § Menus). The bar is
        // the app's bottom edge, so the menu opens upward from it, at the pointer's x.
        // User rule 2026-11-12: the menu is a Search window of its entries.
        // Checked while every selected window that can be global is: a press sets them all one way.
        val any = host.selectedTabs.isNotEmpty()
        val globalizable = host.selectedTabs.filter(canBeGlobal)
        val allGlobal = globalizable.isNotEmpty() && globalizable.all(isGlobal)
        ActionMenu("window bar menu",
            open = menuAt != null,
            onDismiss = { menuAt = null },
            actions = listOf(
                MenuAction("close selection", enabled = any) { host.closeSelection() },
                MenuAction("minimize selection", enabled = host.selectionHasShown) { host.minimizeSelection() },
                MenuAction("open selection", enabled = any) { host.openSelection() },
                MenuAction((if (allGlobal) "✓ " else "") + "global", enabled = globalizable.isNotEmpty(), id = "global") { onSetGlobal(globalizable, !allGlobal) },
            ),
            offset = with(density) { DpOffset((menuAt?.x ?: 0f).toDp(), 0.dp) },
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp)
                    // The lines under the tabs of windows opened one from another, in the room the bar leaves under
                    // them: the deeper a line starts, the nearer the tabs it is drawn.
                    .drawBehind {
                        for (line in tabs.underlines) {
                            val from = tabBounds[line.from] ?: continue
                            val to = tabBounds[line.to] ?: continue
                            val y = maxOf(from.bottom, to.bottom) + TAB_LINE_GAP.toPx() +
                                (tabs.levels - 1 - line.depth) * TAB_LINE_PITCH.toPx()
                            // A group's lines go with it.
                            val shift = if (line.from in draggedGroup) dragX else 0f
                            drawLine(
                                color = lineColor,
                                start = Offset(from.left + shift, y),
                                end = Offset(to.right + shift, y),
                                strokeWidth = TAB_LINE_WIDTH.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                        if (draggedTab != null) {
                            val before = dropBefore()
                            val x =
                                if (before != null) tabBounds[before]?.let { it.left - 3.dp.toPx() }
                                else tabs.order.lastOrNull { it !in draggedGroup }?.let(tabBounds::get)?.let { it.right + 3.dp.toPx() }
                            if (x != null) drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (id in tabs.order) {
                    val row = rowsById[id] ?: continue
                    key(id) {
                        DisposableEffect(id) { onDispose { tabBounds.remove(id) } }
                        MinimizedChip(
                            row, host,
                            // Measured outside what follows the hand: a tab's place is where it stands, not where it is held.
                            Modifier
                                .onPlaced { tabBounds[id] = Rect(it.positionInParent(), it.size.toSize()) }
                                .graphicsLayer {
                                    translationX = if (id in draggedGroup) dragX else 0f
                                    alpha = if (id in draggedGroup) 0.85f else 1f
                                },
                            onDragStart = { draggedTab = id; dragX = 0f },
                            onDrag = { dragX += it },
                            onDragEnd = {
                                val before = dropBefore()
                                val moved = draggedTab
                                draggedTab = null
                                dragX = 0f
                                if (moved != null) host.moveTab(moved, before)
                            },
                        )
                    }
                }
            }
            Text(
                text = "✕",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    // Every window closed at once ([WindowFrameHost.closeWindows]), as ONE History Unit
                    // (anomaly 2026-11-04, [WindowFrameHost.grouped]).
                    .clickable {
                        host.grouped("Close every window") {
                            host.closeWindows(host.registrations)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            WindowBarMoreButton(onUndo = onUndo, onRedo = onRedo)
        }
    }
}

/**
 * The "⋮" right of the bar's ✕ (user request 2026-10-04): Undo and Redo on screen — the only way to reach them
 * without a keyboard (`docs/PLATFORMS.md`). Each entry is the chord's own intent, so it walks what Ctrl+Z / Ctrl+Y
 * walk: the changes made in the focused window. The menu STAYS OPEN, so "undo" three times is three clicks; it
 * leaves like any menu, on the first press outside it (`popups.md`).
 */
@Composable
private fun WindowBarMoreButton(onUndo: () -> Unit, onRedo: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(
            text = "⋮",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(end = 6.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable { open = !open }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        // User rule 2026-11-12: the menu is a Search window of its entries.
        ActionMenu("WindowBarMoreButton",
            open = open,
            onDismiss = { open = false },
            // As before: the menu stays open, "undo" pressed in turn.
            actions = listOf(MenuAction("undo", keepsOpen = true, onClick = onUndo), MenuAction("redo", keepsOpen = true, onClick = onRedo)),
        )
    }
}

@Composable
private fun MinimizedChip(
    row: WindowFrameHost.Registration,
    host: WindowFrameHost,
    modifier: Modifier = Modifier,
    /** User rule 2026-11-01, a press held and moved: the tab is dragged, and the release is no click. */
    onDragStart: () -> Unit = {},
    onDrag: (dx: Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragStart by rememberUpdatedState(onDragStart)
    // A reduced window's tab is set back, so the bar tells at a glance which windows are on screen; the tab of
    // the window that has the FOCUS ([WindowFrameHost.focusedId]) stands out, so it also tells which one a
    // keystroke — or a click on its tab, which reduces it — goes to. A reduced window never has the focus.
    // A SELECTED tab ([WindowFrameHost.selectedTabs]) is filled in the secondary container, so the selection reads
    // apart from the focus; the focused tab keeps its own look whether it is selected or not.
    //
    // User rule 2026-10-06: the tab's fill is its WINDOW'S COLOUR, whatever its state, with the name and the ✕ in the
    // colour of highest contrast on it — so no state is said by a fill any more. The focused tab has the thick
    // outline, a selected one a less thick outline; a reduced one is in oblique type, as it was.
    // User rule 2026-10-07: the outline is the colour of the TEXT on the tab's fill ([TaskPalette.foreground], the
    // one a task panel and a task cell write in on their colour) — the tab's name and its outline are one colour.
    // It was the theme's text colour whatever the window's colour was.
    val reduced = row.state.minimized
    val focused = !reduced && host.focusedId == row.id
    val selected = row.id in host.selectedTabs
    val colors = MaterialTheme.colorScheme
    val fill = host.colors[row.id]?.let(::windowColor) ?: colors.surface
    val onFill = TaskPalette.foreground(fill)
    Surface(
        // User rule 2026-10-07: a very thin line of the WINDOW's colour outside the outline, so an outline the colour
        // of the bar does not vanish into it. Always there (it is the fill's colour: unseen round a tab with no
        // outline), so a tab does not change size as it takes the focus.
        modifier = modifier
            // The taskbar's toggle ([WindowFrameHost.onTabClicked]): a reduced window comes back, one without the
            // focus takes it — on top and into the FOCUS, like every other way of asking for a window that is open,
            // or a window that answers keystrokes would come back without its keyboard — and the window that has the
            // focus is reduced. Shift and Ctrl clicks select tabs instead ([WindowFrameHost.onTabPressed]), so the
            // modifiers are read off the press itself.
            //
            // **On the WHOLE tab** (user rule 2026-10-11: *"Make the whole tab in the system tray clickable. Right
            // now, the paddings are not."*): it was on the name alone, so a press on the room round it — or on the
            // outline — did nothing. The ✕ is a child with its own click, which takes its press first; this never
            // sees it (`awaitFirstDown` waits for a press nobody has taken).
            .pointerInput(row.id) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // A right-click is the bar's menu ([WindowBar]) and selects nothing — left unconsumed for it.
                    if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                    val modifiers = currentEvent.keyboardModifiers
                    // The mouse drags a tab. A finger scrolls the bar with that same move, as it does.
                    val released =
                        if (down.type != androidx.compose.ui.input.pointer.PointerType.Mouse) {
                            waitForUpOrCancellation() != null
                        } else {
                            var dragging = false
                            var ended = false
                            var travelled = 0f
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    ended = true
                                    break
                                }
                                val dx = change.position.x - change.previousPosition.x
                                travelled += dx
                                if (!dragging && kotlin.math.abs(travelled) > viewConfiguration.touchSlop) {
                                    dragging = true
                                    latestDragStart()
                                    latestDrag(travelled)
                                } else if (dragging && dx != 0f) {
                                    latestDrag(dx)
                                }
                                if (dragging) change.consume()
                            }
                            if (dragging) latestDragEnd()
                            ended && !dragging
                        }
                    if (released) {
                        host.onTabPressed(
                            row.id,
                            shift = modifiers.isShiftPressed,
                            ctrl = modifiers.isCtrlPressed || modifiers.isMetaPressed,
                        )
                    }
                }
            }
            .border(TAB_OUTER_LINE, fill, RoundedCornerShape(8.dp + TAB_OUTER_LINE))
            .padding(TAB_OUTER_LINE),
        shape = RoundedCornerShape(8.dp),
        color = fill,
        contentColor = onFill,
        border = when {
            focused -> BorderStroke(TAB_FOCUSED_OUTLINE, onFill)
            selected -> BorderStroke(TAB_SELECTED_OUTLINE, onFill)
            else -> null
        },
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = host.tabTitleOf(row),
                style = MaterialTheme.typography.labelLarge,
                fontStyle = if (reduced) FontStyle.Italic else FontStyle.Normal,
            )
            Box(
                modifier = Modifier.size(20.dp).clip(CircleShape).clickable { row.onClose() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.labelMedium,
                    color = onFill,
                )
            }
        }
    }
}
