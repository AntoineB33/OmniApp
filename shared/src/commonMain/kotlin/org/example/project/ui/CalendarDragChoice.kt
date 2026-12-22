package org.example.project.ui

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * `docs/scheduler/calendar_requirements.md` § *drag in the calendar* (user 2026-12-20): **what a press on the calendar
 * could take hold of, and whether that is ambiguous.**
 *
 * *"When the user wants to move an element interval bound, the user can drag the element interval bound. If the user
 * wants to move the whole element interval, they can left-click the block and drag it while keeping the mouse click
 * pressed. But if there is an ambiguity on what to resize or move, a pop-up window P opens … The drag is not cancelled, as
 * it is done with the default option checked in P."*
 *
 * Pure: the day column hands it what it draws at the press ([DragTarget], [DragSide]) in its own pixels, and it answers
 * with every edit the press could mean ([dragEditsAt]) and what to do about them ([chooseDrag]). The edits of P are
 * grouped and sorted here too ([dragEditGroups]), and the edits a checked one brings with it are here ([withImplied]),
 * so the column and P cannot read one press two ways.
 */
enum class DragEditKind(val label: String, val bound: Boolean) {
    Top("drag the top", true),
    Bottom("drag the bottom", true),
    Left("drag the left", true),
    Right("drag the right", true),
    Block("drag the block", false),
}

/** A rectangle of the column, in its pixels. */
data class DragRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    /** How far the point is from the rectangle: 0 inside. */
    fun distanceTo(x: Float, y: Float): Float = hypot(max(0f, max(left - x, x - right)), max(0f, max(top - y, y - bottom)))
}

/**
 * **One interval of an element the column draws, as the hand can hold it**: a task panel (its slices, side by side
 * where it shares the width), a period box, the Sleep band. [records] is what moves when it is held — the one record,
 * or every period a box stands for. [rects] are its drawn pieces from top to bottom: the TOP grab strip is on the first,
 * the BOTTOM one on the last, both [edgePx] tall inwards (the strips the cursor already promises, `RESIZE_EDGE_DP`).
 */
data class DragTarget(
    /** Which drawn interval this is ([calendarDragKey] of its first record). */
    val key: String,
    val records: List<PlacedRecord>,
    val rects: List<DragRect>,
    val edgePx: Float,
    /** A task panel — the column's topmost interactive layer — rather than a period box under the panels. */
    val taskPanel: Boolean,
    /** Its top and bottom can be dragged (a screen break lasts what its name says). */
    val resizable: Boolean = true,
    /** Where another panel is drawn above it (`calendar_requirements.md` § *width sharing*): a press there is that one's. */
    val covered: List<DragRect> = emptyList(),
    /** How high it is drawn: above every one with a smaller [z]. */
    val z: Int = 0,
) {
    val record: PlacedRecord get() = records.first()

    internal fun hiddenAt(x: Float, y: Float): Boolean = covered.any { it.contains(x, y) }
}

/**
 * **A boundary between two panels sharing the column's width** (a [WeightHandle]): its LEFT half takes the left panel's
 * RIGHT side, its right half the right panel's LEFT side ([weightHandleEdge]). The two are one line: moving one moves the
 * other, which is what [withImplied] says of them.
 */
data class DragSide(
    val handle: WeightHandle,
    val leftKey: String,
    val rightKey: String,
    val x: Float,
    val halfWidthPx: Float,
    val top: Float,
    val bottom: Float,
) {
    val key: String get() = "side/$leftKey|$rightKey@$top"
}

/**
 * **One edit a press could mean**: [kind] of [target], [distancePx] from the press. [exact]: the press is on it (the
 * grab strip, the block, the handle); otherwise it is one *"that could have been there if the click position was a little
 * bit different"*.
 */
data class DragEdit(
    val target: DragTarget,
    val kind: DragEditKind,
    val distancePx: Float,
    val exact: Boolean,
    /** For [DragEditKind.Left] / [DragEditKind.Right]: the boundary it is. */
    val side: DragSide? = null,
) {
    val id: String get() = target.key + "#" + kind.name

    internal val areaPx: Float
        get() = target.rects.sumOf { ((it.right - it.left) * (it.bottom - it.top)).toDouble() }.toFloat()
}

/**
 * `calendar_requirements.md` § *Drag in the calendar*, **Sorting** — likeliest first: *"bound drag is higher than block
 * drag because the user specifically clicked on a bound"*, then *"from highest to lowest in the z axis"*, then *"the drag
 * that is closer to the click position"*. Where these say nothing: the smaller block.
 */
internal val dragEditOrder: Comparator<DragEdit> =
    compareBy({ if (it.kind.bound) 0 else 1 }, { -it.target.z }, { it.distancePx }, { it.areaPx }, { it.target.key }, { it.kind.ordinal })

/** How far from an edit a press still counts as "a little bit different", in the column's pixels. */
internal fun dragNearPx(density: Float): Float = 16f * density

/**
 * **Every edit the press at ([x], [y]) could mean** among [targets] and [sides], exact or within [nearPx] of it.
 */
fun dragEditsAt(x: Float, y: Float, targets: List<DragTarget>, sides: List<DragSide>, nearPx: Float): List<DragEdit> {
    val out = ArrayList<DragEdit>()
    for (t in targets) {
        if (t.rects.isEmpty()) continue
        val hidden = t.hiddenAt(x, y)
        if (t.resizable) {
            val first = t.rects.first()
            val last = t.rects.last()
            val dxTop = max(0f, max(first.left - x, x - first.right))
            val dxBottom = max(0f, max(last.left - x, x - last.right))
            val onTop = !hidden && dxTop == 0f && y >= first.top && y <= first.top + t.edgePx
            val onBottom = !hidden && dxBottom == 0f && y <= last.bottom && y >= last.bottom - t.edgePx
            val dTop = hypot(dxTop, abs(y - first.top))
            val dBottom = hypot(dxBottom, abs(y - last.bottom))
            if (onTop || dTop <= nearPx) out += DragEdit(t, DragEditKind.Top, if (onTop) y - first.top else dTop, onTop)
            if (onBottom || dBottom <= nearPx) out += DragEdit(t, DragEditKind.Bottom, if (onBottom) last.bottom - y else dBottom, onBottom)
        }
        val inside = !hidden && t.rects.any { it.contains(x, y) }
        val d = t.rects.minOf { it.distanceTo(x, y) }
        if (inside || d <= nearPx) out += DragEdit(t, DragEditKind.Block, d, inside)
    }
    val byKey = targets.associateBy { it.key }
    for (s in sides) {
        val left = byKey[s.leftKey] ?: continue
        val right = byKey[s.rightKey] ?: continue
        val dx = abs(x - s.x)
        val dy = max(0f, max(s.top - y, y - s.bottom))
        val on = dx <= s.halfWidthPx && dy == 0f
        val d = hypot(dx, dy)
        if (!on && d > nearPx) continue
        // The half the press is on is the side it means; the other is the same line, a hair further.
        val leftHalf = x < s.x
        out += DragEdit(left, DragEditKind.Right, if (leftHalf) d else d + 0.5f, on, s)
        out += DragEdit(right, DragEditKind.Left, if (leftHalf) d + 0.5f else d, on, s)
    }
    return out.distinctBy { it.id }
}

/**
 * *"If the scheduler constraints induce that if one option is checked, then some other must be checked, then they are
 * checked automatically as well."* **The edits [edit] cannot be made without**, among [all]: the two sides of one
 * boundary between panels sharing the width — their weights add up to what the pair holds, so one side cannot move
 * without the other.
 */
fun impliedBy(edit: DragEdit, all: List<DragEdit>): List<DragEdit> =
    if (edit.side == null) emptyList()
    else all.filter { it !== edit && it.side?.key == edit.side.key }

/** [checked] (ids) with every edit they bring with them ([impliedBy]), to the end of the chain. */
fun withImplied(checked: Set<String>, all: List<DragEdit>): Set<String> {
    val byId = all.associateBy { it.id }
    val out = LinkedHashSet(checked)
    val todo = ArrayDeque(checked.mapNotNull { byId[it] })
    while (todo.isNotEmpty()) {
        val e = todo.removeFirst()
        for (other in impliedBy(e, all)) if (out.add(other.id)) todo += other
    }
    return out
}

/** [edits] cut into the sets that go together ([withImplied]), each in [dragEditOrder], the likeliest set first. */
internal fun dragEditClasses(edits: List<DragEdit>): List<List<DragEdit>> {
    val seen = HashSet<String>()
    val out = ArrayList<List<DragEdit>>()
    for (e in edits.sortedWith(dragEditOrder)) {
        if (e.id in seen) continue
        val ids = withImplied(setOf(e.id), edits)
        seen += ids
        out += edits.filter { it.id in ids }.sortedWith(dragEditOrder)
    }
    return out
}

/** What a press does ([chooseDrag]). */
sealed interface DragChoice {
    /** Nothing the press could hold: whatever else is under it takes it. */
    data object None : DragChoice

    /** No ambiguity: these edits, together, follow the pointer at once. */
    data class Immediate(val edits: List<DragEdit>) : DragChoice

    /** P opens with [exact] (what the press is on) and [near] (*"the edits that could have been there…"*), the likeliest dragged. */
    data class Ambiguous(val exact: List<DragEdit>, val near: List<DragEdit>) : DragChoice
}

/**
 * **What a press with [edits] does.** The exact ones, put together where one cannot go without another ([withImplied]):
 * one set is no ambiguity; *"if there is still an ambiguity between one single bound drag and some block drags, then
 * there is no P to show and the drag happens right away"* — the bound; anything else opens P. The near edits never make
 * an ambiguity: they are only listed in P.
 */
fun chooseDrag(edits: List<DragEdit>): DragChoice {
    val exact = edits.filter { it.exact }
    val classes = dragEditClasses(exact)
    val boundClasses = classes.filter { c -> c.any { it.kind.bound } }
    return when {
        classes.isEmpty() -> DragChoice.None
        classes.size == 1 -> DragChoice.Immediate(classes.single())
        boundClasses.size == 1 && classes.all { c -> c === boundClasses.single() || c.all { it.kind == DragEditKind.Block } } ->
            DragChoice.Immediate(boundClasses.single())
        else -> DragChoice.Ambiguous(exact.sortedWith(dragEditOrder), edits.filter { !it.exact }.sortedWith(dragEditOrder))
    }
}

/** One group of P: the edits of one kind, likeliest first. */
data class DragEditGroup(val kind: DragEditKind, val edits: List<DragEdit>)

/**
 * *"The groups and the edits in a group are sorted from likely to unlikely of being the one the user wanted"*
 * ([dragEditOrder]) — **[edits] grouped by their kind** (*"There can be several kinds of editing in P: drag the top, drag
 * the bottom, … If there are several kinds, the user expands the row of the right group"*), each group by its likeliest edit.
 */
fun dragEditGroups(edits: List<DragEdit>): List<DragEditGroup> =
    edits.groupBy { it.kind }
        .map { (kind, ofKind) -> DragEditGroup(kind, ofKind.sortedWith(dragEditOrder)) }
        .sortedWith(compareBy(dragEditOrder) { it.edits.first() })

/**
 * The arrow of a row of P (*"to specify things even more (e.g. if moving an interval of element, only move a part of it;
 * enable or not sticking to other bounds nearby when dragging etc…)"*): for one edit, by its [DragEdit.id].
 */
data class DragEditOptions(
    /** The moved edge (or the moved block's two edges) sticks to a bound of another block it comes near. */
    val stick: Boolean = false,
    /** A block drag moves only this part of the interval; null: the whole of it. */
    val partStartMillis: Long? = null,
    val partEndMillis: Long? = null,
) {
    /** The part to move inside `[start, end)`, or null for the whole (or a part that is no part of it). */
    fun partOf(start: Long, end: Long): Pair<Long, Long>? {
        val a = (partStartMillis ?: start).coerceIn(start, end)
        val b = (partEndMillis ?: end).coerceIn(start, end)
        return if (b <= a || (a == start && b == end)) null else a to b
    }
}

/**
 * **Where a bound that sticks lands**: the [moved] instant pulled onto the nearest of [bounds] within [withinMillis], or
 * left where it is. The offset is what moves the rest with it.
 */
fun stickOffset(moved: List<Long>, bounds: List<Long>, withinMillis: Long): Long {
    var best: Long? = null
    for (m in moved) for (b in bounds) {
        val d = b - m
        if (abs(d) <= withinMillis && (best == null || abs(d) < abs(best))) best = d
    }
    return best ?: 0L
}
