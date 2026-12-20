package org.example.project.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/**
 * PRD §7: the info bubble a control shows while the pointer rests on it, naming the **chord that fires the
 * same action**.
 *
 * A shortcut is invisible from where the user is sitting: the lateral menu's "Look away now" says nothing
 * about `Ctrl+Shift+Alt+E`, and the system-wide chords are rebindable, so even a user who once read the
 * keyboard-shortcuts window may be looking at a button whose chord has since moved. The bubble is that
 * window's answer brought next to the control.
 *
 * Two rules, and both are what keeps it from becoming a second source of truth:
 *
 *  * **[chord] is always a live lookup, never a constant spelling of a rebindable chord.** For the
 *    system-wide shortcuts that is `GlobalShortcutBindings.chordOf(state.shortcutBindings, …)` — the one
 *    lookup the window, the receipt notification and the diagnostics all go through. Printing
 *    `GlobalShortcut.defaultChord` here would advertise a chord the app is not listening for.
 *  * **A control with no chord passes null**, and then this is a plain [Box]: no hover node, nothing drawn.
 *
 * The bubble is a pop-up window like any other ([HoverBubbleWindow], user 2026-12-18): a Search window whose caller is
 * the pointer, placed by docs/general/window_row.md § caller — stuck to the row under the pointer, hiding as little of it as it can,
 * then as near the pointer as it can. The pointer may cross into it (it stays); a press in it pins it; the element's own
 * press is the element's. It never takes the keyboard as it opens.
 *
 * Hover is a pointer notion: on a touch-only device Enter/Exit never fire and no bubble is ever shown, which
 * is the correct no-op — those platforms report `GlobalHotkeyClaim.Unsupported` anyway.
 */
@Composable
fun ShortcutHint(
    chord: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = InfoHint(text = chord, modifier = modifier, content = content)

/**
 * The info bubble itself — [ShortcutHint] is this with a chord for text; a control that needs to explain
 * *what it is* rather than which chord fires it (the default sub-tree's per-row switch) passes that
 * explanation. One bubble, drawn in one place, under the same rules: at the pointer, no pointer input, no focus, and a
 * plain [Box] when [text] is null ([HoverBubbleWindow]).
 */
@Composable
fun InfoHint(
    text: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // The pointer, in this element's own coordinates, while the bubble is shown; null while it is not.
    var pointer by remember { mutableStateOf<Offset?>(null) }
    // Where the element stands in its window, last seen: a move of it under a resting pointer drops the bubble.
    val placedAt = remember { arrayOfNulls<Offset>(1) }
    // The element and its bubble, one hover pop-up: the pointer crossing into the bubble keeps it ([HoverBubbleWindow]).
    val hover = rememberMenuHoverTracker(parent = LocalMenuHover.current) { pointer = null }
    Box(
        modifier = modifier
            .then(
                if (text == null) {
                    Modifier
                } else {
                    Modifier
                        // Anomaly 2026-11-22 (*"the info bubble sometimes gets stuck when I vertically scroll on the
                        // list of rows"*): a list scrolled under a resting pointer carries the element, and its bubble
                        // with it. **The element moved, the bubble goes** — the next Enter or Move shows the bubble of
                        // whatever is under the pointer then, at the pointer.
                        .onGloballyPositioned { coordinates ->
                            val now = coordinates.positionInWindow()
                            val was = placedAt[0]
                            placedAt[0] = now
                            if (was != null && was != now && !hover.pinned) pointer = null
                        }
                        // Its own click is the element's: a press on it never pins the bubble.
                        .reportsHover(hover, pinOnPress = false)
                        // Observed at the Main pass without consuming: the button's own click, and any drag
                        // gesture an ancestor runs, are untouched.
                        .onPointerEventCompat(PointerEventType.Enter) { pointer = it.changes.first().position }
                        .onPointerEventCompat(PointerEventType.Move) { pointer = it.changes.first().position }
                        // The wheel turning under the pointer moves what it rests on: the bubble goes at once.
                        .onPointerEventCompat(PointerEventType.Scroll) { if (!hover.pinned) pointer = null }
                },
            ),
    ) {
        content()
        val at = pointer
        if (text != null && at != null) {
            HoverBubbleWindow(name = "info", at = at, rows = listOf("info" to text), hover = hover, onLeft = { pointer = null }, onPointerMoved = { pointer = it })
        }
    }
}
