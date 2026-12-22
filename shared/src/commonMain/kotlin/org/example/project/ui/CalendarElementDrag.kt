package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.state.HistoryUnitId
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.model.TaskTimeRange

/**
 * User rule 2026-10-07, the Search window's **"Drag on the calendar"** action: *"they … click on the 'drag' button
 * while keeping the click pressed, which puts focus on the calendar and the chosen blocks are following the mouse until
 * the mouse click is released."*
 *
 * The press is held by a button of ANOTHER window, so the drag cannot be a gesture of the calendar's: this is what the
 * two share. The button says which blocks and where the pointer is ([begin], [moveTo], [release]); every day column on
 * screen says what it draws and which instant a point of the window is ([columns]) and lends the blocks' ONE release
 * ([commitBounds], the column's `onCommitBounds`). Nothing here places anything by itself.
 *
 * **While held, the calendar is drawn the way a release would leave it** — `App` reads [targets] and draws the state
 * the release's own moves make of the stored one, nothing saved: the blocks stand where the pointer has them (cut
 * where a mode-1 line leaves them, [atLine]), what comes with them stands there too, and what they make disappear
 * disappears — and is back as soon as they move on, because every step starts again from the stored state.
 *
 * *"Period A and period B follow the mouse such that the mouse is always 30 minutes after the start of period A, and
 * 1h30 after the start of period B"*: every block is moved by the same time — the instant under the pointer less the
 * instant the blocks were chosen at ([deltaMillis]).
 *
 * [heldInCalendar] is the other thing a column tells `App`: the block IT holds by its own gesture — a task panel, a
 * period box, a band — and where the hand has it. The calendar is then drawn as that release would leave it too
 * ([LocalHeldCalendarRecords]): **held and released look the same; the one difference is that what the held block
 * removed is remembered** — it is in the stored state, which every step of the drag is asked of again.
 */
class CalendarElementDrag {
    /** What one day column lends: the instant a window position is on it (null off it), and the blocks it draws. */
    class Column(val timeAt: (Offset) -> Long?, val records: () -> List<PlacedRecord>)

    /** The day columns on screen, by their midnight. Written as they are composed and laid out. */
    val columns = mutableMapOf<Long, Column>()

    /**
     * The instant a window position is on, for each part of a day drawn: in Day display a day is several strips side by
     * side, each a column of its own, and [columns] holds one of a day.
     */
    val strips = mutableMapOf<Any, (Offset) -> Long?>()

    /** The instant [windowPosition] is on; null off every day drawn. */
    fun timeAt(windowPosition: Offset): Long? =
        strips.values.firstNotNullOfOrNull { it(windowPosition) } ?: columns.values.firstNotNullOfOrNull { it.timeAt(windowPosition) }

    /** The blocks' one release — a day column's `onCommitBounds` (they all hold the same one). */
    var commitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit = { _, _, _, _ -> }

    /** Where the line leaves a period put at a span (`LocalPeriodAtLine`); null = nowhere. Given by `App`. */
    var atLine: (kind: String, range: TaskTimeRange) -> TaskTimeRange? = { _, range -> range }

    /** Does a period of this kind refuse this task (`LocalPeriodRefusal`)? Given by `App`. */
    var refuses: (org.example.project.scheduler.model.TaskId?, String) -> Boolean = { _, _ -> true }

    /**
     * A side between two panels sharing the width, held: the widths it gives with the pointer at a window x — asked with
     * how far it moved — and how its column draws them (null: as they are at rest).
     */
    class Side(val widthsFor: (movedPx: Float) -> WidthDrag?, val draw: (WidthDrag?) -> Unit)

    /**
     * **One drag**, from its press to whatever is later said of it: what it holds, how far it went, and the history unit
     * it made. It outlives its release, since `calendar_requirements.md` § *Drag in the calendar* comes back to it twice:
     * P rewrites it ([change]), and Ctrl pauses it and takes it up again ([pause], [resume]).
     */
    class Drag internal constructor(
        blocks: List<PlacedRecord>,
        internal var anchorMillis: Long,
        internal var edges: Map<String, CalendarEdge>,
        internal var sticks: Set<String>,
        internal val stickMillis: Long,
        /** Overlap Mode or Shift, in the gesture it was taken from: a task panel put on others shares the width. */
        internal val shares: Boolean,
        internal var side: Side?,
    ) {
        /** The blocks held, as they stood when the press began. */
        internal var blocks: List<PlacedRecord> by mutableStateOf(blocks)
        internal var deltaMillis = 0L
        /** How far it went either way: what a block it is given later is said to have swept. */
        internal var leastMillis = 0L
        internal var mostMillis = 0L
        /** How far across the pointer went, for [side]. */
        internal var fromX: Float? = null
        internal var movedX = 0f
        /** Where the pointer was in the window when it was paused, and on the screen ([PointerPlace]). */
        internal var at: Offset? = null
        internal var place: Any? = null
        /** The history unit it is recorded in; null while it moved nothing. */
        internal var unit: HistoryUnitId? = null
        /** P left it with nothing to move: its unit is undone by that, not by the user. */
        internal var emptied = false
    }

    /** The drag held now, by a press or resumed; null while nothing is dragged this way. */
    var drag: Drag? by mutableStateOf(null)
        private set

    /** The blocks held, as they stood when the press began. Empty while nothing is dragged. */
    val blocks: List<PlacedRecord> get() = drag?.blocks.orEmpty()

    /** How far the pointer has them from where they stood. */
    var deltaMillis: Long by mutableStateOf(0L)
        private set

    /** A block a day column holds by its own gesture: exactly where the hand has it, as its release would put it. */
    data class Held(val block: PlacedRecord, val range: TaskTimeRange, val allowOverlap: Boolean)

    /** The block a day column holds by its own gesture, or null. */
    var heldInCalendar: Held?
        get() = heldState
        set(value) {
            // A column lets go AFTER its release is committed: what was swept is read by that release, then forgotten.
            if (value == null) heldState?.let { forget(it.block) }
            else sweep(value.block, value.range)
            heldState = value
        }
    private var heldState: Held? by mutableStateOf(null)

    /**
     * `docs/scheduler/calendar_requirements.md`: *"each new position of the mouse under the hood actually removes A and
     * place x where A no longer is, and places A in the new position."* **The spans each held block has stood on since
     * the press**, where it was at rest included, by [calendarDragKey]: the release leaves "x -> no A" over them outside
     * the span it is released on ([org.example.project.scheduler.state.SchedulerIntent.DragBlock]). Two positions read
     * one after the other are joined by what lies between them — the pointer went through it, read or not.
     */
    private val swept = mutableMapOf<String, MutableList<TaskTimeRange>>()

    /** Where each held block stood when last read, by [calendarDragKey]. */
    private val lastAt = mutableMapOf<String, TaskTimeRange>()

    private fun sweep(block: PlacedRecord, range: TaskTimeRange) {
        val key = calendarDragKey(block)
        val rest = TaskTimeRange(block.fullStartMillis, block.fullEndMillis)
        val spans = swept.getOrPut(key) { mutableListOf(rest) }
        val last = lastAt[key] ?: rest
        if (last == range) return
        lastAt[key] = range
        spans += TaskTimeRange(minOf(last.startEpochMillis, range.startEpochMillis), maxOf(last.endEpochMillis, range.endEpochMillis))
        // (bounded: the steps are merged as they come)
        if (spans.size > 64) {
            val merged = SchedulerDomain.mergeOccupied(spans)
            spans.clear()
            spans += merged
        }
    }

    private fun forget(block: PlacedRecord) {
        val key = calendarDragKey(block)
        swept.remove(key)
        lastAt.remove(key)
    }

    /** The spans [block] has swept since the press ([swept]); empty for a block not held. */
    fun sweptOf(block: PlacedRecord): List<TaskTimeRange> = swept[calendarDragKey(block)].orEmpty().toList()

    /**
     * User rule 2026-10-11: **a field of another window waiting for an instant picked on the calendar** — *"a button
     * … that brings focus to the calendar and allows the user to click somewhere, which brings focus back to the
     * Search configurations window and set the field to the date and time of the click"*. While it is set, the next
     * press on a day column is that instant and nothing else (no block is grabbed, no menu opens); a right-click
     * gives the pick up. The column takes it off before calling it.
     */
    var instantPick: ((Long) -> Unit)? by mutableStateOf(null)

    /**
     * What records a drag in ONE history unit ([org.example.project.scheduler.state.SchedulerIntent.RecordDrag]): the
     * moves of its release and its widths, in the unit it already has where it has one. Answers the unit it is in. Given
     * by `App`; without one the moves go through the columns' funnel, each as it comes.
     */
    var record: ((puts: List<Held>, widths: WidthDrag?, unit: HistoryUnitId?) -> HistoryUnitId?)? = null

    /** Whether a unit stands: true applied, false undone, null no longer in the history. Given by `App`. */
    var standing: (HistoryUnitId) -> Boolean? = { true }

    /** The mouse pointer's place on the screen, where the platform has one. Given by `App`. */
    var pointerPlace: PointerPlace? = null

    /** The columns' width release, for the fallback of [record]. */
    internal var commitWidths: (WidthDrag) -> Unit = {}

    /** Every block the elements [targets] have on the columns on screen — what the action's field lists. */
    fun blocksOf(targets: SearchDomain.CalendarDragTargets): List<PlacedRecord> =
        calendarDragBlocks(columns.values.flatMap { it.records() }, targets, atMillis = null)

    /**
     * The press: hold [held], chosen at [atMillis] — the instant the pointer stands for. False where there is none.
     * [edges]: the edge a held block is dragged by, by [calendarDragKey] (absent: the whole block); [sticks]: those whose
     * moved bounds stick to another block's within [stickMillis]; [side]: the side between two panels held with them.
     */
    fun begin(
        held: List<PlacedRecord>,
        atMillis: Long,
        edges: Map<String, CalendarEdge> = emptyMap(),
        sticks: Set<String> = emptySet(),
        stickMillis: Long = 0L,
        shares: Boolean = false,
        side: Side? = null,
    ): Boolean {
        held.forEach(::forget)
        deltaMillis = 0L
        resumed = false
        pressed = true
        drag = Drag(held, atMillis, edges, sticks, stickMillis, shares, side).takeIf { held.isNotEmpty() || side != null }
        return drag != null
    }

    /** The pointer is at [windowPosition]: over a day column, the blocks follow; off every one, they stay. */
    fun moveTo(windowPosition: Offset) {
        pointerAt = windowPosition
        val d = drag ?: return
        if (rebase) {
            // Taken up again where the pointer could not be put back: it goes on from where the pointer is.
            rebase = false
            timeAt(windowPosition)?.let { d.anchorMillis = it - d.deltaMillis }
            d.fromX = windowPosition.x - d.movedX
        }
        val fromX = d.fromX ?: windowPosition.x.also { d.fromX = it }
        d.movedX = windowPosition.x - fromX
        d.side?.let { it.draw(it.widthsFor(d.movedX)) }
        moveBy((timeAt(windowPosition) ?: return) - d.anchorMillis)
    }

    /** The held blocks moved by [delta], as the pointer says it ([moveTo]) or a drag done again. */
    private fun moveBy(delta: Long) {
        val d = drag ?: return
        d.deltaMillis = delta
        d.leastMillis = minOf(d.leastMillis, delta)
        d.mostMillis = maxOf(d.mostMillis, delta)
        deltaMillis = delta
    }

    /**
     * Where each held block is put: moved by [deltaMillis], and — a period — over what a mode-1 line leaves of it
     * there. A period the line leaves nothing of is not in the list: it stays where it was.
     */
    fun targets(): List<Pair<PlacedRecord, TaskTimeRange>> {
        val held = drag ?: return emptyList()
        val delta = deltaMillis
        if (delta == 0L) return emptyList()
        val drawn = columns.values.flatMap { it.records() }
        val breaks = drawn.filter { it.screenBreak }
        val blocks = held.blocks
        val heldKeys = blocks.mapTo(HashSet()) { calendarBlockKey(it) }
        // What a bound that sticks may land on: the bounds of every other block drawn ([stickOffset]).
        val others: List<Long> by lazy {
            drawn.filter { calendarBlockKey(it) !in heldKeys && it.layer == null }.flatMap { listOf(it.fullStartMillis, it.fullEndMillis) }
        }
        return blocks.mapNotNull { block ->
            val kind = calendarPeriodKindOf(block)
            val key = calendarDragKey(block)
            val edge = held.edges[key]
            fun bounds(d: Long): TaskTimeRange =
                // A task panel keeps its length across the breaks that refuse it, as under the column's own gesture; an
                // edge is where the hand puts it (Overlap-Mode free: the release is the one to settle what it covers).
                if (edge == null) draggedBlockBounds(block, edge = null, d, armed = false, others = emptyList(), refusingBreaks(block, breaks, refuses))
                else draggedBlockBounds(block, edge, d, armed = true, others = emptyList())
            var moved = bounds(delta)
            if (key in held.sticks && held.stickMillis > 0L) {
                val ends = when (edge) {
                    CalendarEdge.Start -> listOf(moved.startEpochMillis)
                    CalendarEdge.End -> listOf(moved.endEpochMillis)
                    null -> listOf(moved.startEpochMillis, moved.endEpochMillis)
                }
                val off = stickOffset(ends, others, held.stickMillis)
                if (off != 0L) moved = bounds(delta + off)
            }
            val at = if (kind == null) moved else atLine(kind, moved)
            at?.let { block to it }
        }.onEach { (block, at) -> sweep(block, at) }
    }

    /**
     * The release: every held block is committed where it is put ([targets]) and the side's widths with them, in the
     * drag's one history unit ([record]) — a drag resumed or rewritten, in the unit it had.
     */
    fun release() {
        val d = drag ?: return
        // (a period is free to overlap anything; a task panel keeps the width it had)
        val puts = targets().map { (block, at) -> Held(block, at, d.shares || !isTaskPanelRecord(block)) }
        val widths = d.side?.takeIf { d.movedX != 0f }?.widthsFor?.invoke(d.movedX)
        letGo()
        val into = record
        if (into == null) {
            puts.forEach { commitBounds(it.block, it.range.startEpochMillis, it.range.endEpochMillis, it.allowOverlap) }
            widths?.let(commitWidths)
        } else if (puts.isNotEmpty() || widths != null || d.unit != null) {
            d.unit = into(puts, widths, d.unit)
        }
        d.emptied = puts.isEmpty() && widths == null
        d.side?.draw?.invoke(null)
        d.blocks.forEach(::forget)
    }

    /** The press ended without a release (the gesture was cancelled): nothing moves. */
    fun cancel() {
        val d = drag ?: return
        letGo()
        d.side?.draw?.invoke(null)
        d.blocks.forEach(::forget)
    }

    private fun letGo() {
        drag = null
        deltaMillis = 0L
        resumed = false
        rebase = false
    }

    /**
     * *"When the user checks or unchecks in P, the drag the user did is rewritten in history (even the history units) to
     * match P"*: [d] holds [held] (by [edges], [sticks]) and [side] from its press on. Held still, it goes on with them;
     * done, it is done again with them, from where they stood and as far, in the history unit it has. A drag the user has
     * undone since stays undone.
     */
    fun change(d: Drag, held: List<PlacedRecord>, edges: Map<String, CalendarEdge>, sticks: Set<String>, side: Side?) {
        val done = drag !== d
        if (done && (drag != null || !d.emptied && d.unit?.let(standing) == false || d.unit != null && standing(d.unit!!) == null)) return
        d.side?.draw?.invoke(null)
        d.blocks.forEach(::forget)
        held.forEach(::forget)
        d.edges = edges
        d.sticks = sticks
        d.side = side
        d.blocks = held
        val delta = d.deltaMillis
        if (!done) {
            side?.let { it.draw(it.widthsFor(d.movedX)) }
            return
        }
        drag = d
        // What it swept, these blocks swept: the whole way it went, not only where it ended.
        for (step in listOf(d.leastMillis, d.mostMillis, delta)) {
            moveBy(step)
            targets()
        }
        release()
    }

    // ---- Ctrl: a drag paused and taken up again ------------------------------------------------------------------

    /**
     * A drag a day column holds by a gesture of its own (a task panel, a period box, a ring, a tag, a side): what [pause]
     * takes over from it. [stop] lets the column drop what it shows of it.
     */
    class Own(
        val blocks: List<PlacedRecord>,
        val edge: CalendarEdge?,
        val shares: Boolean,
        val deltaMillis: Long,
        val side: Side?,
        val movedX: Float,
        val stop: () -> Unit,
    )

    var own: Own? = null

    /** Counts the gestures [pause] took over: a key of every one of them, so the gesture under the press ends there. */
    var takenOver: Int by mutableStateOf(0)
        private set

    /** The press whose gesture was taken over is still down: what that gesture would commit is not its to commit. */
    var ownTaken: Boolean = false

    /** *"shows a little message on the calendar … saying that the drag is paused"*: the one drag that has it. */
    var paused: Drag? by mutableStateOf(null)
        private set

    /** The drag held was resumed: the pointer has it wherever it goes, with no gesture of its own ([calendarDragPointer]). */
    var resumed: Boolean by mutableStateOf(false)
        private set

    /** Where the pointer was last seen in the window, and whether one of its buttons is down. */
    var pointerAt: Offset? = null
    var pressed: Boolean = false

    private var rebase = false

    /**
     * *"When dragging something, the user can hit Ctrl, which stops the drag"*: what is dragged stays where it is — done,
     * as its release does it — and [paused] is this drag, whatever was paused before. False: nothing is dragged.
     */
    fun pause(): Boolean {
        val taken = own
        val still = pressed
        if (drag == null) {
            if (taken == null) return false
            val at = pointerAt?.let(::timeAt) ?: taken.blocks.firstOrNull()?.fullStartMillis ?: 0L
            begin(
                taken.blocks, at - taken.deltaMillis,
                edges = taken.edge?.let { e -> taken.blocks.associate { calendarDragKey(it) to e } }.orEmpty(),
                shares = taken.shares, side = taken.side,
            )
            moveBy(taken.deltaMillis)
            drag?.movedX = taken.movedX
            drag?.fromX = pointerAt?.let { it.x - taken.movedX }
            own = null
            ownTaken = true
            takenOver++
            taken.stop()
        }
        val d = drag ?: return false
        d.at = pointerAt
        d.place = pointerPlace?.here()
        release()
        pressed = still
        paused = d
        return true
    }

    /**
     * *"the mouse teleports to where it was when the drag was paused, and the drag resumes"*: the paused drag is held
     * again, from where its blocks first stood. A button down, it is let go with it; none, the next click lets it go.
     */
    fun resume(): Boolean {
        val d = paused ?: return false
        if (drag != null) return false
        paused = null
        d.unit?.let { unit ->
            // Gone from the history: what it does next is a drag of its own.
            if (standing(unit) == null) d.unit = null else record?.invoke(emptyList(), null, unit)
        }
        drag = d
        deltaMillis = d.deltaMillis
        resumed = true
        val back = d.place?.let { pointerPlace?.goTo(it) } == true
        val at = d.at
        if (back && at != null) moveTo(at) else rebase = true
        return true
    }

    private var ctrlDown = false
    private var ctrlAlone = false

    /**
     * A key of the app, wherever the focus is: Ctrl alone. Its press pauses what is dragged; pressed and let go with
     * nothing between — no chord, no click — it resumes what is paused. Never taken: the key is still everyone's. Told
     * twice of one stroke, the second says nothing (a held key repeats its press).
     */
    fun onKey(isCtrl: Boolean, down: Boolean) {
        if (!isCtrl) {
            ctrlAlone = false
            return
        }
        if (down) {
            if (ctrlDown) return
            ctrlDown = true
            ctrlAlone = !pause()
        } else {
            val hit = ctrlDown && ctrlAlone
            ctrlDown = false
            ctrlAlone = false
            if (hit) resume()
        }
    }

    /** A button went down: a Ctrl held under it is no stroke of its own. */
    internal fun onPress() {
        ctrlAlone = false
        ownTaken = false
    }
}

/** The mouse pointer's place on the screen: where it is, and there again. A platform that moves no pointer has none. */
interface PointerPlace {
    fun here(): Any?

    /** True once the pointer is there. */
    fun goTo(place: Any): Boolean
}

val LocalPointerPlace = androidx.compose.runtime.staticCompositionLocalOf<PointerPlace?> { null }

/**
 * On the root of the window the calendar is in: where the pointer is, told to [drag], and — while it holds a drag that
 * was resumed — the pointer IS that drag: *"If the drag resumes, but the user isn't clicking on the mouse, then the drag
 * stops when the user clicks. If the drag resumes while the user is pressing on the mouse click, the drag stops when the
 * click is released as usual."* On the initial pass and consumed, so nothing under it takes the press.
 */
internal fun Modifier.calendarDragPointer(drag: CalendarElementDrag): Modifier = composed {
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    onGloballyPositioned { coords = it }.pointerInput(drag) {
        awaitPointerEventScope {
            // The press that let a resumed drag go: taken whole.
            var taken = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                val at = coords?.takeIf { it.isAttached }?.localToWindow(change.position) ?: change.position
                val down = event.changes.any { it.pressed }
                if (event.type == PointerEventType.Press) drag.onPress()
                if (taken) {
                    event.changes.forEach { it.consume() }
                    if (!down) taken = false
                } else if (drag.resumed && event.type != PointerEventType.Scroll) {
                    event.changes.forEach { it.consume() }
                    if (event.type != PointerEventType.Exit) drag.moveTo(at)
                    if (event.type == PointerEventType.Press) {
                        drag.release()
                        taken = true
                    } else if (drag.pressed && !down) {
                        drag.release()
                    }
                }
                drag.pointerAt = at
                drag.pressed = down
            }
        }
    }
}

/** *"a little message on the calendar (not on a new window) saying that the drag is paused"*; a click on it resumes. */
@Composable
internal fun PausedDragMessage(drag: CalendarElementDrag, modifier: Modifier = Modifier) {
    Text(
        PAUSED_DRAG_TEXT,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.inverseOnSurface,
        modifier = modifier
            .widthIn(max = 220.dp)
            .background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(6.dp))
            .clickable { drag.resume() }
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

internal const val PAUSED_DRAG_TEXT = "Drag paused. Ctrl or a click here resumes it."

/**
 * User rule 2026-10-07: *"The only difference there must be between keeping the mouse click and having released it is
 * that whatever got removed when the dragged element got there is remembered if the mouse click is not released."*
 *
 * **The calendar as the release of the block a day column holds would leave it** — every record of it, derived by
 * `App` from the state the release's own moves make of the stored one — or null while no column holds anything. The
 * week view then DRAWS this one, and the columns that hold the press stay under the pointer, unseen, with the records
 * at rest: a gesture's nodes must not move under the press.
 */
val LocalHeldCalendarRecords = compositionLocalOf<List<CalendarRecord>?> { null }

/** The app's one [CalendarElementDrag]: provided by `App` round the calendar and the Search windows alike. */
val LocalCalendarElementDrag = compositionLocalOf { CalendarElementDrag() }

/** The kind of period the drawn block [r] is — the Sleep band's, a break's own, a period box's — or null for none. */
internal fun calendarPeriodKindOf(r: PlacedRecord): String? =
    when {
        r.sleep -> PeriodKinds.SLEEP
        r.screenBreak -> r.breakKind.ifBlank { PeriodKinds.INACTIVITY }
        r.alarm || r.reminder || r.layer != null -> null
        else -> r.restrictiveKind.takeIf { it.isNotBlank() }
    }

/** What tells one drawn block from another in the action's field: which block it is, and when. */
internal fun calendarDragKey(r: PlacedRecord): String = calendarBlockKey(r) + "@" + r.fullStartMillis + "-" + r.fullEndMillis

/**
 * **The blocks the elements [targets] have on the calendar**, among the [records] the day columns draw — each once (a
 * block crossing midnight is drawn on two days), in the timeline's order. With [atMillis], only those AT that instant:
 * a task's panel or record and a period covering it; a screen break covering it or starting within
 * [SearchDomain.CALENDAR_BREAK_WINDOW_MILLIS] after it; a reminder's tag and a ring within
 * [SearchDomain.CALENDAR_MARK_TOLERANCE_MILLIS] of it — the reading the calendar's "edit…" lists them by
 * ([SearchDomain.calendarElementsAt]). A layer band is no block.
 */
internal fun calendarDragBlocks(
    records: List<PlacedRecord>,
    targets: SearchDomain.CalendarDragTargets,
    atMillis: Long?,
): List<PlacedRecord> {
    fun covers(r: PlacedRecord) = atMillis == null || (r.fullStartMillis <= atMillis && atMillis < r.fullEndMillis)
    fun near(r: PlacedRecord) =
        atMillis == null || kotlin.math.abs(r.fullStartMillis - atMillis) <= SearchDomain.CALENDAR_MARK_TOLERANCE_MILLIS
    fun held(r: PlacedRecord): Boolean =
        when {
            r.layer != null -> false
            r.alarm -> r.entryId in targets.ringIds && near(r)
            r.reminder -> r.entryId?.let(SchedulerDomain::reminderIdOfChorePanel) in targets.reminderIds && near(r)
            r.screenBreak ->
                r.breakKind in targets.periodKinds &&
                    (covers(r) || (atMillis != null && r.fullStartMillis - atMillis in 0..SearchDomain.CALENDAR_BREAK_WINDOW_MILLIS))
            r.sleep -> PeriodKinds.SLEEP in targets.periodKinds && covers(r)
            r.restrictiveKind.isNotBlank() -> r.restrictiveKind in targets.periodKinds && covers(r)
            else -> r.taskId != null && r.taskId in targets.taskIds && covers(r)
        }
    return records.filter(::held).distinctBy(::calendarDragKey).sortedBy { it.fullStartMillis }
}
