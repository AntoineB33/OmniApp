package org.example.project.ui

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
