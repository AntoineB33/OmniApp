package org.example.project.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window as AwtWindow
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import kotlin.math.ceil
import kotlinx.coroutines.delay
import org.example.project.scheduler.platform.Diagnostics

/** Desktop: the AWT pointer location. Best-effort — a headless/denied query answers null, as on a phone. */
actual fun globalPointerLocation(): ScreenPoint? = pointerOnScreen()?.let { ScreenPoint(it.x, it.y) }

/**
 * Desktop: an undecorated, always-on-top window of its own at the pointer, holding the keyboard.
 *
 * `docs/general/window_row.md` § *Pop-up windows*: it is as large as its rows, and stays where it opened while they change ([PickerPlace]).
 * Out of sight until they are measured, as every menu's window: never seen at a wrong size.
 */
@Composable
actual fun TaskPickerOverlay(
    anchor: ScreenPoint?,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val state = rememberWindowState(size = DpSize(2.dp, 2.dp), position = WindowPosition.Absolute((-32000).dp, (-32000).dp))
    Window(
        onCloseRequest = onDismiss,
        state = state,
        title = "Choose the task to do now",
        undecorated = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = true,
    ) {
        val place = remember(anchor) { PickerPlace(anchor) }
        val shown = remember(place) { ShownPicker(window, place) }
        // False until Windows has actually handed this window the foreground — see [takeForegroundWhenShown]
        // and the listeners below, which must not read a focus lost on the way THERE as a press outside.
        var holdsForeground by remember { mutableStateOf(false) }
        LaunchedEffect(shown, shown.stands) {
            if (!shown.stands) return@LaunchedEffect
            holdsForeground = takeForegroundWhenShown(window)
            if (!holdsForeground) {
                Diagnostics.log(
                    "task picker: the foreground was refused — dismissing the menu, which could not have " +
                        "been typed into, answered with Enter, or closed",
                )
                onDismiss()
            }
        }
        // `popups.md`: a MENU leaves on the first press outside it. A press outside a window of our own is
        // not something the app's own dismiss root can observe — what it looks like from here is the window
        // losing the focus, which is also what covers alt-tabbing away and the screen locking.
        //
        // Only once the menu HAS the foreground, though. Taking it from the application in front is not one
        // atomic act — the window is shown, asked for, and activated over several frames, and the focus can
        // legitimately cross back in the middle of that. Read as a press outside, one of those crossings
        // closed the menu ~300 ms after it opened.
        //
        // Lost to a pop-up it opened (its ▾, a right-click's menu), the focus is still the picker's: it leaves as that
        // pop-up loses it to anything else, once the queue has settled — between two of its windows no window is active.
        DisposableEffect(window) {
            fun inThePicker(other: AwtWindow?) = generateSequence(other) { it.owner }.any { it === window }
            val listener = object : WindowFocusListener {
                override fun windowGainedFocus(event: WindowEvent) = Unit
                override fun windowLostFocus(event: WindowEvent) {
                    if (holdsForeground && !inThePicker(event.oppositeWindow)) onDismiss()
                }
            }
            val focus = KeyboardFocusManager.getCurrentKeyboardFocusManager()
            val active = java.beans.PropertyChangeListener {
                EventQueue.invokeLater { if (holdsForeground && !inThePicker(focus.activeWindow)) onDismiss() }
            }
            WINDOWS_OVER_ALL += window
            window.addWindowFocusListener(listener)
            focus.addPropertyChangeListener("activeWindow", active)
            onDispose {
                focus.removePropertyChangeListener("activeWindow", active)
                window.removeWindowFocusListener(listener)
                WINDOWS_OVER_ALL -= window
            }
        }
        // What it opens hangs from this window, closes on a press in it, and becomes no window of the app.
        val menus = remember { TransientMenuHost() }
        CompositionLocalProvider(
            LocalAppWindow provides window,
            LocalTransientMenuHost provides menus,
            LocalPopupDetacher provides null,
            LocalPopupWindowControl provides shown.control,
            LocalPopupResizer provides shown.resizer,
        ) {
            Box(Modifier.wrapContentSize(align = Alignment.TopStart, unbounded = true).then(shown.sized).transientMenuDismissRoot(menus)) { content() }
        }
    }
}

/**
 * **Where the picker stands on its screen**, in AWT units: stuck to the place the chord was struck at, as a right-click's
 * menu to its click ([pointFit]) — the room it has the work area of that screen, not the app's window, which it is outside
 * of. Then as any open pop-up ([StandingPopup]).
 */
internal class PickerPlace(private val at: IntOffset, private var area: IntRect, val standing: StandingPopup = StandingPopup()) {
    /** Moved by its head to [bounds], on the screen whose work area is [area]. */
    fun movedTo(bounds: IntRect, area: IntRect) {
        this.area = area
        standing.movedTo(bounds)
    }

    /** The room its content is laid out in, in the pixels of a window [scale] to an AWT unit. */
    fun room(scale: Double): Constraints {
        val room = standing.within(Constraints(maxWidth = area.width, maxHeight = area.height))
        fun px(units: Int) = (units * scale).toInt()
        return Constraints(px(room.minWidth), px(room.maxWidth), 0, px(room.maxHeight))
    }

    /** Its bounds for a content [measured] pixels large in that room. */
    fun bounds(measured: IntSize, scale: Double): IntRect {
        fun units(px: Int) = ceil(px / scale).toInt().coerceAtLeast(1)
        val fit = standing.fitted(IntSize(units(measured.width), units(measured.height))) { wanted ->
            pointFit(at, wanted, area, least = popupLeast(1f), standing = standing)
        }
        return IntRect(fit.at, fit.size)
    }
}

/** For the pointer at [anchor]: null, no pointer said (a denied query), the middle of the screen. */
private fun PickerPlace(anchor: ScreenPoint?): PickerPlace {
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val area = (anchor?.let(::workAreaAt) ?: screen).toIntRect()
    return PickerPlace(anchor?.let { IntOffset(it.x, it.y) } ?: area.center, area)
}

/** The picker's [window] at its [place]: sized as its content is laid out ([sized]), from a task of its own, never inside a layout. */
private class ShownPicker(private val window: AwtWindow, private val place: PickerPlace) {
    /** It has been given its place: on the screen, at its size. */
    var stands by mutableStateOf(false)
        private set
    private var given: IntRect? = null
    private fun scale(): Double = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0

    val sized: Modifier = Modifier.layout { measurable, _ ->
        val scale = scale()
        val placeable = measurable.measure(place.room(scale))
        val bounds = place.bounds(IntSize(placeable.width, placeable.height), scale)
        if (bounds != given) {
            given = bounds
            EventQueue.invokeLater {
                if (given != bounds) return@invokeLater
                window.setBounds(bounds.left, bounds.top, bounds.width, bounds.height)
                stands = true
            }
        }
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    val control = object : PopupWindowControl {
        private val carried = CarriedWindow()
        override fun startDrag() = startMove(Offset.Zero)
        override fun startMove(travelled: Offset) {
            carried.starts(window, travelled)
            drag(ends = false)
        }
        override fun drag(ends: Boolean) {
            val screen = carried.follows(window, ends) ?: return
            window.bounds.toIntRect().let {
                given = it
                place.movedTo(it, screen)
            }
        }
        override fun pointerMoved(): Offset = Offset.Zero
        override fun boundsInApp(): Rect? = null
    }

    /** Its edges, dragged by the pointer as the screen says it: the window the drag is said in moves with its left and top ones. */
    val resizer = object : PopupResizer {
        private val inPlace = place.standing.resizer
        private val pointer = PointerSteps()
        override fun stuckEdges() = inPlace.stuckEdges()
        override fun resizeStarts() {
            inPlace.resizeStarts()
            pointer.forgets()
        }
        override fun resizeBy(edge: PopupEdge, delta: Offset) = inPlace.resizeBy(edge, pointer.step() ?: (delta / scale().toFloat()))
        override val asked: IntSize?
            get() = inPlace.asked?.let { IntSize((it.width * scale()).toInt(), (it.height * scale()).toInt()) }
    }
}

/**
 * The **work area** of the screen the pointer is on — its bounds minus the taskbar and anything else docked
 * to an edge. Not the raw bounds: a menu clamped to those has its last rows (the title suggestions, the very
 * thing the field raises) sitting behind the taskbar.
 */
internal fun workAreaAt(anchor: ScreenPoint): Rectangle? =
    runCatching {
        val configuration = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            .map { it.defaultConfiguration }
            .firstOrNull { it.bounds.contains(anchor.x, anchor.y) }
            ?: return@runCatching null
        val bounds = Rectangle(configuration.bounds)
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
        bounds.x += insets.left
        bounds.y += insets.top
        bounds.width -= insets.left + insets.right
        bounds.height -= insets.top + insets.bottom
        bounds
    }.getOrNull()

private val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

/** How often [takeForegroundWhenShown] looks at the window while it is coming up. */
private const val FOREGROUND_POLL_MILLIS = 25L

/** How long Compose is given to actually put the window on screen (it does not do it synchronously). */
private const val FOREGROUND_SHOW_ATTEMPTS = 80

/** How long the activation is then given to land, once the window is up. */
private const val FOREGROUND_SETTLE_ATTEMPTS = 40

/** Re-ask for the foreground only this often — see the note on fighting a request already in flight. */
private const val FOREGROUND_REASK_EVERY = 8

/** Two readings in a row, not one: activation is asynchronous and can bounce straight back. */
private const val FOREGROUND_CONFIRMATIONS = 2

/**
 * **Take the keyboard from the application in front, and do not believe it until Windows agrees** — true
 * once it does.
 *
 * Asking once and assuming it worked is what the menu used to do, and it was half of the "the menu will not
 * go away" bug. Both halves of the request can be dropped without saying so:
 *
 *  - Compose does not show this window from the composition that builds it — `AwtWindow` sets `isVisible`
 *    from a coroutine of its own, posted to the UI thread — so the first frame of the menu's content runs
 *    while the window may still be off screen, and `requestFocus()`/`SetForegroundWindow` on a window that
 *    is not showing yet do nothing at all.
 *  - `SetForegroundWindow` is refused outright unless the caller is already the foreground process or
 *    *received the last input event*, and neither is true here: the chord that opened the menu was swallowed
 *    by our low-level hook, which is not the same as our window having been typed into.
 *
 * What the user then meets is worse than a menu that opens behind: **AWT believes it is focused while
 * Windows never made it foreground.** The real keystrokes keep going to the other application, so Escape
 * does nothing, and no deactivation is ever delivered for an activation that never happened, so
 * `windowLostFocus` — the only way a window of our own can see a press outside it (`popups.md`) — never
 * fires either. The menu is left with no way out at all until a click on it hands it the real focus.
 *
 * So: wait for the window to be **showing**, then ask, then **check against `GetForegroundWindow`**. Two
 * things the first attempt at this got wrong, both found by watching the real window from outside the
 * process rather than by reading:
 *
 *  - **the check cannot follow the request immediately.** Activation is asynchronous, so the reading taken
 *    straight after `SetForegroundWindow` still names the old foreground, and a loop that believes it
 *    re-asks at once — forty requests in a second, each with its own `AttachThreadInput` either side.
 *  - **that thrashing loses the focus it just won.** Re-asked every poll, the menu took the foreground and
 *    handed it straight back, and the `windowLostFocus` listener read the hand-back as a press outside and
 *    closed the menu ~300 ms after it opened.
 *
 * Hence: re-ask at most every [FOREGROUND_REASK_EVERY] polls, and take [FOREGROUND_CONFIRMATIONS] readings
 * in a row before believing it. None of this is a poll in the sense `AGENTS.md` forbids — it re-asks nothing
 * of the server or the plan, it is bounded, and it stops the moment the focus is ours.
 */
private suspend fun takeForegroundWhenShown(window: AwtWindow): Boolean {
    repeat(FOREGROUND_SHOW_ATTEMPTS) {
        // There is nothing to ask for until the window is actually on screen — see above.
        if (window.isShowing) return settleForeground(window)
        delay(FOREGROUND_POLL_MILLIS)
    }
    return false
}

/** [takeForegroundWhenShown] once the window is up: ask sparingly, and believe only a settled answer. */
private suspend fun settleForeground(window: AwtWindow): Boolean {
    var confirmations = 0
    repeat(FOREGROUND_SETTLE_ATTEMPTS) { attempt ->
        if (hasForeground(window)) {
            if (++confirmations >= FOREGROUND_CONFIRMATIONS) return true
        } else {
            confirmations = 0
            if (attempt % FOREGROUND_REASK_EVERY == 0) {
                window.toFront()
                window.requestFocus()
                requestForeground(window)
            }
        }
        delay(FOREGROUND_POLL_MILLIS)
    }
    return false
}

/**
 * Does **Windows** have this window in front? Not "does AWT think it is focused" — the two disagreeing is
 * the bug this whole file is about. Off Windows there is nothing else to ask, so AWT's answer is the answer — nor on a
 * desktop that is not the one shown, which has no window in front (a check of real windows sets this one there).
 */
internal var hasForeground: (AwtWindow) -> Boolean = { window ->
    if (!isWindows) window.isFocused
    else runCatching {
        User32.INSTANCE.GetForegroundWindow() == WinDef.HWND(Native.getWindowPointer(window))
    }.getOrDefault(false)
}

/**
 * One request for the foreground. Says nothing about whether it was granted — [hasForeground] answers that,
 * and only after the activation has had time to land.
 *
 * The way past the refusal is the documented one: attach our input queue to the foreground window's thread
 * for the length of the call, so the two share a focus state and the rule is satisfied, then detach. Both
 * the thread that is calling and the thread that owns the window are attached — on Windows an AWT window is
 * pumped by the toolkit thread, not by the one this runs on, so attaching only the caller leaves the
 * window's own queue out of the shared state. Best-effort throughout: off Windows, `requestFocus` is all
 * there is.
 */
internal fun requestForeground(window: AwtWindow) {
    if (!isWindows) return
    runCatching {
        val user32 = User32.INSTANCE
        val hwnd = WinDef.HWND(Native.getWindowPointer(window))
        val foreground = user32.GetForegroundWindow()
        val theirThread = if (foreground == null) 0 else user32.GetWindowThreadProcessId(foreground, null)
        val callingThread = Kernel32.INSTANCE.GetCurrentThreadId()
        val windowThread = user32.GetWindowThreadProcessId(hwnd, null)
        val theirs = WinDef.DWORD(theirThread.toLong())
        val attached =
            if (theirThread == 0) {
                emptyList()
            } else {
                listOf(callingThread, windowThread)
                    .distinct()
                    .filter { it != 0 && it != theirThread }
                    .filter { user32.AttachThreadInput(WinDef.DWORD(it.toLong()), theirs, true) }
            }
        try {
            user32.ShowWindow(hwnd, SW_SHOW)
            user32.BringWindowToTop(hwnd)
            user32.SetForegroundWindow(hwnd)
            user32.SetFocus(hwnd)
        } finally {
            attached.forEach { user32.AttachThreadInput(WinDef.DWORD(it.toLong()), theirs, false) }
        }
    }
}

/** `ShowWindow(SW_SHOW)` — show the window at its current size and position, activating it. */
private const val SW_SHOW = 5
