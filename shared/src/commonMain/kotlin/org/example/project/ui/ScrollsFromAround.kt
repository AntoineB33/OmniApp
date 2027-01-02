package org.example.project.ui

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection

/**
 * **What is around a list scrolls it as its rows do**, by the wheel, a touchpad or a finger's swipe: a section's head, bar,
 * margins and scrollbar (user rule 2026-11-12), the title kept over its rows, the space beside a tree's cells. What is
 * inside takes the turn or the swipe first — the list itself, a calendar in one of its rows — so nothing scrolls twice.
 *
 * Never a plain `scrollable` of the list's own state around the list ([ScrollFromAround]). `ScrollsFromAroundTest`.
 */
@Composable
internal fun Modifier.scrollsFromAround(list: ScrollableState, orientation: Orientation = Orientation.Vertical): Modifier =
    scrollsFromAround(remember(list) { ScrollFromAround { list } }, orientation)

@Composable
internal fun Modifier.scrollsFromAround(around: ScrollFromAround, orientation: Orientation = Orientation.Vertical): Modifier =
    scrollable(
        around,
        orientation,
        overscrollEffect = null,
        // The direction a scrolled column or row passes itself.
        reverseDirection = ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, orientation, reverseScrolling = false),
        bringIntoViewSpec = BringsNothingIntoView,
    )

/**
 * The scroll of [list] — the one there is as the hand moves, null for none — seen from around it. It is the list's own in
 * everything but one: it never says that it is under way. A scroller told so takes the press that catches it still moving, and
 * with two of them on one state each stopped the other: the finger that caught the list dragged nothing (anomaly
 * 2027-01-02: in the task tree, every swipe made before the one before had ended was lost).
 */
internal class ScrollFromAround(private val list: () -> ScrollableState?) : ScrollableState {
    override val isScrollInProgress: Boolean get() = false
    override val canScrollForward: Boolean get() = list()?.canScrollForward == true
    override val canScrollBackward: Boolean get() = list()?.canScrollBackward == true
    override fun dispatchRawDelta(delta: Float): Float = list()?.dispatchRawDelta(delta) ?: 0f
    override suspend fun scroll(scrollPriority: MutatePriority, block: suspend ScrollScope.() -> Unit) {
        list()?.scroll(scrollPriority, block)
    }
}

/** A field that takes the keyboard is brought into view by its list alone: done twice, it went past. */
private object BringsNothingIntoView : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}
