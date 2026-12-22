package org.example.project.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.domain.ContextDomain
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.SearchDomain

/**
 * `docs/scheduler/calendar_requirements.md` § *drag in the calendar*: **P, open on a press that was ambiguous** — what the
 * press is on ([exact]) and what it could have been on a little elsewhere ([near]), what the user has checked, which
 * groups are expanded and what each row's arrow said ([options]).
 *
 * *"The drag is not cancelled, as it is done with the default option checked in P"* (user 2026-12-22): [checked] starts at
 * the likeliest edit of the press, and the press drags it at once ([drag]). *"When the user checks or unchecks in P, the
 * drag the user did is rewritten in history … to match P"*: [CalendarElementDrag.change]. P opens as the pointer moves:
 * a press let go where it was made is no drag, and asks nothing.
 */
internal class DragChoiceState(val exact: List<DragEdit>, val near: List<DragEdit>, val at: Offset) {
    val all: List<DragEdit> = exact + near
    /** The default option: the likeliest edit ([dragEditOrder], as P lists them), with what it cannot go without. */
    var checked: Set<String> by mutableStateOf(exact.minWithOrNull(dragEditOrder)?.let { withImplied(setOf(it.id), all) }.orEmpty())
    /** The groups open: at first the default option's own, so it is seen checked. */
    var expanded: Set<String> by mutableStateOf(dragEditGroups(exact).firstOrNull()?.takeIf { it.edits.size > 1 }?.let { setOf(intervalId(it.target)) }.orEmpty())
    var options: Map<String, DragEditOptions> by mutableStateOf(emptyMap())

    /** The drag P is about. */
    var drag: CalendarElementDrag.Drag? = null

    val checkedEdits: List<DragEdit> get() = all.filter { it.id in checked }

    /** Check or uncheck [edits] — with what they cannot go without, either way ([withImplied]). */
    fun toggle(edits: List<DragEdit>) {
        if (edits.isEmpty()) return
        val ids = withImplied(edits.mapTo(HashSet()) { it.id }, all)
        checked = if (edits.all { it.id in checked }) checked - ids else checked + ids
    }
}

/** One row of P: the edits checking it checks, its depth in the tree, and the group it expands (null: none). */
internal data class DragChoiceRow(
    val id: String,
    val name: String,
    val kind: SearchDomain.Kind,
    val edits: List<DragEdit>,
    val depth: Int,
    val expands: String? = null,
)

private fun hm(millis: Long, tz: TimeZone): String {
    val t = localOf(millis, tz)
    return t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
}

/** The element an interval held on the calendar is of — its key as an element ([org.example.project.scheduler.domain.ElementIntervals]). */
internal fun dragOwnerKey(r: PlacedRecord): String =
    calendarPeriodKindOf(r)?.let { SearchDomain.Kind.RestrictivePeriod.name + "/" + PeriodKinds.normalize(it) }
        ?: r.taskId?.let(SearchDomain::taskKey)
        ?: ("block/" + calendarBlockKey(r))

/** The interval of [t], as an element: its row's id, and the group its edits stand in. */
private fun intervalId(t: DragTarget) = dragOwnerKey(t.record) + "@" + t.record.fullStartMillis + "-" + t.record.fullEndMillis

/**
 * **The rows of P**, top to bottom: *"the list of intervals of elements and bounds of intervals of elements"* — a group per
 * interval, its row an interval of an element; where it has several kinds of edit, its row expands into them (a bound of
 * an interval for a top or a bottom). Then, *"in a group below"*, the edits a press a little elsewhere would have been on,
 * in the same tree. Ids are unique in the list: a row that would repeat one is an option of its own name.
 */
internal fun dragChoiceRows(state: DragChoiceState, tz: TimeZone): List<DragChoiceRow> {
    val used = HashSet<String>()
    val out = ArrayList<DragChoiceRow>()
    fun add(row: DragChoiceRow) {
        var r = row
        // An option's id is its name ([SearchOptions.givenRows]); a domain row's id must not repeat in one list.
        if (r.kind == SearchDomain.Kind.Option || r.id in used) {
            var name = r.name
            var n = 2
            while (name in used) name = r.name + " (" + n++ + ")"
            r = r.copy(id = name, name = name, kind = SearchDomain.Kind.Option)
        }
        used += r.id
        out += r
    }
    fun intervalName(t: DragTarget) = t.record.title.ifBlank { "(untitled)" } + "  " + hm(t.record.fullStartMillis, tz) + "–" + hm(t.record.fullEndMillis, tz)

    fun editRow(e: DragEdit, depth: Int, suffix: String, alone: Boolean): DragChoiceRow {
        val t = e.target
        val title = t.record.title.ifBlank { "(untitled)" }
        val owner = dragOwnerKey(t.record)
        val near = suffix.isNotEmpty()
        return when (e.kind) {
            DragEditKind.Block ->
                if (alone && !near) DragChoiceRow(intervalId(t), intervalName(t), SearchDomain.Kind.Interval, listOf(e), depth)
                else DragChoiceRow("", "the whole block · " + intervalName(t) + suffix, SearchDomain.Kind.Option, listOf(e), depth)
            DragEditKind.Top ->
                if (near) DragChoiceRow("", "top of $title (" + hm(t.record.fullStartMillis, tz) + ")" + suffix, SearchDomain.Kind.Option, listOf(e), depth)
                else DragChoiceRow(owner + "@" + t.record.fullStartMillis, "top of $title (" + hm(t.record.fullStartMillis, tz) + ")", SearchDomain.Kind.IntervalBound, listOf(e), depth)
            DragEditKind.Bottom ->
                if (near) DragChoiceRow("", "bottom of $title (" + hm(t.record.fullEndMillis, tz) + ")" + suffix, SearchDomain.Kind.Option, listOf(e), depth)
                else DragChoiceRow(owner + "@" + t.record.fullEndMillis, "bottom of $title (" + hm(t.record.fullEndMillis, tz) + ")", SearchDomain.Kind.IntervalBound, listOf(e), depth)
            DragEditKind.Left -> DragChoiceRow("", "left side of " + intervalName(t) + suffix, SearchDomain.Kind.Option, listOf(e), depth)
            DragEditKind.Right -> DragChoiceRow("", "right side of " + intervalName(t) + suffix, SearchDomain.Kind.Option, listOf(e), depth)
        }
    }
    fun tree(edits: List<DragEdit>, depth: Int, suffix: String) {
        for (g in dragEditGroups(edits)) {
            if (g.edits.size == 1) {
                add(editRow(g.edits.single(), depth, suffix, alone = true))
                continue
            }
            val header = intervalId(g.target) + suffix
            val near = suffix.isNotEmpty()
            add(
                DragChoiceRow(
                    if (near) "" else intervalId(g.target),
                    intervalName(g.target) + suffix,
                    if (near) SearchDomain.Kind.Option else SearchDomain.Kind.Interval,
                    g.edits, depth, expands = header,
                ),
            )
            if (header in state.expanded) g.edits.forEach { add(editRow(it, depth + 1, suffix, alone = false)) }
        }
    }
    tree(state.exact, 0, "")
    if (state.near.isNotEmpty()) {
        add(DragChoiceRow("", NEAR_GROUP, SearchDomain.Kind.Option, state.near, 0, expands = NEAR_GROUP))
        if (NEAR_GROUP in state.expanded) tree(state.near, 1, " — a little elsewhere")
    }
    return out
}

/** The group of the edits a press a little elsewhere would have been on. */
internal const val NEAR_GROUP: String = "if the press had been a little elsewhere"

/**
 * **P** — a Search window, as every list of the app (docs/general/window_row.md): its rows given by the press
 * ([dragChoiceRows]), its configuration the context [ContextDomain.CALENDAR_DRAG_CHOICE]'s, which has the display mode
 * "user drag on calendar option" on, so each row has a check box and an arrow. A group's own control expands it. The
 * arrow's pop-up says more of the row's edits ([DragEditOptions]). Not focusable: it opens under a press that is dragging.
 */
@Composable
internal fun CalendarDragChoiceMenu(state: DragChoiceState?, tz: TimeZone, offset: DpOffset, onDismiss: () -> Unit) {
    val rows = state?.let { dragChoiceRows(it, tz) }.orEmpty()
    val byId = rows.associateBy { it.id }
    // The name is [ContextDomain.CALENDAR_DRAG_CHOICE], written out: `CheckBoxListTest` reads the drop-downs off the code.
    OptionSearchMenu("calendar drag choice",
        open = state != null,
        onDismiss = onDismiss,
        focusable = false,
        atPointer = true,
        offset = offset,
        options = SearchOptions(
            options = rows.map { it.id to it.name },
            checked = state?.let { s -> rows.filter { r -> r.edits.isNotEmpty() && r.edits.all { it.id in s.checked } }.mapTo(HashSet()) { it.id } },
            onClick = { id -> byId[id]?.let { row -> state?.toggle(row.edits) } },
            onSelectAll = { ids -> state?.toggle(ids.mapNotNull(byId::get).flatMap { it.edits }.distinctBy { it.id }) },
            rowKinds = rows.filter { it.kind != SearchDomain.Kind.Option }.associate { it.id to it.kind },
            dragOnCalendar = true,
            // A group's control: expands it into its edits. A control of the row, so a press on it is no check.
            trailing = { id ->
                val row = byId[id]
                val group = row?.expands
                if (state == null || group == null) null
                else {
                    {
                        val open = group in state.expanded
                        Text(
                            (if (open) "▾ " else "▸ ") + row.edits.size + " edits",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .clickable { state.expanded = if (open) state.expanded - group else state.expanded + group },
                        )
                    }
                }
            },
            // The depth of a row in the tree, before its name.
            leading = { id ->
                val depth = byId[id]?.depth ?: 0
                if (depth > 0) androidx.compose.foundation.layout.Spacer(Modifier.width((14 * depth).dp))
            },
            hoverPopup = { id ->
                val row = byId[id]
                if (state == null || row == null || row.edits.isEmpty()) null
                else { { DragEditOptionsPopup(state, row, tz) } }
            },
        ),
    )
}

/**
 * The arrow's pop-up (*"to specify things even more (e.g. if moving an interval of element, only move a part of it;
 * enable or not sticking to other bounds nearby when dragging etc…)"*): what it says is said of every edit of its row.
 */
@Composable
private fun DragEditOptionsPopup(state: DragChoiceState, row: DragChoiceRow, tz: TimeZone) {
    val first = state.options[row.edits.first().id] ?: DragEditOptions()
    fun write(change: (DragEditOptions) -> DragEditOptions) {
        state.options = state.options + row.edits.associate { e -> e.id to change(state.options[e.id] ?: DragEditOptions()) }
    }
    val block = row.edits.firstOrNull { it.kind == DragEditKind.Block }
    Surface(tonalElevation = 3.dp, shape = MaterialTheme.shapes.small) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactSwitch(checked = first.stick, onCheckedChange = { on -> write { it.copy(stick = on) } })
                NoteText("Stick to the bounds nearby", color = MaterialTheme.colorScheme.onSurface)
            }
            if (block != null) {
                val r = block.target.record
                NoteText("Move only a part of " + r.title.ifBlank { "(untitled)" } + " (" + hm(r.fullStartMillis, tz) + "–" + hm(r.fullEndMillis, tz) + "):", color = MaterialTheme.colorScheme.onSurface)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NoteText("from")
                    CalendarInstantField(first.partStartMillis ?: r.fullStartMillis) { at -> write { it.copy(partStartMillis = at) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NoteText("to")
                    CalendarInstantField(first.partEndMillis ?: r.fullEndMillis) { at -> write { it.copy(partEndMillis = at) } }
                }
            }
        }
    }
}

/**
 * What a held edit drags: each record of its interval, by the edge it is held by (absent: the whole record) — a part of
 * it where its arrow said only a part ([DragEditOptions.partOf], [PlacedRecord.movedPart]). An interval with both its
 * top and its bottom held moves whole.
 */
internal fun dragHeldOf(
    edits: List<DragEdit>,
    options: Map<String, DragEditOptions>,
): Triple<List<PlacedRecord>, Map<String, CalendarEdge>, Set<String>> {
    val held = ArrayList<PlacedRecord>()
    val edges = HashMap<String, CalendarEdge>()
    val sticks = HashSet<String>()
    for ((_, ofTarget) in edits.filter { it.side == null }.groupBy { it.target.key }) {
        val target = ofTarget.first().target
        val kinds = ofTarget.mapTo(HashSet()) { it.kind }
        val whole = DragEditKind.Block in kinds || (DragEditKind.Top in kinds && DragEditKind.Bottom in kinds)
        val blockEdit = ofTarget.firstOrNull { it.kind == DragEditKind.Block }
        val stick = ofTarget.any { options[it.id]?.stick == true }
        for (r in target.records) {
            val part = blockEdit?.let { options[it.id]?.partOf(r.fullStartMillis, r.fullEndMillis) }
            val rec =
                if (part == null) r
                else {
                    val (a, b) = part
                    r.copy(
                        movedPart = true, entryId = null, entryIds = emptyList(),
                        startHour = r.startHour + (a - r.fullStartMillis) / 3_600_000f,
                        endHour = r.endHour - (r.fullEndMillis - b) / 3_600_000f,
                        fullStartMillis = a, fullEndMillis = b,
                    )
                }
            val key = calendarDragKey(rec)
            held += rec
            if (stick) sticks += key
            if (!whole) edges[key] = if (DragEditKind.Top in kinds) CalendarEdge.Start else CalendarEdge.End
        }
    }
    return Triple(held, edges, sticks)
}
