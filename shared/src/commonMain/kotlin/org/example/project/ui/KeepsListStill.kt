package org.example.project.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.relocation.BringIntoViewModifierNode
import androidx.compose.ui.relocation.bringIntoView

/**
 * Before a `focusable()`: its taking the keyboard scrolls no list around it. A focused node asks to be brought into view,
 * so a press on one taller than its list moved it under the pointer (user 2026-12-31). What stands inside it (a field
 * typed in) is brought into view as anywhere.
 */
internal fun Modifier.focusKeepsListStill(): Modifier = this then FocusKeepsListStillElement

private object FocusKeepsListStillElement : ModifierNodeElement<FocusKeepsListStillNode>() {
    override fun create() = FocusKeepsListStillNode()
    override fun update(node: FocusKeepsListStillNode) = Unit
    override fun hashCode(): Int = 1
    override fun equals(other: Any?): Boolean = other === this
}

private class FocusKeepsListStillNode : Modifier.Node(), BringIntoViewModifierNode {
    override suspend fun bringIntoView(childCoordinates: LayoutCoordinates, boundsProvider: () -> Rect?) {
        if (!isAttached) return
        val own = requireLayoutCoordinates()
        // Asked by the node itself, as a whole: from a node of its own size, at its own place.
        if (childCoordinates.isAttached && childCoordinates.size == own.size && own.localPositionOf(childCoordinates) == androidx.compose.ui.geometry.Offset.Zero) return
        bringIntoView {
            val bounds = boundsProvider()
            if (bounds == null || !childCoordinates.isAttached || !own.isAttached) null
            else bounds.translate(own.localPositionOf(childCoordinates))
        }
    }
}

/**
 * **The least scroll that shows the row at [index] of [keys]**, this list's rows after its [before] first items: none while it
 * is in view, else to the nearer edge — [above] px under the list's top, where the title of what it hangs from is kept over
 * it ([pinnedListRow]) — its top first where it is taller than the list.
 *
 * [clicked]: it was seen, under the pointer. One taller than the list stays there, no scroll shows it whole (user 2026-12-31);
 * of one that holds the rows it opens, its own [line] high, that line alone is shown, whatever its children stand past.
 */
internal suspend fun LazyListState.showRow(keys: List<String>, index: Int, before: Int, above: Int, clicked: Boolean, line: Int?) {
    val key = keys.getOrNull(index) ?: return
    // Rows that came or went since the last layout: where they stand is known a frame later.
    val laidOut = layoutInfo.totalItemsCount == before + keys.size &&
        layoutInfo.visibleItemsInfo.all { it.index < before || keys.getOrNull(it.index - before) == it.key }
    if (!laidOut) withFrameNanos { }
    fun row() = layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
    val bottom = layoutInfo.viewportEndOffset
    val seen = row()
    if (seen == null) {
        val fromAbove = before + index < (layoutInfo.visibleItemsInfo.firstOrNull()?.index ?: 0)
        scrollToItem(before + index, -above)
        // From below it comes in at the bottom edge, as a step down brings it: read where it landed, the list may end there.
        if (!fromAbove) row()?.let { scrollBy((it.offset + it.size - bottom).coerceAtMost(0).toFloat()) }
        return
    }
    val top = layoutInfo.viewportStartOffset + above
    if (clicked && seen.size > bottom - top) return
    val shown = if (clicked && line != null) minOf(line, seen.size) else seen.size
    val by = if (seen.offset < top) seen.offset - top else minOf(seen.offset - top, seen.offset + shown - bottom).coerceAtLeast(0)
    if (by != 0) animateScrollBy(by.toFloat())
}
