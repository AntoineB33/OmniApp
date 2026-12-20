package org.example.project.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * A vertical scrollbar for a [LazyListState], drawn in common code: Compose's own `VerticalScrollbar` has no
 * Android actual. Hidden while everything fits. Drag the thumb to scroll; press the track to page towards the press.
 *
 * User rule 2026-11-12: **the content's height is the sum of its rows' heights** ([RowHeights]) — it changes when a row
 * expands, collapses or is resized, or the list changes, never because the list scrolled. A lazy list lays out only the
 * rows on screen, so each row's height is remembered as it is shown and a row never shown yet is counted at the average
 * of those known; the sum is exact once every row has been on screen. (It was the visible rows' average times the count:
 * a calendar of 500 dp among titles of 24 dp made the thumb grow and shrink as the calendar came and went.)
 */
@Composable
internal fun ListScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    /**
     * User rule 2026-11-13, a list with no end (the integers): the rows the thumb counts at least — it is sized *"as if
     * it stopped at"* there, then shrinks as the user scrolls further ([openEndRows]). Null: every row of the list.
     */
    openEnd: Int? = null,
) {
    val heights = remember(state) { RowHeights() }
    val metrics by remember(state, openEnd) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
            if (visible.isEmpty() || viewport <= 0f) return@derivedStateOf null
            heights.learn(info.totalItemsCount, visible.map { Triple(it.index, it.key, it.size) })
            val spacing = info.mainAxisItemSpacing.toFloat()
            val counted = openEndRows(openEnd, visible.first().index, visible.last().index, info.totalItemsCount)
            val content = heights.total(counted) + spacing * (counted - 1).coerceAtLeast(0) +
                info.beforeContentPadding + info.afterContentPadding
            if (content <= viewport + 0.5f) return@derivedStateOf null
            val first = state.firstVisibleItemIndex
            val scrolled = heights.total(first) + spacing * first + state.firstVisibleItemScrollOffset
            ScrollMetrics(viewport = viewport, content = content, scrolled = scrolled.coerceIn(0f, content - viewport))
        }
    }
    val m = metrics ?: return
    val scope = rememberCoroutineScope()
    ScrollbarTrack(
        m,
        modifier,
        key = state,
        page = { delta -> scope.launch { state.animateScrollBy(delta) } },
        drag = { delta -> state.dispatchRawDelta(delta) },
    )
}

/**
 * How many rows the thumb of a list counts ([ListScrollbar]): all [total] of them; or, for a list with no end, the
 * [openEnd] rows that mean something, and past them as far as the user has scrolled ([lastShown], an index) **and one
 * screen of rows more** ([firstShown]..[lastShown]). Anomaly 2026-11-14 (*"Parent distance, I don't see the scrollbar
 * cursor"*): counted up to the last row shown alone, a list whose meaningful rows fit on screen — a highest parent
 * distance of 2 in a list eight rows tall — was as long as its viewport, so it had no thumb, though it scrolls without
 * end. There is always a screen more below, and the thumb says so: half the track at most, shrinking as the list goes on.
 */
internal fun openEndRows(openEnd: Int?, firstShown: Int, lastShown: Int, total: Int): Int =
    if (openEnd == null) total else maxOf(openEnd, lastShown + 1 + (lastShown - firstShown + 1)).coerceAtMost(total)

/**
 * **The one way a plain column scrolls** ([ScrollState]): `verticalScroll` with the scrollbar the Search window's list
 * has ([ListScrollbar]) — the same width, colour and thumb ([thumbOf]), read off the exact content height the column
 * measured (`maxValue` past the viewport), hidden while everything fits. Drag the thumb to scroll; press the track to
 * page towards the press.
 *
 * Anomaly 2026-11-14 (*"in the down arrow of the default search window, there is no vertical scrollbar, even though it
 * is supposed to be using the same code as the default Search window"*): every column scrolled by a bare
 * `verticalScroll` — the ▾ tree's columns, the menus, every window's body — and showed no bar; only the lazy lists had
 * one. Drawn as a modifier, not a sibling composable: a menu measures its entries' INTRINSIC width, which a
 * `BoxWithConstraints` cannot answer, and the bar needs no room of its own (it is drawn over the column's right edge,
 * where its padding is). `OneScrollbarTest` fails on a `verticalScroll(` anywhere else.
 */
internal fun Modifier.verticalScrollWithBar(state: ScrollState, enabled: Boolean = true): Modifier = composed {
    val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = SCROLLBAR_ALPHA)
    val scope = rememberCoroutineScope()
    this
        .pointerInput(state) {
            awaitEachGesture {
                // Initial pass: a press on the bar is the bar's, never the row drawn under it.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (state.maxValue <= 0 || down.position.x < size.width - SCROLLBAR_WIDTH.toPx()) return@awaitEachGesture
                val track = size.height.toFloat()
                val m = ScrollMetrics(viewport = track, content = track + state.maxValue, scrolled = state.value.toFloat())
                val thumb = thumbOf(m, track, SCROLLBAR_MIN_THUMB.toPx())
                down.consume()
                if (down.position.y < thumb.top || down.position.y > thumb.top + thumb.size) {
                    val delta = track * if (down.position.y < thumb.top) -1f else 1f
                    scope.launch { state.animateScrollBy(delta) }
                }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) { change.consume(); break }
                    val dy = change.position.y - change.previousPosition.y
                    if (dy != 0f) state.dispatchRawDelta(dy * thumb.contentPerThumbPx)
                    change.consume()
                }
            }
        }
        .drawWithContent {
            drawContent()
            if (state.maxValue <= 0) return@drawWithContent
            val track = size.height
            val m = ScrollMetrics(viewport = track, content = track + state.maxValue, scrolled = state.value.toFloat())
            val thumb = thumbOf(m, track, SCROLLBAR_MIN_THUMB.toPx())
            val width = SCROLLBAR_WIDTH.toPx()
            drawRoundRect(
                color = color,
                topLeft = Offset(size.width - width, thumb.top),
                size = Size(width, thumb.size),
                cornerRadius = CornerRadius(SCROLLBAR_CORNER.toPx()),
            )
        }
        // docs/general/window_row.md: the bar shown, said for a check of the drawn scene ([GeneralMdMarks]).
        .then(if (state.maxValue > 0) Modifier.semantics { this[GeneralMdMarks.Scrollbar] = Unit } else Modifier)
        .verticalScroll(state, enabled)
}

private val SCROLLBAR_WIDTH = 10.dp

/** The room a scrolling list leaves at its right for its bar, so the bar covers no row ([ListScrollbar]'s list's). */
internal val SCROLLBAR_ROOM = 12.dp
private val SCROLLBAR_MIN_THUMB = 24.dp
private val SCROLLBAR_CORNER = 5.dp
private const val SCROLLBAR_ALPHA = 0.45f

/** Where the thumb of a [trackPx]-tall bar stands and how tall it is, for both scrollbars. */
private class Thumb(val top: Float, val size: Float, val contentPerThumbPx: Float)

private fun thumbOf(m: ScrollMetrics, trackPx: Float, minThumbPx: Float): Thumb {
    val size = (trackPx * m.viewport / m.content).coerceIn(minOf(minThumbPx, trackPx), trackPx)
    val travel = trackPx - size
    val top = if (travel <= 0f) 0f else travel * m.scrolled / (m.content - m.viewport)
    // One pixel of thumb travel moves this many pixels of content.
    val perPx = if (travel <= 0f) 0f else (m.content - m.viewport) / travel
    return Thumb(top, size, perPx)
}

/** The track and the thumb both scrollbars draw: a press pages towards it ([page]), the thumb drags ([drag]). */
@Composable
private fun ScrollbarTrack(
    m: ScrollMetrics,
    modifier: Modifier,
    key: Any,
    page: (Float) -> Unit,
    drag: (Float) -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxHeight().width(SCROLLBAR_WIDTH).semantics { this[GeneralMdMarks.Scrollbar] = Unit }) {
        val trackPx = constraints.maxHeight.toFloat()
        val thumb = thumbOf(m, trackPx, with(density) { SCROLLBAR_MIN_THUMB.toPx() })
        val thumbPx = thumb.size
        val thumbTopPx = thumb.top
        val contentPerThumbPx = thumb.contentPerThumbPx

        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .pointerInput(key, thumbTopPx, thumbPx) {
                    detectTapGestures { press ->
                        val delta = m.viewport * if (press.y < thumbTopPx) -1f else 1f
                        if (press.y < thumbTopPx || press.y > thumbTopPx + thumbPx) page(delta)
                    }
                },
        )
        Box(
            Modifier
                .offset { IntOffset(0, thumbTopPx.toInt()) }
                .fillMaxWidth()
                .height(with(density) { thumbPx.toDp() })
                .background(
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = SCROLLBAR_ALPHA),
                    RoundedCornerShape(SCROLLBAR_CORNER),
                )
                .pointerInput(key, contentPerThumbPx) {
                    detectVerticalDragGestures { change, dragAmount ->
                        change.consume()
                        drag(dragAmount * contentPerThumbPx)
                    }
                },
        )
    }
}

private class ScrollMetrics(val viewport: Float, val content: Float, val scrolled: Float)

/**
 * **The rows' heights a lazy list has shown** ([ListScrollbar]): each row's by its key, and which key stands at each
 * index. A row seen keeps its height until it is seen again; one never seen counts at the average of those known.
 *
 * When the count changes, what changed is taken to be among the rows last on screen — a row expanded, collapsed, added
 * or taken off where the user is looking — so the rows before them keep their index and the rows after them move by the
 * difference. A list replaced (another search) is learnt again as it is shown.
 */
internal class RowHeights {
    private var keys: MutableList<Any?> = ArrayList()
    private val sizes = HashMap<Any, Int>()
    private var count = -1
    private var firstShown = 0
    private var lastShown = -1

    /** What the list lays out now: its [total] count, and each row on screen as (index, key, height). */
    fun learn(total: Int, shown: List<Triple<Int, Any, Int>>) {
        if (count >= 0 && total != count) {
            val delta = total - count
            val moved = MutableList<Any?>(total) { null }
            for (i in 0 until minOf(firstShown, total, keys.size)) moved[i] = keys[i]
            for (i in (lastShown + 1) until minOf(count, keys.size)) {
                val j = i + delta
                if (j in 0 until total) moved[j] = keys[i]
            }
            keys = moved
        }
        while (keys.size < total) keys.add(null)
        while (keys.size > total) keys.removeAt(keys.size - 1)
        for ((index, key, size) in shown) {
            if (index in 0 until total) keys[index] = key
            sizes[key] = size
        }
        count = total
        if (shown.isNotEmpty()) {
            firstShown = shown.minOf { it.first }
            lastShown = shown.maxOf { it.first }
        }
    }

    /** The heights of the rows before [end], summed: those known as shown, the others at their average. */
    fun total(end: Int): Float {
        var known = 0L
        var knownCount = 0
        for (key in keys) {
            val size = key?.let { sizes[it] } ?: continue
            known += size
            knownCount++
        }
        val average = if (knownCount == 0) 0f else known.toFloat() / knownCount
        var sum = 0f
        for (i in 0 until minOf(end, keys.size)) sum += keys[i]?.let { sizes[it] }?.toFloat() ?: average
        return sum
    }
}
