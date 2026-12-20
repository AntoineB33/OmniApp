package org.example.project.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow

/**
 * `docs/general/window_row.md` § *caller*: *"In the case of the caller being a mathematical point (right-click) …"* — **the last
 * press in a window, and whether it was a right one**, for a menu drawn inside its window ([InWindowMenu]): opened just
 * after a right press, it is that right-click's menu and stands on its point ([pointFit]). The desktop's menu windows
 * read the same off AWT (`RightPresses`); a scene, a phone and a browser have no AWT, and every menu there was taken for
 * a caller's pop-up. Heard by [recordsPresses] on the windows' roots, never consumed.
 */
object InWindowPresses {
    private var right: Offset? = null
    private var at: kotlin.time.TimeSource.Monotonic.ValueTimeMark? = null

    internal fun heard(position: Offset, secondary: Boolean) {
        right = if (secondary) position else null
        at = kotlin.time.TimeSource.Monotonic.markNow()
    }

    /** Where the right press was, in the window's pixels, if the last press was a right one a moment ago; else null. */
    internal fun justRight(): Offset? {
        val p = right ?: return null
        val t = at ?: return null
        return p.takeIf { t.elapsedNow().inWholeMilliseconds < RIGHT_PRESS_OPENS_WITHIN_MS }
    }

    /** As the desktop's: a right-click's menu opens a frame or two after the press, a hover's pop-up long after. */
    private const val RIGHT_PRESS_OPENS_WITHIN_MS = 750L
}

/** A window's root: every press in it is heard by [InWindowPresses], in the window's pixels. */
internal fun Modifier.recordsPresses(): Modifier = composed {
    val origin = androidx.compose.runtime.remember { arrayOf(Offset.Zero) }
    onGloballyPositioned { origin[0] = it.positionInWindow() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) {
                    event.changes.firstOrNull()?.let { InWindowPresses.heard(origin[0] + it.position, event.buttons.isSecondaryPressed) }
                }
            }
        }
    }
}

/** [recordsPresses] for code outside this package (the app's root, `App`). */
fun recordsPressesModifier(): Modifier = Modifier.recordsPresses()
