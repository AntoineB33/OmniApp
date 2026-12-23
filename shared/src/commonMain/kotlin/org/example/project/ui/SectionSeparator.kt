package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** How thick a section separator's grab strip is; the drawn line is 1 dp at its centre. */
val SECTION_SEPARATOR_THICKNESS: Dp = 9.dp

/**
 * The line between two sections of a window that the user drags to share the room between them: a 1 dp line in
 * a [SECTION_SEPARATOR_THICKNESS] grab strip, under the plain OS resize double arrow.
 *
 * [vertical] is a line running top to bottom (two sections side by side), dragged sideways; otherwise the line
 * runs left to right and is dragged up and down. [onDrag] receives the movement along the drag axis in pixels;
 * the caller turns it into its own split. The drag is consumed, so it never also scrolls what is under it.
 * [onDragEnd] is called once the button is released (or the drag cancelled): the moment to tell the split to the
 * rest of the app. Anomaly 2026-10-21 (*"the lines move slower than the mouse"*): telling it at every step
 * recomposed the whole window per pixel (~100 ms a step on a real account) and the line trailed the pointer —
 * a split is applied at layout ([sectionWidth], [SectionsLayout]), and told at the end.
 */
@Composable
fun SectionSeparator(
    vertical: Boolean,
    onDrag: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onDragEnd: () -> Unit = {},
    onDragStart: () -> Unit = {},
    /** False: a line nothing can move (a pop-up whose lists are both whole): drawn, under the plain pointer. */
    movable: Boolean = true,
) {
    val latestDrag by rememberUpdatedState(onDrag)
    val latestStart by rememberUpdatedState(onDragStart)
    val latestEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = modifier
            .then(
                if (vertical) Modifier.fillMaxHeight().width(SECTION_SEPARATOR_THICKNESS)
                else Modifier.fillMaxWidth().height(SECTION_SEPARATOR_THICKNESS),
            )
            .then(
                if (!movable) Modifier
                else Modifier
                    .pointerHoverIcon(if (vertical) horizontalResizePointerIcon() else verticalResizePointerIcon())
                    .pointerInput(vertical) {
                        detectDragGestures(
                            onDragStart = { latestStart() }, onDragEnd = { latestEnd() }, onDragCancel = { latestEnd() },
                        ) { change, delta ->
                            change.consume()
                            latestDrag(if (vertical) delta.x else delta.y)
                        }
                    },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(if (vertical) Modifier.fillMaxHeight().width(1.dp) else Modifier.fillMaxWidth().height(1.dp))
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
    }
}

/** How wide the square of a [SectionJoint] is: the crossing of the two strips, a little larger to be found. */
val SECTION_JOINT_SIZE: Dp = 17.dp

/**
 * The joint where a vertical [SectionSeparator] meets a horizontal one: a [SECTION_JOINT_SIZE] square, centred on
 * the crossing and laid over both strips, under the four-way arrow. Dragging it moves both lines at once —
 * [onDrag] receives the movement on both axes in pixels, x for the vertical line and y for the horizontal one.
 */
@Composable
fun SectionJoint(onDrag: (Offset) -> Unit, modifier: Modifier = Modifier, onDragEnd: () -> Unit = {}, onDragStart: () -> Unit = {}) {
    val latestDrag by rememberUpdatedState(onDrag)
    val latestStart by rememberUpdatedState(onDragStart)
    val latestEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier = modifier
            .size(SECTION_JOINT_SIZE)
            .pointerHoverIcon(jointResizePointerIcon())
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { latestStart() }, onDragEnd = { latestEnd() }, onDragCancel = { latestEnd() },
                ) { change, delta ->
                    change.consume()
                    latestDrag(delta)
                }
            },
    )
}

/**
 * The first section's share of a split after a drag of [deltaPx] along a [totalPx]-long axis (the separator's own
 * thickness taken off), kept so neither section shrinks below [minPx]. A split too small for two minimums is
 * left where it was.
 */
fun draggedSplit(fraction: Float, deltaPx: Float, totalPx: Float, minPx: Float): Float {
    if (totalPx <= 2 * minPx) return fraction
    val lo = minPx / totalPx
    return (fraction + deltaPx / totalPx).coerceIn(lo, 1f - lo)
}

/**
 * A section [width] wide, the width READ AT LAYOUT: a dragged line changes it without recomposing the window
 * (see [SectionSeparator]). Kept within what the parent offers.
 */
fun Modifier.sectionWidth(width: () -> Dp): Modifier = layout { measurable, constraints ->
    val w = width().roundToPx().coerceIn(constraints.minWidth, constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
    layout(w, placeable.height) { placeable.place(0, 0) }
}

/** What stands where in a [SectionsLayout]: each a child carrying its place as its `layoutId`. */
internal enum class SectionPlace { Left, VerticalLine, TopRight, HorizontalLine, BottomRight, Joint }

/** How a window shows one of its three sections: taken off it, folded to its head, or open. */
internal enum class SectionShown { Removed, Folded, Open }

/** Where a [SectionsLayout] put its two lines, and the room they share out, in pixels: what a drag of a line starts from. */
internal data class SectionsPlaced(
    val width: Int,
    val height: Int,
    /** Where the vertical line starts: the width of the left section. */
    val leftWidth: Int,
    /** Where the horizontal line starts, from the top. */
    val topRightHeight: Int,
    /** Whether a drag of the horizontal line can move it: not where a pop-up shows both its lists whole. */
    val lineMoves: Boolean,
)

/**
 * **The three sections of a window** (docs/general/window_row.md § *window attributes*): one on its left side, two on its right one above
 * the other, and the lines between those it shows. The two shares are READ AT LAYOUT: a dragged line lays the window out
 * again, it recomposes nothing ([SectionSeparator]).
 *
 * A window ([fitted] false) gives them all its height: [leftShare] of its width to the left section, [topRightShare] of its
 * height to the top right one, a folded section as large as its head, the room of a folded or removed one going to its
 * neighbour.
 *
 * A pop-up ([fitted]): *"The pop-up window must never be bigger than its list"* (§ *Pop-up windows*). It is as tall as the
 * taller of its two sides, each as tall as its rows, at most the height it is given. Its horizontal line stands at its
 * share, but never where one list is cut while the other has room to spare.
 */
@Composable
internal fun SectionsLayout(
    fitted: Boolean,
    left: SectionShown,
    topRight: SectionShown,
    bottomRight: SectionShown,
    leftShare: () -> Float,
    topRightShare: () -> Float,
    onPlaced: (SectionsPlaced) -> Unit,
    modifier: Modifier = Modifier,
    /** Each section and line, its place its `Modifier.layoutId` ([SectionPlace]). */
    content: @Composable () -> Unit,
) {
    // How tall a pop-up's bottom right list was when it was last seen whole: a list is measured once a pass, and the top
    // right one, measured before it, takes what this one leaves ([topRightCap]). Null: cut the last time.
    var bottomWhole by remember { mutableStateOf<Int?>(null) }
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        fun at(place: SectionPlace) = measurables.firstOrNull { it.layoutId == place }
        val line = SECTION_SEPARATOR_THICKNESS.roundToPx()
        val width = constraints.maxWidth
        val most = constraints.maxHeight
        val fits = fitted || !constraints.hasBoundedHeight
        val rightShown = topRight != SectionShown.Removed || bottomRight != SectionShown.Removed
        /** [w] wide and, in a window, [h] tall; in a pop-up as tall as it is, at most [h]. */
        fun room(w: Int, h: Int) = Constraints(minWidth = w, maxWidth = w, minHeight = if (fits) 0 else h, maxHeight = h)

        val leftPlaced = at(SectionPlace.Left)?.let { section ->
            val between = (width - line).coerceAtLeast(0)
            when {
                left == SectionShown.Folded -> section.measure(room(0, most).copy(maxWidth = width))
                rightShown -> section.measure(room((leftShare() * between).roundToInt().coerceIn(0, between), most))
                else -> section.measure(room(width, most))
            }
        }
        val leftWidth = leftPlaced?.width ?: 0
        val rightAt = leftWidth + if (at(SectionPlace.VerticalLine) != null) line else 0
        val rightWidth = (width - rightAt).coerceAtLeast(0)
        val across = Constraints(minWidth = rightWidth, maxWidth = rightWidth, minHeight = 0, maxHeight = most)

        val horizontal = at(SectionPlace.HorizontalLine)?.measure(across)
        val lineHeight = horizontal?.height ?: 0
        /** What the two right sections share. */
        val shared = if (most == Constraints.Infinity) most else (most - lineHeight).coerceAtLeast(0)
        val bothOpen = topRight == SectionShown.Open && bottomRight == SectionShown.Open
        val top: Placeable?
        val bottom: Placeable?
        val height: Int
        val lineAt: Int
        var lineMoves = true
        if (fits) {
            // A folded one first: its head, which the other leaves room for.
            val folded = if (topRight == SectionShown.Open && bottomRight == SectionShown.Folded) at(SectionPlace.BottomRight)?.measure(across) else null
            val topCap = when {
                shared == Constraints.Infinity -> shared
                bothOpen -> topRightCap(shared, topRightShare(), bottomWhole)
                else -> (shared - (folded?.height ?: 0)).coerceAtLeast(0)
            }
            top = at(SectionPlace.TopRight)?.measure(across.copy(maxHeight = topCap))
            val bottomCap = if (shared == Constraints.Infinity) shared else (shared - (top?.height ?: 0)).coerceAtLeast(0)
            bottom = folded ?: at(SectionPlace.BottomRight)?.measure(across.copy(maxHeight = bottomCap))
            if (bothOpen) {
                val whole = bottom?.height?.takeIf { it < bottomCap }
                if (whole != bottomWhole) bottomWhole = whole
            }
            val rightHeight = (top?.height ?: 0) + lineHeight + (bottom?.height ?: 0)
            height = constraints.constrainHeight(maxOf(leftPlaced?.height ?: 0, rightHeight))
            val between = (height - lineHeight).coerceAtLeast(0)
            val highest = top?.height ?: 0
            val lowest = (between - (bottom?.height ?: 0)).coerceAtLeast(highest)
            // Both whole and nothing to spare beside the left section's list: the line stands between them, wherever it is dragged.
            lineMoves = !bothOpen || lowest > highest || highest >= topCap || bottomWhole == null
            lineAt = when {
                topRight != SectionShown.Open || bottomRight == SectionShown.Removed -> highest
                bottomRight == SectionShown.Folded -> lowest
                else -> (topRightShare() * between).roundToInt().coerceIn(highest, lowest)
            }
        } else {
            height = most
            val topMeasurable = at(SectionPlace.TopRight)
            val bottomMeasurable = at(SectionPlace.BottomRight)
            // A folded section is as tall as its head while the other one stands; else it has the room to itself.
            val topAlone = bottomRight == SectionShown.Removed
            val bottomAlone = topRight == SectionShown.Removed
            val topFirst = when {
                topMeasurable == null || topAlone -> null
                topRight == SectionShown.Folded -> topMeasurable.measure(across.copy(maxHeight = shared))
                bothOpen -> {
                    val between = (most - line).coerceAtLeast(0)
                    topMeasurable.measure(room(rightWidth, (topRightShare() * between).roundToInt().coerceIn(0, between)))
                }
                else -> null
            }
            val bottomFirst =
                if (bottomMeasurable == null || bottomAlone || bottomRight != SectionShown.Folded) null
                else bottomMeasurable.measure(across.copy(maxHeight = (shared - (topFirst?.height ?: 0)).coerceAtLeast(0)))
            top = topFirst ?: topMeasurable?.measure(room(rightWidth, (shared - (bottomFirst?.height ?: 0)).coerceAtLeast(0)))
            bottom = bottomFirst ?: bottomMeasurable?.measure(room(rightWidth, (shared - (top?.height ?: 0)).coerceAtLeast(0)))
            lineAt = top?.height ?: 0
        }
        val vertical = at(SectionPlace.VerticalLine)?.measure(Constraints.fixed(line, height))
        val joint = at(SectionPlace.Joint)?.measure(Constraints())
        onPlaced(SectionsPlaced(width, height, leftWidth, lineAt, lineMoves))
        layout(width, height) {
            leftPlaced?.place(0, 0)
            vertical?.place(leftWidth, 0)
            top?.place(rightAt, 0)
            horizontal?.place(rightAt, lineAt)
            bottom?.place(rightAt, lineAt + lineHeight)
            // Where the two lines cross, over both.
            joint?.place(leftWidth + (line - joint.width) / 2, lineAt + (lineHeight - joint.height) / 2)
        }
    }
}

/**
 * How tall the top right list of a pop-up may be, of the [shared] height the two right ones have: its [share] of it, or all
 * that the bottom right one leaves where that one is whole and needs less ([bottomWhole], its height). One pixel stays
 * between the two, so that the bottom right list growing is seen: it fills its room and is no longer whole.
 */
internal fun topRightCap(shared: Int, share: Float, bottomWhole: Int?): Int {
    val own = (share * shared).roundToInt().coerceIn(0, shared)
    return if (bottomWhole == null) own else maxOf(own, shared - bottomWhole - 1).coerceIn(0, shared)
}
