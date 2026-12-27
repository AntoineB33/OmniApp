package org.example.project.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.state.SchedulerState

/**
 * **"Blocks on the calendar"** (user rule 2026-10-11): *"replace the current button with a drop-down list showing all
 * the blocks (with check boxes and a select all). When the user clicks on one, it is added under 'Blocks on the
 * calendar' as two fields (start and end date/time). The user can edit them, which updates the calendar. A remove
 * button allows the user to remove all the blocks displayed here."*
 *
 *  - the DROP-DOWN lists every block the added elements have on the calendar ([SearchDomain.blocksOfAdded]: what a
 *    hand placed — a task's panel, a period, a reminder's tag, a ring moved there), the app's one check-box list, whose
 *    first entry is its "Select all";
 *  - each CHECKED block stands under it as its name and its start and end — a day and a time each, the fields
 *    "Add to the calendar" states its own with. An edit is written at once through the block's own intent
 *    ([SearchDomain.blockEditIntent]: the edit a drag of it would commit), so the calendar follows and Ctrl+Z walks
 *    it. A tag and a ring are an instant: one day-and-time, and an isolated ring keeps its day (an alarm rings at a
 *    time of day);
 *  - "Remove" takes the blocks shown here OFF THE CALENDAR ([SearchDomain.blockRemoveIntents]) and empties the list.
 *
 * Which blocks are checked is this Search window's ([SearchDomain.Config.pickedBlocks], local view state). It
 * replaced the "Search the blocks" button, which opened another Search window on the same blocks.
 */
@Composable
internal fun CalendarBlocksEditor(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    config: SearchDomain.Config,
    onConfigChange: (SearchDomain.Config) -> Unit,
    handlers: AddedActionHandlers,
    run: (SearchDomain.AddedCommand) -> Unit,
    nowMillis: () -> Long,
) {
    val tz = TimeZone.currentSystemDefault()
    val today = localOf(nowMillis(), tz).date
    // Anomaly 2026-10-11: a pattern repeats for ever (the Sleep schedule's nights, a repeating panel), so its
    // occurrences are listed over a stretch from today on, which grows as the list is scrolled to its bottom.
    val patternsFrom = remember { instantOf(today, 0, tz) }
    var patternDays by remember { mutableStateOf(PATTERN_DAYS_STEP) }
    // The Inactivity bands as the calendar draws them on the days it shows (where they are worked out, `App.kt`).
    val bands = drawnInactivityBands(LocalCalendarElementDrag.current.columns.values.flatMap { it.records() })
    // (read again when the account or the stretch changes, not at every recomposition: the breaks are a walk of the line)
    val blocks =
        remember(state, added, patternDays, bands) {
            SearchDomain.blocksOfAdded(
                state, added, tz, patternsFrom, patternsFrom + patternDays * DAY_MILLIS,
                nowMillis(), org.example.project.scheduler.state.SchedulerReducer.frozenScreenBreaks(), bands,
            )
        }
    val endless = blocks.any(SearchDomain::blockIsOfPattern)
    val byId = blocks.associateBy { it.id }
    val checked = config.pickedBlocks.filterTo(LinkedHashSet()) { it in byId }
    val shown = blocks.filter { it.id in checked }
    fun hm(minutes: Int) = (minutes / 60).toString().padStart(2, '0') + ":" + (minutes % 60).toString().padStart(2, '0')
    // Where the calendar draws a rule's period cut, the span it is drawn over (set below, once the records are read).
    var drawnRangeOf: (SearchDomain.CalendarBlock) -> org.example.project.scheduler.model.TaskTimeRange? = { null }
    fun label(id: String): String {
        val block = byId[id] ?: return id
        val drawnAt = drawnRangeOf(block)
        val from = localOf(drawnAt?.startEpochMillis ?: block.startMillis, tz)
        val to = localOf(drawnAt?.endEpochMillis ?: block.endMillis, tz)
        val hours =
            if (!SchedulerDomain.isPoint(block.startMillis, block.endMillis)) hm(from.hour * 60 + from.minute) + "–" + hm(to.hour * 60 + to.minute)
            else hm(from.hour * 60 + from.minute)
        return block.name.ifBlank { "(untitled)" } + "  " + from.date + " " + hours
    }
    fun write(block: SearchDomain.CalendarBlock, start: Long, end: Long) {
        val intent = SearchDomain.blockEditIntent(state, block, start, end, nowMillis(), tz) ?: return
        // An occurrence of a pattern leaves it as it is edited and is a block of its own from there: it stays listed.
        val after = SearchDomain.blockIdAfterEdit(state, block)
        if (after != block.id) onConfigChange(config.copy(pickedBlocks = config.pickedBlocks - block.id + after))
        run(SearchDomain.AddedCommand.Raw(intent))
    }
    // The checked blocks as the calendar DRAWS them on the days it shows — what the drag button holds.
    val drag = LocalCalendarElementDrag.current
    val drawn = drag.columns.values.flatMap { it.records() }
    fun recordOf(block: SearchDomain.CalendarBlock): PlacedRecord? {
        val ring = SearchDomain.blockRingId(block)
        return drawn.firstOrNull { r ->
            when {
                r.layer != null -> false
                block.derivedKind == org.example.project.scheduler.domain.PeriodKinds.SLEEP ->
                    r.sleep && r.fullStartMillis < block.endMillis && block.startMillis < r.fullEndMillis
                block.derivedKind != null ->
                    !r.sleep && !r.screenBreak && r.restrictiveKind == block.derivedKind && r.fullStartMillis == block.startMillis
                ring != null -> r.alarm && r.entryId == ring
                else -> r.entryId == block.id || block.id in r.entryIds
            }
        }
    }
    val held = shown.mapNotNull(::recordOf).distinctBy(::calendarDragKey)
    // Anomaly 2026-10-11 (*"I still have the Sleep block starting today at 5:15, even though in the calendar it
    // starts at now line"*): a period a RULE lays is listed over the span the rule gives it, and the calendar draws
    // it CUT — a night gives way to a line at a screen, so tonight's starts at the line. Where the calendar draws
    // the block, the row and the list read the span it is drawn over ([PlacedRecord.fullStartMillis]), which is what
    // "on the calendar" means; off the days it shows, the rule's span is all there is to read.
    fun drawnRange(block: SearchDomain.CalendarBlock): org.example.project.scheduler.model.TaskTimeRange? {
        val kind = block.derivedKind ?: return null
        // The pieces the calendar draws of THIS occurrence: a night is cut under its own id; an hour before bed has
        // none, and is the piece of its kind inside the rule's span ([SearchDomain.blockDrawnSpan] keeps those).
        val pieces =
            drawn.filter { r ->
                r.layer == null &&
                    if (kind == org.example.project.scheduler.domain.PeriodKinds.SLEEP) r.sleep && r.entryId == block.id
                    else !r.sleep && !r.screenBreak && r.restrictiveKind == kind
            }.map { org.example.project.scheduler.model.TaskTimeRange(it.fullStartMillis, it.fullEndMillis) }
        return SearchDomain.blockDrawnSpan(block, pieces)
    }
    drawnRangeOf = ::drawnRange
    // Anomaly 2026-10-11 (*"The date/time of the start/end of a block doesn't update as it gets changed in the
    // calendar"*), its first half: WHILE a block is held on the calendar nothing is saved — the calendar draws where
    // a release would put it — so the fields read where the hand has it, not the stored span: the block the calendar
    // holds by its own gesture ([CalendarElementDrag.heldInCalendar]), or the ones a "Drag on the calendar" button
    // carries, each moved by the same time.
    fun liveRange(block: SearchDomain.CalendarBlock): org.example.project.scheduler.model.TaskTimeRange? {
        val key = recordOf(block)?.let(::calendarDragKey) ?: return null
        drag.heldInCalendar?.let { hold -> if (calendarDragKey(hold.block) == key) return hold.range }
        if (drag.blocks.any { calendarDragKey(it) == key }) {
            return org.example.project.scheduler.model.TaskTimeRange(block.startMillis + drag.deltaMillis, block.endMillis + drag.deltaMillis)
        }
        return null
    }
    // …and its second half: a release can give the block ANOTHER identity — a night of the Sleep schedule dragged
    // away is a period of the user's from there, an occurrence of a repeating panel a panel of its own, several
    // panels drawn as one block a new panel — and the row, kept by the old id, then showed nothing new (or left).
    // A checked block that is gone at the very change a block of the same element appears is that block, moved:
    // it stays checked under its new id ([SearchDomain.pickedBlocksFollowing]).
    val seen = remember { mutableStateOf<List<SearchDomain.CalendarBlock>>(emptyList()) }
    val followed = SearchDomain.pickedBlocksFollowing(config.pickedBlocks, seen.value, blocks)
    androidx.compose.runtime.SideEffect {
        seen.value = blocks
        if (followed != config.pickedBlocks) onConfigChange(config.copy(pickedBlocks = followed))
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CheckBoxDropDown("calendar blocks",
                options = blocks.map { it.id },
                checked = checked,
                face =
                    when (shown.size) {
                        0 -> if (blocks.isEmpty()) "no block" else "choose blocks…"
                        1 -> label(shown.single().id)
                        else -> "${shown.size} blocks"
                    },
                label = ::label,
                onChange = { onConfigChange(config.copy(pickedBlocks = it)) },
                modifier = Modifier.width(260.dp),
                // More of a pattern's occurrences as the list is scrolled to its bottom — up to a few years ahead.
                onNearEnd = if (endless && patternDays < PATTERN_DAYS_MAX) ({ patternDays += PATTERN_DAYS_STEP }) else null,
            )
            FrameButton(if (shown.size > 1) "Remove ${shown.size}" else "Remove", enabled = shown.isNotEmpty()) {
                SearchDomain.blockRemoveIntents(state, shown).forEach { run(SearchDomain.AddedCommand.Raw(it)) }
                onConfigChange(config.copy(pickedBlocks = emptySet()))
            }
            // User rule 2026-10-11: the drag is this button — held, the checked blocks follow the pointer over the
            // calendar ([HeldDragButton]); it was an action of its own ("Drag on the calendar").
            HeldDragButton(held, held.minOfOrNull { it.fullStartMillis }, "Drag on the calendar") { handlers.onDragOnCalendar() }
        }
        if (shown.isNotEmpty() && held.size < shown.size) {
            NoteText(
                if (held.isEmpty()) "To drag them, show their days on the calendar."
                else "${held.size} of the ${shown.size} are on the days the calendar shows: those are the ones dragged.",
            )
        }
        for (block in shown) {
            // What a field remembers while it is typed in belongs to the block, not to its place in the list.
            androidx.compose.runtime.key(block.id) {
                val live = liveRange(block)
                val drawnAt = drawnRange(block)
                // What an edit of ONE field keeps of the other: the span the row reads at rest.
                val restStart = drawnAt?.startEpochMillis ?: block.startMillis
                val restEnd = drawnAt?.endEpochMillis ?: block.endMillis
                val shownStart = live?.startEpochMillis ?: restStart
                val shownEnd = live?.endEpochMillis ?: restEnd
                CalendarBlockFields(block, shownStart, shownEnd, restStart, restEnd, today, tz) { start, end -> write(block, start, end) }
                SearchDomain.blockPanel(state, block)?.takeIf { it.taskId != null && !it.chore && !it.isRestrictivePeriod }?.let { panel ->
                    BlockPercentField(panel.presence) { presence ->
                        run(SearchDomain.AddedCommand.Raw(org.example.project.scheduler.state.SchedulerIntent.SetPanelPresence(mapOf(block.id to presence))))
                    }
                }
            }
        }
    }
}

/**
 * `docs/scheduler/scheduler requirements.md`: an interval of an element has a percentage — the one of a task's block, as
 * a number out of 100; empty where none is stated ([org.example.project.scheduler.model.TaskPanel.presence]).
 */
@Composable
private fun BlockPercentField(presence: Double?, onChange: (Double?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        NoteText("percentage", color = MaterialTheme.colorScheme.onSurface)
        Box(Modifier.width(110.dp)) {
            CommitTextField(presence?.let(::blockPercentText).orEmpty(), placeholder = "none", enabled = true) { text ->
                percentOf(text)?.let { onChange(it.takeIf { p -> p > 0.0 }) }
            }
        }
        NoteText("%", color = MaterialTheme.colorScheme.onSurface)
    }
}

/** A fraction as its percentage, to the hundredth. */
internal fun blockPercentText(presence: Double): String {
    val hundredths = kotlin.math.round(presence * 10_000).toLong()
    val decimals = (hundredths % 100).toString().padStart(2, '0').trimEnd('0')
    return (hundredths / 100).toString() + if (decimals.isEmpty()) "" else ".$decimals"
}

/** What a typed percentage states: a fraction in (0, 1], 0 for an emptied field (no statement), null where it is no percentage. */
internal fun percentOf(text: String): Double? {
    val typed = text.trim().removeSuffix("%").trim().replace(',', '.')
    if (typed.isEmpty()) return 0.0
    return typed.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 100.0 }?.div(100.0)
}

/** How many more days of a pattern's occurrences each scroll to the bottom of the list brings, and the most listed. */
private const val PATTERN_DAYS_STEP: Int = 30
private const val PATTERN_DAYS_MAX: Int = 3 * 365
private const val DAY_MILLIS: Long = 86_400_000L

/**
 * **One block of the calendar as its fields**: its name, then where it starts and where it ends — a day and a time
 * each, an instant (a ring, a reminder's tag) on one line. The ONE drawing of a block off the calendar: the rows of
 * "Blocks on the calendar" and the exceptions a configuration lists ([PatternExceptionsNote], user rule 2026-10-11:
 * *"The exception block must be displayed the same way an occurence block is displayed under 'Blocks on the
 * calendar'"*).
 *
 * [shownStart]/[shownEnd] is what the fields read (a block held on the calendar reads where the hand has it);
 * [restStart]/[restEnd] what an edit of ONE field keeps of the other. [write] takes the block's new span.
 */
@Composable
internal fun CalendarBlockFields(
    block: SearchDomain.CalendarBlock,
    shownStart: Long,
    shownEnd: Long,
    restStart: Long,
    restEnd: Long,
    today: kotlinx.datetime.LocalDate,
    tz: TimeZone,
    write: (start: Long, end: Long) -> Unit,
) {
    val from = localOf(shownStart, tz)
    val instant = SearchDomain.blockIsInstant(block)
    val fixedDay = SearchDomain.blockKeepsItsDay(block)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            block.name.ifBlank { "(untitled)" },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NoteText(if (instant) "at" else "starts", color = MaterialTheme.colorScheme.onSurface)
            DayField(from.date, "day", today, enabled = !fixedDay) { date ->
                val start = instantOfSecond(date, secondOfDay(from), tz)
                write(start, start + (restEnd - restStart))
            }
            // The start moved: the block keeps its END (it is the start field that was edited), unless
            // that would leave it no length — then it keeps its length.
            // A point is moved as it is.
            val point = SchedulerDomain.isPoint(restStart, restEnd)
            fun moveStart(start: Long) = write(start, if (instant) start else restEnd.takeIf { it > start && !point } ?: (start + (restEnd - restStart)))
            // To the second, as the calendar draws the block (user rule 2026-10-14).
            TimeOfDaySecondsField(
                secondOfDay(from),
                enabled = true,
                blank = "HH:MM:SS",
                // A step past midnight is the next day's (or the day before's): the block's times are instants.
                onNudge = { delta -> moveStart(shownStart + delta) },
            ) { seconds ->
                moveStart(instantOfSecond(from.date, seconds, tz))
            }
            // User rule 2026-10-18: where the calendar was right-clicked — a block that keeps its day keeps it.
            InstantButtons { at ->
                moveStart(if (fixedDay) instantOfSecond(from.date, secondOfDay(localOf(at, tz)), tz) else at)
            }
        }
        if (!instant) {
            val to = localOf(shownEnd, tz)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                NoteText("ends", color = MaterialTheme.colorScheme.onSurface)
                DayField(to.date, "day", today, enabled = true) { date ->
                    write(restStart, instantOfSecond(date, secondOfDay(to), tz))
                }
                TimeOfDaySecondsField(
                    secondOfDay(to),
                    enabled = true,
                    blank = "HH:MM:SS",
                    onNudge = { delta -> write(restStart, shownEnd + delta) },
                ) { seconds ->
                    write(restStart, instantOfSecond(to.date, seconds, tz))
                }
                InstantButtons { at -> write(restStart, at) }
            }
        }
    }
}

/**
 * `calendar requirements.md`: *"Any interval of element can be associated with a category"* — **the Inactivity bands
 * among [drawn]**, what the calendar draws: a band no panel holds (one the user placed is listed as theirs), whole
 * ([PlacedRecord.fullStartMillis]: a band crossing midnight is one), never one open-ended into the past ("∞", its start
 * is no instant).
 */
internal fun drawnInactivityBands(drawn: List<PlacedRecord>): List<org.example.project.scheduler.model.TaskTimeRange> =
    drawn.filter { it.inactivity && it.layer == null && !it.sleep && !it.screenBreak && it.entryId == null && it.entryIds.isEmpty() && !it.openStart }
        .map { org.example.project.scheduler.model.TaskTimeRange(it.fullStartMillis, it.fullEndMillis) }
        .distinct()
