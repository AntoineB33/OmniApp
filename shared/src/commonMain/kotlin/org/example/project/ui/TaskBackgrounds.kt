package org.example.project.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * `docs/scheduler/calendar_requirements.md` § *Colors*: *"Everything that must appear over a background that has the color of a
 * task must get the color that is the best possible color to be readable over this background."* **The blocks of a day column as
 * the background of what the column draws over them** — the now line, the user's actions, the names of the periods, the breaks:
 * each stretch of it over a block is in the ink of that block ([TaskPalette.foreground]), and the rest keeps its own colour
 * ([overBlocks], [inkedOver]). What a block draws in itself takes its ink already ([PanelDecor]), what has a background of its own (a reminder, a
 * ring) is not over the block's, and the blue and the orange of an outline are what it says, whatever it stands on.
 */
internal class TaskBackgrounds(val pieces: List<Piece>) {

    /** One [slice] of a block, in the ink of its task's colour — none: its task has none — less what of [above] is drawn over it. */
    class Piece(val slice: PanelSlice, val ink: Color?, val above: List<PanelSlice>) {
        fun isAtLeft(hour: Float): Boolean = slice.atLeft(hour) && above.none { it.atLeft(hour) }

        private fun PanelSlice.atLeft(hour: Float) = xFraction <= 1e-4f && topHour <= hour && hour < bottomHour
    }

    /** Whether no block has a colour: everything keeps its own. */
    val isEmpty: Boolean = pieces.all { it.ink == null }

    /** The pieces met by a stretch of the column. */
    fun between(topHour: Float, bottomHour: Float): List<Piece> = pieces.filter { it.slice.topHour < bottomHour && it.slice.bottomHour > topHour }

    companion object {
        val None = TaskBackgrounds(emptyList())

        /** The [blocks] as [layout] draws them, each in its task's colour ([colorOf]). */
        fun of(blocks: List<PlacedRecord>, layout: Map<String, List<PanelSlice>>, colorOf: (PlacedRecord) -> Color?): TaskBackgrounds {
            val above = piecesAbove(blocks, layout)
            return TaskBackgrounds(
                blocks.flatMap { block ->
                    val key = calendarBlockKey(block)
                    val ink = colorOf(block)?.let(TaskPalette::foreground)
                    (layout[key] ?: listOf(PanelSlice(block.startHour, block.endHour, xFraction = 0f, widthFraction = 1f)))
                        .map { slice -> Piece(slice, ink, above[key].orEmpty().filter { it.over(slice) }) }
                },
            )
        }
    }
}

/**
 * Draws [draw] over [backgrounds]: given the ink of each block where one is under it, and null — its own colour — where none is.
 * The node is [topPx] and [leftPx] into a column [columnPx] wide, an hour of it [hourPx] high, and draws [heightPx] of it.
 */
internal fun DrawScope.overBlocks(
    backgrounds: TaskBackgrounds, hourPx: Float, columnPx: Float, topPx: Float, heightPx: Float, leftPx: Float = 0f, draw: DrawScope.(Color?) -> Unit,
) {
    val under = if (backgrounds.isEmpty || hourPx <= 0f) emptyList() else backgrounds.between(topPx / hourPx, (topPx + heightPx) / hourPx)
    if (under.isEmpty()) return draw(null)
    // A block is drawn a dp inside its share of the width.
    val inset = 1.dp.toPx()
    fun rect(s: PanelSlice) =
        Rect(columnPx * s.xFraction + inset - leftPx, hourPx * s.topHour - topPx, columnPx * (s.xFraction + s.widthFraction) - inset - leftPx, hourPx * s.bottomHour - topPx)
    fun path(slices: List<PanelSlice>) = Path().apply { slices.forEach { addRect(rect(it)) } }
    clipPath(path(under.map { it.slice }), ClipOp.Difference) { draw(null) }
    for (piece in under) {
        val at = rect(piece.slice)
        clipRect(at.left, at.top, at.right, at.bottom) {
            if (piece.above.isEmpty()) draw(piece.ink) else clipPath(path(piece.above), ClipOp.Difference) { draw(piece.ink) }
        }
    }
}

/** What this node draws, over the blocks it stands on ([overBlocks]): [top] hours into its column, [columnWidth] wide (the node's own width when null), [left] into it. */
internal fun Modifier.inkedOver(backgrounds: TaskBackgrounds, hourHeight: Dp, top: Float, left: Dp = 0.dp, columnWidth: Dp? = null): Modifier =
    if (backgrounds.isEmpty) this
    else drawWithContent {
        val content = this
        overBlocks(
            backgrounds, hourPx = hourHeight.toPx(), columnPx = columnWidth?.toPx() ?: size.width,
            topPx = hourHeight.toPx() * top, heightPx = size.height, leftPx = left.toPx(),
        ) { ink ->
            if (ink == null) content.drawContent()
            else drawIntoCanvas { canvas ->
                canvas.saveLayer(size.toRect(), Paint().apply { colorFilter = ColorFilter.tint(ink) })
                content.drawContent()
                canvas.restore()
            }
        }
    }
