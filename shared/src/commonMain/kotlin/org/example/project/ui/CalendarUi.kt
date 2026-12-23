package org.example.project.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed as pointerCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed as pointerMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.Month
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.example.project.OmniPage
import org.example.project.perf.Perf
import org.example.project.scheduler.domain.CalendarElements
import org.example.project.scheduler.domain.DynamicPeriods
import org.example.project.scheduler.domain.PeriodKindConfig
import org.example.project.scheduler.domain.PeriodKinds
import org.example.project.scheduler.domain.NewElementDefaults
import org.example.project.scheduler.domain.SchedulerDomain
import org.example.project.scheduler.model.AlertSettings
import org.example.project.scheduler.model.CellId
import org.example.project.scheduler.model.ChoreEntry
import org.example.project.scheduler.model.ChoreRecurrenceUnit
import org.example.project.scheduler.model.PanelPins
import org.example.project.scheduler.model.TaskId
import org.example.project.scheduler.model.TaskTimeRange
import org.example.project.scheduler.platform.GlobalShortcut
import org.example.project.scheduler.platform.GlobalShortcutBindings
import org.example.project.scheduler.platform.ShortcutBinding
import org.example.project.scheduler.state.CalendarEdge
import org.example.project.scheduler.state.HistoryCategory
import org.example.project.scheduler.state.chords
import org.example.project.scheduler.state.HistoryChord
import org.example.project.scheduler.state.HistorySource
import org.example.project.scheduler.state.HistoryUnit
import org.example.project.scheduler.state.HistoryWindow
import org.example.project.scheduler.state.SchedulerRunEntry
import org.example.project.scheduler.state.NotificationLogEntry
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SupabaseUsageEntry
import org.example.project.scheduler.state.SchedulerHistories
import org.example.project.scheduler.platform.VoiceUtterance
import org.example.project.scheduler.platform.speak
import org.example.project.scheduler.platform.writeSystemClipboardText
import org.example.project.scheduler.ui.contextMenuModifier

/** PRD §7: visual language shared by the lateral menu and the calendar. */
internal object CalColors {
    val accent = Color(0xFF1A73E8) // Google-blue accent
    val today = Color(0xFFE8F0FE)
    val now = Color(0xFFD93025)
    val grid = Color(0xFFDADCE0)
    val menuBackground = Color(0xFFF8F9FA)
    val muted = Color(0xFF5F6368)
    /** PRD §18 Alarms: a ring marker, deliberately unlike the blue task/reminder chips — it is not work. */
    val alarm = Color(0xFFE8710A)
    /**
     * PRD §8: the outline of a restrictive period a **repeating rule** laid (the §17 sleep windows and the
     * wind-down hours), against [accent] for the one the USER placed. One axis, two answers: the colour of a
     * period's outline says who put it there and nothing else.
     */
    val pattern = Color(0xFFF29900)
    // PRD §8 (uniform blocks): every calendar period — record, scheduled, or manual — is drawn in this
    // single colour, with no visual distinction between auto-calculated and manually-added tasks.
    val event = Color(0xFF1A73E8) // Google-blue calendar event
}

/**
 * PRD §8: the width of the accent-blue outline a **user-placed** block wears ([CalendarBlockBody]) — one step
 * up from the 1 dp every other block is drawn with, so the outline reads as an outline on a task whose own
 * colour is already close to the accent.
 */
private val USER_PLACED_BORDER_DP = 2.dp

/**
 * PRD §8: **the colour an outline is drawn in**, or `null` for a block that wears none of its own (it then
 * keeps the plain 1 dp border in its own colour). The one reading of
 * [SchedulerDomain.PanelOutline] on the drawing side, so the grid, the sleep bands and the wind-down bands
 * cannot answer it differently from one another.
 */
private fun outlineColor(outline: SchedulerDomain.PanelOutline): Color? = when (outline) {
    SchedulerDomain.PanelOutline.None -> null
    SchedulerDomain.PanelOutline.User -> CalColors.accent
    SchedulerDomain.PanelOutline.Pattern -> CalColors.pattern
    SchedulerDomain.PanelOutline.Dynamic -> CalColors.muted
}

/**
 * PRD §8 (user rule 2026-10-05): **the blue and the orange outlines are above every other outline of the calendar** —
 * a hand's and a rule's, the two that say somebody STATED this. Whether [outline] is one of them: the column then
 * draws it in its last pass, over the panels and over the grey outline of a break (see the day column's "outline
 * pass"); the grey of a dynamic period and a block's plain border stay where their element is drawn.
 */
internal fun outlineOnTop(outline: SchedulerDomain.PanelOutline): Boolean =
    outline == SchedulerDomain.PanelOutline.User || outline == SchedulerDomain.PanelOutline.Pattern

private val WEEKDAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val WEEKDAY_INITIAL = listOf("M", "T", "W", "T", "F", "S", "S")

/**
 * PRD §8 Task record / §9 scheduled task: one calendar period tagged with the task [title] (written
 * on the panel and shown on hover). [scheduled] is false for a period the user already did (§8 record, green) and true for the
 * scheduler's current "task to do now" (§9, drawn the same way in a distinct colour). Built from the
 * Task Tree and passed down from [App].
 */
data class CalendarRecord(
    val title: String,
    val range: TaskTimeRange,
    val scheduled: Boolean = false,
    /** PRD §8 a calendar panel (auto or user-authored), as opposed to a green task-record block. */
    val manual: Boolean = false,
    /** Identity of the backing [org.example.project.scheduler.model.TaskPanel] (panels only). */
    val entryId: String? = null,
    /**
     * PRD §8 same-task merge: the ids of every panel fused into this displayed block (consecutive
     * same-task, same-pin panels are shown as one). Holds one id for an unmerged panel and is empty for
     * a green task-record block. Interactions on a merged block act on all of these at once.
     */
    val entryIds: List<String> = emptyList(),
    /**
     * `docs/scheduler/calendar_requirements.md`: the categories the interval(s) of this block carry, by title
     * ([org.example.project.scheduler.model.TaskPanel.categoryIds]) — a label the hover bubble names.
     */
    val categories: List<String> = emptyList(),
    val taskId: TaskId? = null,
    /** PRD §9 whether the backing panel is pinned (seeds the edit-window pin toggle). */
    val pinned: Boolean = false,
    /** PRD §8 the backing panel's four pin dimensions (head panel for a merged block); seeds the edit-window switches. */
    val pins: PanelPins = PanelPins(),
    /**
     * PRD §8: **who put this block here** ([org.example.project.scheduler.domain.SchedulerDomain.panelOutline]) —
     * the USER (a panel added from the menu, one of the scheduler's own since dragged or resized, a period
     * drawn by hand) or a repeating RULE (the §17 sleep windows and the wind-down hours they imply). It is
     * what the outline's colour says — blue and orange respectively — and it is a fact about the backing
     * panel, never a reading of how the block happens to be drawn.
     */
    val outline: SchedulerDomain.PanelOutline = SchedulerDomain.PanelOutline.None,
    /** PRD §8 Overlap Mode: horizontal weight of the backing panel (head panel for a merged block). */
    val layoutWeight: Double = 1.0,
    /** The percentage the block is on the line at, a fraction, where one was stated ([org.example.project.scheduler.model.TaskPanel.presence]). */
    val presence: Double? = null,
    /** PRD §14 Reminders: a zero-duration, checkable tag (not a height-proportional panel). */
    val reminder: Boolean = false,
    /** PRD §14 Reminders: whether this reminder tag has been checked off (done). */
    val checked: Boolean = false,
    /** PRD §14 Reminders: epoch millis at which the tag was checked (freeze point), or null while unchecked. */
    val checkedAtMillis: Long? = null,
    /** PRD §15 Screen breaks: a periodic screen break, drawn as a time-positioned band spanning its real duration. */
    val screenBreak: Boolean = false,
    /**
     * PRD §18 Alarms: one ring of an alarm, drawn as a zero-duration marker at its instant (like a reminder
     * tag, but not checkable — an alarm is not a task, it just goes off). One record per occurrence, so an
     * everyday alarm draws on each day of the week the calendar shows.
     */
    val alarm: Boolean = false,
    /**
     * PRD §18 Timers: set alongside [alarm] when the ring being marked is a TIMER's rather than an alarm's.
     * It is the same marker on the same path — a timer draws its due instant exactly the way an alarm draws
     * one — and this bit decides only which of the two the icon says it is, mirroring `ArmedAlarm.timer`,
     * the one distinguishing bit that travels with an armed ring. Meaningless on its own.
     */
    val timer: Boolean = false,
    /** The user's sleep window, drawn as a labeled greyed band behind the task blocks. */
    val sleep: Boolean = false,
    /**
     * PRD §8 inactivity period: a stretch where the scheduler places nothing. Three things are
     * one concept here — the user's hand-added inactivity periods, the §17 sleep windows (an inactivity
     * period labelled "Sleep", which also sets [sleep]) and the closed heads of the §15 screen breaks (drawn
     * by the break's own band). A user-authored panel carries an [entryId] and is a real, removable block.
     */
    val inactivity: Boolean = false,
    /**
     * PRD §8 calendar LAYERS: when set, this record is not a panel at all but one region of one decorative
     * layer — the oblique-line hatch saying "no computer was unlocked" or (opposite slope) "no phone was
     * unlocked". Layers are drawn ACROSS the day column over whatever else is there, displacing nothing; a
     * region carrying both layers is a no-screen period. Display-only: no [entryId], never interactive.
     */
    val layer: SchedulerDomain.ActivityLayer? = null,
    /**
     * this region is [layer]'s **fake** half — "not on a
     * computer" / "not on a phone", a device of that kind unlocked and declared away. Drawn with the
     * fake kind's own drawing ([PeriodKinds.fakeLayerKind], dotted obliques by default) and named by it in the bubble.
     * It is also every stretch the user stated the real layer over while the OS saw the device unlocked
     * (`SchedulerDomain.declaredLayerRegions`): "not on a computer" IS the dotted oblique lines (user, 2026-10-01), so
     * there is no dotted copy of the real layer.
     */
    val layerFake: Boolean = false,
    /**
     * PRD §8/§9 no-screen period: a user-authored "No screen" panel, drawn as a decorative hatched block
     * (a pattern over the real panels). Off-screen tasks schedule inside it; on-screen tasks never do.
     */
    val noScreen: Boolean = false,
    /**
     * `side-dev/README.md` § *Restrictive Period*: **which KIND of period this block is**, or blank for
     * anything that is not one (a task panel, a reminder tag, a layer region).
     *
     * [noScreen] and [inactivity] beside it are the two DRAWINGS — no fill and hatched, or grey — and a
     * kind maps onto one of them ([org.example.project.App] does that mapping once, where the record is
     * built). This field is the period's identity rather than its paint: it is what the contextual menu's
     * "Edit" hands [PeriodEditWindow] so the window can name the period the user is editing, and a kind
     * the account defined has no flag of its own to be recognised by.
     */
    val restrictiveKind: String = "",
    /**
     * PRD §15: for a [screenBreak] band, the period kind the break IS (`inactivity` for the 20-second look-away,
     * the 5-/15-minute break kinds for the rest poses) — what a task must have no resilience to for the break
     * to cut a hole in its panel ([layoutWithBreakHoles]). Kept apart from [restrictiveKind], which is the
     * identity of a period the "edit…" chooser can open; a break is not one. Blank on everything else.
     */
    val breakKind: String = "",
    /**
     * PRD §12: this derived Inactivity/No-screen band is open-ended into the past — nothing precedes it, so
     * the inactivity extends indefinitely back (its rendered start is only the display floor, not a real
     * boundary). The hover bubble / phone menu then shows "∞" as the start instead of a wall-clock time.
     */
    val openStart: Boolean = false,
    /**
     * this task panel is part of a schedule the
     * scheduler has **not made definitive** — it reaches past the definitive-schedule front, where a later set
     * of rules may still say something else ([SchedulerDomain.isProvisionalPanel]). Drawn with BLURRED EDGES:
     * the block is there, its bounds are not settled. False for everything below the front, and for every
     * panel that is not the fill's own answer (pinned, hand-drawn, a period, a record).
     */
    val provisional: Boolean = false,
    /**
     * ADR 0009: this record's START follows the now-line — it is `now + a` until the next boundary the rules
     * name, not a fixed instant (a pose the line drags, the panel resuming after it). Derived by
     * [withLineMotion] from two readings of the display derivation; false for everything built by hand.
     */
    val startFollowsLine: Boolean = false,
    /** ADR 0009: this record's END follows the now-line (the panel growing behind it, a live band). */
    val endFollowsLine: Boolean = false,
)

/** A [CalendarRecord] clipped to a single day, as start/end hour-of-day fractions in `[0, 24]`. */
data class PlacedRecord(
    val title: String,
    val startHour: Float,
    val endHour: Float,
    val scheduled: Boolean,
    val manual: Boolean = false,
    val entryId: String? = null,
    /** PRD §8 same-task merge: every backing panel id of this (possibly merged) block. See [CalendarRecord.entryIds]. */
    val entryIds: List<String> = emptyList(),
    /**
     * `docs/scheduler/calendar_requirements.md`: the categories the interval(s) of this block carry, by title
     * ([org.example.project.scheduler.model.TaskPanel.categoryIds]) — a label the hover bubble names.
     */
    val categories: List<String> = emptyList(),
    val taskId: TaskId? = null,
    val pinned: Boolean = false,
    /** PRD §8 the backing panel's four pin dimensions; seeds the edit-window switches. */
    val pins: PanelPins = PanelPins(),
    /** PRD §8: who put this block here — the outline and its colour. See [CalendarRecord.outline]. */
    val outline: SchedulerDomain.PanelOutline = SchedulerDomain.PanelOutline.None,
    /** PRD §8 Overlap Mode: horizontal weight of the backing panel; drives [overlapLayout] widths. */
    val layoutWeight: Double = 1.0,
    /** The percentage the block is on the line at, a fraction, where one was stated ([org.example.project.scheduler.model.TaskPanel.presence]). */
    val presence: Double? = null,
    /** PRD §14 Reminders: a zero-duration, checkable tag rendered at [startHour] (not a draggable block). */
    val reminder: Boolean = false,
    /** PRD §14 Reminders: whether this reminder tag has been checked off (done). */
    val checked: Boolean = false,
    /** PRD §14 Reminders: epoch millis at which the tag was checked (freeze point), or null while unchecked. */
    val checkedAtMillis: Long? = null,
    /** PRD §15 Screen breaks: a periodic screen break rendered as a time-positioned band over [startHour, endHour]. */
    val screenBreak: Boolean = false,
    /** PRD §18 Alarms: one ring, rendered as a fixed-height marker at [startHour]. See [CalendarRecord.alarm]. */
    val alarm: Boolean = false,
    /** PRD §18 Timers: this ring is a timer's, not an alarm's. See [CalendarRecord.timer]. */
    val timer: Boolean = false,
    /** The user's sleep window, rendered as a labeled greyed band over [startHour, endHour]. */
    val sleep: Boolean = false,
    /** PRD §8: a grey period the scheduler places nothing in (hand-added, or a §17 sleep window). */
    val inactivity: Boolean = false,
    /** PRD §8: one region of one decorative layer ("no computer/phone unlocked"). See [CalendarRecord.layer]. */
    val layer: SchedulerDomain.ActivityLayer? = null,
    /** The fake half of [layer]. See [CalendarRecord.layerFake]. */
    val layerFake: Boolean = false,
    /** PRD §8/§9 no-screen period: a user-authored "No screen" panel, rendered as a hatched block. */
    val noScreen: Boolean = false,
    /** `side-dev/README.md`: which KIND of restrictive period this block is, blank if it is not one. */
    val restrictiveKind: String = "",
    /**
     * PRD §15: for a [screenBreak] band, the period kind the break IS (`inactivity` for the 20-second look-away,
     * the 5-/15-minute break kinds for the rest poses) — what a task must have no resilience to for the break
     * to cut a hole in its panel ([layoutWithBreakHoles]). Kept apart from [restrictiveKind], which is the
     * identity of a period the "edit…" chooser can open; a break is not one. Blank on everything else.
     */
    val breakKind: String = "",
    /** PRD §12: this derived band is open-ended into the past; the hover bubble shows "∞" as its start. */
    val openStart: Boolean = false,
    /**
     * § *Progressive Calculation*: this task panel reaches past the definitive-schedule front and is drawn with
     * blurred edges. See [CalendarRecord.provisional].
     */
    val provisional: Boolean = false,
    /** The entry's true (un-clipped) start/end, used to compute drag/resize targets and edit times. */
    val fullStartMillis: Long = 0L,
    val fullEndMillis: Long = 0L,
    /**
     * ADR 0009: [startHour] follows the now-line on THIS day — the record's start does
     * ([CalendarRecord.startFollowsLine]) and falls on this day rather than being clipped to its midnight.
     */
    val startFollowsLine: Boolean = false,
    /** ADR 0009: [endHour] follows the now-line on this day. See [startFollowsLine]. */
    val endFollowsLine: Boolean = false,
    /**
     * `calendar_requirements.md` § *drag in the calendar* (the arrow's *"only move a part of it"*): this record is a PART
     * of the interval it was cut from ([fullStartMillis]–[fullEndMillis] being the part), held to be moved alone — its
     * release leaves "x -> no A" where the part was and places the part as a block of its own ([calendarMoveOf]).
     */
    val movedPart: Boolean = false,
)

/**
 * A time of day as the hour-of-day fraction, **to the second** — the coarse reading, kept for what only has
 * to answer *which side of the line is this on*: the day-strip fraction, the now-line's own fallback while
 * nothing is sampling it, and the reminder tags' overdue test.
 *
 * It is NOT what places a band any more; see [hourOfDayExact], which [recordsForDay] reads. The zoom ceiling
 * exists so a 20-second look-away can be seen and hovered (ADR 0002), and at that zoom a minute is well over
 * a hundred pixels — reading a time to the minute there does not round it, it moves it, by up to 59 seconds.
 * The now-line was drawn that way, so everything the calendar placed truthfully (a band ending at `now`, the
 * elapsed part of the panel the now-line sits in) read as being on the wrong side of the line. The second is
 * the same mistake one order of magnitude down, and it is why the placements went below it too.
 */
internal fun LocalTime.hourOfDay(): Float = hour + minute / 60f + second / 3600f

/**
 * The same point, to the FULL resolution of the instant — the hour-of-day as a `Double`, sub-second remainder
 * included. **What the grid places by** ([recordsForDay]) and what the now-line itself is drawn at.
 *
 * *"the $now line$ moves continuously forward in time"*. At
 * the zoom ceiling an hour is [MAX_CALENDAR_ZOOM] x 48 dp, so one second is ~1.7 dp: anything read to the
 * second there advances in visible 1.7 dp jerks once a second. That bites twice —
 *  • the LINE, which is one number and can be placed as finely as the clock can be read: at the ceiling this
 *    moves it ~0.03 dp per frame, motion rather than steps (see [rememberFrameNowMillis], and note that the
 *    remaining pixel grid is crossed by DRAWING it sub-pixel, not by rounding to it);
 *  • and every bound PINNED to the line, which follows it affinely (a pose the line drags, the panel growing
 *    behind it, a live band ending at it). Those are recomputed only on the app's quantized display instant,
 *    so their step is at most the one pixel that instant is allowed to move by — but only if the value
 *    itself is exact. Floored to the second it was ~1.7 dp at the ceiling instead, whatever the resample did.
 *
 * A `Float` around 24 steps by ~7 ms, which is under 0.01 dp at that ceiling — fine for a band, not for the
 * line (which accumulates the multiply), so the line keeps the `Double` all the way to the pixel.
 */
internal fun LocalTime.hourOfDayExact(): Double = toNanosecondOfDay() / 3_600_000_000_000.0

/**
 * Where the now-line is drawn, in pixels down from the top of a day column — the one arithmetic step between
 * [hourOfDayExact] and the screen, kept out of the composable so it can be pinned by a test.
 *
 * It returns a `Float` and NOT an `Int` on purpose: this is the value a `graphicsLayer` translation takes,
 * and its fractional part is the whole of the line's continuity below one pixel. Rounding here is what made
 * the line advance in whole-pixel jumps — at the default zoom one every ~75 s, at the ceiling about two a
 * second — where the clock behind it had been exact since it was frame-sampled.
 *
 * The product is taken in `Double` because at the zoom ceiling it is ~150 000 px: a `Float` hour would step
 * by ~7 ms of travel before the multiply ever reached the pixel grid.
 */
internal fun Density.nowLineOffsetPx(hourHeight: Dp, hour: Double): Float =
    (hourHeight.toPx().toDouble() * hour).toFloat()

/**
 * PRD §8: the portions of [records] that fall on [day] (in [tz]), each clipped to that day so a
 * period spanning midnight renders as one block per day it covers. Pure for unit-testing the
 * day/time math independently of Compose.
 */
fun recordsForDay(
    records: List<CalendarRecord>,
    day: LocalDate,
    tz: TimeZone,
): List<PlacedRecord> = Perf.measure("calendar.recordsForDay") {
    records.mapNotNull { record ->
        val start = Instant.fromEpochMilliseconds(record.range.startEpochMillis).toLocalDateTime(tz)
        val end = Instant.fromEpochMilliseconds(record.range.endEpochMillis).toLocalDateTime(tz)
        if (start.date > day || end.date < day) return@mapNotNull null
        // Placed at the FULL resolution of the instant ([hourOfDayExact]), not floored to the second. Two
        // reasons, one of which only shows up at the zoom the ceiling exists for:
        //  • a sub-minute look-away (a 20-s screen break inside one minute) must not collapse to
        //    startHour == endHour — a zero-length range gives [bubbleHoverZones] nothing to place, so the
        //    band (drawn at [SCREEN_BREAK_MIN_HEIGHT]) would be visible but un-hoverable;
        //  • a bound PINNED to the now-line (a pose the line drags starts at `t_p + 1`, the panel behind it
        //    ends at `t_p`) moves with the line, and flooring it to the second makes it move ONE SECOND AT A
        //    TIME. At the zoom ceiling (128 x 48 dp per hour) a second is ~1.7 dp, so the band the line drags
        //    advanced in visible 1.7 dp jerks while the line beside it glided — the reported anomaly. Read
        //    off the nanosecond-of-day the step is the `Float`'s own (~7 ms around hour 24, i.e. ~0.01 dp at
        //    that same ceiling), which is comfortably under a pixel at every zoom.
        val startHour = if (start.date < day) 0f else start.time.hourOfDayExact().toFloat()
        val endHour = if (end.date > day) 24f else end.time.hourOfDayExact().toFloat()
        // PRD §14/§15/§18: reminders and alarm rings (zero-duration) render as fixed-height markers and
        // screen breaks (down to sub-minute durations) as min-height bands, so keep them even though the
        // block path would drop a ~zero-height period.
        if (!record.reminder && !record.screenBreak && !record.alarm && endHour <= startHour) {
            return@mapNotNull null
        }
        val dayStartHour = startHour.coerceIn(0f, 24f)
        val dayEndHour = endHour.coerceIn(0f, 24f)
        PlacedRecord(
            title = record.title,
            startHour = dayStartHour,
            endHour = dayEndHour,
            scheduled = record.scheduled,
            manual = record.manual,
            entryId = record.entryId,
            entryIds = record.entryIds,
            categories = record.categories,
            taskId = record.taskId,
            pinned = record.pinned,
            pins = record.pins,
            outline = record.outline,
            layoutWeight = record.layoutWeight,
            presence = record.presence,
            reminder = record.reminder,
            checked = record.checked,
            checkedAtMillis = record.checkedAtMillis,
            screenBreak = record.screenBreak,
            alarm = record.alarm,
            timer = record.timer,
            sleep = record.sleep,
            inactivity = record.inactivity,
            layer = record.layer,
            layerFake = record.layerFake,
            noScreen = record.noScreen,
            restrictiveKind = record.restrictiveKind,
            breakKind = record.breakKind,
            openStart = record.openStart,
            provisional = record.provisional,
            fullStartMillis = record.range.startEpochMillis,
            fullEndMillis = record.range.endEpochMillis,
            // An edge clipped to this day's midnight is the day's edge, not the record's: it stays put.
            startFollowsLine = record.startFollowsLine && start.date == day,
            endFollowsLine = record.endFollowsLine && end.date == day,
        )
    }
}

/**
 * ADR 0009 display hot path: [recordsForDay] for the WHOLE visible span at once, keyed by day.
 *
 * A column asking for its own day has to look at every record in the account to find the few that fall on
 * it, so the grid as a whole costs `days x records` - and the calendar re-derives it whenever the records
 * change. Here each record's date range is read once and it is dropped straight into the buckets of the
 * days it touches (clipped to `[firstDay, firstDay + dayCount)`), so nothing outside the screen is ever
 * built. Each bucket is then placed by [recordsForDay] itself, so the per-day output - including its order
 * - is that function's, unchanged.
 */
fun recordsByDay(
    records: List<CalendarRecord>,
    firstDay: LocalDate,
    dayCount: Int,
    tz: TimeZone,
): Map<LocalDate, List<PlacedRecord>> {
    if (dayCount <= 0 || records.isEmpty()) return emptyMap()
    val lastDay = firstDay.plus(dayCount - 1, DateTimeUnit.DAY)
    val buckets = LinkedHashMap<LocalDate, MutableList<CalendarRecord>>()
    for (record in records) {
        val startDate =
            Instant.fromEpochMilliseconds(record.range.startEpochMillis).toLocalDateTime(tz).date
        val endDate = Instant.fromEpochMilliseconds(record.range.endEpochMillis).toLocalDateTime(tz).date
        if (startDate > lastDay || endDate < firstDay) continue
        var day = maxOf(startDate, firstDay)
        val until = minOf(endDate, lastDay)
        while (day <= until) {
            buckets.getOrPut(day) { mutableListOf() }.add(record)
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }
    val out = LinkedHashMap<LocalDate, List<PlacedRecord>>()
    for ((day, dayRecords) in buckets) {
        val placed = recordsForDay(dayRecords, day, tz)
        if (placed.isNotEmpty()) out[day] = placed
    }
    return out
}

/**
 * Stable identity for a calendar block across the [CalendarRecord] (full) and [PlacedRecord]
 * (per-day) representations, so a dragged block can exclude itself from the overlap set. Manual
 * entries key on their id; auto blocks (records / scheduled) key on their source + range.
 */
/**
 * PRD §8: **which period kinds refuse which task** ([SchedulerDomain.periodRefuses] over the account's tasks)
 * — what a drag's live preview retracts by, so that the calendar is drawn at every moment of a drag the way
 * the release would leave it. Provided by `App`; the default refuses nothing a column drawn outside it holds.
 */
val LocalPeriodRefusal = compositionLocalOf<(TaskId?, String) -> Boolean> { { _, _ -> false } }

/**
 * PRD §8: **where a period of a kind being put at a span stands, the now-line being where it is** (null = nowhere).
 * Asked at each step of a period's drag and at its release, so the box is drawn as the release would leave it.
 * Since 2026-10-08 the answer is the span itself — a held block remembers its length, and the line takes only its own
 * instant out of it (until then a period that is or carries "no screen" was ]line; its end] over a mode-1 line).
 * Provided by `App`; the default leaves a period where it is put.
 */
val LocalPeriodAtLine = compositionLocalOf<(kind: String, range: TaskTimeRange) -> TaskTimeRange?> { { _, range -> range } }

/**
 * PRD §8 (anomaly 2026-10-05: *"when I drag a task panel, it glitches … when releasing the mouse click"*): **a
 * released drag's preview stays until the state it committed is what the column draws.** The release dispatches the
 * move and used to drop the preview in the same breath — but the records the column draws come out of the state a
 * frame or more later (the reduce, then `App`'s derivation), so for that long the block was drawn back where it had
 * been picked up, then jumped to where it was dropped.
 *
 * This is what a release leaves behind: the block's key and the bounds it had AT REST. The committed state has
 * arrived ([arrivedIn]) once no record of that key still stands at those bounds — it moved, or it was re-keyed (a
 * scheduler panel a hand has moved becomes the user's own, under a new id).
 */
internal data class ReleasedDrag(val key: String, val restStartMillis: Long, val restEndMillis: Long) {
    fun arrivedIn(records: List<PlacedRecord>): Boolean =
        records.none {
            calendarBlockKey(it) == key && it.fullStartMillis == restStartMillis && it.fullEndMillis == restEndMillis
        }

    companion object {
        /** The release of a drag that picked [atRest] up. */
        fun of(atRest: PlacedRecord): ReleasedDrag =
            ReleasedDrag(calendarBlockKey(atRest), atRest.fullStartMillis, atRest.fullEndMillis)
    }
}

/**
 * How long a released preview may wait for its commit: one that changed nothing (a block dropped where it was) never
 * [ReleasedDrag.arrivedIn], and the preview must not outlive the gesture for good.
 */
internal const val RELEASED_DRAG_WAIT_MILLIS: Long = 1_000L

/**
 * PRD §8: a held period box the line has CUT ([LocalPeriodAtLine]) — the hours of this day it is drawn over, or
 * [hours] null where nothing of it is left. A held box the line leaves whole is not one of these: it is drawn by the
 * hand's own travel, as before.
 */
internal data class HeldPeriodCut(val key: String, val hours: Pair<Float, Float>?)

/**
 * PRD §8, as `docs/scheduler_input_requirements.md` states it (2026-10-10): **whether a block gesture SHARES the
 * width with the task panels it is carried onto** — *"Dragging task A into task B hides task B, unless shift is
 * pressed, which makes the two task panels share the width"*. Shift held at the release, or Overlap Mode armed (`O`).
 * The `allowOverlap` the release commits with. (2026-10-02 → 10-10 a move always shared.)
 */
internal fun blockGestureOverlaps(armed: Boolean, shift: Boolean = false): Boolean = armed || shift

/**
 * PRD §8: the bounds a held period box has reached — [record] moved (no [edge]) or resized at [edge] by
 * [deltaMillis]; null where the resize has collapsed it. Read by the box's own commit and by the preview.
 */
internal fun periodDragBounds(record: PlacedRecord, edge: CalendarEdge?, deltaMillis: Long): TaskTimeRange? {
    val start = if (edge == CalendarEdge.End) record.fullStartMillis else record.fullStartMillis + deltaMillis
    val end = if (edge == CalendarEdge.Start) record.fullEndMillis else record.fullEndMillis + deltaMillis
    return if (end > start) TaskTimeRange(start, end) else null
}

/**
 * PRD §8 (user rule 2026-10-02): **the blocks as a drag of [draggedKey] to [range] would leave them** — what
 * the live preview draws. The dragged block sits at [range], wears the blue outline a hand placement gives it
 * and, where the gesture keeps overlapping bounds ([shareWidth]), the width the commit will seed it with
 * ([SchedulerDomain.seedOverlapWeight]): it SHARES the column with the task panels it is carried onto, which
 * stay as they are.
 */
internal fun blocksForBlockDrag(
    blocks: List<PlacedRecord>,
    draggedKey: String,
    range: TaskTimeRange,
    shareWidth: Boolean,
    midnightMillis: Long,
): List<PlacedRecord> {
    val startHour = ((range.startEpochMillis - midnightMillis) / 3_600_000f).coerceIn(0f, 24f)
    val endHour = ((range.endEpochMillis - midnightMillis) / 3_600_000f).coerceIn(0f, 24f)
    if (endHour <= startHour) return blocks
    return blocks.map { block ->
        if (calendarBlockKey(block) != draggedKey) {
            block
        } else {
            block.copy(
                startHour = startHour,
                endHour = endHour,
                outline = SchedulerDomain.PanelOutline.User,
                layoutWeight =
                    if (!shareWidth) {
                        block.layoutWeight
                    } else {
                        SchedulerDomain.seedOverlapWeight(
                            blocks.filter {
                                calendarBlockKey(it) != draggedKey && it.entryId != null && isTaskPanelRecord(it) &&
                                    it.fullStartMillis < range.endEpochMillis && range.startEpochMillis < it.fullEndMillis
                            }.map { it.layoutWeight },
                        )
                    },
            )
        }
    }
}

/** PRD §8: a past or planned stretch nothing covers — the app's own DERIVED Inactivity band, no hand behind it. */
internal fun isDerivedInactivityRecord(r: PlacedRecord): Boolean =
    r.entryId == null && r.inactivity && r.restrictiveKind == PeriodKinds.INACTIVITY

/**
 * PRD §8 (user rule 2026-10-02): **the periods as a drag of the task block [dragged] to [range] would leave
 * them** — both halves of what the release does, read for the preview:
 *  - the reducer's override rule: a task panel placed by hand takes the periods the USER drew that refuse its
 *    task ([refuses]), and nothing else;
 *  - the DERIVED Inactivity bands, which are whatever nothing covers: the stretch the block has left is idle
 *    (wherever none of the other [blocks], the [sleepBands] or the user's own periods still cover it), and the
 *    idle stretch it is carried into gives way ([SchedulerDomain.inactivityBandsAfterMove]).
 */
internal fun periodsForBlockDrag(
    periods: List<PlacedRecord>,
    blocks: List<PlacedRecord>,
    sleepBands: List<PlacedRecord>,
    dragged: PlacedRecord,
    range: TaskTimeRange,
    midnightMillis: Long,
    refuses: (TaskId?, String) -> Boolean,
): List<PlacedRecord> {
    if (!isTaskPanelRecord(dragged) || dragged.inactivity) return periods
    val (derived, stated) = periods.partition(::isDerivedInactivityRecord)
    val statedLive = stated.flatMap { period ->
        if (period.outline == SchedulerDomain.PanelOutline.User && refuses(dragged.taskId, period.restrictiveKind)) {
            retractedForPreview(period, range, midnightMillis)
        } else {
            listOf(period)
        }
    }
    fun full(r: PlacedRecord) = TaskTimeRange(r.fullStartMillis, r.fullEndMillis)
    val draggedKey = calendarBlockKey(dragged)
    val bands =
        SchedulerDomain.inactivityBandsAfterMove(
            bands = derived.map(::full),
            // A block past the definitive-schedule front lies where no band is derived at all.
            vacated = full(dragged).takeUnless { dragged.provisional },
            placed = range,
            // What `App` counts as covering the timeline, the dragged block aside: every other block, the
            // sleep windows, and the periods that are not a no-screen statement.
            stillCovered =
                blocks.filter { calendarBlockKey(it) != draggedKey }.map(::full) +
                    sleepBands.map(::full) +
                    statedLive.filterNot { it.noScreen }.map(::full),
        )
    val dayEndMillis = midnightMillis + 24L * 3_600_000L
    val derivedLive = bands.mapNotNull { band ->
        // A band the drag has not touched is the record it already was — line-following edges and all.
        derived.firstOrNull { full(it) == band }?.let { return@mapNotNull it }
        val startHour = ((band.startEpochMillis - midnightMillis) / 3_600_000f).coerceIn(0f, 24f)
        val endHour = ((band.endEpochMillis - midnightMillis) / 3_600_000f).coerceIn(0f, 24f)
        if (endHour <= startHour || band.endEpochMillis <= midnightMillis || band.startEpochMillis >= dayEndMillis) {
            null
        } else {
            val head = derived.firstOrNull { it.fullStartMillis == band.startEpochMillis }
            val tail = derived.firstOrNull { it.fullEndMillis == band.endEpochMillis }
            PlacedRecord(
                title = (head ?: tail ?: derived.firstOrNull())?.title ?: "Inactivity",
                startHour = startHour,
                endHour = endHour,
                scheduled = false,
                inactivity = true,
                restrictiveKind = PeriodKinds.INACTIVITY,
                openStart = head?.openStart == true,
                fullStartMillis = band.startEpochMillis,
                fullEndMillis = band.endEpochMillis,
                startFollowsLine = head?.startFollowsLine == true,
                endFollowsLine = tail?.endFollowsLine == true,
            )
        }
    }
    return statedLive + derivedLive
}

/**
 * PRD §15 (user rule 2026-10-02): **[layout] with a hole cut in every task block wherever a screen break its
 * task has no resilience to lies over it** — *"when there is a break, there can't be a task"*, drawn.
 *
 * It is a DRAWING and nothing else: the block stays one object with its own bounds, so every piece moves,
 * resizes and opens the same panel, and the hole is never stored — it is cut again from where the break is
 * now, so it follows a break the now-line carries and leaves no trace behind a block being dragged across
 * one. Which break cuts whom is the one question ([refuses], [SchedulerDomain.periodRefuses]) asked of the
 * break's own kind ([PlacedRecord.breakKind]): nobody is resilient to the 20-second look-away, and a task
 * given a resilience to a 5- or 15-minute break is drawn straight through it.
 *
 * A block that a break covers end to end is retracted WHOLE: one slice of no height at its start (anomaly
 * 2026-10-08: *"when it gets completely retracted, it suddenly appear wholy on the other side, but in the 15min
 * break"* — it used to keep its slices, so a panel dragged into the break that had just eaten it came back entire).
 * The slice is kept, not dropped, because it is what the hand holds: at rest it is grabbed at the least height a
 * slice is given, and it grows back the moment the break lets go of any of it.
 */
internal fun layoutWithBreakHoles(
    layout: Map<String, List<PanelSlice>>,
    blocks: List<PlacedRecord>,
    breaks: List<PlacedRecord>,
    refuses: (TaskId?, String) -> Boolean,
): Map<String, List<PanelSlice>> {
    if (breaks.isEmpty()) return layout
    var out: MutableMap<String, List<PanelSlice>>? = null
    for (block in blocks) {
        if (!isTaskPanelRecord(block) || block.inactivity) continue
        val holes =
            breaks.filter {
                it.endHour > block.startHour && it.startHour < block.endHour &&
                    refuses(block.taskId, it.breakKind.ifBlank { PeriodKinds.INACTIVITY })
            }.sortedBy { it.startHour }
        if (holes.isEmpty()) continue
        val key = calendarBlockKey(block)
        val slices = layout[key] ?: listOf(PanelSlice(block.startHour, block.endHour, xFraction = 0f, widthFraction = 1f))
        val cut = slices.flatMap { slice ->
            buildList {
                var cursor = slice.topHour
                for (hole in holes) {
                    if (hole.endHour <= cursor) continue
                    if (hole.startHour >= slice.bottomHour) break
                    if (hole.startHour > cursor) add(slice.copy(topHour = cursor, bottomHour = hole.startHour))
                    cursor = maxOf(cursor, hole.endHour)
                }
                if (cursor < slice.bottomHour) add(slice.copy(topHour = cursor))
            }
        }
        val drawn = cut.ifEmpty { listOfNotNull(slices.firstOrNull()?.let { it.copy(bottomHour = it.topHour) }) }
        if (drawn.isNotEmpty() && drawn != slices) {
            (out ?: layout.toMutableMap().also { out = it })[key] = drawn
        }
    }
    return out ?: layout
}

/**
 * Where the task panel [block] may not appear among [breaks] — the screen breaks that [refuses] its task, the one
 * question [layoutWithBreakHoles] asks — as [draggedBlockBounds] takes them. None for a block that is not a task panel.
 */
internal fun refusingBreaks(
    block: PlacedRecord,
    breaks: List<PlacedRecord>,
    refuses: (TaskId?, String) -> Boolean,
): List<TaskTimeRange> =
    if (!isTaskPanelRecord(block) || block.inactivity) {
        emptyList()
    } else {
        breaks.filter { it.screenBreak && refuses(block.taskId, it.breakKind.ifBlank { PeriodKinds.INACTIVITY }) }
            .map { TaskTimeRange(it.fullStartMillis, it.fullEndMillis) }
    }

/**
 * PRD §8 (user rule 2026-10-02): **the blocks as a drag of period boxes to [moved] would leave them** — the
 * same rule from the other side: a period laid by hand takes the task panels it refuses, and a period the
 * USER drew also takes the banked work (a block with no panel behind it) of the tasks it refuses.
 */
internal fun blocksForPeriodDrag(
    blocks: List<PlacedRecord>,
    moved: List<Pair<PlacedRecord, TaskTimeRange>>,
    midnightMillis: Long,
    refuses: (TaskId?, String) -> Boolean,
): List<PlacedRecord> =
    moved.fold(blocks) { live, (period, range) ->
        live.flatMap { block ->
            val gives =
                isTaskPanelRecord(block) && !block.inactivity && refuses(block.taskId, period.restrictiveKind) &&
                    (block.entryId != null || period.outline == SchedulerDomain.PanelOutline.User)
            if (gives) retractedForPreview(block, range, midnightMillis) else listOf(block)
        }
    }

/**
 * PRD §8: **the bounds a block gesture has reached** — [record] moved (no [edge]) or resized at [edge] by
 * [deltaMillis]. One function for the block's own gesture and for the column carrying on a drag that a
 * right-click suspended, so the two cannot place the same pointer travel differently.
 *
 * A MOVE keeps the block's length whatever it is carried over (user rule 2026-10-02) — it shares the width
 * with the task panels there and the periods that refuse it retract. A RESIZE still stops at its neighbours
 * ([others]) unless Overlap Mode is [armed], where it is only kept from collapsing below the minimum length.
 *
 * **And it keeps it across what it cannot stand in** (user rule 2026-10-08, [SchedulerDomain.spanKeepingLength]):
 * [refused] is where the block may not appear — the screen breaks that refuse its task ([refusingBreaks]). Carried
 * into one, the block is retracted there and comes out on the other side by as much, so what is drawn of it is always
 * the length it had standing at rest. A resize is the hand saying where an edge is: it is not lengthened.
 */
internal fun draggedBlockBounds(
    record: PlacedRecord,
    edge: CalendarEdge?,
    deltaMillis: Long,
    armed: Boolean,
    others: List<TaskTimeRange>,
    refused: List<TaskTimeRange> = emptyList(),
): TaskTimeRange {
    val entry = TaskTimeRange(record.fullStartMillis, record.fullEndMillis)
    val minLen = SchedulerDomain.MIN_MANUAL_ENTRY_MILLIS
    return when (edge) {
        null -> {
            val length = entry.endEpochMillis - entry.startEpochMillis
            if (refused.isEmpty()) {
                TaskTimeRange(entry.startEpochMillis + deltaMillis, entry.endEpochMillis + deltaMillis)
            } else {
                // The length it remembers is what stands of it at rest: a block left across a break is not longer for it.
                val standing = SchedulerDomain.standingLength(entry, refused).takeIf { it > 0L } ?: length
                SchedulerDomain.spanKeepingLength(entry.startEpochMillis + deltaMillis, standing, refused)
            }
        }
        CalendarEdge.Start -> {
            val target = entry.startEpochMillis + deltaMillis
            if (armed) entry.copy(startEpochMillis = minOf(target, entry.endEpochMillis - minLen))
            else SchedulerDomain.clampResize(others, entry, edge, target)
        }
        CalendarEdge.End -> {
            val target = entry.endEpochMillis + deltaMillis
            if (armed) entry.copy(endEpochMillis = maxOf(target, entry.startEpochMillis + minLen))
            else SchedulerDomain.clampResize(others, entry, edge, target)
        }
    }
}

/**
 * PRD §8 (user rule 2026-10-02): **[record] as the drag preview draws it while something it cannot coexist
 * with lies over [over]** — trimmed, split in two, or gone, by the same [SchedulerDomain.retractAround] the
 * release commits with. Always derived from the record AT REST, never from a previous preview: that is what
 * makes it grow back as the drag recedes, and what leaves the retraction unsaved until the release. Who gives
 * way to whom is the caller's question ([periodsForBlockDrag], [blocksForPeriodDrag]).
 */
internal fun retractedForPreview(record: PlacedRecord, over: TaskTimeRange, midnightMillis: Long): List<PlacedRecord> {
    val full = TaskTimeRange(record.fullStartMillis, record.fullEndMillis)
    val pieces = SchedulerDomain.retractAround(full, over)
    if (pieces.size == 1 && pieces[0] == full) return listOf(record)
    val restKey = calendarBlockKey(record)
    return pieces.mapIndexedNotNull { i, piece ->
        val startHour = maxOf(record.startHour, (piece.startEpochMillis - midnightMillis) / 3_600_000f)
        val endHour = minOf(record.endHour, (piece.endEpochMillis - midnightMillis) / 3_600_000f)
        if (endHour <= startHour) {
            null
        } else {
            record.copy(
                // The far side of a split is a second drawing of one block: it needs a key of its own.
                entryId = if (i == 0) record.entryId else "$restKey/far",
                startHour = startHour,
                endHour = endHour,
                fullStartMillis = piece.startEpochMillis,
                fullEndMillis = piece.endEpochMillis,
            )
        }
    }
}

/** A ring or a reminder tag held [dragPx] from where it was, for Ctrl to pause; null once it is let go. */
private fun ownMarkDrag(mark: PlacedRecord, dragPx: Float?, hourPx: Float, stop: () -> Unit): CalendarElementDrag.Own? =
    if (dragPx == null || hourPx <= 0f) null
    else CalendarElementDrag.Own(listOf(mark), null, false, ((dragPx / hourPx) * 3_600_000f).toLong(), null, 0f, stop)

/** PRD §8: the block being moved or resized, where the gesture has it, and whether it keeps overlapping bounds. */
private data class BlockDragPreview(val key: String, val range: TaskTimeRange, val shareWidth: Boolean)

/**
 * PRD §8 (user rule 2026-10-02): **a block drag a right-click suspended.** Nothing is saved while it is held —
 * the preview stays where the drag left it — and the menu it opens either drops it ("cancel") or hands the
 * block back to the pointer ("resume drag"), which then carries it with no button held until a click releases
 * it.
 */
private data class HeldBlockDrag(
    val record: PlacedRecord,
    /** The edge the gesture was resizing, or null for a move. */
    val edge: CalendarEdge?,
    /** Pointer travel since the original press, in pixels. */
    val dragPx: Float,
    /** Whether Overlap Mode was armed when the drag was suspended. */
    val armed: Boolean,
    /** Where the "cancel" / "resume drag" menu is open, in the column; null while it is not. */
    val menuAt: Offset? = null,
    /** "resume drag" was chosen: the block follows the pointer again. */
    val following: Boolean = false,
    /** The pointer's last y while [following]; null until its first event after the resume. */
    val lastY: Float? = null,
    /** A button went down while [following] — its release is what commits. */
    val pressed: Boolean = false,
)

private fun calendarBlockKey(
    entryId: String?,
    scheduled: Boolean,
    taskId: TaskId?,
    startMillis: Long,
    endMillis: Long,
): String = entryId ?: "auto/${if (scheduled) "s" else "r"}/${taskId?.value}/$startMillis/$endMillis"

private fun calendarBlockKey(r: CalendarRecord): String =
    calendarBlockKey(r.entryId, r.scheduled, r.taskId, r.range.startEpochMillis, r.range.endEpochMillis)

internal fun calendarBlockKey(r: PlacedRecord): String =
    calendarBlockKey(r.entryId, r.scheduled, r.taskId, r.fullStartMillis, r.fullEndMillis)

/**
 * PRD §8 Overlap Mode: one horizontal slice of a panel's render. A panel that never overlaps yields a
 * single full-width slice (`xFraction = 0`, `widthFraction = 1`) spanning its whole height; where it
 * overlaps others it yields a narrower slice for that sub-range only (a stepped, variable-width shape).
 */
data class PanelSlice(
    val topHour: Float,
    val bottomHour: Float,
    val xFraction: Float,
    val widthFraction: Float,
    /** Which layer of the z axis it is on where more than 100 % is on the line ([overlapLayout]); 0 is the lowest. */
    val layer: Int = 0,
)

private fun approxEq(a: Float, b: Float): Boolean = kotlin.math.abs(a - b) < 1e-4f

/**
 * PRD §8 Overlap Mode horizontal layout. Splits the day at every block start/end boundary; within each
 * resulting `[a, b)` time slice the panels active there are ordered left→right by `(startHour, key)` and
 * share the column width in proportion to [PlacedRecord.layoutWeight] (equal weights ⇒ each `1/n`).
 * Vertically adjacent slices of the same block with the same x/width are coalesced, so a non-overlapping
 * panel collapses back to one full-width slice. Pure, for unit testing independently of Compose. Keyed
 * by [calendarBlockKey].
 *
 * `docs/scheduler/calendar_requirements.md` § *width sharing*: where a percentage is stated
 * ([PlacedRecord.presence]), the block's width is that percentage; the ones with none share what is left. Blocks that
 * fit in 100 % together are side by side from the left; one that does not fit starts again from the left on the layer
 * above ([PanelSlice.layer]), the smaller over the bigger ([stackOrder]). Where it is cut so that what is under it
 * keeps its title and its end is [layoutWithStacks].
 */
fun overlapLayout(blocks: List<PlacedRecord>): Map<String, List<PanelSlice>> =
    // O(distinct boundaries x blocks), asked three times per DayColumn (blocks, the live drag slices, the
    // side markers) — so this is the calendar cost that grows fastest with what is on screen, and the one
    // worth watching when a busy week feels heavier than a quiet one. Each call site caches it on its block
    // list (`remember`), so a column that recomposes without its blocks changing pays nothing; measured at
    // 0.08 ms for a typical day and 1.2 ms for 100 blocks (`PerfBenchmarkTest`).
    Perf.measure("calendar.overlapLayout") { overlapLayoutOf(blocks) }

private fun overlapLayoutOf(blocks: List<PlacedRecord>): Map<String, List<PanelSlice>> {
    if (blocks.isEmpty()) return emptyMap()
    val boundaries = mutableSetOf<Float>()
    for (b in blocks) {
        boundaries.add(b.startHour)
        boundaries.add(b.endHour)
    }
    // `sortedSetOf` is JVM-only (java.util.TreeSet); collect distinct boundaries then sort so this
    // file also compiles for the Kotlin/Native (iOS) and JS targets.
    val bounds = boundaries.sorted()
    val raw = HashMap<String, MutableList<PanelSlice>>()
    for (i in 0 until bounds.size - 1) {
        val a = bounds[i]
        val b = bounds[i + 1]
        if (b <= a) continue
        for (piece in widthPieces(blocks, a, b)) {
            raw.getOrPut(calendarBlockKey(piece.block)) { mutableListOf() }
                .add(PanelSlice(topHour = a, bottomHour = b, xFraction = piece.x, widthFraction = piece.width.toFloat(), layer = piece.layer))
        }
    }
    return coalesceSlices(raw)
}

/** One block over one stretch of the day no block starts or ends inside: where it is across the column, and how high. */
private class WidthPiece(val block: PlacedRecord, val x: Float, val width: Double, val layer: Int)

/** Rounding only: 0.7 + 0.2 + 0.1 fits. */
private const val WIDTH_EPS = 1e-6

/**
 * `calendar_requirements.md` § *width sharing*: *"the smaller one … is placed above the other one in the z axis"* — the
 * blocks from the lowest to the highest: the bigger percentage first, then the longer.
 */
private val stackOrder: Comparator<PlacedRecord> =
    compareByDescending<PlacedRecord> { it.presence ?: 1.0 }
        .thenByDescending { it.endHour - it.startHour }
        .thenBy { it.startHour }
        .thenBy { calendarBlockKey(it) }

/** The [blocks] on the line over all of `[a, b)`, each with its place ([overlapLayout], [weightHandles]). */
private fun widthPieces(blocks: List<PlacedRecord>, a: Float, b: Float): List<WidthPiece> {
    val active = blocks
        .filter { it.startHour <= a && it.endHour >= b }
        .sortedWith(compareBy({ it.startHour }, { calendarBlockKey(it) }))
    if (active.isEmpty()) return emptyList()
    val unstated = active.filter { it.presence == null }
    val weights = unstated.sumOf { it.layoutWeight }.let { if (it <= 0.0) unstated.size.toDouble() else it }
    val left = (1.0 - active.sumOf { it.presence ?: 0.0 }).takeIf { it > WIDTH_EPS } ?: 1.0
    fun width(block: PlacedRecord) = block.presence ?: (left * block.layoutWeight / weights)
    if (active.sumOf(::width) <= 1.0 + WIDTH_EPS) {
        var x = 0f
        return active.map { block -> WidthPiece(block, x, width(block), 0).also { x += it.width.toFloat() } }
    }
    val used = ArrayList<Double>()
    return active.sortedWith(stackOrder).map { block ->
        val w = width(block)
        val layer = used.indexOfFirst { it + w <= 1.0 + WIDTH_EPS }.let { if (it >= 0) it else { used += 0.0; used.lastIndex } }
        WidthPiece(block, used[layer].toFloat(), w, layer).also { used[layer] += w }
    }
}

private fun PanelSlice.acrossWith(other: PanelSlice): Boolean =
    xFraction < other.xFraction + other.widthFraction - 1e-4f && other.xFraction < xFraction + widthFraction - 1e-4f

private fun PanelSlice.over(other: PanelSlice): Boolean =
    topHour < other.bottomHour && other.topHour < bottomHour && acrossWith(other)

private fun Map<String, List<PanelSlice>>.isStacked(): Boolean = values.any { slices -> slices.any { it.layer > 0 } }

/** The [blocks] in the order they are drawn: the z order where some are above others ([stackOrder]), else as they came. */
internal fun blocksFromTheLowest(blocks: List<PlacedRecord>, layout: Map<String, List<PanelSlice>>): List<PlacedRecord> =
    if (layout.isStacked()) blocks.sortedWith(stackOrder) else blocks

/** Of each block something is drawn above, by its key: the pieces above it ([overlapLayout]'s layers). */
internal fun piecesAbove(blocks: List<PlacedRecord>, layout: Map<String, List<PanelSlice>>): Map<String, List<PanelSlice>> {
    if (!layout.isStacked()) return emptyMap()
    val out = HashMap<String, List<PanelSlice>>()
    val ordered = blocks.sortedWith(stackOrder)
    for ((i, lower) in ordered.withIndex()) {
        val mine = layout[calendarBlockKey(lower)] ?: continue
        val above = ordered.drop(i + 1).flatMap { layout[calendarBlockKey(it)].orEmpty() }.filter { piece -> mine.any { piece.over(it) } }
        if (above.isNotEmpty()) out[calendarBlockKey(lower)] = above
    }
    return out
}

/**
 * `calendar_requirements.md` § *width sharing*: a block placed above another starts *"below the title"* of the one under
 * it and ends *"a bit before the end"* of it *"(or before if [it] is scheduled to end before)"*. **[layout] with every
 * block cut there**, [titleHours] being the height of the one under it's title and [tailHours] the bit of its end left
 * to see. Like the holes of a break ([layoutWithBreakHoles]) it is a drawing: the block keeps its bounds, and always
 * something to hold it by.
 */
internal fun layoutWithStacks(
    layout: Map<String, List<PanelSlice>>,
    blocks: List<PlacedRecord>,
    titleHours: (PlacedRecord) -> Float,
    tailHours: Float,
): Map<String, List<PanelSlice>> {
    if (!layout.isStacked()) return layout
    val out = layout.toMutableMap()
    val ordered = blocks.sortedWith(stackOrder)
    for ((i, upper) in ordered.withIndex()) {
        val key = calendarBlockKey(upper)
        var slices = out[key] ?: continue
        for (lower in ordered.subList(0, i)) {
            val under = out[calendarBlockKey(lower)]?.filter { it.bottomHour > it.topHour } ?: continue
            if (under.isEmpty()) continue
            val shared = slices.filter { s -> under.any { s.over(it) } }
            if (shared.isEmpty()) continue
            val from = maxOf(shared.first().topHour, under.first().topHour)
            val until = minOf(shared.last().bottomHour, under.last().bottomHour)
            if (until <= from) continue
            val length = under.last().bottomHour - under.first().topHour
            val titleEnd = minOf(under.first().topHour + minOf(titleHours(lower), length * 0.4f), from + (until - from) * 0.5f)
            val tailStart = maxOf(under.last().bottomHour - minOf(tailHours, length * 0.1f), until - (until - from) * 0.25f)
            slices = slices.flatMap { s ->
                var pieces = listOf(s)
                if (s.acrossWith(under.first())) pieces = pieces.flatMap { it.without(under.first().topHour, titleEnd) }
                if (s.acrossWith(under.last())) pieces = pieces.flatMap { it.without(tailStart, under.last().bottomHour) }
                pieces
            }
        }
        if (slices.isNotEmpty()) out[key] = slices
    }
    return out
}

private fun PanelSlice.without(from: Float, until: Float): List<PanelSlice> =
    if (until <= topHour || from >= bottomHour || until <= from) {
        listOf(this)
    } else {
        listOfNotNull(
            copy(bottomHour = from).takeIf { from > topHour },
            copy(topHour = until).takeIf { until < bottomHour },
        )
    }

/** How long the little line of a user action is, from the column's left border. */
internal val USER_ACTION_LINE_LENGTH = 6.dp

/** Of a block under another, the bit of its end the one above leaves to see ([layoutWithStacks]). */
private val STACK_TAIL_DP = 4.dp

/**
 * **Where every block of a column is drawn**: across it by its percentage ([overlapLayout]), with a hole where a break
 * refuses it ([layoutWithBreakHoles]), and clear of the title and of the end of what it is above ([layoutWithStacks]).
 * The one answer the column, its drag preview and its presses read.
 */
internal fun panelLayout(
    blocks: List<PlacedRecord>,
    breaks: List<PlacedRecord>,
    refuses: (TaskId?, String) -> Boolean,
    /** One hour's height, in the unit [titleHeight] and [tailHeight] are in. */
    hourHeight: Float,
    titleHeight: (PlacedRecord) -> Float,
    tailHeight: Float,
): Map<String, List<PanelSlice>> {
    val placed = layoutWithBreakHoles(overlapLayout(blocks), blocks, breaks, refuses)
    return if (hourHeight <= 0f) placed else layoutWithStacks(placed, blocks, { titleHeight(it) / hourHeight }, tailHeight / hourHeight)
}

/**
 * The width drag of a side between two panels: what each panel is given, by its id — a weight, or, where one of the two
 * has a [stated] percentage, the percentage of both ([PlacedRecord.presence]).
 */
data class WidthDrag(val values: Map<String, Double>, val stated: Boolean)

// ---------------------------------------------------------------------------------------------------------
// PRD §8 contextual menu: WHAT the cursor is on, and the one order it is offered in.
// ---------------------------------------------------------------------------------------------------------

internal const val EDIT_LABEL_TASK = "task"
internal const val EDIT_LABEL_TASK_PANEL = "task panel"
internal const val EDIT_LABEL_RESTRICTIVE_PERIOD = "restrictive period"
internal const val EDIT_LABEL_REMINDER = "reminder"
internal const val EDIT_LABEL_ALARM = "alarm"
internal const val EDIT_LABEL_TIMER = "timer"

/**
 * PRD §17: the row that reaches the RECURRING RULE rather than the period it laid.
 *
 * The one label here that is not a thing drawn on the grid, and the reason it has a name of its own: a sleep
 * band IS a restrictive period now (of kind `sleep`), so it has an ordinary period row like every other
 * period — and the schedule that put it there is a different object, standing to the band exactly as the
 * `task` row stands to a `task panel`. Calling them both "sleep" is what would make two objects read as one.
 */
internal const val EDIT_LABEL_SLEEP_SCHEDULE = "sleep schedule"

/**
 * PRD §8: **the order the calendar's "edit…" chooser offers the things at the cursor in** — the user's own
 * list, and the whole of the top level: *task, task panel, restrictive period, reminder, alarm, timer*.
 *
 * It ranks what a row **is**, not what it reads ([editRowRank] asks the row, not its label). That distinction
 * is what carries the deeper collapse: a LONE restrictive period is named by its KIND ("inactivity", "before
 * bed", an account-defined name — see [calendarEditChoices]), and it still belongs in the restrictive-period
 * slot the user put third, because what it names is a period however it reads.
 *
 * `sleep schedule` is the one row not in the list. Its object is the §17 recurring RULE rather than
 * anything drawn on the grid (the sleep band itself is an ordinary `sleep` period, and ranks with the other
 * periods), so it is not one of the six things the user ordered; an unlisted row ranks last, which is also
 * what an account-defined kind does inside the period chooser below.
 */
private val CALENDAR_EDIT_ROW_ORDER: List<String> =
    listOf(
        EDIT_LABEL_TASK,
        EDIT_LABEL_TASK_PANEL,
        EDIT_LABEL_RESTRICTIVE_PERIOD,
        EDIT_LABEL_REMINDER,
        EDIT_LABEL_ALARM,
        EDIT_LABEL_TIMER,
    )


/**
 * Where [choice] sits in [CALENDAR_EDIT_ROW_ORDER] — **asked of the ROW, because a period row wears its
 * kind's name** and would otherwise be unrankable. Anything unlisted (`sleep schedule`) ranks after every
 * listed row.
 */
private fun editRowRank(choice: CalendarEditChoice): Int {
    val label = if (choice.periodKind.isNotBlank()) EDIT_LABEL_RESTRICTIVE_PERIOD else choice.label
    return CALENDAR_EDIT_ROW_ORDER.indexOf(label).takeIf { it >= 0 } ?: CALENDAR_EDIT_ROW_ORDER.size
}

/**
 * PRD §8: **the order the "restrictive period" chooser names the KINDS in.** The account's own kinds are not
 * in it and rank last, in the order the cursor found them — the user named those, and the list names the
 * built-ins.
 *
 * A second table beside [CALENDAR_EDIT_ROW_ORDER], which ADR 0002 originally set out to avoid — and it is
 * not the drift that note feared, because **the two rank disjoint sets**: the table above ranks the six
 * FAMILIES of thing a top-level row can name, this one ranks WHICH KIND of period a row of the one family
 * that has kinds is. No row is ranked by both, so there is no question the two can answer differently. What
 * the old single mixed table bought — a lone period landing at its kind's slot — is gone because the user's
 * order has one slot for every period, whatever its kind.
 */
private val PERIOD_CHOOSER_KIND_ORDER: List<String> =
    listOf(
        PeriodKinds.INACTIVITY,
        PeriodKinds.SLEEP,
        PeriodKinds.NO_COMPUTER_UNLOCKED,
        PeriodKinds.NO_PHONE_UNLOCKED,
        PeriodKinds.NO_SCREEN,
        PeriodKinds.BEFORE_BED,
    )

/** Where a period of [kind] sits in [PERIOD_CHOOSER_KIND_ORDER]; a kind the account defined ranks last. */
private fun periodRowRank(kind: String): Int =
    PERIOD_CHOOSER_KIND_ORDER.indexOf(kind).takeIf { it >= 0 } ?: PERIOD_CHOOSER_KIND_ORDER.size

/**
 * PRD §8: **a kind of restrictive period is named by its KIND, everywhere it is named** — and this is the
 * way BACK: **the kind a name the user TYPED means**, so that a built-in is never minted a second time under
 * one of its other spellings.
 *
 * There is no forward mapping left to make. `no task allowed` read "inactivity" in the menus and "Inactivity"
 * on the grid, and `no on-screen task` read "no screen" and "No screen" — one object under three spellings,
 * with a `periodChoiceLabel` translating between two of them. The kinds are the words the user says now
 * ([PeriodKinds.INACTIVITY], [PeriodKinds.SLEEP], [PeriodKinds.NO_SCREEN]), so a chooser row is the kind
 * itself, the account's own kinds included — they always were their own row, for the same reason, and the
 * label funnel was deleted rather than left as an identity.
 *
 * [PeriodKinds.periodTitle] is still its own answer, and deliberately: that is the title a period CARRIES on
 * the calendar, capitalized because it heads a box ("Inactivity"), not a menu row. So a kind still wears two
 * names, and both name ONE object — either must resolve to it, and so must the two spellings a payload
 * written before the 2026-09-12 rename holds ([PeriodKinds.migrateStoredKind]), or typing the word an old
 * account still stores would offer to CREATE a kind beside the built-in it names.
 *
 * Blank when [typed] matches nothing in [kinds], which is what lets the field offer to create.
 */
internal fun periodKindNamed(typed: String, kinds: List<String>): String {
    val name = PeriodKinds.normalize(typed)
    if (name.isEmpty()) return ""
    val migrated = PeriodKinds.migrateStoredKind(name)
    return kinds.firstOrNull { kind ->
        kind.equals(name, ignoreCase = true) ||
            kind == migrated ||
            PeriodKinds.periodTitle(kind).equals(name, ignoreCase = true)
    } ?: ""
}

/**
 * PRD §8: **ONE ROW of a calendar "edit…" chooser** — one thing the cursor is on that has an editor behind it.
 *
 * The menu no longer names editors ("Edit", "edit task"): it names THINGS, and every one of them is reached
 * the same way. That is the whole point of the reshape — a position on the calendar carries several truths at
 * once (a task panel inside a restrictive period under a layer, with a reminder on it), and a menu whose Edit
 * silently took the top-most block could reach only one of them.
 */
data class CalendarEditChoice(
    /** What the row reads — one of the `EDIT_LABEL_*` names, or an account-defined kind's own name. */
    val label: String,
    /**
     * What picking the row edits. Usually one record; **several only where one statement is spelt by more
     * than one object** — the `no screen` row over a `no computer unlocked` period overlapping a
     * `no phone unlocked` one, where the user's rule is that editing the pair and editing the no-screen
     * period are the same edit.
     */
    val records: List<PlacedRecord>,
    /** Non-blank on a period row: the KIND its editor opens on. */
    val periodKind: String = "",
    /**
     * Non-empty on the generic "restrictive period" row ALONE: the rows its own chooser offers. A row either
     * edits something ([records]) or opens a chooser (this) — never both.
     */
    val children: List<CalendarEditChoice> = emptyList(),
)

/** The calendar grid's right-click menu: its name, which its id and its context end with ([OptionSearchMenu]). */
internal const val CALENDAR_GRID_MENU: String = "calendar grid menu"

/**
 * PRD §8: **the hour a press at [offsetY] pixels lands on**, at a scale of [hourHeightPx] pixels per hour,
 * clamped inside the day.
 *
 * Pulled out of the column with [pressSpans] for one reason: **the scale is the thing a gesture closure gets
 * wrong.** A `Modifier.pointerInput` whose key has not changed keeps running the lambda it started with,
 * captures and all, so a column keyed on its DAY outlives every zoom — and a press converted at the previous
 * zoom's scale names an hour the user never pressed. Taking the scale as a parameter is what lets a test say
 * that one pixel means two different hours at two zooms, which is the whole of the bug.
 */
internal fun pressHour(offsetY: Float, hourHeightPx: Float): Float =
    if (hourHeightPx <= 0f) 0f else (offsetY / hourHeightPx).coerceIn(0f, 23.999f)

/**
 * PRD §8: **does [r]'s drawn span contain a press at [offsetY] pixels**, at [hourHeightPx] pixels per hour?
 * The hit test behind the "edit…" chooser — see [pressHour] for why the scale is a parameter.
 */
internal fun pressSpans(r: PlacedRecord, offsetY: Float, hourHeightPx: Float): Boolean =
    offsetY >= r.startHour * hourHeightPx && offsetY <= r.endHour * hourHeightPx

/** PRD §8: is [r] a TASK PANEL — the thing the chooser's first row edits? Everything else here is not one. */
internal fun isTaskPanelRecord(r: PlacedRecord): Boolean =
    !r.reminder && !r.alarm && !r.sleep && !r.screenBreak && r.layer == null && r.restrictiveKind.isBlank()

/** PRD §8: is [r] a restrictive PERIOD the chooser can open the period editor on? */
internal fun isRestrictivePeriodRecord(r: PlacedRecord): Boolean =
    r.restrictiveKind.isNotBlank() && !r.screenBreak && r.layer == null

/**
 * PRD §8: is [r] a period the calendar draws a BOX for? **Every restrictive period but the sleep band.**
 *
 * A **sleep band draws itself** — §17's own orange box, with its own label and its own carving — so a period
 * box over it would be a second drawing of one statement; it is a `sleep` period in every other respect, the
 * menu's included.
 *
 * A **"no screen" period is the one that came back** (the user: *"the whole added period/panel/reminder/alarm
 * must be outlined in blue"*). It was excluded on 2026-09-12 because it asserts both layers, so the two
 * slopes are already painted over it and a box read as a second drawing of one statement. But the hatch and
 * the box do not say the same thing: a hatch is *nobody of this kind was unlocked here*, which the app draws
 * out of the OS log all day long, and the box's OUTLINE is *a hand stated this* — the one question a
 * derived hatch can never answer. With no box, the user's own no-screen period was the single thing they
 * could add to the calendar that left no trace they had added it. [periodDrawing]'s dots are the third mark
 * and the third question (*the machine's log disagrees*); all three are independent.
 */
internal fun isDrawnPeriodRecord(r: PlacedRecord): Boolean =
    isRestrictivePeriodRecord(r) && !r.sleep

/**
 * PRD §8: the rows of the **"restrictive period" chooser** at one point — one per period the cursor is on,
 * named by its kind, in [CALENDAR_EDIT_ROW_ORDER].
 *
 * One period, one row, `no screen` included. Until 2026-09-19 the `no screen` row also stood for a
 * "no computer unlocked" period overlapping a "no phone unlocked" one, and editing it edited both — the user's
 * old rule that a no-screen period IS "both layers". It is not any more: a "no screen" period only refuses the
 * tasks with a resilience of 0 to it and says nothing about computers or phones, so the two layer periods are
 * edited as what they are. Their overlap still COUNTS as no-screen time ([SchedulerDomain.companionPeriods]);
 * that is a reading, with no object behind it to edit.
 */
private fun periodEditChoices(hits: List<PlacedRecord>): List<CalendarEditChoice> =
    hits.filter(::isRestrictivePeriodRecord)
        .map { CalendarEditChoice(label = it.restrictiveKind, records = listOf(it), periodKind = it.restrictiveKind) }
        .sortedBy { periodRowRank(it.periodKind) }

/**
 * PRD §8: **the ordered rows of the calendar's "edit…" chooser** for the things [hits] says the cursor is on.
 *
 * **EVERY edit the calendar offers is a row of this table** — the menu beside it names no editor at all any
 * more. A position on the timeline carries as many truths as are drawn there, and each of them has an editor,
 * so a menu whose "Edit" took the top-most block could reach only one of them; "edit task", the last entry
 * that still stood outside, is the [EDIT_LABEL_TASK] row now. Three rules, and `CalendarEditChoicesTest`
 * holds them:
 *  - **the order is [CALENDAR_EDIT_ROW_ORDER]**, wherever a row came from;
 *  - **a chooser of one is not a chooser**: the caller collapses a single row into the menu itself (there is
 *    no "edit…" to open), and this function does the same one level down — a lone restrictive period is its
 *    own row under its kind's name rather than a "restrictive period" row that would open a chooser of one;
 *  - **the TASK is one row, however many panels of it the cursor is on.** The panels are occurrences of one
 *    task and the row edits the task, so two of them stacked at a point are not two rows offering the same
 *    window — while two panels of DIFFERENT tasks are two answers to "which task?" and stay two rows.
 *
 * [hits] is what the column's hit test found, not the whole day: this function ranks, it does not select.
 */
fun calendarEditChoices(hits: List<PlacedRecord>): List<CalendarEditChoice> {
    val rows = mutableListOf<CalendarEditChoice>()
    val panels = hits.filter(::isTaskPanelRecord)
    panels.groupBy { it.taskId }
        .forEach { (taskId, ofTask) -> if (taskId != null) rows += CalendarEditChoice(EDIT_LABEL_TASK, ofTask) }
    panels.forEach { rows += CalendarEditChoice(EDIT_LABEL_TASK_PANEL, listOf(it)) }
    val periods = periodEditChoices(hits)
    when (periods.size) {
        0 -> Unit
        1 -> rows += periods.single()
        else -> rows += CalendarEditChoice(EDIT_LABEL_RESTRICTIVE_PERIOD, emptyList(), children = periods)
    }
    hits.filter { it.reminder }.forEach { rows += CalendarEditChoice(EDIT_LABEL_REMINDER, listOf(it)) }
    hits.filter { it.alarm && !it.timer }.forEach { rows += CalendarEditChoice(EDIT_LABEL_ALARM, listOf(it)) }
    hits.filter { it.alarm && it.timer }.forEach { rows += CalendarEditChoice(EDIT_LABEL_TIMER, listOf(it)) }
    // PRD §17: the RULE behind a sleep band, not the band — which is a `sleep` period row above, laid by
    // `periodEditChoices` like any other. Two objects, two rows, exactly as `task` and `task panel` are.
    hits.filter { it.sleep }.forEach { rows += CalendarEditChoice(EDIT_LABEL_SLEEP_SCHEDULE, listOf(it)) }
    return rows.sortedBy(::editRowRank)
}

/**
 * PRD §8 **"edit…"**: **the things at the cursor as the elements the one add/edit window edits** — the other
 * reading of the same [hits] [calendarEditChoices] ranks, and the list that window's search bar is confined
 * to.
 *
 * It is deliberately NOT everything that has a chooser row, and the three it drops are dropped for one
 * reason each:
 *  - **a timer** draws its marker from a countdown whose remaining time is DERIVED state (docs/invariants/persistence.md's
 *    table), so there is no start on it to be given;
 *  - **the `task` and `sleep schedule` rows** name objects the calendar does not lay — the §13 task window
 *    and the §17 recurring rule — and both keep their own menu entry beside "edit…". Copying their fields in
 *    here would be a second editor for a thing that already has one;
 *  - **a screen break and a layer region** are the app's own drawings, not a hand's.
 *
 * A DERIVED period (a past Inactivity band, a §17 wind-down hour) IS here, with a null
 * [CalendarElements.Draft.existingId] — it has no panel behind it, so saving it is what MATERIALIZES it,
 * exactly as the period editor's Save always did.
 */
fun calendarElementDrafts(hits: List<PlacedRecord>): List<CalendarElements.Draft> =
    hits.mapNotNull { hit ->
        when {
            isTaskPanelRecord(hit) ->
                CalendarElements.Draft(
                    kind = CalendarElements.Kind.TaskPanel,
                    existingId = hit.entryId,
                    name = hit.title,
                    startMillis = hit.fullStartMillis,
                    endMillis = hit.fullEndMillis,
                    taskId = hit.taskId,
                    pins = hit.pins,
                )
            isRestrictivePeriodRecord(hit) ->
                CalendarElements.Draft(
                    kind = CalendarElements.Kind.RestrictivePeriod,
                    existingId = hit.entryId,
                    name = PeriodKinds.periodTitle(hit.restrictiveKind),
                    startMillis = hit.fullStartMillis,
                    endMillis = hit.fullEndMillis,
                    startBound =
                        if (SchedulerDomain.isOpenPast(hit.fullStartMillis)) CalendarElements.Bound.Infinite
                        else CalendarElements.Bound.At,
                    endBound =
                        if (SchedulerDomain.isOpenFuture(hit.fullEndMillis)) CalendarElements.Bound.Infinite
                        else CalendarElements.Bound.At,
                    periodKind = hit.restrictiveKind,
                )
            hit.reminder ->
                CalendarElements.Draft(
                    kind = CalendarElements.Kind.Reminder,
                    existingId = hit.entryId,
                    name = hit.title,
                    startMillis = hit.fullStartMillis,
                    endMillis = hit.fullStartMillis,
                    // PRD §14: the tag's panel id carries the reminder it is an occurrence of, so the window
                    // edits the tag without having to be told its identity a second way.
                    reminderId = reminderIdOfPanel(hit.entryId),
                    reminderChecked = hit.checked,
                    reminderPinned = hit.pinned,
                )
            // PRD §18: the marker's `entryId` IS the alarm's id (`App.kt` builds it that way), so the ring
            // the user right-clicked names its rule with no second lookup. Its weekdays, alert and armed
            // state are read off that alarm by the caller, which holds the list.
            hit.alarm && !hit.timer && hit.entryId != null ->
                CalendarElements.Draft(
                    kind = CalendarElements.Kind.Alarm,
                    existingId = hit.entryId,
                    name = hit.title,
                    startMillis = hit.fullStartMillis,
                    endMillis = hit.fullStartMillis,
                )
            else -> null
        }
    }

/**
 * PRD §8 (user rule 2026-10-01): **the distinct THINGS at the cursor** — what the Search window the calendar's "edit…"
 * opens lists there, so the menu says "edit…" exactly when that is more than one: a task (however many of its boxes),
 * a kind of period — a drawn one or a LAYER band ([layerHits], the hatch read off the lock history, which is in no
 * other hit list), a reminder, an alarm, a timer. Keyed as `SearchDomain.keyOf` keys them.
 */
fun calendarThingsAt(hits: List<PlacedRecord>, layerHits: List<PlacedRecord>): Set<String> =
    buildSet {
        for (hit in hits) {
            when {
                isTaskPanelRecord(hit) -> add(hit.taskId?.let { "Task/" + it.value } ?: ("Panel/" + hit.entryId))
                isRestrictivePeriodRecord(hit) -> add("RestrictivePeriod/" + hit.restrictiveKind)
                hit.reminder -> add("Reminder/" + (reminderIdOfPanel(hit.entryId).ifBlank { hit.entryId.orEmpty() }))
                hit.alarm && hit.timer -> add("Timer/" + hit.entryId)
                hit.alarm -> add("Alarm/" + hit.entryId)
            }
        }
        for (band in layerHits) add("RestrictivePeriod/" + layerKindOf(band))
    }

/** The kind of period a layer band is: its layer's own, or its FAKE one ("not on a …"). */
private fun layerKindOf(band: PlacedRecord): String {
    val layer = band.layer ?: return ""
    return if (band.layerFake) PeriodKinds.fakeLayerKind(layer) else PeriodKinds.layerKind(layer)
}

private fun fullRange(r: PlacedRecord) = TaskTimeRange(r.fullStartMillis, r.fullEndMillis)

/** [record] over [piece] of its own span, as this day's column draws it; null where the piece is not in the day. */
private fun pieceOf(record: PlacedRecord, piece: TaskTimeRange, midnightMillis: Long): PlacedRecord? {
    if (piece == fullRange(record)) return record
    val startHour = maxOf(record.startHour, (piece.startEpochMillis - midnightMillis) / 3_600_000f)
    val endHour = minOf(record.endHour, (piece.endEpochMillis - midnightMillis) / 3_600_000f)
    if (endHour <= startHour) return null
    return record.copy(
        startHour = startHour,
        endHour = endHour,
        fullStartMillis = piece.startEpochMillis,
        fullEndMillis = piece.endEpochMillis,
        openStart = record.openStart && piece.startEpochMillis == record.fullStartMillis,
        startFollowsLine = record.startFollowsLine && piece.startEpochMillis == record.fullStartMillis,
        endFollowsLine = record.endFollowsLine && piece.endEpochMillis == record.fullEndMillis,
    )
}

/** Each layer kind's stretches, off the bands ([SchedulerDomain.kindsDerivedFromLayers]'s input). */
internal fun layerKindRegions(layerBands: List<PlacedRecord>): Map<String, List<TaskTimeRange>> =
    layerBands.groupBy(::layerKindOf).mapValues { (_, bands) -> SchedulerDomain.mergeOccupied(bands.map(::fullRange)) }

/**
 * PRD §8 (user rule 2026-10-02): **the task panels the user placed among [blocks]**, as
 * [SchedulerDomain.layerRetractionCuts] asks for them — each with its task and its span. [dragged] is the block a
 * drag holds and where the drag has it: it counts whoever placed it (the release makes it the user's), at the
 * bounds of the preview.
 *
 * **Each panel where it STANDS** (anomaly 2026-10-08: *"the held task panel retracts to $now line$, but strangely
 * both "no computer unlocked" and "no phone unlocked" are retracted in the 15min break right after"*): a screen
 * break among [breaks] that [refuses] the panel's task cuts a hole in its drawing ([layoutWithBreakHoles], the same
 * question asked of the same kind), and where the panel does not stand it takes nothing from the layers — a panel a
 * break covers end to end takes nothing at all.
 */
internal fun placedPanelSpans(
    blocks: List<PlacedRecord>,
    dragged: Pair<String, TaskTimeRange>? = null,
    breaks: List<PlacedRecord> = emptyList(),
    refuses: (TaskId?, String) -> Boolean = { _, _ -> true },
): List<Pair<TaskId?, TaskTimeRange>> =
    blocks.flatMap { block ->
        if (!isTaskPanelRecord(block) || block.inactivity) return@flatMap emptyList()
        val held = dragged?.takeIf { calendarBlockKey(block) == it.first }
        val span =
            when {
                held != null -> held.second
                block.entryId != null && block.outline == SchedulerDomain.PanelOutline.User -> fullRange(block)
                else -> return@flatMap emptyList()
            }
        val holes =
            breaks.filter {
                it.fullEndMillis > span.startEpochMillis && it.fullStartMillis < span.endEpochMillis &&
                    refuses(block.taskId, it.breakKind.ifBlank { PeriodKinds.INACTIVITY })
            }.map(::fullRange)
        val standing = if (holes.isEmpty()) listOf(span) else SchedulerDomain.subtractRegions(listOf(span), holes)
        standing.map { block.taskId to it }
    }

/**
 * PRD §8 (user rule 2026-10-02): **the layer bands as the task panels placed by hand leave them** — cut wherever
 * such a panel lies in a period the bands derive that refuses its task ([SchedulerDomain.layerRetractionCuts]): by
 * default an on-screen task where both layers fall, which is a "no screen" period. Always from the bands AT REST,
 * so what a drag retracts grows back as it recedes.
 */
internal fun layerBandsAroundPlaced(
    layerBands: List<PlacedRecord>,
    placed: List<Pair<TaskId?, TaskTimeRange>>,
    config: PeriodKindConfig,
    refuses: (TaskId?, String) -> Boolean,
    midnightMillis: Long,
): List<PlacedRecord> {
    if (layerBands.isEmpty() || placed.isEmpty()) return layerBands
    val cuts = SchedulerDomain.layerRetractionCuts(layerKindRegions(layerBands), placed, config, refuses)
    if (cuts.isEmpty()) return layerBands
    return layerBands.flatMap { band ->
        SchedulerDomain.subtractRegions(listOf(fullRange(band)), cuts).mapNotNull { pieceOf(band, it, midnightMillis) }
    }
}

/**
 * PRD §8 (anomaly 2026-10-02): **the periods the account's rules derive from the layer bands, for the hover
 * bubble** — "No screen" where "no computer unlocked" and "no phone unlocked" both fall. Nothing draws them (the
 * two hatches are the drawing), so the bubble is where they are named; a stretch a [stated] period or sleep band
 * already names that kind over (itself or as a companion) is left to it.
 */
internal fun derivedLayerPeriods(
    layerBands: List<PlacedRecord>,
    stated: List<PlacedRecord>,
    config: PeriodKindConfig,
    midnightMillis: Long,
): List<PlacedRecord> {
    val derived = SchedulerDomain.kindsDerivedFromLayers(layerKindRegions(layerBands), config)
    if (derived.isEmpty()) return emptyList()
    val dayEndMillis = midnightMillis + 24L * 3_600_000L
    return derived.flatMap { (kind, spans) ->
        val named =
            stated.filter {
                // A break band names its own "No screen" in the bubble.
                (it.screenBreak && kind == PeriodKinds.NO_SCREEN) ||
                    kind in config.kindsOf(if (it.sleep) PeriodKinds.SLEEP else it.restrictiveKind)
            }.map(::fullRange)
        SchedulerDomain.subtractRegions(spans, named).mapNotNull { span ->
            val startHour = ((span.startEpochMillis - midnightMillis) / 3_600_000f).coerceIn(0f, 24f)
            val endHour = ((span.endEpochMillis - midnightMillis) / 3_600_000f).coerceIn(0f, 24f)
            if (endHour <= startHour || span.endEpochMillis <= midnightMillis || span.startEpochMillis >= dayEndMillis) {
                null
            } else {
                PlacedRecord(
                    title = PeriodKinds.periodTitle(kind),
                    startHour = startHour,
                    endHour = endHour,
                    scheduled = false,
                    restrictiveKind = kind,
                    fullStartMillis = span.startEpochMillis,
                    fullEndMillis = span.endEpochMillis,
                )
            }
        }
    }
}

/**
 * PRD §14: **the reminder a manual tag's panel id names** — `chore-manual/{reminderId}/{n}` read back. Blank
 * for anything else (a generated tag, a null id), which is the same answer a blank field gives: mint a fresh
 * reminder on Save.
 */
private fun reminderIdOfPanel(panelId: String?): String {
    val id = panelId ?: return ""
    if (!id.startsWith(SchedulerDomain.MANUAL_REMINDER_PREFIX)) return ""
    return id.removePrefix(SchedulerDomain.MANUAL_REMINDER_PREFIX).substringBeforeLast('/')
}

/**
 * PRD §8: **the row a DOUBLE-CLICK on [record] opens** — the same table, so the two can never open two
 * different windows for one thing, but never the [EDIT_LABEL_TASK] row.
 *
 * A double-click is a gesture ON an object: it opens the thing under the pointer, and the task behind a panel
 * is not what was double-clicked (it is the row above it in the chooser, which is where the user asks for it
 * by name). Null where the table has no row for the block at all — then there is nothing to open.
 */
internal fun calendarBlockEditChoice(record: PlacedRecord): CalendarEditChoice? =
    calendarEditChoices(listOf(record)).firstOrNull { it.label != EDIT_LABEL_TASK }

// ---------------------------------------------------------------------------------------------------------
// PRD §8: how overlapping restrictive periods are DRAWN.
// ---------------------------------------------------------------------------------------------------------

/**
 * PRD §8: **one drawn box of the period layer — ONE period**, over its own hours. [records] holds that period alone
 * (a list for the readers that were written for a shared box: the label, the outline, the gesture's move).
 */
data class PeriodSegment(
    val startHour: Float,
    val endHour: Float,
    /** The period this box is. Exactly one. */
    val records: List<PlacedRecord>,
)

/**
 * PRD §8: **every restrictive period is its own full-width box, with its own outline** (user rule 2026-10-05).
 *
 * A period added 10–12 over a period 11–13 is two boxes that overlap from 11 to 12: the blue outline goes round
 * 10–12, and the outline the other one had goes on round 11–13. Until then the periods were cut at every boundary and
 * each stretch drawn once — three boxes, the middle one wearing the strongest hand's outline — which drew a period
 * the user had just added as two boxes and broke the outline of the one already there.
 *
 * What stays: a period never shares the column's WIDTH (Overlap Mode's side-by-side answer is for task panels
 * fighting over the same hours; several statements about one stretch are not competitors), and nothing here merges
 * the periods themselves — [SchedulerDomain.unifyNoScreenPeriods] is the one place periods are fused, in the state.
 * In the timeline's order, so of two overlapping boxes the later-starting one is drawn, and pressed, on top.
 */
fun periodSegments(periods: List<PlacedRecord>): List<PeriodSegment> =
    periods
        .filter { it.endHour > it.startHour }
        .sortedWith(compareBy({ it.startHour }, { calendarBlockKey(it) }))
        .map { PeriodSegment(it.startHour, it.endHour, listOf(it)) }

/** PRD §8: the label of a period's box, at its top left: the period's title. */
fun periodSegmentLabel(segment: PeriodSegment): String =
    segment.records.joinToString(", ") { it.title.ifBlank { SchedulerDomain.UNTITLED_LABEL } }

/**
 * PRD §8: the outline a period's box wears — **its own period's** ([SchedulerDomain.panelOutline]: blue for a hand,
 * orange for a repeating rule, grey for the app's dynamic periods, none for a derived stretch). The user's layer
 * example reads the same as it did: a `no computer unlocked` stretch that is OS evidence for one hour and the user's
 * extension for the next draws unoutlined, then blue.
 */
fun periodSegmentOutline(segment: PeriodSegment): SchedulerDomain.PanelOutline =
    when {
        segment.records.any { it.outline == SchedulerDomain.PanelOutline.User } ->
            SchedulerDomain.PanelOutline.User
        segment.records.any { it.outline == SchedulerDomain.PanelOutline.Pattern } ->
            SchedulerDomain.PanelOutline.Pattern
        segment.records.any { it.outline == SchedulerDomain.PanelOutline.Dynamic } ->
            SchedulerDomain.PanelOutline.Dynamic
        else -> SchedulerDomain.PanelOutline.None
    }

/**
 * PRD §8: the panel side a time-edge resize moves — the ONE reading of it, used both by the hover tile that
 * shows the shape and by the gesture that holds it for the drag. Two readings is how a strip starts wearing
 * the other edge's arrow.
 */
internal fun panelResizeEdgeOf(edge: CalendarEdge): PanelResizeEdge = when (edge) {
    CalendarEdge.Start -> PanelResizeEdge.Top
    CalendarEdge.End -> PanelResizeEdge.Bottom
}

/**
 * PRD §8 Overlap Mode: the panel side a shared-width [WeightHandle] moves, read from which of its two
 * halves the pointer is on.
 *
 * A half lies OVER one of the two neighbours, and what a press there moves is that neighbour's edge facing
 * the boundary — so the LEFT half takes the left panel's RIGHT edge. Also the ONE reading: the hover tiles
 * split the handle by layout order and the drag splits it by pointer x, and they must answer alike.
 *
 * Note what this function is never asked about: the column's own left and right borders. [weightHandles]
 * emits a handle only BETWEEN two panels, so a panel at the far left of its day column has no strip on its
 * left, no shape there, and no press that could resize it from that side.
 */
internal fun weightHandleEdge(onLeftHalf: Boolean): PanelResizeEdge =
    if (onLeftHalf) PanelResizeEdge.Right else PanelResizeEdge.Left

/** PRD §8 Overlap Mode: a draggable boundary between two horizontally-adjacent panels in one time slice. */
data class WeightHandle(
    val topHour: Float,
    val bottomHour: Float,
    /** Current split position as a fraction of the column width (where the boundary sits). */
    val boundaryFraction: Float,
    /** Backing panel ids of the panel left / right of the boundary (every id of a merged block). */
    val leftIds: List<String>,
    val rightIds: List<String>,
    /** Weight of the panels left of this pair in the slice, the slice total, and the pair's combined weight. */
    val leftSumWeight: Double,
    val totalWeight: Double,
    val pairWeight: Double,
    /** One of the two has a stated percentage: the numbers above are fractions of the column, and so is what a drag gives. */
    val stated: Boolean = false,
)

/**
 * PRD §8 Overlap Mode: the vertical edges the user can drag to re-divide shared width. One handle per
 * adjacent panel pair within each overlap time slice (only between panels — a green record block has no
 * weight to adjust). The geometry ([leftSumWeight]/[totalWeight]/[pairWeight]) lets a drag map a pointer
 * x to new weights while the other panels' shares stay fixed.
 */
fun weightHandles(blocks: List<PlacedRecord>): List<WeightHandle> {
    if (blocks.size < 2) return emptyList()
    val boundaries = mutableSetOf<Float>()
    for (b in blocks) {
        boundaries.add(b.startHour)
        boundaries.add(b.endHour)
    }
    // `sortedSetOf` is JVM-only (java.util.TreeSet); collect distinct boundaries then sort so this
    // file also compiles for the Kotlin/Native (iOS) and JS targets.
    val bounds = boundaries.sorted()
    val out = mutableListOf<WeightHandle>()
    for (i in 0 until bounds.size - 1) {
        val a = bounds[i]
        val b = bounds[i + 1]
        if (b <= a) continue
        val active = blocks
            .filter { it.startHour <= a && it.endHour >= b }
            .sortedWith(compareBy({ it.startHour }, { calendarBlockKey(it) }))
        if (active.size < 2) continue
        if (active.any { it.presence != null }) {
            // Between neighbours of one layer, where nothing above hides the boundary.
            val pieces = widthPieces(blocks, a, b)
            for ((layer, row) in pieces.groupBy { it.layer }) {
                for ((left, right) in row.zipWithNext()) {
                    if (left.block.entryIds.isEmpty() || right.block.entryIds.isEmpty()) continue
                    if (pieces.any { it.layer > layer && it.x < right.x + WIDTH_EPS && it.x + it.width > right.x - WIDTH_EPS }) continue
                    out.add(
                        WeightHandle(
                            topHour = a,
                            bottomHour = b,
                            boundaryFraction = right.x.toFloat(),
                            leftIds = left.block.entryIds,
                            rightIds = right.block.entryIds,
                            leftSumWeight = left.x.toDouble(),
                            totalWeight = 1.0,
                            pairWeight = left.width + right.width,
                            stated = true,
                        ),
                    )
                }
            }
            continue
        }
        val total = active.sumOf { it.layoutWeight }.let { if (it <= 0.0) active.size.toDouble() else it }
        var leftSum = 0.0
        for (j in active.indices) {
            val w = active[j].layoutWeight
            val right = active.getOrNull(j + 1)
            if (right != null && active[j].entryIds.isNotEmpty() && right.entryIds.isNotEmpty()) {
                out.add(
                    WeightHandle(
                        topHour = a,
                        bottomHour = b,
                        boundaryFraction = ((leftSum + w) / total).toFloat(),
                        leftIds = active[j].entryIds,
                        rightIds = right.entryIds,
                        leftSumWeight = leftSum,
                        totalWeight = total,
                        pairWeight = w + right.layoutWeight,
                    ),
                )
            }
            leftSum += w
        }
    }
    return out
}

private fun coalesceSlices(raw: Map<String, MutableList<PanelSlice>>): Map<String, List<PanelSlice>> {
    // Coalesce vertically adjacent slices with matching x/width (the common no-overlap case → 1 slice).
    return raw.mapValues { (_, slices) ->
        val merged = mutableListOf<PanelSlice>()
        for (s in slices) {
            val last = merged.lastOrNull()
            if (last != null && last.layer == s.layer && approxEq(last.bottomHour, s.topHour) &&
                approxEq(last.xFraction, s.xFraction) && approxEq(last.widthFraction, s.widthFraction)
            ) {
                merged[merged.lastIndex] = last.copy(bottomHour = s.bottomHour)
            } else {
                merged.add(s)
            }
        }
        merged
    }
}

private fun monthLabel(date: LocalDate): String =
    "${date.month.displayName} ${date.year}"

private val Month.displayName: String
    get() = name.lowercase().replaceFirstChar { it.uppercase() }

private fun hourLabel(hour: Int): String {
    val period = if (hour < 12) "AM" else "PM"
    val twelve = when (val h = hour % 12) {
        0 -> 12
        else -> h
    }
    return "$twelve $period"
}

/**
 * PRD §7 Lateral menu: a persistent left rail. Its first element, under its search bar (user rule 2026-11-14), is the
 * page-navigation button (present on every feature page) — the ONE thing of it that is not the user's (user rule 2026-10-08: *"Make the entire left-side menu
 * of the app customizable, except for the top button that allows the user to switch between pages"*). Everything
 * under it is [items]: the user's list ([customMenuRows], rows of the menu's Search window) of windows' buttons and controls of the app
 * ([MenuControl], [MenuControlItem]), which starts as what the menu used to hold ([CustomMenuButtons.DEFAULTS]).
 * **A window's button opens a NEW window at every click** — never closes one, and is never drawn as "open" (the
 * window bar says what is open). A right-click beside the items offers [onReset], so an emptied menu can still be filled.
 */
@Composable
fun LateralMenu(
    page: OmniPage,
    onPageSelected: (OmniPage) -> Unit,
    /** Everything under the page button: the user's items ([customMenuRows]), given what the menu's bar holds. */
    items: (query: String) -> MenuItemRows = { MenuItemRows.NONE },
    /** The page's menu back to its default items. */
    onReset: () -> Unit = {},
    /** Bumped by the caller, which brings the menu's end into view when it adds an item there. */
    scrollToEnd: Int = 0,
    modifier: Modifier = Modifier,
    /**
     * User rule 2026-11-13: the menu is a Search window — its configuration (what its bar holds, its ▾'s settings), kept
     * by `App` as any Search window's; null where nothing keeps it (a test): the menu keeps it while it is drawn.
     */
    config: org.example.project.scheduler.domain.SearchDomain.Config? = null,
    onConfigChange: (org.example.project.scheduler.domain.SearchDomain.Config) -> Unit = {},
    /**
     * Anomaly 2026-11-19 (*"The left-side menu doesn't seem like a normal search window, even though I asked that only the
     * background color is the only difference in the logic"*): **the app's one builder of a Search window drawn inside
     * something** (`App.embeddedSearchOf`) — the account's state, the rows' openers, the actions' handlers, its gestures
     * committed. Null where the app gives none (a test): a Search window over nothing.
     */
    search: (@Composable (EmbeddedSearchRequest, Modifier) -> Unit)? = null,
) {
    // docs/general/window_row.md § *Right-click menus*: one menu, on its margin as on its background ([WindowMenu]).
    val menu = remember { WindowMenu() }
    val ownActions = listOf(MenuAction("Reset") { onReset() })
    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(LEFT_MENU_WIDTH)
            // User rule 2026-11-13: *"with a specific background color"* — the menu's own, not the windows'.
            .background(CalColors.menuBackground)
            .border(1.dp, CalColors.grid)
            // A right-click no item answered (they consume theirs): the menu's own, on its empty part.
            .then(contextMenuModifier(enabled = true, key = "menu-background") { menu.open = true })
            .padding(top = 6.dp),
    ) {
        // The collapse toggle is NOT here — it's a bookmark on this menu's right border (in App), so it stays
        // visible after the whole menu slides off-screen.

        // User rule 2026-11-13: *"Make the left-side menu a Search window as well"*. The very [SearchWindow], its
        // search section alone — the page selector the first element of its list (user rule 2026-11-14): its bar finds
        // among the items, its ▾ opens its configurations, its background menu shows its parts after the menu's own
        // entries. Its list is the menu's items, drawn by the menu's code ([MenuSearchRows]): they keep their order,
        // their folders and their drag.
        var held by remember { mutableStateOf(LATERAL_MENU_SEARCH) }
        // Anomaly 2026-11-14: the parts its background menu shows or hides are kept across a restart ([rememberKeptParts]).
        // docs/general/window_row.md (*"has no header, no sections"*): never shown, whatever was kept.
        var splits by rememberKeptParts(LATERAL_MENU_ID, EMBEDDED_SEARCH_SPLITS, fixed = ::rowsAloneParts)
        val shownConfig = config ?: held
        val setConfig: (org.example.project.scheduler.domain.SearchDomain.Config) -> Unit = { if (config == null) held = it else onConfigChange(it) }
        val query = shownConfig.query
        val given = items(query)
        val menuRows = run {
                // User rule 2026-11-14: *"The feature page selector must be an element, so it must appear below the
                // search bar"* — the first of the menu's rows, found by the bar as the items are: by the page it shows,
                // or by any page it leads to. Never moved: the items are dragged below it.
                // User 2026-12-09 (docs/general/window_row.md): the window's configuration says what is drawn — the selector is a row
                // it pins ([SearchDomain.Config.pinned]), found by the bar from its row ("Search text from row 2", by
                // [MenuSearchRows.answers]); the items are what "In the left-side menu of" lists.
                MenuSearchRows(
                    rows = listOf(GivenRow(PAGE_SELECTOR_ROW, page.label, movable = false)) + given.rows,
                    answers = { key, q -> if (key == PAGE_SELECTOR_ROW) pageSelectorAnswers(q, page) else q.isBlank() || org.example.project.scheduler.domain.SearchDomain.matchRank(given.rows.firstOrNull { it.key == key }?.title ?: "", q) != null },
                    row = { key, arranging ->
                        // In a box of its own: open, its list is a node of the layout, and the column's gap, given to
                        // it, moved every item under it (anomaly 2026-11-01, `LateralMenuShiftTest`).
                        if (key == PAGE_SELECTOR_ROW) PageSelectorRow(page, onPageSelected, onReset)
                        else given.row(key, arranging)
                    },
                    onActivate = { key -> if (key != PAGE_SELECTOR_ROW) given.onActivate(key) },
                    onArrange = given.onArrange,
                    onGroup = given.onGroup,
                    backgroundActions = ownActions,
                    levelStep = NESTING_STEP,
                    rowGap = MENU_ROW_GAP,
                    // The window bar is drawn OVER this menu along the bottom of the app (WindowBar), so the list ends a
                    // bar's height lower: scrolled to the end, the last item always clears the bar. Always, not only
                    // while the bar shows — the menu does not jump when a window opens or closes.
                    bottomPadding = 12.dp + WINDOW_TRAY_HEIGHT,
                    scrollToEnd = scrollToEnd,
                ).also { it.menu = menu }
            }
        // The Search window's section has its own margin: with this much more, its items stand under the page button.
        val menuModifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 2.dp)
        if (search != null) {
            search(
                EmbeddedSearchRequest(
                    config = shownConfig,
                    onConfigChange = setConfig,
                    onDrop = null,
                    splits = splits,
                    onSplitsChange = { splits = it },
                    openedConfig = LATERAL_MENU_SEARCH,
                    menuList = menuRows,
                    relevantSettings = LATERAL_MENU_RELEVANT,
                ),
                menuModifier,
            )
        } else {
            val nothing = remember { org.example.project.scheduler.state.SchedulerState.empty() }
            SearchWindow(
                state = nothing,
                openers = OPTION_OPENERS,
                onStartTaskNow = {},
                onGoToTaskTree = { _, _ -> },
                onDeepCopyCell = {},
                actionHandlers = OPTION_HANDLERS,
                onIntent = {},
                onDismiss = {},
                config = shownConfig,
                onConfigChange = setConfig,
                openedConfig = LATERAL_MENU_SEARCH,
                relevantSettings = LATERAL_MENU_RELEVANT,
                splits = splits,
                onSplitsChange = { splits = it },
                embedded = true,
                menuList = menuRows,
                modifier = menuModifier,
            )
        }
    }
}

/** The left-side menu's width: *"not resizable"* by its sides (docs/general/window_row.md § *Characteristics of some windows*). */
internal val LEFT_MENU_WIDTH = 188.dp

/**
 * docs/general/window_row.md § *Characteristics of some windows*: the left-side menu and the system tray *"has no header, no sections"* — their rows
 * alone, whatever an older build kept of its parts.
 */
internal fun rowsAloneParts(kept: SearchSplits): SearchSplits =
    kept.copy(headerRemoved = true, searchRemoved = false, searchHidden = false, actionsRemoved = true, addedRemoved = true, sectionHeadsRemoved = true)

/**
 * User rule 2026-11-04: the lateral menu's [MenuControlHost], for the Search window's actions that ARE a control of the
 * menu (`SearchDomain.APP_SETTING_CONTROL_ACTIONS`): drawn by [MenuControlItem] there too, so the action and the menu's
 * item are one drawing. `App` provides it over every window; null elsewhere (a test, a preview), where they draw nothing.
 */
val LocalMenuControlHost = androidx.compose.runtime.compositionLocalOf<MenuControlHost?> { null }

/** The left-side menu's page selector as a row of its list ([LateralMenu]): no item of the user's has this id. */
internal const val PAGE_SELECTOR_ROW: String = org.example.project.scheduler.domain.SearchDomain.PAGE_SELECTOR_ITEM

/**
 * What the controls of the app that can stand in the lateral menu ([MenuControl]) read and do — `App`'s, handed to
 * [MenuControlItem]. One holder, so a new control is one more field here and not one more parameter down three
 * composables.
 */
class MenuControlHost(
    val state: org.example.project.scheduler.state.SchedulerState,
    /** Whether the user is in "sleeping" mode. */
    val sleeping: Boolean,
    /** What the Online window's button says after its name ("☁ Synced", "✈ Offline"), or null. */
    val onlineStatus: String?,
    val displayMode: CalendarDisplayMode,
    val onSetVoice: (Boolean) -> Unit,
    val onSetNotifications: (Boolean) -> Unit,
    val onLookAwayNow: () -> Unit,
    val onSwitchTask: () -> Unit,
    val onToggleSleepWork: () -> Unit,
    val onPingThisTime: () -> Unit,
    val onOpenOnline: () -> Unit,
    val onSetAutoSchedule: (Boolean) -> Unit,
    val onSetReminders: (Boolean) -> Unit,
    val onSetScreenBreaks: (Boolean) -> Unit,
    val onSetDisplayMode: (CalendarDisplayMode) -> Unit,
    val onSetPlanTimeLimit: (Double?) -> Unit,
    val onSetMinimumTimeWeight: (Double) -> Unit,
    /** The user's rules ([MenuControl.UserRules]). */
    val onSetUserRules: (String) -> Unit = {},
    /**
     * The generated script ([MenuControl.GeneratedScript]): the app's clock, and the user's edit of its text — the text
     * they were shown, what they made of it, when it was shown; false: refused.
     */
    val nowMillis: () -> Long = { org.example.project.time.SystemAppClock.nowMillis() },
    val onEditScript: (before: String, after: String, shownAtMillis: Long) -> Boolean = { _, _, _ -> false },
    val onSetSleepSchedule: (org.example.project.scheduler.model.SleepSchedule) -> Unit,
    val onSetSoundVolume: (Double) -> Unit,
    /** User rule 2026-10-18: every sound of the app off on this device, or back on. */
    val onSetSoundMuted: (Boolean) -> Unit = {},
    /** Whether pop-ups keep away from the bottom right ([MenuControl.PopupsFarFromBottomRight]). */
    val onSetPopupsFarFromBottomRight: (Boolean) -> Unit = {},
    /** The Claude Code logs as last read, the directory they are read from set, and read again. */
    val claudeLogs: org.example.project.claudelogs.ClaudeLogCatalog = org.example.project.claudelogs.ClaudeLogCatalog.EMPTY,
    val onSetClaudeLogsDirectory: (String) -> Unit = {},
    val onRefreshClaudeLogs: () -> Unit = {},
    /** How loud Claude Code's own sounds are, null where nothing here sets it, and the change. */
    val claudeSoundsVolume: Double? = null,
    val onSetClaudeSoundsVolume: (Double) -> Unit = {},
    /** User rule 2026-11-03: the project's usage as last read (null: never), why the last press read nothing, and the button. */
    val projectUsage: org.example.project.scheduler.domain.ProjectUsage? = null,
    val projectUsageMiss: org.example.project.scheduler.domain.ProjectUsageMiss? = null,
    val onRefreshProjectUsage: () -> Unit = {},
    /**
     * User rule 2026-11-04 (docs/SERVER_SETUP.md): the Supabase project chosen on this device (null: the built-in one),
     * whether it awaits a restart, and the choice — null for the built-in project.
     */
    val serverChoice: org.example.project.scheduler.sync.SupabaseConfig? = null,
    val serverChangePending: Boolean = false,
    /** Whether the server has every migration this build needs (null: no sync on this build). */
    val serverVersion: org.example.project.scheduler.domain.ServerVersion? = null,
    val onChooseServer: (org.example.project.scheduler.sync.SupabaseConfig?) -> Unit = {},
    /** What this device's logged calls drew this month: the egress the app can see. */
    val deviceMonthUsage: org.example.project.scheduler.domain.DeviceMonthUsage? = null,
    /** The memory limits changed: the project database's, this device's (null: unchanged). */
    val onSetDatabaseLimits: (serverBytes: Long?, deviceBytes: Long?) -> Unit = { _, _ -> },
)

/**
 * User rule 2026-10-08: **a control of the app, drawn as an item of the lateral menu** — a switch, a field, a button
 * that acts. Each branch is the drawing that control has where it lives (the menu's own rows, the calendar's
 * configuration's fields, the Sleep fields, the volume's slider): never a second look for the menu. [title] is the
 * name the user gave the item, or null for the control's own — which some change with what they would do ("Sleep" /
 * "Work").
 */
@Composable
internal fun MenuControlItem(control: MenuControl, title: String?, host: MenuControlHost) {
    val bindings = host.state.shortcutBindings
    @Composable
    fun switchRow(label: String, checked: Boolean, chord: String? = null, onChange: (Boolean) -> Unit) {
        ShortcutHint(chord = chord, modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = onChange)
            }
        }
    }
    when (control) {
        // PRD §11/§15: the app's VOICE on/off — every notification it posts is also spoken, so this one switch
        // governs all of them. The notifications themselves keep posting when it is off.
        MenuControl.Voice -> switchRow(title ?: control.title, host.state.notificationVoiceEnabled, onChange = host.onSetVoice)
        // PRD §11 Notifications: silence every notification the app posts (and clear what the OS is still showing).
        // It duplicates a system-wide chord, so it names it on hover, read live off the account's own bindings.
        // User rule 2026-10-18: no voice, no notification sound, no ringing — on this device.
        MenuControl.MuteAll -> switchRow(title ?: control.title, host.state.soundMuted, onChange = host.onSetSoundMuted)
        MenuControl.PopupsFarFromBottomRight ->
            switchRow(title ?: control.title, host.state.popupsFarFromBottomRight, onChange = host.onSetPopupsFarFromBottomRight)
        MenuControl.Notifications ->
            switchRow(
                title ?: control.title, host.state.notificationsEnabled,
                chord = GlobalShortcutBindings.chordOf(bindings, GlobalShortcut.ToggleNotifications), onChange = host.onSetNotifications,
            )
        // PRD §15 (20s look-away): take the 20s pause now. Never gated on the cadence's current state.
        MenuControl.LookAwayNow ->
            MenuButton(
                label = title ?: control.title, active = false, onClick = host.onLookAwayNow,
                chord = GlobalShortcutBindings.chordOf(bindings, GlobalShortcut.LookAwayNow),
            )
        // PRD §7 "Switch task": refuse the task the now-line is on, so a DIFFERENT one starts from now.
        MenuControl.SwitchTask ->
            MenuButton(
                label = title ?: control.title, active = false, onClick = host.onSwitchTask,
                chord = GlobalShortcutBindings.chordOf(bindings, GlobalShortcut.SwitchTask),
            )
        // Sleep/Work toggle: "Sleep" when working (press it when going away), "Work" when sleeping.
        MenuControl.SleepWork ->
            MenuButton(label = title ?: if (host.sleeping) "Work" else "Sleep", active = host.sleeping, onClick = host.onToggleSleepWork)
        // `docs/scheduler/scheduler_requirements.md`: "ping this time", which only places a "user action" at the current time.
        MenuControl.Away ->
            MenuButton(
                label = title ?: control.title, active = false, onClick = host.onPingThisTime,
                chord = GlobalShortcutBindings.chordOf(bindings, GlobalShortcut.ToggleAway),
            )
        // PRD §5: status, the device's "work offline" switch and the account, in one window.
        MenuControl.Online ->
            MenuButton(label = (title ?: control.title) + (host.onlineStatus?.let { "  $it" } ?: ""), active = false, onClick = host.onOpenOnline)
        MenuControl.AutoSchedule -> switchRow(title ?: control.title, host.state.automaticSchedule, onChange = host.onSetAutoSchedule)
        MenuControl.Reminders -> switchRow(title ?: control.title, host.state.showReminders, onChange = host.onSetReminders)
        MenuControl.ScreenBreaks -> switchRow(title ?: control.title, host.state.showScreenBreaks, onChange = host.onSetScreenBreaks)
        MenuControl.CalendarDisplay -> CalendarDisplayModeField(host.displayMode, host.onSetDisplayMode, label = title ?: control.title)
        MenuControl.PlanTimeLimit -> PlanResourcesField(host.state.planResources, host.onSetPlanTimeLimit, label = title ?: control.title)
        MenuControl.MinimumTimeWeight -> MinimumTimeWeightField(host.state.minimumTimeWeight, host.onSetMinimumTimeWeight, label = title ?: control.title)
        MenuControl.UserRules -> UserRulesField(host.state.userRules, host.onSetUserRules, label = title ?: control.title)
        MenuControl.GeneratedScript -> GeneratedScriptField(host.state, host.nowMillis, host.onEditScript, label = title ?: control.title)
        MenuControl.SleepSchedule ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title ?: control.title, style = MaterialTheme.typography.labelMedium)
                SleepScheduleFields(
                    host.state.sleep ?: org.example.project.scheduler.model.SleepSchedule(), host.onSetSleepSchedule,
                    fieldModifier = Modifier.leaveFocusOnOutsidePress(),
                )
            }
        // The app's global volume. Written on release, so a drag is one write.
        MenuControl.SoundVolume -> {
            var draft by remember(host.state.soundVolume) { mutableStateOf(host.state.soundVolume.toFloat()) }
            Column {
                Text(
                    (title ?: control.title) + "  " + org.example.project.scheduler.domain.SearchDomain.volumePercent(draft.toDouble()) + " %",
                    style = MaterialTheme.typography.labelMedium,
                )
                androidx.compose.material3.Slider(
                    value = draft,
                    onValueChange = { draft = it },
                    onValueChangeFinished = { host.onSetSoundVolume(draft.toDouble()) },
                )
            }
        }
        MenuControl.ClaudeSoundsVolume ->
            ClaudeSoundsVolumeSlider(host.claudeSoundsVolume, host.onSetClaudeSoundsVolume, title ?: control.title)
        MenuControl.SupabaseUsage -> SupabaseUsagePanel(title ?: control.title, host)
        MenuControl.MemoryLimits -> MemoryLimitsFields(title ?: control.title, host)
        MenuControl.Server -> ServerChoiceFields(title ?: control.title, host)
        // The Claude Code logs' directory: the logs' app setting's own field.
        MenuControl.ClaudeLogsDirectory ->
            Column {
                Text(title ?: control.title, style = MaterialTheme.typography.labelMedium)
                ClaudeLogsDirectoryField(host.claudeLogs, host.onSetClaudeLogsDirectory, host.onRefreshClaudeLogs)
            }
    }
}

/** A size in megabytes, as the free tier's limits are written. */
private fun megabytes(bytes: Long): String {
    val mb = bytes / 1_000_000.0
    return if (mb >= 10) "${mb.roundToInt()} MB" else "${(mb * 10).roundToInt() / 10.0} MB"
}

/**
 * User rule 2026-11-03: **the Supabase free tier's usage, on the Settings page's menu, with a refresh button.** The
 * database is the server's own measure (`project_usage`), read on a press of the button and never on a timer; the egress
 * is what this device's logged calls drew this month, a lower bound (other devices draw on the project too); Realtime
 * messages and Edge Function calls are not visible from the app. Each beside the tenth of the free tier the app keeps to
 * ([ServerBudget]).
 */
@Composable
private fun SupabaseUsagePanel(title: String, host: MenuControlHost) {
    val budget = org.example.project.scheduler.domain.ServerBudget
    val usage = host.projectUsage
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Text(
            "Database: " + (usage?.let { megabytes(it.databaseBytes) + " of " } ?: "not read yet, budget ") +
                megabytes(budget.databaseBudgetBytes) + " (a tenth of " + megabytes(budget.DATABASE_BYTES) + ")",
            style = small,
        )
        if (usage != null) Text("This account: " + megabytes(usage.accountBytes), style = small, color = muted)
        host.deviceMonthUsage?.let { month ->
            Text(
                "Egress this month, this device: at least " + megabytes(month.bytes) + " of " +
                    megabytes(budget.budget(budget.EGRESS_BYTES_PER_MONTH)) + " (" + month.calls + " calls)",
                style = small,
            )
        }
        // User rule 2026-11-04: what the app cannot read, it says where to see. The Management API gives no egress, no
        // Realtime messages and no Edge Function calls over the billing period (checked 2026-11-04: request counts by
        // kind, over a week at most) — the project's Usage page shows them all, every device's egress included.
        Text(
            "The whole project's egress (every device), Realtime messages and Edge Function calls are not readable " +
                "by the app. See them on Supabase's Usage page:",
            style = small,
            color = muted,
        )
        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
        Text(
            budget.SUPABASE_USAGE_PAGE + " ↗",
            style = small.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { runCatching { uriHandler.openUri(budget.SUPABASE_USAGE_PAGE) } },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FrameButton("Refresh", onClick = host.onRefreshProjectUsage)
            val said =
                when {
                    host.projectUsageMiss != null -> host.projectUsageMiss.said
                    usage != null -> "read at " + kotlin.time.Instant.fromEpochMilliseconds(usage.readAtMillis)
                        .toLocalDateTime(TimeZone.currentSystemDefault()).time.let { t ->
                            t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
                        }
                    else -> ""
                }
            if (said.isNotEmpty()) Text(said, style = small, color = muted)
        }
    }
}

/**
 * User rule 2026-11-04 (docs/SERVER_SETUP.md): **the Supabase project this device syncs with** — its address and public
 * key, as the project's dashboard gives them, or the one built into the app. "Use this server" keeps what is typed for
 * the next start, when it is a project's ([SupabaseConfig.typed]); "Built-in server" goes back. Until the restart the
 * device sends nothing (`SchedulerSyncEngine.serverChosen`), and the fields say so.
 */
@Composable
private fun ServerChoiceFields(title: String, host: MenuControlHost) {
    val chosen = host.serverChoice
    var url by remember(chosen) { mutableStateOf(chosen?.baseUrl.orEmpty()) }
    var key by remember(chosen) { mutableStateOf(chosen?.anonKey.orEmpty()) }
    val typed = org.example.project.scheduler.sync.SupabaseConfig.typed(url, key)
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Text(
            if (chosen == null) {
                "The server built into the app: " + org.example.project.scheduler.sync.SupabaseConfig.DEFAULT.baseUrl
            } else {
                "Your server: " + chosen.baseUrl
            },
            style = small,
        )
        // User rule 2026-11-04: an update that brings a migration needs it deployed on the server.
        when (val version = host.serverVersion) {
            org.example.project.scheduler.domain.ServerVersion.UpToDate -> Text("It has everything this version of the app needs.", style = small, color = muted)
            is org.example.project.scheduler.domain.ServerVersion.Behind ->
                Text(
                    "It needs an update: run scripts\\deploy-supabase.bat against it (it has " +
                        version.has.ifBlank { "no version" } + ", the app needs " +
                        org.example.project.scheduler.domain.ServerVersion.REQUIRED_SERVER_MIGRATION + ").",
                    style = small,
                    color = MaterialTheme.colorScheme.error,
                )
            else -> {}
        }
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Project URL (https://….supabase.co)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
        )
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("Public (anon) key") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
        )
        // One under the other: the menu is narrow, and two side by side cut the second off.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FrameButton("Use this server", enabled = typed != null && typed != chosen) { host.onChooseServer(typed) }
            FrameButton("Built-in server", enabled = chosen != null) { host.onChooseServer(null) }
        }
        when {
            host.serverChangePending -> Text("Restart the app to use it: until then nothing is sent.", style = small)
            url.isNotBlank() && typed == null -> Text("An https:// address and a key are needed.", style = small, color = muted)
            else -> Text("See docs/SERVER_SETUP.md to make a server of your own.", style = small, color = muted)
        }
    }
}

/**
 * User rule 2026-11-03: **the memory limits**, in megabytes: the project database's — never above a tenth of the free
 * tier, whatever is typed ([ServerBudget.serverLimitOf]) — and this device's. Written on each number typed. The project's
 * is the limit `forget_old_history` forgets from (`server-quota.md` § *Near the limit*); this device's is the one its own
 * memory limit manager forgets from (`DeviceForgetting`), and the note under the fields says both.
 */
@Composable
private fun MemoryLimitsFields(title: String, host: MenuControlHost) {
    val budget = org.example.project.scheduler.domain.ServerBudget
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium)
        MegabyteField("Project database (at most " + megabytes(budget.databaseBudgetBytes) + ")", host.state.serverDatabaseLimitBytes) {
            host.onSetDatabaseLimits(it, null)
        }
        MegabyteField("This device", host.state.deviceDatabaseLimitBytes) { host.onSetDatabaseLimits(null, it) }
        Text(
            // `server-quota.md` § *Near the limit, the server forgets*: the project's limit is read by `forget_old_history`.
            "From 90 % of a limit, its database forgets its oldest history down to 70 %: the server once a day, this device after a write. History is a calendar block ended over 30 days ago, or a task no cell holds and its sub-list, untouched for 30 days. What this device forgets stays on the server.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A size in whole megabytes; each number typed is written, and the field shows what the setting kept (a clamp included). */
@Composable
private fun MegabyteField(label: String, bytes: Long, onSet: (Long) -> Unit) {
    var draft by remember(bytes) { mutableStateOf((bytes / 1_000_000L).toString()) }
    OutlinedTextField(
        value = draft,
        onValueChange = { typed ->
            draft = typed.filter { it.isDigit() }.take(7)
            draft.toLongOrNull()?.let { onSet(it * 1_000_000L) }
        },
        label = { Text(label) },
        singleLine = true,
        suffix = { Text("MB") },
        modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
    )
}

/**
 * Raise a floating window to the top of the stack when the user presses anywhere inside it. The press is
 * observed on the **Initial** pointer pass and is *not* consumed, so the window's own drag / click / button
 * handlers still receive it — this only records the interaction so the caller can re-order the z-stack.
 */
fun Modifier.raiseOnPress(onPress: () -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) onPress()
            }
        }
    }

/**
 * PRD §14 Reminders: the **per-object window of one reminder** ([subject], a reminder id) — opened from its
 * row in the Search window (PRD §7: a double-click, Enter or a right-click). A floating, draggable in-app
 * window (not a modal dialog) holding that reminder's editor: a title, a recurrence in **days** (a
 * floating-point number) and a time of day, its constraint and its alert. Edits are live: every change pushes
 * the whole parsed list up via [onChange] — the rows it does not draw are held and pushed back unchanged. Its
 * bin removes the reminder, and the window closes itself when its row is gone; **"+ New reminder"** adds one
 * and moves the window on to it (the Alarms window's "+ New" rule), starting from the account's default
 * configuration ([newReminder]), which the link under it opens.
 *
 * With [defaults], the window IS that default configuration ([subject] = [DEFAULT_CONFIGURATION_ROW_ID]): the
 * reminder's settings alone — no title, no time of day, no bin, nothing to add.
 *
 * (It was also the lateral menu's list of every reminder, removed 2026-09-25: the Search window lists them.)
 */
@Composable
fun ChoresManagerWindow(
    chores: List<ChoreEntry>,
    onChange: (List<ChoreEntry>) -> Unit,
    onDismiss: () -> Unit,
    /** The one reminder (by id) this window is about. */
    subject: String,
    modifier: Modifier = Modifier,
    /**
     * PRD §14: the time-of-day (minutes since midnight) to pre-fill a newly added reminder's "Time" field —
     * the current clock time at the moment "+ New reminder" is clicked. A negative value (the default) leaves it blank.
     */
    newRowTimeOfDayMinutes: () -> Int = { -1 },
    /**
     * PRD §14: existing reminders whose title matches the focused row's draft — the **Reminders** id menu
     * shown under the focused title field (mirrors the "add a checked reminder" window). Picking one fills
     * the row's title.
     */
    reminderMenuEntries: (draftText: String) -> List<SchedulerDomain.ReminderMenuEntry> = { emptyList() },
    /** PRD §14: distinct reminder titles matching the focused row's draft — the **Title suggestions** menu. */
    titleSuggestions: (String) -> List<String> = { emptyList() },
    /**
     * PRD §14: every known reminder id (manager rows + calendar-only "add a checked reminder" reminders).
     * A new row's minted id must dodge all of these, not just the rows here, or it could collide with a
     * calendar-only reminder and filter that reminder out of the id menu (it would land in `rowIds`).
     */
    knownReminderIds: () -> Set<String> = { emptySet() },
    /**
     * PRD §14: reminder ids kept alive by a **checked or pinned** tag on the calendar. A focused row whose
     * own id is in here is a *real* reminder (independently referenced), so the id menu offers it (the row can
     * detach from it and the id survives via that tag) instead of hiding it as a provisional self-identity.
     */
    referencedReminderIds: () -> Set<String> = { emptySet() },
    /** PRD §14 "constrained in": the reminder id of the first known reminder whose title is exactly this. */
    reminderIdForTitle: (String) -> String? = { null },
    /** PRD §14 "constrained in": the title of a known reminder id (shown beside the "constrained in" button). */
    titleForReminderId: (String) -> String? = { null },
    /** The reminder the window shows now — the id menu's adoption or "+ New reminder" moved it on. */
    onSubjectChange: (String) -> Unit = {},
    /** PRD §14: what a new reminder starts with ([NewElementDefaults]). */
    newReminder: ChoreEntry = NewElementDefaults.REMINDER,
    /** Open the default configuration of a reminder, at the bottom under "+ New reminder". Null = no such link. */
    onOpenDefaults: (() -> Unit)? = null,
    /** This window IS the default configuration of a new reminder (see the class note). */
    defaults: Boolean = false,
    /**
     * EMBEDDED (user rule 2026-10-01): the editors of exactly these reminders (by id), drawn without a frame — the
     * Search window's actions on its added reminders, which replaced each reminder's own window. Null = a window.
     */
    embeddedSubjects: Set<String>? = null,
    /**
     * "constrained in" opens its picker through this, on the reminder's id, where the editor cannot draw a window
     * of its own (embedded in a list). Null = the picker windows are this window's own.
     */
    onEditConstraint: ((reminderId: String) -> Unit)? = null,
) {
    val embedded = embeddedSubjects != null
    val frame = rememberWindowFrameState(if (defaults) REMINDER_DEFAULTS_FRAME_ID else REMINDER_EDIT_FRAME_ID)
    // The subject row's id as it now stands: the id menu can make the row adopt another reminder's id.
    var subjectId by remember { mutableStateOf(subject) }
    val latestSubjectChange by rememberUpdatedState(onSubjectChange)
    LaunchedEffect(subjectId) { if (subjectId != subject) latestSubjectChange(subjectId) }
    val focusManager = LocalFocusManager.current
    // PRD §14 "constrained in": the constraint pickers open, by the index of their row.
    // PRD §14: which row's title field currently holds focus — drives the edit-mode menus shown beneath it.
    var focusedIndex by remember { mutableStateOf<Int?>(null) }
    // PRD §14: the focused row's edit mode (Change vs Rename), reset to Change whenever focus moves to a
    // different row (keyed on focusedIndex so each row's editor starts in Change mode).
    var editMode by remember(focusedIndex) { mutableStateOf(ReminderEditMode.Change) }
    // Per-row editable text (title, days, time-of-day) so an in-progress "3." / "9:" isn't reformatted
    // each keystroke. Seeded once from the incoming chores; live edits drive both this and the pushed list.
    // PRD §14: the recurrence field shows the raw formula the user typed (e.g. "31/21") in its unit; fall back
    // to the numeric span (in days) for reminders saved before formulas existed.
    fun rowOf(it: ChoreEntry) = ChoreRow(
        title = it.title,
        daysText = it.daysFormula.ifBlank { formatDays(it.recurrenceUnit.fromDays(it.spanDays)) },
        timeText = formatTimeOfDay(it.timeOfDayMinutes),
        unit = it.recurrenceUnit,
        id = it.id,
        constrainedToReminderId = it.constrainedToReminderId,
        alert = it.alert,
    )
    val rows = remember { mutableStateListOf<ChoreRow>().apply { addAll(chores.map(::rowOf)) } }
    // PRD §14: reminder ids that already exist — the rows seeded from `chores` when the window opened, plus
    // any id a row later adopts from the id menu. A row whose id is NOT here is still *being created*, so
    // (like the "add a checked reminder" window) it shows no Mode selector: it is always in Change Reminder
    // mode, with no prior title to Rename yet.
    val existingReminderIds = remember { chores.mapTo(mutableSetOf<String>()) { it.id } }
    // What this window last pushed — the Alarms window's rule. The rows above are the truth for what the FIELDS
    // show, so they cannot simply follow [chores] (a half-typed "9:" would be reformatted under the caret by the
    // round-trip of its own push); but they must not ignore it either: another Reminders window (a copy, or a
    // single reminder's window), an undo or a peer's sync changes the list without going through this one, and a
    // copy that never heard of it would push its stale rows back over that change at the next keystroke. So:
    // re-seed exactly when the incoming list is not the one this window last sent.
    var pushedChores by remember { mutableStateOf(chores) }
    LaunchedEffect(chores) {
        if (chores != pushedChores) {
            pushedChores = chores
            rows.clear()
            rows.addAll(chores.map(::rowOf))
            chores.mapTo(existingReminderIds) { it.id }
        }
    }
    // A new row gets a stable, locally-unique id right away (mirroring the reducer's `reminder-{n}` scheme)
    // so it has an identity before the round-trip through onChange — the id menu can then exclude the row
    // being edited (otherwise a brand-new reminder would suggest itself). The minted id must also dodge ids
    // owned by calendar-only "add a checked reminder" reminders: colliding with one would make the id menu
    // filter that reminder out (it appears in `rowIds`), so it would never be offered for adoption.
    fun newRow(): ChoreRow {
        val id = run {
            val used = rows.mapTo(mutableSetOf()) { it.id }
            used.addAll(knownReminderIds())
            var n = 0
            while (used.contains("reminder-$n")) n++
            "reminder-$n"
        }
        // The account's default configuration, with this reminder's own id; its time is the one the click
        // happened at (a blank field when none is given).
        return rowOf(NewElementDefaults.newReminder(newReminder, id, 0))
            .copy(timeText = formatTimeOfDay(newRowTimeOfDayMinutes()))
    }
    // PRD §14: the reminder id each row resolves to. A row still being created (its minted id is not yet an
    // existing reminder) and not explicitly marked "New Reminder" adopts the reminder its id menu shows
    // selected by default — the first title-matching calendar-only reminder not already taken by an earlier
    // row (earlier rows win, so two rows can't claim one reminder) — exactly as the "add a checked reminder"
    // window resolves its id from the title. Without this, relying on the default selection (not clicking it)
    // would leave the row a distinct reminder, so a past checked reminder of the matching title would not act
    // as its scheduling tie-breaker (PRD §14). Shared by [push] (the saved id) and the id menu (so it never
    // re-suggests a reminder already represented by a row, even before the manager round-trips).
    fun resolvedRowIds(): List<String> {
        val taken = rows.filter { it.id in existingReminderIds }.mapTo(mutableSetOf()) { it.id }
        return rows.map { row ->
            val id =
                if (row.id in existingReminderIds || row.explicitNew) row.id
                else reminderMenuEntries(row.title).firstOrNull { it.id !in taken }?.id ?: row.id
            taken.add(id)
            id
        }
    }
    fun push() {
        val ids = resolvedRowIds()
        // The subject row follows its id through the id menu's adoption of another reminder.
        rows.forEachIndexed { index, row -> if (row.id == subjectId) subjectId = ids[index] }
        val entries =
            rows.mapIndexed { index, row ->
                // PRD §14: the chosen unit maps the entered number to a cadence in days (interval vs rate units).
                val number = SchedulerDomain.evaluateDayFormula(row.daysText) ?: 0.0
                ChoreEntry(
                    title = row.title,
                    spanDays = row.unit.toDays(number),
                    timeOfDayMinutes = parseTimeOfDay(row.timeText),
                    daysFormula = row.daysText,
                    recurrenceUnit = row.unit,
                    id = ids[index],
                    constrainedToReminderId = row.constrainedToReminderId,
                    alert = row.alert,
                )
            }
        pushedChores = entries
        onChange(entries)
    }
    // A single reminder's window whose row is gone (its own bin, another window, an undo, a peer) closes.
    val latestDismiss by rememberUpdatedState(onDismiss)
    val subjectGone = !embedded && rows.none { it.id == subjectId }
    LaunchedEffect(subjectGone) { if (subjectGone) latestDismiss() }

    @Composable
    fun Body(links: Boolean = true) {
            rows.forEachIndexed { index, row ->
              if (if (embeddedSubjects != null) row.id !in embeddedSubjects else row.id != subjectId) return@forEachIndexed
              // The row is a focus group so that opening the Mode dropdown (a focusable anchor) keeps the
              // editor open rather than collapsing it. Entering Edit mode still requires focusing the
              // *title* field (set below); the group only governs *staying* in edit mode — the menus
              // vanish once focus leaves the whole row.
              Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (!it.hasFocus && focusedIndex == index) focusedIndex = null }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!defaults) OutlinedTextField(
                        value = row.title,
                        // Editing the title reverts an explicit "New Reminder" pick so the id resolves from
                        // the title again (mirrors the "add a checked reminder" window, PRD §14).
                        onValueChange = { rows[index] = row.copy(title = it, explicitNew = false); push() },
                        singleLine = true,
                        label = { Text("Reminder") },
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { if (it.isFocused) focusedIndex = index },
                    )
                    OutlinedTextField(
                        value = row.daysText,
                        onValueChange = { rows[index] = row.copy(daysText = sanitizeFormula(it)); push() },
                        singleLine = true,
                        label = { Text("Every") },
                        modifier = Modifier.width(72.dp),
                    )
                    // PRD §14: when the recurrence field holds a formula, show its evaluated value (rounded
                    // to two decimals, comma separator) just to its right — e.g. "30/21" → "=1,43".
                    val daysResult =
                        if (isDayFormula(row.daysText)) SchedulerDomain.evaluateDayFormula(row.daysText) else null
                    if (daysResult != null && daysResult.isFinite()) {
                        Text(
                            text = "=${formatFormulaResult(daysResult)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = CalColors.muted,
                        )
                    }
                    // PRD §14: unit selector — every n days (default) / months / years, or n times per
                    // month / per year (rate units divide the period instead of multiplying).
                    RecurrenceUnitDropdown(
                        unit = row.unit,
                        onSelect = { rows[index] = row.copy(unit = it); push() },
                    )
                    if (!defaults) {
                        // A blank time is "not defined" (the tag goes at the current time): nothing to step from.
                        TimeNudgeMenu(
                            enabled = row.timeText.isNotEmpty(),
                            onNudge = { delta ->
                                rows[index] = row.copy(timeText = formatTimeOfDay(nudgedTimeOfDay(parseTimeOfDay(row.timeText), delta)))
                                push()
                            },
                        ) {
                            OutlinedTextField(
                                value = row.timeText,
                                onValueChange = { rows[index] = row.copy(timeText = sanitizeTimeOfDay(it)); push() },
                                singleLine = true,
                                label = { Text("Time") },
                                modifier = Modifier.width(80.dp),
                            )
                        }
                        // Anomaly 2026-10-19: "Now" (and "Right-click time") beside every time field ([InstantButtons]).
                        InstantButtons { at -> rows[index] = row.copy(timeText = formatTimeOfDay(minuteOfDayOf(at))); push() }
                        // Bin: remove this reminder (the window then closes itself).
                        TextButton(onClick = { rows.removeAt(index); push() }) { Text("🗑") }
                    }
                }

                // PRD §14 "constrained in": a button opening the constraint picker, with the chosen
                // constraining reminder's name shown to its right. A constrained reminder is only placed
                // on the days the chosen reminder also occurs (averaging its own cadence).
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // User rule 2026-11-25 (*"the search window is the only window of the app"*): a drop-down's Search
                    // pop-up stuck to the button, never the picker window it opened.
                    ReminderConstraintPicker(
                        label = "constrained in",
                        entries = reminderMenuEntries("").filter { it.id != (resolvedRowIds().getOrNull(index) ?: row.id) },
                    ) { picked ->
                        rows[index] = row.copy(constrainedToReminderId = picked)
                        push()
                    }
                    val constrainedName =
                        row.constrainedToReminderId.takeIf { it.isNotBlank() }?.let(titleForReminderId)
                    if (constrainedName != null) {
                        Text(constrainedName, style = MaterialTheme.typography.bodyMedium)
                        // A small clear affordance to detach the constraint.
                        CrossButton {
                            rows[index] = row.copy(constrainedToReminderId = ""); push()
                        }
                    } else {
                        Text("(none)", style = MaterialTheme.typography.bodyMedium, color = CalColors.muted)
                    }
                }

                // PRD §11/§14: how this reminder announces itself at its time of day — the Alarms window's
                // own block, because it is the same question (an alarm, a timer and a reminder differ in
                // WHEN they are due and in nothing else once they are). A reminder starts out said and
                // posted but neither rung nor buzzed: it is a tag on the day, not an alarm clock.
                AlertSettingsEditor(
                    alert = row.alert,
                    onChange = { rows[index] = row.copy(alert = it); push() },
                )
                // `docs/scheduler_input_requirements.md`: a tag moved off this reminder's cadence is its exception.
                val account = LocalPatternExceptionState.current
                val exceptions =
                    remember(account?.panels, account?.chores, row.id) {
                        account?.takeUnless { defaults }?.let {
                            org.example.project.scheduler.domain.PatternExceptions.ofReminder(it, row.id, TimeZone.currentSystemDefault())
                        }.orEmpty()
                    }
                PatternExceptionsNote(exceptions)

                // PRD §14: the row's Edit mode — the shared mode selector + menus show beneath the fields
                // (and vanish when focus leaves the row). The id menu lists reminders matching the draft
                // that are NOT already a row in this window — i.e. reminders that exist only as "add a
                // checked reminder" panels on the calendar. Picking one adopts its id (adding that reminder
                // to the manager); "New Reminder" keeps this row's own freshly-minted id. The default
                // highlight is the first such reminder, or "New Reminder" when there are none.
                if (focusedIndex == index) {
                    // PRD §14: exclude reminders already represented by a row — every OTHER row's resolved
                    // id, plus the focused row's **own** id. Excluding the focused row's own id hides its
                    // provisional "New Reminder" self-identity (only persisted while "New Reminder" is
                    // selected; it must not reappear as a selectable entry). EXCEPTION: when the row's own
                    // id is independently referenced by a checked or pinned tag, it is a real reminder —
                    // show it so the user can re-pick it or detach (picking "New Reminder") while that tag
                    // keeps it alive. The reminder a row merely adopts by default always has a different id
                    // (minted ids dodge known reminder ids), so it is never the excluded one.
                    val referencedIds = referencedReminderIds()
                    val ownReferenced = row.id in referencedIds
                    val resolved = resolvedRowIds()
                    val excludedIds = buildSet {
                        rows.forEachIndexed { i, r ->
                            if (i == index) { if (!ownReferenced) add(r.id) } else add(resolved[i])
                        }
                    }
                    val entries = reminderMenuEntries(row.title).filter { it.id !in excludedIds }
                    // A referenced own id makes the row a real reminder, so its "New Reminder" pick no
                    // longer forces the New highlight: the menu defaults to the first matching reminder.
                    val provisionalNew = row.explicitNew && !ownReferenced
                    // The default highlight mirrors the resolved id in push(): "New Reminder" (null) when
                    // the user explicitly chose it or nothing matches, else the first matching reminder.
                    val selectedEntryId = if (provisionalNew) null else entries.firstOrNull()?.id
                    ReminderEditModeMenus(
                        mode = editMode,
                        onSelectMode = { editMode = it },
                        // The Mode selector must appear whenever the id menu resolves to a real reminder —
                        // i.e. anything other than "New Reminder". That covers a row that already is/became a
                        // real reminder (adopted via onPickEntry or kept alive by a checked/pinned tag) AND a
                        // row whose id menu merely defaults to a matching existing reminder (e.g. after
                        // picking a title suggestion). Only hide it when "New Reminder" is selected (PRD §14).
                        showModeSelector =
                            row.id in existingReminderIds || ownReferenced || selectedEntryId != null,
                        idMenuEntries = entries,
                        selectedEntryId = selectedEntryId,
                        // Explicitly choosing "New Reminder" keeps this row's own freshly-minted id even
                        // though its title matches a calendar-only reminder (PRD §14).
                        onPickNewReminder = { rows[index] = row.copy(explicitNew = true); push() },
                        onPickEntry = { entry ->
                            // Adopting an existing reminder makes this row an existing reminder too —
                            // record its id so the Mode selector (Change/Rename) now appears for it.
                            existingReminderIds.add(entry.id)
                            rows[index] = row.copy(id = entry.id, title = entry.title, explicitNew = false)
                            push()
                        },
                        titleSuggestions = titleSuggestions(row.title),
                        onPickSuggestion = { suggestion -> rows[index] = row.copy(title = suggestion); push() },
                        // The row editor lives only while the row has focus, so a pick must not blur it.
                        focusPreserving = true,
                    )
                }
              }
            }
            // A new reminder at the bottom — and the window moves on to it, the one the user means to set up
            // now (the Alarms window's "+ New" rule) — and, under it, the configuration every new one starts with.
            if (links && !defaults && !embedded) {
                WindowLink("+ New reminder") {
                    val row = newRow()
                    rows.add(row)
                    subjectId = row.id
                    // push() carries subjectId along if the new row resolves to another reminder's id.
                    push()
                }
                onOpenDefaults?.let { WindowLink("Default reminder configuration", it) }
            }
            if (!defaults && embedded) onOpenDefaults?.let { WindowLink("Default reminder configuration", it) }

    }

    if (embedded) {
        Column(
            modifier = modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { Body() }
    } else AppWindowFrame(
        title = if (defaults) "Default reminder" else "Reminder",
        state = frame,
        onClose = onDismiss,
        sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Reminder"),
        // PRD §14: clicking anywhere in the window that is not the focused title field or its edit-mode
        // menus leaves Edit mode — a tap on empty/non-interactive space clears focus, which the title
        // field's onFocusChanged turns into focusedIndex = null (hiding the menus). Interactive children
        // (the title field, menu rows, other inputs/buttons) consume their own taps, so this only fires
        // for clicks that land on bare window chrome.
        modifier = modifier.pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
        // docs/general/window_row.md: its content is rows of its Search window — the reminder, then "+ New reminder" and the
        // default configuration, each a row.
        rows = listOfNotNull(
            WindowRow("reminder", if (defaults) "Default reminder" else "Reminder") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Body(links = false)
                }
            },
            WindowRow("new", "+ New reminder") {
                WindowLink("+ New reminder") {
                    val row = newRow()
                    rows.add(row)
                    subjectId = row.id
                    // push() carries subjectId along if the new row resolves to another reminder's id.
                    push()
                }
            }.takeIf { !defaults },
            onOpenDefaults?.takeIf { !defaults }?.let { open ->
                WindowRow("defaults", "Default reminder configuration") { WindowLink("Default reminder configuration", open) }
            },
        ),
    )

}

/**
 * User rule 2026-11-25: **the "constrained in" picker** — a button whose drop-down is a Search window of the reminders
 * ([entries]) under "No constraint", stuck to it ([OptionSearchMenu]). A pick gives its id ("" for none) to [onPick].
 */
@Composable
internal fun ReminderConstraintPicker(
    label: String,
    entries: List<SchedulerDomain.ReminderMenuEntry>,
    enabled: Boolean = true,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = !open }, enabled = enabled) { Text(label) }
        OptionSearchMenu(
            "constrained in",
            open = open,
            onDismiss = { open = false },
            options = SearchOptions(
                options = listOf(NO_CONSTRAINT_OPTION to "No constraint") + entries.map { it.id to it.title },
                checked = null,
                onClick = { id ->
                    onPick(if (id == NO_CONSTRAINT_OPTION) "" else id)
                    open = false
                },
            ),
        )
    }
}

/** The id of the picker's "No constraint" row ([ReminderConstraintPicker]). */
private const val NO_CONSTRAINT_OPTION: String = "no constraint"

/** The frame id of the default reminder's window, before its number — see [ObjectWindowKey.Kind.frameBase]. */
const val REMINDER_DEFAULTS_FRAME_ID: String = "ReminderDefaults"

/** The frame id of a single reminder's window, before its number (`ReminderEdit#2`) — see [ObjectWindowKey.Kind.frameBase]. */
const val REMINDER_EDIT_FRAME_ID: String = "ReminderEdit"

/**
 * PRD §5/§6: what the History window's configuration menu is currently asking for. Compose-only state, like
 * the calendar's zoom and the task list's sorter: a way of looking at the history, never a fact about it.
 *
 * The two drop-downs are the two ORIGINS a row can have, and they partition the list:
 *
 *  - [window] — the window of the app a **History Unit** was made in ([HistoryUnit.window]). `null` is the
 *    default, "All windows", and admits every unit including the ones carrying no window (a unit written by
 *    an older build, or by a headless shell), so nothing is ever unreachable.
 *  - [source] — one of the things the **app itself** produced ([HistorySource]): a run of the scheduler, a
 *    notification, a Supabase call. `null` is "All sources". None of these is a History Unit — nothing
 *    undoes them and they carry no delta — which is exactly why they are the other field and not more
 *    windows.
 *
 * [filterBySource] is the check box: it says which of the two ORIGINS is the one filtering. That is what
 * keeps the default view — every window's units — from being drowned by the Supabase log, which is one row
 * per HTTP call and would otherwise bury the units it sits beside.
 *
 * [chords] is the third field, and it narrows the same half [window] does: **which history chord walks the
 * unit** ([HistoryCategory.chords]). `null` is "any". A unit is in a named entry when ONE of the chords that
 * walk it is in the entry's set: a selection is under both `Alt+arrows` and `Shift+Alt+arrows`, a move of the
 * focus under `Shift+Alt+arrows` alone — so it is not in "Ctrl+Z or Alt+arrows".
 *
 * [query] is free text and applies whichever fields are active, matched against everything the row *shows*.
 */
data class HistoryFilterConfig(
    val filterBySource: Boolean = false,
    val window: HistoryWindow? = null,
    val chords: Set<HistoryChord>? = null,
    val source: HistorySource? = null,
    val query: String = "",
)

/**
 * One row of the History window's single list, newest-first. The two variants are the two things the window
 * lists: a History Unit out of one category's stack, and a line of the per-device notification log.
 *
 * [timeMillis]/[chronoId] are the ordering key — `chronoId` is a History Unit's tie-break inside one
 * millisecond, and a notification has none, so it sorts as 0.
 */
/**
 * PRD §6: the unit at [index] of [category]'s [history] as the History window lists it — with what the LIST knows of it
 * (its position, whether its device has undone it, whether it is at the pointer). The one builder of a unit's entry: the
 * History window's rows and the Search window's history-unit information ([historyUnitEntryOfSearchId]) both read it.
 */
internal fun historyUnitEntry(
    category: HistoryCategory,
    history: org.example.project.scheduler.state.SchedulerHistory,
    index: Int,
): FilteredHistoryEntry.Unit {
    val unit = history.units[index]
    return FilteredHistoryEntry.Unit(
        category = category,
        unit = unit,
        position = index + 1,
        applied = !unit.undone,
        isCurrent = index == history.pointer,
    )
}

/** The unit a Search window row names ([SearchDomain.historyUnitId]), as [historyUnitEntry] lists it. */
internal fun historyUnitEntryOfSearchId(
    state: org.example.project.scheduler.state.SchedulerState,
    id: String,
): FilteredHistoryEntry.Unit? {
    val (category, index) = org.example.project.scheduler.domain.SearchDomain.historyUnitPlace(state, id) ?: return null
    return historyUnitEntry(category, state.histories.forCategory(category), index)
}

sealed interface FilteredHistoryEntry {
    val timeMillis: Long
    val chronoId: Long

    /**
     * A History Unit, with everything the *list* knows about it and the unit itself does not: which category
     * holds it, its 1-based position in that category, whether it is applied (units ahead of the pointer are
     * redoable and drawn dimmed) and whether it is the pointer itself.
     */
    data class Unit(
        val category: HistoryCategory,
        val unit: HistoryUnit,
        val position: Int,
        val applied: Boolean,
        val isCurrent: Boolean,
    ) : FilteredHistoryEntry {
        override val timeMillis: Long get() = unit.timeMillis
        override val chronoId: Long get() = unit.chronoId
    }

    /** A line of the local-only notification log (see [NotificationLogEntry]). */
    data class Notification(val entry: NotificationLogEntry) : FilteredHistoryEntry {
        override val timeMillis: Long get() = entry.timeMillis
        override val chronoId: Long get() = 0
    }

    /** A line of the local-only Supabase free-plan usage log (see [SupabaseUsageEntry]). */
    data class SupabaseUsage(val entry: SupabaseUsageEntry) : FilteredHistoryEntry {
        override val timeMillis: Long get() = entry.timeMillis
        override val chronoId: Long get() = 0
    }

    /** One run of the scheduler engine, with the set of rules it read (see [SchedulerRunEntry]). */
    data class SchedulerRun(val entry: SchedulerRunEntry) : FilteredHistoryEntry {
        override val timeMillis: Long get() = entry.timeMillis
        override val chronoId: Long get() = 0
    }
}

/**
 * How many rows the History window draws before it stops and says how many more matched.
 *
 * ADR 0009: the list must compose every row it shows — text selection holds references to the composed
 * nodes, so it cannot be a `LazyColumn` — and every floating window shares one Compose scene, so whatever
 * this window keeps in the tree is redrawn on every frame anything in the app animates. Each category is
 * capped at 1000 units and each row is several lines, so an unbounded merged list is tens of thousands of
 * text nodes on a mature account. The list is newest-first and the filter is how the user reaches what is
 * below the bound, which is what makes bounding it honest rather than lossy.
 */
const val HISTORY_LIST_MAX_ROWS = 200

/**
 * The History window's list: every source the [filter] admits, merged into one newest-first timeline.
 *
 * The free-text query is matched against everything the row *shows* — a unit's label and its detail lines, a
 * notification's title and message, a Supabase call's resource and operation — so what the user reads in a
 * row is what they can search for.
 */
fun filteredHistoryUnits(
    histories: SchedulerHistories,
    filter: HistoryFilterConfig,
    notificationLog: List<NotificationLogEntry> = emptyList(),
    supabaseUsageLog: List<SupabaseUsageEntry> = emptyList(),
    schedulerRuns: List<SchedulerRunEntry> = emptyList(),
): List<FilteredHistoryEntry> {
    val needle = filter.query.trim()
    fun matches(vararg haystack: String): Boolean =
        needle.isBlank() || haystack.any { it.contains(needle, ignoreCase = true) }

    // The window field: every History Unit, or only the ones made in one window. A unit carrying NO window
    // (an older build's, or a headless shell's) answers to "All windows" and to nothing else - it is listed,
    // never lost, but it cannot honestly claim a window it does not know.
    val units =
        if (filter.filterBySource) {
            emptyList()
        } else {
            histories.all()
                .flatMap { (category, history) ->
                    history.units.indices.map { index -> historyUnitEntry(category, history, index) }
                }
                .filter { filter.window == null || it.unit.window == filter.window }
                // The chord field narrows the same half: a unit is in when one of the chords walking it is.
                .filter { filter.chords == null || it.category.chords.any { chord -> chord in filter.chords } }
                .filter { entry ->
                    matches(entry.unit.delta.label, entry.unit.delta.details.joinToString("\n"))
                }
        }

    // The source field: the rows the app produced. `null` is "All sources"; each source is otherwise
    // isolated on its own, which is what PRD §7's "only the notifications" asks for.
    fun sourceOn(source: HistorySource) =
        filter.filterBySource && (filter.source == null || filter.source == source)

    val runs = if (!sourceOn(HistorySource.SchedulerEngine)) {
        emptyList()
    } else {
        schedulerRuns
            .filter { matches(it.kind.label, it.rules.joinToString("\n")) }
            .map { FilteredHistoryEntry.SchedulerRun(it) }
    }

    val notifications = if (!sourceOn(HistorySource.Notification)) {
        emptyList()
    } else {
        notificationLog
            .filter { matches(it.title, it.message) }
            .map { FilteredHistoryEntry.Notification(it) }
    }

    val supabase = if (!sourceOn(HistorySource.Api)) {
        emptyList()
    } else {
        supabaseUsageLog
            .filter { matches(it.resource, it.operation) }
            .map { FilteredHistoryEntry.SupabaseUsage(it) }
    }

    return (units + runs + notifications + supabase).sortedWith(
        compareByDescending<FilteredHistoryEntry> { it.timeMillis }
            .thenByDescending { it.chronoId },
    )
}

/**
 * PRD §5/§6 History Manager: a floating, draggable in-app window that shows a single vertical list of
 * everything the app has recorded — the retained history units of every category, and the local-only
 * notification log beside them. The configuration menu at the top picks the sources and a free-text query,
 * which makes queries like "the recent priority-weight changes on a specific sub-list", or "only the
 * notifications", straightforward without re-creating the history as separate columns.
 */
@Composable
fun HistoryManagerWindow(
    histories: SchedulerHistories,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** The local-only diagnostic notification log, listed alongside the units and filterable on its own. */
    notificationLog: List<NotificationLogEntry> = emptyList(),
    /** The local-only Supabase-usage diagnostic log, listed only when its own source is selected. */
    supabaseUsageLog: List<SupabaseUsageEntry> = emptyList(),
    /** This session's runs of the scheduler engine, with the set of rules each one read (RAM-only). */
    schedulerRuns: List<SchedulerRunEntry> = emptyList(),
    /** Initial position relative to centered; staggered per window so they open in a clickable cascade. */
    initialOffset: Offset = Offset.Zero,
    /** Initial size in px; `Size.Zero` opens the window at its default size. */
    initialSize: Size = Size.Zero,
    /** Persists the window's new position/size when a move or resize gesture ends (local-only geometry). */
    onGeometryChange: (Offset, Size) -> Unit = { _, _ -> },
    /** Raise this window to the top of the layers — fired on a press anywhere inside it. */
    onRaise: () -> Unit = {},
    /** The filter as this window last kept it ([HistoryFilterStore]), and what keeps it. */
    savedFilter: String? = null,
    onFilterChange: (String?) -> Unit = {},
) {
    val frame = rememberWindowFrameState("History", initialOffset, initialSize)
    // PRD §6: the row whose information window is open — ANY row, not only a History Unit: a scheduler run
    // holds the set of rules the user came here to copy, and a notification / Supabase call holds fields the
    // row itself elides. Opened by a DOUBLE click.
    var infoRow by remember { mutableStateOf<FilteredHistoryEntry?>(null) }
    val windowFrames = LocalWindowFrameHost.current
    // In a copy of this window, the row-info window is that copy's own ([windowInstanceId]), and the pair is
    // raised through the copy's wiring rather than the original's.
    val infoWindowId = windowInstanceId(HISTORY_ENTRY_INFO_WINDOW_ID)
    val raisePair = LocalWindowInstance.current?.copy?.onRaise ?: onRaise
    val openInfo: (FilteredHistoryEntry) -> Unit = { row ->
        infoRow = row
        // Asking again for the window already open on this row changes no state here, so the host is told
        // to bring it back — out of the reduce bar, to the top, into the focus ([WindowFrameHost.present]).
        windowFrames?.present(infoWindowId)
    }
    var filter by remember { mutableStateOf(HistoryFilterStore.decode(savedFilter)) }
    LaunchedEffect(filter) { onFilterChange(HistoryFilterStore.encode(filter)) }
    val rows = filteredHistoryUnits(histories, filter, notificationLog, supabaseUsageLog, schedulerRuns)

    // The pair — this window and the row-info window beside it — is what stands among the app's other
    // windows, so the stacking order goes on the Box, not only on the frame inside it ([windowStackZ]).
    // It reads the TOPMOST of the two, which is what lets a press in the row-info window bring the pair
    // forward: the info window's own z is confined to this Box, so reading the History window's alone left
    // a press in that half raising nothing at all.
    // CENTRED content: both frames' offsets are "from centred", and the Box is as big as its larger child, so
    // with the default top-start alignment the info window opening (or being bigger than a shrunken History
    // window) would shift the History window across the screen.
    Box(
        modifier.windowStackZ(frame.id, infoRow?.let { infoWindowId }),
        contentAlignment = Alignment.Center,
    ) {
        AppWindowFrame(
            title = "History",
            state = frame,
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("History"),
            onRaise = onRaise,
            onGeometryChange = onGeometryChange,
            // docs/general/window_row.md: its content is rows of its Search window — the filter, then one row per entry (its title the
            // row's line, what it holds under it, its text selectable), then what the list leaves out.
            rows = buildList {
                add(org.example.project.ui.WindowRow("filter", "Filter") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SearchBar(
                                filter.query, { filter = filter.copy(query = it) }, "Filter",
                                modifier = Modifier.weight(1f).leaveFocusOnOutsidePress(),
                                placeholder = "a label, a detail line, a rule, a notification",
                            )
                            // Back to the default view: all windows, any chord, no query. The one Reset button of the app.
                            ResetButton(enabled = filter != HistoryFilterConfig()) { filter = HistoryFilterConfig() }
                        }
                        // PRD §6 configuration menu: the two ORIGIN fields with the check box that says which
                        // of them is filtering, and the undo-chord field, which narrows the History-Unit half
                        // and so is enabled and greyed with the window field rather than on its own. An
                        // inactive field is greyed and inert rather than hidden, so what the other half of the
                        // filter would ask stays readable. They wrap rather than squish (docs/general/window_row.md).
                        androidx.compose.foundation.layout.FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            HistoryDropdownField(
                                label = "Window",
                                // The whole point of the default: "All windows" is no restriction at all.
                                selected = filter.window?.label ?: ALL_WINDOWS_LABEL,
                                options =
                                    listOf(ALL_WINDOWS_LABEL to null) +
                                        HistoryWindow.entries.map { it.label to it },
                                enabled = !filter.filterBySource,
                                onSelect = { filter = filter.copy(window = it) },
                            )
                            HistoryDropdownField(
                                label = "Undo chord",
                                selected = chordFilterLabel(filter.chords),
                                options = CHORD_FILTER_OPTIONS,
                                enabled = !filter.filterBySource,
                                onSelect = { filter = filter.copy(chords = it) },
                            )
                            HistoryDropdownField(
                                label = "Other source",
                                selected = filter.source?.label ?: ALL_SOURCES_LABEL,
                                options =
                                    listOf(ALL_SOURCES_LABEL to null) +
                                        HistorySource.entries.map { it.label to it },
                                enabled = filter.filterBySource,
                                onSelect = { filter = filter.copy(source = it) },
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { filter = filter.copy(filterBySource = !filter.filterBySource) }
                                    .padding(end = 8.dp),
                            ) {
                                Checkbox(
                                    checked = filter.filterBySource,
                                    onCheckedChange = { filter = filter.copy(filterBySource = it) },
                                )
                                Text(
                                    text = "Filter by the other sources",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CalColors.muted,
                                )
                            }
                        }
                    }
                })
                if (rows.isEmpty()) {
                    add(org.example.project.ui.WindowRow("nothing", "(nothing matches the filter)"))
                }
                rows.take(HISTORY_LIST_MAX_ROWS).forEach { row ->
                    add(org.example.project.ui.WindowRow(historyEntryRowId(row), historyEntryTitle(row)) {
                        // PRD §6: the row's "info" button — or a DOUBLE click — opens its information window. A
                        // single click is left alone so the text stays selectable. A row that already shows
                        // everything the window would has neither ([historyEntryHasMoreInfo]).
                        val open = if (historyEntryHasMoreInfo(row)) ({ openInfo(row) }) else null
                        SelectionContainer {
                            when (row) {
                                is FilteredHistoryEntry.Unit ->
                                    HistoryUnitRow(entry = row, onOpen = open)
                                is FilteredHistoryEntry.Notification ->
                                    NotificationLogRow(entry = row.entry, onOpen = open)
                                is FilteredHistoryEntry.SupabaseUsage ->
                                    SupabaseUsageRow(entry = row.entry, onOpen = open)
                                is FilteredHistoryEntry.SchedulerRun ->
                                    SchedulerRunRow(entry = row.entry, onOpen = open)
                            }
                        }
                    })
                }
                if (rows.size > HISTORY_LIST_MAX_ROWS) {
                    add(
                        org.example.project.ui.WindowRow(
                            "older",
                            "+${rows.size - HISTORY_LIST_MAX_ROWS} older entries match — narrow the filter to reach them.",
                        ),
                    )
                }
            },
        )

        // PRD §6: the row's own information window, opened by a double click. About ONE row, so opening it
        // on another row replaces it — but, like every window now, it stays until it is closed.
        // Drawn beside the History frame in this Box — never in a full-screen layer, which would grow the Box
        // to the whole app and move the History window — and opened off its (possibly dragged) position.
        infoRow?.let { row ->
            CompanionWindowScope {
                HistoryEntryInfoWindow(
                    entry = row,
                    onDismiss = { infoRow = null },
                    // A press in the info window is a press in the PAIR: the app stamps it as the History
                    // window (PRD §6's "the innermost window the user last pressed in" — the content Box's own
                    // raise set the tree on the way in) and raises it, and then the info window takes the focus
                    // back, because it is the innermost of the two and owns the keyboard while it stands there.
                    onRaise = {
                        raisePair()
                        windowFrames?.focus(infoWindowId)
                    },
                    initialOffset = frame.offset + Offset(120f, 40f),
                )
            }
        }
    }
}

/**
 * One notification-log entry in the History window's list: the source tag and the fire time, then the
 * notification's title and its message text.
 *
 * It is drawn beside the History Units on purpose — the app's record of what it decided to say is part of
 * the same timeline — but it carries no position and no applied/current marker: a notification is not a
 * History Unit and nothing undoes it. It does have an information window, because the row is only what was
 * POSTED — what was SAID, and the button that says it again, are in the window.
 */
@Composable
private fun NotificationLogRow(entry: NotificationLogEntry, onOpen: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .historyRowOpen(onOpen)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistorySourceTag("Notification")
            Text(
                text = formatHistoryTime(entry.timeMillis),
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
            )
            Spacer(Modifier.weight(1f))
            HistoryInfoButton(onOpen)
        }
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (entry.message.isNotBlank()) {
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = CalColors.muted,
            )
        }
    }
}

/** PRD §6: the window field's "no restriction" entry, and the default the window drop-down opens on. */
const val ALL_WINDOWS_LABEL = "All windows"

/** PRD §6: the same for the other-sources field. */
const val ALL_SOURCES_LABEL = "All sources"

/** PRD §6: the chord field's "no restriction" entry — it admits the units no chord walks as well. */
const val ANY_CHORD_LABEL = "Any"

/**
 * PRD §5/§6: the chord field's entries, in the order the drop-down lists them — no restriction, then each
 * chord on its own, then the two chords relative to the focused window together. That last one is not
 * "everything": a move of the focus is walked by `Shift+Alt+arrows` alone, so it is not in it.
 */
private val CHORD_FILTER_OPTIONS: List<Pair<String, Set<HistoryChord>?>> =
    listOf(
        ANY_CHORD_LABEL to null,
        HistoryChord.Undo.label to setOf(HistoryChord.Undo),
        HistoryChord.Selection.label to setOf(HistoryChord.Selection),
        HistoryChord.Position.label to setOf(HistoryChord.Position),
        "${HistoryChord.Undo.label} or ${HistoryChord.Selection.label}" to setOf(HistoryChord.Undo, HistoryChord.Selection),
    )

/** What the chord field shows for [chords] — read out of [CHORD_FILTER_OPTIONS] so the two cannot drift. */
private fun chordFilterLabel(chords: Set<HistoryChord>?): String =
    CHORD_FILTER_OPTIONS.firstOrNull { it.second == chords }?.first ?: ANY_CHORD_LABEL

/**
 * PRD §6: one field of the History window's configuration menu — a label and a drop-down of [options],
 * each a display name paired with the value it selects (`null` being the field's "all" entry).
 *
 * One drawing for both fields, so the window dimension and the source dimension can never look like
 * different kinds of control. [enabled] is the check box's answer: the field the box did not select is
 * greyed and does not open, which is what makes "one of the two fields" visible rather than merely true.
 */
@Composable
private fun <T> HistoryDropdownField(
    label: String,
    selected: String,
    options: List<Pair<String, T?>>,
    enabled: Boolean,
    onSelect: (T?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) CalColors.muted else CalColors.grid,
        )
        Box {
            Text(
                text = "$selected  ▾",
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (enabled) Color(0xFFEEF3FF) else Color(0xFFF2F3F5))
                    .clickable(enabled = enabled) { open = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                color = if (enabled) CalColors.accent else CalColors.muted,
                style = MaterialTheme.typography.labelSmall,
            )
            // User rule 2026-11-12: the list is a Search window ([OptionSearchMenu]).
            OptionSearchMenu("HistoryDropdownField",
                open = open,
                onDismiss = { open = false },
                options = choiceOptions(options, { it.first }) { (_, value) ->
                    onSelect(value)
                    open = false
                },
            )
        }
    }
}

/**
 * PRD §6: whether the row at [entry] has an information window at all — i.e. whether that window would show
 * anything the row does not already. The ONE answer both ways of opening it read (the row's "info" button and
 * the double click), so a row can never offer one and refuse the other.
 *
 *  - a **History Unit**: always — its chrono id (and its debug-clock taint) are never on the row, and its
 *    label and detail lines are cut to fit it;
 *  - a **notification**: always — the row is what was posted, the window is what was spoken, with the button
 *    that plays it again;
 *  - a **scheduler run**: always — the rule state and the set of rules do not fit on a row;
 *  - a **Supabase call**: never — its row prints every field it stores, unabridged.
 *
 * A new field on one of these rows must be weighed here: stored but not drawn on the row means `true`.
 */
fun historyEntryHasMoreInfo(entry: FilteredHistoryEntry): Boolean =
    when (entry) {
        is FilteredHistoryEntry.Unit -> true
        is FilteredHistoryEntry.Notification -> true
        is FilteredHistoryEntry.SchedulerRun -> true
        is FilteredHistoryEntry.SupabaseUsage -> false
    }

/**
 * PRD §6: the double click that opens a row's information window, beside the row's [HistoryInfoButton].
 * [onOpen] `null` = the row has no window ([historyEntryHasMoreInfo]), so the gesture does nothing.
 *
 * It is a raw double-tap rather than a `clickable`, because the list is inside a `SelectionContainer`: a
 * single click has to stay the beginning of a text selection, which is the other thing this window is for.
 */
private fun Modifier.historyRowOpen(onOpen: (() -> Unit)?): Modifier =
    this.clip(RoundedCornerShape(4.dp))
        .then(
            if (onOpen == null) {
                Modifier
            } else {
                Modifier.pointerInput(onOpen) { detectTapGestures(onDoubleTap = { onOpen() }) }
            },
        )

/**
 * PRD §6: the button on a history row that opens its information window. Drawn only when [onOpen] is set —
 * a row with nothing more to show has no button rather than a button that opens a copy of itself.
 */
@Composable
private fun HistoryInfoButton(onOpen: (() -> Unit)?) {
    if (onOpen == null) return
    HistorySmallButton(label = "ⓘ info", onClick = onOpen)
}

/**
 * The History window's small button — the row's **info** and the info window's **copy** buttons — drawn so it
 * reads as a button: a bordered, filled shape with the hand cursor.
 *
 * The rows sit inside a `SelectionContainer`, which gives every text the I-beam and makes it selectable, so a
 * bare clickable text there looks and hovers like part of the text. The hand cursor therefore overrides the
 * descendants' icon, and the label is kept out of the selection ([DisableSelection]) so a press on it is a
 * click, never the start of a selection.
 */
@Composable
private fun HistorySmallButton(label: String, onClick: () -> Unit) {
    DisableSelection {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, CalColors.accent, RoundedCornerShape(6.dp))
                .background(Color(0xFFEEF3FF))
                .pointerHoverIcon(PointerIcon.Hand, overrideDescendants = true)
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 3.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, color = CalColors.accent, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The small tag naming which source a row of the History window's merged list came out of. */
@Composable
private fun HistorySourceTag(label: String) {
    Text(
        text = label,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xFFEDEFF3))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        color = CalColors.muted,
        style = MaterialTheme.typography.labelSmall,
    )
}

/**
 * One Supabase-usage entry in the History window's list: the source tag and the call's instant, then the
 * resource + operation it drew down and the up/down byte counts with the response status (see
 * [org.example.project.scheduler.state.SupabaseUsageEntry] — the account's draw-down on the Supabase
 * **free-plan** limits).
 *
 * It carries no position and no applied/current marker (a Supabase call is not a History Unit) and no info
 * button: everything it stores is printed here in full — which is why the resource line is NOT ellipsized; a
 * cut line would be something more to show ([historyEntryHasMoreInfo]).
 */
@Composable
private fun SupabaseUsageRow(entry: SupabaseUsageEntry, onOpen: (() -> Unit)?) {
    // A non-2xx status is worth flagging (a failed call still spends bandwidth).
    val ok = entry.status in 200..299
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .historyRowOpen(onOpen)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistorySourceTag("Supabase")
            Text(
                text = formatHistoryTime(entry.timeMillis),
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
            )
            Spacer(Modifier.weight(1f))
            HistoryInfoButton(onOpen)
        }
        Text(
            text = "${entry.resource} · ${entry.operation}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "↑${formatBytes(entry.requestBytes)}  ↓${formatBytes(entry.responseBytes)}  ·  ${entry.status}",
            style = MaterialTheme.typography.bodySmall,
            color = if (ok) CalColors.muted else MaterialTheme.colorScheme.error,
        )
    }
}

/** Human-readable byte count (B / KB / MB) for the Supabase-usage rows. */
private fun formatBytes(bytes: Long): String =
    when {
        bytes < 1_024 -> "$bytes B"
        bytes < 1_024 * 1_024 -> "${(bytes * 10 / 1_024) / 10.0} KB"
        else -> "${(bytes * 10 / (1_024 * 1_024)) / 10.0} MB"
    }

/**
 * PRD §6/§9: one run of the scheduler engine in the History window's list — the source tag and the instant,
 * then which of the two plan events it was, how many tasks the rule state it ran against held and how many
 * rules it returned.
 *
 * Like a notification row it carries no position and no applied/current marker: a re-plan is not a History
 * Unit (PRD §9 — a schedule is derived, so nothing undoes it). It opens an information window, because the
 * rules themselves do not fit on a row and copying them is the point.
 */
@Composable
private fun SchedulerRunRow(entry: SchedulerRunEntry, onOpen: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .historyRowOpen(onOpen)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistorySourceTag("Scheduler")
            Text(
                text = formatHistoryTime(entry.timeMillis),
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
            )
            Spacer(Modifier.weight(1f))
            HistoryInfoButton(onOpen)
        }
        Text(
            text = entry.kind.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // The two counts are two different things and the row says so: how many TASKS the rule state it read
        // held, and how many INSTRUCTIONS the set of rules it returned holds.
        Text(
            text = "${entry.ruleState.size} tasks  ·  ${entry.rules.size} rules  ·  ${entry.panelCount} panels",
            style = MaterialTheme.typography.bodySmall,
            color = CalColors.muted,
        )
    }
}

/**
 * How many of a unit's [Delta.details] lines the row itself shows before deferring the rest to the
 * information window. A unit's detail list is unbounded — one line per concrete change, so a tree mutation
 * over a multi-selection carries dozens — and a row that printed all of them would push its neighbours off
 * the list. Three is enough to say what the unit actually did; the "+N more" line says there is more and the
 * click that opens the full list is the same click the row already answered to.
 */
private const val HISTORY_ROW_DETAIL_LINES = 3

/**
 * One History Unit as a **clickable row** (PRD §6). It shows what the unit *is* — its category, its
 * timestamp, its position in that category's stack, its label and the first of its per-change detail lines
 * — plus what the list knows about it: undone units (ahead of the pointer, still redoable) are dimmed and
 * the pointer itself is marked. Its "info" button, or a double click ([onOpen]), opens the information window
 * with all of the unit's data, which is where the detail lines beyond [HISTORY_ROW_DETAIL_LINES] are.
 */
@Composable
private fun HistoryUnitRow(
    entry: FilteredHistoryEntry.Unit,
    onOpen: (() -> Unit)?,
) {
    val unit = entry.unit
    // Undone units (past the pointer, redoable) are dimmed.
    val labelColor = if (entry.applied) MaterialTheme.colorScheme.onSurface else CalColors.muted
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .historyRowOpen(onOpen)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HistorySourceTag(entry.category.name)
            // PRD §6: which window it was made in — the dimension the drop-down filters on, so the row has
            // to show it or the filter is answering a question the list never asks out loud.
            unit.window?.let { HistorySourceTag(it.label) }
            Text(
                text = formatHistoryTime(unit.timeMillis),
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
            )
            Text(
                text = "#${entry.position}",
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
            )
            Spacer(Modifier.weight(1f))
            when {
                entry.isCurrent -> Text(
                    text = "● current",
                    style = MaterialTheme.typography.labelSmall,
                    color = CalColors.accent,
                )
                !entry.applied -> Text(
                    text = "undone",
                    style = MaterialTheme.typography.labelSmall,
                    color = CalColors.muted,
                )
            }
            HistoryInfoButton(onOpen)
        }
        Text(
            text = unit.delta.label,
            style = MaterialTheme.typography.bodyMedium,
            color = labelColor,
        )
        val details = unit.delta.details
        details.take(HISTORY_ROW_DETAIL_LINES).forEach { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                color = CalColors.muted,
                maxLines = 2,
            )
        }
        if (details.size > HISTORY_ROW_DETAIL_LINES) {
            Text(
                text = "+${details.size - HISTORY_ROW_DETAIL_LINES} more…",
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.accent,
            )
        }
    }
}

/**
 * PRD §6: **one stored fact** of a history row, as the information window shows it — a label, the value,
 * and the button that puts the value on the clipboard.
 *
 * A row's infos are built by [historyEntryInfos], which is the ONE place that says what a row of each kind
 * holds; the window below only draws them. That is what keeps "everything this row stores" from drifting
 * into "everything somebody remembered to add to the window".
 */
internal data class HistoryInfo(val label: String, val value: String)

/**
 * PRD §6: everything the row at [entry] stores, in the order the window lists it.
 *
 * A **History Unit** contributes everything known of it: what the list knows (its category, its position, whether it is
 * current or undone — what its row shows) and its own data — its label, its window, its instant, its chrono id, whether
 * it was committed under the debug clock and every one of its [Delta.details] lines. The Search window's history-unit
 * "Information" action reads the same list (user rule 2026-10-03: it replaced opening the History window on a unit), so
 * the row's facts are here too rather than only in a row the Search window does not draw.
 *
 * The three [HistorySource] rows contribute every field they carry, which for a scheduler run is the whole
 * **set of rules** it read — the one thing here that cannot be read off the row, and the reason the copy
 * buttons exist.
 */
internal fun historyEntryInfos(entry: FilteredHistoryEntry): List<HistoryInfo> =
    when (entry) {
        is FilteredHistoryEntry.Unit -> {
            val unit = entry.unit
            buildList {
                add(HistoryInfo("Label", unit.delta.label))
                add(HistoryInfo("Category", entry.category.name))
                add(HistoryInfo("Position", "#${entry.position}"))
                add(HistoryInfo("State", if (entry.isCurrent) "current" else if (entry.applied) "applied" else "undone"))
                add(HistoryInfo("Window", unit.window?.label ?: "(not recorded)"))
                add(HistoryInfo("Time", formatHistoryTime(unit.timeMillis)))
                add(HistoryInfo("Chrono id", unit.chronoId.toString()))
                if (unit.debugTainted) {
                    add(HistoryInfo("Debug clock", "committed under time simulation; reverted at next start"))
                }
                unit.delta.details.forEachIndexed { index, line ->
                    add(HistoryInfo("Detail ${index + 1}", line))
                }
            }
        }
        is FilteredHistoryEntry.Notification ->
            listOf(
                HistoryInfo("Title", entry.entry.title),
                HistoryInfo("Time", formatHistoryTime(entry.entry.timeMillis)),
                HistoryInfo("Message", entry.entry.message),
                // What the notification SAID, which is not its text: dashes and line breaks are normalized
                // for speech, and a PRD §15 cue plays its bundled recording instead. The window's play
                // button says exactly this.
                HistoryInfo(
                    "Voice",
                    entry.entry.utterance?.let { if (it.cue != null) "${it.text} (recorded phrase)" else it.text }
                        ?: "(not spoken)",
                ),
            )
        is FilteredHistoryEntry.SupabaseUsage ->
            listOf(
                HistoryInfo("Resource", entry.entry.resource),
                HistoryInfo("Operation", entry.entry.operation),
                HistoryInfo("Time", formatHistoryTime(entry.entry.timeMillis)),
                HistoryInfo("Status", entry.entry.status.toString()),
                HistoryInfo("Sent", formatBytes(entry.entry.requestBytes)),
                HistoryInfo("Received", formatBytes(entry.entry.responseBytes)),
            )
        is FilteredHistoryEntry.SchedulerRun ->
            listOf(
                HistoryInfo("Event", entry.entry.kind.label),
                HistoryInfo("Time", formatHistoryTime(entry.entry.timeMillis)),
                // The two parameters the returned rules are written against
                // (`docs/scheduler/scheduler_requirements.md`): the same instruction list read at another position of
                // the line, or at another mode, is a different schedule.
                HistoryInfo("Now line", formatHistoryTime(entry.entry.nowMillis)),
                HistoryInfo(
                    "Now-line mode",
                    "${entry.entry.tpMode} — ${DynamicPeriods.modeLabel(entry.entry.tpMode)}",
                ),
                HistoryInfo("Horizon", formatHistoryTime(entry.entry.horizonMillis)),
                HistoryInfo("Panels", entry.entry.panelCount.toString()),
                // The answer BEFORE the question (2026-10-06): the rule state is one line per task of the account,
                // and the set of rules below it was not found.
                // The scheduler's ANSWER, and nothing else: the set of rules it returned, one line per
                // instruction, parameterized by the two infos above. One copyable block — this is what "copy
                // the current set of rules from the scheduler" asks for, and splitting it would make it
                // uncopyable as a whole.
                HistoryInfo(
                    "Set of rules",
                    entry.entry.rules.joinToString("\n").ifBlank { "(the scheduler placed nothing)" },
                ),
                // The scheduler's INPUT: the rule state it read — the tasks the user authored, with their
                // priority shares, minimum times and resilience values. Its own section, because it is the
                // question, and the section below is the answer.
                HistoryInfo(
                    "Rule state",
                    entry.entry.ruleState.joinToString("\n").ifBlank { "(no schedulable task)" },
                ),
            )
    }

/** The window title of a row's information window — what kind of thing the user double-clicked. */
/** A history entry's row id in the History window ([WindowRow]): its kind, and its place in that kind's chronology. */
private fun historyEntryRowId(entry: FilteredHistoryEntry): String =
    when (entry) {
        is FilteredHistoryEntry.Unit -> "unit"
        is FilteredHistoryEntry.Notification -> "notification"
        is FilteredHistoryEntry.SupabaseUsage -> "supabase"
        is FilteredHistoryEntry.SchedulerRun -> "run"
    } + "/" + entry.chronoId + "/" + entry.timeMillis

private fun historyEntryTitle(entry: FilteredHistoryEntry): String =
    when (entry) {
        is FilteredHistoryEntry.Unit -> entry.unit.delta.label
        is FilteredHistoryEntry.Notification -> "Notification"
        is FilteredHistoryEntry.SupabaseUsage -> "Supabase call"
        is FilteredHistoryEntry.SchedulerRun -> "Scheduler run"
    }

/** The frame id of the History window's row-info window — the one slot opening any row's info reuses. */
private const val HISTORY_ENTRY_INFO_WINDOW_ID = "HistoryEntryInfo"

/**
 * PRD §6: the information window of a history row, opened by the row's **info** button or a double click — an
 * ordinary window (it stays until its ✕) listing **every stored info** of that row, each with its own button
 * that copies the value to the system clipboard. "Copy all" takes the lot as `label: value` lines.
 *
 * It is one window for all four kinds of row, over [historyEntryInfos], rather than one per kind: what a row
 * holds is a question the list already answers, and a second window per kind would be a second answer to it
 * (AGENTS.md *one rule, one funnel*).
 *
 * A **notification** adds one control: the button that plays its vocal message again —
 * [NotificationLogEntry.utterance], the same [VoiceUtterance.forNotification] call the engine spoke it
 * through. It is an explicit request, so it reads neither the Notifications switch nor the voice switch (a
 * notification recorded while muted is still one the user may want to hear); like every utterance it queues
 * behind whatever is already being said rather than cutting it.
 */
@Composable
private fun HistoryEntryInfoWindow(
    entry: FilteredHistoryEntry,
    onDismiss: () -> Unit,
    /** Raise the History pair this window belongs to — fired on a press anywhere inside it. */
    onRaise: () -> Unit,
    initialOffset: Offset,
) {
    val infos = historyEntryInfos(entry)
    val voice = (entry as? FilteredHistoryEntry.Notification)?.entry?.utterance
    val frame = rememberWindowFrameState(HISTORY_ENTRY_INFO_WINDOW_ID, initialOffset)
    AppWindowFrame(
        title = historyEntryTitle(entry),
        state = frame,
        onClose = onDismiss,
        sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("History unit"),
        claimsKeyboard = true,
        onRaise = onRaise,
        // "Copy all" belongs in this window's head rather than its body: it is about the window's whole
        // subject, exactly like the five buttons beside it.
        headTrailing = {
            HistoryCopyButton(
                label = "Copy all",
                value = infos.joinToString("\n") { "${it.label}: ${it.value}" },
            )
        },
        // The same button in the head's right-click menu (user rule 2026-10-15).
        headMenu = listOf(HeadMenuEntry("Copy all") { writeSystemClipboardText(infos.joinToString("\n") { "${it.label}: ${it.value}" }) }),
        // docs/general/window_row.md: its content is rows of its Search window — the voice message, then each value it stores.
        rows = listOfNotNull(
            voice?.let { v ->
                org.example.project.ui.WindowRow("voice", "Voice message") {
                    Button(onClick = { speak(v) }) { Text("▶ Play the voice message") }
                }
            },
        ) + infos.mapIndexed { index, info ->
            org.example.project.ui.WindowRow("info/$index", info.label) { HistoryInfoLine(info) }
        },
    )
}

/**
 * PRD §6: the button that puts one stored info on the system clipboard.
 *
 * It reports back for a moment, because a clipboard write has no other visible effect and the user would
 * otherwise have to paste somewhere to find out whether the click landed.
 */
@Composable
internal fun HistoryCopyButton(label: String, value: String) {
    var copied by remember(value) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_200)
            copied = false
        }
    }
    HistorySmallButton(
        label = if (copied) "copied" else label,
        onClick = {
            writeSystemClipboardText(value)
            copied = true
        },
    )
}

/** PRD §6: the History Unit's exact timestamp, rendered as `YYYY-MM-DD HH:MM:SS` in the local zone. */
private fun formatHistoryTime(millis: Long): String {
    val dt = Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault())
    fun p2(v: Int) = v.toString().padStart(2, '0')
    return "${dt.year}-${p2(dt.monthNumber)}-${p2(dt.dayOfMonth)} ${p2(dt.hour)}:${p2(dt.minute)}:${p2(dt.second)}"
}

/** PRD §6: one stored info of a history row — its label, its value ([HistoryTextLine]) and its own copy button. */
@Composable
internal fun HistoryInfoLine(info: HistoryInfo) {
    HistoryTextLine(value = info.value, label = info.label)
}

/**
 * User rule 2026-10-08: **a text a history unit stores, on ONE line however long it is** — *"if a text element stored
 * in the history unit is long it must still be shown in a single line, with an arrow button to expand the text and a
 * button to copy it. When expanded, the expand button is always visible on the right even if the user scrolls on the
 * action section to read the whole text."*
 *
 * Retracted, the text is its first line, cut with an ellipsis; the arrow is there only when something IS cut (the
 * text does not fit, or has more than one line). Expanded, it is the whole text, and the two buttons follow the part
 * of it on screen: they are moved down by what the scrolling section hides of this line above ([stickyOffsetPx]) —
 * read off the line's own place on screen, so it needs no word from whatever scrolls it.
 */
@Composable
internal fun HistoryTextLine(value: String, label: String? = null, copyLabel: String = "copy") {
    // Saveable: the actions section is a lazy list, and a line scrolled away and back stays expanded.
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(value) { mutableStateOf(false) }
    // Whether the one line cuts anything: known once it is laid out, and kept while the text is expanded.
    var cut by remember(value) { mutableStateOf(value.contains('\n')) }
    var hiddenAbovePx by remember { mutableStateOf(0f) }
    var lineHeightPx by remember { mutableStateOf(0) }
    var buttonsHeightPx by remember { mutableStateOf(0) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.onGloballyPositioned { at ->
            lineHeightPx = at.size.height
            // What its clipping ancestors leave of it starts lower than it does by exactly what is scrolled away.
            hiddenAbovePx = (at.boundsInWindow().top - at.positionInWindow().y).coerceAtLeast(0f)
        },
    ) {
        if (label != null) {
            Text(
                text = searchHighlighted("$label:"),
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
                modifier = Modifier.width(76.dp),
            )
        }
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                text = searchHighlighted(value),
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                onTextLayout = { if (!expanded) cut = it.hasVisualOverflow || value.contains('\n') },
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .onSizeChanged { buttonsHeightPx = it.height }
                .offset { IntOffset(0, if (expanded) stickyOffsetPx(hiddenAbovePx, lineHeightPx, buttonsHeightPx) else 0) },
        ) {
            if (cut) HistorySmallButton(label = if (expanded) "▾" else "▸", onClick = { expanded = !expanded })
            HistoryCopyButton(label = copyLabel, value = value)
        }
    }
}

/**
 * How far down its line a control is moved to stay on screen while [hiddenAbovePx] of the line is scrolled away above:
 * by that much, and never past the line's own end ([lineHeightPx] less the control's [controlHeightPx]).
 */
internal fun stickyOffsetPx(hiddenAbovePx: Float, lineHeightPx: Int, controlHeightPx: Int): Int =
    hiddenAbovePx.roundToInt().coerceIn(0, (lineHeightPx - controlHeightPx).coerceAtLeast(0))

/** One editable chores row: title, recurrence text + unit, and time-of-day text (raw strings while typing). */
private data class ChoreRow(
    val title: String = "",
    val daysText: String = "",
    val timeText: String = "",
    val unit: ChoreRecurrenceUnit = ChoreRecurrenceUnit.Days,
    // PRD §14: carry the reminder's stable id through edits so it isn't reassigned on every change (a blank
    // id on a brand-new row is filled by the reducer's assignReminderIds).
    val id: String = "",
    // PRD §14: the user explicitly picked "New Reminder" for this still-being-created row, so it keeps its
    // own freshly-minted id even when its title matches a calendar-only reminder (otherwise the default is to
    // adopt that matching reminder's id, like the "add a checked reminder" window). Reset when the title is
    // edited, mirroring the check window where typing reverts to resolving the id from the title.
    val explicitNew: Boolean = false,
    // PRD §14 "constrained in": id of the reminder this row is constrained to (blank = unconstrained).
    val constrainedToReminderId: String = "",
    // PRD §11/§14: how this reminder announces itself when its moment comes round — the four channels and
    // the chosen sound, edited by the same block the Alarms window shows ([AlertSettingsEditor]).
    val alert: AlertSettings = AlertSettings.REMINDER,
)

/** PRD §14: the unit selector beside the recurrence field — every n days (default) / months / years, or n times per week / month / year. */
@Composable
internal fun RecurrenceUnitDropdown(unit: ChoreRecurrenceUnit, onSelect: (ChoreRecurrenceUnit) -> Unit) =
    // The app's one-choice drop-down ([ChoiceDropDown]).
    ChoiceDropDown("RecurrenceUnitDropdown", ChoreRecurrenceUnit.entries, unit, { it.label }, onSelect, modifier = Modifier.width(150.dp))

/** Render a day span without a forced ".0" tail for whole numbers (e.g. 7.0 → "7", 3.5 → "3.5"). */
private fun formatDays(days: Double): String =
    if (days == days.toLong().toDouble()) days.toLong().toString() else days.toString()

/**
 * PRD §14: true when the "Days" text is an arithmetic *formula* (carries an operator / parenthesis) rather
 * than a plain number — used to decide whether to show its evaluated result beside the field.
 */
private fun isDayFormula(text: String): Boolean =
    text.any { it == '+' || it == '-' || it == '*' || it == '/' || it == '(' || it == ')' }

/** Format a formula's evaluated day span with exactly two decimals and a comma separator (e.g. 1.4285 → "1,43"). */
private fun formatFormulaResult(value: Double): String {
    val neg = value < 0
    val scaled = (abs(value) * 100).roundToInt()
    val text = "${scaled / 100},${(scaled % 100).toString().padStart(2, '0')}"
    return if (neg) "-$text" else text
}

/**
 * PRD §14: keep the "Days" field to characters of an arithmetic formula — digits, a decimal point, the
 * operators `+ - * /`, parentheses and spaces — so it can hold a plain number (`7`, `0.5`) or an expression
 * (`31/21`). A `,` is normalised to `.`; anything else is dropped. [SchedulerDomain.evaluateDayFormula]
 * does the actual parsing.
 */
internal fun sanitizeFormula(raw: String): String {
    val sb = StringBuilder()
    for (c in raw) {
        when {
            c.isDigit() -> sb.append(c)
            c == '.' -> sb.append('.')
            c == ',' -> sb.append('.')
            c == '+' || c == '-' || c == '*' || c == '/' || c == '(' || c == ')' -> sb.append(c)
            c == ' ' -> sb.append(' ')
        }
    }
    return sb.toString()
}

/**
 * PRD §14 "time in the day": render minutes-since-midnight as `HH:MM`. A negative value means the time is
 * **not defined** (the reminder is placed at the current time) and shows as a blank field.
 */
internal fun formatTimeOfDay(minutes: Int): String {
    if (minutes < 0) return ""
    val m = minutes.coerceIn(0, 24 * 60 - 1)
    return (m / 60).toString().padStart(2, '0') + ":" + (m % 60).toString().padStart(2, '0')
}

/** Keep only digits and a single colon so the "Time" field stays an `HH:MM`-shaped value while typing. */
internal fun sanitizeTimeOfDay(raw: String): String {
    val sb = StringBuilder()
    var colonSeen = false
    for (c in raw) {
        when {
            c.isDigit() -> sb.append(c)
            c == ':' && !colonSeen -> { sb.append(':'); colonSeen = true }
        }
    }
    return sb.toString()
}

/**
 * Parse an `HH:MM` (or bare-hour / bare-minutes) field into minutes since midnight, clamped to a day. An
 * empty field is **not defined** (PRD §14: the reminder is then placed at the current time) → returns -1.
 */
internal fun parseTimeOfDay(text: String): Int {
    if (text.isEmpty()) return -1
    val parts = text.split(':')
    val hours = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val mins = parts.getOrNull(1)?.toIntOrNull() ?: 0
    return (hours * 60 + mins).coerceIn(0, 24 * 60 - 1)
}

/**
 * The feature-page navigation dropdown — the first item in the lateral menu, styled and sized exactly like
 * the other menu buttons (Calendar, etc.). It never moves relative to the menu; only the menu itself moves
 * (it collapses off-screen via the bookmark toggle in App).
 */
/**
 * User rule 2026-11-14: the page selector is an element of the left-side menu — whether the menu's bar, holding [query],
 * keeps it: empty, it does; else the page shown ([page]) or one it leads to answers it, as an item's name does.
 */
internal fun pageSelectorAnswers(query: String, page: OmniPage): Boolean =
    query.isBlank() || OmniPage.entries.any { org.example.project.scheduler.domain.SearchDomain.matchRank(it.label, query) != null } ||
        org.example.project.scheduler.domain.SearchDomain.matchRank(page.label, query) != null

/**
 * The page selector as a row of the left-side menu: its right-click is an item's ([menuItemActions], anomaly 2026-11-19),
 * not the menu's background's.
 */
@Composable
private fun PageSelectorRow(page: OmniPage, onPageSelected: (OmniPage) -> Unit, onReset: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    // In a box of its own: open, its list is a node of the layout, and the column's gap, given to it, moved every item
    // under it (anomaly 2026-11-01, `LateralMenuShiftTest`).
    Box(Modifier.fillMaxWidth().then(contextMenuModifier(enabled = true, key = PAGE_SELECTOR_ROW) { menuOpen = true })) {
        PageNavButton(page = page, onPageSelected = onPageSelected)
        ActionMenu(
            "lateral menu button menu",
            open = menuOpen,
            onDismiss = { menuOpen = false },
            actions = menuItemActions(null, onReset = onReset),
        )
    }
}

@Composable
private fun PageNavButton(page: OmniPage, onPageSelected: (OmniPage) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        MenuButton(label = page.label, active = false, onClick = { expanded = true })
        // User rule 2026-11-12: the menu is a Search window of its entries.
        // The current page in bold no more: it is ticked.
        OptionSearchMenu("PageNavButton",
            open = expanded,
            onDismiss = { expanded = false },
            options = SearchOptions(
                options = OmniPage.entries.map { it.name to it.label },
                checked = setOf(page.name),
                onClick = { name ->
                    OmniPage.entries.firstOrNull { it.name == name }?.let(onPageSelected)
                    expanded = false
                },
            ),
        )
    }
}

/**
 * A compact, self-sizing menu button — the lateral-menu collapse control (`«` / `»`). Unlike [MenuButton] it does
 * not stretch to fill its parent's width.
 *
 * It hangs from the app's CEILING (rounded only at the bottom) and is shorter than a window's head, so the one
 * thing it can ever stand over is the head of a window pushed to the top of the content area — whose title then
 * moves out from under it ([LocalHeadObstacle]).
 */
@Composable
fun IconMenuButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(CalColors.menuBackground)
            .border(1.dp, CalColors.grid, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * PRD §4 Default sub-tree: the template grafted under every newly created task — the switch saying whether that
 * policy is applied right now, and the button opening the template's own window either way (so the user can build
 * it before switching it on). At the top of the task tree window's configuration section (it left the lateral
 * menu, 2026-09-25).
 */
@Composable
internal fun DefaultSubtreeControl(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    windowOpen: Boolean,
    onToggleWindow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = enabled, onCheckedChange = onEnabledChange)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            MenuButton(label = "Default sub-tree", active = windowOpen, onClick = onToggleWindow)
        }
    }
}

/**
 * One lateral-menu button (and the task tree window's "Default sub-tree", which was one). [chord] is the keyboard
 * shortcut that fires the **same** action, or null where the button is the only way to it — hovering a button
 * that has one shows it in an info bubble ([ShortcutHint]). For the system-wide chords it must be read live off
 * the account's bindings, never off `GlobalShortcut.defaultChord`.
 */
@Composable
internal fun MenuButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    chord: String? = null,
    modifier: Modifier = Modifier,
) {
    ShortcutHint(chord, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (active) CalColors.today else Color.Transparent)
                .border(
                    1.dp,
                    if (active) CalColors.accent else CalColors.grid,
                    RoundedCornerShape(8.dp),
                )
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (active) CalColors.accent else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * PRD §7 Calendar: the day selector in the calendar window's configuration section — pick a day, or page months with ‹ / ›.
 * Also the calendar of a quota's day picker (`QuotaEditors`), the one month grid of the app.
 */
@Composable
internal fun MiniMonth(
    monthAnchor: LocalDate,
    onMonthAnchorChange: (LocalDate) -> Unit,
    selectedDate: LocalDate,
    today: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
) {
    val firstOfMonth = LocalDate(monthAnchor.year, monthAnchor.month, 1)
    val daysInMonth = firstOfMonth.daysUntil(firstOfMonth.plus(1, DateTimeUnit.MONTH))
    val leadingBlanks = firstOfMonth.dayOfWeek.isoDayNumber - 1 // Monday-first

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = monthLabel(monthAnchor),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            MonthArrow("‹") { onMonthAnchorChange(firstOfMonth.minus(1, DateTimeUnit.MONTH)) }
            MonthArrow("›") { onMonthAnchorChange(firstOfMonth.plus(1, DateTimeUnit.MONTH)) }
        }

        Row(Modifier.fillMaxWidth()) {
            WEEKDAY_INITIAL.forEach { initial ->
                Text(
                    text = initial,
                    style = MaterialTheme.typography.labelSmall,
                    color = CalColors.muted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Day cells, 7 per row, with leading blanks so the 1st lands under its weekday.
        val totalCells = leadingBlanks + daysInMonth
        val rows = (totalCells + 6) / 7
        for (rowIndex in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val cellIndex = rowIndex * 7 + col
                    val dayNumber = cellIndex - leadingBlanks + 1
                    if (dayNumber in 1..daysInMonth) {
                        val date = LocalDate(monthAnchor.year, monthAnchor.month, dayNumber)
                        MiniMonthDay(
                            day = dayNumber,
                            isToday = date == today,
                            isSelected = date == selectedDate,
                            onClick = { onSelectDate(date) },
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthArrow(glyph: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .leavesKeyboardToCalendar()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = MaterialTheme.typography.titleMedium, color = CalColors.muted)
    }
}

@Composable
private fun MiniMonthDay(
    day: Int,
    isToday: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = when {
        isSelected -> CalColors.accent
        isToday -> CalColors.today
        else -> Color.Transparent
    }
    val textColor = when {
        isSelected -> Color.White
        isToday -> CalColors.accent
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .padding(1.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(background)
            .leavesKeyboardToCalendar()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = day.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

/**
 * User rule 2026-11-12: **the parts of the calendar element** ([org.example.project.scheduler.domain.SearchDomain.Kind.Calendar])
 * a Search window's actions section draws, each one action of it: the calendar itself, its day selector, its display
 * and its locks.
 */
enum class CalendarPart { Grid, Day, Display, Locks }

/**
 * User rule 2026-11-21: **the calendar's view, in its right-click menu** — the parts of the calendar element that are its
 * view (the day selector, the display, the locks), taken off its actions section ([SearchDomain.RETIRED_ACTIONS]), each an
 * entry that shows it hovered.
 */
internal val CALENDAR_MENU_VIEW_PARTS: List<Pair<String, CalendarPart>> =
    listOf("day…" to CalendarPart.Day, "display…" to CalendarPart.Display, "lock…" to CalendarPart.Locks)

/** One of [CALENDAR_MENU_VIEW_PARTS] as its hover pop-up shows it: drawn by `App` ([element]), on a menu's surface. */
@Composable
internal fun CalendarMenuPart(element: @Composable (CalendarPart) -> Unit, part: CalendarPart) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(Modifier.padding(12.dp)) { element(part) }
    }
}

/**
 * Draws one [CalendarPart] of the calendar of the Search window it is provided in — `App` provides it, since the
 * calendar reads and writes most of the app; the actions section only says where. Null outside the app (a preview).
 */
val LocalCalendarElement = compositionLocalOf<(@Composable (CalendarPart) -> Unit)?> { null }

/**
 * User rule 2026-11-12: the rows the Search window drawing the calendar lists — its calendar can be locked on the
 * notifications among them ([CalendarElementLocks]). Provided by the Search window around its actions section.
 */
val LocalSearchResults = compositionLocalOf<List<org.example.project.scheduler.domain.SearchDomain.Result>> { emptyList() }

/**
 * The calendar element's calendar as its row draws it ([CalendarPart.Grid]): why the calendar is left to nobody while a
 * formula is incoherent (user rule 2026-11-19, [FormulaProblems]), then [grid] at its own height. Anomaly 2026-11-21
 * (*"the calendar is still not showing"*): the grid stood in a `weight(1f)` box of a `fillMaxSize` column — inside the
 * actions list, whose height is unbounded, a weight is given no room, and the calendar was drawn 0 px tall.
 */
@Composable
fun CalendarGridWithProblems(state: org.example.project.scheduler.state.SchedulerState, grid: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        FormulaProblems(state)
        grid()
    }
}

/** The calendar's height in a Search window's actions section until its handle is dragged. */
internal val CALENDAR_ELEMENT_HEIGHT = 520.dp

/**
 * User rule 2026-11-12: **one Search window's view of the calendar element** — what its parts ([CalendarPart]) share,
 * each drawn in a row of its own: the zoom's actions and the Ctrl key the grid's wheel reads, the three locks (one or
 * another), the month the day selector shows, the count of date picks (a pick of the day already picked still jumps),
 * and the grid's height. Compose-only view state, as the calendar window's was; the day picked and the display are the
 * window's configuration ([org.example.project.scheduler.domain.SearchDomain.Config.calendarDay]).
 */
class CalendarElementView(val openedOn: LocalDate, spanLocked: Boolean = false) {
    internal val zoomActions = CalendarZoomActions()
    internal var ctrlHeld by mutableStateOf(false)
    var lockNowLine by mutableStateOf(!spanLocked)
    var lockNotifications by mutableStateOf(spanLocked)
    var monthAnchor by mutableStateOf(LocalDate(openedOn.year, openedOn.month, 1))
    var jumpNonce by mutableStateOf(0)
    var gridHeightDp by mutableStateOf(CALENDAR_ELEMENT_HEIGHT.value)
    internal val focusRequester = FocusRequester()

    /** The three locks are one or another: turning one on releases the others ([releaseTask]: the task lock's). */
    fun setLockNowLine(on: Boolean, releaseTask: () -> Unit) {
        lockNowLine = on
        if (on) {
            releaseTask()
            lockNotifications = false
        }
    }

    fun setLockNotifications(on: Boolean, releaseTask: () -> Unit) {
        lockNotifications = on
        if (on) {
            lockNowLine = false
            releaseTask()
        }
    }
}

/**
 * The calendar element's **calendar** ([CalendarPart.Grid]): the grid of the calendar window, in a row of its own
 * height whose bottom edge is dragged — the actions section scrolls, and the grid's endless scroll must not fight it.
 * It holds the keyboard as the calendar window did: O and Ctrl +/-/0 (Space is its window's, [locksCalendar]); Ctrl+Z / Ctrl+Y are its Search window's,
 * where the calendar's changes are made ([org.example.project.scheduler.state.SchedulerIntent.MadeIn]).
 */
@Composable
fun CalendarElementGrid(
    view: CalendarElementView,
    selectedDate: LocalDate,
    today: LocalDate,
    nowMillis: Long,
    nowExactMillis: () -> Long,
    records: List<CalendarRecord>,
    pieces: State<List<CalendarPiece>>?,
    realMillisFor: (Long) -> Long,
    taskColors: Map<TaskId, Color>,
    taskSheetColors: Map<TaskId, Color>,
    calculating: Boolean,
    onFocus: () -> Unit,
    onAddAt: (Long) -> Unit,
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit,
    onEditChoice: (CalendarEditChoice) -> Unit,
    onEditElementsAt: (millis: Long, hits: List<PlacedRecord>) -> Unit,
    onGoToTaskTree: (TaskId?, String) -> Unit,
    onToggleReminder: (PlacedRecord) -> Unit,
    onAdjustWeights: (WidthDrag) -> Unit,
    overlapArmed: Boolean,
    onToggleOverlap: () -> Unit,
    displayMode: CalendarDisplayMode,
    lockTaskMillis: Long?,
    lockOnTask: Boolean,
    onLockOnTaskChange: (Boolean) -> Unit,
    lockOnTaskNonce: Int,
    openingSpan: Pair<Long, Long>?,
    onVisibleDaysChanged: (LocalDate, Int) -> Unit,
    onNowLineResolutionChanged: (Long) -> Unit,
    /**
     * Whether a new stretch of notifications locks the view on it again — the "unfocused notif" window's calendar,
     * which follows what it gathers (user rule 2026-10-14). Elsewhere the lock is the hand's.
     */
    followsNotifications: Boolean = true,
) {
    // A stretch to show (the notifications the window lists): held on it, as a calendar opened on one was.
    LaunchedEffect(openingSpan) {
        if (openingSpan != null && followsNotifications) {
            view.lockNowLine = false
            view.lockNotifications = true
        }
    }
    // "go to calendar" asked for the task lock: the other two yield to it.
    LaunchedEffect(lockOnTaskNonce) {
        if (lockOnTaskNonce > 0) {
            view.lockNowLine = false
            view.lockNotifications = false
        }
    }
    val density = LocalDensity.current
    // Whether the calendar, or a field in it, holds the keyboard: read by the press alone, so no Compose state.
    val keyboardInside = remember { BooleanArray(1) }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(view.gridHeightDp.dp)
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                .onFocusChanged { keyboardInside[0] = it.hasFocus }
                .focusRequester(view.focusRequester)
                .focusable()
                // A press in the calendar is a press in its window, and gives the calendar the keyboard back.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        onFocus()
                        runCatching { view.focusRequester.requestFocus() }
                        // The row the calendar stands in is selected by the same press, and gives its list the keyboard:
                        // taken back once the row has had it, or the calendar's keys reach the list (anomaly 2026-12-22).
                        awaitPointerEvent(PointerEventPass.Final)
                        if (!keyboardInside[0]) runCatching { view.focusRequester.requestFocus() }
                    }
                }
                .onPreviewKeyEvent { event ->
                    view.ctrlHeld = event.isCtrlPressed || event.isMetaPressed
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val mod = view.ctrlHeld
                    when {
                        event.key == Key.O && !mod -> {
                            onToggleOverlap()
                            true
                        }
                        mod && (event.key == Key.Equals || event.key == Key.Plus || event.key == Key.NumPadAdd) -> {
                            view.zoomActions.zoomIn()
                            true
                        }
                        mod && (event.key == Key.Minus || event.key == Key.NumPadSubtract) -> {
                            view.zoomActions.zoomOut()
                            true
                        }
                        mod && (event.key == Key.Zero || event.key == Key.NumPad0) -> {
                            view.zoomActions.reset()
                            true
                        }
                        else -> false
                    }
                },
        ) {
            val piece = pieces?.value?.takeIf { it.isNotEmpty() }?.let { rememberActivePiece(it, nowExactMillis, realMillisFor) }
            WeekView(
                selectedDate = selectedDate,
                today = piece?.today ?: today,
                nowMillis = piece?.startMillis ?: nowMillis,
                nowExactMillis = nowExactMillis,
                records = piece?.records ?: records,
                taskColors = taskColors,
                taskSheetColors = taskSheetColors,
                zoomActions = view.zoomActions,
                ctrlHeld = view.ctrlHeld,
                onAddAt = onAddAt,
                onCommitBounds = onCommitBounds,
                onEditChoice = onEditChoice,
                onEditElementsAt = onEditElementsAt,
                onGoToTaskTree = onGoToTaskTree,
                onToggleReminder = onToggleReminder,
                onAdjustWeights = onAdjustWeights,
                overlapArmed = overlapArmed,
                jumpNonce = view.jumpNonce,
                onVisibleDaysChanged = onVisibleDaysChanged,
                onNowLineResolutionChanged = onNowLineResolutionChanged,
                lockNowLine = view.lockNowLine,
                onLockNowLineChange = { on -> view.setLockNowLine(on) { onLockOnTaskChange(false) } },
                lockTaskMillis = lockTaskMillis?.takeIf { lockOnTask },
                onReleaseTaskLock = { onLockOnTaskChange(false) },
                displayMode = displayMode,
                spanLock = openingSpan?.takeIf { view.lockNotifications },
                onReleaseSpanLock = { view.lockNotifications = false },
            )
            // PRD §9/§17: a distant future week fills its plan off the UI thread — show it's working.
            if (calculating) {
                Text(
                    text = "Calculating…",
                    style = MaterialTheme.typography.labelMedium,
                    color = CalColors.muted,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                )
            }
        }
        // The grid's bottom edge, dragged to give it more or less of the section.
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .pointerHoverIcon(verticalResizePointerIcon())
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val dy = with(density) { drag.y.toDp().value }
                        view.gridHeightDp = (view.gridHeightDp + dy).coerceIn(CALENDAR_ELEMENT_MIN_HEIGHT.value, CALENDAR_ELEMENT_MAX_HEIGHT.value)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(40.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

internal val CALENDAR_ELEMENT_MIN_HEIGHT = 160.dp
internal val CALENDAR_ELEMENT_MAX_HEIGHT = 2400.dp

/** The calendar element's **day selector** ([CalendarPart.Day]): picking a day takes this window's calendar to it. */
@Composable
fun CalendarElementDay(view: CalendarElementView, selectedDate: LocalDate, today: LocalDate, onSelectDate: (LocalDate) -> Unit) {
    // At the width it had in the calendar window's configuration section (user rule 2026-11-12: "keep it like it was").
    Box(Modifier.width(CALENDAR_CONFIGURATION_WIDTH - 26.dp)) {
    MiniMonth(
        monthAnchor = view.monthAnchor,
        onMonthAnchorChange = { view.monthAnchor = it },
        selectedDate = selectedDate,
        today = today,
        onSelectDate = { day ->
            onSelectDate(day)
            view.jumpNonce++
        },
    )
    }
}

/**
 * The calendar element's **display** ([CalendarPart.Display]): day or week, this window's own; and what its calendar
 * shows of the notifications and the actions recorded on the computer ([LocalCalendarNotifications]).
 */
@Composable
fun CalendarElementDisplay(mode: CalendarDisplayMode, onModeChange: (CalendarDisplayMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(CALENDAR_CONFIGURATION_WIDTH)) {
        CalendarDisplayModeField(mode, onModeChange)
        val windowView = LocalCalendarNotifications.current
        if (windowView != null && LocalAccountActions.current != null) {
            CalendarConfigurationSwitch("User actions", windowView.showsActions, windowView.onShowsActionsChange)
        }
        windowView?.let { notifications ->
            val labels = remember(notifications.options) { notifications.options.associate { it.id to notifications.labelOf(it) } }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = 4.dp)) {
                Text("Notifications", style = MaterialTheme.typography.labelMedium)
                CheckBoxDropDown("CalendarElementDisplay",
                    options = notifications.options.map { it.id },
                    checked = notifications.selected,
                    face = when (notifications.selected.size) {
                        0 -> "none shown"
                        1 -> "1 shown"
                        else -> "${notifications.selected.size} shown"
                    },
                    label = { labels[it] ?: it },
                    onChange = notifications.onChange,
                    modifier = Modifier.width(CALENDAR_CONFIGURATION_WIDTH - 24.dp),
                )
            }
        }
    }
}

/**
 * The calendar element's **locks** ([CalendarPart.Locks]): "Lock to now", "Lock to notifications" where the window
 * shows a stretch of them, "Locked on task" once a task cell's "go to calendar" named one — one or another.
 */
@Composable
fun CalendarElementLocks(
    view: CalendarElementView,
    lockedTaskTitle: String?,
    lockOnTask: Boolean,
    lockTaskPending: Boolean,
    onLockOnTaskChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(CALENDAR_CONFIGURATION_WIDTH)) {
        CalendarConfigurationSwitch("Lock to now", view.lockNowLine) { on -> view.setLockNowLine(on) { onLockOnTaskChange(false) } }
        // User rule 2026-11-12: the view held on every notification among the window's results, first to last, the
        // now-line included — on by default for the "unfocused notif" window. Always offered: with none among the
        // results it holds nothing until one comes.
        CalendarConfigurationSwitch("Lock to the notifications in the results", view.lockNotifications) { on ->
            view.setLockNotifications(on) { onLockOnTaskChange(false) }
        }
        if (lockedTaskTitle != null) {
            CalendarConfigurationSwitch("Locked on task", lockOnTask) { on ->
                if (on) {
                    view.lockNowLine = false
                    view.lockNotifications = false
                }
                onLockOnTaskChange(on)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    text = lockedTaskTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = CalColors.muted,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (lockTaskPending) {
                    Spacer(Modifier.width(6.dp))
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

/**
 * `docs/scheduler/scheduler_requirements.md`, user rule 2026-11-18: **`q`, the allocated resources quantity** — 0 spends nothing
 * on the search (the fastest run, the least CPU), 1 every second the ten-second pace leaves each ten-minute step
 * ([org.example.project.scheduler.state.SchedulerState.planResources]). A number in [0, 1]; a text that is not one shows
 * the error state and writes nothing. It governs the NEXT step, never one already running.
 */
@Composable
private fun PlanResourcesField(q: Double?, onChange: (Double?) -> Unit, label: String = "Allocated resources (q)") {
    // Empty is the device's automatic q (user rule 2026-11-30), shown as the placeholder.
    var draft by remember(q) { mutableStateOf(q?.toString() ?: "") }
    val blank = draft.isBlank()
    val parsed = draft.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
    OutlinedTextField(
        value = draft,
        onValueChange = { typed ->
            draft = typed
            if (typed.isBlank()) onChange(null)
            else typed.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..1.0 }?.let(onChange)
        },
        singleLine = true,
        isError = !blank && parsed == null,
        label = { Text(label) },
        placeholder = { Text("automatic: " + org.example.project.scheduler.state.DevicePlanResources.auto.toString()) },
        // A text field has to take the focus to be typed in (unlike the switches above, which must not); a press
        // anywhere else gives the keyboard back to the calendar.
        modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
    )
}

/**
 * User rule 2026-10-06: **the balance of the scheduler's two criteria** (`docs/scheduler_score.md` § *The score*,
 * `SchedulerState.minimumTimeWeight`) — following the priority percentages over the smallest window against holding
 * each panel at its minimum execution time. A number: 1 is the default balance, 0 follows the percentages alone, a
 * larger one holds the minimum times harder. The account's, on every device; written as soon as it reads as a number
 * in its bounds, and the plan is then made again under it.
 */
@Composable
private fun MinimumTimeWeightField(weight: Double, onChange: (Double) -> Unit, label: String = "Minimum time weight") {
    fun text(value: Double) = if (value == kotlin.math.floor(value)) value.toLong().toString() else value.toString()
    val bounds = org.example.project.scheduler.state.MIN_MINIMUM_TIME_WEIGHT..org.example.project.scheduler.state.MAX_MINIMUM_TIME_WEIGHT
    fun parse(typed: String): Double? = typed.trim().replace(',', '.').toDoubleOrNull()?.takeIf { !it.isNaN() && it in bounds }
    var draft by remember { mutableStateOf(text(weight)) }
    // Written from elsewhere (another device): read it again — never under the hand typing it (`1.` is 1).
    var seen by remember { mutableStateOf(weight) }
    if (seen != weight) {
        seen = weight
        if (parse(draft) != weight) draft = text(weight)
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { typed ->
                draft = typed
                parse(typed)?.takeIf { it != weight }?.let(onChange)
            },
            singleLine = true,
            isError = parse(draft) == null,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
        )
        Text(
            "0: follow the percentages only · 1: default · more: keep panels at their minimum time",
            style = MaterialTheme.typography.labelSmall,
            color = CalColors.muted,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/**
 * **The user's rules** (`docs/scheduler/scheduler_requirements.md` R25–R49, `UserRules`): the set written in the formal
 * syntax, edited as text and applied by its button — never while it is typed, since a half-written rule does not
 * parse. A set the app refuses is not applied: the notice says why, and the text stays as typed to be corrected.
 */
@Composable
private fun UserRulesField(rules: String, onApply: (String) -> Unit, label: String = "Rules") {
    // Refused, the row it stands in is A (docs/general/window_row.md § user edit errors); the text stays as typed.
    val fromRow = LocalChangeFromRow.current
    var draft by remember { mutableStateOf(rules) }
    // Written from elsewhere (another device, an undo): read it again.
    var seen by remember { mutableStateOf(rules) }
    if (seen != rules) {
        seen = rules
        draft = rules
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = false,
            minLines = 3,
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "One rule per line, as in docs/scheduler: - \"Gym\" → \"no screen\" on [l, l + 1h]",
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = { if (fromRow == null) onApply(draft) else fromRow { onApply(draft) } }, enabled = draft.trim() != rules.trim()) { Text("Apply") }
        }
    }
}

/** The generated script's text as last read ([GeneratedScriptField]): of which state, and when. */
private class ScriptShown(state: org.example.project.scheduler.state.SchedulerState, val atMillis: Long) {
    private val script = state.script
    private val panels = state.panels
    val text: String = org.example.project.scheduler.domain.ScriptInWords.textOf(state, atMillis)

    fun isOf(state: org.example.project.scheduler.state.SchedulerState) = script == state.script && panels === state.panels
}

/**
 * **The generated script in force** (`docs/scheduler/scheduler_requirements.md`: *"The generated script is changed only when
 * the generator finds a new one or the user edits it"*), in the words of [org.example.project.scheduler.domain.ScriptInWords].
 * It follows the script and the chip until the user writes in it; what they changed of the text they were shown is then
 * done on the script in force, by its button. An edit the app refuses is not applied: the row it was made from says why,
 * and the text stays as typed.
 */
@Composable
private fun GeneratedScriptField(
    state: org.example.project.scheduler.state.SchedulerState,
    nowMillis: () -> Long,
    onApply: (before: String, after: String, shownAtMillis: Long) -> Boolean,
    label: String,
) {
    // Refused, the row it stands in is A (docs/general/window_row.md § user edit errors).
    val fromRow = LocalChangeFromRow.current
    var shown by remember { mutableStateOf(ScriptShown(state, nowMillis())) }
    var draft by remember { mutableStateOf(shown.text) }
    fun readAgain(of: org.example.project.scheduler.state.SchedulerState) {
        shown = ScriptShown(of, nowMillis())
        draft = shown.text
    }
    val touched = draft != shown.text
    if (!touched && !shown.isOf(state)) readAgain(state)
    // What the chip has gone through is no instruction of it any more.
    val live by androidx.compose.runtime.rememberUpdatedState(state)
    LaunchedEffect(touched) {
        while (!touched) {
            kotlinx.coroutines.delay(MINUTE_MILLIS - nowMillis().mod(MINUTE_MILLIS))
            readAgain(live)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = false,
            minLines = 3,
            maxLines = GENERATED_SCRIPT_LINES,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            label = { Text(label) },
            modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "What you change here is done at once on the calendar, and stays until the scheduler plans again.",
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = { readAgain(state) }, enabled = touched) { Text("Discard") }
            TextButton(
                onClick = {
                    var taken = false
                    val apply = { taken = onApply(shown.text, draft, shown.atMillis) }
                    if (fromRow == null) apply() else fromRow(apply)
                    // (the script it now is, as the next composition finds it)
                    if (taken) draft = shown.text
                },
                enabled = touched,
            ) { Text("Apply") }
        }
    }
}

private const val MINUTE_MILLIS = 60_000L

/** The lines of the generated script shown at once; the rest is scrolled to. */
private const val GENERATED_SCRIPT_LINES = 20

/**
 * PRD §8: the configuration section's **Display** field — day or week ([CalendarDisplayMode]). The label, then
 * the two modes side by side; the one in force is filled.
 */
@Composable
private fun CalendarDisplayModeField(mode: CalendarDisplayMode, onModeChange: (CalendarDisplayMode) -> Unit, label: String = "Display") {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
        Row(Modifier.clip(RoundedCornerShape(6.dp)).border(1.dp, CalColors.muted, RoundedCornerShape(6.dp))) {
            listOf(CalendarDisplayMode.Day to "Day", CalendarDisplayMode.Week to "Week").forEach { (option, label) ->
                val selected = option == mode
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .background(if (selected) CalColors.accent else Color.Transparent)
                        .leavesKeyboardToCalendar()
                        .clickable { onModeChange(option) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * A control of the calendar's configuration section that a press may NOT give the keyboard to. User rule
 * 2026-10-02: Space in the calendar turns "Lock to now" on — but a clicked switch (or month arrow, day, display
 * mode) took focus, and a focused `clickable`/`Switch` consumes Space as a press of ITSELF, so Space flipped
 * whatever was clicked last and never reached the calendar's handler (anomaly 2026-10-03). Placed BEFORE the
 * `clickable`/`toggleable` in the chain, which is the focus target it governs. The mouse still presses it.
 */
private fun Modifier.leavesKeyboardToCalendar(): Modifier = focusProperties { canFocus = false }

/** How wide the calendar window's configuration section is — room for the month grid's seven columns. */
private val CALENDAR_CONFIGURATION_WIDTH = 220.dp

/** One switch of the calendar's configuration section: the label, then the switch; a press on the row flips it. */
@Composable
private fun CalendarConfigurationSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .leavesKeyboardToCalendar()
            .clickable { onCheckedChange(!checked) }
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.leavesKeyboardToCalendar())
    }
}

/** PRD §8 zoom: the week grid's hour-row height at zoom 1f, and the zoom bounds / per-step factor. */
private val BASE_HOUR_HEIGHT = 48.dp
// Low enough that a WHOLE day (24 x 48 dp = 1152 dp) still fits in a short viewport, which is what the
// date pick's whole-day fit ([wholeDayZoom]) asks for on a scaled/small window; the fit is clamped into
// these bounds, so a floor above what the window needs would silently stop showing the whole day.
private const val MIN_CALENDAR_ZOOM = 0.25f

/**
 * PRD §8 zoom: how far IN the calendar goes.
 *
 * The ceiling is set by the shortest thing the calendar draws — the 20-second look-away. At zoom 1f it is
 * `48 dp / 180` = 0.27 dp tall, so it needs a zoom of ~60 merely to reach one line of its own label
 * ([SCREEN_BREAK_LABEL_MIN_HEIGHT]); the old 16f could not bring any of the three breaks to a height that
 * holds a name or takes a cursor, which is why the band used to be inflated instead — and an inflated band
 * overlaps the task panel beside it. This is the other half of that fix: nothing is stretched, and the zoom
 * reaches far enough to look at whatever is too small to read.
 *
 * User rule 2026-10-14 raised it from 128 to reach SECONDS: the calendar under an "unfocused notif" window opens on
 * exactly the notifications it shows, and two of them can be seconds apart. A day that tall is no longer laid out
 * whole — each row lays out only its [DaySlice] — so the bound is the precision of the scroll ([MAX_DAY_HEIGHT_PX]).
 *
 * The effective cap is [maxCalendarZoom], which lowers this one on a dense display.
 */
private const val MAX_CALENDAR_ZOOM = 32_768f
private const val CALENDAR_ZOOM_STEP = 1.15f

/**
 * The tallest a day may be, in PIXELS: 2^25, where the `Float` scroll offset still steps by at most 2 px. About
 * 1.7 s of timeline in a 650 px viewport.
 *
 * It used to be 200 000 px, because a day row was laid out WHOLE and Compose packs a measurement into a `Long`: a
 * constraint beyond ~262 143 px cannot be represented at all and the layout throws. A row taller than
 * [SLICED_DAY_HEIGHT_PX] now lays out only the hours around the viewport ([DaySlice]), so no node ever gets tall.
 */
private const val MAX_DAY_HEIGHT_PX = 33_554_432f

/**
 * Above this day height a day row lays out only its [DaySlice]; at or below it, the whole day, exactly as it always
 * has — the old ceiling, so nothing the calendar did up to it changes.
 */
internal const val SLICED_DAY_HEIGHT_PX = 200_000f

/**
 * PRD §8 zoom: the effective in-bound — [MAX_CALENDAR_ZOOM], lowered on a display dense enough that a whole
 * day row would exceed [MAX_DAY_HEIGHT_PX] there. Pure, so the bound is unit-tested independently of Compose;
 * every zoom path ([calendarSpanZoom] and the gestures alike) clamps through it, so no route can reach a day
 * height the layout cannot measure.
 */
internal fun maxCalendarZoom(dayHeightPxAtZoom1: Float): Float =
    if (dayHeightPxAtZoom1 <= 0f) {
        MAX_CALENDAR_ZOOM
    } else {
        MAX_CALENDAR_ZOOM
            .coerceAtMost(MAX_DAY_HEIGHT_PX / dayHeightPxAtZoom1)
            .coerceAtLeast(MIN_CALENDAR_ZOOM)
    }

/** PRD §8: a graduation tick must be at least this tall (dp) to label legibly; below it we use a coarser one. */
private const val MIN_TICK_DP = 26f

/**
 * PRD §8 graduation: the minutes between time ticks for a given row [hourHeight] — finer as the user zooms
 * in. The finest of 60/30/15/10/5/1 minutes whose tick is still at least [MIN_TICK_DP] tall; falls back to
 * hourly when the grid is too short. Pure, so the zoom→graduation mapping is unit-tested.
 */
internal fun calendarTickMinutes(hourHeight: Dp): Int {
    val dpPerMinute = hourHeight.value / 60f
    return listOf(60, 30, 15, 10, 5, 1).lastOrNull { it * dpPerMinute >= MIN_TICK_DP } ?: 60
}

/**
 * [calendarTickMinutes] carried on below the minute (user rule 2026-10-14: the zoom reaches seconds), in SECONDS: the
 * same steps, then 30/15/10/5/1 s. Equal to `calendarTickMinutes(hourHeight) * 60` wherever a minute tick is fine
 * enough, so a grid that never zooms past the minute draws exactly what it did.
 */
internal fun calendarTickSeconds(hourHeight: Dp): Int {
    val dpPerSecond = hourHeight.value / 3600f
    return listOf(3600, 1800, 900, 600, 300, 60, 30, 15, 10, 5, 1).lastOrNull { it * dpPerSecond >= MIN_TICK_DP } ?: 3600
}

/** The graduation instants between [fromHour] and [toHour] of a day, every [tickSeconds], as seconds of the day. */
internal fun graduationSeconds(fromHour: Float, toHour: Float, tickSeconds: Int): IntProgression {
    val first = ceil(fromHour * 3600.0 / tickSeconds).toInt() * tickSeconds
    val last = floor(toHour * 3600.0 / tickSeconds).toInt() * tickSeconds
    return first..last step tickSeconds.coerceAtLeast(1)
}

/** The gutter's name for the graduation at [secondOfDay]: the hour on the hour, ":MM" on a minute, ":MM:SS" below. */
internal fun graduationLabel(secondOfDay: Int): String {
    val minute = secondOfDay % 3600 / 60
    val second = secondOfDay % 60
    return when {
        minute == 0 && second == 0 -> hourLabel(secondOfDay / 3600)
        second == 0 -> ":" + minute.toString().padStart(2, '0')
        else -> ":" + minute.toString().padStart(2, '0') + ":" + second.toString().padStart(2, '0')
    }
}

/**
 * PRD §8 zoom-to-cursor: the new vertical offset (px along the timeline) that keeps the content currently
 * under [focalY] (px from the viewport top) under that same pixel after the grid's height is scaled by
 * [scaleFactor]. The content offset under the cursor is `currentOffset + focalY`; scaling moves it to
 * `(…)*scaleFactor`, so the offset that re-pins it is `(…)*scaleFactor - focalY`. Deliberately UNCLAMPED:
 * the grid scrolls endlessly in both directions, so a negative result is not "above the top" — it is the
 * previous day, which [rollingDayShift] folds into the anchor. Pure, so the anchor math is unit-tested
 * independently of Compose.
 */
internal fun zoomAnchoredOffset(currentOffset: Float, focalY: Float, scaleFactor: Float): Float =
    (currentOffset + focalY) * scaleFactor - focalY

/**
 * PRD §8 infinite scroll: how many WHOLE days [offsetPx] has run past the top of the day it is measured
 * from, given a day's rendered height [dayHeightPx]. The grid holds the invariant
 * `0 <= offsetPx < dayHeightPx` by adding this to its anchor day and subtracting the matching pixels after
 * every scroll and zoom — which is what makes the scrolling endless without any scroll RANGE to run out
 * of: the anchor rolls, the offset stays inside one day. Negative when the user scrolled up past the
 * anchor day's midnight.
 */
internal fun rollingDayShift(offsetPx: Float, dayHeightPx: Float): Int =
    if (dayHeightPx <= 0f) 0 else floor(offsetPx / dayHeightPx).toInt()

/**
 * PRD §8 infinite scroll: how many day-tall rows the grid must compose to cover a [viewportPx]-tall
 * viewport under the `0 <= offset < dayHeightPx` invariant — the days that fit, plus one for the
 * partly-scrolled row at the top. This is what bounds the work to the SCREEN (docs/invariants/display-hot-path.md):
 * the number of columns composed follows the viewport and the zoom, never how far the user has scrolled
 * from today.
 */
internal fun rollingRowCount(viewportPx: Float, dayHeightPx: Float): Int =
    if (dayHeightPx <= 0f || viewportPx <= 0f) 1 else ceil(viewportPx / dayHeightPx).toInt() + 1

/**
 * PRD §8 / ADR 0009 hot path: the span of a day-row that is actually inside the scroll viewport, in
 * hour-of-day. Everything a [DayColumn] emits is culled to this, so a record scrolled out of view produces
 * no UI node at all — a day row is one whole day tall while the viewport is not, so most of every composed
 * row is off screen, and the floating windows all share ONE Compose scene: whatever the calendar keeps in
 * the tree is walked and redrawn on every frame anything else in the app animates.
 */
internal data class HourWindow(val topHour: Float, val bottomHour: Float) {
    /** True when this row holds nothing on screen at all — scrolled entirely past, or not yet reached. */
    val isEmpty: Boolean get() = bottomHour <= topHour

    /** Whether `[top, bottom]` (an hour-of-day range, possibly zero-length) has anything inside this window. */
    fun intersects(top: Float, bottom: Float): Boolean = !isEmpty && bottom >= topHour && top <= bottomHour

    companion object {
        /** The whole day: what a row falls back to before the viewport height is known, so nothing is ever culled blind. */
        val WholeDay = HourWindow(0f, 24f)

        /** A row entirely outside the viewport — the usual fate of the trailing row [rollingRowCount] composes. */
        val Empty = HourWindow(0f, 0f)
    }
}

/**
 * PRD §8 / ADR 0009: how far the grid may scroll before the composed [HourWindow] changes — one viewport
 * height of travel, clamped. Culling makes COMPOSITION a function of the scroll, which unquantized would
 * recompose all `DAY_COLUMNS × rowCount` columns on every scrolled pixel and cost more than it saves;
 * snapping the window outward to a quantum makes it a function of the scroll's QUANTIZED position instead,
 * so the columns recompose about once per screenful scrolled whatever the zoom. Same trick as the
 * display now-line's quantum in `App.kt`, and the reason culling is free while the calendar merely sits there.
 */
private const val CULL_QUANTUM_MIN_HOURS = 1f
private const val CULL_QUANTUM_MAX_HOURS = 6f
private const val CULL_QUANTUM_MAX_PX = 20_000f

/**
 * The hours of day-row [row] inside a [viewportPx]-tall viewport scrolled to [offsetPx], snapped OUTWARD to
 * a quantum (see [CULL_QUANTUM_MIN_HOURS]). Snapping outward is what makes culling invisible: the window
 * always covers at least what is on screen, so nothing can pop in late.
 *
 * Returns [HourWindow.WholeDay] before the viewport has been measured (cull nothing until we know what is
 * visible) and [HourWindow.Empty] for a row that lies entirely outside it.
 */
/**
 * The hours of day-row [row] on screen EXACTLY — [visibleHourWindow] without its quantum, so not for culling (a function
 * of every scrolled pixel). For what has to be placed against the view's very edge: the chips ([keptInView]).
 */
internal fun exactVisibleHourWindow(row: Int, offsetPx: Float, dayHeightPx: Float, viewportPx: Float): HourWindow {
    if (dayHeightPx <= 0f || viewportPx <= 0f) return HourWindow.WholeDay
    val hourPx = dayHeightPx / 24f
    val topHour = (offsetPx - row * dayHeightPx) / hourPx
    val bottomHour = topHour + viewportPx / hourPx
    if (bottomHour <= 0f || topHour >= 24f) return HourWindow.Empty
    return HourWindow(topHour.coerceIn(0f, 24f), bottomHour.coerceIn(0f, 24f))
}

/**
 * **A pile of chips is kept inside the view** (user rule 2026-10-15: *"if a chip is attached to a time that is in the
 * window of the calendar view, then it must be fully visible in the window. For example, if 10 reminders are attached
 * to a time very close to the bottom edge of the calendar but in the window of the timeline, then they must all
 * vertically stack."*). [placed] is a downward stacking sweep's answer (each chip [height] tall, pushed below the one
 * before it); from the bottom of the pile up, every chip whose own time ([natural]) is in the view — or that the one
 * under it was pulled up into — and that reaches past [bottom] is pulled up to end there, the ones above it with it.
 * A pile that fits is left exactly as it was; a chip whose time is below the view stays where it is, out of it.
 * Where the pile is taller than the view, its first chips go above the top: they are the earlier ones.
 */
internal fun <T> keptInView(
    placed: List<Pair<T, Dp>>,
    height: Dp,
    top: Dp,
    bottom: Dp,
    natural: (T) -> Dp,
): List<Pair<T, Dp>> {
    if (bottom <= top || placed.isEmpty()) return placed
    val ys = placed.map { it.second }.toMutableList()
    var limit = bottom
    var moved = false
    for (i in placed.indices.sortedBy { placed[it].second }.reversed()) {
        if (natural(placed[i].first) >= bottom) continue
        if (ys[i] + height > limit) {
            ys[i] = limit - height
            moved = true
        }
        limit = minOf(limit, ys[i])
    }
    return if (!moved) placed else placed.mapIndexed { i, (item, _) -> item to ys[i] }
}

internal fun visibleHourWindow(row: Int, offsetPx: Float, dayHeightPx: Float, viewportPx: Float): HourWindow {
    if (dayHeightPx <= 0f || viewportPx <= 0f) return HourWindow.WholeDay
    val hourPx = dayHeightPx / 24f
    val topHour = (offsetPx - row * dayHeightPx) / hourPx
    val bottomHour = topHour + viewportPx / hourPx
    if (bottomHour <= 0f || topHour >= 24f) return HourWindow.Empty
    // Never more than [CULL_QUANTUM_MAX_PX] tall: zoomed to seconds an hour is millions of pixels, and the window is
    // what a sliced row lays out ([DaySlice]).
    val quantum =
        (viewportPx / hourPx).coerceIn(minOf(CULL_QUANTUM_MIN_HOURS, CULL_QUANTUM_MAX_PX / hourPx), CULL_QUANTUM_MAX_HOURS)
    return HourWindow(
        topHour = (floor(topHour / quantum) * quantum).coerceIn(0f, 24f),
        bottomHour = (ceil(bottomHour / quantum) * quantum).coerceIn(0f, 24f),
    )
}

/**
 * User rule 2026-10-14 (*"I am sure that I can build a Python script that can show a rectangle with a caption saying
 * that this rectangle represents 1 second"*): **the part of its day a day row lays out** — from [originHour] to
 * [endHour] — and the hour everything in the row is placed from.
 *
 * A day row used to be laid out whole, midnight to midnight, and slid under the viewport: zooming in made the whole
 * day taller, and Compose cannot measure a node past ~262 143 px, so the zoom stopped at about 5 minutes on screen.
 * Past [SLICED_DAY_HEIGHT_PX] a row lays out only the hours around the viewport instead (its [HourWindow], one
 * viewport more on each side so an edge it cuts is never seen), and whatever that slice shows — an hour or a second —
 * only changes the scale inside it. [WholeDay] below that height, which is the row exactly as it was.
 */
internal data class DaySlice(val originHour: Float, val endHour: Float) {
    val lengthHours: Float get() = endHour - originHour
    val isWholeDay: Boolean get() = originHour == 0f && endHour == 24f

    companion object {
        val WholeDay = DaySlice(0f, 24f)
    }
}

/** The [DaySlice] a row with [window] on screen lays out, a day being [dayHeightPx] tall in a [viewportPx]-tall viewport. */
internal fun daySlice(window: HourWindow, dayHeightPx: Float, viewportPx: Float): DaySlice {
    if (dayHeightPx <= SLICED_DAY_HEIGHT_PX || viewportPx <= 0f || window == HourWindow.WholeDay) return DaySlice.WholeDay
    if (window.isEmpty) return DaySlice(0f, 0f)
    val margin = viewportPx / (dayHeightPx / 24f)
    return DaySlice((window.topHour - margin).coerceIn(0f, 24f), (window.bottomHour + margin).coerceIn(0f, 24f))
}

/**
 * This record placed from [slice]'s origin: its hours moved up by [DaySlice.originHour] and, for one that lasts, cut
 * to the slice — so no element is taller than the slice. A cut edge no longer follows the line (it is the slice's).
 * A zero-duration marker (a reminder tag, a ring) is only moved: it has no height, and its stacking sweeps read where
 * it really is.
 */
internal fun PlacedRecord.inSlice(slice: DaySlice): PlacedRecord {
    if (slice.isWholeDay) return this
    val origin = slice.originHour
    if (reminder || alarm) return copy(startHour = startHour - origin, endHour = endHour - origin)
    val start = (startHour - origin).coerceIn(0f, slice.lengthHours)
    val end = (endHour - origin).coerceIn(start, slice.lengthHours)
    return copy(
        startHour = start,
        endHour = end,
        startFollowsLine = startFollowsLine && start == startHour - origin,
        endFollowsLine = endFollowsLine && end == endHour - origin,
    )
}

/**
 * PRD §8 now-line lock: the vertical offset (px along the timeline) that puts the now-line at the MIDDLE of
 * a [viewportPx]-tall viewport, from [currentOffsetPx] — where the grid is scrolled to now. [dayFraction]
 * is how far into its day the now-line is drawn, so centring it wants `dayFraction * dayHeightPx -
 * viewportPx / 2` — plus any whole number of days, and WHICH whole number is the whole point.
 *
 * The lock is VERTICAL ONLY, and picking the occurrence NEAREST where the grid already is is what makes it
 * so. Every day-row is one [dayHeightPx] apart and each column is its neighbour phase-shifted by a day
 * ([rollingDayAt]), so the now-line has an occurrence every [dayHeightPx] down the timeline and they differ
 * only in which column carries the centred one: scrolling to a whole-day-distant one walks every date a
 * column to the left per day travelled. Counted from the ANCHOR (what this did first) a calendar showing
 * today in the fourth column scrolled three whole days to centre it, and turning the switch on dragged
 * today into the leftmost column. The nearest occurrence moves the timeline by less than half a day —
 * exactly the vertical scroll the centring is worth — and the columns keep the days they were showing.
 * Deliberately UNCLAMPED like [zoomAnchoredOffset]: a result outside the anchor day is the neighbouring
 * day, which [rollingDayShift] folds back into the anchor without moving a pixel. Pure, so the lock's
 * anchor math is unit-tested independently of Compose.
 */
internal fun nowLineCenterOffset(
    dayFraction: Float,
    dayHeightPx: Float,
    viewportPx: Float,
    currentOffsetPx: Float,
): Float {
    if (dayHeightPx <= 0f) return currentOffsetPx
    val centred = dayFraction * dayHeightPx - viewportPx / 2f
    return centred - ((centred - currentOffsetPx) / dayHeightPx).roundToInt() * dayHeightPx
}

/**
 * PRD §8 now-line lock: how many whole days the ANCHOR must move for the now-line occurrence the lock
 * centred to be one the grid actually draws — 0 whenever it already is, which is the normal case and is
 * what keeps the lock from rearranging the columns.
 *
 * At [offsetPx] the centred now-line sits on the day-row `row` counted from the anchor, so today is drawn
 * in column `daysFromAnchorToToday - row` ([rollingDayAt]: column c, row r draws `anchor + r + c`). When
 * that column is off the grid — the user scrolled to another week and then asked to be locked to now — the
 * anchor is walked until it is back in range, and this is the ONLY case where the lock may move the
 * calendar sideways: without it "lock to now" would faithfully hold a now-line that is nowhere on screen.
 * Shifting the anchor by `d` moves today's column by `-d`, so the shift is the overshoot itself. Pure, so
 * the lock's anchor math is unit-tested independently of Compose.
 */
internal fun nowLineCenterColumnShift(
    daysFromAnchorToToday: Int,
    dayFraction: Float,
    dayHeightPx: Float,
    viewportPx: Float,
    offsetPx: Float,
    columns: Int,
): Int {
    if (dayHeightPx <= 0f || columns <= 0) return 0
    val row = ((viewportPx / 2f + offsetPx) / dayHeightPx - dayFraction).roundToInt()
    val column = daysFromAnchorToToday - row
    return column - column.coerceIn(0, columns - 1)
}

/**
 * PRD §7 date pick: the zoom at which exactly one whole day fills a [viewportPx]-tall viewport, given the
 * day's height [dayHeightPxAtZoom1] at zoom 1f. Picking a day in the side menu's month rail resets the
 * calendar to that day at the top of the viewport at this zoom, so the user sees the whole day (and, with
 * the day columns beside it, the whole week) rather than whatever slice of it the scroll had landed on.
 * Clamped into the zoom bounds like any other zoom, and defensive about the pre-layout viewport of 0 px.
 * The week the columns show is the picked day's own ([weekAnchorDay]), not the six days after it.
 * Pure, so the fit is unit-tested independently of Compose.
 */
internal fun wholeDayZoom(viewportPx: Float, dayHeightPxAtZoom1: Float): Float =
    calendarSpanZoom(viewportPx, dayHeightPxAtZoom1, MINUTES_PER_DAY)

/**
 * PRD §8 zoom: the zoom at which exactly [spanMinutes] of timeline fill a [viewportPx]-tall viewport, given
 * the day's height [dayHeightPxAtZoom1] at zoom 1f. The whole-day fit above is this with a full day; the
 * calendar's opening fit ([OPENING_SPAN_MINUTES]) is this with an hour and a half. Clamped into the zoom
 * bounds like any other zoom, and defensive about the pre-layout viewport of 0 px.
 * Pure, so the fit is unit-tested independently of Compose.
 */
internal fun calendarSpanZoom(viewportPx: Float, dayHeightPxAtZoom1: Float, spanMinutes: Int): Float =
    if (viewportPx <= 0f || dayHeightPxAtZoom1 <= 0f || spanMinutes <= 0) 1f
    else (viewportPx / (dayHeightPxAtZoom1 * spanMinutes / MINUTES_PER_DAY))
        .coerceIn(MIN_CALENDAR_ZOOM, maxCalendarZoom(dayHeightPxAtZoom1))

private const val MINUTES_PER_DAY = 24 * 60

/** PRD §8: the span of timeline a freshly opened calendar is zoomed to show — an hour and a half. */
internal const val OPENING_SPAN_MINUTES = 90

/** Where a calendar's grid stands: the leftmost column's top day, the zoom, and how far into that day it is scrolled. */
internal data class CalendarView(val anchorDay: LocalDate, val zoom: Float, val offsetPx: Float)

/**
 * User rule 2026-10-14: **a calendar opened on a stretch of time** ([startMillis] to [endMillis]) shows exactly that
 * stretch — the calendar under an "unfocused notif" window, from its first notification to its last, the now-line
 * included: the first at the top of the viewport, the last at its bottom. No margin and no minimum (anomaly
 * 2026-10-14: *"the window is too large"* — the first version padded it by 5 % and never went under the ordinary
 * hour and a half, so two notifications seconds apart opened on 90 minutes).
 *
 * Week mode: each column is its own endless timeline ([rollingDayAt]), so the stretch runs down the column of the day
 * it starts on, in its week ([weekAnchorDay]). Day mode: the timeline wraps from column to column, so the stretch
 * fills them all ([columnCount] viewports), from the top of the leftmost. The zoom is clamped into its bounds like any
 * other: a stretch shorter than what the viewport shows at the zoom CEILING (under two seconds since the rows are
 * sliced, [DaySlice]; about 5 minutes before — anomaly 2026-10-14 again, a 6-second pair) is centred in it, the
 * closest the grid can come; one of days at the lowest zoom starts at the top and runs on below the viewport.
 */
internal fun calendarSpanView(
    startMillis: Long,
    endMillis: Long,
    timeZone: TimeZone,
    mode: CalendarDisplayMode,
    viewportPx: Float,
    columnCount: Int,
    dayHeightPxAtZoom1: Float,
): CalendarView {
    val dayMode = mode == CalendarDisplayMode.Day
    val room = if (dayMode) viewportPx * columnCount.coerceAtLeast(1) else viewportPx
    val span = (endMillis - startMillis).coerceAtLeast(0L)
    val ceiling = maxCalendarZoom(dayHeightPxAtZoom1)
    val zoom =
        if (room <= 0f || dayHeightPxAtZoom1 <= 0f) 1f
        else if (span == 0L) ceiling
        else (room / (dayHeightPxAtZoom1 * span / MILLIS_PER_DAY)).toFloat().coerceIn(MIN_CALENDAR_ZOOM, ceiling)
    // What the viewport shows at that zoom: more than the stretch only where the ceiling stopped the fit.
    val shown = if (room > 0f && dayHeightPxAtZoom1 > 0f) (room / (dayHeightPxAtZoom1 * zoom) * MILLIS_PER_DAY).toLong() else span
    val from = startMillis - ((shown - span) / 2).coerceAtLeast(0L)
    val start = Instant.fromEpochMilliseconds(from).toLocalDateTime(timeZone)
    return CalendarView(
        anchorDay = if (dayMode) start.date else weekAnchorDay(start.date),
        zoom = zoom,
        // To the millisecond: a stretch of seconds is the whole viewport, and a second is a sixth of it.
        offsetPx = (start.time.hourOfDayExact() / 24.0 * dayHeightPxAtZoom1 * zoom).toFloat(),
    )
}

private const val MILLIS_PER_DAY = 86_400_000.0

/**
 * PRD §7 date pick: the day that must sit in the LEFTMOST column so the picked [date] is shown with its
 * whole WEEK around it — the Monday of that week ([SchedulerDomain.weekStartDate], the one place the app
 * says which day a week starts on: the side menu's month rail and $t_goal$ read the same rule). The
 * columns are consecutive days ([rollingDayAt]), so anchoring on the picked day itself would put it at the
 * left edge and show the six days AFTER it: picking Friday would hide Monday-Thursday, which is not "go to
 * that week" but "start the timeline there". Pure, so the week fit is unit-tested independently of Compose.
 */
internal fun weekAnchorDay(date: LocalDate): LocalDate = SchedulerDomain.weekStartDate(date)

/**
 * PRD §8 infinite scroll: the day drawn in column [column] of day-row [row], anchored at [anchorDay] — the
 * day at the top of the viewport in the LEFTMOST column. Columns are consecutive days left→right, and each
 * column continues into its own next day below: under day d sits day d+1, and above it d-1. So the
 * calendar is one endless vertical timeline per column, each phase-shifted a day from its left neighbour,
 * and the day headers roll over as the timeline scrolls past midnight.
 */
internal fun rollingDayAt(anchorDay: LocalDate, row: Int, column: Int): LocalDate =
    anchorDay.plus(row + column, DateTimeUnit.DAY)

/**
 * PRD §8 zoom: a holder the calendar's keyboard shortcuts (in [CalendarElementGrid]) use to drive the
 * zoom whose mechanics live in [WeekView] (which owns the scroll state + viewport geometry needed to keep
 * the point under the cursor fixed). WeekView assigns the lambdas; the key handler invokes them.
 */
internal class CalendarZoomActions {
    var zoomIn: () -> Unit = {}
    var zoomOut: () -> Unit = {}
    var reset: () -> Unit = {}
}

/** PRD §8: how many day columns the grid shows side by side. Each is its own endless timeline. */
private const val DAY_COLUMNS = 7

/**
 * PRD §8: how the grid's columns follow one another (the configuration section's "Display" field).
 *
 * Every column is the SAME endless vertical timeline, read further along than its left neighbour; the mode is
 * only how much further ([columnStepPx]):
 *  - [Week] — one whole day, so the columns are consecutive days at the same time of day;
 *  - [Day] — one viewport height, so the timeline that reaches the bottom of a column resumes at the top of the
 *    column to its right, and the columns together are one unbroken stretch of time.
 */
enum class CalendarDisplayMode { Week, Day }

/** PRD §8 day mode: a column and its own time gutter need at least this much width, which sets how many fit. */
private val DAY_MODE_COLUMN_MIN_WIDTH = 200.dp

/**
 * PRD §8 day mode: how many columns a [viewportWidthPx]-wide grid is cut into — as many as fit at
 * [minColumnPx] each, between one and [DAY_COLUMNS]. Each carries its own time gutter (its hours differ from
 * its neighbours'), which is why it is fewer than the week's seven.
 */
internal fun dayModeColumnCount(viewportWidthPx: Float, minColumnPx: Float): Int =
    if (viewportWidthPx <= 0f || minColumnPx <= 0f) 1
    else floor(viewportWidthPx / minColumnPx).toInt().coerceIn(1, DAY_COLUMNS)

/**
 * PRD §8: how far along the timeline (px) each column is read past its left neighbour — a whole day in
 * [CalendarDisplayMode.Week], the viewport's height in [CalendarDisplayMode.Day] (a day until the viewport is
 * measured). The viewport's height does not change with the zoom, so in day mode a zoom scales the timeline
 * ON the columns and never moves where one column hands over to the next.
 */
internal fun columnStepPx(mode: CalendarDisplayMode, dayHeightPx: Float, viewportPx: Float): Float =
    if (mode == CalendarDisplayMode.Day && viewportPx > 0f) viewportPx else dayHeightPx

/**
 * PRD §8: how many whole days after the anchor day the day at the TOP of [column] is, for a grid scrolled
 * [offsetPx] into its anchor day. In week mode that is the column's index — said outright rather than
 * computed, so a rounding of `offset + column × day` can never draw a column a day off.
 */
internal fun columnDayShift(
    mode: CalendarDisplayMode,
    column: Int,
    offsetPx: Float,
    dayHeightPx: Float,
    viewportPx: Float,
): Int =
    if (mode == CalendarDisplayMode.Week) column
    else rollingDayShift(offsetPx + column * columnStepPx(mode, dayHeightPx, viewportPx), dayHeightPx)

/**
 * PRD §8: how far (px) [column] is scrolled into the day [dayShift] days after the anchor — the column's own
 * reading of `offsetPx`, which every placement inside it uses. [dayShift] is passed in, not recomputed, so a
 * layout-phase read places the rows against the very days the composition drew.
 */
internal fun columnOffsetPx(
    mode: CalendarDisplayMode,
    column: Int,
    dayShift: Int,
    offsetPx: Float,
    dayHeightPx: Float,
    viewportPx: Float,
): Float =
    if (mode == CalendarDisplayMode.Week) offsetPx
    else offsetPx + column * columnStepPx(mode, dayHeightPx, viewportPx) - dayShift * dayHeightPx

@Composable
private fun WeekView(
    selectedDate: LocalDate,
    today: LocalDate,
    nowMillis: Long,
    /**
     * **the exact clock**, read afresh on every frame the
     * now-line is placed on.
     *
     * [nowMillis] is the app's QUANTIZED display instant: every band, panel and projection on this calendar is
     * derived from it, so it may only move as often as those derivations can afford to be redone. The LINE is
     * not one of those derivations — it is one number — so it is sampled on the frame clock and read back in
     * the DRAW phase, which re-draws it every frame while recomposing nothing (see [rememberFrameNowMillis]).
     * Defaults to the quantized instant, which is what a caller with no clock to hand (a test, a preview) gets.
     */
    nowExactMillis: () -> Long = { nowMillis },
    records: List<CalendarRecord>,
    /**
     * PRD §8: each task's own colour — its place in the one colour space the tree partitions
     * ([org.example.project.scheduler.domain.TaskColorSpace]). A task panel is drawn in its task's colour
     * instead of the single `CalColors.event` blue; a task the tree gives no colour keeps that blue.
     */
    taskColors: Map<TaskId, Color>,
    /**
     * The SHEET reading of the same hues, for the surfaces this grid opens ON TOP of itself (the phone's
     * touch menu) — an ordinary light background, where the accent tint above would be far too heavy. See
     * [TaskTitleLabel]: which reading to use follows the surface, and it is the one thing a caller picks.
     */
    taskSheetColors: Map<TaskId, Color>,
    zoomActions: CalendarZoomActions,
    ctrlHeld: Boolean,
    onAddAt: (Long) -> Unit,
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit,
    onEditChoice: (CalendarEditChoice) -> Unit,
    /** PRD §8 "edit…" on two or more elements — see the top-level declaration. */
    onEditElementsAt: (millis: Long, hits: List<PlacedRecord>) -> Unit,
    onGoToTaskTree: (TaskId?, String) -> Unit,
    onToggleReminder: (PlacedRecord) -> Unit,
    onAdjustWeights: (WidthDrag) -> Unit,
    overlapArmed: Boolean,
    jumpNonce: Int,
    onVisibleDaysChanged: (LocalDate, Int) -> Unit,
    /**
     * PRD §8 / ADR 0009: **how many milliseconds the now-line takes to cross ONE PIXEL** at the zoom in force
     * — the display's own temporal resolution, reported up because the zoom is Compose-only state that lives
     * in here.
     *
     * It is what bounds how often the app re-derives whatever is pinned to the line (a pose the line drags in
     * mode 1, the panel growing behind it, a live band ending at it). Those follow the line affinely, so the
     * only reason to redraw one is that it has moved far enough to see: ~75 s per pixel at the default zoom,
     * ~0.6 s at the ceiling. Everything else waits for a boundary the rules named
     * ([SchedulerDomain.displayResampleDelayMillis]).
     */
    onNowLineResolutionChanged: (Long) -> Unit,
    /** PRD §8: hold the now-line at the middle of the viewport (see the lock block below). */
    lockNowLine: Boolean,
    /** Releases the lock: the user scrolled, or picked another date — either way, they looked elsewhere. */
    onLockNowLineChange: (Boolean) -> Unit,
    /**
     * PRD §8 "locked on task": the instant held at the middle of the view instead of the now-line — the same lock,
     * released the same ways ([onReleaseTaskLock]); null = not locked on a task.
     */
    lockTaskMillis: Long? = null,
    onReleaseTaskLock: () -> Unit = {},
    /** PRD §8: whether the columns are consecutive days or one timeline wrapping from column to column. */
    displayMode: CalendarDisplayMode = CalendarDisplayMode.Week,
    /** Drawn at the end of the month-label row — the window's own view menu. */
    headerTrailing: @Composable RowScope.() -> Unit = {},
    /**
     * User rule 2026-10-14, "Lock to notifications": the stretch of time (millis, start to end) the grid is HELD on,
     * whole ([calendarSpanView]) — its end carried on by the now-line once the line passes it, so the view grows as the
     * line moves. Null = not held (and, at the opening, the ordinary hour and a half around the line).
     */
    spanLock: Pair<Long, Long>? = null,
    /** Releases [spanLock]: the hand scrolled, zoomed or picked a date — it looked elsewhere. */
    onReleaseSpanLock: () -> Unit = {},
    /** Retracts the grid section (its title, the month, does what its arrow does); null where there is none. */
    onCollapse: (() -> Unit)? = null,
) {
    val tz = remember { TimeZone.currentSystemDefault() }
    // Follows the (possibly simulated) clock so the now-line moves as accelerated time advances.
    val now = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(tz).time
    // PRD §8 zoom: the row height scales with [zoom]; the gestures keep the point under the cursor fixed.
    var zoom by remember { mutableStateOf(1f) }
    val hourHeight = BASE_HOUR_HEIGHT * zoom
    val gutterWidth = 56.dp
    val density = LocalDensity.current
    val dayHeightPx = with(density) { (hourHeight * 24).toPx() }

    // PRD §8 infinite scroll: the grid is not a week of 24-hour columns any more but a CONTINUOUS timeline.
    // [anchorDay] is the day at the top of the viewport in the leftmost column and [offsetPx] how far into
    // that day we are scrolled; every scroll/zoom restores `0 <= offsetPx < dayHeightPx` by rolling whole
    // days into the anchor ([rollingDayShift]). That is the whole trick: there is no scroll range to hit,
    // so scrolling down past midnight simply rolls every column onto its own next day, forever, and up
    // onto the previous one. Column i draws [anchorDay] + i (see [rollingDayAt]).
    var anchorDay by remember { mutableStateOf(selectedDate) }
    var offsetPx by remember { mutableStateOf(0f) }
    // PRD §8 zoom-to-cursor: the pointer's Y within the scroll viewport (the focal point a zoom pivots
    // around) and the viewport height (the fallback focal — its centre — for keyboard zoom with no cursor).
    var focalYpx by remember { mutableStateOf<Float?>(null) }
    var viewportHpx by remember { mutableStateOf(0f) }
    // PRD §8 day mode: the grid's width (how many columns fit) and the pointer's X (which column a zoom's
    // focal point is in — each column reads the timeline one viewport height further than its neighbour).
    var viewportWpx by remember { mutableStateOf(0f) }
    var focalXpx by remember { mutableStateOf<Float?>(null) }
    val modeState = rememberUpdatedState(displayMode)
    val dayModeMinColumnPx = with(density) { DAY_MODE_COLUMN_MIN_WIDTH.toPx() }
    val columnCount =
        if (displayMode == CalendarDisplayMode.Day) dayModeColumnCount(viewportWpx, dayModeMinColumnPx) else DAY_COLUMNS
    val columnCountState = rememberUpdatedState(columnCount)
    // PRD §8: while a block is being dragged/resized, lock the grid's vertical scroll so it doesn't
    // compete with the block's own drag gesture.
    var scrollLocked by remember { mutableStateOf(false) }
    // PRD §8: the side a resize press is currently holding, if any — the shape says what "will be resized
    // OR is resized". The pointer leaves the few-dp grab strip within the first millimetre of the drag, so
    // the strip's own tile cannot keep showing it; only an ANCESTOR of every tile can, and only with
    // `overrideDescendants`. Nothing is added at rest (null → no modifier at all), so the tiles below keep
    // owning the shape while hovering and this never becomes a lid over them.
    var resizingEdge by remember { mutableStateOf<PanelResizeEdge?>(null) }
    // The gesture handlers below outlive the composition that created them (`pointerInput(Unit)`), so they
    // must never close over a plain per-composition value. State delegates and this holder are remembered
    // objects, so reading through them is always current; the day height is recomputed from [zoom].
    val densityState = rememberUpdatedState(density)

    fun dayHeightPxAt(z: Float): Float = with(densityState.value) { (BASE_HOUR_HEIGHT * z * 24).toPx() }

    // Restore the `0 <= offsetPx < dayHeight` invariant by rolling the whole days scrolled past into the
    // anchor day. Called after every offset change; [dayH] is the height in force AFTER the change.
    fun rebase(dayH: Float) {
        val roll = rollingDayShift(offsetPx, dayH)
        if (roll != 0) {
            anchorDay = anchorDay.plus(roll, DateTimeUnit.DAY)
            offsetPx -= roll * dayH
        }
    }

    // PRD §8 now-line lock: while the title bar's switch is on, the timeline is held with the now-line at
    // the middle of the viewport — so the plan around the present stays centred as the clock advances, and
    // a zoom pivots on the now-line instead of the cursor. The gesture handlers below outlive the
    // composition that created them (`pointerInput(Unit)` / the scrollable lambda), so they read the flag
    // and the release callback through [rememberUpdatedState] rather than closing over them.
    // Locked on the now-line or on a task: one lock, held on whichever instant it names.
    val lockNow = rememberUpdatedState(lockNowLine || lockTaskMillis != null)
    val releaseLock = rememberUpdatedState<(Boolean) -> Unit> { on ->
        onLockNowLineChange(on)
        if (!on) onReleaseTaskLock()
    }
    val lockTaskState = rememberUpdatedState(lockTaskMillis)
    // "Lock to notifications", read live by the same long-lived handlers: what the hand does releases it.
    val spanLockState = rememberUpdatedState(spanLock)
    val releaseSpanLock = rememberUpdatedState(onReleaseSpanLock)
    fun releaseSpanLockByHand() {
        if (spanLockState.value != null) releaseSpanLock.value()
    }
    // PRD §8 zoom vs. scroll: whether the last pointer event over the grid carried the zoom modifier
    // (Ctrl/Cmd on the event itself, or the focus-tracked key state). The gesture handler below decides a
    // wheel turn is a ZOOM on exactly this, and the scroller consults the SAME decision — so one notch can
    // never be read as both a zoom AND a scroll, which is what silently switched the now-line lock off.
    val zoomModifierHeld = remember { mutableStateOf(false) }
    // How far into today the now-line sits, as a fraction of the day. Read to the SECOND, because that is
    // exactly where DayColumn's current-time indicator is drawn ([hourOfDay]) and the lock must centre on the
    // line the user can see: at the zoom a 20-second break needs, a minute is hundreds of pixels, so a
    // minute-resolution fraction would park the line most of a screen away from it.
    // Below the second since the zoom reaches seconds (user rule 2026-10-14): a second can be a third of the viewport.
    val nowFraction = (now.hourOfDayExact() / 24.0).toFloat()
    val nowFractionState = rememberUpdatedState(nowFraction)
    val todayState = rememberUpdatedState(today)
    // ADR 0009: where the line is for the LOCK — the reading of the rules until the grid's own line clock
    // exists (further down), then that clock stepped to the pixel, so a locked grid keeps the line centred as
    // it moves rather than only when the rules are read again.
    val lockLineMillis = remember { mutableStateOf<() -> Long?>({ null }) }
    // The line's instant the last centring put on the middle of the view (null while locked on a task). The grid is
    // re-centred once per pixel of the line's travel, from an effect that runs a frame late, while the line itself
    // glides on the frame clock — so the view jittered against the line it is locked on. The grid is translated, in
    // the draw phase, by how far the line has travelled since this instant ([lockDriftPx]): the line stays exactly
    // in the middle and the timeline glides under it.
    val lockCentredAtMillis = remember { mutableStateOf<Long?>(null) }
    fun lockLineTime() = lockLineMillis.value()?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(tz) }

    // Scroll so the now-line lands on the middle of the viewport — VERTICALLY, and only vertically: the
    // occurrence nearest where the grid already is ([nowLineCenterOffset]), so the timeline moves less than
    // half a day and every column keeps the date it was showing, then the ordinary rebase (which moves no
    // pixel — it only re-indexes rows into the anchor). The anchor is walked on top of that in the one case
    // it must be: when the centred now-line belongs to no drawn column, i.e. the user was looking at
    // another week and asked to be taken back to now. [dayH] is the day height in force AFTER whatever
    // change prompted the re-centring.
    fun centerOnNowLine(dayH: Float) {
        if (dayH <= 0f || viewportHpx <= 0f) return
        lockCentredAtMillis.value = if (lockTaskState.value == null) lockLineMillis.value() else null
        val lineTime = lockTaskState.value?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(tz) } ?: lockLineTime()
        val dayFraction = lineTime?.time?.hourOfDayExact()?.div(24.0)?.toFloat() ?: nowFractionState.value
        val lineDay = lineTime?.date ?: todayState.value
        // PRD §8 day mode: the columns are one timeline, so the line has ONE place — the middle of the
        // LEFTMOST column — and there is no occurrence to choose between.
        if (modeState.value == CalendarDisplayMode.Day) {
            anchorDay = lineDay
            offsetPx = dayFraction * dayH - viewportHpx / 2f
            rebase(dayH)
            return
        }
        offsetPx = nowLineCenterOffset(
            dayFraction = dayFraction,
            dayHeightPx = dayH,
            viewportPx = viewportHpx,
            currentOffsetPx = offsetPx,
        )
        rebase(dayH)
        val shift = nowLineCenterColumnShift(
            daysFromAnchorToToday = anchorDay.daysUntil(lineDay),
            dayFraction = dayFraction,
            dayHeightPx = dayH,
            viewportPx = viewportHpx,
            offsetPx = offsetPx,
            columns = DAY_COLUMNS,
        )
        if (shift != 0) anchorDay = anchorDay.plus(shift, DateTimeUnit.DAY)
    }

    // PRD §8 zoom-to-cursor: scale the timeline and re-pin the time under [focal]. A pinch's centroid also
    // travels between events (two-finger pan): [focalAfter] is where the anchored time must land, so the
    // content follows the fingers; keyboard/wheel zooms leave it at [focal]. Unlike the old bounded scroll
    // state this needs no mutex and no wait for the scroll range to grow — the offset is a plain number
    // with no upper bound, so a burst of zoom steps composes exactly, one synchronous update each.
    fun applyZoom(factor: Float, focal: Float, focalAfter: Float = focal) {
        // A zoom is the hand's (the lock below fits by assigning, never through here): the stretch is let go.
        releaseSpanLockByHand()
        val next = (zoom * factor).coerceIn(MIN_CALENDAR_ZOOM, maxCalendarZoom(dayHeightPxAt(1f)))
        if (next == zoom && focal == focalAfter) return
        val f = next / zoom
        zoom = next
        val dayH = dayHeightPxAt(next)
        // PRD §8 now-line lock: the zoom is anchored on the NOW-LINE, not on the cursor — so re-centre
        // rather than re-pinning whatever happened to be under [focal]. A pinch's pan component
        // ([focalAfter]) is dropped for the same reason: while locked, the middle of the view is the
        // now-line and nothing else may move it.
        if (lockNow.value && viewportHpx > 0f) {
            // Scale around the middle of the view FIRST — the now-line is what sits there, so this is the
            // zoom's own pivot — and only then re-centre. Snapping from the un-scaled offset would measure
            // "nearest occurrence" in the old day height and could snap the timeline to the occurrence a
            // day away, which is the sideways walk [nowLineCenterOffset] exists to avoid.
            offsetPx = zoomAnchoredOffset(offsetPx, viewportHpx / 2f, f)
            centerOnNowLine(dayH)
            return
        }
        // PRD §8 day mode: the column under the pointer reads the timeline that many viewport heights further
        // on, so that is how far down the timeline the focal point really is. The step does not scale with the
        // zoom — the columns stay where they are and the timeline zooms on them.
        val focalColumn =
            if (modeState.value == CalendarDisplayMode.Day && viewportWpx > 0f) {
                val columns = columnCountState.value
                focalXpx?.let { (it / (viewportWpx / columns)).toInt().coerceIn(0, columns - 1) } ?: 0
            } else {
                0
            }
        offsetPx = zoomAnchoredOffset(offsetPx, focal + focalColumn * viewportHpx, f) + (focal - focalAfter)
        rebase(dayH)
    }

    // The scroll itself: an unbounded offset instead of a clamped ScrollState. Mirrors `verticalScroll`'s
    // sign convention (same `reverseDirection`), so wheel, drag and fling behave exactly as before.
    val scrollableState = rememberScrollableState { delta ->
        // PRD §8 zoom vs. scroll: with the zoom modifier held a wheel turn is a ZOOM, never a scroll. The
        // gesture handler above consumes those events, but a notch it declined (a burst whose vertical
        // delta cancelled out, a device that reports the modifier on only part of the burst) would
        // otherwise arrive here as an ordinary scroll — moving the grid and, worse, reading as "take me
        // elsewhere" and switching the now-line lock off, after which every further zoom pivots on the
        // cursor. Returning 0 consumes nothing: the zoom already had its say.
        if (zoomModifierHeld.value) return@rememberScrollableState 0f
        // PRD §8 now-line lock: a scroll — wheel, drag or fling — is the user taking the view somewhere
        // else, so it switches the lock off rather than being fought by it on the next tick.
        if (delta != 0f && lockNow.value) releaseLock.value(false)
        if (delta != 0f) releaseSpanLockByHand()
        offsetPx += delta
        rebase(dayHeightPxAt(zoom))
        delta
    }
    val reverseScroll =
        ScrollableDefaults.reverseDirection(LocalLayoutDirection.current, Orientation.Vertical, false)

    // Register the keyboard shortcuts (driven from CalendarElementGrid). They pivot around the cursor if
    // it is over the grid, else the viewport centre.
    zoomActions.zoomIn = { applyZoom(CALENDAR_ZOOM_STEP, focalYpx ?: viewportHpx / 2f) }
    zoomActions.zoomOut = { applyZoom(1f / CALENDAR_ZOOM_STEP, focalYpx ?: viewportHpx / 2f) }
    zoomActions.reset = { applyZoom(1f / zoom, focalYpx ?: viewportHpx / 2f) }
    val ctrl = rememberUpdatedState(ctrlHeld)

    // PRD §8 (Google-Calendar style): open scrolled to the current time so today's "task to do now"
    // block (which starts at the present hour) is visible without manual scrolling. Show one hour of
    // lead context above it.
    LaunchedEffect(Unit) {
        offsetPx = (with(densityState.value) { BASE_HOUR_HEIGHT.toPx() } * (now.hour - 1)).coerceAtLeast(0f)
    }

    // PRD §8: a calendar that has just been opened always shows the same slice — [OPENING_SPAN_MINUTES] of
    // timeline, around the now-line the lock (on by default) holds at the middle of the view. The fit needs
    // the MEASURED viewport, which the first composition does not have yet, so it is applied on the first
    // layout that reports one — and only then: after that the zoom is whatever the user made it.
    var openingZoomApplied by remember { mutableStateOf(false) }
    LaunchedEffect(viewportHpx) {
        if (openingZoomApplied || viewportHpx <= 0f) return@LaunchedEffect
        openingZoomApplied = true
        // A calendar held on a stretch is fitted by that lock (below), not by the ordinary opening.
        if (spanLock != null) return@LaunchedEffect
        val target = calendarSpanZoom(viewportHpx, dayHeightPxAt(1f), OPENING_SPAN_MINUTES)
        // Through [applyZoom] rather than assigning [zoom], so the offset is re-anchored and rebased (and,
        // while locked, re-centred on the now-line) exactly as any other zoom is.
        applyZoom(target / zoom, viewportHpx / 2f)
    }
    // PRD §7: picking a date in the lateral month calendar RESETS the view onto that day's WHOLE WEEK —
    // the week's Monday becomes the leftmost column's day ([weekAnchorDay]), scrolled to its midnight and
    // zoomed so exactly one whole day fills the viewport. So the pick always lands on the same, legible
    // view (the picked day's week of columns, each showing its whole day) however deep into a zoom or how
    // far into a day's middle the endless scroll had wandered; an earlier behaviour kept the zoom and the
    // time of day, which meant "go to the 12th" could show four hours of it, and anchoring on the picked
    // day itself put it at the LEFT EDGE — showing the six days after it instead of the week around it.
    // Keyed on [jumpNonce] as well as the date because the scroll can carry the grid AWAY
    // from [selectedDate] (that is what endless scrolling is), so picking the day already selected — "take
    // me back to today" — is a real jump with nothing changed to key on. The nonce is the pick itself.
    // The effect also runs once when the window opens, which is not a pick: that run must neither fight the
    // opening fit nor switch the default-on lock straight back off.
    var firstJumpRun by remember { mutableStateOf(true) }
    LaunchedEffect(jumpNonce, selectedDate) {
        val dayMode = modeState.value == CalendarDisplayMode.Day
        // Day mode shows the picked day itself, from its midnight, spread over the columns.
        anchorDay = if (dayMode) selectedDate else weekAnchorDay(selectedDate)
        if (firstJumpRun) {
            firstJumpRun = false
            return@LaunchedEffect
        }
        // Before the first layout the viewport height is unknown, so there is no whole-day fit to compute:
        // leave the zoom and the offset to the initial "open at the current hour" effect above. Only a real
        // pick (which can only happen once the calendar is on screen and measured) resets the view.
        if (viewportHpx > 0f) {
            zoom =
                if (dayMode) calendarSpanZoom(viewportHpx * columnCountState.value, dayHeightPxAt(1f), MINUTES_PER_DAY)
                else wholeDayZoom(viewportHpx, dayHeightPxAt(1f))
            offsetPx = 0f
        }
        // PRD §8 now-line lock: a date pick is the same intent as a scroll — "take me elsewhere" — so it
        // releases the lock, which would otherwise pull the grid straight back off that day on the next tick.
        if (lockNow.value) releaseLock.value(false)
        releaseSpanLockByHand()
    }

    // PRD §8 now-line lock: re-apply the centring whenever anything it is a function of moves — the clock,
    // the zoom, the viewport height — and once when the switch is turned on. It is an effect rather than a
    // layout-phase read of a derived offset because centring can roll the ANCHOR DAY over (at either end of
    // the day the middle of the view belongs to the neighbouring one), which is a composition-level change.
    // Cost follows the screen, not the history (docs/invariants/display-hot-path.md): it is a handful of arithmetic per
    // observed now-line, and the observed now-line is already quantized upstream.
    LaunchedEffect(lockNowLine, lockTaskMillis, nowMillis, zoom, viewportHpx, displayMode) {
        if (lockNowLine || lockTaskMillis != null) centerOnNowLine(dayHeightPxAt(zoom))
    }

    // PRD §8: which day each column's top row draws, as days past the anchor ([columnDayShift]). The column
    // index in week mode; in day mode it follows the scroll, and changes only when a column's top crosses a
    // midnight — so the columns recompose then and not per scrolled pixel.
    val columnShifts by remember {
        derivedStateOf {
            val dayPx = dayHeightPxAt(zoom)
            List(columnCountState.value) { column ->
                columnDayShift(modeState.value, column, offsetPx, dayPx, viewportHpx)
            }
        }
    }
    // The column's own reading of [offsetPx], for the layout and draw phases; [dayShift] is the composed one.
    fun columnOffset(column: Int, dayShift: Int): Float =
        columnOffsetPx(modeState.value, column, dayShift, offsetPx, dayHeightPxAt(zoom), viewportHpx)

    // How many day-rows cover the viewport, and therefore which days are on screen: from the anchor day to
    // the last column's top day, and one day further down per row.
    val rowCount = rollingRowCount(viewportHpx, dayHeightPx)
    val visibleDayCount = rowCount + (columnShifts.maxOrNull() ?: 0)
    // PRD §9: the schedule horizon and every display projection follow what is actually on screen, so the
    // span the scroll has landed on is reported up rather than derived from a "focused week" that no
    // longer exists.
    LaunchedEffect(anchorDay, visibleDayCount) { onVisibleDaysChanged(anchorDay, visibleDayCount) }
    // ADR 0009: the zoom is what decides how finely anything pinned to the now-line has to be re-derived,
    // and it changes only when the user zooms — an event, never a tick. A whole hour is [hourHeight] tall, so
    // one pixel of it is that many milliseconds.
    val nowLineMillisPerPixel =
        with(density) { (3_600_000.0 / hourHeight.toPx().toDouble()).toLong().coerceAtLeast(1L) }
    LaunchedEffect(nowLineMillisPerPixel) { onNowLineResolutionChanged(nowLineMillisPerPixel) }

    // ADR 0009 hot path: place the records for the whole visible span ONCE, keyed by day, instead of having
    // each of the `DAY_COLUMNS x rowCount` columns scan every record in the account to find its own day's.
    val recordsPerDay = remember(records, anchorDay, visibleDayCount, tz) {
        recordsByDay(records, anchorDay, visibleDayCount, tz)
    }
    // User rule 2026-10-07: held and released look the same. While a day column holds a block, what is DRAWN is the
    // calendar its release would leave ([LocalHeldCalendarRecords]) — a second, unreachable column per day, under the
    // one that holds the press, which stays with the records at rest and is not seen.
    val heldRecords = LocalHeldCalendarRecords.current
    val heldRecordsPerDay = remember(heldRecords, anchorDay, visibleDayCount, tz) {
        heldRecords?.let { recordsByDay(it, anchorDay, visibleDayCount, tz) }
    }
    val heldShown = rememberUpdatedState(heldRecordsPerDay != null)
    // What the drawn-only columns tell goes nowhere: they hold nothing and lend nothing.
    val drawnOnlyDrag = remember { CalendarElementDrag() }

    // PRD §8 / ADR 0009 hot path: which hours of each day-row are on screen, so the columns below can cull
    // everything else out of the UI tree entirely (see [HourWindow]). Read through a derivedStateOf -- and
    // read INSIDE the gutter/column content lambdas below rather than here — so crossing a quantum
    // recomposes those lambdas only, and a scroll within one recomposes nothing at all: the day-rows are
    // still placed by the layout-phase `offset { ... }` read of [offsetPx], exactly as before.
    // One list per COLUMN: in day mode each column is scrolled to a different place (in week mode they are
    // all the same list).
    val hourWindows = remember {
        derivedStateOf {
            val dayPx = dayHeightPxAt(zoom)
            val rows = rollingRowCount(viewportHpx, dayPx)
            List(columnCountState.value) { column ->
                val shift = columnDayShift(modeState.value, column, offsetPx, dayPx, viewportHpx)
                val scrolled = columnOffsetPx(modeState.value, column, shift, offsetPx, dayPx, viewportHpx)
                List(rows) { row -> visibleHourWindow(row, scrolled, dayPx, viewportHpx) }
            }
        }
    }
    // …and EXACTLY, for what is placed against the view's edge (the chips, [keptInView]). A function of every scrolled
    // pixel, so only ever read inside a `derivedStateOf` whose answer moves far less often.
    fun exactHoursOf(column: Int, row: Int): HourWindow {
        val dayPx = dayHeightPxAt(zoom)
        val shift = columnDayShift(modeState.value, column, offsetPx, dayPx, viewportHpx)
        val scrolled = columnOffsetPx(modeState.value, column, shift, offsetPx, dayPx, viewportHpx)
        return exactVisibleHourWindow(row, scrolled, dayPx, viewportHpx)
    }

    // ADR 0009 § *Everything that follows the line moves continuously*: the EXACT clock, sampled on the frame
    // clock ([rememberFrameNowMillis]) for as long as something on screen moves with it — the now-line on
    // today's column, or any block, band or period whose edge follows the line ([PlacedRecord.followsLine]).
    // Asked of the same quantized cull windows every column culls by, so a grid scrolled away from the present
    // asks for no frames at all.
    val sampleNowState = rememberUpdatedState(nowMillis)
    val recordsPerDayState = rememberUpdatedState(recordsPerDay)
    val framesWanted by remember {
        derivedStateOf {
            val columnWindows = hourWindows.value
            val shifts = columnShifts
            // Where the line IS — its own clock, not the reading of the rules, which at the zoom ceiling lags it by
            // many screens ([rememberFrameNowMillis]).
            val line = Instant.fromEpochMilliseconds(lockLineMillis.value() ?: sampleNowState.value).toLocalDateTime(tz)
            val lineHour = line.time.hourOfDay()
            columnWindows.indices.any { column ->
                val windows = columnWindows[column]
                windows.indices.any { row ->
                    val window = windows[row]
                    val day = rollingDayAt(anchorDay, row, shifts.getOrElse(column) { column })
                    val lineHere =
                        day == line.date && window.intersects(lineHour, lineHour)
                    lineHere ||
                        recordsPerDayState.value[day].orEmpty().any {
                            it.followsLine && window.intersects(it.startHour, it.endHour)
                        }
                }
            }
        }
    }
    val frameNowMillis = rememberFrameNowMillis(
        nowMillis, nowExactMillis, sampling = framesWanted, nowLineMillisPerPixel, seen = { hourWindows.value },
    )
    // ...and the instant the COMPOSITION reads the line at: the same clock, stepped once per pixel of travel at
    // the zoom in force ([lineCompositionMillis]). What a pointer, a hover tile or a label's fit reads cannot
    // tell two positions under a pixel apart; what is DRAWN gets the rest of the pixel in the layout phase.
    val millisPerPixelState = rememberUpdatedState(nowLineMillisPerPixel)
    val compositionNowMillis = remember {
        derivedStateOf {
            lineCompositionMillis(sampleNowState.value, frameNowMillis.value, millisPerPixelState.value)
        }
    }
    // PRD §8 now-line lock, on the same clock: re-centred once per pixel the line travels, from an effect
    // rather than a composition read, so the grid itself never recomposes for it.
    SideEffect { lockLineMillis.value = { compositionNowMillis.value } }
    // ...and the rest of the way in the DRAW phase ([lockCentredAtMillis]): minus the line's travel since the last
    // centring, so the line drawn at [frameNowMillis] sits exactly in the middle on every frame.
    fun lockDriftPx(): Float {
        val centredAt = lockCentredAtMillis.value ?: return 0f
        if (!lockNow.value || lockTaskState.value != null) return 0f
        return (-(frameNowMillis.value - centredAt) * dayHeightPxAt(zoom).toDouble() / 86_400_000.0).toFloat()
    }
    // User rule 2026-10-14, "Lock to notifications": the view holds the stretch whole, from its start to its end or the
    // line, whichever is later — *"the $now line$ is moving forward, so the window is supposed to get larger"*. Fitted
    // again each time the line has travelled a pixel ([compositionNowMillis]: the step that would put it below the
    // view), from an effect like the now-line lock, never per frame for nothing: the step grows with the stretch, so a
    // stretch of an hour re-fits every few seconds. Assigned, not zoomed through [applyZoom], which is the hand's.
    LaunchedEffect(spanLock, viewportHpx, displayMode, columnCount) {
        val (start, end) = spanLock ?: return@LaunchedEffect
        if (viewportHpx <= 0f) return@LaunchedEffect
        snapshotFlow { compositionNowMillis.value }.collect { line ->
            val view =
                calendarSpanView(start, maxOf(end, line), tz, modeState.value, viewportHpx, columnCountState.value, dayHeightPxAt(1f))
            zoom = view.zoom
            anchorDay = view.anchorDay
            offsetPx = view.offsetPx
            rebase(dayHeightPxAt(zoom))
        }
    }
    LaunchedEffect(lockNowLine) {
        if (!lockNowLine) return@LaunchedEffect
        snapshotFlow { compositionNowMillis.value }.collect {
            if (lockNow.value) centerOnNowLine(dayHeightPxAt(zoom))
        }
    }

    // PRD §8 "there must not be overlaps" (default mode): every block on the calendar (records,
    // scheduled, manual) as (key, range), so a resized block stops at ALL of them live. Reminder tags
    // (zero-duration, §14), alarm rings (zero-duration, §18) and screen-break markers (§15) are not blocks
    // and are excluded.
    val allBlocks =
        records.filterNot {
            it.reminder || it.screenBreak || it.alarm || it.sleep || it.inactivity || it.layer != null
        }.map { calendarBlockKey(it) to it.range }

    // PRD §8 hover title: the block/screen-break under the cursor, reported up from each element so a single
    // non-interactive overlay (below) draws the bubble. [viewportCoords] anchors the bubble in viewport
    // (non-scrolling) space; [hoverScope] is threaded down to every hoverable element.
    var titleHover by remember { mutableStateOf<CalendarTitleHover?>(null) }
    var viewportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val bubbleHover = rememberMenuHoverTracker(parent = LocalMenuHover.current) { titleHover = null }
    val hoverScope = remember(bubbleHover) {
        CalendarTitleHoverScope(
            viewportCoords = { viewportCoords },
            currentOwner = { titleHover?.ownerId },
            onHover = { titleHover = it },
            hover = bubbleHover,
        )
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = monthLabel(anchorDay),
                style = MaterialTheme.typography.titleMedium,
                // User rule 2026-10-14: the section's title retracts it, as its arrow does.
                modifier = onCollapse?.let { Modifier.togglesSection(it) } ?: Modifier,
            )
            if (overlapArmed) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Overlap mode (O)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CalColors.accent,
                )
            }
            Spacer(Modifier.weight(1f))
            headerTrailing()
        }

        // Day-of-week + date headers, aligned over their columns. They name each column's day at the TOP of
        // the viewport, so they roll forward one day at a time as the grid scrolls past midnight.
        val dayMode = displayMode == CalendarDisplayMode.Day
        Row(Modifier.fillMaxWidth()) {
            if (!dayMode) Spacer(Modifier.width(gutterWidth))
            repeat(columnCount) { column ->
                // Day mode: every column has its own gutter, so its header sits past one too.
                if (dayMode) Spacer(Modifier.width(gutterWidth))
                val day = rollingDayAt(anchorDay, row = 0, column = columnShifts.getOrElse(column) { column })
                DayHeader(
                    weekday = WEEKDAY_SHORT[day.dayOfWeek.isoDayNumber - 1],
                    dayOfMonth = day.dayOfMonth,
                    isToday = day == today,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // The viewport box wraps the scrolling grid and the hover-bubble overlay. The overlay is a sibling
        // of (and drawn above) the scroll content, so the bubble floats over every column without being
        // clipped or occluded by a neighbouring column, and it does not scroll with the grid.
        Box(Modifier.fillMaxSize().onGloballyPositioned { viewportCoords = it }) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .onSizeChanged {
                    viewportHpx = it.height.toFloat()
                    viewportWpx = it.width.toFloat()
                }
                // PRD §8 zoom-to-cursor: track the cursor's Y in the viewport, and on Ctrl+scroll zoom
                // toward it (consumed at the Initial pass so the grid doesn't also scroll). A plain wheel
                // turn isn't consumed, so it falls through to the scrollable below. Ctrl is read from the
                // scroll event's own keyboard modifiers (not the focus-tracked [ctrl]) so zoom works whenever
                // the cursor is over the calendar — even if it doesn't hold keyboard focus. Pointer hit-testing
                // means a panel drawn over the calendar receives the wheel instead, so it correctly "doesn't count".
                .pointerInput(Unit) {
                    // PRD §8 double-tap-and-drag zoom (touch): a quick tap followed by a held press that
                    // drags vertically zooms around the tap point (drag down = in, up = out). A second tap
                    // RELEASED without dragging is left unconsumed — the day column reads it as the
                    // "double click and release" contextual-menu gesture.
                    var tapUpAtMs = 0L
                    var tapPos = Offset.Zero
                    var pressAtMs = 0L
                    var pressPos = Offset.Zero
                    var pressMoved = false
                    var secondPress = false
                    var dtZooming = false
                    var lastY = 0f
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.firstOrNull()?.let {
                                focalYpx = it.position.y
                                focalXpx = it.position.x
                            }
                            val touch = event.changes.singleOrNull()?.takeIf { it.type == PointerType.Touch }
                            when {
                                touch == null -> {
                                    // Multi-finger (pinch) or non-touch input: abandon the tap sequence.
                                    if (event.changes.count { it.pressed } >= 2) {
                                        secondPress = false; dtZooming = false; tapUpAtMs = 0L
                                    }
                                }
                                event.type == PointerEventType.Press -> {
                                    pressAtMs = touch.uptimeMillis
                                    pressPos = touch.position
                                    pressMoved = false
                                    lastY = touch.position.y
                                    secondPress =
                                        touch.uptimeMillis - tapUpAtMs <= viewConfiguration.doubleTapTimeoutMillis &&
                                        (touch.position - tapPos).getDistance() <= viewConfiguration.touchSlop * 4
                                    dtZooming = false
                                }
                                event.type == PointerEventType.Move -> {
                                    if ((touch.position - pressPos).getDistance() > viewConfiguration.touchSlop) {
                                        pressMoved = true
                                        if (secondPress) dtZooming = true
                                    }
                                    if (dtZooming) {
                                        val dy = touch.position.y - lastY
                                        if (dy != 0f) {
                                            // Exponential so equal drags give equal zoom ratios; anchored
                                            // at the first tap's point.
                                            applyZoom(exp(dy / 200f), pressPos.y)
                                        }
                                        touch.consume()
                                    }
                                    lastY = touch.position.y
                                }
                                event.type == PointerEventType.Release -> {
                                    if (dtZooming) {
                                        touch.consume()
                                        tapUpAtMs = 0L
                                    } else if (!pressMoved &&
                                        touch.uptimeMillis - pressAtMs <= viewConfiguration.longPressTimeoutMillis
                                    ) {
                                        // A clean tap: remember it as the (possible) first of a pair; a
                                        // second tap-release is the day column's contextual-menu gesture.
                                        tapUpAtMs = touch.uptimeMillis
                                        tapPos = touch.position
                                    } else {
                                        tapUpAtMs = 0L
                                    }
                                    secondPress = false
                                    dtZooming = false
                                }
                            }
                            val zoomModifier = event.keyboardModifiers.pointerCtrlPressed ||
                                event.keyboardModifiers.pointerMetaPressed || ctrl.value
                            // Publish the decision for the scroller below, which must not read the same
                            // notch as a scroll (see [scrollableState]).
                            zoomModifierHeld.value = zoomModifier
                            if (event.type == PointerEventType.Scroll && zoomModifier) {
                                // The whole burst's vertical delta, not just the first change's: a device
                                // that splits a notch across changes would otherwise report 0 and leak the
                                // event to the scroller.
                                val dy = event.changes.fold(0f) { sum, change -> sum + change.scrollDelta.y }
                                if (dy != 0f) {
                                    val focal = event.changes.firstOrNull()?.position?.y ?: (viewportHpx / 2f)
                                    applyZoom(if (dy < 0f) CALENDAR_ZOOM_STEP else 1f / CALENDAR_ZOOM_STEP, focal)
                                }
                                // Consumed whatever it carried: with the modifier held this event is a zoom
                                // and must never reach the scroller, even when it moved the zoom by nothing.
                                event.changes.forEach { it.consume() }
                            }
                            // PRD §8 pinch-to-zoom (touch — the only zoom input on Android): with two+
                            // fingers down, zoom by the pinch ratio anchored at the fingers' centroid,
                            // following the centroid's travel (two-finger pan). Consumed at Initial so the
                            // grid's vertical scroll and the blocks' drag handles don't fight the pinch.
                            if (event.type == PointerEventType.Move && event.changes.count { it.pressed } >= 2) {
                                val pinch = event.calculateZoom()
                                val oldFocal = event.calculateCentroid(useCurrent = false).y
                                val newFocal = event.calculateCentroid(useCurrent = true).y
                                if (oldFocal.isFinite() && newFocal.isFinite() &&
                                    (pinch != 1f || newFocal != oldFocal)
                                ) {
                                    applyZoom(pinch, oldFocal, newFocal)
                                }
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
                .scrollable(
                    state = scrollableState,
                    orientation = Orientation.Vertical,
                    enabled = !scrollLocked,
                    reverseDirection = reverseScroll,
                )
                .then(
                    resizingEdge?.let {
                        Modifier.pointerHoverIcon(panelResizePointerIcon(it), overrideDescendants = true)
                    } ?: Modifier,
                ),
        ) {
            // Each day-row is positioned by a LAYOUT-phase read of [offsetPx] (`offset { … }`), never a
            // composition-phase one: scrolling then only re-lays-out, and the DAY_COLUMNS × [rowCount]
            // columns are recomposed once per day boundary crossed instead of once per scrolled pixel.
            Row(Modifier.fillMaxSize().graphicsLayer { translationY = lockDriftPx() }) {
                // Time gutter: hour labels, plus sub-hour minute labels (":30", ":15", …) once zoomed in.
                // Repeated per day-row. In week mode every column crosses midnight at the same height, so one
                // gutter serves them all; in day mode each column reads different hours and has its own.
                val gutter: @Composable (Int) -> Unit = { gutterColumn ->
                Box(Modifier.width(gutterWidth).fillMaxHeight()) {
                    val gutterShift = columnShifts.getOrElse(gutterColumn) { gutterColumn }
                    repeat(rowCount) { row ->
                        // PRD §8 / ADR 0009: cull the labels to the hours on screen. Zoomed in, a
                        // 24-hour gutter is hundreds of Text nodes per row and nearly all of them are
                        // scrolled out of view.
                        val window =
                            hourWindows.value.getOrNull(gutterColumn)?.getOrNull(row) ?: HourWindow.WholeDay
                        // The part of the day this row lays out ([DaySlice]): the whole day, or zoomed past
                        // [SLICED_DAY_HEIGHT_PX] the hours around the viewport — the same slice as its columns'.
                        val slice = daySlice(window, dayHeightPx, viewportHpx)
                        val rowModifier =
                            Modifier
                                .fillMaxWidth()
                                // A day row is `dayHeightPx` tall by construction — that is what the
                                // placement below assumes — but the scroll viewport hands down its own
                                // (bounded) height. [Modifier.height] alone ENFORCES those incoming
                                // constraints and would clamp the row to the viewport; [Modifier.requiredHeight]
                                // ignores them but then CENTERS the overflow in the clamped slot, silently
                                // shifting the whole grid by `(viewport - dayHeight) / 2` — the scroll math
                                // knows nothing of that, so the calendar drew the wrong hours and the now-line
                                // sat off the top of the view. Measuring unbounded and aligning TOP is the
                                // only combination that gives a full-height row placed exactly where
                                // [offsetPx] says. See [DayColumn]'s own note below.
                                .wrapContentHeight(Alignment.Top, unbounded = true)
                                .height(hourHeight * slice.lengthHours)
                                .offset {
                                    IntOffset(
                                        0,
                                        (row * dayHeightPx + slice.originHour * dayHeightPx / 24f -
                                            columnOffset(gutterColumn, gutterShift)).roundToInt(),
                                    )
                                }
                        if (!slice.isWholeDay) {
                            // Each label placed from the slice's origin, down to the second.
                            Box(rowModifier) {
                                val tick = calendarTickSeconds(hourHeight)
                                if (!window.isEmpty) graduationSeconds(window.topHour, window.bottomHour, tick).forEach { second ->
                                    Box(
                                        Modifier
                                            .offset(y = hourHeight * (second / 3600f - slice.originHour))
                                            .height(hourHeight * (tick / 3600f))
                                            .fillMaxWidth()
                                            .padding(end = 6.dp),
                                    ) {
                                        Text(
                                            text = graduationLabel(second),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (second % 3600 == 0) CalColors.muted
                                            else CalColors.muted.copy(alpha = 0.5f),
                                            textAlign = TextAlign.End,
                                            modifier = Modifier.fillMaxWidth().offset(y = (-6).dp),
                                        )
                                    }
                                }
                            }
                            return@repeat
                        }
                        Column(rowModifier) {
                            val tick = calendarTickMinutes(hourHeight)
                            val tickHeight = hourHeight * (tick / 60f)
                            val ticksPerDay = 24 * 60 / tick
                            // The labels are stacked in a Column, so the culled head has to keep its height
                            // or every label below it would slide up the gutter.
                            val firstTick =
                                if (window.isEmpty) ticksPerDay
                                else floor(window.topHour * 60f / tick).toInt().coerceIn(0, ticksPerDay)
                            val lastTick =
                                if (window.isEmpty) ticksPerDay
                                else ceil(window.bottomHour * 60f / tick).toInt().coerceIn(firstTick, ticksPerDay)
                            Spacer(Modifier.height(tickHeight * firstTick))
                            var minutes = firstTick * tick
                            while (minutes < lastTick * tick) {
                                val hour = minutes / 60
                                val minute = minutes % 60
                                Box(Modifier.height(tickHeight).fillMaxWidth().padding(end = 6.dp)) {
                                    Text(
                                        text = if (minute == 0) hourLabel(hour)
                                        else ":" + minute.toString().padStart(2, '0'),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (minute == 0) CalColors.muted
                                        else CalColors.muted.copy(alpha = 0.5f),
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.fillMaxWidth().offset(y = (-6).dp),
                                    )
                                }
                                minutes += tick
                            }
                        }
                    }
                }
                }
                if (!dayMode) gutter(0)
                repeat(columnCount) { column ->
                    if (dayMode) gutter(column)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        // Read HERE (inside the column's content lambda) so crossing a cull quantum
                        // recomposes the columns and nothing above them.
                        val windows = hourWindows.value.getOrNull(column).orEmpty()
                        val columnShift = columnShifts.getOrElse(column) { column }
                        repeat(rowCount) { row ->
                            val day = rollingDayAt(anchorDay, row, columnShift)
                            // The part of the day this row lays out ([DaySlice]) and the pixel it starts at.
                            val slice = daySlice(windows.getOrElse(row) { HourWindow.WholeDay }, dayHeightPx, viewportHpx)
                            val sliceTopPx = slice.originHour * dayHeightPx / 24f
                            // Keyed on the day so a column's transient state (an open contextual menu, an
                            // armed move) belongs to the date it was opened on and cannot be inherited by
                            // the next day that rolls into the same slot.
                            key(day) {
                                if (heldRecordsPerDay != null) {
                                    androidx.compose.runtime.CompositionLocalProvider(LocalCalendarElementDrag provides drawnOnlyDrag) {
                                        DayColumn(
                                            day = day,
                                            tz = tz,
                                            isToday = day == today,
                                            hourHeight = hourHeight,
                                            now = if (day == today) now else null,
                                            sampleNowMillis = nowMillis,
                                            frameNowMillis = frameNowMillis,
                                            compositionNowMillis = compositionNowMillis,
                                            sampledRecords = heldRecordsPerDay[day].orEmpty(),
                                            taskColors = taskColors,
                                            taskSheetColors = taskSheetColors,
                                            visibleHours = windows.getOrElse(row) { HourWindow.WholeDay },
                                            exactVisibleHours = { exactHoursOf(column, row) },
                                            slice = slice,
                                            // The badge below is drawn for every row but the top one.
                                            showsDayDate = row > 0,
                                            onAddAt = onAddAt,
                                            onCommitBounds = { _, _, _, _ -> },
                                            onEditChoice = onEditChoice,
                                            onEditElementsAt = onEditElementsAt,
                                            onGoToTaskTree = onGoToTaskTree,
                                                                onToggleReminder = onToggleReminder,
                                            onLockScroll = { scrollLocked = it },
                                            onResizingEdge = { resizingEdge = it },
                                            onAdjustWeights = onAdjustWeights,
                                            allBlocks = allBlocks,
                                            overlapArmed = overlapArmed,
                                            hoverScope = hoverScope,
                                            // A day-row is `dayHeightPx` tall by construction (that is what the
                                            // placement above assumes), but the scroll viewport is not —
                                            // [Modifier.scrollable] passes its own bounded constraints straight
                                            // through, where the old [verticalScroll] measured its content with
                                            // maxHeight = Infinity. [Modifier.height] ENFORCES the incoming
                                            // constraints, so it would clamp each row to the viewport height: the
                                            // hour-line Column would then run out of main-axis space and measure its
                                            // trailing hour boxes at zero height (the grid vanishing in the lower
                                            // part of the view), and the rows would no longer tile. But
                                            // [Modifier.requiredHeight] is NOT the answer either: it ignores the
                                            // incoming constraints and then CENTERS the over-tall content in the
                                            // clamped slot, adding a `(viewport - dayHeight) / 2` shift the scroll
                                            // math does not know about — the grid then draws hours the offset never
                                            // asked for and the now-line is pushed off the top of the view (its
                                            // whole column with it). Measure unbounded, align TOP, then take the
                                            // full day height.
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .wrapContentHeight(Alignment.Top, unbounded = true)
                                                .height(hourHeight * slice.lengthHours)
                                                .offset {
                                                    IntOffset(0, (row * dayHeightPx + sliceTopPx - columnOffset(column, columnShift)).roundToInt())
                                                },
                                        )
                                    }
                                }
                                DayColumn(
                                    day = day,
                                    tz = tz,
                                    isToday = day == today,
                                    hourHeight = hourHeight,
                                    now = if (day == today) now else null,
                                    sampleNowMillis = nowMillis,
                                    frameNowMillis = frameNowMillis,
                                    compositionNowMillis = compositionNowMillis,
                                    sampledRecords = recordsPerDay[day].orEmpty(),
                                    taskColors = taskColors,
                                    taskSheetColors = taskSheetColors,
                                    visibleHours = windows.getOrElse(row) { HourWindow.WholeDay },
                                    exactVisibleHours = { exactHoursOf(column, row) },
                                    slice = slice,
                                    // The badge below is drawn for every row but the top one.
                                    showsDayDate = row > 0,
                                    onAddAt = onAddAt,
                                    onCommitBounds = onCommitBounds,
                                    onEditChoice = onEditChoice,
                                    onEditElementsAt = onEditElementsAt,
                                    onGoToTaskTree = onGoToTaskTree,
                                                        onToggleReminder = onToggleReminder,
                                    onLockScroll = { scrollLocked = it },
                                    onResizingEdge = { resizingEdge = it },
                                    onAdjustWeights = onAdjustWeights,
                                    allBlocks = allBlocks,
                                    overlapArmed = overlapArmed,
                                    hoverScope = hoverScope,
                                    // A day-row is `dayHeightPx` tall by construction (that is what the
                                    // placement above assumes), but the scroll viewport is not —
                                    // [Modifier.scrollable] passes its own bounded constraints straight
                                    // through, where the old [verticalScroll] measured its content with
                                    // maxHeight = Infinity. [Modifier.height] ENFORCES the incoming
                                    // constraints, so it would clamp each row to the viewport height: the
                                    // hour-line Column would then run out of main-axis space and measure its
                                    // trailing hour boxes at zero height (the grid vanishing in the lower
                                    // part of the view), and the rows would no longer tile. But
                                    // [Modifier.requiredHeight] is NOT the answer either: it ignores the
                                    // incoming constraints and then CENTERS the over-tall content in the
                                    // clamped slot, adding a `(viewport - dayHeight) / 2` shift the scroll
                                    // math does not know about — the grid then draws hours the offset never
                                    // asked for and the now-line is pushed off the top of the view (its
                                    // whole column with it). Measure unbounded, align TOP, then take the
                                    // full day height.
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .wrapContentHeight(Alignment.Top, unbounded = true)
                                        .height(hourHeight * slice.lengthHours)
                                        .offset {
                                            IntOffset(0, (row * dayHeightPx + sliceTopPx - columnOffset(column, columnShift)).roundToInt())
                                        }
                                        // Under the press, and unseen, while the released calendar is drawn.
                                        .graphicsLayer { alpha = if (heldShown.value) 0f else 1f },
                                )
                            }
                            // The header only names each column's TOP day, so every boundary scrolled into
                            // view names the day it opens.
                            if (row > 0) {
                                Text(
                                    text = "${WEEKDAY_SHORT[day.dayOfWeek.isoDayNumber - 1]} ${day.dayOfMonth}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (day == today) CalColors.accent else CalColors.muted,
                                    modifier = Modifier
                                        .offset {
                                            IntOffset(
                                                0,
                                                (row * dayHeightPx - columnOffset(column, columnShift)).roundToInt() + 2,
                                            )
                                        }
                                        .background(
                                            CalColors.menuBackground.copy(alpha = 0.85f),
                                            RoundedCornerShape(4.dp),
                                        )
                                        .padding(horizontal = 4.dp),
                                )
                            }
                        }
                        // Day mode: each column crosses midnight at its own height, so each draws its own
                        // day boundaries (over its rows, like the shared ones week mode draws below).
                        if (dayMode) {
                            Box(
                                Modifier.fillMaxSize().drawBehind {
                                    var row = 0
                                    while (row <= rowCount) {
                                        val y = row * dayHeightPx - columnOffset(column, columnShift)
                                        drawLine(
                                            color = CalColors.muted.copy(alpha = 0.55f),
                                            start = Offset(0f, y),
                                            end = Offset(size.width, y),
                                            strokeWidth = 1.5.dp.toPx(),
                                        )
                                        row++
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (!dayMode) Box(
                Modifier.fillMaxSize().drawBehind {
                    // The day boundaries, drawn over the columns (a block crossing midnight must not hide
                    // the seam) and at one height for the whole grid — every column crosses into its own
                    // next day at the same pixel.
                    var row = 0
                    while (row <= rowCount) {
                        val y = row * dayHeightPx - offsetPx
                        drawLine(
                            color = CalColors.muted.copy(alpha = 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                        row++
                    }
                },
            )
            // `calendar_requirements.md` § Drag in the calendar: the paused drag's message, where the pointer left it.
            val pausedDrag = LocalCalendarElementDrag.current
            pausedDrag.paused?.let { drag ->
                PausedDragMessage(
                    pausedDrag,
                    Modifier.layout { measurable, constraints ->
                        val message = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        val at = viewportCoords?.takeIf { it.isAttached }?.let { v -> drag.at?.let(v::windowToLocal) } ?: Offset.Zero
                        layout(message.width, message.height) {
                            message.place(
                                at.x.roundToInt().coerceIn(0, maxOf(0, constraints.maxWidth - message.width)),
                                at.y.roundToInt().coerceIn(0, maxOf(0, constraints.maxHeight - message.height)),
                            )
                        }
                    },
                )
            }
        }
        // PRD §8 hover title bubble: a pop-up window like any other, its caller the pointer.
        titleHover?.let { shown ->
            CalendarTitleBubble(
                shown.sections, shown.pos, taskColors, bubbleHover, row = shown.row,
                // A move over the bubble moves its caller: the same sections, at the pointer now.
                onPointerMoved = { pos -> titleHover = titleHover?.let { CalendarTitleHover(it.ownerId, it.sections, pos, it.row) } },
            ) { titleHover = null }
        }
        }
    }
}

@Composable
private fun DayHeader(
    weekday: String,
    dayOfMonth: Int,
    isToday: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = weekday,
            style = MaterialTheme.typography.labelSmall,
            color = if (isToday) CalColors.accent else CalColors.muted,
        )
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(30.dp)
                .clip(CircleShape)
                .background(if (isToday) CalColors.accent else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = dayOfMonth.toString(),
                style = MaterialTheme.typography.titleSmall,
                color = if (isToday) Color.White else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * PRD §8 / **the exact clock, sampled on the frame clock and
 * readable without recomposing anything.**
 *
 * The requirement is that *"the $now line$ moves continuously forward in time"*, and the engine honours that
 * where it counts — it walks the line, never teleports it (`SchedulerEngine.sweepNowLineTo`). What the
 * CALENDAR draws is a second question, and it used to be answered badly at both ends: the whole app was
 * recomposed once per display frame so that everything derived from the clock could follow the line, and the
 * line was still placed to the whole second ([hourOfDay]) — so it moved in ~1.7 dp jerks at the zoom ceiling
 * while costing an O(visible window) re-derivation sixty times a second. Both halves are wrong the same way:
 * the line and the things derived from it were treated as one value.
 *
 * They are two. The app's `nowMillis` is the instant the set of rules was READ at — every band, panel,
 * projection and cull is derived from it, and that is redone only where the rules say the picture changes
 * shape. Everything that MOVES between two of those readings moves with this clock instead: the line itself,
 * the overdue reminder stack riding it, and every edge the reading says follows the line
 * ([PlacedRecord.followsLine], placed by [timelineSpan]). Each is read back in the layout or draw phase, so a
 * frame re-places a handful of nodes and recomposes, re-measures and re-derives nothing.
 *
 * [sampling] is what keeps it honest about energy: the caller passes `true` only while something that moves is
 * actually on screen, so a grid scrolled to another week, or a closed calendar, asks for no frames at all and
 * the app goes idle. While it is `false` the state simply tracks [sampleMillis], so anything reading it lands
 * where the reading of the rules says.
 *
 * **And it is read only as often as the picture can show it** (user rule 2026-10-15: *"It must not have a
 * noticeable impact on the battery or fans, except when the scheduler engine runs"*). Read on EVERY frame, the
 * release app drew ~60 frames a second for a line that crosses a pixel every ~75 s at the default zoom — half a
 * core, all the time, for frames that drew the same picture. So the clock is read again once the line has
 * travelled [LINE_SUBPIXEL_STEPS]-th of a pixel at the zoom in force ([millisPerPixel]): still continuous to the
 * eye (an eighth of a pixel is under what anti-aliasing shows), a frame every ~9 s at the default zoom and ~13 a
 * second at the zoom ceiling. The wait is in REAL time, so it is the app clock's own pace that converts it — read
 * off the frame clock between two samples, so an accelerated time simulation keeps the same eighth of a pixel (a
 * held one is read every frame, [lineSampleWaitMillis]). A zoom restarts the wait ([millisPerPixel] is its key), so
 * zooming in never leaves the line stale.
 */
@Composable
private fun rememberFrameNowMillis(
    sampleMillis: Long,
    nowExactMillis: () -> Long,
    sampling: Boolean,
    millisPerPixel: Long,
    /** What the caller sees of the timeline; read in a snapshot flow, never in composition. */
    seen: () -> Any?,
): State<Long> {
    val state = remember { mutableLongStateOf(sampleMillis) }
    val exact = rememberUpdatedState(nowExactMillis)
    val samplingState = rememberUpdatedState(sampling)
    val lastSample = remember { longArrayOf(sampleMillis) }
    // Not a composition-phase read: the value is read only from layout/draw lambdas and derived states. It is never
    // behind a newer reading of the rules, and it NEVER GOES BACK to an older one when sampling stops — only a reading
    // that itself went back (a time simulation reset) pulls it back. Dropping it to the reading when sampling stopped
    // was a feedback loop at the zoom ceiling: the reading lags the line by up to [LINE_FRAME_MAX_WAIT_MILLIS] (11 700 px
    // there), so the line "left" the screen, sampling stopped, the clock fell back onto the screen, sampling restarted,
    // and the locked view and the line flickered between the two instants.
    SideEffect {
        if (state.longValue < sampleMillis || sampleMillis < lastSample[0]) state.longValue = sampleMillis
        lastSample[0] = sampleMillis
    }
    // While nothing samples it the clock is frozen, so what the caller sees is asked of it again (a scroll or a zoom
    // into the present: [seen] changed) — one read per such event, so the line is found where it really is and the
    // sampling it asks for can start.
    val seenState = rememberUpdatedState(seen)
    LaunchedEffect(Unit) {
        snapshotFlow { seenState.value() }.collect {
            if (!samplingState.value) {
                val t = exact.value()
                if (t > state.longValue) state.longValue = t
            }
        }
    }
    LaunchedEffect(sampling, millisPerPixel) {
        if (!sampling) return@LaunchedEffect
        var lastFrameNanos = -1L
        var lastAppMillis = 0L
        while (true) {
            var frameNanos = 0L
            withFrameNanos { nanos ->
                frameNanos = nanos
                state.longValue = exact.value()
            }
            val appMillis = state.longValue
            // App milliseconds per real millisecond, from the last two frames. Until there are two the pace is not
            // known — a time simulation runs it at anything — so the next frame is the second sample, never a wait.
            val known = lastFrameNanos >= 0L && frameNanos > lastFrameNanos
            val rate = if (known) (appMillis - lastAppMillis).toDouble() / ((frameNanos - lastFrameNanos) / 1_000_000.0) else 0.0
            lastFrameNanos = frameNanos
            lastAppMillis = appMillis
            val waitMillis = if (known) lineSampleWaitMillis(millisPerPixel, rate) else 0L
            if (waitMillis > 0L) delay(waitMillis)
        }
    }
    return state
}

/**
 * The piece of [pieces] the line is in, moved on to the next one at the instant the line reaches it — one wake per
 * boundary, timed off the app clock ([realMillisFor]), never a poll and never a derivation. A switch recomposes the
 * grid with records read ahead of time, exactly as a resample of the rules used to, minus the reading.
 */
@Composable
private fun rememberActivePiece(
    pieces: List<CalendarPiece>,
    nowExactMillis: () -> Long,
    realMillisFor: (Long) -> Long,
): CalendarPiece {
    val exact = rememberUpdatedState(nowExactMillis)
    val real = rememberUpdatedState(realMillisFor)
    var index by remember(pieces) { mutableIntStateOf(pieceIndexAt(pieces, nowExactMillis())) }
    LaunchedEffect(pieces) {
        while (true) {
            val next = pieces.getOrNull(index + 1)?.startMillis ?: break
            val now = exact.value()
            if (now >= next) {
                index = pieceIndexAt(pieces, now)
                continue
            }
            delay(real.value(next - now).coerceIn(1L, LINE_FRAME_MAX_WAIT_MILLIS))
        }
    }
    return pieces[index.coerceIn(0, pieces.lastIndex)]
}

/** How finely the line's travel is drawn: a sample every this-many-th of a pixel ([rememberFrameNowMillis]). */
internal const val LINE_SUBPIXEL_STEPS = 8L

/** The longest the line's clock goes unread while something on screen follows it (a grid zoomed far out). */
internal const val LINE_FRAME_MAX_WAIT_MILLIS = 30_000L

/**
 * The REAL milliseconds until the line has travelled [LINE_SUBPIXEL_STEPS]-th of a pixel at [millisPerPixel] (app
 * milliseconds per pixel), the app clock running at [rate] app milliseconds per real one — the wait between two
 * samples of the line's clock ([rememberFrameNowMillis]); 0 means the next frame. A clock that did not move between
 * two frames (rate 0) is a held time simulation — the real clock always moves — whose next jump cannot be foreseen,
 * so it is read on every frame as before: a cost of the debug tool alone.
 */
internal fun lineSampleWaitMillis(millisPerPixel: Long, rate: Double): Long {
    if (rate <= 0.0) return 0L
    val stepMillis = millisPerPixel.coerceAtLeast(1L) / LINE_SUBPIXEL_STEPS
    return (stepMillis / rate).toLong().coerceIn(0L, LINE_FRAME_MAX_WAIT_MILLIS)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DayColumn(
    day: LocalDate,
    tz: TimeZone,
    isToday: Boolean,
    hourHeight: Dp,
    now: LocalTime?,
    /** The instant [sampledRecords] (and [now]) were derived at — the reading of the set of rules. */
    sampleNowMillis: Long,
    /**
     * ADR 0009: the exact clock, sampled per frame ([rememberFrameNowMillis]) — read only in the layout and draw
     * phases, by the now-line and by every edge that follows it.
     */
    frameNowMillis: State<Long>,
    /**
     * ADR 0009: the same clock stepped once per pixel of travel ([lineCompositionMillis]) — what this column's
     * COMPOSITION reads the line at, and only while it holds something that follows the line.
     */
    compositionNowMillis: State<Long>,
    /** This day's records as the rules were read at [sampleNowMillis]; see [advancedAlongLine]. */
    sampledRecords: List<PlacedRecord>,
    /**
     * PRD §8: each task's own colour — its place in the one colour space the tree partitions
     * ([org.example.project.scheduler.domain.TaskColorSpace]). A task panel is drawn in its task's colour
     * instead of the single `CalColors.event` blue; a task the tree gives no colour keeps that blue.
     */
    taskColors: Map<TaskId, Color>,
    /**
     * The SHEET reading of the same hues — the pale tint the task tree's cells wear. The calendar draws its
     * panels in [taskColors] (accent, on the timeline), but the surfaces it opens ON TOP of the grid are
     * ordinary light ones, and a label there is tinted like every other place a task is named
     * ([TaskTitleLabel]). Which reading to use follows the surface's own background, and that is the one
     * thing a caller configures.
     */
    taskSheetColors: Map<TaskId, Color>,
    onAddAt: (Long) -> Unit,
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit,
    onEditChoice: (CalendarEditChoice) -> Unit,
    /** PRD §8 "edit…" on two or more elements — see the top-level declaration. */
    onEditElementsAt: (millis: Long, hits: List<PlacedRecord>) -> Unit,
    onGoToTaskTree: (TaskId?, String) -> Unit,
    onToggleReminder: (PlacedRecord) -> Unit,
    onLockScroll: (Boolean) -> Unit,
    /**
     * PRD §8: reports the panel side a resize press is holding (null on release) so the grid can keep that
     * cursor up for the whole drag — see `resizingEdge` in [WeekView].
     */
    onResizingEdge: (PanelResizeEdge?) -> Unit,
    onAdjustWeights: (WidthDrag) -> Unit,
    allBlocks: List<Pair<String, TaskTimeRange>>,
    overlapArmed: Boolean,
    hoverScope: CalendarTitleHoverScope,
    /**
     * PRD §8 / ADR 0009 hot path: the hours of this day inside the scroll viewport. Everything DRAWN below
     * is culled to it — a record scrolled out of view produces no UI node at all. Only the drawn output is
     * culled: hit-testing, the contextual menu, the drag/resize snap set and every layout a partly-visible
     * element depends on ([overlapLayout]'s widths, the reminder/alarm stacking sweeps) still see the whole
     * day, so what is on screen is identical to what an unculled column would show.
     */
    visibleHours: HourWindow,
    /** The same, EXACT — what the chips are kept inside of ([keptInView]); read in derived states only. */
    exactVisibleHours: () -> HourWindow = { HourWindow.WholeDay },
    /**
     * User rule 2026-10-14: the part of the day this column lays out ([DaySlice]) — the whole day, or, zoomed past
     * [SLICED_DAY_HEIGHT_PX], the hours around the viewport. Everything below is placed from its origin: the records'
     * hours are moved up by it (and cut to it, [inSlice]) as they come in, the instants this column turns into hours
     * are read from a midnight moved down by it, and a press turned into an instant adds it back.
     */
    slice: DaySlice = DaySlice.WholeDay,
    /**
     * PRD §8: does this column's day boundary carry the in-grid day-date badge ("Mon 12")? True for every
     * row but the top one, whose date is written in the header above the viewport. It is what a panel
     * opening at midnight has to write its own label clear of ([calendarLabelSlots]).
     */
    showsDayDate: Boolean,
    modifier: Modifier = Modifier,
) {
    // Perf: one per day row per pass. The whole grid is seven of these, so this counter divided by seven is
    // how often the calendar itself recomposed — which is the number to compare against `recompose.App`
    // when deciding whether a stutter is the derivation or the drawing.
    Perf.count("recompose.DayColumn")
    val density = LocalDensity.current
    // ADR 0009 § *Everything that follows the line moves continuously*: this day's records where the line has
    // carried them since the rules were read. Only a column holding something that follows the line reads the
    // clock here — stepped to the pixel, so it recomposes once per pixel of travel and every other column not
    // at all — and everything below (hit-testing, hover tiles, the overlap slices, whether a label fits) is
    // answered for that position. The remaining fraction of a pixel is the layout phase's ([lineDriftHours]).
    // Placed from the slice's origin ([DaySlice]) — the same records for a whole-day row.
    val slicedRecords =
        remember(sampledRecords, slice) {
            if (slice.isWholeDay) sampledRecords else sampledRecords.map { it.inSlice(slice) }
        }
    val columnFollowsLine = slicedRecords.any { it.followsLine }
    val lineElapsedMillis = if (columnFollowsLine) compositionNowMillis.value - sampleNowMillis else 0L
    val records =
        remember(slicedRecords, lineElapsedMillis) {
            if (lineElapsedMillis == 0L) slicedRecords
            else slicedRecords.map { it.advancedAlongLine(lineElapsedMillis) }
        }
    // The edges on this column that follow the line, by the hour they are drawn at. Every placement below asks
    // this ONE set whether its top or bottom moves, so a slice, a period box and a label cut from the same
    // record move together — they carry the very value this set holds.
    val lineHours: Set<Float> =
        remember(records) {
            buildSet {
                records.forEach {
                    if (it.startFollowsLine) add(it.startHour)
                    if (it.endFollowsLine) add(it.endHour)
                }
            }
        }
    fun followsLine(hour: Float) = hour in lineHours
    // How far past the composed position the line has travelled, in hours — under a pixel. Read ONLY inside
    // [timelineSpan]'s layout lambda, so a frame re-places the moving nodes and recomposes nothing.
    val lineDriftHours: () -> Double = {
        (frameNowMillis.value - compositionNowMillis.value).coerceAtLeast(0L) / 3_600_000.0
    }
    // PRD §14/§15/§18: reminders and alarm rings (zero-duration) and screen breaks (sub-minute durations)
    // render on their own fixed-height marker paths; everything else is a height-proportional, draggable
    // block. Split them so the block pipeline only sees real blocks (drawing screen breaks to scale would
    // make them invisible).
    val reminderTags = records.filter { it.reminder }
    val screenBreakMarkers = records.filter { it.screenBreak }
    val alarmMarkers = records.filter { it.alarm }
    val sleepBands = records.filter { it.sleep }
    // PRD §8 calendar LAYERS: the two decorative "nobody unlocked" hatches. They are not panels — they are
    // drawn ACROSS the column over everything else and displace nothing, so they are kept out of every
    // pipeline that lays panels out or hit-tests them. An idle stretch that carries no panel now draws no
    // band at all (the derived "Inactivity"/"No screen" bands are gone); it simply shows the layers.
    val restLayerBands = records.filter { it.layer != null }
    // The period edit window's companions and drawings, for the layers, the sleep bands and the period boxes.
    val periodKindConfig = LocalPeriodKindConfig.current
    // PRD §8: **EVERY restrictive period leaves the block pipeline.** A period is not an object owning a
    // slice of the timeline the way a task panel is — it states something about it — so it never competes for
    // the column's width: each period is drawn full width over its own hours, two that overlap as two boxes
    // overlapping ([periodSegments]). Which also means they are out of
    // [overlapLayout] and out of [weightHandles] below, by construction rather than by a guard.
    //
    // Derived and authored alike: a past "Inactivity" stretch nothing covers, the §17 wind-down hour and a
    // period the user drew are the same statement from three hands, and the hand is what the OUTLINE says
    // ([periodSegmentOutline]) — not whether the thing is drawn at all.
    val periodHits = records.filter(::isRestrictivePeriodRecord)
    // PRD §8: every period but the §17 sleep band, which draws itself ([isDrawnPeriodRecord]). A "no screen"
    // period is drawn like any other even though both layer hatches already cover it: the hatch says nobody
    // was unlocked, the box's outline says a HAND said so, and the app derives hatches all day.
    val periodRecords = periodHits.filter(::isDrawnPeriodRecord)
    val blockRecords =
        records.filterNot {
            it.reminder || it.screenBreak || it.alarm || it.sleep || it.layer != null ||
                isRestrictivePeriodRecord(it)
        }
    // User rule 2026-10-02: **the layers give way to the task panels the user placed** wherever such a panel
    // lies in a period the layers derive that refuses its task — by default an on-screen task where both layers
    // fall, a "no screen" period ([layerBandsAroundPlaced]). The bubble, the menu and the drawing all read these.
    val refuses = LocalPeriodRefusal.current
    val periodAtLine = LocalPeriodAtLine.current
    val dayMidnightMillis = LocalDateTime(day.year, day.month, day.day, 0, 0)
        .toInstant(tz).toEpochMilliseconds()
    // The instant this column's hour 0 stands for: its midnight, or its slice's origin ([DaySlice]). Every instant
    // below is turned into an hour from it, so it lands where the (moved) records do.
    val midnightMillis = dayMidnightMillis + (slice.originHour * 3_600_000.0).roundToLong()
    val layerBands =
        remember(restLayerBands, blockRecords, screenBreakMarkers, periodKindConfig, refuses, midnightMillis) {
            layerBandsAroundPlaced(
                restLayerBands, placedPanelSpans(blockRecords, breaks = screenBreakMarkers, refuses = refuses),
                periodKindConfig, refuses, midnightMillis,
            )
        }
    // What the account's rules derive from them ("No screen" under both): named in the hover bubble.
    val derivedLayerPeriods =
        remember(layerBands, periodHits, sleepBands, screenBreakMarkers, periodKindConfig, midnightMillis) {
            derivedLayerPeriods(layerBands, periodHits + sleepBands + screenBreakMarkers, periodKindConfig, midnightMillis)
                .let { periods ->
                    // Read from the slice's origin like the rest, and cut to it ([DaySlice]).
                    if (slice.isWholeDay) periods else periods.map { it.inSlice(DaySlice(0f, slice.lengthHours)) }
                }
        }
    // PRD §8: the drawn period boxes — one per period ([periodSegments]).
    // Cached on the record list like [overlapLayout], for the same reason: this column recomposes for every
    // state change App's body sees, and the partition is a pure function of the periods.
    val drawnPeriods = remember(periodRecords) { periodSegments(periodRecords) }
    // User rule 2026-10-07 (*"Any block can be dragged"*): the Sleep band and the screen breaks draw themselves, but
    // they are HELD the way a period box is — one gesture, one preview, one release ([periodBoxGesture]). Each as a
    // box of its own kind, read where a period's kind is read (the line's cut, what it refuses, its drawings).
    val sleepSegments = remember(sleepBands) { periodSegments(sleepBands.map { it.copy(restrictiveKind = PeriodKinds.SLEEP) }) }
    val breakSegments =
        remember(screenBreakMarkers) { periodSegments(screenBreakMarkers.map { it.copy(restrictiveKind = it.breakKind) }) }
    val heldPeriods = remember(drawnPeriods, sleepSegments, breakSegments) { drawnPeriods + sleepSegments + breakSegments }
    // PRD §8 / ADR 0009: is any of `[top, bottom]` on screen? Every emission below asks this first. The
    // lists themselves are deliberately NOT filtered — the sweeps and layouts above/below need the whole
    // day — so culling can never move an element, only omit one that is not visible anyway.
    val shownHours =
        if (slice.isWholeDay) visibleHours
        else HourWindow(visibleHours.topHour - slice.originHour, visibleHours.bottomHour - slice.originHour)
    fun onScreen(top: Float, bottom: Float) = shownHours.intersects(top, bottom)

    /** The same test for the fixed-height markers, whose position is a Dp down the column, not an hour. */
    fun onScreenDp(top: Dp, bottom: Dp) =
        hourHeight > 0.dp && onScreen(top / hourHeight, bottom / hourHeight)

    // PRD §8 / where the current-time indicator goes, and
    // where the overdue reminder tags stack on it. Two readings of one instant, and they must be ONE
    // instant (docs/invariants/calendar.md: "the lock's centring fraction and the reminder stack's anchor read the same
    // instant, or the line is not the one on screen"):
    //  • [nowHour] — the QUANTIZED display instant, in composition. It decides what EXISTS: whether this
    //    column carries a line at all, whether it is scrolled into view, which tags are overdue.
    //  • [nowLineHour] — the exact clock, sampled per frame and read back in the DRAW phase. It decides
    //    only WHERE those elements are placed, which is the half that has to be continuous.
    // Both from the slice's origin, like everything else this column places.
    val nowHour = now?.hourOfDay()?.minus(slice.originHour)
    // Whether the LINE is on screen is asked of the line's own clock (stepped to the pixel), not of [nowHour]: zoomed
    // to seconds the reading of the rules lags the line by many screens, and the line vanished whenever that reading
    // fell outside the window the line itself was in. A derived boolean, so the column recomposes only when it flips.
    val lineShown = now != null
    val nowLineOnScreen by remember(lineShown, day, shownHours, slice, tz) {
        derivedStateOf {
            lineShown && Instant.fromEpochMilliseconds(compositionNowMillis.value).toLocalDateTime(tz).let { at ->
                val hour = at.time.hourOfDay() - slice.originHour
                at.date == day && shownHours.intersects(hour, hour)
            }
        }
    }
    // Read only inside the `graphicsLayer` blocks below: the exact clock as an hour of THIS day.
    fun nowLineHour(): Double =
        Instant.fromEpochMilliseconds(frameNowMillis.value).toLocalDateTime(tz).time.hourOfDayExact() - slice.originHour

    // PRD §8: the bubble sections EVERY hoverable element in this column stacks under its own — the grey
    // periods the cursor sits inside and the two "nobody unlocked" LAYERS hatched over it. The layers
    // themselves stay non-interactive (they displace nothing and register no pointer input, so every block
    // underneath keeps its hover, drag and right-click); their section rides whatever the cursor is
    // actually over, and the column-wide pickup below covers the stretches where that is nothing at all.
    val contextOverlays: List<BubbleOverlay> =
        buildList {
            sleepBands.forEach { band ->
                val times = placedTimeRange(band, tz)
                add(BubbleOverlay(band.startHour, band.endHour, CalendarBubbleSection(CalendarBubbleSection.Kind.Sleep, "Sleep", times)))
                // Its companions ("no screen" by default) are periods in force over the same span.
                companionBubbleSections(PeriodKinds.SLEEP, periodKindConfig, times).forEach {
                    add(BubbleOverlay(band.startHour, band.endHour, it))
                }
            }
            // PRD §8: **one section per PERIOD, not per drawn box.** Overlapping periods share a box
            // ([periodSegments]) and the box can only write one label; the bubble is the surface that still
            // tells them apart, so each period names itself over its own true span. A "no screen" period
            // draws no box at all and this is the only place it is named.
            periodHits.forEach { band ->
                add(
                    BubbleOverlay(
                        band.startHour,
                        band.endHour,
                        CalendarBubbleSection(
                            if (band.restrictiveKind == PeriodKinds.NO_SCREEN) {
                                CalendarBubbleSection.Kind.NoScreen
                            } else {
                                CalendarBubbleSection.Kind.Inactivity
                            },
                            // Its own title where it has one ("No computer unlocked", a kind the account
                            // named); [decorativeBandLabel]'s fallback only for a DERIVED band, which is
                            // exactly what [underHoverTitle] answers. Asking decorativeBandLabel directly
                            // would read "No screen" off the noScreen PAINT — which every layer-asserting
                            // kind wears, one-sided ones included.
                            underHoverTitle(band),
                            placedTimeRange(band, tz),
                        ),
                    ),
                )
                companionBubbleSections(band.restrictiveKind, periodKindConfig, placedTimeRange(band, tz)).forEach {
                    add(BubbleOverlay(band.startHour, band.endHour, it))
                }
            }
            layerBands.forEach { band ->
                val layer = band.layer ?: return@forEach
                add(
                    BubbleOverlay(
                        band.startHour,
                        band.endHour,
                        CalendarBubbleSection(
                            bubbleKind(layer),
                            if (band.layerFake) PeriodKinds.periodTitle(PeriodKinds.fakeLayerKind(layer)) else layer.calendarLabel,
                            placedTimeRange(band, tz),
                        ),
                    ),
                )
            }
            // every break is *"always accompanied by the 'no
            // screen' period"* — named over the break's own span, with whatever else its kind carries (anomaly
            // 2026-10-02: a 15-min break ahead of the line read as the break alone).
            screenBreakMarkers.forEach { band ->
                val times = placedTimeRange(band, tz)
                val companions = companionBubbleSections(band.breakKind, periodKindConfig, times)
                val sections =
                    if (companions.any { it.kind == CalendarBubbleSection.Kind.NoScreen }) {
                        companions
                    } else {
                        companions +
                            CalendarBubbleSection(CalendarBubbleSection.Kind.NoScreen, PeriodKinds.periodTitle(PeriodKinds.NO_SCREEN), times)
                    }
                sections.forEach { add(BubbleOverlay(band.startHour, band.endHour, it)) }
            }
            // What the rules derive from the layers — "No screen" where both fall — has no drawing of its own.
            derivedLayerPeriods.forEach { period ->
                add(
                    BubbleOverlay(
                        period.startHour,
                        period.endHour,
                        CalendarBubbleSection(
                            if (period.restrictiveKind == PeriodKinds.NO_SCREEN) {
                                CalendarBubbleSection.Kind.NoScreen
                            } else {
                                CalendarBubbleSection.Kind.Inactivity
                            },
                            period.title,
                            placedTimeRange(period, tz),
                        ),
                    ),
                )
            }
        }
    // PRD §8: what an element drawn OVER the panels owes the ones it hides — every task / period panel by
    // its own time span, stacked under the column-wide grey periods and layers. Three elements read it, and
    // they are the whole of what the calendar draws on top of the panels: the §18 alarm/timer markers, the
    // §15 screen-break bands and the §14 reminder tags. ONE list, because a second reading of "what is under
    // the cursor here" is how two elements start naming the same panel differently (the same reason
    // [blockBubbleOverlays] is shared with the width handle drawn over a block). Each of the three also
    // stacks whatever of the other two is drawn BELOW it, and WHICH those are is [CalendarOverlayLayer]'s
    // to answer — never a list written out at the call site, which is exactly how the §18 rings came to be
    // ranked above the §15 bands in the bubble while being painted under them.
    val underPanelOverlays: List<BubbleOverlay> =
        blockRecords.map { BubbleOverlay(it.startHour, it.endHour, panelBubbleSection(it, tz)) } +
            contextOverlays

    // PRD §18: where each ring is DRAWN — the downward stacking sweep (rings at, or within a marker's height
    // of, the same instant push one another down, exactly like the §14 tags). Hoisted out of the drawing
    // pass because TWO things read it now: the marker itself, and [alarmOverlays] below. One placement
    // derivation, not two (AGENTS.md: one rule, one funnel) — a second copy is how the bubble would start
    // naming a ring at a position the calendar does not draw it at.
    // User rule 2026-10-15: every pile of chips is kept inside the view ([keptInView]) — against its EXACT edges, read
    // here alone and through derived states, so a scroll recomposes a pile only where it is pressed against an edge.
    val latestExactVisibleHours by rememberUpdatedState(exactVisibleHours)
    fun <T> inView(placed: List<Pair<T, Dp>>, height: Dp, natural: (T) -> Dp): List<Pair<T, Dp>> {
        val window = latestExactVisibleHours()
        if (window.isEmpty || placed.isEmpty()) return placed
        return keptInView(placed, height, hourHeight * (window.topHour - slice.originHour), hourHeight * (window.bottomHour - slice.originHour), natural)
    }
    val alarmPlacements: List<Pair<PlacedRecord, Dp>> by remember(alarmMarkers, hourHeight, slice) {
        derivedStateOf {
            val swept = buildList {
                var lastBottom: Dp? = null
                alarmMarkers.sortedBy { it.startHour }.forEach { marker ->
                    val natural = hourHeight * marker.startHour
                    val y = lastBottom?.let { maxOf(natural, it) } ?: natural
                    lastBottom = y + ALARM_MARKER_HEIGHT
                    add(marker to y)
                }
            }
            inView(swept, ALARM_MARKER_HEIGHT) { hourHeight * it.startHour }
        }
    }
    // User rule 2026-10-13: the notifications this calendar window shows, each a chip at the instant it was posted —
    // pushed down by the one before it where two would overlap, as the rings above are. One placement, read by the
    // drawing and by the texts' placement ([calendarLabelSlots]: no text is written under a chip).
    val notificationChips = LocalCalendarNotifications.current?.chipsByDay?.get(day).orEmpty()
    val chipPlacements: List<Pair<org.example.project.scheduler.domain.CalendarNotifications.Chip, Dp>> by
        remember(notificationChips, hourHeight, midnightMillis, slice) {
            derivedStateOf {
                fun natural(chip: org.example.project.scheduler.domain.CalendarNotifications.Chip) =
                    hourHeight * ((chip.timeMillis - midnightMillis) / 3_600_000f)
                val swept = buildList {
                    var lastBottom: Dp? = null
                    notificationChips.forEach { chip ->
                        val y = lastBottom?.let { maxOf(natural(chip), it) } ?: natural(chip)
                        lastBottom = y + NOTIFICATION_CHIP_HEIGHT
                        add(chip to y)
                    }
                }
                inView(swept, NOTIFICATION_CHIP_HEIGHT, ::natural)
            }
        }
    // PRD §8/§18: what a ring marker OWES the bubble. It is drawn over the panels and the bands, so it hides
    // them — and, being inert (no click to lose, unlike a §14 tag), it is easy to leave reporting nothing at
    // all, which is exactly what it did: hovering a timer's end named the task panel underneath and never the
    // timer. Its section rides its DRAWN rectangle, which is the stacked position above and not the raw
    // instant. Read by the marker's own tiles and by the one element drawn OVER it — the §14 tags — through
    // this one list. The §15 bands are UNDER a ring ([CalendarOverlayLayer]) and stack it no longer.
    val alarmOverlays: List<BubbleOverlay> =
        if (hourHeight <= 0.dp) emptyList()
        else alarmPlacements.map { (marker, y) ->
            val top = y / hourHeight
            BubbleOverlay(top, top + ALARM_MARKER_HEIGHT / hourHeight, alarmBubbleSection(marker, tz))
        }
    // PRD §8/§15: what a break band OWES the bubble — its own span, named as a Break. Hoisted beside
    // [alarmOverlays] because BOTH elements drawn over it ask for it now (the §18 rings and the §14 tags),
    // and a second reading is how the bubble starts naming a break at a span the calendar does not draw it
    // at. Built only where something above it will ask: a day carries a look-away every 20 minutes and this
    // column recomposes for every state change App's body sees.
    val screenBreakOverlays: List<BubbleOverlay> =
        if (alarmMarkers.isEmpty() && reminderTags.isEmpty()) emptyList()
        else screenBreakMarkers.map { BubbleOverlay(it.startHour, it.endHour, panelBubbleSection(it, tz)) }
    // PRD §8: what a call site stacks under its own section — asked of [CalendarOverlayLayer] and never
    // spelled out at the emission. Three readers, one answer.
    fun underOverlaysFor(layer: CalendarOverlayLayer): List<BubbleOverlay> =
        overlaysUnder(layer, screenBreakOverlays, alarmOverlays, underPanelOverlays)

    // The right-click position (in this column's local pixels) that anchors the contextual menu; null
    // when no menu is open. [menuHits] is everything the click landed on (empty = empty space), and
    // [menuBranch] is the "restrictive period" chooser while it is open.
    var menuOffset by remember { mutableStateOf<Offset?>(null) }
    var menuHits by remember { mutableStateOf<List<PlacedRecord>>(emptyList()) }
    var menuBranch by remember { mutableStateOf<List<CalendarEditChoice>>(emptyList()) }
    // PRD §8 (phone): whether the open menu came from the touch double-tap — it then carries the panel
    // info at its top (no hover bubble on a phone) and offers "move" (no direct touch drag).
    var menuFromTouch by remember { mutableStateOf(false) }
    // PRD §8 (phone) "move": the block armed by the menu's "move" option — the next touch drag moves it
    // (live preview through [dragPreview]) and the release commits.
    var movePending by remember { mutableStateOf<PlacedRecord?>(null) }
    // Latest records, so the right-click hit-test closure never reads a stale list (records change
    // every scheduler tick) without restarting the long-lived gesture coroutine.
    val currentRecords by rememberUpdatedState(blockRecords)
    // **AND THE SAME FOR THE SCALE THAT TURNS A PRESS INTO AN HOUR.** The gesture closure below is keyed on
    // [day] ALONE, so it outlives every ZOOM: a `pointerInput` whose key has not changed keeps running the
    // lambda it started with, captures and all. Reading `hourHeight` directly is therefore reading the height
    // the column had when that coroutine started — and after a zoom IN that puts the press past the end of
    // the day, so `menuHitsAt` finds nothing at all and the contextual menu comes up as "add…" alone on a
    // task panel the cursor is plainly inside. Fresh lists with stale arithmetic is not half a fix, it is the
    // same bug: everything the closure reads has to be live, and these are the rest of what it reads.
    val currentHourHeightPx by rememberUpdatedState(with(density) { hourHeight.toPx() })
    // …and the hour a press's y is counted from ([DaySlice]), which moves with the scroll once the rows are sliced.
    val currentSliceOrigin by rememberUpdatedState(slice.originHour)
    val currentReminderHeightPx by rememberUpdatedState(with(density) { REMINDER_TAG_HEIGHT.toPx() })
    val currentRingHeightPx by rememberUpdatedState(with(density) { ALARM_MARKER_HEIGHT.toPx() })
    // Read by the phone's menu-armed "move" drag, for the same reason [currentRecords] is.
    val currentAllBlocks by rememberUpdatedState(allBlocks)
    // Where a held task panel may not appear ([refusingBreaks]), read live: a break the line carries moves under a hold.
    val currentBreakMarkers by rememberUpdatedState(screenBreakMarkers)
    val currentRefuses by rememberUpdatedState(refuses)
    // PRD §8: the sleep bands are menu targets too (their row opens the §17 sleep-schedule window), as are
    // the restrictive periods — which no longer pass through the block pipeline at all — and the two
    // zero-duration marker families. Same staleness guard as [currentRecords] on every one of them.
    val currentSleepBands by rememberUpdatedState(sleepBands)
    val currentPeriodHits by rememberUpdatedState(periodHits)
    val currentAlarmPlacements by rememberUpdatedState(alarmPlacements)
    // Read by the menu's hit test and by the label placement ([calendarLabelSlots]) — one sweep, not two.
    val reminderPlacements by remember(reminderTags, hourHeight, nowHour, slice, tz) {
        derivedStateOf {
            fun checkedAt(tag: PlacedRecord): Float? =
                tag.checkedAtMillis?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(tz).time.hourOfDay() - slice.originHour }
            val placed = reminderTagPlacements(reminderTags, hourHeight, nowHour, ::checkedAt)
            val overdue = placed.filter { (tag, _) -> nowHour != null && !tag.checked && tag.startHour <= nowHour }
            val scheduled = placed - overdue.toSet()
            inView(scheduled, REMINDER_TAG_HEIGHT) { hourHeight * (checkedAt(it) ?: it.startHour) } +
                inView(overdue, REMINDER_TAG_HEIGHT) { hourHeight * (nowHour ?: 0f) }
        }
    }
    val currentReminderPlacements by rememberUpdatedState(reminderPlacements)
    // `calendar_requirements.md` § drag in the calendar: what the press arbiter below reads, live like the rest.
    val currentDrawnPeriods by rememberUpdatedState(drawnPeriods)
    val currentSleepSegments by rememberUpdatedState(sleepSegments)
    // The height [record]'s title takes at its top, below the day's own date where it opens under it ([layoutWithStacks]).
    fun stackTitleHeight(record: PlacedRecord): Dp =
        CALENDAR_LABEL_SLOT + if (showsDayDate && slice.originHour == 0f && record.startHour <= 0f) DAY_DATE_BADGE_HEIGHT else 0.dp
    // A drag Ctrl took over from this column's own gesture is not that gesture's to commit ([CalendarElementDrag.pause]).
    val releaseBounds by rememberUpdatedState(onCommitBounds)
    val releaseWidths by rememberUpdatedState(onAdjustWeights)
    val pausable = LocalCalendarElementDrag.current
    @Suppress("NAME_SHADOWING")
    val onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit =
        remember(pausable) { { r, a, b, o -> if (!pausable.ownTaken) releaseBounds(r, a, b, o) } }
    @Suppress("NAME_SHADOWING")
    val onAdjustWeights: (WidthDrag) -> Unit = remember(pausable) { { w -> if (!pausable.ownTaken) releaseWidths(w) } }
    // P, open on the press that was ambiguous, which drags its default option ([DragChoiceState]).
    var dragChoice by remember { mutableStateOf<DragChoiceState?>(null) }

    // PRD §8: the period box currently held, if any — see [PeriodSegmentGesture]. It is hoisted to the column
    // because the box is drawn in two halves that must move together: the invisible gesture under the panels
    // and the marking over them.
    var periodDrag by remember { mutableStateOf<PeriodDragState?>(null) }

    // PRD §8 Overlap Mode: live width-edge drag. While a weight handle is held this maps panel ids to
    // their in-progress weights so the layout (and the handle position) follow the drag; on release the
    // weights are committed via [onAdjustWeights] and this clears.
    var weightDrag by remember { mutableStateOf<WidthDrag?>(null) }
    // The handle held, and how far across: what Ctrl pauses of a width drag.
    var heldHandle by remember { mutableStateOf<Pair<WeightHandle, Float>?>(null) }
    val effRecords =
        weightDrag?.let { wd ->
            blockRecords.map { r ->
                r.entryIds.firstNotNullOfOrNull { wd.values[it] }
                    ?.let { if (wd.stated) r.copy(presence = it) else r.copy(layoutWeight = it) } ?: r
            }
        } ?: blockRecords

    // PRD §8 Overlap Mode: live move/resize preview. The block being moved reports its in-progress bounds
    // here; [liveRecords] places it there so the shared (sliced) layout is recomputed and drawn as an
    // overlay — the panels narrow and sit side by side live instead of one literally covering another. The
    // resting slices keep their committed positions (so the drag gesture node never changes and is never
    // cancelled); they are hidden while the overlay shows.
    var dragPreview by remember { mutableStateOf<BlockDragPreview?>(null) }
    // The preview a release has committed, kept on screen until the records show the commit ([ReleasedDrag]).
    var releasedDrag by remember { mutableStateOf<ReleasedDrag?>(null) }
    // A drag's end: the preview goes at once when nothing was being previewed, else once its commit is drawn.
    fun endDragPreview() {
        val preview = dragPreview ?: return
        val rest = effRecords.firstOrNull { calendarBlockKey(it) == preview.key }
        if (rest == null) {
            dragPreview = null
        } else {
            releasedDrag = ReleasedDrag.of(rest)
        }
    }
    releasedDrag?.let { released ->
        // Asked when the records change — an event, never a poll; the one wait is the bound on a commit that
        // changed nothing.
        LaunchedEffect(released, effRecords) {
            if (dragPreview?.key != released.key || released.arrivedIn(effRecords)) {
                if (dragPreview?.key == released.key) dragPreview = null
                releasedDrag = null
            }
        }
        LaunchedEffect(released) {
            delay(RELEASED_DRAG_WAIT_MILLIS)
            if (dragPreview?.key == released.key) dragPreview = null
            releasedDrag = null
        }
    }
    // A held period box is a preview too: the task panels it refuses retract as it moves.
    val previewActive = dragPreview != null || periodDrag != null
    // PRD §8 (user rule 2026-10-02): the block drag a right-click suspended, if any — see [HeldBlockDrag].
    var heldDrag by remember { mutableStateOf<HeldBlockDrag?>(null) }
    // Drops what the column shows of a drag of its own that [CalendarElementDrag.pause] has taken over.
    fun dropOwnDrag() {
        heldDrag = null
        periodDrag = null
        weightDrag = null
        heldHandle = null
        endDragPreview()
        onLockScroll(false)
        onResizingEdge(null)
    }
    // Read live by the column's long-lived gesture closures, like everything else they read.
    val currentOnCommitBounds by rememberUpdatedState(onCommitBounds)
    // A block mid-gesture stays mounted even if the drag carries it out of view: its slices are what hold
    // the gesture (see [CalendarBlock]), so culling them would cancel the drag under the user's finger.
    val gestureKey = dragPreview?.key ?: movePending?.let { calendarBlockKey(it) }
    // User rule 2026-10-02: **while anything is dragged the column is drawn the way a release would leave
    // it** — a dragged block shares the width with the task panels it is over and retracts the periods that
    // refuse it; a dragged period retracts the task panels it refuses. All of it from the bounds AT REST, so
    // what the drag has left grows back, and none of it saved before the release.
    // The periods of the held box, where the drag has them.
    val movedPeriods =
        periodDrag?.let { drag ->
            val hourPx = with(density) { hourHeight.toPx() }
            val deltaMillis = if (hourPx > 0f) ((drag.deltaPx / hourPx) * 3_600_000f).toLong() else 0L
            heldPeriods.firstOrNull { periodSegmentKey(it) == drag.key }?.records?.mapNotNull { period ->
                // Where the line leaves it ([LocalPeriodAtLine]): cut at a mode-1 line, gone as its end reaches it.
                periodDragBounds(period, drag.edge, deltaMillis)
                    ?.let { periodAtLine(period.restrictiveKind, it) }
                    ?.let { period to it }
            }
        }.orEmpty()
    // The held box, where the line has cut it: drawn over what is left of it rather than where the hand has it.
    val heldCut =
        periodDrag?.let { drag ->
            val hourPx = with(density) { hourHeight.toPx() }
            val deltaMillis = if (hourPx > 0f) ((drag.deltaPx / hourPx) * 3_600_000f).toLong() else 0L
            val period = heldPeriods.firstOrNull { periodSegmentKey(it) == drag.key }?.records?.singleOrNull()
            val raw = period?.let { periodDragBounds(it, drag.edge, deltaMillis) } ?: return@let null
            val left = periodAtLine(period.restrictiveKind, raw)
            if (left == raw) return@let null
            fun hour(millis: Long) = ((millis - midnightMillis) / 3_600_000f).coerceIn(0f, slice.lengthHours)
            HeldPeriodCut(drag.key, left?.let { hour(it.startEpochMillis) to hour(it.endEpochMillis) }?.takeIf { it.second > it.first })
        }
    // What these derive from an instant is placed from [midnightMillis] — the slice's origin — but not cut to the
    // slice: [inSliceLength] does that, so nothing they draw is taller than the row.
    fun PlacedRecord.inSliceLength(): PlacedRecord =
        if (slice.isWholeDay) this else inSlice(DaySlice(0f, slice.lengthHours))
    val liveRecords =
        dragPreview?.let { blocksForBlockDrag(effRecords, it.key, it.range, it.shareWidth, midnightMillis).map { r -> r.inSliceLength() } }
            ?: if (movedPeriods.isEmpty()) effRecords
            else blocksForPeriodDrag(effRecords, movedPeriods, midnightMillis, refuses).map { it.inSliceLength() }
    // The period boxes as DRAWN: at rest but while a task block is dragged over one that refuses it. The
    // gesture half keeps reading [drawnPeriods] — those nodes hold a press and must not change under it.
    val shownPeriods =
        dragPreview?.let { preview ->
            effRecords.firstOrNull { calendarBlockKey(it) == preview.key }?.let { dragged ->
                periodSegments(
                    periodsForBlockDrag(
                        periodRecords, effRecords, sleepBands, dragged, preview.range, midnightMillis, refuses,
                    ).map { it.inSliceLength() },
                )
            }
        } ?: drawnPeriods
    // The layer bands as DRAWN: at rest but while a task block is dragged — the layers give way under it live, as
    // the release will leave them, and grow back where it was (the cut is taken from the bands at rest).
    val shownLayerBands =
        dragPreview?.let { preview ->
            layerBandsAroundPlaced(
                restLayerBands,
                placedPanelSpans(effRecords, preview.key to preview.range, screenBreakMarkers, refuses),
                periodKindConfig, refuses, midnightMillis,
            ).map { it.inSliceLength() }
        } ?: layerBands

    // Epoch millis at a vertical pixel offset within this 24-hour column. [currentHourHeightPx], never
    // `hourHeight`: this is called from the gesture closure, which outlives a zoom (above) — and it is what
    // anchors "add…", so a stale scale would lay the new thing at an hour nobody pointed at.
    fun millisAt(offsetY: Float): Long {
        val hours = (pressHour(offsetY, currentHourHeightPx) + currentSliceOrigin).coerceIn(0f, 23.999f)
        val hour = hours.toInt()
        val minute = ((hours - hour) * 60f).toInt().coerceIn(0, 59)
        return LocalDateTime(day.year, day.month, day.day, hour, minute)
            .toInstant(tz)
            .toEpochMilliseconds()
    }

    /**
     * The instant under [offsetY] to the SECOND — what "edit…" asks the timeline about (anomaly 2026-10-11: a
     * right-click on a break right after the now line listed the task before the line, because [millisAt] names the
     * MINUTE the press is in, and that minute began before the line). [millisAt] stays the instant something is laid
     * at: a block added from a click starts on a minute.
     */
    fun exactMillisAt(offsetY: Float): Long {
        val seconds =
            ((pressHour(offsetY, currentHourHeightPx).toDouble() + currentSliceOrigin) * 3600.0).toInt().coerceIn(0, 24 * 3600 - 1)
        return LocalDateTime(day.year, day.month, day.day, seconds / 3600, seconds % 3600 / 60, seconds % 60)
            .toInstant(tz)
            .toEpochMilliseconds()
    }

    // PRD §8: the block whose vertical span contains [offsetY], if any (topmost wins).
    fun blockAt(offsetY: Float): PlacedRecord? =
        currentRecords.lastOrNull { pressSpans(it, offsetY, currentHourHeightPx) }

    /**
     * PRD §8: **EVERYTHING the cursor is on at [offsetY]** — what the "edit…" chooser is built from.
     *
     * The menu used to take one target, the top-most block, which is the whole reason the chooser exists: a
     * point on the timeline carries as many truths as are drawn there (a task panel inside a restrictive
     * period under a layer, with a reminder tag on it), and each of them has an editor. So this collects
     * them all and [calendarEditChoices] is what orders them — this function selects, it does not rank.
     *
     * The two zero-duration markers are hit on their DRAWN rectangle, not on their instant: a reminder tag
     * and a ring are a fixed height however long the thing they mark lasts, and both are pushed downward by
     * their own stacking sweeps ([reminderTagPlacements], [alarmPlacements]) — so the drawn position is the
     * only one a click can mean. Both sweeps are read here rather than recomputed, for the same reason the
     * bubble reads them: a second copy is how the menu would start offering a ring the calendar draws
     * somewhere else.
     */
    fun menuHitsAt(offsetY: Float): List<PlacedRecord> {
        // Every one of these is read LIVE: the closure that calls this outlives a zoom, and a press converted
        // at the previous zoom's scale lands on an hour the user never pressed (see [currentHourHeightPx]).
        fun spans(r: PlacedRecord) = pressSpans(r, offsetY, currentHourHeightPx)
        val markerHeightPx = currentReminderHeightPx
        val ringHeightPx = currentRingHeightPx
        return buildList {
            currentRecords.filter(::spans).let(::addAll)
            currentPeriodHits.filter(::spans).let(::addAll)
            currentSleepBands.filter(::spans).let(::addAll)
            currentReminderPlacements.forEach { (tag, y) ->
                val top = with(density) { y.toPx() }
                if (offsetY >= top && offsetY <= top + markerHeightPx) add(tag)
            }
            currentAlarmPlacements.forEach { (ring, y) ->
                val top = with(density) { y.toPx() }
                if (offsetY >= top && offsetY <= top + ringHeightPx) add(ring)
            }
        }
    }

    // The Search window's "Drag on the calendar" ([CalendarElementDrag]): this column lends it the instant a point of
    // the window is on it, the blocks it draws and the blocks' one release. What it holds is drawn by `App`, as the
    // calendar a release would leave.
    val elementDrag = LocalCalendarElementDrag.current
    var columnCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val currentColumnCoords = rememberUpdatedState(columnCoords)
    val currentAllRecords = rememberUpdatedState(records)
    val currentMillisAt = rememberUpdatedState(::millisAt)
    // …and it tells `App` the block IT holds — a period box or band, a task panel being moved or resized — EXACTLY
    // where the hand has it, which is where its release would put it. The calendar is then drawn as that release
    // would leave it ([LocalHeldCalendarRecords]): held and released look the same. Never rounded (it was, to the
    // minute, until 2026-10-07): where the block stands is part of the scheduler's input, so a block moved by a
    // pixel is another input and the scheduler runs on it again — and a release does not round either.
    val heldByThisColumn =
        movedPeriods.singleOrNull()?.let { (period, at) -> CalendarElementDrag.Held(period, at, allowOverlap = true) }
            ?: dragPreview?.let { preview ->
                effRecords.firstOrNull { calendarBlockKey(it) == preview.key }
                    ?.let { CalendarElementDrag.Held(it, preview.range, preview.shareWidth) }
            }
    var toldHeld by remember { mutableStateOf(false) }
    SideEffect {
        elementDrag.commitBounds = releaseBounds
        elementDrag.commitWidths = releaseWidths
        if (heldByThisColumn != null) {
            if (elementDrag.heldInCalendar != heldByThisColumn) elementDrag.heldInCalendar = heldByThisColumn
            toldHeld = true
        } else if (toldHeld) {
            elementDrag.heldInCalendar = null
            toldHeld = false
        }
    }
    // A column that leaves while it holds something (the calendar closed under the press) holds nothing any more.
    androidx.compose.runtime.DisposableEffect(elementDrag) {
        onDispose { if (toldHeld) elementDrag.heldInCalendar = null }
    }
    androidx.compose.runtime.DisposableEffect(elementDrag, dayMidnightMillis) {
        val lent =
            CalendarElementDrag.Column(
                timeAt = { windowPosition ->
                    currentColumnCoords.value?.takeIf { it.isAttached }?.let { coords ->
                        val local = coords.windowToLocal(windowPosition)
                        if (local.x >= 0f && local.x < coords.size.width) currentMillisAt.value(local.y) else null
                    }
                },
                records = { currentAllRecords.value },
            )
        elementDrag.columns[dayMidnightMillis] = lent
        elementDrag.strips[lent] = lent.timeAt
        onDispose {
            elementDrag.strips.remove(lent)
            if (elementDrag.columns[dayMidnightMillis] === lent) elementDrag.columns.remove(dayMidnightMillis)
        }
    }

    // The boundaries [handles] as one held side: the widths with the pointer moved across, as their handle gives them.
    fun sideOf(handles: List<WeightHandle>): CalendarElementDrag.Side? {
        // One press holds one boundary, or boundaries of one kind: the first says which.
        val stated = handles.firstOrNull()?.stated ?: return null
        val held = handles.filter { it.stated == stated }
        return CalendarElementDrag.Side(
            widthsFor = { movedPx ->
                val widthPx = currentColumnCoords.value?.size?.width?.toFloat() ?: 0f
                if (widthPx <= 0f) null
                else WidthDrag(buildMap {
                    held.forEach { handle ->
                        val fraction = handle.boundaryFraction + movedPx / widthPx
                        val eps = handle.pairWeight * 0.05
                        val wLeft = (fraction * handle.totalWeight - handle.leftSumWeight).coerceIn(eps, handle.pairWeight - eps)
                        handle.leftIds.forEach { put(it, wLeft) }
                        handle.rightIds.forEach { put(it, handle.pairWeight - wLeft) }
                    }
                }, stated)
            },
            draw = { weightDrag = it },
        )
    }
    fun sideOfEdits(edits: List<DragEdit>) = sideOf(edits.mapNotNull { it.side }.distinctBy { it.key }.map { it.handle })
    // Takes hold of [edits], held at [anchorMillis]: all of them through the one held drag ([CalendarElementDrag]).
    fun holdEdits(edits: List<DragEdit>, anchorMillis: Long) {
        val (held, edges, sticks) = dragHeldOf(edits, emptyMap())
        val hourPx = currentHourHeightPx
        val stickMillis = if (hourPx > 0f) ((with(density) { DRAG_STICK_DP.toPx() } / hourPx) * 3_600_000f).toLong() else 0L
        elementDrag.begin(held, anchorMillis, edges, sticks, stickMillis, side = sideOfEdits(edits))
    }
    dragChoice?.let { choice ->
        // What the user checks or unchecks in P, or says of a row by its arrow: the drag they did, rewritten.
        LaunchedEffect(choice) {
            androidx.compose.runtime.snapshotFlow { choice.checked to choice.options }.drop(1).collect { (_, options) ->
                val (held, edges, sticks) = dragHeldOf(choice.checkedEdits, options)
                choice.drag?.let { elementDrag.change(it, held, edges, sticks, sideOfEdits(choice.checkedEdits)) }
            }
        }
    }
    // What this column holds by a gesture of its own, for Ctrl to pause ([CalendarElementDrag.Own]). A ring and a tag say
    // theirs themselves.
    var toldOwn by remember { mutableStateOf(false) }
    SideEffect {
        val handle = heldHandle
        val one = heldByThisColumn
        val moved = movedPeriods.ifEmpty { one?.let { listOf(it.block to it.range) }.orEmpty() }
        val mine =
            when {
                elementDrag.drag != null || releasedDrag != null -> null
                handle != null -> CalendarElementDrag.Own(emptyList(), null, false, 0L, sideOf(listOf(handle.first)), handle.second, ::dropOwnDrag)
                moved.isNotEmpty() -> {
                    val (block, range) = moved.first()
                    val top = range.startEpochMillis - block.fullStartMillis
                    val bottom = range.endEpochMillis - block.fullEndMillis
                    val edge = if (top == 0L && bottom != 0L) CalendarEdge.End else if (bottom == 0L && top != 0L) CalendarEdge.Start else null
                    CalendarElementDrag.Own(
                        moved.map { it.first }, edge, one?.allowOverlap == true, if (edge == CalendarEdge.End) bottom else top, null, 0f, ::dropOwnDrag,
                    )
                }
                else -> null
            }
        if (mine != null || toldOwn) elementDrag.own = mine
        toldOwn = mine != null
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { columnCoords = it }
            .fillMaxHeight()
            .background(if (isToday) CalColors.today.copy(alpha = 0.4f) else Color.Transparent)
            .border(width = 0.5.dp, color = CalColors.grid)
            // PRD §8: right-click (desktop) or a touch double-tap-and-release (phone) opens the
            // contextual menu. On a task block it offers "Edit"/"Remove" (+ "move" and the panel info on
            // touch); on empty space it offers the "add" actions. The whole column owns this so the menu
            // choice is a reliable hit-test (no fragile cross-node pointer-consumption ordering). The
            // same handler runs the menu-armed "move" drag (phone), previewing through [dragPreview].
            //
            // User rule 2026-10-02: **a drag the menu's "resume drag" handed back to the pointer** is carried
            // on here, with no button held: the block follows the pointer, a click releases it (the release
            // commits, as the original drag's would have) and another right-click opens the menu again. It
            // runs on the INITIAL pass and consumes, so that while a block is being carried no block, period
            // or marker under the pointer takes the click that is meant to drop it.
            // User rule 2026-10-11: while a field of another window waits for an instant ([CalendarElementDrag.
            // instantPick]), a press on the column IS that instant — on the INITIAL pass and consumed, so no block,
            // period or marker under the pointer takes it. A right-click gives the pick up.
            .pointerInput(day) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pick = elementDrag.instantPick ?: continue
                        if (event.type == PointerEventType.Scroll) continue
                        event.changes.forEach { it.consume() }
                        if (event.type != PointerEventType.Press) continue
                        elementDrag.instantPick = null
                        if (event.buttons.isSecondaryPressed) continue
                        val change = event.changes.firstOrNull() ?: continue
                        pick(currentMillisAt.value(change.position.y))
                    }
                }
            }
            .pointerInput(day) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val held = heldDrag?.takeIf { it.following } ?: continue
                        // The wheel still scrolls the grid under a carried block.
                        if (event.type == PointerEventType.Scroll) continue
                        val change = event.changes.firstOrNull() ?: continue
                        event.changes.forEach { it.consume() }
                        if (event.buttons.isSecondaryPressed) {
                            heldDrag = held.copy(following = false, menuAt = change.position)
                            continue
                        }
                        val y = change.position.y
                        val carried = held.copy(
                            dragPx = held.dragPx + (held.lastY?.let { y - it } ?: 0f),
                            lastY = y,
                            pressed = held.pressed || event.type == PointerEventType.Press,
                        )
                        val scale = currentHourHeightPx
                        val key = calendarBlockKey(carried.record)
                        val bounds =
                            draggedBlockBounds(
                                carried.record,
                                carried.edge,
                                if (scale <= 0f) 0L else ((carried.dragPx / scale) * 3_600_000f).toLong(),
                                carried.armed,
                                currentAllBlocks.filter { it.first != key }.map { it.second },
                                refusingBreaks(carried.record, currentBreakMarkers, currentRefuses),
                            )
                        val overlaps = blockGestureOverlaps(carried.armed)
                        if (carried.pressed && event.type == PointerEventType.Release) {
                            heldDrag = null
                            dragPreview = null
                            currentOnCommitBounds(carried.record, bounds.startEpochMillis, bounds.endEpochMillis, overlaps)
                        } else {
                            heldDrag = carried
                            dragPreview = BlockDragPreview(key, bounds, shareWidth = overlaps)
                        }
                    }
                }
            }
            // `docs/scheduler/calendar_requirements.md` § drag in the calendar (user 2026-12-20): **the press arbiter.**
            // A press asks what it could take hold of here — every bound and block under it ([dragEditsAt]) — before any
            // block's own gesture does, on the INITIAL pass. One thing (or one bound among blocks): it is dragged, and
            // where the block that would win the hit test is not that thing (a period's bound under a task panel), it is
            // dragged from here, consumed. An ambiguity: its default option is dragged and P opens
            // ([CalendarDragChoiceMenu]), in which what is checked rewrites the drag ([CalendarElementDrag.change]).
            .pointerInput(day) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Press) continue
                        elementDrag.onPress()
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type == PointerType.Touch || elementDrag.instantPick != null || heldDrag != null) continue
                        dragChoice = null
                        if (elementDrag.drag != null || periodDrag != null || dragPreview != null) continue
                        if (event.buttons.isSecondaryPressed || change.isConsumed) continue
                        val pos = change.position
                        // What P is to ask of this press, where it is ambiguous.
                        var asked: DragChoiceState? = null
                        val hourPx = currentHourHeightPx
                        val widthPx = currentColumnCoords.value?.size?.width?.toFloat() ?: continue
                        // A ring or a reminder tag is reached at its own instant: its press is its own.
                        val onMarker =
                            currentReminderPlacements.any { (_, y) -> with(density) { y.toPx() }.let { pos.y in it..it + currentReminderHeightPx } } ||
                                currentAlarmPlacements.any { (_, y) -> with(density) { y.toPx() }.let { pos.y in it..it + currentRingHeightPx } } ||
                                currentBreakMarkers.any { pos.y in it.startHour * hourPx..maxOf(it.endHour * hourPx, it.startHour * hourPx + with(density) { SCREEN_BREAK_MIN_HEIGHT.toPx() }) }
                        if (onMarker) continue
                        val (targets, sides) = calendarDragTargets(
                            currentRecords, currentDrawnPeriods, currentSleepSegments, currentBreakMarkers, currentRefuses,
                            hourPx, widthPx, with(density) { RESIZE_EDGE_DP.toPx() }, with(density) { WEIGHT_HANDLE_WIDTH.toPx() } / 2f,
                            titlePx = { with(density) { stackTitleHeight(it).toPx() } }, tailPx = with(density) { STACK_TAIL_DP.toPx() },
                        )
                        val found = dragEditsAt(pos.x, pos.y, targets, sides, dragNearPx(density.density))
                        val edits: List<DragEdit> = when (val choice = chooseDrag(found)) {
                            DragChoice.None -> null
                            is DragChoice.Immediate -> {
                                // The thing the hit test gives the press anyway takes it by its own gesture (the
                                // double-click to its editor included): a task panel's, a side's, or the only thing here.
                                val chosen = choice.edits.first().target
                                val natural = chosen.taskPanel || choice.edits.any { it.side != null } ||
                                    found.none { it.exact && it.target.key != chosen.key }
                                if (natural) null else choice.edits
                            }
                            // *"…a pop-up window P opens … The drag is not cancelled, as it is done with the
                            // default option checked in P."*
                            is DragChoice.Ambiguous ->
                                DragChoiceState(choice.exact, choice.near, pos).also { asked = it }.checkedEdits
                        } ?: continue
                        event.changes.forEach { it.consume() }
                        // The held edits follow the pointer: the vertical ones through the one held drag
                        // ([CalendarElementDrag], drawn by `App` as their release would leave the calendar), a side between
                        // two panels sharing the width by the weights, as its handle does.
                        holdEdits(edits, exactMillisAt(pos.y))
                        val mine = elementDrag.drag
                        fun toWindow(at: Offset) = currentColumnCoords.value?.takeIf { it.isAttached }?.localToWindow(at)
                        // (told where it began, for a side's way across)
                        toWindow(pos)?.let(elementDrag::moveTo)
                        onLockScroll(true)
                        var released = false
                        var moved = false
                        try {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                e.changes.forEach { it.consume() }
                                val c = e.changes.firstOrNull { it.id == change.id } ?: e.changes.firstOrNull() ?: break
                                // Paused by Ctrl, or resumed since ([calendarDragPointer]): this press holds it no more.
                                if (elementDrag.drag === mine && !elementDrag.resumed) {
                                    if (e.buttons.isSecondaryPressed) break
                                    if (!moved && (c.position - pos).getDistance() > viewConfiguration.touchSlop) {
                                        moved = true
                                        asked?.let { p ->
                                            p.drag = mine
                                            dragChoice = p
                                        }
                                    }
                                    // An ambiguous press drags once it has moved: let go where it was made, it is a click.
                                    if (moved || asked == null) toWindow(c.position)?.let(elementDrag::moveTo)
                                }
                                if (!c.pressed) {
                                    released = true
                                    break
                                }
                            }
                        } finally {
                            onLockScroll(false)
                            if (elementDrag.drag === mine && !elementDrag.resumed) {
                                if (released) elementDrag.release()
                                else {
                                    elementDrag.cancel()
                                    dragChoice = null
                                }
                            }
                        }
                    }
                }
            }
            .pointerInput(day) {
                var tapUpAtMs = 0L
                var tapPos = Offset.Zero
                var pressPos = Offset.Zero
                var pressAtMs = 0L
                var pressMoved = false
                var moveStartY = 0f
                var movePlaced: TaskTimeRange? = null
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        // User rule 2026-10-02: a right-click DURING a block drag suspends it. The block's
                        // own gesture (a descendant, so it ran first) has just set [heldDrag]; this is that
                        // same event, and it is where the pointer is in the column — so the "cancel" /
                        // "resume drag" menu opens here. While a drag is held nothing else of this handler
                        // runs: the ordinary menu belongs to a press that is not in the middle of a drag.
                        val held = heldDrag
                        if (held != null) {
                            if (held.menuAt == null && !held.following) {
                                event.changes.firstOrNull()?.let { heldDrag = held.copy(menuAt = it.position) }
                            }
                            continue
                        }
                        if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                            val change = event.changes.firstOrNull() ?: continue
                            change.consume()
                                        menuHits = menuHitsAt(change.position.y)
                            menuBranch = emptyList()
                            menuOffset = change.position
                            menuFromTouch = false
                            continue
                        }
                        val touch = event.changes.singleOrNull()?.takeIf { it.type == PointerType.Touch }
                        // PRD §8 (phone) "move": while armed, a touch drag moves the block (snapped live
                        // like a desktop drag) and the release commits; a bare tap cancels the mode.
                        val moving = movePending
                        if (moving != null && touch != null) {
                            val hourHeightPx = currentHourHeightPx
                            when (event.type) {
                                PointerEventType.Press -> {
                                    moveStartY = touch.position.y
                                    movePlaced = null
                                    onLockScroll(true)
                                    touch.consume()
                                }
                                PointerEventType.Move -> {
                                    val placed =
                                        draggedBlockBounds(
                                            moving,
                                            edge = null,
                                            (((touch.position.y - moveStartY) / hourHeightPx) * 3_600_000f).toLong(),
                                            armed = false,
                                            others = emptyList(),
                                            refused = refusingBreaks(moving, currentBreakMarkers, currentRefuses),
                                        )
                                    movePlaced = placed
                                    dragPreview = BlockDragPreview(calendarBlockKey(moving), placed, shareWidth = true)
                                    touch.consume()
                                }
                                PointerEventType.Release -> {
                                    movePlaced?.let {
                                        currentOnCommitBounds(
                                            moving, it.startEpochMillis, it.endEpochMillis, true,
                                        )
                                    }
                                    movePlaced = null
                                    endDragPreview()
                                    movePending = null
                                    onLockScroll(false)
                                    touch.consume()
                                }
                            }
                            continue
                        }
                        // PRD §8 (phone): double tap AND release → contextual menu. The zoom gesture
                        // (double-tap-drag, handled by the week viewport) consumes its events, so a
                        // consumed release never opens the menu.
                        if (touch != null) {
                            when (event.type) {
                                PointerEventType.Press -> {
                                    pressPos = touch.position
                                    pressAtMs = touch.uptimeMillis
                                    pressMoved = false
                                }
                                PointerEventType.Move -> {
                                    if ((touch.position - pressPos).getDistance() > viewConfiguration.touchSlop) {
                                        pressMoved = true
                                    }
                                }
                                PointerEventType.Release -> {
                                    val cleanTap = !pressMoved && !touch.isConsumed &&
                                        touch.uptimeMillis - pressAtMs <= viewConfiguration.longPressTimeoutMillis
                                    if (cleanTap &&
                                        touch.uptimeMillis - tapUpAtMs <= viewConfiguration.doubleTapTimeoutMillis &&
                                        (touch.position - tapPos).getDistance() <= viewConfiguration.touchSlop * 4
                                    ) {
                                        menuHits = menuHitsAt(touch.position.y)
                                        menuBranch = emptyList()
                                        menuOffset = touch.position
                                        menuFromTouch = true
                                        tapUpAtMs = 0L
                                    } else {
                                        tapUpAtMs = if (cleanTap) touch.uptimeMillis else 0L
                                        tapPos = touch.position
                                    }
                                }
                            }
                        } else if (event.changes.count { it.pressed } >= 2) {
                            tapUpAtMs = 0L
                        }
                    }
                }
            },
    ) {
        // A sliced row ([DaySlice]) draws its lines at the hours and graduations of the DAY, from the slice's origin
        // and down to the second; a whole-day row as it always has.
        val tickSeconds = if (slice.isWholeDay) calendarTickMinutes(hourHeight) * 60 else calendarTickSeconds(hourHeight)
        val tickMinutes = tickSeconds / 60
        if (!slice.isWholeDay) {
            val faint = CalColors.grid.copy(alpha = 0.4f)
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val hourPx = hourHeight.toPx().toDouble()
                    for (second in graduationSeconds(slice.originHour, slice.endHour, tickSeconds)) {
                        val y = ((second / 3600.0 - slice.originHour) * hourPx).toFloat()
                        if (second % 3600 == 0) drawLine(CalColors.grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                        else drawLine(faint, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                },
            )
        } else {
        // Hour grid lines.
        Column(Modifier.fillMaxSize()) {
            for (hour in 0..23) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(hourHeight)
                        .border(width = 0.5.dp, color = CalColors.grid),
                )
            }
        }
        }
        // PRD §8 graduation: once zoomed in, faint sub-hour lines at the current tick (every 30/15/10/5/1
        // min); the on-hour lines are already drawn above. One draw pass (cheap regardless of zoom).
        if (slice.isWholeDay && tickMinutes < 60) {
            val faint = CalColors.grid.copy(alpha = 0.4f)
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val stepPx = hourHeight.toPx() * (tickMinutes / 60f)
                    val ticksPerHour = 60 / tickMinutes
                    var i = 1
                    var y = stepPx
                    while (y <= size.height) {
                        if (i % ticksPerHour != 0) { // skip on-hour lines (drawn above)
                            drawLine(faint, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                        }
                        i++
                        y += stepPx
                    }
                },
            )
        }

        // PRD §8: hovering a LAYER has to pop its section too — but a layer is a non-interactive overlay,
        // and an idle past stretch draws no band at all any more, so on most of the timeline there would be
        // nothing under the cursor to report it. This bottom-most tiling is that pickup: it lies under every
        // panel, band and marker, so anything drawn above still wins its own hover and only the stretches
        // nothing else claims fall through to here. Culled to the visible window like everything else
        // (ADR 0009): a layer scrolled out of view emits no node.
        bubbleHoverZones(0f, slice.lengthHours, contextOverlays).forEach { zone ->
            if (zone.sections.isEmpty() || !onScreen(zone.top, zone.bottom)) return@forEach
            Box(
                Modifier
                    .offset(y = hourHeight * zone.top)
                    .fillMaxWidth()
                    .height(hourHeight * (zone.bottom - zone.top))
                    .calendarTitleHover(
                        zone.sections, hoverScope,
                        // The element under the cursor: the background element covering this stretch, the narrowest
                        // where several do; the column is none (docs/general/window_row.md § caller).
                        rowSpan = contextOverlays.filter { it.top <= zone.top && it.bottom >= zone.bottom }
                            .minByOrNull { it.bottom - it.top }
                            ?.let { with(density) { (hourHeight * it.top).toPx() to (hourHeight * it.bottom).toPx() } },
                    ),
            )
        }

        // PRD §8 contextual menu, anchored at the right-click position.
        //
        // **EVERY edit entry the menu used to carry is one "edit…" chooser** whose rows are whatever the
        // cursor is actually on, in the one order [calendarEditChoices] holds. The menu names THINGS now, not
        // editors: a point on the timeline carries as many truths as are drawn there, and "Edit" could only
        // ever reach the top-most block. "edit task" is a ROW of it (the first one) rather than an entry
        // beside it — an edit offered outside the chooser is an edit the ordering does not govern, and it was
        // also the one edit that read as being about the panel it sat under. What is left beside the chooser
        // is not editing: "go to task tree" navigates, "move" (phone) is a gesture, "add…" creates.
        // Two collapses keep it from being a click deeper than it has to be — a chooser of ONE row is not a
        // chooser, at either level: the row replaces "edit…" in the menu itself, and a lone restrictive
        // period is named by its kind rather than by a "restrictive period" row that would open a chooser of
        // one.
        //
        // **"Remove" is gone**: what a row opens is the editor of the thing it names, and the bin button
        // there is the one way to delete it. A menu entry that deleted whatever happened to be top-most had
        // the same defect "Edit" did, and one funnel for "get rid of this" is the point.
        val anchor = menuOffset
        fun closeMenu() { menuOffset = null; menuHits = emptyList(); menuBranch = emptyList() }
        // User 2026-12-05 (*"right-click in a calendar opens a pop-up window. Any window has an id."*): the menu has the id
        // its list has (the window it stands in, then its name — [OptionSearchMenu]'s), and comes back after a restart as
        // every pop-up left open does ([PopupMemory]): at the instant it was opened at, in the column showing that day,
        // what was pinned in it with it. Said when it opens and when it closes — never as it goes with the app.
        val popupMemory = LocalPopupMemory.current
        val menuId = embeddedSearchId("list:$CALENDAR_GRID_MENU")
        var menuKeptAt by remember { mutableStateOf<Long?>(null) }
        var restoredAnchor by remember { mutableStateOf<Offset?>(null) }
        LaunchedEffect(menuId) {
            val id = menuId ?: return@LaunchedEffect
            val kept = popupMemory?.takeMenu(id) { localOf(it, tz).date == day } ?: return@LaunchedEffect
            val at = localOf(kept.atMillis, tz)
            val hours = at.hour + at.minute / 60f + at.second / 3600f
            val y = (hours - currentSliceOrigin) * currentHourHeightPx
            menuHits = menuHitsAt(y)
            menuBranch = emptyList()
            menuFromTouch = false
            menuKeptAt = kept.atMillis
            restoredAnchor = Offset(kept.x, y)
            menuOffset = restoredAnchor
        }
        LaunchedEffect(menuOffset, menuId) {
            val id = menuId ?: return@LaunchedEffect
            val at = menuOffset
            if (at == null) {
                menuKeptAt?.let { popupMemory?.menuClosed(id, it) }
                menuKeptAt = null
                restoredAnchor = null
                return@LaunchedEffect
            }
            if (at == restoredAnchor) return@LaunchedEffect
            restoredAnchor = null
            val millis = exactMillisAt(at.y)
            menuKeptAt = millis
            popupMemory?.menuOpened(id, PopupMemory.KeptMenu(millis, at.x))
        }
        /** Open what [choice] names, or descend into its own chooser. */
        fun pickChoice(choice: CalendarEditChoice) {
            if (choice.children.isNotEmpty()) {
                menuBranch = choice.children
            } else {
                closeMenu()
                onEditChoice(choice)
            }
        }
        // User rule 2026-10-11: *"When the user right-clicks on the calendar, then right-clicks elsewhere, it must open
        // the right-click menu. Right now, it simply closes the previous one."* The press outside closes it AND goes on to
        // do what it was aimed at — a right-click opens the menu there. The menu registers itself with the app-root
        // observer ([ActionMenu]), once: a second registration here (anomaly 2026-11-21) was closed by the menu's own as
        // it opened, and the menu with it.
        // User rule 2026-11-21: *"Right-clicking in the calendar must open a search window with options such like 'add' or
        // 'edit'. Those two options open when hovered over windows to precise what to add or edit."* — each of the two
        // entries shows, hovered, the Search window it used to open as a window of the app ([CalendarMenuSearch]); a click
        // pins it ([HoverPopupRow]). Where no Search window can be drawn inside another (no `App`: a test), the click
        // opens it as a window, as before.
        val menuSearches = LocalEmbeddedSearch.current != null
        fun addEntry(at: Long): MenuAction =
            if (menuSearches) MenuAction("add…", hoverPopup = { CalendarMenuSearch(add = true, atMillis = at) }) {}
            else MenuAction("add…") { onAddAt(at) }
        fun editEntry(at: Long, hits: List<PlacedRecord>): MenuAction =
            if (menuSearches) MenuAction("edit…", hoverPopup = { CalendarMenuSearch(add = false, atMillis = at) }) {}
            else MenuAction("edit…") { onEditElementsAt(at, hits) }
        // User rule 2026-11-21: *"In the right-click menu of the calendar, add the option to select the day, and all the
        // other options for the calendar view. Remove them from the action section of the calendar element."* — the day
        // selector, the display and the locks, each shown hovered as the actions section drew it ([CalendarMenuPart]).
        // Only where `App` draws this calendar as a Search window's element: elsewhere there is no view to set.
        val calendarElement = LocalCalendarElement.current
        val removePastTasks = LocalRemovePastTasks.current
        fun viewEntries(): List<MenuAction> =
            if (calendarElement == null) emptyList()
            else CALENDAR_MENU_VIEW_PARTS.map { (label, part) -> MenuAction(label, hoverPopup = { CalendarMenuPart(calendarElement, part) }) {} }
        // User rule 2026-11-12: the menu is a Search window of its entries.
        // The entries, read while the menu is open alone.
        val calendarMenuActions: List<MenuAction> =
            if (anchor == null) {
                emptyList()
            } else {
                val hits = menuHits
                val branch = menuBranch
                val topMost = hits.lastOrNull()
                buildList {
                    // PRD §8 (phone): the panel info tops the touch contextual menu — a phone has no hover bubble. A row
                    // of its own, greyed: it names the task and its time, and does nothing.
                    if (menuFromTouch && topMost != null) {
                        add(MenuAction(SchedulerDomain.taskTitleLabel(topMost.title) + "  ·  " + placedTimeRange(topMost, tz), enabled = false, id = "element here") {})
                    }
                    if (branch.isNotEmpty()) {
                        // The "restrictive period" chooser, in place of the menu that opened it.
                        branch.forEach { child -> add(MenuAction(child.label, keepsOpen = true, id = "choices") { pickChoice(child) }) }
                    } else {
                        // PRD §8, user rule 2026-10-11: ONE entry, "edit…", whatever is under the cursor — one thing or
                        // several (the LAYER bands included, user rule 2026-10-01), it opens the Search window of what is
                        // there. A double-click on a block is a held drag (checked 2026-11-26), not an editor.
                        val layerHits = anchor.let { a -> layerBands.filter { pressSpans(it, a.y, currentHourHeightPx) } }
                        if (calendarThingsAt(hits, layerHits).isNotEmpty()) {
                            add(editEntry(exactMillisAt(anchor.y), hits))
                        }
                        // PRD §8 (phone): a touch drag scrolls the grid, so a block is moved by arming this entry and then
                        // dragging — the release commits. The generated sleep band is not a movable entity.
                        if (menuFromTouch && topMost != null && !topMost.sleep) add(MenuAction("move") { movePending = topMost })
                    }
                    // PRD §8: **one "add" entry**, anchored at the right-click time ([CalendarElementsWindow] answers what,
                    // of which kind, with which configuration; nothing is laid until its Save).
                    add(addEntry(millisAt(anchor.y)))
                    // The calendar's own view, after what acts on what is drawn — never inside a "restrictive period" chooser.
                    if (branch.isEmpty()) addAll(viewEntries())
                    // User 2026-12-22: "Remove every task in the past" — one unit, one Ctrl+Z.
                    if (branch.isEmpty() && removePastTasks != null) add(MenuAction("remove every past task") { removePastTasks() })
                }
            }
        val restored = anchor != null && anchor == restoredAnchor
        if (!restored) {
            ActionMenu(CALENDAR_GRID_MENU,
                open = anchor != null,
                onDismiss = { closeMenu() },
                actions = calendarMenuActions,
                offset = anchor?.let { with(density) { DpOffset(it.x.toDp(), it.y.toDp()) } } ?: DpOffset.Zero,
                // Beside the right-click, not beside the whole day column the menu is declared in (user rule 2026-10-14): the
                // desktop's menu opens from the pointer; elsewhere the offset says where it was.
                atPointer = true,
            )
        } else {
            // Brought back after a restart: no pointer was there, so it hangs from a point at the right-click's place.
            Box(Modifier.offset { IntOffset(anchor!!.x.roundToInt(), anchor.y.roundToInt()) }.size(1.dp)) {
                ActionMenu(CALENDAR_GRID_MENU, open = true, onDismiss = { closeMenu() }, actions = calendarMenuActions)
            }
        }
        // User rule 2026-10-02: the menu a right-click opens DURING a block drag. The drag is suspended, not
        // ended — the preview stays where it was and nothing is saved — and the two rows are the two things
        // that can be said about it. Dismissing the menu without choosing takes the drag back up: that loses
        // nothing, where treating it as "cancel" would throw the drag away on a stray click.
        fun resumeHeldDrag() {
            heldDrag = heldDrag?.copy(menuAt = null, following = true, lastY = null, pressed = false)
        }
        val heldMenuAt = heldDrag?.menuAt
        // User rule 2026-11-12: the menu is a Search window of its entries.
        ActionMenu("calendar held drag menu",
            open = heldMenuAt != null,
            onDismiss = { resumeHeldDrag() },
            actions = listOf(
                MenuAction("cancel") { heldDrag = null; dragPreview = null },
                MenuAction("resume drag") { resumeHeldDrag() },
            ),
            offset = heldMenuAt?.let { with(density) { DpOffset(it.x.toDp(), it.y.toDp()) } } ?: DpOffset.Zero,
            atPointer = true,
        )
        // `calendar_requirements.md` § drag in the calendar: P, at the press that was ambiguous. Closed by a press outside
        // it, or Escape; what it said is in the drag already.
        val choice = dragChoice
        CalendarDragChoiceMenu(
            choice, tz,
            offset = choice?.at?.let { with(density) { DpOffset(it.x.toDp(), it.y.toDp()) } } ?: DpOffset.Zero,
            onDismiss = { dragChoice = null },
        )
        // PRD §8: **the period boxes' GESTURE, emitted UNDER the panels** — the other half of the drawing
        // further down, which is emitted OVER them.
        //
        // The split is forced and it is the rule "a cursor shape rides the hover tile; it is never a lid over
        // it", read for a press instead of for a hover. A period box is FULL WIDTH now, so an interactive box
        // drawn over the panels would be a lid over every one of them: no task panel inside a period could be
        // hovered, clicked, dragged or right-clicked again. Under them, the hit test says the right thing by
        // itself — a press on a task panel moves the task panel, a press on the part of the period no panel
        // covers moves the period — and the MARKING still has to be drawn on top, because a task resilient to
        // the kind is drawn straight through the period and would otherwise hide the statement covering it.
        (drawnPeriods + sleepSegments).forEach { segment ->
            if (!onScreen(segment.startHour, segment.endHour)) return@forEach
            PeriodSegmentGesture(
                segment = segment,
                hourHeight = hourHeight,
                followsLine = ::followsLine,
                lineDriftHours = lineDriftHours,
                drag = periodDrag,
                onDragChange = { periodDrag = it },
                atLine = periodAtLine,
                onCommitBounds = onCommitBounds,
                onLockScroll = onLockScroll,
                onResizingEdge = onResizingEdge,
                // What the box hides from the bubble. It is a pointer-input node, so it wins the hit test
                // against the column-wide pickup underneath it and those tiles stop reporting — the same
                // debt a §14 tag owes, and the reason this list is passed rather than assumed empty.
                overlays = contextOverlays,
                hoverScope = hoverScope,
            )
        }
        // PRD §8 (uniform blocks): every period — task record, scheduled "to do now", or manual entry
        // — renders as the same interactive block (click+drag to move, grab an edge to resize). The
        // right-click Edit/Remove menu is owned by the day column (above). Auto blocks convert to a
        // manual entry on first edit (handled by the callbacks in App), so there is no difference.
        // PRD §8 Overlap Mode: split each block into horizontal slices so overlapping panels share the
        // column width (only over the overlapping sub-range). A non-overlapping block yields one
        // full-width slice = the original look.
        // Cached on the records themselves: this column recomposes for every state change App's body sees
        // (a keystroke in the task tree included), and the slicing is a pure function of the blocks — so
        // recomputing it is work bought and thrown away. The key is the block list, which is exactly the
        // input [overlapLayout] reads, so a cached answer can never be a stale one.
        // PRD §15 (user rule 2026-10-02): and a screen break cuts a HOLE in every task block it refuses —
        // in the drawing only ([layoutWithBreakHoles]), so the pieces are still one block to the hand.
        // calendar_requirements.md § width sharing: and a block above another leaves its title and its end to see, which
        // is a height of text — so it follows the zoom, where there is such a block at all ([panelLayout]).
        fun placed(records: List<PlacedRecord>) =
            panelLayout(records, screenBreakMarkers, refuses, hourHeight.value, { stackTitleHeight(it).value }, STACK_TAIL_DP.value)
        val stacked = remember(effRecords) { overlapLayout(effRecords).isStacked() }
        val layout = remember(effRecords, screenBreakMarkers, refuses, if (stacked) hourHeight else null, showsDayDate) { placed(effRecords) }
        val drawnRecords = remember(effRecords, layout) { blocksFromTheLowest(effRecords, layout) }
        // User rule 2026-10-01: what of this column crosses a task panel, which the panel redraws over itself in the
        // colour of highest contrast with its task's ([PanelDecor]) — the same markings, outlines and lines the
        // column draws under the panels below. Held on what it reads, so a keystroke elsewhere costs nothing.
        val panelDecor = remember(sleepBands, shownPeriods, shownLayerBands, periodKindConfig, tickSeconds, slice.originHour) {
            val sleepDrawingsForPanels = periodKindConfig.boxDrawings(PeriodKinds.SLEEP)
            PanelDecor(
                bands =
                    sleepBands.mapNotNull { band ->
                        outlineColor(band.outline)?.let {
                            PanelDecorBand(band.startHour, band.endHour, sleepDrawingsForPanels, outlined = !outlineOnTop(band.outline))
                        }
                    } +
                        shownPeriods.map { segment ->
                            PanelDecorBand(
                                segment.startHour,
                                segment.endHour,
                                segment.records.flatMap { periodKindConfig.boxDrawings(it.restrictiveKind) }.distinct(),
                                outlined = periodSegmentOutline(segment).let { outlineColor(it) != null && !outlineOnTop(it) },
                            )
                        } +
                        shownLayerBands.map { band ->
                            val kind = if (band.layerFake) PeriodKinds.fakeLayerKind(band.layer!!) else PeriodKinds.layerKind(band.layer!!)
                            PanelDecorBand(band.startHour, band.endHour, listOf(periodKindConfig.drawing(kind)), outlined = false)
                        },
                tickSeconds = tickSeconds,
                originHour = slice.originHour,
            )
        }
        // PRD §8 Overlap Mode: the panels at their in-progress layout while a move/resize preview shows (the
        // dragged one substituted to its preview position) — what the preview overlay below draws, and what
        // the titles are placed for, so a title follows the panel being moved.
        val liveLayout =
            if (previewActive) {
                // The holes are cut from where the dragged block is NOW: they stay on the breaks.
                remember(liveRecords, screenBreakMarkers, refuses, hourHeight, showsDayDate) { placed(liveRecords) }
            } else {
                layout
            }
        val sideLayout = remember(screenBreakMarkers) { overlapLayout(screenBreakMarkers) }
        // The band labels — "Sleep", and every period in force over a drawn box ([periodSegmentLabel]).
        val bandLabels =
            sleepBands.map { Triple(it.startHour, it.endHour, "Sleep") } +
                shownPeriods.map { Triple(it.startHour, it.endHour, periodSegmentLabel(it)) }
        // PRD §8: **where every text of this column is written** — the one answer, for the panel titles, the
        // period labels and the break names alike ([calendarLabelSlots]). Recomputed whenever anything it
        // reads moves (a drag preview, a record the now-line carries, the zoom), so a text is always placed
        // for where its element is now.
        val labelSlots =
            remember(
                liveRecords, liveLayout, screenBreakMarkers, sideLayout, bandLabels, sleepBands, shownPeriods,
                reminderPlacements, alarmPlacements, chipPlacements, hourHeight, showsDayDate, slice.originHour,
            ) {
                fun y(hour: Float) = (hourHeight * hour).value
                val labels = buildList {
                    screenBreakMarkers.forEach { marker ->
                        val key = calendarBlockKey(marker)
                        (sideLayout[key] ?: listOf(PanelSlice(marker.startHour, marker.endHour, 0f, 1f)))
                            .forEachIndexed { i, slice ->
                                add(
                                    CalendarLabelBox(
                                        key = Triple("break", key, i),
                                        top = y(slice.topHour),
                                        bottom = maxOf(y(slice.bottomHour), y(slice.topHour) + SCREEN_BREAK_MIN_HEIGHT.value),
                                        xStart = slice.xFraction,
                                        xEnd = slice.xFraction + slice.widthFraction,
                                        rank = CalendarBubbleSection.Kind.Break.rank,
                                        height = SCREEN_BREAK_LABEL_MIN_HEIGHT.value,
                                    ),
                                )
                            }
                    }
                    liveRecords.forEach { record ->
                        val key = calendarBlockKey(record)
                        // The title is written on the topmost slice only, and clipped to it.
                        val slice = liveLayout[key]?.firstOrNull() ?: PanelSlice(record.startHour, record.endHour, 0f, 1f)
                        add(
                            CalendarLabelBox(
                                key = "block" to key,
                                top = y(slice.topHour),
                                bottom = y(slice.bottomHour),
                                xStart = slice.xFraction,
                                xEnd = slice.xFraction + slice.widthFraction,
                                rank = CalendarBubbleSection.Kind.Task.rank,
                                height = CALENDAR_LABEL_SLOT.value,
                            ),
                        )
                    }
                    bandLabels.forEachIndexed { i, (start, end, _) ->
                        add(
                            CalendarLabelBox(
                                key = "band" to i,
                                top = y(start),
                                bottom = y(end),
                                xStart = 0f,
                                xEnd = 1f,
                                rank = CalendarBubbleSection.Kind.Sleep.rank,
                                height = CALENDAR_LABEL_SLOT.value,
                            ),
                        )
                    }
                }
                val obstacles = buildList {
                    // At the day's midnight, which is the top of the row only when the row starts there ([DaySlice]).
                    if (showsDayDate && slice.originHour == 0f) add(CalendarLabelObstacle(0f, DAY_DATE_BADGE_HEIGHT.value))
                    reminderPlacements.forEach { (_, top) ->
                        add(CalendarLabelObstacle(top.value, (top + REMINDER_TAG_HEIGHT).value))
                    }
                    alarmPlacements.forEach { (_, top) ->
                        add(CalendarLabelObstacle(top.value, (top + ALARM_MARKER_HEIGHT).value))
                    }
                    chipPlacements.forEach { (_, top) ->
                        add(CalendarLabelObstacle(top.value, (top + NOTIFICATION_CHIP_HEIGHT).value))
                    }
                    // The bottom line of every outlined period box: it is drawn across the column (and
                    // redrawn over a task panel, [PanelDecor]), so a text it would cross goes below it.
                    val line = USER_PLACED_BORDER_DP.value
                    fun bottomLine(endHour: Float, xStart: Float = 0f, xEnd: Float = 1f) =
                        add(CalendarLabelObstacle(y(endHour) - line, y(endHour), xStart, xEnd))
                    sleepBands.forEach { if (outlineColor(it.outline) != null) bottomLine(it.endHour) }
                    shownPeriods.forEach {
                        if (outlineColor(periodSegmentOutline(it)) != null) bottomLine(it.endHour)
                    }
                    screenBreakMarkers.forEach { marker ->
                        if (outlineColor(marker.outline) == null) return@forEach
                        (sideLayout[calendarBlockKey(marker)] ?: listOf(PanelSlice(marker.startHour, marker.endHour, 0f, 1f)))
                            .forEach { bottomLine(it.bottomHour, it.xFraction, it.xFraction + it.widthFraction) }
                    }
                }
                calendarLabelSlots(labels, obstacles)
            }
        // From the lowest to the highest, so the one above is drawn, and pressed, above.
        drawnRecords.forEach { record ->
            val key = calendarBlockKey(record)
            // Culled AFTER [overlapLayout] has seen the whole day: a block's width comes from what it
            // overlaps, so a partner scrolled out of view must still narrow the one on screen.
            if (key != gestureKey && !onScreen(record.startHour, record.endHour)) return@forEach
            val recordSlices = layout[key] ?: listOf(
                PanelSlice(record.startHour, record.endHour, xFraction = 0f, widthFraction = 1f),
            )
            val titleSlot = labelSlots["block" to key]
            CalendarBlock(
                record = record,
                slices = recordSlices,
                hourHeight = hourHeight,
                decor = panelDecor,
                // Every other block — everything but itself — so a non-overlap resize stops at them.
                others = allBlocks.filter { it.first != key }.map { it.second },
                refused = refusingBreaks(record, screenBreakMarkers, refuses),
                taskColor = record.taskId?.let { taskColors[it] },
                contextOverlays = contextOverlays,
                overlapArmed = overlapArmed,
                // Hide the resting (gesture-holding) slices while any move/resize preview overlay shows.
                previewActive = previewActive,
                onPreviewChange = { range, shareWidth ->
                    if (range == null) {
                        endDragPreview()
                    } else {
                        // A new drag: whatever an earlier release was waiting for is no longer what is shown.
                        releasedDrag = null
                        dragPreview = BlockDragPreview(key, range, shareWidth)
                    }
                },
                onHoldDrag = { edge, dragPx, armed -> heldDrag = HeldBlockDrag(record, edge, dragPx, armed) },
                onCommitBounds = onCommitBounds,
                onLockScroll = onLockScroll,
                onResizingEdge = onResizingEdge,
                hoverScope = hoverScope,
                tz = tz,
                onEditChoice = onEditChoice,
                // The title is written clear of every other text and marker of the column — below the day's
                // date badge, a reminder stack, a period's label that outranks or precedes it — and hidden
                // where the block has no room for it there ([calendarLabelSlots]).
                titleTopInset = titleSlot?.inset?.dp ?: 0.dp,
                titleVisible = titleSlot != null,
                titleMaxLines = titleSlot?.maxLines ?: 1,
                followsLine = ::followsLine,
                lineDriftHours = lineDriftHours,
            )
        }

        // PRD §8 Overlap Mode: draggable vertical edges between overlapping panels (re-divide width).
        // Overlaid above the slices at each shared boundary; a horizontal drag moves weight between the
        // two adjacent panels (the others' shares stay fixed), committed on release.
        val handles = remember(effRecords) { weightHandles(effRecords) }
        if (handles.isNotEmpty() && !previewActive) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val colWidth = maxWidth
                val colWidthPx = with(density) { colWidth.toPx() }
                val handleWidth = WEIGHT_HANDLE_WIDTH
                // The handle is drawn OVER the two panels it divides, so it is the thing the cursor is on
                // there: it owes them their hover bubble (a panel whose bubble died along every shared-width
                // edge would be the resize strips' bug by another route). Each half reports the neighbour it
                // covers — [BubbleOverlay]s built by the block's own [blockBubbleOverlays], never a second
                // reading of what a panel says.
                fun recordFor(ids: List<String>): PlacedRecord? = effRecords.firstOrNull { it.entryIds == ids }
                handles.forEach { handle ->
                    // Never culled while one is being dragged: the handle holds that gesture.
                    if (weightDrag == null && !onScreen(handle.topHour, handle.bottomHour)) return@forEach
                    Box(
                        modifier = Modifier
                            .offset(
                                x = colWidth * handle.boundaryFraction - handleWidth / 2,
                                y = hourHeight * handle.topHour,
                            )
                            .width(handleWidth)
                            .height(hourHeight * (handle.bottomHour - handle.topHour))
                            .pointerInput(handle.leftIds, handle.rightIds, handle.topHour, elementDrag.takenOver) {
                                var accumX = 0f
                                val halfPx = size.width / 2f
                                detectHorizontalDragGestures(
                                    onDragStart = { start ->
                                        onLockScroll(true)
                                        // Same split as the two hover halves below, read from the press:
                                        // the left half moves the left panel's right edge, and vice versa.
                                        onResizingEdge(weightHandleEdge(onLeftHalf = start.x < halfPx))
                                    },
                                    onDragEnd = {
                                        weightDrag?.let(onAdjustWeights)
                                        weightDrag = null
                                        heldHandle = null
                                        onLockScroll(false)
                                        onResizingEdge(null)
                                    },
                                    onDragCancel = {
                                        weightDrag = null
                                        heldHandle = null
                                        onLockScroll(false)
                                        onResizingEdge(null)
                                    },
                                ) { change, dragAmount ->
                                    change.consume()
                                    accumX += dragAmount
                                    heldHandle = handle to accumX
                                    val newFraction = handle.boundaryFraction + (if (colWidthPx > 0f) accumX / colWidthPx else 0f)
                                    val eps = handle.pairWeight * 0.05
                                    val wLeft = (newFraction * handle.totalWeight - handle.leftSumWeight)
                                        .coerceIn(eps, handle.pairWeight - eps)
                                    val wRight = handle.pairWeight - wLeft
                                    weightDrag =
                                        WidthDrag(
                                            buildMap {
                                                handle.leftIds.forEach { put(it, wLeft) }
                                                handle.rightIds.forEach { put(it, wRight) }
                                            },
                                            handle.stated,
                                        )
                                }
                            },
                    ) {
                        // The handle's two halves, each tiled over the neighbour it lies on: a resize
                        // cursor for the whole strip, the covered panel's own section stack for the bubble.
                        // The drag lives on the parent Box and the contextual menu on the day column — both
                        // ancestors of these tiles, so both still see every press.
                        //
                        // The half the pointer is on names the edge a press there would move: the left half
                        // lies over the LEFT panel, so it takes that panel's RIGHT edge, and the right half
                        // its neighbour's LEFT edge. This is also where "a panel at the far left of its
                        // column cannot be resized from the left" is visible — [weightHandles] emits a
                        // handle only BETWEEN two panels, so the column's own borders carry no strip, no
                        // shape, and no press that could resize a panel from the side facing them.
                        Row(Modifier.fillMaxSize()) {
                            listOf(
                                handle.leftIds to weightHandleEdge(onLeftHalf = true),
                                handle.rightIds to weightHandleEdge(onLeftHalf = false),
                            ).forEach { (ids, edge) ->
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    val covered = recordFor(ids)?.let {
                                        blockBubbleOverlays(it, handle.topHour, handle.bottomHour, tz)
                                    } ?: emptyList()
                                    CalendarHoverTiles(
                                        top = handle.topHour,
                                        bottom = handle.bottomHour,
                                        overlays = covered + contextOverlays,
                                        hourHeight = hourHeight,
                                        hoverScope = hoverScope,
                                        resizeStrips = listOf(
                                            CalendarResizeStrip(handle.topHour..handle.bottomHour, edge),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // PRD §8 Overlap Mode: live move/resize preview overlay — the panels at their in-progress layout
        // (the dragged one substituted to its preview position), sliced so overlaps share width side by
        // side as the drag happens. Purely visual; the resting slices underneath hold the gesture.
        //
        // **Drawn by the face a block at rest wears** ([CalendarPanelFace]) — its own second copy of the
        // drawing is what made a dragged panel turn pale: it kept the 30 % wash a panel had before task
        // colours were opaque, so the block read as a ghost of itself for as long as it was held.
        if (previewActive) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val colWidth = maxWidth
                blocksFromTheLowest(liveRecords, liveLayout).forEach { rec ->
                    if (!onScreen(rec.startHour, rec.endHour)) return@forEach
                    val recKey = calendarBlockKey(rec)
                    val recSlices = liveLayout[recKey]
                        ?: listOf(PanelSlice(rec.startHour, rec.endHour, xFraction = 0f, widthFraction = 1f))
                    recSlices.forEachIndexed { idx, slice ->
                        Box(
                            modifier = Modifier
                                .offset(x = colWidth * slice.xFraction, y = hourHeight * slice.topHour)
                                .width(colWidth * slice.widthFraction)
                                .height(hourHeight * (slice.bottomHour - slice.topHour))
                                .padding(horizontal = 1.dp),
                        ) {
                            val previewTitleSlot = labelSlots["block" to recKey]
                            CalendarPanelFace(
                                record = rec,
                                taskColor = rec.taskId?.let { taskColors[it] },
                                slice = slice,
                                colWidth = colWidth,
                                hourHeight = hourHeight,
                                decor = panelDecor,
                                showTitle = idx == 0 && previewTitleSlot != null,
                                titleTopInset = previewTitleSlot?.inset?.dp ?: 0.dp,
                                titleMaxLines = previewTitleSlot?.maxLines ?: 1,
                            )
                        }
                    }
                }
            }
        }

        // PRD §17: the sleep windows, drawn EMPTY like every other period — an outline in the colour of
        // whoever placed it (orange: the repeating §17 schedule lays them) and nothing inside.
        //
        // The outline is drawn OVER the panels, like the layers and for the same reason: the fill projects
        // the plan straight through a sleep window, so a marking hidden under the block would leave that
        // stretch unmarked — and it has no fill, so the block underneath keeps its own colour. The "Sleep"
        // label is drawn on top of everything further down, so it stays legible at the band's start. It wears
        // the drawing of its kind and of every companion that kind carries (the period edit window: by default
        // "sleep" and the "no screen" period that always comes with it) — the same drawings a hand-drawn
        // `sleep` period box wears, the layer kinds excepted, which the LAYERS below paint.
        // Purely decorative: this registers no pointer input — its bubble section comes from
        // [contextOverlays], carried either by the block on top or by the column-wide pickup below.
        val sleepDrawings = periodKindConfig.boxDrawings(PeriodKinds.SLEEP)
        // Drawn UNDER the task panels (user rule 2026-10-01): a panel is opaque now, and redraws whatever of these
        // crosses it in the colour of highest contrast with it ([PanelDecor]).
        // The band the hand holds is drawn by the held box instead ([PeriodSegmentMarking], below).
        val heldSegment = periodDrag?.let { drag -> (sleepSegments + breakSegments).firstOrNull { periodSegmentKey(it) == drag.key } }
        val heldBlockKey = heldSegment?.records?.singleOrNull()?.let(::calendarBlockKey)
        sleepBands.forEach { band ->
            if (!onScreen(band.startHour, band.endHour)) return@forEach
            if (calendarBlockKey(band) == heldBlockKey) return@forEach
            val bandOutline = outlineColor(band.outline) ?: return@forEach
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .timelineSpan(
                        hourHeight, band.startHour, band.endHour,
                        followsLine(band.startHour), followsLine(band.endHour), lineDriftHours,
                    )
                    .zIndex(-1f)
                    .clipToBounds()
                    .periodDrawings(sleepDrawings, CalColors.muted)
                    .then(
                        // Blue and orange are drawn in the outline pass, over everything ([outlineOnTop]).
                        if (outlineOnTop(band.outline)) Modifier
                        else Modifier.border(USER_PLACED_BORDER_DP, bandOutline, RoundedCornerShape(3.dp)),
                    ),
            )
        }

        // PRD §8: **the restrictive periods, each as one full-width box** ([periodSegments]).
        //
        // Three things are drawn and each answers one question:
        //  • the MARKING says what kinds of statement are in force — the drawing of every period's kind and of
        //    every companion it carries (the period edit window, [PeriodKindConfig.boxDrawings]), except the two
        //    one-sided layer kinds, which get their drawing from [layerBands] below whether a period asserted
        //    the layer or the OS lock log did;
        //  • the OUTLINE says whether a HAND stated any of it ([periodSegmentOutline]) — the user's own
        //    example: an hour of OS lock evidence draws unoutlined and the hour they extended it by draws
        //    blue. It is the one mark a derived hatch can never carry, which is why a "no screen" period
        //    has a box of its own after all;
        //  • and nothing else, because a period does not occupy the timeline. There is no fill at any depth:
        //    a task resilient to the kind works through the period and must read straight through it.
        //
        // The box is also the GESTURE: dragging or resizing it moves every period in force over it at once
        // (see [PeriodSegmentBox]) — the boundary it was cut at belongs to no single period, so there is no
        // one period a press there could mean.
        (shownPeriods + listOfNotNull(heldSegment)).forEach { segment ->
            if (!onScreen(segment.startHour, segment.endHour) && segment !== heldSegment) return@forEach
            PeriodSegmentMarking(
                segment = segment,
                hourHeight = hourHeight,
                followsLine = ::followsLine,
                lineDriftHours = lineDriftHours,
                drag = periodDrag,
                heldCut = heldCut,
            )
        }

        // PRD §8 calendar LAYERS: the two decorative "nobody unlocked" hatches, each in the drawing of its kind
        // (by default "/" where no computer was unlocked, "\\" where no phone was). Drawn OVER the panels, because a layer
        // displaces nothing (PRD §8 panel taxonomy: decorative elements pattern the calendar rather than
        // occupying it), and UNDER the now-line / alarm / screen-break markers and the reminder tags, which
        // have to stay crisp — the tags top everything, being the one marker that is clicked. A stretch carrying BOTH slopes is a no-screen period — the user's definition, and the same
        // set §9 places the off-screen tasks in. Non-interactive: a plain drawing Box registers no pointer
        // input, so every block underneath keeps its own hover, drag and right-click.
        shownLayerBands.forEach { band ->
            if (!onScreen(band.startHour, band.endHour)) return@forEach
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .timelineSpan(
                        hourHeight, band.startHour, band.endHour,
                        followsLine(band.startHour), followsLine(band.endHour), lineDriftHours,
                    )
                    // Under the task panels, which redraw it over themselves ([PanelDecor]).
                    .zIndex(-1f)
                    .clipToBounds()
                    .periodDrawing(
                        periodKindConfig.drawing(
                            if (band.layerFake) PeriodKinds.fakeLayerKind(band.layer!!) else PeriodKinds.layerKind(band.layer!!),
                        ),
                        CalColors.muted,
                    ),
            )
        }

        // Current-time indicator (only on today's column, and only while it is scrolled into view — the
        // frame sampler behind [nowLineHour] runs for exactly as long as this is true, so a calendar looking
        // at next week asks for no frames at all).
        //
        // Both offsets are DRAW-phase reads, and both are SUB-PIXEL. Two separate things buy the glide, and
        // the second one is the one that was missing:
        //
        //  • sampled per frame ([rememberFrameNowMillis]) and read from a `graphicsLayer` block, so a new
        //    position re-draws two nodes and recomposes, re-measures and re-places nothing — the answer to
        //    "can the line move continuously without burning energy": the frame motion costs is unavoidable,
        //    everything above it is not;
        //  • placed at a FRACTIONAL pixel. `offset { IntOffset(...) }` cannot express one — `IntOffset` is
        //    integers — so the line used to be rounded to the pixel grid, and a value that glides rounded to
        //    the grid does not: it holds still and then jumps a whole pixel, once every 75 s at the default
        //    zoom and about twice a second at the ceiling. "One pixel" is not "imperceptible" when it is the
        //    only thing on screen that moves; a discrete jump is precisely what the eye is built to catch.
        //    A float `translationY` puts it between pixels instead and Skia anti-aliases the crossing, which
        //    is what continuous motion looks like on a discrete grid — there is no finer answer than that,
        //    since below one pixel a display has nothing left but intensity.
        //
        // The multiply stays in `Double` to the last step: the offset at the zoom ceiling is ~150 000 px, and
        // a `Float` hour-of-day around 24 would quantize the product at ~7 ms of travel all by itself.
        if (nowLineOnScreen) {
            Box(
                modifier = Modifier
                    .graphicsLayer { translationY = nowLineOffsetPx(hourHeight, nowLineHour()) }
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(CalColors.now),
            )
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationY = nowLineOffsetPx(hourHeight, nowLineHour()) - 4.dp.toPx()
                    }
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(CalColors.now),
            )
        }

        // PRD §15 Screen breaks: drawn as real time-positioned bands spanning their true duration, so the §9
        // fill leaves an exact gap for each one (no overlap with the surrounding task, no stray white where
        // a multi-minute rest pause sits). A sub-minute look-away therefore renders as a hairline (down to
        // [SCREEN_BREAK_MIN_HEIGHT], which keeps it drawn at all); the 5/15-min rest pauses fill their
        // region. Nothing here is inflated to fit its label — a band taller than its break OVERLAPS the task
        // panel beside it, so the label is dropped instead ([SCREEN_BREAK_LABEL_MIN_HEIGHT]) and the zoom
        // ([MAX_CALENDAR_ZOOM]) is what brings a short break up to a readable size.
        // Coinciding screen breaks (e.g. the hourly and 2-hourly pose both due now) share the column width side
        // by side via [overlapLayout], exactly like overlapping task blocks.
        // Culled like the blocks: widths still come from [overlapLayout] over the whole day, and when
        // nothing is on screen the wrapping subcomposition is skipped outright.
        val visibleScreenBreaks = screenBreakMarkers.filter { onScreen(it.startHour, it.endHour) }
        if (visibleScreenBreaks.isNotEmpty()) {
            // PRD §8: a screen break is drawn on top of every panel and band — only the two ZERO-DURATION
            // markers go above it ([CalendarOverlayLayer]: a §18 ring, then a §14 tag) — so whatever sits
            // under it is otherwise hidden: the grey periods and the layers, plus, rarely (the fill normally
            // carves an exact gap for the break), a real panel. That is
            // [underPanelOverlays], the one list the markers above read too. A TASK panel under a break is
            // dropped by the user's rule ("when there is a break, there can't be a task"); every other panel
            // still stacks. See [orderedBubbleSections].
            val underBreakOverlays = underOverlaysFor(CalendarOverlayLayer.ScreenBreak)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val colWidth = maxWidth
                visibleScreenBreaks.forEach { marker ->
                    val key = calendarBlockKey(marker)
                    val slices = sideLayout[key]
                        ?: listOf(PanelSlice(marker.startHour, marker.endHour, xFraction = 0f, widthFraction = 1f))
                    slices.forEachIndexed { i, slice ->
                        ScreenBreakBand(
                            marker, slice, hourHeight, colWidth, tz, hoverScope,
                            underBreakOverlays, labelSlots[Triple("break", key, i)]?.inset?.dp,
                            topFollowsLine = followsLine(slice.topHour),
                            bottomFollowsLine = followsLine(slice.bottomHour),
                            lineDriftHours = lineDriftHours,
                            // Held like a period box ([periodBoxGesture]) — but for the break the line is in or
                            // drags, which is the line's own. Asked at the press, never read in composition.
                            held = breakSegments.firstOrNull { it.records.singleOrNull()?.let(::calendarBlockKey) == key },
                            drag = periodDrag,
                            onDragChange = { periodDrag = it },
                            // `docs/scheduler/calendar_requirements.md`: any block can be dragged, a break behind the
                            // line or ahead of it — it becomes the user's period of its kind (`calendarMoveOf`). The
                            // break the line is in, or holds at itself, is the line's own.
                            movable = {
                                val now = compositionNowMillis.value
                                (marker.fullEndMillis <= now || marker.fullStartMillis > now) &&
                                    marker.entryId?.endsWith(SchedulerDomain.DRAGGED_BREAK_ID_SUFFIX) != true
                            },
                            atLine = periodAtLine,
                            onCommitBounds = onCommitBounds,
                            onLockScroll = onLockScroll,
                            onResizingEdge = onResizingEdge,
                        )
                    }
                }
            }
        }

        // PRD §8 (user rule 2026-10-05): **the OUTLINE PASS — the blue and the orange outlines, above every other
        // outline** ([outlineOnTop]). A sleep window's and a period box's are otherwise under the panels (which
        // covered them, and redrew them in a contrast colour that was not theirs), and a panel's own is under the
        // grey outline of a break drawn across it. Each is drawn here a second time with the geometry its element
        // has, and nothing else: no fill, no marking — and no pointer input, so every block, box and band underneath
        // keeps its hover, its drag and its right-click. Only the labels and the two zero-duration markers go
        // above (a ring and a tag wear a blue or orange outline of their own).
        sleepBands.forEach { band ->
            if (!outlineOnTop(band.outline) || !onScreen(band.startHour, band.endHour)) return@forEach
            if (calendarBlockKey(band) == heldBlockKey) return@forEach
            val bandOutline = outlineColor(band.outline) ?: return@forEach
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .timelineSpan(
                        hourHeight, band.startHour, band.endHour,
                        followsLine(band.startHour), followsLine(band.endHour), lineDriftHours,
                    )
                    .border(USER_PLACED_BORDER_DP, bandOutline, RoundedCornerShape(3.dp)),
            )
        }
        shownPeriods.forEach { segment ->
            if (!outlineOnTop(periodSegmentOutline(segment)) || !onScreen(segment.startHour, segment.endHour)) return@forEach
            PeriodSegmentMarking(
                segment = segment,
                hourHeight = hourHeight,
                followsLine = ::followsLine,
                lineDriftHours = lineDriftHours,
                drag = periodDrag,
                heldCut = heldCut,
                outlineOnly = true,
            )
        }
        // The panels a hand placed, where they are drawn NOW: at their in-progress layout during a move or a resize.
        val outlinedRecords = (if (previewActive) liveRecords else effRecords)
            .filter { outlineOnTop(it.outline) && onScreen(it.startHour, it.endHour) }
        if (outlinedRecords.isNotEmpty()) {
            val outlinedLayout = if (previewActive) liveLayout else layout
            // § width sharing: a block under another draws nothing over it. Its body wears its outline all the same.
            val above = remember(outlinedLayout, effRecords, liveRecords) { piecesAbove(if (previewActive) liveRecords else effRecords, outlinedLayout) }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val colWidth = maxWidth
                outlinedRecords.forEach { record ->
                    val color = outlineColor(record.outline) ?: return@forEach
                    val slices = outlinedLayout[calendarBlockKey(record)]
                        ?: listOf(PanelSlice(record.startHour, record.endHour, xFraction = 0f, widthFraction = 1f))
                    slices.forEach { slice ->
                        if (above[calendarBlockKey(record)]?.any { it.over(slice) } == true) return@forEach
                        Box(
                            modifier = Modifier
                                .timelineSpan(
                                    hourHeight, slice.topHour, slice.bottomHour,
                                    followsLine(slice.topHour), followsLine(slice.bottomHour), lineDriftHours,
                                    x = colWidth * slice.xFraction,
                                )
                                .width(colWidth * slice.widthFraction)
                                .padding(horizontal = 1.dp)
                                .border(USER_PLACED_BORDER_DP, color, RoundedCornerShape(3.dp)),
                        )
                    }
                }
            }
        }

        // The band labels — "Sleep", and **every period in force over a drawn box, at its top left**
        // ([periodSegmentLabel]: the box is shared, so it says all of them). Drawn over the panels and the
        // markings so they stay legible at the start of the band even though the work plan projects tinted
        // blocks through the window. Non-interactive (a plain Text Box consumes no pointer events), so the
        // boxes and blocks beneath stay clickable. Only the two zero-duration markers go above them
        // ([CalendarOverlayLayer]) — the §14 tag that must stay hittable, and the §18 ring that must stay
        // visible at the instant it names.
        bandLabels.forEachIndexed { i, (bandStart, bandEnd, label) ->
            if (!onScreen(bandStart, bandEnd)) return@forEachIndexed
            // A band opening at midnight would write its name straight over the day's own date, and one
            // opening where a task panel does would write it over that panel's title. It is pushed below
            // instead — and dropped where the band is too short to hold it there (the zoom brings it
            // back). See [calendarLabelSlots].
            val inset = labelSlots["band" to i]?.inset?.dp ?: return@forEachIndexed
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .timelineSpan(
                        hourHeight, bandStart, bandEnd,
                        followsLine(bandStart), followsLine(bandEnd), lineDriftHours,
                    ),
                // PRD §8: **at the TOP LEFT**, where a task panel writes its own label — one place on a block
                // where a name goes, whatever kind of block it is. (A shared period box may name several
                // periods, so the line can be long: it ellipsizes rather than centring on nothing.)
                contentAlignment = Alignment.TopStart,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = CalColors.muted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 3.dp)
                        .padding(top = inset + 2.dp),
                )
            }
        }

        // PRD §18 Alarms and Timers: each ring is drawn at its own instant — a fixed-height marker, since a
        // ring has no duration. Unlike a reminder it is never checked off and never follows the now-line: an
        // alarm's instant is a fixed wall-clock boundary, so a past ring stays where it went off, and a
        // running timer's is the absolute instant it was started for. Where it goes (the downward stacking
        // sweep) is [alarmPlacements], derived once above so the bubble names it where it is drawn.
        //
        // **A RING IS THE SECOND OF THE TWO TOP-MOST THINGS THE COLUMN DRAWS** ([CalendarOverlayLayer]), so
        // it is emitted HERE — after the bands and the band labels, under the tags and nothing else. It sat
        // above the §15 bands until 2026-09-12, and a marker is a FIXED [ALARM_MARKER_HEIGHT] whatever the
        // zoom: zoomed out its rectangle is minutes wide, so any 20-s look-away falling inside it was
        // painted straight across it. A ring is inert, so unlike the §14 tag beside it nothing was lost to
        // the hit test — it simply went under, while [CalendarBubbleSection.Kind] went on ranking it ABOVE
        // the break that was hiding it. That disagreement between the paint and the bubble is the whole bug,
        // and [CalendarOverlayLayer] is why it can only be fixed in one place now.
        // `calendar_requirements.md` § *User actions on devices*: *"shown as little horizontal lines on the left border of
        // the calendar column inside of it"* — one at each second the user acted on a device of the account
        // ([LocalAccountActions]), where this window shows them. Under the rings, the
        // chips and the tags, which stay the top-most. ONE node over the hours on screen, drawn in one pass and at most
        // one line per pixel row: a busy day is thousands of seconds, and a node each would be the cost
        // `display-hot-path.md` forbids. The recorder is read in the DRAW phase, so a new second draws again and
        // recomposes nothing.
        val actions = LocalAccountActions.current
        if (actions != null && LocalCalendarNotifications.current?.showsActions == true && !shownHours.isEmpty) {
            val revisions = actions.changes.map { it.collectAsState() }
            val lineColor = MaterialTheme.colorScheme.onSurface
            val top = shownHours.topHour.coerceAtLeast(0f)
            val bottom = shownHours.bottomHour
            Box(
                Modifier
                    .offset(y = hourHeight * top)
                    .fillMaxWidth()
                    .height(hourHeight * (bottom - top))
                    .drawBehind {
                        revisions.forEach { it.value }
                        val hourPx = hourHeight.toPx()
                        if (hourPx <= 0f) return@drawBehind
                        val fromSecond = (midnightMillis + (top * 3_600_000.0).toLong()) / 1000
                        val untilSecond = (midnightMillis + (bottom * 3_600_000.0).toLong()) / 1000 + 1
                        val topPx = top * hourPx
                        val length = USER_ACTION_LINE_LENGTH.toPx().coerceAtMost(size.width)
                        var lastRow = Int.MIN_VALUE
                        actions.forEachSecond(fromSecond, untilSecond) { second ->
                            val y = ((second * 1000 - midnightMillis) / 3_600_000.0 * hourPx).toFloat() - topPx
                            val row = y.toInt()
                            if (row != lastRow) {
                                lastRow = row
                                drawLine(lineColor, Offset(0f, y), Offset(length, y), strokeWidth = 1f)
                            }
                        }
                    },
            )
        }

        val underRingOverlays =
            if (alarmPlacements.isEmpty()) emptyList()
            else underOverlaysFor(CalendarOverlayLayer.Ring)
        alarmPlacements.forEach { (marker, y) ->
            if (!onScreenDp(y, y + ALARM_MARKER_HEIGHT)) return@forEach
            AlarmMarker(
                marker = marker,
                topHour = if (hourHeight > 0.dp) y / hourHeight else 0f,
                hourHeight = hourHeight,
                underOverlays = underRingOverlays,
                tz = tz,
                hoverScope = hoverScope,
                modifier = Modifier.offset(y = y),
                // PRD §8: a ring is moved like a block — press and drag. It stays in its own day (an alarm's
                // time is a time of day), and is committed through the blocks' own funnel, which knows a ring.
                onMoveBy = { deltaMillis ->
                    val target = (marker.fullStartMillis + deltaMillis)
                        .coerceIn(dayMidnightMillis, dayMidnightMillis + 24 * 3_600_000L - 60_000L)
                    onCommitBounds(marker, target, target, false)
                },
                onLockScroll = onLockScroll,
            )
        }

        // User rule 2026-10-13: the notification chips. Inert — they register no pointer input, so the press and the
        // hover go to whatever is under them — and drawn before the reminders, which stay the top-most thing.
        chipPlacements.forEach { (chip, y) ->
            if (!onScreenDp(y, y + NOTIFICATION_CHIP_HEIGHT)) return@forEach
            NotificationChip(chip.title, Modifier.offset(y = y))
        }

        // PRD §14 Reminders: zero-duration checkable tags, placed by three rules. A still-future, unchecked
        // reminder sits at its scheduled time. An unchecked reminder whose time has passed is *overdue* and
        // accumulates on the live now-line, stacked top-down (so it tracks the clock until dealt with). A
        // checked reminder FREEZES at the moment it was checked ([checkedAtMillis]): it neither snaps back to
        // its scheduled slot nor keeps following the now-line. Clicking a tag toggles its checked state.
        //
        // **A REMINDER IS THE TOP-MOST THING THE COLUMN DRAWS, and that is a rule, not an emission order.**
        // It is the one marker the user has to be able to HIT — every other element here is decorative
        // (the layers, the grey marks, the band labels) or reports only hover (a screen-break band's tiles,
        // an alarm/timer ring's). Drawn earlier, the tag was covered by two of them at exactly the position it matters
        // most: the now-line, where the overdue stack accumulates and where mode 1 parks an owed pose. An
        // opaque alarm marker hid it, and — worse — the break band's hover tiles are pointer-input nodes, so
        // they won the hit test against the tag underneath and the click that would check the reminder off
        // never reached it (the same "a lid over the tile" mistake [CalendarHoverTiles] exists to prevent).
        // So nothing is emitted after this block.
        //
        // **Being on top is also why the tag OWES the bubble whatever it hides.** It is a pointer-input node
        // (it has to be — it is clicked), so it wins the hit test against every tile under it and those tiles
        // stop reporting: hovering a tag used to name nothing at all. It therefore carries its own hover
        // tiles, over its own drawn rectangle, stacking the panel / band / layer sections beneath its own —
        // the same answer, through the same funnel, as a [ScreenBreakBand]'s `underOverlays`, and the
        // §14 reminder outranks all of them ([CalendarBubbleSection.Kind.Reminder]).
        // A screen break and a §18 ring are under the tag here (only the tags go above either), so both
        // join that list.
        val underReminderOverlays =
            if (reminderTags.isEmpty()) emptyList()
            else underOverlaysFor(CalendarOverlayLayer.Tag)
        fun checkedAtHour(tag: PlacedRecord): Float? =
            tag.checkedAtMillis?.let {
                Instant.fromEpochMilliseconds(it).toLocalDateTime(tz).time.hourOfDay() - slice.originHour
            }
        fun onNowLine(tag: PlacedRecord) = nowHour != null && !tag.checked && tag.startHour <= nowHour
        // PRD §14: scheduled reminders that fall at the same time — or close enough that their fixed-height
        // tags would overlap — stack downward instead of drawing on top of each other, and a pile stays inside the
        // view (user rule 2026-10-15): [reminderPlacements], the ONE placement — the menu's hit test and the labels
        // read it too (it was swept a second time here). Over the WHOLE day, so it is the emission that is culled.
        reminderPlacements.filterNot { (tag, _) -> onNowLine(tag) }
            .forEach { (tag, y) ->
                if (!onScreenDp(y, y + REMINDER_TAG_HEIGHT)) return@forEach
                ReminderTag(
                    tag = tag,
                    topHour = y / hourHeight,
                    hourHeight = hourHeight,
                    underOverlays = underReminderOverlays,
                    tz = tz,
                    hoverScope = hoverScope,
                    modifier = Modifier.offset(y = y),
                    // User rule 2026-10-07: the chip is the top of the priority rank, so it is what a double click
                    // held and dragged moves — committed through the blocks' own funnel, which knows a tag.
                    onMoveBy = { deltaMillis ->
                        val target = tag.fullStartMillis + deltaMillis
                        onCommitBounds(tag, target, target, false)
                    },
                    onLockScroll = onLockScroll,
                ) { onToggleReminder(tag) }
            }
        val overdueTags = reminderTags.filter(::onNowLine)
        // How far the overdue pile is pulled up to end inside the view (user rule 2026-10-15, [keptInView]'s rule for a
        // pile riding the line): read in the draw phase, off the same exact line and the same exact view.
        fun overdueLiftPx(density: androidx.compose.ui.unit.Density, linePx: Float): Float = with(density) {
            val window = latestExactVisibleHours()
            if (window.isEmpty) return 0f
            val topPx = (hourHeight * (window.topHour - slice.originHour)).toPx()
            val bottomPx = (hourHeight * (window.bottomHour - slice.originHour)).toPx()
            if (linePx < topPx || linePx >= bottomPx) return 0f
            minOf(0f, bottomPx - (linePx + (REMINDER_TAG_HEIGHT * overdueTags.size).toPx()))
        }
        overdueTags.forEachIndexed { i, tag ->
            val stackOffset = REMINDER_TAG_HEIGHT * i
            // Culled on the quantized instant (what EXISTS), placed on the exact one (WHERE) — the same
            // split the indicator above makes, and the reason the stack never drifts off the line it is
            // supposed to be sitting on. Sub-pixel for the same reason too: the stack's anchor and the line
            // read ONE instant, so a tag rounded to the pixel grid would step off a line that no longer does.
            val y = hourHeight * (nowHour ?: 0f) + stackOffset
            if (!onScreenDp(y, y + REMINDER_TAG_HEIGHT)) return@forEachIndexed
            ReminderTag(
                tag = tag,
                // The QUANTIZED anchor, deliberately: the tile stack is a composition-time answer to "what
                // is under the tag", so it reads the instant everything else derived from is read at. Only
                // the placement below is exact — the same split as the cull above.
                topHour = y / hourHeight,
                hourHeight = hourHeight,
                underOverlays = underReminderOverlays,
                tz = tz,
                hoverScope = hoverScope,
                modifier = Modifier.graphicsLayer {
                    val linePx = nowLineOffsetPx(hourHeight, nowLineHour())
                    translationY = linePx + stackOffset.toPx() + overdueLiftPx(this, linePx)
                },
                // User rule 2026-10-07: the chip is the top of the priority rank, so it is what a double click
                // held and dragged moves — committed through the blocks' own funnel, which knows a tag.
                onMoveBy = { deltaMillis ->
                    val target = tag.fullStartMillis + deltaMillis
                    onCommitBounds(tag, target, target, false)
                },
                onLockScroll = onLockScroll,
            ) { onToggleReminder(tag) }
        }
    }
}

/** PRD §14: a reminder rendered as a small checkable chip on the calendar (not a draggable block). */
private val REMINDER_TAG_HEIGHT = 18.dp

/** PRD §18: an alarm ring rendered as a small marker on the calendar (zero duration, so a fixed height). */
private val ALARM_MARKER_HEIGHT = 18.dp

/** A notification chip's height on the calendar: one `labelSmall` line and its padding, as a ring's. */
private val NOTIFICATION_CHIP_HEIGHT = 18.dp

/**
 * User rule 2026-10-13: **what a calendar window shows of the notifications** — the ones its drop-down lists
 * ([options], newest first), the ones checked there ([selected], by id) and their write ([onChange]), and the chips it
 * draws, by the day they fall on ([chipsByDay]). Provided by `App` around EACH calendar window — every window has its
 * own selection ([org.example.project.scheduler.domain.CalendarNotifications.WindowConfig]) — and read by the
 * configuration section and by the day columns; null where none is given (a preview): no drop-down, no chip.
 */
class CalendarNotificationsView(
    val options: List<org.example.project.scheduler.domain.CalendarNotifications.Chip>,
    val selected: Set<String>,
    val onChange: (Set<String>) -> Unit,
    val chipsByDay: Map<LocalDate, List<org.example.project.scheduler.domain.CalendarNotifications.Chip>>,
    /** How the drop-down names one: when it was posted, then its title. */
    val labelOf: (org.example.project.scheduler.domain.CalendarNotifications.Chip) -> String,
    /** User rule 2026-10-15: this window draws the actions recorded on the computer ([LocalInputActivity]). */
    val showsActions: Boolean = false,
    val onShowsActionsChange: (Boolean) -> Unit = {},
)

val LocalCalendarNotifications = androidx.compose.runtime.compositionLocalOf<CalendarNotificationsView?> { null }

/** One notification on the timeline: its title on a small rounded mark at the column's right, at the instant it was posted. */
@Composable
private fun NotificationChip(title: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(NOTIFICATION_CHIP_HEIGHT).padding(horizontal = 2.dp), contentAlignment = Alignment.CenterEnd) {
        Text(
            text = "🔔 " + title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .border(1.dp, MaterialTheme.colorScheme.tertiary, RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp),
        )
    }
}

/**
 * PRD §15: smallest rendered height for a screen-break band — a hairline, not a label line.
 *
 * A band says WHEN the break is, so it spans its true duration and nothing more: inflating a 20-second
 * look-away to a legible height drew it across the neighbouring task panel and claimed minutes the break
 * does not take. The floor exists only so a sub-pixel break is still drawn at all.
 *
 * Its name is what gives way instead ([SCREEN_BREAK_LABEL_MIN_HEIGHT]): a break too short to hold a line of
 * text shows none, and the zoom goes far enough ([MAX_CALENDAR_ZOOM]) that any of the three can be brought
 * up to a size that holds its name and takes a cursor.
 */
private val SCREEN_BREAK_MIN_HEIGHT = 2.dp

/** How near a bound that sticks ([DragEditOptions.stick]) must come to another to land on it. */
private val DRAG_STICK_DP = 8.dp

/** P closed by the very press that is on the calendar: that press still drags what P checked, if it comes this soon. */

/**
 * `calendar_requirements.md` § *drag in the calendar*: **what a day column draws that the hand can hold, in its pixels** —
 * every task panel by its slices (the break holes included, as drawn), every period box, the Sleep band; and the sides
 * between panels sharing the width ([weightHandles]). Read at a press only: never on a per-frame path.
 */
internal fun calendarDragTargets(
    blocks: List<PlacedRecord>,
    periods: List<PeriodSegment>,
    sleep: List<PeriodSegment>,
    breaks: List<PlacedRecord>,
    refuses: (TaskId?, String) -> Boolean,
    hourPx: Float,
    widthPx: Float,
    edgePx: Float,
    handleHalfPx: Float,
    titlePx: (PlacedRecord) -> Float = { 0f },
    tailPx: Float = 0f,
): Pair<List<DragTarget>, List<DragSide>> {
    val layout = panelLayout(blocks, breaks, refuses, hourPx, titlePx, tailPx)
    val above = piecesAbove(blocks, layout)
    fun rectOf(it: PanelSlice) = DragRect(it.xFraction * widthPx, it.topHour * hourPx, (it.xFraction + it.widthFraction) * widthPx, it.bottomHour * hourPx)
    fun cap(heightPx: Float) = minOf(edgePx, heightPx / 3f)
    val targets = ArrayList<DragTarget>()
    for (r in blocks) {
        if (r.entryIds.isEmpty() && r.entryId == null && r.taskId == null) continue
        val slices = layout[calendarBlockKey(r)] ?: listOf(PanelSlice(r.startHour, r.endHour, 0f, 1f))
        val rects = slices.map(::rectOf)
        if (rects.isEmpty()) continue
        targets += DragTarget(calendarDragKey(r), listOf(r), rects, cap(rects.first().bottom - rects.first().top).coerceAtMost(cap(rects.last().bottom - rects.last().top)), taskPanel = true, covered = above[calendarBlockKey(r)].orEmpty().map(::rectOf), z = PANEL_Z + slices.maxOf { it.layer })
    }
    // As the column emits them: the period boxes in their order, the Sleep band over them, the panels above them all.
    for ((z, segment) in (periods + sleep).withIndex()) {
        val rect = DragRect(0f, segment.startHour * hourPx, widthPx, segment.endHour * hourPx)
        targets += DragTarget(calendarDragKey(segment.records.first()), segment.records, listOf(rect), cap(rect.bottom - rect.top), taskPanel = false, z = z)
    }
    val byIds = blocks.associateBy { it.entryIds }
    val sides = weightHandles(blocks).mapNotNull { h ->
        val left = byIds[h.leftIds] ?: return@mapNotNull null
        val right = byIds[h.rightIds] ?: return@mapNotNull null
        DragSide(h, calendarDragKey(left), calendarDragKey(right), h.boundaryFraction * widthPx, handleHalfPx, h.topHour * hourPx, h.bottomHour * hourPx)
    }
    return targets to sides
}

/**
 * PRD §8 extend/shorten: how deep the grab strip on a panel's true top/bottom edge is — where the pointer
 * takes the vertical-resize shape and a press starts a resize instead of a move.
 *
 * One constant for both halves of that sentence: [CalendarBlock] measures the gesture's edge with it and
 * hangs the cursor on the very same strip, so the shape the user sees is the answer the press will give.
 * A short slice caps it at a third of its height, or a thin panel would be all edge and could not be moved.
 */
private val RESIZE_EDGE_DP = 6.dp

/** The z of a task panel on the lowest layer ([DragTarget.z]): above every period of a day. */
private const val PANEL_Z = 100_000

/**
 * PRD §8 Overlap Mode: how wide the draggable boundary between two width-sharing panels is (centred on the
 * boundary, so half of it lies over each neighbour). The horizontal counterpart of [RESIZE_EDGE_DP].
 */
private val WEIGHT_HANDLE_WIDTH = 10.dp

/**
 * PRD §15: the rendered height at which a screen-break band shows its own name — one line of it.
 *
 * Below this the label is dropped rather than the band stretched to fit it: text half-drawn over the block
 * beside it names nothing, and stretching the band to hold it is what made a 20-second look-away overlap
 * the task panel it abuts. The name is still on the hover bubble at any height the pointer can reach, and
 * zooming in past [MAX_CALENDAR_ZOOM] / 2 brings even the look-away over this line.
 */
private val SCREEN_BREAK_LABEL_MIN_HEIGHT = 16.dp

/**
 * PRD §8: the vertical zone the in-grid day-date badge ("Mon 12") claims at the top of every day boundary
 * scrolled into view — its own 2.dp offset plus one line of `labelSmall` and its padding.
 *
 * No panel may write its own label into that zone. The badge and the label of a panel that opens AT
 * midnight are two texts at the same point, and they were simply drawn over each other — a full-day
 * "Inactivity" band under the date it opens was the reported case. The same top strip is also where the
 * reminder tags sit, so the panel title must move below whichever of those two claims is taller. Two
 * overlapping texts name nothing, so the panel's label is what gives way ([calendarLabelSlots]), exactly as
 * a screen break's name gives way to the band's true height: written below the reserved strip where the
 * panel has the room for it, and not written at all where it has not — the zoom is what grows the panel
 * until it does.
 */
private val DAY_DATE_BADGE_HEIGHT = 18.dp

/** PRD §8: the height one line of a panel title or a period label claims — a `labelSmall` line and its padding. */
private val CALENDAR_LABEL_SLOT = 18.dp

/**
 * PRD §8: one text a day column writes at the top of an element — a task panel's title, a period's label, a
 * break's name. Distances are dp down the column; [xStart]..[xEnd] is the fraction of its width the element
 * takes.
 *
 * [rank] is [CalendarBubbleSection.Kind.rank], the hover bubble's own ordering: it is what says which of two
 * texts whose lines would meet keeps its place. [height] is the one line the text needs, and it is written only
 * where that whole line lies inside `[top, bottom]`.
 */
internal data class CalendarLabelBox(
    val key: Any,
    val top: Float,
    val bottom: Float,
    val xStart: Float,
    val xEnd: Float,
    val rank: Int,
    val height: Float,
)

/**
 * PRD §8: something a column draws that no label may be written over — the day's date, a §14 tag, a §18 ring,
 * the bottom line of a period's box.
 */
internal data class CalendarLabelObstacle(val top: Float, val bottom: Float, val xStart: Float = 0f, val xEnd: Float = 1f)

/**
 * Where [calendarLabelSlots] writes a label: [inset] dp below its element's top, on at most [maxLines] lines
 * of [lineHeight] — the room there is before the next text or marker below it.
 */
internal data class CalendarLabelSlot(val inset: Float, val maxLines: Int)

/**
 * PRD §8: **where every text of a day column is written — NO TWO TEXTS SHARE A POINT, and no marker is drawn
 * over one.** The one answer for the panel titles, the period labels and the break names; a label missing
 * from the result has no room and is not written (the hover bubble still names it, the zoom brings it back).
 *
 * Every label wants the top of its own element. They are taken **in the order the hover bubble names them**
 * ([CalendarLabelBox.rank]) — WHEREVER their elements start — and top to bottom among equals (ties in list
 * order): each is written at the first place at or below its element's top that is clear of the [obstacles]
 * and of every label already written, so the one that gives way is always the lower-ranked — among equals,
 * the lower — and it goes BELOW the other, never away. Taking them top to bottom first let an "Inactivity"
 * that opened a few dp above a "15 minute break" keep the point and the break, too short to hold its name
 * any lower, lose it (2026-10-13). Nothing is moved to make room and no element is stretched to hold its
 * name: a label whose whole line does not fit inside its element there — pushed or not — is dropped.
 *
 * A written label holds ONE line against the labels after it; [CalendarLabelSlot.maxLines] is how many more
 * a wrapping title may take before it would reach the next text below it.
 *
 * Pure, and a function of positions alone, so the caller re-asks it whenever anything moves (a drag
 * preview, a record the now-line carries, the zoom) and the texts are re-placed with it.
 */
internal fun calendarLabelSlots(
    labels: List<CalendarLabelBox>,
    obstacles: List<CalendarLabelObstacle>,
    lineHeight: Float = SCREEN_BREAK_LABEL_MIN_HEIGHT.value,
): Map<Any, CalendarLabelSlot> {
    class Taken(val top: Float, val bottom: Float, val xStart: Float, val xEnd: Float, val key: Any?)
    val eps = 1e-3f
    fun Taken.crosses(xStart: Float, xEnd: Float) = this.xStart < xEnd - eps && this.xEnd > xStart + eps
    val taken = obstacles.mapTo(mutableListOf()) { Taken(it.top, it.bottom, it.xStart, it.xEnd, null) }
    val written = mutableListOf<Pair<CalendarLabelBox, Float>>()
    labels.sortedWith(compareBy<CalendarLabelBox> { it.rank }.thenBy { it.top }).forEach { label ->
        var y = label.top
        // Each pass moves [y] strictly down past something taken, so it ends within taken.size passes.
        while (true) {
            y = taken
                .filter { it.crosses(label.xStart, label.xEnd) && it.top < y + label.height - eps && it.bottom > y + eps }
                .maxOfOrNull { it.bottom } ?: break
        }
        // No room for the whole line inside its own element: not written, wherever it would have gone.
        if (y + label.height > label.bottom + eps) return@forEach
        taken += Taken(y, y + label.height, label.xStart, label.xEnd, label.key)
        written += label to y
    }
    return written.associate { (label, y) ->
        val next = taken
            .filter { it.key != label.key && it.crosses(label.xStart, label.xEnd) && it.top > y + eps }
            .minOfOrNull { it.top }
        val maxLines =
            if (next == null) Int.MAX_VALUE
            else (((next - y) - (label.height - lineHeight)) / lineHeight + eps).toInt().coerceAtLeast(1)
        label.key to CalendarLabelSlot(y - label.top, maxLines)
    }
}

/**
 * PRD §14: **where each reminder tag is placed down the column**, and the one answer to it.
 *
 * Two rules, both of them §14's: a still-future or checked tag sits at its own hour and is pushed below the
 * previous one wherever two would overlap (a downward stacking sweep in time order), and an OVERDUE one
 * rides the now-line, stacked in order beneath it. Read by the panel-title inset ([reminderStackOverlapAt])
 * and by the contextual menu's hit test — a second reading is how the menu would start offering a reminder
 * the calendar draws somewhere else.
 *
 * The DRAWING places the overdue stack off the per-frame now-line instead (ADR 0009: the line is sampled in
 * the draw phase and is the one thing on the calendar that moves continuously). That is the same split every
 * derivation on this surface makes — what EXISTS is a function of the quantized instant, only where it is
 * drawn is continuous — so a tag can be up to one resample out of step here, which is well inside its own
 * height.
 */
private fun reminderTagPlacements(
    reminderTags: List<PlacedRecord>,
    hourHeight: Dp,
    nowHour: Float?,
    checkedAtHour: (PlacedRecord) -> Float?,
): List<Pair<PlacedRecord, Dp>> {
    val scheduled = reminderTags.filter { nowHour == null || it.checked || it.startHour > nowHour }
    val overdue = reminderTags.filter { nowHour != null && !it.checked && it.startHour <= nowHour }
    return buildList {
        var lastScheduledBottom = 0.dp
        scheduled.sortedBy { checkedAtHour(it) ?: it.startHour }.forEach { tag ->
            val naturalY = hourHeight * (checkedAtHour(tag) ?: tag.startHour)
            val y = maxOf(naturalY, lastScheduledBottom)
            add(tag to y)
            lastScheduledBottom = y + REMINDER_TAG_HEIGHT
        }
        overdue.forEachIndexed { index, tag ->
            add(tag to (hourHeight * (nowHour ?: 0f) + REMINDER_TAG_HEIGHT * index))
        }
    }
}

/**
 * PRD §15 Screen break, rendered as a real time-positioned band (one [overlapLayout] slice of it) spanning its
 * TRUE duration, down to a hairline ([SCREEN_BREAK_MIN_HEIGHT]) — never stretched to hold anything. A band
 * drawn taller than the break lasts overlaps the task panel it abuts, which is exactly what the user sees as
 * "a task running through the break".
 *
 * So the NAME is conditional on the room there is for it ([SCREEN_BREAK_LABEL_MIN_HEIGHT]) — a 20-second
 * look-away at an ordinary zoom shows a marked hairline and no text, and zooming in (the cap is
 * [MAX_CALENDAR_ZOOM], high enough for exactly this) grows it until it names itself. The full name also
 * shows on hover (PRD §8), anchored at the cursor so zoom never floats the bubble off-screen, with the
 * screen break's true (un-clipped) start–end times on a second line — the same bubble blocks get.
 */
@Composable
private fun ScreenBreakBand(
    marker: PlacedRecord,
    slice: PanelSlice,
    hourHeight: Dp,
    colWidth: Dp,
    tz: TimeZone,
    hoverScope: CalendarTitleHoverScope,
    /** PRD §8: the bubble sections stacked under this band's own — [CalendarOverlayLayer] says which. */
    underOverlays: List<BubbleOverlay>,
    /** PRD §8: how far below the band's top its name is written; null = no room, no name ([calendarLabelSlots]). */
    labelInset: Dp?,
    /** ADR 0009: whether this slice's top / bottom follows the now-line — see [timelineSpan]. */
    topFollowsLine: Boolean = false,
    bottomFollowsLine: Boolean = false,
    lineDriftHours: () -> Double = { 0.0 },
    /**
     * User rule 2026-10-07 (*"Any block can be dragged"*): the band is held the way a period box is — [held] is the
     * box it is to the one gesture ([periodBoxGesture]: a press held and dragged), [drag]
     * the box the column holds. A break lasts as long as its name implies, so it has no resize strip. [movable] is
     * asked at the press — never read in composition, or every past column would recompose with the line.
     */
    held: PeriodSegment? = null,
    drag: PeriodDragState? = null,
    onDragChange: (PeriodDragState?) -> Unit = {},
    movable: () -> Boolean = { false },
    atLine: (kind: String, range: TaskTimeRange) -> TaskTimeRange? = { _, range -> range },
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit = { _, _, _, _ -> },
    onLockScroll: (Boolean) -> Unit = {},
    onResizingEdge: (PanelResizeEdge?) -> Unit = {},
) {
    val height = (hourHeight * (slice.bottomHour - slice.topHour)).coerceAtLeast(SCREEN_BREAK_MIN_HEIGHT)
    val timeRange = bubbleTimeRange(marker.fullStartMillis, marker.fullEndMillis, tz)
    val heldKey = held?.let(::periodSegmentKey)
    // The held band is drawn by the column, as the box the hand has ([PeriodSegmentMarking]): this one stands aside.
    val isHeld = heldKey != null && drag?.key == heldKey
    val currentHourPx = rememberUpdatedState(with(LocalDensity.current) { hourHeight.toPx() })
    val currentHeightPx = rememberUpdatedState(with(LocalDensity.current) { height.toPx() })
    val noEdge = rememberUpdatedState(0f)
    val currentRecords = rememberUpdatedState(held?.records.orEmpty())
    val currentAtLine = rememberUpdatedState(atLine)
    val currentMovable = rememberUpdatedState(movable)
    Box(
        modifier = Modifier
            .timelineSpan(
                hourHeight, slice.topHour, slice.bottomHour,
                topFollowsLine, bottomFollowsLine, lineDriftHours,
                x = colWidth * slice.xFraction,
                minHeight = SCREEN_BREAK_MIN_HEIGHT,
            )
            .width(colWidth * slice.widthFraction)
            // On the ANCESTOR of the hover tiles, like a period box's: the tiles never consume.
            .then(
                if (heldKey == null) Modifier
                else Modifier.periodBoxGesture(
                    heldKey, LocalCalendarElementDrag.current.takenOver, noEdge, currentHeightPx, currentHourPx, currentRecords, currentAtLine,
                    resizable = false, enabled = { currentMovable.value() },
                    onDragChange = onDragChange, onCommitBounds = onCommitBounds, onLockScroll = onLockScroll,
                    onResizingEdge = onResizingEdge,
                ),
            ),
    ) {
        // A break falling at midnight has the day's own date written where its name goes, so the name is
        // inset below the badge — and dropped when the band has no room for it there, which is the same
        // answer, by the same rule, as a band too short to hold the name at all ([labelInset]).
        ScreenBreakSegment(
            title = marker.title,
            showTitle = labelInset != null && height >= labelInset + SCREEN_BREAK_LABEL_MIN_HEIGHT,
            titleTopInset = labelInset ?: 0.dp,
            outline = marker.outline,
            modifier = Modifier.fillMaxWidth().height(height).graphicsLayer { alpha = if (isHeld) 0f else 1f },
        )
        // PRD §8: tiled by whatever else covers each sub-range (see [bubbleHoverZones]), so the bubble
        // stacks those sections below this screen break's own. The zones are mapped onto the RENDERED
        // [height], which is the break's own duration down to the hairline [SCREEN_BREAK_MIN_HEIGHT]: a
        // sub-minute look-away is a hard target at an ordinary zoom, and that is the price of not
        // overstating it on the calendar — the zoom (see [MAX_CALENDAR_ZOOM]) is what brings it under the
        // cursor. Whatever the band does cover, it takes the hover first: the pointer must not fall through
        // to the sleep band beneath and have the bubble name that instead of the break.
        val span = slice.bottomHour - slice.topHour
        val ownOverlay =
            BubbleOverlay(
                slice.topHour,
                slice.bottomHour,
                CalendarBubbleSection(CalendarBubbleSection.Kind.Break, marker.title, timeRange),
            )
        bubbleHoverZones(slice.topHour, slice.bottomHour, listOf(ownOverlay) + underOverlays).forEach { zone ->
            val fracTop = if (span > 0f) (zone.top - slice.topHour) / span else 0f
            val fracBottom = if (span > 0f) (zone.bottom - slice.topHour) / span else 1f
            Box(
                Modifier
                    .offset(y = height * fracTop)
                    .fillMaxWidth()
                    .height(height * (fracBottom - fracTop))
                    .calendarTitleHover(zone.sections, hoverScope),
            )
        }
    }
}

/**
 * PRD §15: the body of a [ScreenBreakBand] — one span, of one kind, painted one way.
 *
 * PRD §8/§15: a break is drawn as the EMPTY OUTLINED BOX every restrictive period is, in the colour that
 * says who placed it — and the three breaks are placed by neither the user nor a standing rule but by the
 * recurrence bars, so that colour is **grey** ([SchedulerDomain.PanelOutline.Dynamic]). No fill and no
 * marking inside it: a break is a stretch a resilient task may legitimately be working through, and anything
 * painted across it would repaint that task's own block.
 *
 * The label is drawn only where the band has ROOM for it ([showTitle], gated on
 * [SCREEN_BREAK_LABEL_MIN_HEIGHT] by the caller): naming the period is how the three breaks are told apart,
 * but a band is never stretched to make room — that overstated a 20-second look-away by minutes and drew it
 * across the task panel beside it. Un-named, the band is still an outlined box (down to the
 * [SCREEN_BREAK_MIN_HEIGHT] hairline, where the two edges meet and it reads as one grey line), the hover
 * bubble still names it, and the zoom still grows it until the text fits. A name too wide for the column
 * ellipsises; the hover bubble carries it whole.
 *
 * There is no hollow half either. A break used to be read as a *shape* — a closed head and a tail accepting
 * the off-screen work. A break has no shape now, so a band that was part solid and part hollow would state a
 * distinction the scheduler no longer makes.
 */
@Composable
private fun ScreenBreakSegment(
    title: String,
    showTitle: Boolean,
    /** PRD §8: how far below the band's top the name is written — see [calendarLabelSlots]. */
    titleTopInset: Dp,
    /** PRD §8: who placed this period — grey for the three dynamic ones. See [outlineColor]. */
    outline: SchedulerDomain.PanelOutline,
    modifier: Modifier,
) {
    Box(
        modifier = modifier
            .clipToBounds()
            .then(
                outlineColor(outline)?.let {
                    Modifier.border(USER_PLACED_BORDER_DP, it, RoundedCornerShape(3.dp))
                } ?: Modifier,
            ),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (showTitle) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = CalColors.muted,
                modifier = Modifier.padding(horizontal = 4.dp).padding(top = titleTopInset),
            )
        }
    }
}

/**
 * PRD §8 hover bubble: ONE section of it. The bubble is a STACK of sections, because the calendar
 * deliberately draws its elements across each other — a task inside a sleep window, a screen break over
 * that task, and the two "nobody unlocked" LAYERS hatched across all of it. Each of those is a section, so
 * one hover names everything true at the instant under the cursor instead of one element's report silently
 * overwriting another's.
 *
 * [Kind.rank] is the user's ordering, read top to bottom:
 * `reminder > alarm/timer ring > task = break > inactivity = sleep > no computer unlocked = no phone unlocked`.
 *
 * **The ZERO-DURATION MARKERS lead it, and that is one rule for both of them.** A §14 reminder tag and a
 * §18 alarm/timer ring are the two things the calendar draws that are an INSTANT rather than a span: they
 * sit on top of the panels, they are what the cursor is on wherever they are drawn, and each hides whatever
 * it covers. So each reports its own section FIRST and stacks the panel, the band and the layers under it
 * below, exactly as a screen-break band does (see [ScreenBreakBand]'s `underOverlays`). The tag outranks the
 * ring for the same reason it is emitted after it — it is drawn over it.
 *
 * A ring needs saying twice as loudly as a tag does, because a ring is INERT: it registers no click, so
 * nothing about drawing it forces anybody to notice that hovering it named only the task panel underneath.
 */
data class CalendarBubbleSection(
    val kind: Kind,
    val title: String,
    /**
     * The section's second line — its start–end times, plus (for a task) the "Open: …" device line. Null
     * for a section with no time range of its own.
     */
    val times: String? = null,
    /**
     * The task this section NAMES, so the bubble can write it in that task's colour like every other place
     * one is named ([TaskTitleLabel]). Null for a section that names no task — a break, a grey period, an
     * alarm, a reminder.
     */
    val taskId: TaskId? = null,
) {
    /** What a section is about. Equal [rank]s are deliberate ties (see [orderedBubbleSections]). */
    enum class Kind(val rank: Int) {
        // The ranks are [org.example.project.scheduler.domain.CalendarBubbleRank]'s — the Search window's
        // "calendar bubble order" sort reads the same declaration.
        Reminder(org.example.project.scheduler.domain.CalendarBubbleRank.REMINDER),
        Alarm(org.example.project.scheduler.domain.CalendarBubbleRank.RING),
        Task(org.example.project.scheduler.domain.CalendarBubbleRank.TASK),
        Break(org.example.project.scheduler.domain.CalendarBubbleRank.BREAK),
        Inactivity(org.example.project.scheduler.domain.CalendarBubbleRank.PERIOD),
        Sleep(org.example.project.scheduler.domain.CalendarBubbleRank.PERIOD),
        NoScreen(org.example.project.scheduler.domain.CalendarBubbleRank.PERIOD),
        NoComputerUnlocked(org.example.project.scheduler.domain.CalendarBubbleRank.LAYER),
        NoPhoneUnlocked(org.example.project.scheduler.domain.CalendarBubbleRank.LAYER),
    }
}

/**
 * PRD §8: **the three things a day column draws OVER its panels, bottom to top.**
 *
 * ONE declaration, because it settles two questions that must never disagree: the EMISSION order in
 * [DayColumn] (what is composed last is painted and hit-tested on top) and what each of the three owes the
 * hover bubble (every one of them it hides, stacked under its own section — [overlaysUnder]). They were
 * spelled out by hand at each call site and they drifted apart: the 2026-09-04 z-order fix lifted the §14
 * tags to the top and left the §18 rings where they were, UNDER the §15 bands, while
 * [CalendarBubbleSection.Kind] went on ranking a ring above a break. The paint and the bubble were then
 * answering the same question two ways, and the paint was the wrong one.
 *
 * The two ZERO-DURATION markers are top-most because each is a thing the user must reach at an INSTANT: a
 * §14 tag is clicked, a §18 ring is opaque and names a boundary that a band would otherwise cover (a marker
 * is a fixed height whatever the zoom, so zoomed out its rectangle is minutes wide and a 20-s look-away
 * lands inside it). The tag is over the ring, which is PRD §8's own order — `reminder > alarm/timer ring`.
 */
internal enum class CalendarOverlayLayer { ScreenBreak, Ring, Tag }

/**
 * PRD §8: the bubble sections [layer] stacks UNDER its own — every layer below it, then the panels
 * ([DayColumn]'s `underPanelOverlays`, which is beneath all three).
 *
 * An element never stacks itself and never one drawn above it: what is above is what the cursor is actually
 * on, and it is that element's business to name what IT hides.
 */
internal fun overlaysUnder(
    layer: CalendarOverlayLayer,
    screenBreaks: List<BubbleOverlay>,
    rings: List<BubbleOverlay>,
    panels: List<BubbleOverlay>,
): List<BubbleOverlay> = buildList {
    if (layer > CalendarOverlayLayer.Ring) addAll(rings)
    if (layer > CalendarOverlayLayer.ScreenBreak) addAll(screenBreaks)
    addAll(panels)
}

/**
 * PRD §8: [sections] in the order the bubble draws them, top to bottom — by [CalendarBubbleSection.Kind.rank],
 * ties in collection order (the sort is stable), duplicates dropped. The two zero-duration markers outrank
 * everything, a §14 reminder over a §18 ring: they are the top-most things drawn, so they are named first.
 *
 * The one exclusion, the user's rule: **when there is a break there can't be a task**. A §15 screen break
 * SUSPENDS the chunk it lands in rather than cutting it, so the task's panel really does span the break —
 * but the user is not on that task during it, so naming it would be a lie. The break's section replaces it;
 * the grey periods and the layers still stack underneath.
 */
fun orderedBubbleSections(sections: List<CalendarBubbleSection>): List<CalendarBubbleSection> {
    val hasBreak = sections.any { it.kind == CalendarBubbleSection.Kind.Break }
    return sections
        .filterNot { hasBreak && it.kind == CalendarBubbleSection.Kind.Task }
        .distinct()
        .sortedBy { it.kind.rank }
}

/**
 * PRD §8: a bubble section covering the hour-of-day sub-range `[top, bottom]` of the element being tiled.
 * Feeding these to [bubbleHoverZones] cuts the element into sub-ranges of CONSTANT section stack.
 */
internal class BubbleOverlay(val top: Float, val bottom: Float, val section: CalendarBubbleSection)

/** One hover tile of an element: the sub-range `[top, bottom]` and the sections covering all of it. */
internal class BubbleHoverZone(val top: Float, val bottom: Float, val sections: List<CalendarBubbleSection>)

/**
 * Tiles `[top, bottom]` at every [overlays] boundary strictly inside it — plus every [extraCuts] boundary,
 * which cut the tiling without contributing a section — so each tile is covered by one constant set of
 * sections and can carry a single hover reporter.
 *
 * Tiling rather than nesting is the calendar's rule for hover: two hover reporters at the same position
 * race unpredictably, because a parent's Move overwrites the child's report.
 *
 * [extraCuts] is what a resize edge is made of: the grab strip needs a tile of its own to hang the resize
 * cursor on, and it must be a tile of THIS tiling — carrying the same sections as the rest of the element —
 * because a cursor-only Box laid over the element would win the hit test and the bubble would vanish on
 * exactly the edge the user is aiming at (see [CalendarHoverTiles]).
 */
internal fun bubbleHoverZones(
    top: Float,
    bottom: Float,
    overlays: List<BubbleOverlay>,
    extraCuts: List<Float> = emptyList(),
): List<BubbleHoverZone> {
    fun sectionsAt(instant: Float) =
        overlays.filter { it.top <= instant && it.bottom >= instant }.map { it.section }
    // A zero-length span still has to report: a sub-minute look-away is drawn at a coerced minimum height
    // (see [ScreenBreakBand]), so an empty tiling would leave a visible band un-hoverable.
    if (bottom <= top) return listOf(BubbleHoverZone(top, bottom, sectionsAt(top)))
    val cuts = mutableListOf(top, bottom)
    for (o in overlays) {
        if (o.top > top && o.top < bottom) cuts.add(o.top)
        if (o.bottom > top && o.bottom < bottom) cuts.add(o.bottom)
    }
    for (c in extraCuts) {
        if (c > top && c < bottom) cuts.add(c)
    }
    cuts.sort()
    val zones = mutableListOf<BubbleHoverZone>()
    for (i in 0 until cuts.size - 1) {
        val a = cuts[i]
        val b = cuts[i + 1]
        if (b - a <= 1e-5f) continue
        zones += BubbleHoverZone(a, b, sectionsAt((a + b) / 2f))
    }
    return zones
}

/**
 * PRD §8: one grab strip inside an element's hover tiling — the sub-range of `[top, bottom]` a press takes
 * as a resize, together with the side of the panel that press would move.
 *
 * The span and the shape are ONE value because the cursor must promise exactly what the press grabs: a
 * strip whose cursor is chosen somewhere else is how the two start disagreeing.
 */
private data class CalendarResizeStrip(
    val span: ClosedFloatingPointRange<Float>,
    val edge: PanelResizeEdge,
)

/**
 * PRD §8: draws one element's hover tiles — [bubbleHoverZones] over `[top, bottom]`, each tile a Box
 * reporting its own section stack — and hangs each [CalendarResizeStrip]'s cursor on the tiles inside it.
 *
 * **The cursor rides the hover tile itself; it is never a lid over it.** A Box carrying only
 * `pointerHoverIcon` is still a pointer-input node, so it wins the hit test against the tile underneath and
 * that tile stops receiving Enter/Move — which is how the resize strips used to swallow the bubble on the
 * very edge the user was aiming at. One element, one reporter, one cursor: the tiling is what makes the
 * shape a property of the tile instead of a second layer.
 *
 * The right-click menu and the drag/resize gesture are unaffected either way: both live on ANCESTORS of
 * these tiles (the day column and the block's slice), which stay on the hit path of whatever tile is hit.
 */
@Composable
private fun CalendarHoverTiles(
    top: Float,
    bottom: Float,
    overlays: List<BubbleOverlay>,
    hourHeight: Dp,
    hoverScope: CalendarTitleHoverScope,
    /** The sub-ranges of `[top, bottom]` that grab a resize edge — see [CalendarBlock] / [WeightHandle]. */
    resizeStrips: List<CalendarResizeStrip> = emptyList(),
) {
    val cuts = resizeStrips.flatMap { listOf(it.span.start, it.span.endInclusive) }
    bubbleHoverZones(top, bottom, overlays, cuts).forEach { zone ->
        val mid = (zone.top + zone.bottom) / 2f
        // Each strip carries its OWN shape: the cursor names the side the press would take, so the top and
        // bottom strips of one block — and the two halves of one [WeightHandle] — never look alike.
        val cursor = resizeStrips.firstOrNull { mid in it.span }?.let { panelResizePointerIcon(it.edge) }
        // A tile with neither a section to report nor a cursor to show would be an empty hit-test node
        // over whatever is underneath — emit nothing.
        if (zone.sections.isEmpty() && cursor == null) return@forEach
        Box(
            Modifier
                .offset(y = hourHeight * (zone.top - top))
                .fillMaxWidth()
                .height(hourHeight * (zone.bottom - zone.top))
                .then(if (cursor != null) Modifier.pointerHoverIcon(cursor) else Modifier)
                .then(
                    if (zone.sections.isEmpty()) Modifier
                    else Modifier.calendarTitleHover(zone.sections, hoverScope),
                ),
        )
    }
}

/**
 * PRD §8: the bubble overlays a placed block contributes over the hour range `[top, bottom]` — its own
 * section, over the whole of it.
 *
 * Shared by the block's own tiles and by the [WeightHandle] drawn ON TOP of the block (a handle must report
 * the panel it covers, or the bubble would blink out along every shared-width edge); a second reading is how
 * the two would start naming a panel differently.
 */
private fun blockBubbleOverlays(
    record: PlacedRecord,
    top: Float,
    bottom: Float,
    tz: TimeZone,
): List<BubbleOverlay> {
    val timeRange = bubbleTimeRange(record.fullStartMillis, record.fullEndMillis, tz)
    return listOf(BubbleOverlay(top, bottom, panelBubbleSection(record, tz, timeRange)))
}

/** PRD §8: which bubble section one of the two decorative [SchedulerDomain.ActivityLayer]s contributes. */
private fun bubbleKind(layer: SchedulerDomain.ActivityLayer): CalendarBubbleSection.Kind =
    when (layer) {
        SchedulerDomain.ActivityLayer.NoComputerUnlocked -> CalendarBubbleSection.Kind.NoComputerUnlocked
        SchedulerDomain.ActivityLayer.NoPhoneUnlocked -> CalendarBubbleSection.Kind.NoPhoneUnlocked
    }

/**
 * PRD §8: the bubble section a placed panel / derived band contributes — a real task, a §15 screen break, or
 * one of the grey / no-screen periods. [times] overrides the default start–end line (the block path appends
 * its "Open: …" device line to it).
 */
private fun panelBubbleSection(r: PlacedRecord, tz: TimeZone, times: String? = null): CalendarBubbleSection {
    val kind =
        when {
            r.screenBreak -> CalendarBubbleSection.Kind.Break
            r.sleep -> CalendarBubbleSection.Kind.Sleep
            r.noScreen -> CalendarBubbleSection.Kind.NoScreen
            r.inactivity -> CalendarBubbleSection.Kind.Inactivity
            else -> CalendarBubbleSection.Kind.Task
        }
    // `calendar_requirements.md`: the categories this interval carries, under its times.
    val line = (times ?: placedTimeRange(r, tz)) + if (r.categories.isEmpty()) "" else "\n" + r.categories.joinToString(", ")
    return CalendarBubbleSection(kind, underHoverTitle(r), line, r.taskId)
}

/**
 * PRD §8: **the sections a period's COMPANIONS contribute** ([PeriodKindConfig.impliedKinds]) — each is a
 * period in force over the same span, so the bubble names it exactly as it names the period itself (a sleep
 * window's "No screen", a wind-down hour's). The same config the box's drawings read
 * ([PeriodKindConfig.boxDrawings]), so the bubble names what the pattern paints.
 *
 * The two layer kinds are left out for the reason the box leaves out their drawing: the layer band unions a
 * period's assertion with the OS evidence and names itself ([bubbleKind]), so naming them here would say one
 * statement twice.
 */
internal fun companionBubbleSections(
    kind: String,
    config: PeriodKindConfig,
    times: String,
): List<CalendarBubbleSection> =
    if (kind.isBlank()) {
        emptyList()
    } else {
        config.impliedKinds(kind).filterNot { it in PeriodKinds.LAYER_KINDS }.map { companion ->
            val sectionKind =
                when (companion) {
                    PeriodKinds.SLEEP -> CalendarBubbleSection.Kind.Sleep
                    PeriodKinds.NO_SCREEN -> CalendarBubbleSection.Kind.NoScreen
                    else -> CalendarBubbleSection.Kind.Inactivity
                }
            CalendarBubbleSection(sectionKind, companion.replaceFirstChar { it.uppercase() }, times)
        }
    }

/** PRD §8/§12: a placed element's true (un-clipped) start–end line; an open-ended start shows "∞". */
private fun placedTimeRange(r: PlacedRecord, tz: TimeZone): String =
    bubbleTimeRange(r.fullStartMillis, r.fullEndMillis, tz, r.openStart)

/**
 * PRD §8 hover: the section stack the cursor is currently over, and where. [pos] is the cursor position in
 * the calendar **viewport's** coordinates (not the scrolling content), so the bubble overlay sits next to
 * the pointer and follows it even while the grid scrolls under a still cursor. [ownerId] identifies the
 * reporting element so a stale `Exit` from the element the cursor just left can't clear a hover the newly
 * entered element has already set.
 */
private class CalendarTitleHover(
    val ownerId: Any,
    val sections: List<CalendarBubbleSection>,
    val pos: Offset,
    /** docs/general/window_row.md § caller: the element under the cursor, in viewport space — the row its bubble sticks to. */
    val row: androidx.compose.ui.geometry.Rect?,
)

/**
 * Plumbing handed to every hoverable calendar element so it can report the title under the cursor up to the
 * single viewport-level bubble overlay. Driving the bubble from the elements (rather than a foundation
 * `TooltipArea`/`Popup`) is what fixes the "catch the bubble" bug: the popup used to be its own hit-test
 * layer that stole hover the instant the cursor reached it, freezing the title; the overlay this feeds is a
 * non-interactive layer (no pointer-input node), so the cursor passes through it to the block beneath, which
 * keeps reporting and the bubble keeps tracking.
 */
private class CalendarTitleHoverScope(
    val viewportCoords: () -> LayoutCoordinates?,
    val currentOwner: () -> Any?,
    val onHover: (CalendarTitleHover?) -> Unit,
    /** The calendar and its bubble, one hover pop-up: the pointer crossing into the bubble keeps it ([HoverBubbleWindow]). */
    val hover: MenuHoverTracker,
)

/**
 * Reports [title] (and the cursor's viewport position) to [scope] while the pointer is over this element, and
 * clears it on exit. Observes pointer events at the Main pass without consuming them, so it never interferes
 * with the block's drag/resize gesture or the column's right-click menu.
 */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.calendarTitleHover(
    sections: List<CalendarBubbleSection>,
    scope: CalendarTitleHoverScope,
    /** The element's top and bottom in the tile's parent, in pixels, where the parent is no element of its own (the column). */
    rowSpan: Pair<Float, Float>? = null,
): Modifier = composed {
    val ownerId = remember { Any() }
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // The single funnel every hover report passes through, so the user's section ordering is applied in
    // exactly one place. Held in a [rememberUpdatedState] because the pointer-input nodes below are keyed
    // on the event type alone (a long-lived coroutine that must not restart mid-gesture) and would
    // otherwise keep reporting the sections of the FIRST composition — these change on every plan.
    val current = rememberUpdatedState(orderedBubbleSections(sections))
    val rowSpan = rememberUpdatedState(rowSpan)
    val report: (Offset) -> Unit = report@{ local ->
        val viewport = scope.viewportCoords()?.takeIf { it.isAttached } ?: return@report
        val self = coords?.takeIf { it.isAttached } ?: return@report
        val pos = viewport.localPositionOf(self, local)
        // The element under the cursor: the box the tile is drawn in (a block, a break), or the part of the column a
        // background element spans ([rowSpan]).
        val element = self.parentLayoutCoordinates?.takeIf { it.isAttached }
        val row = element?.let { e ->
            val span = rowSpan.value
            val box = if (span == null) androidx.compose.ui.geometry.Rect(Offset.Zero, androidx.compose.ui.geometry.Size(e.size.width.toFloat(), e.size.height.toFloat()))
            else androidx.compose.ui.geometry.Rect(0f, span.first, e.size.width.toFloat(), span.second)
            androidx.compose.ui.geometry.Rect(viewport.localPositionOf(e, box.topLeft), viewport.localPositionOf(e, box.bottomRight))
        }
        scope.onHover(CalendarTitleHover(ownerId, current.value, pos, row))
    }
    this
        .onGloballyPositioned { coords = it }
        .onPointerEventCompat(PointerEventType.Enter) { report(it.changes.first().position) }
        .onPointerEventCompat(PointerEventType.Move) { report(it.changes.first().position) }
        // Left, the bubble goes once the pointer is in none of the calendar's elements nor the bubble ([CalendarTitleHoverScope.hover]);
        // a press on an element is the element's, never a pin.
        .reportsHover(scope.hover, pinOnPress = false)
}

/**
 * Multiplatform replacement for desktop Compose's `Modifier.onPointerEvent`: invoke [onEvent] for each
 * pointer event of type [eventType] seen on [pass]. Internal rather than private because the hover bubble a
 * control shows for its keyboard shortcut ([ShortcutHint]) reads hover the same way — a second spelling of
 * "watch the pointer without consuming it" is how two hover surfaces start behaving differently. Built on the common [pointerInput]/[awaitPointerEvent]
 * primitives so it compiles on every target (the desktop extension is JVM/skiko-only). On touch-only
 * Android these hover events (Enter/Move/Exit) simply never fire, which is the correct no-op.
 */
internal fun Modifier.onPointerEventCompat(
    eventType: PointerEventType,
    pass: PointerEventPass = PointerEventPass.Main,
    onEvent: (PointerEvent) -> Unit,
): Modifier = pointerInput(eventType, pass) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(pass)
            if (event.type == eventType) onEvent(event)
        }
    }
}

/**
 * The hover bubble (PRD §8): a pop-up window like any other ([HoverBubbleWindow], user 2026-12-18), its caller the
 * pointer at [pos] (viewport space), placed by docs/general/window_row.md § caller. Its rows are the [sections], already ordered
 * ([orderedBubbleSections]): each its title and times, a section naming a task marked in that task's colour.
 */
@Composable
private fun CalendarTitleBubble(
    sections: List<CalendarBubbleSection>,
    pos: Offset,
    /** The task hues, as every surface naming a task reads them ([TaskTitleLabel]). */
    taskColors: Map<TaskId, Color>,
    hover: MenuHoverTracker,
    /** The pointer moved over the bubble itself ([HoverBubbleWindow]): where it is now, in viewport space. */
    onPointerMoved: (Offset) -> Unit,
    /** The element under the cursor, in viewport space: the row the bubble sticks to ([HoverBubbleWindow]). */
    row: androidx.compose.ui.geometry.Rect?,
    onLeft: () -> Unit,
) {
    if (sections.isEmpty()) return
    val rows = sections.mapIndexed { i, section ->
        "$i" to listOfNotNull(SchedulerDomain.taskTitleLabel(section.title), section.times).joinToString(" · ")
    }
    HoverBubbleWindow(
        name = "calendar",
        at = pos,
        rows = rows,
        hover = hover,
        onLeft = onLeft,
        onPointerMoved = onPointerMoved,
        row = row,
        leading = { id ->
            val color = sections.getOrNull(id.toIntOrNull() ?: -1)?.taskId?.let { taskColors[it] }
            if (color != null) Box(Modifier.size(10.dp).background(color, RoundedCornerShape(2.dp)))
        },
    )
}

/**
 * PRD §14: one reminder tag on the calendar — a small checkable chip, not a draggable block.
 *
 * PRD §8: it also REPORTS the hover bubble, its own section first and everything it covers stacked under it
 * ([underOverlays], [reminderBubbleSection]). It has to: a tag is the top-most thing the column draws AND a
 * pointer-input node (it is clicked), so it wins the hit test against the tiles beneath and they stop
 * receiving Enter/Move — hovering one named nothing at all.
 *
 * The click lives on the OUTER Box, an ANCESTOR of the hover tiles, which is the whole of why adding them
 * cannot cost the tag its click: an ancestor stays on the hit path of whatever descendant is hit. A sibling
 * layer of tiles would be the "lid over the tile" mistake ([CalendarHoverTiles]) with the roles swapped —
 * the tiles would eat the one click on the calendar that has to land.
 *
 * [topHour] is where the tag is DRAWN (an overdue tag rides the now-line, a checked one freezes where it was
 * checked), not when the reminder is due — that is what the tag covers, and so what it owes the bubble.
 */
@Composable
private fun ReminderTag(
    tag: PlacedRecord,
    topHour: Float,
    hourHeight: Dp,
    underOverlays: List<BubbleOverlay>,
    tz: TimeZone,
    hoverScope: CalendarTitleHoverScope,
    modifier: Modifier = Modifier,
    /**
     * User rule 2026-10-07 (*"the block (or chip) being dragged is the one at the top of the priority rank"*): the tag
     * was dragged by this much time — a mouse double click whose second press is kept down and dragged, as a ring is.
     */
    onMoveBy: (deltaMillis: Long) -> Unit = {},
    onLockScroll: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    // How far the held tag has been dragged (px); null = not held. Only the drawing follows it ([AlarmMarker]).
    val held = LocalCalendarElementDrag.current
    var dragPx by remember(tag.entryId, tag.fullStartMillis) { mutableStateOf<Float?>(null) }
    val currentHourHeightPx = rememberUpdatedState(with(LocalDensity.current) { hourHeight.toPx() })
    val currentOnMoveBy = rememberUpdatedState(onMoveBy)
    val currentOnClick = rememberUpdatedState(onClick)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(REMINDER_TAG_HEIGHT)
            .graphicsLayer { translationY = dragPx ?: 0f }
            .padding(horizontal = 2.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (tag.checked) CalColors.muted.copy(alpha = 0.3f) else CalColors.accent)
            // PRD §8: the outline, from the same [outlineColor] funnel every other block reads — blue for a
            // tag, which is added from the calendar's own menu ([SchedulerDomain.reminderTagOutline], asked
            // in App.kt like every other record's). The colour is NOT picked here: picking it here is how
            // the §18 ring beside this one ended up blue.
            .then(
                outlineColor(tag.outline)?.let {
                    Modifier.border(USER_PLACED_BORDER_DP, it, RoundedCornerShape(4.dp))
                } ?: Modifier,
            )
            .clickOrDoubleClickHeldDrag(
                tag.entryId, tag.fullStartMillis, held.takenOver, currentHourHeightPx, currentOnClick, currentOnMoveBy, onLockScroll,
            ) {
                dragPx = it
                held.own = ownMarkDrag(tag, it, currentHourHeightPx.value) { dragPx = null }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (tag.checked) "☑" else "☐",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
            Text(
                text = tag.title,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        // The tag's own rectangle, tiled by whatever else covers each sub-range of it — one reporter per
        // tile, never a nest ([bubbleHoverZones]). The tag is a fixed height whatever the zoom, so its span
        // in hours is that height divided by the hour: at the zoom ceiling it is a sliver of a minute, at
        // zoom 1 the better part of an hour, and either way what the bubble names under it is what is
        // actually hidden behind it.
        val span = if (hourHeight > 0.dp) REMINDER_TAG_HEIGHT / hourHeight else 0f
        CalendarHoverTiles(
            top = topHour,
            bottom = topHour + span,
            overlays = listOf(
                BubbleOverlay(topHour, topHour + span, reminderBubbleSection(tag, tz)),
            ) + underOverlays,
            hourHeight = hourHeight,
            hoverScope = hoverScope,
        )
    }
}

/**
 * PRD §8/§14: the bubble section a reminder tag contributes — its title and the time the reminder is FOR.
 *
 * That is the reminder's own instant, never where the tag happens to sit: an unchecked overdue one is parked
 * on the now-line and a checked one is frozen at the moment it was ticked off, and neither of those is what
 * the user is asking when they hover it. A reminder has no duration, so the line is one time, not a range.
 */
internal fun reminderBubbleSection(tag: PlacedRecord, tz: TimeZone): CalendarBubbleSection =
    CalendarBubbleSection(
        CalendarBubbleSection.Kind.Reminder,
        tag.title,
        formatHms(tag.fullStartMillis, tz),
    )

/**
 * PRD §14 / user rule 2026-10-07: **a reminder tag's two gestures on one node** — a click checks it off, a double
 * click whose second press is kept down and dragged moves it ([doubleClickHeldDrag]'s rule, for a node that also has
 * a click). The click is told once the double-tap window has passed with no second press (a touch tap at once: a
 * finger drags nothing here), so a drag never checks the tag on its way; a second press released without a drag is the
 * click. [onDragPx] and [onMoveBy] are the ring's.
 */
private fun Modifier.clickOrDoubleClickHeldDrag(
    key1: Any?,
    key2: Any?,
    /** [CalendarElementDrag.takenOver]. */
    takenOver: Int,
    hourHeightPx: State<Float>,
    onClick: State<() -> Unit>,
    onMoveBy: State<(deltaMillis: Long) -> Unit>,
    onLockScroll: (Boolean) -> Unit,
    onDragPx: (Float?) -> Unit,
): Modifier =
    pointerInput(key1, key2, takenOver) {
        val touchSlop = viewConfiguration.touchSlop
        val doubleTapWindowMs = viewConfiguration.doubleTapTimeoutMillis
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A right-click is the column's menu.
            if (down.isConsumed || currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
            down.consume()
            var moved = 0f
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                moved += change.positionChangeIgnoreConsumed().getDistance()
                if (!change.pressed) break
            }
            // A press that travelled is neither.
            if (moved > touchSlop) return@awaitEachGesture
            if (down.type == PointerType.Touch) {
                onClick.value()
                return@awaitEachGesture
            }
            val second = withTimeoutOrNull(doubleTapWindowMs) { awaitFirstDown(requireUnconsumed = false) }
            if (second == null || currentEvent.buttons.isSecondaryPressed) {
                onClick.value()
                return@awaitEachGesture
            }
            second.consume()
            var started = false
            var movedPx = 0f
            onLockScroll(true)
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (!event.changes.any { it.pressed }) {
                        val scale = hourHeightPx.value
                        if (started && scale > 0f) onMoveBy.value(((movedPx / scale) * 3_600_000f).toLong())
                        else if (!started) onClick.value()
                        break
                    }
                    val change = event.changes.firstOrNull { it.id == second.id } ?: event.changes.first()
                    val delta = change.positionChangeIgnoreConsumed()
                    if (delta.y != 0f) started = true
                    change.consume()
                    if (started) {
                        movedPx += delta.y
                        onDragPx(movedPx)
                    }
                }
            } finally {
                onLockScroll(false)
                onDragPx(null)
            }
        }
    }

/**
 * PRD §8 (user rule 2026-10-02): **the one gesture that moves a ring or a past screen break — a mouse DOUBLE click
 * whose second press is kept down and dragged.** A plain press-and-drag moves nothing, so neither is moved by a click
 * that slipped; a right-click is the column's menu and a touch drag scrolls the grid (PRD §8, phone).
 *
 * [onDragPx] is told how far the held element has been dragged (px), and null when the press ends; [onMoveBy] is the
 * release, as a time. Only the DRAWING may follow [onDragPx]: the node holding the gesture stays put, or the pointer's
 * own position would move with it and the drag stall. [hourHeightPx] and [onMoveBy] are read live — the gesture
 * outlives a zoom — and so is [enabled], asked at each press: a press it refuses is left to whatever is underneath.
 */
private fun Modifier.doubleClickHeldDrag(
    key1: Any?,
    key2: Any?,
    /** [CalendarElementDrag.takenOver]. */
    takenOver: Int,
    hourHeightPx: State<Float>,
    onMoveBy: State<(deltaMillis: Long) -> Unit>,
    onLockScroll: (Boolean) -> Unit,
    enabled: () -> Boolean = { true },
    onDragPx: (Float?) -> Unit,
): Modifier =
    pointerInput(key1, key2, takenOver) {
        val touchSlop = viewConfiguration.touchSlop
        val doubleTapWindowMs = viewConfiguration.doubleTapTimeoutMillis
        // The previous press that was a plain click (no drag), so the next one can be told as the second of a
        // double click.
        var lastTapUptime = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed || currentEvent.buttons.isSecondaryPressed || down.type == PointerType.Touch || !enabled()) {
                return@awaitEachGesture
            }
            if (down.uptimeMillis - lastTapUptime > doubleTapWindowMs) {
                var moved = 0f
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    moved += change.positionChangeIgnoreConsumed().getDistance()
                    if (!change.pressed) break
                }
                lastTapUptime = if (moved <= touchSlop) down.uptimeMillis else 0L
                return@awaitEachGesture
            }
            lastTapUptime = 0L
            down.consume()
            var started = false
            var movedPx = 0f
            onLockScroll(true)
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (!event.changes.any { it.pressed }) {
                        val scale = hourHeightPx.value
                        if (started && scale > 0f) onMoveBy.value(((movedPx / scale) * 3_600_000f).toLong())
                        break
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                    val delta = change.positionChangeIgnoreConsumed()
                    // No slop here: the double click has already said this press is a drag, so the element follows
                    // the pointer from its first pixel (a slop left a radius around the press in which it did not
                    // move).
                    if (delta.y != 0f) started = true
                    change.consume()
                    if (started) {
                        movedPx += delta.y
                        onDragPx(movedPx)
                    }
                }
            } finally {
                onLockScroll(false)
                onDragPx(null)
            }
        }
    }

/**
 * PRD §18 Alarms and Timers: one ring on the calendar — an alarm's, or (when [PlacedRecord.timer] is set) a
 * running timer's. Zero duration, so it draws as a fixed-height marker at its instant rather than a
 * height-proportional block, and it is inert — neither is a task, so there is nothing to check off, drag or
 * edit here (the Alarms window owns both). The label falls back to what the ring IS — an alarm's time of
 * day, a timer's duration — so a nameless one still says what it is, and the icon is the only thing that
 * tells the two apart.
 *
 * PRD §8: it also REPORTS the hover bubble — its own section first ([alarmBubbleSection]), then everything
 * it covers ([underOverlays]) — for the same reason a §14 tag does, and it is the case that is easiest to
 * forget precisely BECAUSE the marker is inert. A tag is a pointer-input node, so leaving it silent showed
 * up at once as a bubble that named nothing; a ring registers no input at all, so the tiles beneath went on
 * reporting and the bubble named the task panel under the ring, looking right while never once mentioning
 * the ring the cursor was on. An opaque marker owes the bubble what it hides whether or not it is clickable.
 *
 * [topHour] is where the marker is DRAWN — the stacking sweep pushes coinciding rings down, so it is not
 * simply the ring's own instant. The section still names the instant; only the tiles use the drawn position.
 */
@Composable
private fun AlarmMarker(
    marker: PlacedRecord,
    topHour: Float,
    hourHeight: Dp,
    /** PRD §8: the bubble sections stacked under this marker's own — the panels and bands it hides. */
    underOverlays: List<BubbleOverlay>,
    tz: TimeZone,
    hoverScope: CalendarTitleHoverScope,
    modifier: Modifier = Modifier,
    /**
     * PRD §8: the ring was dragged by this much time — a mouse DOUBLE click whose second press is kept down
     * and dragged, committed on release (a plain press-and-drag moves nothing). The ring is
     * drawn BLUE while it is held — it is being placed on the calendar — and stays blue afterwards
     * ([SchedulerDomain.ringOutline]).
     */
    onMoveBy: (deltaMillis: Long) -> Unit = {},
    onLockScroll: (Boolean) -> Unit = {},
) {
    // How far the held ring has been dragged (px); null = not held. Only the DRAWING below follows it: the
    // node holding the gesture stays put, or the pointer's own position would move with it and the drag stall.
    val held = LocalCalendarElementDrag.current
    var dragPx by remember(marker.entryId, marker.fullStartMillis) { mutableStateOf<Float?>(null) }
    // Read live: the gesture outlives a zoom ([DayColumn]'s `currentHourHeightPx`).
    val currentHourHeightPx = rememberUpdatedState(with(LocalDensity.current) { hourHeight.toPx() })
    val currentOnMoveBy = rememberUpdatedState(onMoveBy)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ALARM_MARKER_HEIGHT)
            // On the ANCESTOR of the hover tiles, like a §14 tag's click: it stays on the hit path of
            // whichever tile is hit, and the tiles never consume.
            .doubleClickHeldDrag(
                marker.entryId, marker.fullStartMillis, held.takenOver, currentHourHeightPx, currentOnMoveBy, onLockScroll,
            ) {
                dragPx = it
                held.own = ownMarkDrag(marker, it, currentHourHeightPx.value) { dragPx = null }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = dragPx ?: 0f }
                .padding(horizontal = 2.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(CalColors.alarm)
                // PRD §8: the outline, through the same [outlineColor] funnel — ORANGE, because an alarm or
                // a timer is a rule stated in a window off the LEFT MENU
                // ([SchedulerDomain.ringOutline]), exactly like a §17 sleep window, and the calendar's own
                // menu cannot add one at all. Drawn over the ring's own fill, which is what says it is a
                // ring rather than a block. BLUE while it is held, and from then on (the row remembers).
                .then(
                    (if (dragPx != null) CalColors.accent else outlineColor(marker.outline))?.let {
                        Modifier.border(USER_PLACED_BORDER_DP, it, RoundedCornerShape(4.dp))
                    } ?: Modifier,
                )
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = alarmMarkerIcon(marker),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
            Text(
                text = marker.title,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        // The marker's own rectangle, tiled by whatever else covers each sub-range of it — one reporter per
        // tile, never a nest ([bubbleHoverZones]). Fixed height whatever the zoom, exactly like a §14 tag,
        // so its span in hours is that height over the hour.
        val span = if (hourHeight > 0.dp) ALARM_MARKER_HEIGHT / hourHeight else 0f
        CalendarHoverTiles(
            top = topHour,
            bottom = topHour + span,
            overlays = listOf(
                BubbleOverlay(topHour, topHour + span, alarmBubbleSection(marker, tz)),
            ) + underOverlays,
            hourHeight = hourHeight,
            hoverScope = hoverScope,
        )
    }
}

/**
 * PRD §18: which of the two a ring is, said in the one place both the marker and its bubble section read.
 * The icon is the ONLY thing that tells an alarm's ring from a timer's — the label is the user's own text
 * and its fallbacks (a time of day, a duration) are not reliably distinguishable either — so a bubble that
 * dropped it would name a ring less precisely than the marker it is standing in for.
 */
private fun alarmMarkerIcon(marker: PlacedRecord): String = if (marker.timer) "⏳" else "⏰"

/**
 * PRD §8/§18: the bubble section an alarm/timer ring contributes — the marker's own label, and the INSTANT
 * it goes off at.
 *
 * The instant, not the drawn position: coinciding rings are stacked downward so the marker may sit below its
 * own time, and "when does this go off" is the whole of what the user is asking by hovering it. A ring has no
 * duration, so the line is one time and not a range — the same shape as [reminderBubbleSection]'s.
 */
internal fun alarmBubbleSection(marker: PlacedRecord, tz: TimeZone): CalendarBubbleSection =
    CalendarBubbleSection(
        CalendarBubbleSection.Kind.Alarm,
        "${alarmMarkerIcon(marker)} ${marker.title}".trim(),
        formatHms(marker.fullStartMillis, tz),
    )

/**
 * PRD §8 calendar block — one interactive component for EVERY period (task record, scheduled "to do
 * now", or manual entry), drawn identically (same colour) with the same behaviour:
 *  - Press and drag → move (calendar_requirements.md § drag in the calendar, user 2026-12-20); committed once, on
 *    release, via [onCommitBounds]. Where the press is ambiguous the day column opens P instead ([chooseDrag]).
 *    A second press released without a drag opens the editor.
 *  - Grab the top/bottom edge and drag → resize that edge, also committed via [onCommitBounds].
 *  - Double-click (no drag) → open its editor via [onEditChoice], the same funnel the menu's chooser uses:
 *    the block is run through [calendarEditChoices] so the double-click and the chooser row can never open
 *    two different windows for one thing.
 * Right-click (the "edit…" chooser) is handled by the enclosing day column, so a secondary press is
 * left unconsumed here for it to pick up — unless it comes DURING a drag, which it suspends
 * ([HeldBlockDrag]). A moved block keeps its length: it shares the width with the task panels it is carried
 * onto and the periods that refuse it retract, drawn live exactly as the release will leave them; a resize
 * stops at its neighbours. Auto blocks
 * (records/scheduled) become the USER's the moment one is dragged, resized or edited — the gesture IS the
 * existence pin ([SchedulerDomain.pinsAfterHandPlacement]) — so from then on they are drawn like every other
 * block the user placed: the accent-blue outline, and a block the §9 fill is bound by. The title is written
 * on the block and also shows on hover (PRD §8).
 */
/**
 * PRD §8: **what one slice of a task block looks like** — the one drawing, worn by the block at rest
 * ([CalendarBlock]) and by the drag preview's overlay alike, so a block being dragged is drawn exactly as it
 * will be once released.
 *
 * No-screen / inactivity blocks are decorative-patterned, muted blocks — they are not a task, so they take no
 * task's colour. A real task block is drawn in ITS OWN colour (its place in the one colour space the tree
 * partitions, see [org.example.project.scheduler.domain.TaskColorSpace]) as an opaque background, and what is
 * drawn on it takes the colour of highest contrast with it (user rule 2026-10-01); the uniform event blue
 * survives, as the old 30 % wash the markings under it show through, for a block whose task the tree gives
 * no colour — a manual panel on a task no cell points at any more, and every block drawn before the tree has
 * been read.
 */
@Composable
private fun CalendarPanelFace(
    record: PlacedRecord,
    taskColor: Color?,
    slice: PanelSlice,
    colWidth: Dp,
    hourHeight: Dp,
    /** What of the column crosses this block, redrawn over it for contrast ([PanelDecor]); null = nothing. */
    decor: PanelDecor?,
    showTitle: Boolean,
    titleTopInset: Dp,
    titleMaxLines: Int,
) {
    val density = LocalDensity.current
    val muted = record.noScreen || record.inactivity
    val hue = if (muted) CalColors.muted else taskColor ?: CalColors.event
    val onTask = taskColor != null && !muted
    // calendar_requirements.md § width sharing: *"Every block has opacity 100%"* — the wash of a block its task gives no
    // colour is that colour ON the grid, opaque, so what it is drawn above does not show through it.
    val color = if (onTask) hue else hue.copy(alpha = 0.30f).compositeOver(MaterialTheme.colorScheme.background)
    CalendarBlockBody(
        color,
        record.title,
        showTitle = showTitle,
        titleTopInset = titleTopInset,
        titleMaxLines = titleMaxLines,
        titleColor = if (onTask) TaskPalette.foreground(color) else taskColor ?: CalColors.event,
        outline = record.outline,
        provisional = record.provisional,
        lineColor = if (onTask) TaskPalette.foreground(color) else hue,
        decor = decor?.let {
            PanelDecorPlacement(
                decor = it,
                originXPx = with(density) { (colWidth * slice.xFraction).toPx() + 1.dp.toPx() },
                topHour = slice.topHour,
                hourHeightPx = with(density) { hourHeight.toPx() },
                columnWidthPx = with(density) { colWidth.toPx() },
            )
        },
    )
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CalendarBlock(
    record: PlacedRecord,
    slices: List<PanelSlice>,
    hourHeight: Dp,
    others: List<TaskTimeRange>,
    /** Where this block may not appear while it is moved ([refusingBreaks]): it keeps its length across them. */
    refused: List<TaskTimeRange> = emptyList(),
    /** PRD §8: this block's task's own colour, or null for a panel that keeps the default event blue. */
    taskColor: Color?,
    /**
     * PRD §8: the bubble sections this block's own stacks on top of — the grey periods it is drawn inside
     * and the two "nobody unlocked" layers hatched over it. See the column's `contextOverlays`.
     */
    contextOverlays: List<BubbleOverlay> = emptyList(),
    overlapArmed: Boolean,
    /** True while a move/resize preview overlay is showing — hide these (gesture-only) resting slices. */
    previewActive: Boolean,
    /** Reports the in-progress drag bounds (null when not dragging) so the column can draw the live overlay. */
    onPreviewChange: (TaskTimeRange?, shareWidth: Boolean) -> Unit,
    /**
     * PRD §8 (user rule 2026-10-02): a right-click suspended this block's drag at this edge (null: a move),
     * pointer travel and Overlap Mode state. The column takes it from here ([HeldBlockDrag]) — the preview is
     * left as it is and nothing is committed.
     */
    onHoldDrag: (edge: CalendarEdge?, dragPx: Float, armed: Boolean) -> Unit,
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit,
    onLockScroll: (Boolean) -> Unit,
    /**
     * PRD §8: reports the panel side a resize press is holding (null on release) so the grid can keep that
     * cursor up for the whole drag — see `resizingEdge` in [WeekView].
     */
    onResizingEdge: (PanelResizeEdge?) -> Unit,
    hoverScope: CalendarTitleHoverScope,
    tz: TimeZone,
    onEditChoice: (CalendarEditChoice) -> Unit,
    /** PRD §8: how far below its top this block writes its title — see [calendarLabelSlots]. */
    titleTopInset: Dp = 0.dp,
    /** False when the panel is too short to fit its title below the reserved top strip. */
    titleVisible: Boolean = true,
    /** PRD §8: how many lines the title may wrap onto before the next text below it ([CalendarLabelSlot]). */
    titleMaxLines: Int = Int.MAX_VALUE,
    /** ADR 0009: whether an hour this block is cut at follows the now-line — see [timelineSpan]. */
    followsLine: (Float) -> Boolean = { false },
    lineDriftHours: () -> Double = { 0.0 },
    /** What of the column crosses this block, redrawn over it for contrast ([PanelDecor]); null = nothing. */
    decor: PanelDecor? = null,
) {
    val key = calendarBlockKey(record)
    // Read inside the long-lived gesture closure so a mid-drag `O` toggle is picked up immediately.
    val armed = rememberUpdatedState(overlapArmed)
    val density = LocalDensity.current
    val hourHeightPx = with(density) { hourHeight.toPx() }
    val minPx = with(density) { 2.dp.toPx() }

    // Accumulated drag distance (px) for the active gesture; reset after each commit. The live position
    // is reported via [onPreviewChange] and drawn by the column's overlay, not from local preview state.
    var dragPx by remember(key) { mutableStateOf(0f) }
    // A drag Ctrl paused ends the gesture that held it ([CalendarElementDrag.pause]).
    val takenOver = LocalCalendarElementDrag.current.takenOver

    // The SCALE and the NEIGHBOURS, read live for the reason the two edge-zone values below are: this
    // block's gesture is keyed on its entry's id and bounds, so it outlives a zoom and every change to the
    // rest of the day. A stale scale makes a drag or a resize move the panel by the wrong amount after a
    // zoom (`millisDelta` IS the conversion), and stale neighbours snap it around blocks that have moved.
    val currentHourHeightPx = rememberUpdatedState(hourHeightPx)
    val currentOthers = rememberUpdatedState(others)
    val currentRefused = rememberUpdatedState(refused)

    fun millisDelta(px: Float): Long =
        currentHourHeightPx.value.let { if (it <= 0f) 0L else ((px / it) * 3_600_000f).toLong() }

    // The bounds for the current gesture (also what gets committed on release) — [draggedBlockBounds]: a
    // move keeps the block's length and what it is carried over retracts; a resize stops at its neighbours
    // unless Overlap Mode is armed (PRD §8).
    fun gestureBounds(edge: CalendarEdge?): TaskTimeRange =
        draggedBlockBounds(record, edge, millisDelta(dragPx), armed.value, currentOthers.value, currentRefused.value)

    // PRD §8 Overlap Mode: a transparent full-column layer (no pointer handler of its own, so it never
    // steals clicks) that positions this block's horizontal slices absolutely. A non-overlapping block
    // has a single full-width slice = the original block. Each slice carries the shared move/resize
    // gesture; because every slice stays mounted for the whole drag, the gesture that began on one slice
    // is never cancelled by the rest↔drag visual switch.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val colWidth = maxWidth
        slices.forEachIndexed { index, slice ->
            val isFirst = index == 0
            val isLast = index == slices.lastIndex
            val sliceHeight = hourHeight * (slice.bottomHour - slice.topHour)
            val sliceHeightPx = with(density) { sliceHeight.toPx() }.coerceAtLeast(minPx)
            // PRD §8 extend/shorten: the grab strip on the block's true top/bottom edge — 6 dp, capped at a
            // third of the slice so a short slice keeps a central "move" region the press can land in. ONE
            // value: the gesture below decides its resize edge with it and the hover tiles hang the resize
            // cursor on exactly the same strip, so the cursor can never promise a resize the press would not
            // start. Read through [rememberUpdatedState] because the gesture coroutine outlives a zoom.
            val edgePx = minOf(with(density) { RESIZE_EDGE_DP.toPx() }, sliceHeightPx / 3f)
            val edgeHours = if (hourHeightPx > 0f) edgePx / hourHeightPx else 0f
            val currentEdgePx = rememberUpdatedState(edgePx)
            val currentSliceHeightPx = rememberUpdatedState(sliceHeightPx)
            Box(
                modifier = Modifier
                    .timelineSpan(
                        hourHeight, slice.topHour, slice.bottomHour,
                        followsLine(slice.topHour), followsLine(slice.bottomHour), lineDriftHours,
                        x = colWidth * slice.xFraction,
                    )
                    .width(colWidth * slice.widthFraction)
                    // These resting slices (at committed positions) hold the move/resize gesture. While a
                    // preview overlay shows they are hidden — but stay mounted so the gesture is never
                    // cancelled — and the column's live overlay draws the in-progress shared layout.
                    .alpha(if (previewActive) 0f else 1f)
                    .padding(horizontal = 1.dp)
                    // Re-key on the entry's position so the gesture closure re-captures fresh values after
                    // a commit; on slice role so edge zones recompute when the layout changes.
                    .pointerInput(key, record.fullStartMillis, record.fullEndMillis, isFirst, isLast, takenOver) {
                        val touchSlop = viewConfiguration.touchSlop
                        // PRD §8 double-click → open the edit window. Track the previous no-drag tap's
                        // press time across gestures so a second tap within the platform double-tap
                        // window is recognised here (a tap doesn't move/commit, so this is additive).
                        val doubleTapWindowMs = viewConfiguration.doubleTapTimeoutMillis
                        var lastTapUptime = 0L

                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)

                            // A press a DESCENDANT of this slice has already taken is not a move, a resize
                            // or a double-click. (The block's gesture has to sit on the ancestor — that is
                            // what keeps the drag alive across the rest↔preview swap — so a child that wants
                            // a press says "mine" the only way it can, by consuming it.)
                            if (down.isConsumed) return@awaitEachGesture

                            // Right-click → leave it unconsumed so the enclosing day column shows the
                            // Edit/Remove contextual menu for this block (PRD §8).
                            if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
                            // PRD §8 (phone): touch never drags/edits a block directly — a single-finger
                            // drag scrolls the grid, a double tap opens the column's contextual menu
                            // (info at the top, Edit/Remove/move inside). Leave the press unconsumed so
                            // the column and the scroll container see it.
                            if (down.type == PointerType.Touch) return@awaitEachGesture
                            val downUptime = down.uptimeMillis

                            // Resize only on the block's true top (first slice) / bottom (last slice);
                            // an interior slice edge is just a slice boundary, so it moves the block.
                            val localY = down.position.y
                            val grab = currentEdgePx.value
                            val height = currentSliceHeightPx.value
                            val edge = when {
                                isFirst && localY <= grab -> CalendarEdge.Start
                                isLast && localY >= height - grab -> CalendarEdge.End
                                else -> null
                            }
                            // The shape shown on the strip is now held by the grid for the whole press: a
                            // drag leaves the strip immediately, and a cursor that reverts to the default
                            // the moment the resize actually starts is the same lie as one that promises a
                            // resize the press would not give (PRD §8). Cleared in the `finally` below.
                            onResizingEdge(edge?.let(::panelResizeEdgeOf))
                            down.consume()

                            val secondPress = downUptime - lastTapUptime <= doubleTapWindowMs
                            // calendar_requirements.md § drag in the calendar (user 2026-12-20): *"they can left-click the block and drag it while
                            // keeping the mouse click pressed"* — a plain press-and-drag moves it (the double click it needed is gone); a second
                            // press released without a drag still opens its editor.
                            val mayDrag = true
                            var started = false
                            var traveled = 0f
                            // A right-click suspended the drag: the column holds it now ([onHoldDrag]).
                            var held = false
                            // Shift held: the block shares the width with the task panels it is put on.
                            var shift = false
                            // Lock the grid scroll for the whole press so a held drag can't scroll it.
                            onLockScroll(true)
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    shift = event.keyboardModifiers.isShiftPressed
                                    // User rule 2026-10-02: a right-click during the drag opens the column's
                                    // "cancel" / "resume drag" menu. The gesture ends here WITHOUT committing
                                    // and without clearing the preview — the buttons' releases that follow
                                    // are not the drop.
                                    if (started && event.buttons.isSecondaryPressed) {
                                        held = true
                                        onHoldDrag(edge, dragPx, armed.value)
                                        event.changes.forEach { it.consume() }
                                        break
                                    }
                                    if (!event.changes.any { it.pressed }) {
                                        if (started) {
                                            val b = gestureBounds(edge)
                                            onCommitBounds(
                                                record, b.startEpochMillis, b.endEpochMillis,
                                                blockGestureOverlaps(armed.value, shift),
                                            )
                                        } else if (secondPress) {
                                            // Second quick tap with no drag → open this block's own
                                            // editor, then reset so a third tap starts a fresh pair. It goes
                                            // through the chooser's own table rather than naming an editor
                                            // here ([calendarBlockEditChoice]): the block's own row, and a
                                            // block the table has no row for has nothing to open (PRD §8).
                                            calendarBlockEditChoice(record)?.let(onEditChoice)
                                            lastTapUptime = 0L
                                        } else {
                                            // Only a press that stayed put is the first half of a double click.
                                            lastTapUptime = if (traveled <= touchSlop) downUptime else 0L
                                        }
                                        break
                                    }
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                                    val delta = change.positionChangeIgnoreConsumed()
                                    traveled += delta.getDistance()
                                    if (!started && mayDrag && traveled > touchSlop) {
                                        started = true
                                    }
                                    change.consume()
                                    // Counted from the first pixel, so the slop that tells a drag from a double
                                    // click leaves no radius in which the block lags the pointer.
                                    if (mayDrag) dragPx += delta.y
                                    if (started) {
                                        // Report the live bounds so the column draws the shared preview overlay.
                                        onPreviewChange(gestureBounds(edge), blockGestureOverlaps(armed.value, shift))
                                    }
                                }
                            } finally {
                                onLockScroll(false)
                                onResizingEdge(null)
                                dragPx = 0f
                                if (!held) onPreviewChange(null, false)
                            }
                        }
                    },
            ) {
                // PRD §8: the title shows on hover. Reported up to the viewport-level bubble (anchored to the
                // cursor, not the block's top) so a tall, zoomed-in block still pops its bubble right where the
                // pointer is — and the cursor can pass through the bubble without freezing it.
                // PRD §8: the hover bubble also shows the panel's true (un-clipped) start–end times, and — for
                // the elapsed part with activity data — which devices were open under the cursor. The slice is
                // tiled into hover zones (one per device-set segment + plain leftovers) instead of nesting
                // hover handlers, because a parent hover Move would overwrite a child's report.
                Box(Modifier.fillMaxSize()) {
                    // The title is written only on the topmost slice so a stepped block reads as one.
                    CalendarPanelFace(
                        record = record,
                        taskColor = taskColor,
                        slice = slice,
                        colWidth = colWidth,
                        hourHeight = hourHeight,
                        decor = decor,
                        showTitle = isFirst && titleVisible,
                        titleTopInset = titleTopInset,
                        titleMaxLines = titleMaxLines,
                    )
                    // The block's own section, one overlay per device-set segment, then re-tiled together
                    // with the grey periods and layers covering it so each tile reports one whole stack —
                    // and the tiles falling inside the top/bottom grab strip carry the resize cursor
                    // THEMSELVES. A cursor-only Box laid over the edge is still a pointer-input node, so it
                    // won the hit test and the tile beneath stopped reporting: the bubble blinked out on
                    // exactly the edge the user was aiming at (PRD §8 extend/shorten).
                    CalendarHoverTiles(
                        top = slice.topHour,
                        bottom = slice.bottomHour,
                        overlays = blockBubbleOverlays(record, slice.topHour, slice.bottomHour, tz) +
                            contextOverlays,
                        hourHeight = hourHeight,
                        hoverScope = hoverScope,
                        // Resize only on the block's TRUE top/bottom — an interior slice edge just moves
                        // the block — and on exactly the strip the gesture above grabs on ([edgeHours]).
                        // Each strip wears the shape of the edge it takes, so the two are told apart on
                        // sight instead of by guessing which half of the block the pointer is nearer.
                        resizeStrips = listOfNotNull(
                            if (isFirst) {
                                CalendarResizeStrip(
                                    slice.topHour..(slice.topHour + edgeHours),
                                    panelResizeEdgeOf(CalendarEdge.Start),
                                )
                            } else {
                                null
                            },
                            if (isLast) {
                                CalendarResizeStrip(
                                    (slice.bottomHour - edgeHours)..slice.bottomHour,
                                    panelResizeEdgeOf(CalendarEdge.End),
                                )
                            } else {
                                null
                            },
                        ),
                    )
                }
            }
        }
    }
}

/**
 * The label for a derived (no-[entryId]) sleep / no-screen / inactivity record.
 *
 * A derived band NAMES ITSELF where it has a name: PRD §17's "Before bed" hour has no object of its own
 * behind it, exactly like the Inactivity gaps, but it is not one of them and must not read as one.
 * The Inactivity gaps carry "Inactivity" as their title already, so the fallback is only for a band built
 * without one.
 */
private fun decorativeBandLabel(r: PlacedRecord): String = when {
    r.sleep -> "Sleep"
    r.noScreen -> "No screen"
    else -> r.title.ifBlank { "Inactivity" }
}

/**
 * The bubble title for a placed record: a derived band's own label if it is one, otherwise the panel's
 * title (see [panelBubbleSection]).
 */
private fun underHoverTitle(u: PlacedRecord): String =
    if (u.entryId == null && (u.sleep || u.inactivity || u.noScreen)) decorativeBandLabel(u) else u.title

/**
 * PRD §8: which period box is being dragged or resized, and by how far — the live state
 * [PeriodSegmentGesture] writes and [PeriodSegmentMarking] reads, so the two halves of one box move together.
 */
private data class PeriodDragState(
    /** [periodSegmentKey] of the held box. */
    val key: String,
    /** Pointer travel since the press, in pixels. */
    val deltaPx: Float,
    /** Which edge is held, or null for a move of the whole box. */
    val edge: CalendarEdge?,
)

/**
 * PRD §8: the identity of a drawn period box — every period in force over it, plus where it starts.
 *
 * A box is not an object, it is a stretch, so it has no id of its own; this is what the live drag state is
 * keyed by. Both halves of the drawing derive it from the same [PeriodSegment], so they cannot disagree.
 */
private fun periodSegmentKey(segment: PeriodSegment): String =
    segment.records.joinToString("|") { calendarBlockKey(it) } + "@" + segment.startHour

/** How far [drag] displaces this box's top edge and its height, in that order. */
private fun periodDragShift(segment: PeriodSegment, drag: PeriodDragState?): Pair<Float, Float> {
    if (drag == null || drag.key != periodSegmentKey(segment)) return 0f to 0f
    return when (drag.edge) {
        CalendarEdge.Start -> drag.deltaPx to -drag.deltaPx
        CalendarEdge.End -> 0f to drag.deltaPx
        null -> drag.deltaPx to 0f
    }
}

/**
 * PRD §8: **what a period box DRAWS** — its marking, its outline, and nothing else. Emitted over the panels
 * and registering no pointer input at all (the press half is [PeriodSegmentGesture], emitted under them).
 *
 * There is no fill at any depth: a period does not occupy the timeline, it states something about it, so a
 * task resilient to its kind working through it, the grid, and the oblique layer hatches over it must all
 * read straight through.
 */
@Composable
private fun PeriodSegmentMarking(
    segment: PeriodSegment,
    hourHeight: Dp,
    drag: PeriodDragState?,
    /** ADR 0009: whether an hour this box is cut at follows the now-line — see [timelineSpan]. */
    followsLine: (Float) -> Boolean = { false },
    lineDriftHours: () -> Double = { 0.0 },
    /**
     * The column's outline pass (user rule 2026-10-05): the box's blue or orange outline ALONE, drawn over the panels
     * and the breaks ([outlineOnTop]) with the same geometry — a held box's included — and nothing else of it.
     */
    outlineOnly: Boolean = false,
    /** The held box as the line has cut it ([HeldPeriodCut]); null = whole, where the hand has it. */
    heldCut: HeldPeriodCut? = null,
) {
    val density = LocalDensity.current
    val cut = heldCut?.takeIf { it.key == periodSegmentKey(segment) }
    // Nothing of it is left at the line: the box is gone until the hand has carried it across.
    if (cut != null && cut.hours == null) return
    val (topShiftPx, heightShiftPx) = periodDragShift(segment, drag)
    val height = hourHeight * (segment.endHour - segment.startHour) + with(density) { heightShiftPx.toDp() }
    // PRD §8 + the period edit window: every period in force over the box paints its kind's drawing and the
    // drawing of every companion that kind carries — one pattern per KIND, however many periods say it. The
    // two one-sided layer kinds are left to the layer hatch ([PeriodKindConfig.boxDrawings]).
    val config = LocalPeriodKindConfig.current
    val drawings = segment.records.flatMap { config.boxDrawings(it.restrictiveKind) }.distinct()
    val outlineKind = periodSegmentOutline(segment)
    val outline = outlineColor(outlineKind)
    val onTop = outlineOnTop(outlineKind)
    val border = outline?.let { Modifier.border(USER_PLACED_BORDER_DP, it, RoundedCornerShape(3.dp)) } ?: Modifier
    val place = Modifier
        .fillMaxWidth()
        .then(
            // A box the user is holding is placed by the hand — over what the line leaves of it, where the line
            // has cut it; one at rest by the rules, line included.
            if (cut?.hours != null) {
                Modifier
                    .offset(y = hourHeight * cut.hours.first)
                    .height((hourHeight * (cut.hours.second - cut.hours.first)).coerceAtLeast(1.dp))
            } else if (drag?.key == periodSegmentKey(segment)) {
                Modifier
                    .offset(y = hourHeight * segment.startHour + with(density) { topShiftPx.toDp() })
                    .height(height.coerceAtLeast(1.dp))
            } else {
                Modifier.timelineSpan(
                    hourHeight, segment.startHour, segment.endHour,
                    followsLine(segment.startHour), followsLine(segment.endHour), lineDriftHours,
                    minHeight = 1.dp,
                )
            },
        )
    if (outlineOnly) {
        if (onTop) Box(modifier = place.then(border))
        return
    }
    Box(
        modifier = place
            // Under the task panels, which redraw it over themselves ([PanelDecor]).
            .zIndex(-1f)
            .clipToBounds()
            .periodDrawings(drawings, CalColors.muted)
            // A grey outline stays with its box; a blue or orange one is the outline pass's.
            .then(if (onTop) Modifier else border),
    )
}

/**
 * PRD §8, user rule 2026-10-07 (*"Any block can be dragged"*): **the ONE gesture that moves or resizes a period-like
 * block** — a period's box, the Sleep band, a screen break's band. A move is a press held and dragged
 * (`calendar_requirements.md`, 2026-12-20); a resize starts at the first press on a grab strip, where the block is [resizable]. The held block is
 * reported through [onDragChange] (the column draws it where the hand has it, cut where the line leaves it, the
 * blocks it refuses retracted under it) and the release goes through [onCommitBounds], the blocks' one funnel.
 * Everything it reads is read live — the gesture outlives a zoom — and [enabled] is asked at each press.
 */
private fun Modifier.periodBoxGesture(
    key: String,
    /** [CalendarElementDrag.takenOver]. */
    takenOver: Int,
    edgePx: State<Float>,
    heightPx: State<Float>,
    hourPx: State<Float>,
    records: State<List<PlacedRecord>>,
    atLine: State<(kind: String, range: TaskTimeRange) -> TaskTimeRange?>,
    resizable: Boolean,
    enabled: () -> Boolean,
    onDragChange: (PeriodDragState?) -> Unit,
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit,
    onLockScroll: (Boolean) -> Unit,
    onResizingEdge: (PanelResizeEdge?) -> Unit,
): Modifier =
    pointerInput(key, takenOver) {
        val doubleTapWindowMs = viewConfiguration.doubleTapTimeoutMillis
        // The previous press that was a plain click, so the next one can be told as the second of a
        // double click — the same rule a task block's move follows ([CalendarBlock]).
        var lastTapUptime = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture
            // Right-click belongs to the column's contextual menu, and a touch press to the grid's
            // scroll / double-tap menu — the same two exemptions a task panel's gesture makes.
            if (currentEvent.buttons.isSecondaryPressed) return@awaitEachGesture
            if (down.type == PointerType.Touch) return@awaitEachGesture
            // A press it refuses is left to whatever is underneath.
            if (!enabled()) return@awaitEachGesture
            val grab = edgePx.value
            val boxHeight = heightPx.value
            val edge = when {
                !resizable -> null
                down.position.y <= grab -> CalendarEdge.Start
                down.position.y >= boxHeight - grab -> CalendarEdge.End
                else -> null
            }
            onResizingEdge(edge?.let(::panelResizeEdgeOf))
            down.consume()
            val secondPress = down.uptimeMillis - lastTapUptime <= doubleTapWindowMs
            // calendar_requirements.md § drag in the calendar (user 2026-12-20): *"they can left-click the block and drag it while
            // keeping the mouse click pressed"* — a plain press-and-drag moves it (the double click it needed is gone); a second
            // press released without a drag still opens its editor.
            val mayDrag = true
            var travelled = 0f
            var distance = 0f
            var started = false
            onLockScroll(true)
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (!event.changes.any { it.pressed }) break
                    val change = event.changes.firstOrNull() ?: continue
                    travelled += change.positionChange().y
                    distance += change.positionChange().getDistance()
                    if (!mayDrag) continue
                    if (!started && kotlin.math.abs(travelled) < viewConfiguration.touchSlop) continue
                    started = true
                    onDragChange(PeriodDragState(key, travelled, edge))
                    change.consume()
                }
                lastTapUptime =
                    if (!started && !secondPress && distance <= viewConfiguration.touchSlop) down.uptimeMillis else 0L
                if (started) {
                    val deltaMillis =
                        if (hourPx.value > 0f) {
                            ((travelled / hourPx.value) * 3_600_000f).toLong()
                        } else {
                            0L
                        }
                    // Every period in force moves together; a period is free to overlap anything, so
                    // the non-overlap snap the task panels use is deliberately bypassed.
                    // Stored as it was drawn: what the line leaves of it, and nothing where it leaves none
                    // (the period then stays where it was).
                    records.value.forEach { record ->
                        periodDragBounds(record, edge, deltaMillis)
                            ?.let { atLine.value(record.restrictiveKind, it) }
                            ?.let { onCommitBounds(record, it.startEpochMillis, it.endEpochMillis, true) }
                    }
                }
            } finally {
                onDragChange(null)
                onResizingEdge(null)
                onLockScroll(false)
            }
        }
    }

/**
 * PRD §8: **the press half of a period box** — an invisible full-width node under the panels that moves or
 * resizes EVERY period in force over the box at once.
 *
 * Moving all of them is the only answer a shared box can give: the stretch was cut at a boundary that belongs
 * to no single period, so there is no one period a press there could mean. Which is also why the box is not
 * how a single period is edited — the "edit…" chooser is ([calendarEditChoices]), and the editor is where a
 * period's own bounds and its bin button live.
 *
 * A resize moves the same edge of every period in force, not just of whichever one happens to end there: the
 * box's top IS the start of the statement the user is holding.
 */
@Composable
private fun PeriodSegmentGesture(
    segment: PeriodSegment,
    hourHeight: Dp,
    drag: PeriodDragState?,
    onDragChange: (PeriodDragState?) -> Unit,
    onCommitBounds: (PlacedRecord, Long, Long, Boolean) -> Unit,
    onLockScroll: (Boolean) -> Unit,
    onResizingEdge: (PanelResizeEdge?) -> Unit,
    /** Where the line leaves the period at the bounds the release has reached ([LocalPeriodAtLine]); null = nowhere. */
    atLine: (kind: String, range: TaskTimeRange) -> TaskTimeRange? = { _, range -> range },
    /** PRD §8: what this box hides from the hover bubble — see the call site. */
    overlays: List<BubbleOverlay>,
    hoverScope: CalendarTitleHoverScope,
    /** ADR 0009: whether an hour this box is cut at follows the now-line — see [timelineSpan]. */
    followsLine: (Float) -> Boolean = { false },
    lineDriftHours: () -> Double = { 0.0 },
) {
    val density = LocalDensity.current
    val key = periodSegmentKey(segment)
    val hourHeightPx = with(density) { hourHeight.toPx() }
    val (topShiftPx, heightShiftPx) = periodDragShift(segment, drag)
    val heightPx = (hourHeightPx * (segment.endHour - segment.startHour)).coerceAtLeast(1f)
    // The same grab strip a task panel's edge wears, capped at a third of the box so a short one keeps a
    // central "move" region — ONE value, read by the gesture and by the cursor shape it promises.
    val edgePx = minOf(with(density) { RESIZE_EDGE_DP.toPx() }, heightPx / 3f)
    val currentEdgePx = rememberUpdatedState(edgePx)
    val currentHeightPx = rememberUpdatedState(heightPx)
    val currentHourPx = rememberUpdatedState(hourHeightPx)
    val currentRecords = rememberUpdatedState(segment.records)
    val currentAtLine = rememberUpdatedState(atLine)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                // Held: placed by the hand. At rest: placed by the rules, line included — see the marking.
                if (drag?.key == key) {
                    Modifier
                        .offset(y = hourHeight * segment.startHour + with(density) { topShiftPx.toDp() })
                        .height((with(density) { (heightPx + heightShiftPx).toDp() }).coerceAtLeast(1.dp))
                } else {
                    Modifier.timelineSpan(
                        hourHeight, segment.startHour, segment.endHour,
                        followsLine(segment.startHour), followsLine(segment.endHour), lineDriftHours,
                        minHeight = 1.dp,
                    )
                },
            )
            .periodBoxGesture(
                key, LocalCalendarElementDrag.current.takenOver, currentEdgePx, currentHeightPx, currentHourPx, currentRecords, currentAtLine,
                resizable = true, enabled = { true },
                onDragChange = onDragChange, onCommitBounds = onCommitBounds, onLockScroll = onLockScroll,
                onResizingEdge = onResizingEdge,
            ),
    ) {
        // PRD §8: the tiles this box owes the bubble, and the cursor shapes its two grab strips promise.
        //
        // They are CHILDREN of the gesture, never siblings of it: an ancestor stays on the hit path of
        // whatever descendant is hit, so the press still reaches the drag while the hover reaches the tile —
        // which is exactly how a task panel's own tiles sit inside its slice. As siblings they would be the
        // "lid over the tile" the rule forbids, with the roles swapped: the press would never land.
        //
        // The strips are CUTS of this tiling rather than a second layer over it, so the strip the cursor
        // promises is the strip the press grabs — one `edgePx`, read by both.
        val edgeHours = if (hourHeightPx > 0f) edgePx / hourHeightPx else 0f
        CalendarHoverTiles(
            top = segment.startHour,
            bottom = segment.endHour,
            overlays = overlays,
            hourHeight = hourHeight,
            hoverScope = hoverScope,
            resizeStrips =
                if (edgeHours <= 0f || segment.endHour - segment.startHour <= 2 * edgeHours) {
                    emptyList()
                } else {
                    listOf(
                        CalendarResizeStrip(
                            segment.startHour..(segment.startHour + edgeHours),
                            PanelResizeEdge.Top,
                        ),
                        CalendarResizeStrip(
                            (segment.endHour - edgeHours)..segment.endHour,
                            PanelResizeEdge.Bottom,
                        ),
                    )
                },
        )
    }
}

/** PRD §8: the coloured body + title of a calendar block (or one of its overlap slices). */
@Composable
private fun CalendarBlockBody(
    color: Color,
    title: String,
    showTitle: Boolean,
    /**
     * PRD §8: how far below the block's top its title is written — non-zero only for a block that opens at
     * midnight, whose title would otherwise be drawn over the day's own date badge ([calendarLabelSlots]).
     * A block clips its own content, so a block with no room for the inset title simply shows none.
     */
    titleTopInset: Dp = 0.dp,
    /** PRD §8: how many lines the title may wrap onto before the next text below it ([CalendarLabelSlot]). */
    titleMaxLines: Int = Int.MAX_VALUE,
    /**
     * PRD §8: the colour of the title written on the block. Its own [color], so the words match the border
     * around them.
     */
    titleColor: Color = CalColors.event,
    /**
     * PRD §8: **who put this block here**, which is the whole of what the outline says: the accent BLUE for
     * the user, ORANGE for a period a repeating rule lays, and a step thicker than the plain 1 dp every other
     * block wears ([USER_PLACED_BORDER_DP]) in both cases. The fill still carries the task's own colour,
     * because who placed a panel and which task it is are two different questions and the panel has to answer
     * both. A colour that only sometimes differed from the body would answer neither: hence the thickness,
     * which reads on a blue task as well as on a red one, and on a period that has no task colour at all.
     */
    outline: SchedulerDomain.PanelOutline = SchedulerDomain.PanelOutline.None,
    /**
     * this panel is past the definitive-schedule
     * front, so the scheduler may still answer differently here ([CalendarRecord.provisional]). Its PAINT — the
     * tint and the outline both — is drawn blurred, which is a statement about its EDGES: the block says a task
     * is planned around here, and refuses to say where it starts and ends until the front has reached it.
     */
    provisional: Boolean = false,
    /** What the block's outline (one nobody's hand coloured) and the column's markings redrawn over it are drawn in. */
    lineColor: Color,
    /** What of the column crosses this block, redrawn over it in the colour of highest contrast ([PanelDecor]). */
    decor: PanelDecorPlacement? = null,
) {
    val shape = RoundedCornerShape(3.dp)
    // User rule 2026-10-01, and calendar_requirements.md § width sharing: painted OPAQUE in [color].
    // Every block this draws is a TASK PANEL — it occupies the timeline, so it is tinted. A restrictive period
    // does not and is not: it never reaches this composable at all, being drawn by [PeriodSegmentMarking] as a
    // full-width box with a marking, an outline and no fill.
    val paint = Modifier
        .clip(shape)
        .background(color)
        .then(if (decor != null) Modifier.panelDecor(decor, lineColor) else Modifier)
        .border(
            if (outline == SchedulerDomain.PanelOutline.None) 1.dp else USER_PLACED_BORDER_DP,
            outlineColor(outline) ?: lineColor,
            shape,
        )
    val label: @Composable () -> Unit = {
        if (showTitle) {
            Text(
                text = SchedulerDomain.taskTitleLabel(title),
                style = MaterialTheme.typography.labelSmall,
                color = titleColor,
                maxLines = titleMaxLines,
                modifier = Modifier
                    .padding(horizontal = 3.dp, vertical = 1.dp)
                    .padding(top = titleTopInset)
                    // User rule 2026-10-02: **no period drawing in the text's own area.** The markings the block
                    // redraws over itself ([panelDecor]: the periods' patterns and outlines, the layer hatches, the
                    // hour lines) run under the words otherwise; the title's box — as wide as the words, not the
                    // block — is painted the block's own colour over them.
                    .then(if (decor != null) Modifier.background(color) else Modifier),
            )
        }
    }
    // The definitive block is ONE box, exactly as it has always been: a settled panel pays nothing for the
    // unsettled one's extra layer, and this composable is on the display hot path (ADR 0009).
    if (!provisional) {
        Box(modifier = Modifier.fillMaxSize().then(paint)) { label() }
        return
    }
    Box(Modifier.fillMaxSize()) {
        // Opaque under its soft edge too: what it is drawn above does not show through it (§ width sharing).
        Box(Modifier.matchParentSize().clip(shape).background(MaterialTheme.colorScheme.background))
        // The paint alone is blurred, and the label is not: a blurred title is unreadable at this size, and it
        // is not what is uncertain here — WHICH task is planned is the answer the fill gives first, and it is
        // the same answer the front will keep. [BlurredEdgeTreatment.Unbounded] so the blur is a soft edge
        // rather than a hard cut at the block's own bounds (clipped to them, the edge pixels are clamped and
        // the block reads sharp again). On a host with no blur (Android < 12) it degrades to the plain block.
        Box(Modifier.matchParentSize().blur(PROVISIONAL_EDGE_BLUR, BlurredEdgeTreatment.Unbounded).then(paint))
        // Clipped like the single-box case, so a title with no room below [titleTopInset] still shows none.
        Box(Modifier.matchParentSize().clip(shape)) { label() }
    }
}

/**
 * User rule 2026-10-01: **what of the day column crosses a task panel**, which the panel — opaque, and drawn above
 * them — redraws over itself in the colour of highest WCAG contrast with its task's colour ([TaskPalette.foreground]):
 * the restrictive periods' markings and outlines, the sleep bands', the layer hatches, the hour and graduation lines.
 * Outside the panel they keep their own colour, drawn under it; inside, the same pattern continues in the contrast
 * colour — the tiles are aligned on the column, so a line crossing the panel's edge does not break.
 */
internal data class PanelDecor(
    val bands: List<PanelDecorBand>,
    /** The column's graduation ([calendarTickSeconds]); a whole hour draws none between the hour lines. */
    val tickSeconds: Int,
    /** The hour of the day the column places from ([DaySlice.originHour]): 0 for a whole-day row. */
    val originHour: Float = 0f,
)

/**
 * One full-width band of [PanelDecor]: its hours, its drawings, and whether the panel redraws its outline — a grey
 * one; a blue or orange one is drawn over the panel in its own colour ([outlineOnTop]).
 */
internal data class PanelDecorBand(
    val startHour: Float,
    val endHour: Float,
    val drawings: List<org.example.project.scheduler.domain.PeriodDrawing>,
    val outlined: Boolean,
)

/** Where a block sits in its column, for [panelDecor] to align the column's decor with it. */
internal data class PanelDecorPlacement(
    val decor: PanelDecor,
    val originXPx: Float,
    val topHour: Float,
    val hourHeightPx: Float,
    val columnWidthPx: Float,
)

/** [PanelDecor] drawn over this block in [color], aligned on the column ([placement]). */
private fun Modifier.panelDecor(placement: PanelDecorPlacement, color: Color): Modifier =
    this.drawWithCache {
        val decor = placement.decor
        val brushes = decor.bands.flatMap { it.drawings }.distinct().associateWith { periodDrawingBrush(it, color, this) }
        val hh = placement.hourHeightPx
        val top = placement.topHour * hh
        val line = 1.dp.toPx()
        val outline = USER_PLACED_BORDER_DP.toPx()
        val corner = 3.dp.toPx()
        onDrawBehind {
            // The hour lines, and the graduation ticks between them when zoomed in — at the hours of the DAY, so
            // read from the row's slice origin ([DaySlice]), and in Double: zoomed to seconds a Float hour of day
            // is a few pixels coarse. The block clips them, so only the ones over it are drawn.
            val origin = decor.originHour.toDouble()
            val absTop = placement.topHour + decor.originHour
            val absBottom = absTop + size.height / hh
            fun yOf(secondOfDay: Int) = ((secondOfDay / 3600.0 - origin) * hh).toFloat() - top
            for (second in graduationSeconds(absTop, absBottom, 3600)) {
                val y = yOf(second)
                drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = line)
            }
            if (decor.tickSeconds < 3600) {
                for (second in graduationSeconds(absTop, absBottom, decor.tickSeconds)) {
                    if (second % 3600 == 0) continue
                    val y = yOf(second)
                    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                }
            }
            for (band in decor.bands) {
                val bandTop = band.startHour * hh - top
                val bandHeight = (band.endHour - band.startHour) * hh
                if (bandTop > size.height || bandTop + bandHeight < 0f) continue
                // The band's own tile origin is the column's left edge at its top: draw from there, clipped by the
                // block, so the pattern continues across the block's edge.
                translate(left = -placement.originXPx, top = bandTop) {
                    val bandSize = androidx.compose.ui.geometry.Size(placement.columnWidthPx, bandHeight)
                    for (drawing in band.drawings) brushes[drawing]?.let { drawRect(it, size = bandSize) }
                    if (band.outlined) {
                        drawRoundRect(
                            color = color,
                            topLeft = Offset(outline / 2f, outline / 2f),
                            size = androidx.compose.ui.geometry.Size(bandSize.width - outline, bandSize.height - outline),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = outline),
                        )
                    }
                }
            }
        }
    }

/**
 * the blur radius a task panel past the
 * definitive-schedule front is painted with ([CalendarBlockBody]'s `provisional`). Two device-independent dp:
 * enough that the edge reads as unsettled beside the crisp block before the front, small enough that a block
 * as short as a few minutes is still a block.
 */
private val PROVISIONAL_EDGE_BLUR = 2.dp

private fun twoDigits(n: Int): String = n.toString().padStart(2, '0')

/** The calendar date of [millis] as the ISO `YYYY-MM-DD` the period editor's date field reads and writes. */
internal fun formatDate(millis: Long, tz: TimeZone): String =
    Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz).date.toString()

/**
 * `YYYY-MM-DD` + `H:mm`/`HH:mm`/`HH:mm:ss` -> that local instant; null while either half is not (yet) valid. The
 * editors' time fields say the second (user rule 2026-10-14), and a time typed without one is on the minute.
 */
internal fun parseDateTime(dateText: String, timeText: String, tz: TimeZone): Long? {
    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull() ?: return null
    val seconds = editorSecondsOf(timeText) ?: return null
    return instantOfSecond(date, seconds, tz)
}

/** An editor's typed time, `H:mm` or `HH:mm:ss`, as its second of the day; null when malformed. */
internal fun editorSecondsOf(text: String): Int? =
    text.trim().takeIf { it.split(':').size in 2..3 }?.let(::timeOfDaySecondsOf)

internal fun formatHm(millis: Long, tz: TimeZone): String {
    val dt = Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz)
    return "${twoDigits(dt.hour)}:${twoDigits(dt.minute)}"
}

/**
 * PRD §8: the wall-clock time of [millis] **to the second**, `HH:MM:SS` — what the info surface says.
 *
 * The bubble is the one place that answers "when exactly is this", and the calendar is full of things a
 * minute cannot express: a 20-second look-away (§15) reads as a zero-length range at `HH:MM`, and every
 * derived band is cut at the millisecond a device locked or a session opened, so two of them abutting look
 * like they overlap. The editors' time fields read it too since 2026-10-14 (user rule: *"The time fields must also
 * show the seconds"*), and parse `H:mm` or `HH:mm:ss` ([editorSecondsOf]).
 */
internal fun formatHms(millis: Long, tz: TimeZone): String {
    val dt = Instant.fromEpochMilliseconds(millis).toLocalDateTime(tz)
    return "${twoDigits(dt.hour)}:${twoDigits(dt.minute)}:${twoDigits(dt.second)}"
}

/**
 * PRD §12: the start label for a derived band. "∞" when the band is open-ended into the past ([openStart] —
 * the inactivity extends indefinitely back and the drawn start is only the display floor), else the
 * wall-clock `HH:MM:SS`.
 */
private fun hmsOrInfinity(millis: Long, openStart: Boolean, tz: TimeZone): String =
    if (openStart || SchedulerDomain.isOpenPast(millis)) "∞" else formatHms(millis, tz)

/**
 * PRD §8/§12: the END label of a period — "∞" when it never ends (a hand-added period saved with an open
 * end, [SchedulerDomain.isOpenFuture]), else the wall-clock `HH:MM:SS`.
 */
private fun hmsOrInfinityEnd(millis: Long, tz: TimeZone): String =
    if (SchedulerDomain.isOpenFuture(millis)) "∞" else formatHms(millis, tz)

/**
 * PRD §8: the start–end line of ONE info-surface section — the one funnel every section's times go through
 * (the block path then appends its "Open: …" device line to it), so a second call site cannot start writing
 * the bubble's times to a different precision or with a different open-ended dash.
 */
internal fun bubbleTimeRange(
    startMillis: Long,
    endMillis: Long,
    tz: TimeZone,
    openStart: Boolean = false,
): String = "${hmsOrInfinity(startMillis, openStart, tz)} – ${hmsOrInfinityEnd(endMillis, tz)}"

/** Parse "H:mm" / "HH:mm" / "HH:mm:ss" onto the calendar date of [refMillis]; null when malformed. */
private fun parseHmOnDateOf(text: String, refMillis: Long, tz: TimeZone): Long? {
    val seconds = editorSecondsOf(text) ?: return null
    return instantOfSecond(Instant.fromEpochMilliseconds(refMillis).toLocalDateTime(tz).date, seconds, tz)
}

/** PRD §8 one labeled pin-dimension switch row in the calendar edit window. */
@Composable
internal fun PinSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * PRD §8 edit window: a floating editor for a calendar block that mirrors the tree's Edit Mode in
 * "Change Task" (the only relevant mode here — a calendar block always changes/assigns its task):
 *  - a **Tasks** menu whose first row is always "New task" (so the user can create a brand-new
 *    calendar task, [TaskId] left null) followed by existing tasks whose title matches what's typed
 *    (or the title currently picked from the suggestions);
 *  - a **Title suggestions** menu reusing an existing task's title.
 * Two fields edit the begin/end times. Rendered by [org.example.project.App] over everything.
 *
 * A no-screen / inactivity PERIOD has no task behind it and can run to "∞", so it is not edited here but in
 * [PeriodEditWindow] — the one editor both of the §8 periods share.
 */
@Composable
fun ManualEntryEditWindow(
    initialTitle: String,
    initialTaskId: TaskId?,
    startMillis: Long,
    endMillis: Long,
    tz: TimeZone,
    taskMenuEntries: (draftText: String, excludeTaskId: TaskId?) -> List<SchedulerDomain.ChangeTaskMenuEntry>,
    titleSuggestions: (String) -> List<String>,
    taskIdForTitle: (String) -> TaskId?,
    titleForTaskId: (TaskId) -> String?,
    onSave: (
        taskId: TaskId?, title: String, startMillis: Long, endMillis: Long, pins: PanelPins, noScreenResilience: Double,
        repeatEveryDays: Int,
    ) -> Unit,
    onDismiss: () -> Unit,
    /** PRD §8: the bin — see [EditorBinButton]. Null while ADDING a panel. */
    onRemove: (() -> Unit)? = null,
    /** PRD §8: the panel's current four pin dimensions, toggled by the switches in this window. */
    initialPins: PanelPins = PanelPins(),
    /**
     * `side-dev/README.md` § *Restrictive Period*: the task's current **resilience to "no on-screen task"**
     * — the one thing the old pair of screen switches really said, now a multiplier in `[0, 1]`. Null when
     * unknown; a calendar-only "New task" has no task object to carry it, so the row is hidden for it.
     *
     * Only this one kind is offered here. The calendar edit window is about a panel; the *whole* resilience
     * table — every kind, and where new kinds are defined — belongs to the task's own edit window, which is
     * where the README's "for each kind" lives.
     */
    noScreenResilienceForTaskId: (TaskId) -> Double? = { null },
    /** `docs/scheduler/scheduler_requirements.md`: how often the block recurs, in days (0: it happens once) — [RepeatEveryField]. */
    initialRepeatDays: Int = 0,
    /** The pattern's exceptions, said under the field that states it ([PatternExceptionsNote]). */
    repeatExceptions: List<org.example.project.scheduler.domain.PatternExceptions.Entry> = emptyList(),
) {
    var title by remember { mutableStateOf(initialTitle) }
    var repeatText by remember { mutableStateOf(repeatDaysText(initialRepeatDays)) }
    // The explicitly-picked existing task, if any. PRD §8: unlike the tree, the calendar does NOT
    // default to "New task" — the first real task of the menu is pre-selected. [newTaskChosen] records
    // when the user explicitly picks the "New task" row instead, so a fresh window / typing reverts to
    // the first-task default.
    var selectedTaskId by remember { mutableStateOf(initialTaskId) }
    var newTaskChosen by remember { mutableStateOf(false) }
    var startText by remember { mutableStateOf(formatHms(startMillis, tz)) }
    var endText by remember { mutableStateOf(formatHms(endMillis, tz)) }
    // PRD §8: the four independent pin dimensions, toggled by the switches below. Only [existence] is
    // enforced today (a pinned panel survives a reschedule); position/spanning/distance are stored and
    // shown so they round-trip across edits until their enforcement lands.
    var pins by remember { mutableStateOf(initialPins) }
    val frame = rememberWindowFrameState("CalendarEntryEdit")

    // Read by several rows of the window: the task it will save, and its screen resilience.
    val taskEntries = taskMenuEntries(title, null)
    // The effective task this window will save: the explicit pick, else (unless the user
    // chose "New task") the first real task of the menu.
    val effectiveTaskId =
        when {
            newTaskChosen -> null
            selectedTaskId != null && taskEntries.any { it.taskId == selectedTaskId } -> selectedTaskId
            else -> SchedulerDomain.calendarDefaultMenuTaskId(taskEntries)
        }
    var noScreenResilience by remember(effectiveTaskId) {
        mutableStateOf(effectiveTaskId?.let(noScreenResilienceForTaskId) ?: 0.0)
    }
    TransientPopupLayer(frame.id) {
        AppWindowFrame(
            title = "Edit task",
            state = frame,
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Edit task"),
            claimsKeyboard = true,
            modifier = Modifier.align(Alignment.Center),
            // docs/general/window_row.md: its content is rows of its Search window, a row per field.
            rows = listOf(
                org.example.project.ui.WindowRow("task", "Task") {
                // --- The task: a task cell, configured ([NamingCell], user rule 2026-10-03 — every field that selects
                // an id is the tree's own cell). Its menus list the existing leaf matches as task elements, led by
                // "New task"; PRD §8: the first real task is the default, "New task" only when explicitly chosen —
                // so a title typed WITHOUT a pick still names that default ([NamingCell]'s `onDraftChange`), exactly
                // as typing in the text field this replaced did. No Mode selector: this window is always in
                // "Change Task" mode (PRD §8).
                NamingCell(
                    cellId = CALENDAR_ENTRY_TASK_CELL,
                    shown = title,
                    identityLabel = "Tasks",
                    identity = { draft ->
                        val entries = taskMenuEntries(draft, null)
                        if (entries.size > 1) {
                            entries.map { entry -> NamingRow(entry.taskId?.value ?: NEW_TASK_ROW_KEY, entry.label, taskId = entry.taskId) }
                        } else {
                            emptyList()
                        }
                    },
                    suggestions = { draft -> titleSuggestions(draft) },
                    onPick = { key ->
                        if (key == NEW_TASK_ROW_KEY) {
                            selectedTaskId = null // "New task" → calendar-only
                            newTaskChosen = true
                        } else {
                            val picked = TaskId(key)
                            selectedTaskId = picked
                            newTaskChosen = false
                            titleForTaskId(picked)?.let { title = it }
                        }
                    },
                    selectedKey = if (newTaskChosen) NEW_TASK_ROW_KEY else effectiveTaskId?.value,
                    // Typing reverts to the default (first task of the menu), not "New task" — as it is typed, so the
                    // window's Save reads the title on screen.
                    onDraftChange = { draft ->
                        title = draft
                        selectedTaskId = null
                        newTaskChosen = false
                    },
                    width = 280.dp,
                )

                },
                org.example.project.ui.WindowRow("times", "Start and end") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // The right-click steps (user rule 2026-10-14), each time on its own day as the fields are.
                    Box(Modifier.weight(1f)) {
                        TimeTextNudgeMenu(startText, { startText = it }) {
                            OutlinedTextField(
                                value = startText,
                                onValueChange = { startText = it },
                                label = { Text("Begins (HH:mm:ss)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        TimeTextNudgeMenu(endText, { endText = it }) {
                            OutlinedTextField(
                                value = endText,
                                onValueChange = { endText = it },
                                label = { Text("Ends (HH:mm:ss)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                },
                org.example.project.ui.WindowRow("pins", "Pins") {
                // PRD §8 pin switches: the four independent pin dimensions. Only "existence" is enforced
                // today (a pinned panel survives a reschedule); the rest are stored and shown.
                EditMenuSectionLabel("Pins")
                },
                org.example.project.ui.WindowRow("pin/existence", "Existence") {
                PinSwitchRow("Existence", pins.existence) { pins = pins.copy(existence = it) }
                },
                org.example.project.ui.WindowRow("pin/position", "Position") {
                PinSwitchRow("Position", pins.position) { pins = pins.copy(position = it) }
                },
                org.example.project.ui.WindowRow("pin/spanning", "Spanning") {
                PinSwitchRow("Spanning", pins.spanning) { pins = pins.copy(spanning = it) }
                },
                org.example.project.ui.WindowRow("pin/distance", "Distance") {
                PinSwitchRow("Distance", pins.distance) { pins = pins.copy(distance = it) }

                },
                org.example.project.ui.WindowRow("repeat", "Repeat every") {
                RepeatEveryField(repeatText) { repeatText = it }
                PatternExceptionsNote(repeatExceptions)

                },
                org.example.project.ui.WindowRow("screen", "Screen") {
                // `side-dev/README.md`: the task's resilience to "no on-screen task" — task-level, not
                // per-panel, re-seeded whenever the effective task changes. Hidden for a calendar-only
                // "New task" (no task object yet).
                //
                // A switch, because that is the question this window asks: "on screen" is a resilience of 0,
                // "can be done away from a screen" is the default 1. A value in between is a real answer the
                // model allows, and it is set in the task's own edit window, where every kind has a field —
                // so the switch shows it rather than silently rounding it away.
                if (effectiveTaskId != null) {
                    EditMenuSectionLabel("Screen")
                    PinSwitchRow("On screen", noScreenResilience <= 0.0) { on ->
                        noScreenResilience = if (on) 0.0 else 1.0
                    }
                    if (noScreenResilience > 0.0 && noScreenResilience < 1.0) {
                        EditMenuSectionLabel(
                            "Partly resilient to a no-screen period (" +
                                "${kotlin.math.round(noScreenResilience * 1000.0) / 10.0} %)",
                        )
                    }
                }

                },
                org.example.project.ui.WindowRow("save", "Save") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    EditorBinButton(onRemove)
                    Row {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val start = parseHmOnDateOf(startText, startMillis, tz) ?: startMillis
                                val end = parseHmOnDateOf(endText, endMillis, tz) ?: endMillis
                                onSave(effectiveTaskId, title, start, end, pins, noScreenResilience, parseRepeatDays(repeatText))
                            },
                        ) { Text("Save") }
                    }
                }
            },
            ),
        )
    }
}

/**
 * **Which kind of restrictive period** — the task cell's categories field ([TaskCategoryCell]) read for a
 * single value instead of a set, and like it a [NamingCell] (user rule 2026-10-03: every field naming an element is
 * one, its menus drawn only once it is entered).
 *
 * The same control because it answers the same shape of question: the account owns a list of named things, the
 * row merely POINTS at one of them, and the name the user types either matches one that exists (pick it — never
 * mint a second under the same spelling) or is a new one to define (its "Create" row). The one difference the
 * question forces: a task carries any number of categories and a period is of exactly one kind, so a pick
 * REPLACES rather than adds, and emptying the field keeps the kind it had.
 *
 * Its identity rows are narrowed on EITHER of a kind's names, so the word the user is looking for finds the kind
 * whichever of its spellings they know; the "Create" row is offered only where the typed name is nobody's — ANY
 * of a kind's names counts as its own ([periodKindNamed]), or "inactivity" would offer to create a second grey
 * kind beside the one the menus call by that very word.
 */
@Composable
internal fun PeriodKindField(
    kind: String,
    periodKinds: List<String>,
    onPick: (String) -> Unit,
    onCreate: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EditMenuSectionLabel("Kind of period")
        NamingCell(
            cellId = PERIOD_KIND_CELL,
            // The kind in the USER'S words — the STORED name since the 2026-09-12 rename, so this row, the rows
            // and the editor's own heading cannot drift apart.
            shown = kind,
            identityLabel = "Kinds of period",
            identity = { draft ->
                val typed = draft.trim()
                val rows =
                    periodKinds
                        .filter { row ->
                            typed.isBlank() ||
                                row.contains(typed, ignoreCase = true) ||
                                PeriodKinds.periodTitle(row).contains(typed, ignoreCase = true)
                        }
                        .map { NamingRow(it, it) }
                val normalized = PeriodKinds.normalize(draft)
                val create =
                    if (PeriodKinds.isUserDefined(normalized) && periodKindNamed(normalized, periodKinds).isBlank()) {
                        namingCreateRow(normalized, "Create and use “$normalized”")
                    } else {
                        null
                    }
                rows + listOfNotNull(create)
            },
            suggestions = { emptyList() },
            onPick = { key ->
                val created = namingCreatedName(key)
                if (created != null) onCreate(created) else onPick(key)
            },
            selectedKey = kind,
        )
    }
}

/** The calendar "Edit task" window's task field: a cell of no tree. */
private val CALENDAR_ENTRY_TASK_CELL = CellId("calendar/entry-task")

/** The "New task" row's key in that field's menu: an id no task is ever minted with. */
private const val NEW_TASK_ROW_KEY = "(new task)"

/** The kind-of-period field's cell id: a cell of no tree. */
private val PERIOD_KIND_CELL = CellId("calendar/period-kind")

/**
 * One line saying what a period of [kind] will DO, written out of the model rather than out of a list of
 * special cases: a period multiplies every covered task's priority by that task's resilience to the kind, and
 * the only thing that differs between kinds is the resilience the tasks that were never told about it carry
 * ([PeriodKinds.defaultResilience]). The kinds that speak about a SCREEN rather than about the timeline are
 * the ones whose default is `1` ([PeriodKinds.isLayerKind]), which is exactly why `no on-screen task`
 * reads as "only the tasks that need no screen" — and why each of the two one-sided LAYER kinds, being half
 * of that sentence, restricts nothing until the other half is drawn over the same hours.
 */
internal fun periodKindBlurb(kind: String): String =
    when (kind) {
        PeriodKinds.NO_SCREEN ->
            "Only tasks that need no screen are scheduled here. On-screen task panels and the work banked " +
                "inside it are removed."
        PeriodKinds.INACTIVITY, PeriodKinds.SLEEP ->
            "The scheduler places nothing here at all, and no task can be given a resilience to it. Every " +
                "task panel and every hour of work banked inside it are removed."
        PeriodKinds.BEFORE_BED ->
            "Always also a no-screen period. Each task is scheduled here at its resilience to \"before bed\" " +
                "— 0 by default — and only if it needs no screen."
        PeriodKinds.NO_COMPUTER_UNLOCKED, PeriodKinds.NO_PHONE_UNLOCKED ->
            "Hatches the \"" + PeriodKinds.periodTitle(kind) + "\" layer here. On its own it schedules " +
                "nothing away — one locked screen is not \"no screen\" — but where it overlaps a period of " +
                "the other layer, both fall and that stretch is a no-screen period."
        else ->
            "Each task is scheduled here at its resilience to \"" + kind + "\" — 0 by default, so nothing " +
                "is placed until a task is given a value above zero in the period's own window."
    }


/**
 * PRD §8: **the period editor** — the one-element case of a restrictive period, reached from a
 * period's own "Edit". The right-click time only pre-fills it — nothing is laid on the calendar until Save —
 * so a period can be given any span, including the open-ended ones the grid cannot express by dragging:
 * **∞ → now** wipes the recorded past (every task panel and every banked record the period covers is removed,
 * §9), and **now → ∞** keeps the scheduler out of the rest of the timeline.
 *
 * **EVERY kind shares this one window**, [kind] being the only thing that differs between two periods —
 * `side-dev/README.md`: a period is a start, an end and a kind. It used to take an enum of the two kinds the
 * menu named, which made the window itself a place a third kind could not be edited; now the kind is a name
 * like any other and the window says what it means ([periodKindBlurb]) rather than branching on it. A second
 * editor per kind is how two things that must agree drift apart.
 *
 * The kind is **shown, not changed**: re-kinding an existing period would be a different edit from moving
 * its bounds (it changes who may run inside it, and what its elapsed part says about the work banked there),
 * and "Remove" plus a fresh add is the one way to say it today.
 */
@Composable
fun PeriodEditWindow(
    kind: String,
    isNew: Boolean,
    startMillis: Long,
    endMillis: Long,
    nowMillis: Long,
    tz: TimeZone,
    onSave: (startMillis: Long, endMillis: Long, repeatEveryDays: Int) -> Unit,
    onDismiss: () -> Unit,
    /** PRD §8: the bin — see [EditorBinButton]. Null while ADDING, and on a period the app derived. */
    onRemove: (() -> Unit)? = null,
    /** `docs/scheduler/scheduler_requirements.md`: how often the period recurs, in days (0: once) — [RepeatEveryField]. */
    initialRepeatDays: Int = 0,
    /** The pattern's exceptions, said under the field that states it ([PatternExceptionsNote]). */
    repeatExceptions: List<org.example.project.scheduler.domain.PatternExceptions.Entry> = emptyList(),
) {
    var repeatText by remember { mutableStateOf(repeatDaysText(initialRepeatDays)) }
    // An already-open bound has no wall-clock time to show, so its (hidden) fields are seeded from `now`
    // rather than from the sentinel instant — switching the bound back to "date & time" then offers today,
    // not the year 1900.
    val startSeed = if (SchedulerDomain.isOpenPast(startMillis)) nowMillis else startMillis
    val endSeed = if (SchedulerDomain.isOpenFuture(endMillis)) nowMillis else endMillis
    var startBound by remember {
        mutableStateOf(if (SchedulerDomain.isOpenPast(startMillis)) CalendarElements.Bound.Infinite else CalendarElements.Bound.At)
    }
    var endBound by remember {
        mutableStateOf(if (SchedulerDomain.isOpenFuture(endMillis)) CalendarElements.Bound.Infinite else CalendarElements.Bound.At)
    }
    var startDateText by remember { mutableStateOf(formatDate(startSeed, tz)) }
    var startTimeText by remember { mutableStateOf(formatHms(startSeed, tz)) }
    var endDateText by remember { mutableStateOf(formatDate(endSeed, tz)) }
    var endTimeText by remember { mutableStateOf(formatHms(endSeed, tz)) }

    val label = PeriodKinds.periodTitle(kind)
    val resolvedStart =
        when (startBound) {
            CalendarElements.Bound.Infinite -> SchedulerDomain.OPEN_PAST_MILLIS
            CalendarElements.Bound.Now -> nowMillis
            CalendarElements.Bound.At -> parseDateTime(startDateText, startTimeText, tz)
        }
    val resolvedEnd =
        when (endBound) {
            CalendarElements.Bound.Infinite -> SchedulerDomain.OPEN_FUTURE_MILLIS
            CalendarElements.Bound.Now -> nowMillis
            CalendarElements.Bound.At -> parseDateTime(endDateText, endTimeText, tz)
        }
    // Save stays disabled while a field is half-typed or the period runs backwards, so a malformed entry can
    // never be silently rounded into a panel the user did not ask for.
    val saveable = resolvedStart != null && resolvedEnd != null && resolvedEnd > resolvedStart
    val frame = rememberWindowFrameState("CalendarPeriodEdit")

    TransientPopupLayer(frame.id) {
        AppWindowFrame(
            title = (if (isNew) "Add period: " else "Edit period: ") + label,
            state = frame,
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Period"),
            claimsKeyboard = true,
            modifier = Modifier.align(Alignment.Center),
            // docs/general/window_row.md: its content is rows of its Search window, a row per field.
            rows = listOf(
                org.example.project.ui.WindowRow("kind", "What this period is") {
                Text(
                    text = periodKindBlurb(kind),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                },
                org.example.project.ui.WindowRow("begins", "Begins") {
                PeriodBoundEditor(
                    label = "Begins",
                    bound = startBound,
                    onBoundChange = { startBound = it },
                    infiniteLabel = "∞ (always)",
                    dateText = startDateText,
                    onDateChange = { startDateText = it },
                    timeText = startTimeText,
                    onTimeChange = { startTimeText = it },
                    valid = resolvedStart != null,
                    tz = tz,
                )
                },
                org.example.project.ui.WindowRow("ends", "Ends") {
                PeriodBoundEditor(
                    label = "Ends",
                    bound = endBound,
                    onBoundChange = { endBound = it },
                    infiniteLabel = "∞ (never)",
                    dateText = endDateText,
                    onDateChange = { endDateText = it },
                    timeText = endTimeText,
                    onTimeChange = { endTimeText = it },
                    valid = resolvedEnd != null,
                    tz = tz,
                )

                },
                org.example.project.ui.WindowRow("repeat", "Repeat every") {
                RepeatEveryField(repeatText) { repeatText = it }
                PatternExceptionsNote(repeatExceptions)

                },
                org.example.project.ui.WindowRow("save", "Save") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    EditorBinButton(onRemove)
                    Row {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = saveable,
                        onClick = {
                            val start = resolvedStart
                            val end = resolvedEnd
                            if (start != null && end != null && end > start) onSave(start, end, parseRepeatDays(repeatText))
                        },
                    ) { Text("Save") }
                    }
                }
            },
            ),
        )
    }
}

/**
 * *"the pre-placed tasks and restrictive
 * periods can be in infinite patterns"* — **how often the thing this window edits recurs**, in days. Blank or 0 is
 * once; 1 every day, 7 every week. It recurs at the same local time for ever; every occurrence of it is the same
 * thing, so editing or deleting any one of them edits or deletes the pattern.
 */
@Composable
internal fun RepeatEveryField(text: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = { typed -> onChange(typed.filter(Char::isDigit).take(4)) },
        label = { Text("Repeat every (days, blank = once)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** What [RepeatEveryField] shows for a pattern of [days] days (blank for none). */
internal fun repeatDaysText(days: Int): String = if (days > 0) days.toString() else ""

/** The days [RepeatEveryField] holds (0: once). */
internal fun parseRepeatDays(text: String): Int = text.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0

/**
 * PRD §8: **the bin of a calendar editor** — the one way to get rid of the thing the window names.
 *
 * It replaced the contextual menu's "Remove", which named no thing in particular: on a stretch carrying a
 * task panel inside a restrictive period it deleted whichever happened to be top-most, exactly the defect
 * that turned "Edit" into the "edit…" chooser. Deleting now travels with the editing — you are rid of a thing
 * from the window that names it — so there is one funnel for both and a row the chooser cannot reach is a
 * thing the user cannot accidentally delete.
 *
 * Absent ([onRemove] null) where there is nothing stored to delete: a period the app DERIVED has no panel
 * behind it, and a window that is ADDING something has nothing yet.
 */
@Composable
internal fun EditorBinButton(onRemove: (() -> Unit)?) {
    if (onRemove == null) return
    TextButton(onClick = onRemove) {
        Text("Delete", color = MaterialTheme.colorScheme.error)
    }
}

/** One bound of [PeriodEditWindow]: the three [CalendarElements.Bound] choices, plus the date/time fields "At" uses. */
@Composable
private fun PeriodBoundEditor(
    label: String,
    bound: CalendarElements.Bound,
    onBoundChange: (CalendarElements.Bound) -> Unit,
    infiniteLabel: String,
    dateText: String,
    onDateChange: (String) -> Unit,
    timeText: String,
    onTimeChange: (String) -> Unit,
    valid: Boolean,
    tz: TimeZone,
) {
    EditMenuSectionLabel(label)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PeriodBoundChip("date & time", bound == CalendarElements.Bound.At) { onBoundChange(CalendarElements.Bound.At) }
        PeriodBoundChip("now", bound == CalendarElements.Bound.Now) { onBoundChange(CalendarElements.Bound.Now) }
        PeriodBoundChip(infiniteLabel, bound == CalendarElements.Bound.Infinite) { onBoundChange(CalendarElements.Bound.Infinite) }
    }
    if (bound == CalendarElements.Bound.At) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = dateText,
                onValueChange = onDateChange,
                label = { Text("YYYY-MM-DD") },
                isError = !valid,
                singleLine = true,
                modifier = Modifier.weight(1.6f),
            )
            // The right-click steps (user rule 2026-10-14): the instant moved, its date carried along past midnight.
            val at = parseDateTime(dateText, timeText, tz)
            Box(Modifier.weight(1f)) {
                NudgeMenu(
                    enabled = at != null,
                    stepsMillis = LENGTH_NUDGE_MILLIS,
                    onNudge = { delta ->
                        at?.let {
                            onDateChange(formatDate(it + delta, tz))
                            onTimeChange(formatHms(it + delta, tz))
                        }
                    },
                ) {
                    OutlinedTextField(
                        value = timeText,
                        onValueChange = onTimeChange,
                        label = { Text("HH:mm:ss") },
                        isError = !valid,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/** One selectable choice of a [PeriodBoundEditor]. */
@Composable
internal fun PeriodBoundChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodySmall,
        color = if (selected) MaterialTheme.colorScheme.onSurface else CalColors.muted,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else CalColors.grid,
                RoundedCornerShape(4.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

/**
 * PRD §14 "add reminder": a floating editor opened from the calendar's right-click menu. Mirrors
 * [ManualEntryEditWindow] but for reminders (which have a title and a stable id): a title field with a
 * **Reminders** id menu — a leading **"New Reminder"** row (record against a brand-new, distinct reminder)
 * followed by existing reminders by id (pick one → fills the title) — and a **Title suggestions** menu, plus
 * a single **Time** field on the right pre-filled with the right-click time, and **checked** / **pinned**
 * switches. Save places a reminder tag at that time for the chosen reminder id with those flags (checked =
 * already done; pinned = stays put across regeneration). Rendered by [org.example.project.App].
 */
@Composable
fun ReminderEditWindow(
    initialMillis: Long,
    tz: TimeZone,
    reminderMenuEntries: (draftText: String) -> List<SchedulerDomain.ReminderMenuEntry>,
    titleSuggestions: (String) -> List<String>,
    reminderIdForTitle: (String) -> String?,
    titleForReminderId: (String) -> String?,
    onSave: (reminderId: String, title: String, atMillis: Long, checked: Boolean, pinned: Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** PRD §14: the tag's title/checked/pinned state when EDITING an existing one; null while adding. */
    initial: ReminderEditSeed? = null,
    /** PRD §8: the bin — see [EditorBinButton]. Null while ADDING a reminder. */
    onRemove: (() -> Unit)? = null,
) {
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    // The explicitly-picked reminder id, if any; typing reverts to resolving the id from the title. The
    // empty string is a distinct sentinel meaning the user explicitly picked "New Reminder" (a brand-new,
    // distinct reminder) even when the typed title matches an existing one; null means "no explicit pick".
    var selectedReminderId by remember { mutableStateOf<String?>(null) }
    var timeText by remember { mutableStateOf(formatHms(initialMillis, tz)) }
    // PRD §14: the two switches. "checked" defaults on when ADDING (the common case — recording something
    // just done) and "pinned" off; editing an existing tag seeds both from it. At least one keeps the tag
    // alive across regeneration.
    var checked by remember { mutableStateOf(initial?.checked ?: true) }
    var pinned by remember { mutableStateOf(initial?.pinned ?: false) }

    val entries = reminderMenuEntries(title)
    // The reminder this window will save against: an explicit "New Reminder" pick (blank), else the explicit
    // id pick (while still in the menu), else the reminder whose title matches what's typed, else blank (a
    // brand-new reminder with no recurrence yet).
    val effectiveReminderId =
        when {
            selectedReminderId == "" -> ""
            selectedReminderId != null && entries.any { it.id == selectedReminderId } -> selectedReminderId!!
            else -> reminderIdForTitle(title) ?: ""
        }

    val frame = rememberWindowFrameState("CalendarReminderEdit")

    TransientPopupLayer(frame.id) {
        AppWindowFrame(
            title = "Add reminder",
            state = frame,
            onClose = onDismiss,
            sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Add reminder"),
            claimsKeyboard = true,
            modifier = Modifier.align(Alignment.Center),
            // docs/general/window_row.md: its content is rows of its Search window, a row per field.
            rows = listOf(
                org.example.project.ui.WindowRow("title and time", "Title and time") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            selectedReminderId = null // typing resolves the id from the title again
                        },
                        label = { Text("Reminder") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    // The right-click steps (user rule 2026-10-14), on the tag's own day as the field is.
                    TimeTextNudgeMenu(timeText, { timeText = it }) {
                        OutlinedTextField(
                            value = timeText,
                            onValueChange = { timeText = it },
                            label = { Text("Time") },
                            singleLine = true,
                            modifier = Modifier.width(96.dp),
                        )
                    }
                }

                },
                org.example.project.ui.WindowRow("reminder", "Reminder") {
                // --- Reminders id menu + Title suggestions, shared with the reminders manager. No mode
                // selector here: this window is always in "Change Reminder" mode (PRD §14). "New Reminder"
                // records the check against a brand-new, distinct reminder (effective id blank); picking an
                // existing reminder attaches the check to that id. ---
                ReminderEditModeMenus(
                    mode = ReminderEditMode.Change,
                    onSelectMode = {},
                    showModeSelector = false,
                    idMenuEntries = entries,
                    selectedEntryId = effectiveReminderId.takeIf { it.isNotEmpty() },
                    onPickNewReminder = { selectedReminderId = "" },
                    onPickEntry = { entry ->
                        selectedReminderId = entry.id
                        titleForReminderId(entry.id)?.let { title = it }
                    },
                    titleSuggestions = titleSuggestions(title),
                    onPickSuggestion = { suggestion ->
                        title = suggestion
                        selectedReminderId = reminderIdForTitle(suggestion)
                    },
                )

                },
                org.example.project.ui.WindowRow("checked", "Checked") {
                // PRD §14: the two switches — "checked" (already done) and "pinned" (stays put across
                // reminder regeneration even when not done).
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Checked", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = checked, onCheckedChange = { checked = it })
                }
                },
                org.example.project.ui.WindowRow("pinned", "Pinned") {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Pinned", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }

                },
                org.example.project.ui.WindowRow("save", "Save") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    EditorBinButton(onRemove)
                    Row {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = title.isNotBlank(),
                            onClick = {
                                val at = parseHmOnDateOf(timeText, initialMillis, tz) ?: initialMillis
                                onSave(effectiveReminderId, title, at, checked, pinned)
                            },
                        ) { Text("Save") }
                    }
                }
            },
            ),
        )
    }
}

/**
 * PRD §14 "constrained in": the floating picker opened from a reminder row's "constrained in" button. It
 * holds a single reminder-name input with the shared **Title suggestions** + **Reminders** id menu (no mode
 * selector — there is nothing to rename), and Cancel / Save on the bottom right. Picking / typing an existing
 * reminder constrains the row to it (its name then shows beside the button); "No constraint" (or an empty
 * field) clears the constraint. The reminder being edited is hidden from the menu so it can't constrain
 * itself. Rendered in a [Popup] so it overlays the manager window regardless of nesting.
 */
@Composable
fun ReminderConstraintEditWindow(
    initialReminderId: String,
    excludeReminderId: String,
    reminderMenuEntries: (draftText: String) -> List<SchedulerDomain.ReminderMenuEntry>,
    titleSuggestions: (String) -> List<String>,
    reminderIdForTitle: (String) -> String?,
    titleForReminderId: (String) -> String?,
    onSave: (reminderId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember {
        mutableStateOf(initialReminderId.takeIf { it.isNotBlank() }?.let(titleForReminderId).orEmpty())
    }
    // The explicitly-picked reminder id; typing reverts to resolving the id from the title. "" is a distinct
    // sentinel meaning the user explicitly picked "No constraint"; null means "no explicit pick".
    var selectedReminderId by remember { mutableStateOf<String?>(initialReminderId.takeIf { it.isNotBlank() }) }

    val entries = reminderMenuEntries(title).filter { it.id != excludeReminderId }
    val effectiveReminderId =
        when {
            selectedReminderId == "" -> ""
            selectedReminderId != null && entries.any { it.id == selectedReminderId } -> selectedReminderId!!
            else -> reminderIdForTitle(title)?.takeIf { it != excludeReminderId } ?: ""
        }
    val frame = rememberWindowFrameState("ReminderConstraintEdit")

    Popup(
        alignment = Alignment.Center,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        // The `Popup` above only lifts this window out of the manager window's nesting; the frame is
        // the ordinary one, so it stays until it is closed like every other window.
        TransientPopupLayer(frame.id) {
            AppWindowFrame(
                title = "Constrain to reminder",
                state = frame,
                onClose = onDismiss,
                sizeContext = org.example.project.scheduler.domain.ContextDomain.frameContextId("Constrain to reminder"),
                claimsKeyboard = true,
                modifier = Modifier.align(Alignment.Center),
                // docs/general/window_row.md: its content is rows of its Search window, a row per field.
                rows = listOf(
                    org.example.project.ui.WindowRow("title", "Title") {
                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            selectedReminderId = null // typing resolves the id from the title again
                        },
                        label = { Text("Reminder") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    },
                    org.example.project.ui.WindowRow("reminder", "Reminder") {
                    ReminderEditModeMenus(
                        mode = ReminderEditMode.Change,
                        onSelectMode = {},
                        showModeSelector = false,
                        newReminderLabel = "No constraint",
                        idMenuEntries = entries,
                        selectedEntryId = effectiveReminderId.takeIf { it.isNotEmpty() },
                        onPickNewReminder = {
                            selectedReminderId = ""
                            title = ""
                        },
                        onPickEntry = { entry ->
                            selectedReminderId = entry.id
                            titleForReminderId(entry.id)?.let { title = it }
                        },
                        titleSuggestions = titleSuggestions(title)
                            .filter { reminderIdForTitle(it) != excludeReminderId },
                        onPickSuggestion = { suggestion ->
                            title = suggestion
                            selectedReminderId = reminderIdForTitle(suggestion)
                        },
                    )

                    },
                    org.example.project.ui.WindowRow("save", "Save") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { onSave(effectiveReminderId) }) { Text("Save") }
                    }
                },
                ),
            )
        }
    }
}

/**
 * PRD §14: what [ReminderEditWindow] opens on when it is EDITING a tag rather than adding one — the tag's
 * title and its two switches. The instant comes through `initialMillis` like it does for an add, so there is
 * one seed for the time whichever the window is doing.
 */
data class ReminderEditSeed(val title: String, val checked: Boolean, val pinned: Boolean)

/**
 * PRD §14: the edit modes for a reminder title field, mirroring a task cell's Edit Mode (PRD §4):
 * [Change] picks *which* reminder this editor refers to (the id menu is shown), [Rename] edits the current
 * reminder's title in place (the id menu is hidden). Title suggestions show in both modes.
 */
private enum class ReminderEditMode { Change, Rename }

/** One choice in an [EditModeMenuBlock]'s Mode selector: its [label], whether it is [selected], and the pick handler. */
data class EditModeOption(val label: String, val selected: Boolean, val onSelect: () -> Unit)

/**
 * The **Mode** selector of [EditModeMenuBlock] — the task tree cell and the tree selector (PRD §4), the
 * reminders manager and the "add a checked reminder" window (PRD §14) all render this identical control: a
 * "Mode" header above a drop-down **button** (a bordered anchor showing the current mode and a ▾ caret) that
 * opens a menu of the [options].
 *
 * [focusPreserving] keeps a focus-gated editor (the reminders manager, whose menus live only while the title
 * field holds focus) open while the menu is used: the anchor opens via a raw tap (not `Modifier.clickable`,
 * which would steal focus) and the popup is **non-focusable**, so the title field never loses focus — a focus
 * change there would collapse the editor before a pick could register. The same control works as a normal
 * focusable dropdown everywhere else.
 */
@Composable
private fun EditModeSelector(options: List<EditModeOption>, focusPreserving: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.selected }?.label ?: options.firstOrNull()?.label ?: ""
    EditMenuSectionLabel("Mode")
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .border(1.dp, CalColors.grid, RoundedCornerShape(4.dp))
                .then(
                    if (focusPreserving)
                        Modifier.pointerInput(Unit) { detectTapGestures { expanded = !expanded } }
                    else Modifier.clickable { expanded = !expanded }
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(selectedLabel, style = MaterialTheme.typography.bodyMedium)
            Text("▾", style = MaterialTheme.typography.bodySmall, color = CalColors.muted)
        }
        // User rule 2026-11-12: the list is a Search window ([OptionSearchMenu]).
        OptionSearchMenu("EditModeSelector",
            open = expanded,
            onDismiss = { expanded = false },
            options = choiceOptions(options, { it.label }) { option ->
                option.onSelect()
                expanded = false
            },
            // Non-focusable in a focus-gated editor so opening the menu does not blur the title field and
            // collapse the editor; a normal focusable popup (with outside-tap dismissal) everywhere else.
            focusable = !focusPreserving,
        )
    }
}

/** Shared section header above an edit-mode menu list ("Mode", "Tasks", "Reminders", "Title suggestions"). */
@Composable
internal fun EditMenuSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The one look for every edit-mode menu row — the task tree cell and selector, the calendar windows and the
 * reminders manager all render through this composable, so the Mode / id / title menus look identical
 * everywhere. Callers differ only in behaviour:
 *  - [focusPreserving] selects via a raw tap gesture instead of `Modifier.clickable`, so a pick does NOT pull
 *    focus off a title field. The reminders manager's editor stays open only while its row has focus, so a
 *    focus change there would collapse it before the pick registered; elsewhere `Modifier.clickable` is used.
 *    [onClick] is read through [rememberUpdatedState] so the once-started tap detector always runs the latest closure.
 *  - Its right-click opens the one row menu (user rule 2026-11-25). The secondary press is read by the tree
 *    cell's own [contextMenuModifier], which CONSUMES it — so the left-click pick ([onClick], whether it runs
 *    through `clickable` or the tap detector) never fires on a right-click, exactly as a tree row's menu never
 *    doubles as a selection.
 */
@Composable
internal fun EditMenuRow(
    label: String,
    selected: Boolean = false,
    focusPreserving: Boolean = false,
    color: Color? = null,
    taskColor: Color? = null,
    onClick: () -> Unit,
) {
    val currentOnClick by rememberUpdatedState(onClick)
    var menuOpen by remember { mutableStateOf(false) }
    val clickModifier =
        if (focusPreserving) Modifier.pointerInput(Unit) { detectTapGestures { currentOnClick() } }
        else Modifier.clickable(onClick = onClick)
    Box(modifier = Modifier.fillMaxWidth()) {
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .then(clickModifier)
                // Inside the click modifier, so a secondary press is answered — and consumed — on the Main
                // pass before the pick handler wrapping it ever sees it.
                .then(contextMenuModifier(true) { menuOpen = true })
                // A row that names a task is drawn in that task's colour, like the task tree's own cell
                // ([TaskTitleLabel] — this is the block form, the row IS the task). Under the outline
                // below, which says something else entirely and has to stay readable on top of it.
                .then(
                    if (taskColor != null) Modifier.background(taskColor, RoundedCornerShape(4.dp))
                    else Modifier
                )
                // Selected rows are marked with an obvious outline rather than a (subtle) purple font.
                .then(
                    if (selected)
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                    else Modifier
                )
                .padding(vertical = 4.dp, horizontal = 8.dp),
            text = label,
            style =
                if (selected) MaterialTheme.typography.bodyMedium
                else MaterialTheme.typography.bodySmall,
            // On the task's colour: the colour of highest contrast with it (user rule 2026-10-01).
            color = taskColor?.let(TaskPalette::foreground) ?: color ?: MaterialTheme.colorScheme.onSurface,
        )
        // User rule 2026-11-25: every row's menu is the one list ([org.example.project.scheduler.ui.taskCellMenuActions]). A
        // row that names no element (a title suggestion, "New task") has its entries greyed: nothing to copy or retract.
        ActionMenu("EditMenuRow",
            open = menuOpen,
            onDismiss = { menuOpen = false },
            // User 2026-11-27: its deep copy is itself, its label.
            actions = org.example.project.scheduler.ui.taskCellMenuActions(RowMenuCommon(null, null, null, self = { SubRowSpec(label, label) }).menu(null, null, emptyList())),
        )
    }
}

/** One row of an [EditModeMenuBlock] menu — an identity row or a title suggestion. */
data class EditMenuItem(
    val label: String,
    val selected: Boolean = false,
    /**
     * The colour to write the row in, or null for the ordinary one. Set only where the row's own SUBJECT
     * says something about it — PRD §7's task picker writes a task the now-line's periods forbid in red and
     * one they merely scale in orange ([org.example.project.scheduler.domain.SchedulerDomain.taskResilienceAt]).
     * Never a decoration: a coloured row here is a row that behaves differently if it is taken.
     */
    val color: Color? = null,
    /**
     * The task this row NAMES, in that task's own colour ([TaskTitleLabel]) — null for a row that names no
     * task (a title suggestion, a "New task" row, a reminder, a category). It is a background, so it never
     * competes with [color] above: one says which task, the other what is true of it here.
     */
    val taskColor: Color? = null,
    /**
     * User rule 2026-10-03: the task an identity row NAMES — such a row is drawn as the Search window's task result
     * row, configured ([TaskIdentityRow], through [LocalTaskIdentityRow]). Null for every other row.
     */
    val taskId: org.example.project.scheduler.model.TaskId? = null,
    /**
     * The ONE path the row shows for [taskId], when the row stands for one place of the task rather than for the task —
     * a field that picks a task CELL lists the same task id once per path. Null: the task's first path.
     */
    val taskPath: List<String>? = null,
    val onClick: () -> Unit,
)

/**
 * How an id row naming a task is drawn ([TaskIdentityRow] over the live state), provided once by the app; null where
 * nothing provides it (a test, a preview), and the row is then the plain text row.
 */
val LocalTaskIdentityRow = androidx.compose.runtime.compositionLocalOf<(@Composable (EditMenuItem) -> Unit)?> { null }

/** How many title suggestions any edit-mode menu lists (PRD §4); the same cap everywhere. */
private const val EDIT_MENU_SUGGESTION_LIMIT = 8

/**
 * PRD §4: how many **identity (id) rows** an edit-mode menu shows at a time. Unlike the title suggestions
 * above, the id rows are not truncated — every match a caller hands over is still there, and the section
 * SCROLLS past this many. The two are different questions: a title suggestion is a guess the field offers,
 * so eight of them is the whole offer; an id row names a task the user may be looking for, so dropping the
 * ninth would hide it entirely.
 *
 * The cap exists because the sections are stacked ([EditModeMenuBlock]'s fixed order) — an uncapped id menu
 * on an account with a hundred matching tasks pushes the **Title suggestions** section below it off the
 * screen, so the user has to scroll a long way to find out that there even is one.
 */
private const val EDIT_MENU_IDENTITY_VISIBLE_ROWS = 6

/**
 * The height one [EditMenuRow] takes, its 4 dp of inter-row spacing included — what turns
 * [EDIT_MENU_IDENTITY_VISIBLE_ROWS] into a viewport height. An approximation of a row of `bodySmall` text
 * with 4 dp of vertical padding, and deliberately a plain height rather than a measurement: the viewport is
 * a comfort bound, and a row landing half-cut at its bottom edge is exactly what says "there is more below".
 */
private val EDIT_MENU_ROW_HEIGHT = 28.dp

/**
 * **The** edit-mode menu block, in the one order PRD §4 fixes for every field that names an object:
 * the **Mode** selector, then the **identity** menu (whose rows *act* — they pick/create the object the
 * field refers to), then the **Title suggestions** menu (whose rows only fill the field). Every such field
 * in the app renders through this: a task-tree cell's Edit Mode, the task-tree selector above the tree, the
 * calendar's block editor (PRD §8) and the three reminder editors (PRD §14, via [ReminderEditModeMenus]).
 *
 * Each section is shown exactly when its content is non-empty, so a caller hides one by passing an empty
 * list — that is where the per-site rules live (a cell shows its Tasks menu only beyond the lone "New task"
 * row, a reminder editor only in Change mode, and so on).
 *
 * **Neither menu may bury the one under it**, and the two answer that differently, here, so that no caller
 * has to remember either: the suggestions are capped at [EDIT_MENU_SUGGESTION_LIMIT] by a plain `take`,
 * while the identity rows are all kept and the section SCROLLS past [EDIT_MENU_IDENTITY_VISIBLE_ROWS] of
 * them.
 *
 * [focusPreserving] is passed straight through to [EditModeSelector]/[EditMenuRow]: set it in a focus-gated
 * editor (one whose menus live only while its field holds focus), where a pick must not blur that field.
 *
 * Emits into the caller's `Column`, so the surrounding spacing/padding stays the caller's own.
 */
@Composable
fun EditModeMenuBlock(
    modeOptions: List<EditModeOption> = emptyList(),
    identityLabel: String = "",
    identityRows: List<EditMenuItem> = emptyList(),
    suggestions: List<EditMenuItem> = emptyList(),
    focusPreserving: Boolean = false,
) {
    if (modeOptions.isNotEmpty()) {
        EditModeSelector(options = modeOptions, focusPreserving = focusPreserving)
    }
    EditMenuSection(identityLabel, identityRows, focusPreserving, scrolls = true)
    EditMenuSection("Title suggestions", suggestions.take(EDIT_MENU_SUGGESTION_LIMIT), focusPreserving)
}

/**
 * One labelled section of an [EditModeMenuBlock]; nothing at all when it has no [rows].
 *
 * [scrolls] bounds the section at [EDIT_MENU_IDENTITY_VISIBLE_ROWS] rows and lets the user scroll the rest
 * into view, instead of listing them all and pushing the section below off the screen. It is the identity
 * menu's answer, the title suggestions being capped by a plain `take` at the call above — see
 * [EDIT_MENU_IDENTITY_VISIBLE_ROWS] for why the two differ. `heightIn` bounds nothing until the rows
 * actually exceed it, so a short menu is laid out exactly as it was before, and the scroll is only ever
 * reached by a list long enough to have somewhere to go: everything else falls through to the parent.
 */
@Composable
private fun EditMenuSection(
    label: String,
    rows: List<EditMenuItem>,
    focusPreserving: Boolean,
    scrolls: Boolean = false,
) {
    if (rows.isEmpty()) return
    EditMenuSectionLabel(label)
    if (!scrolls) {
        rows.forEach { row -> EditMenuSectionRow(row, focusPreserving) }
        return
    }
    // Keyed on the row count, so narrowing the list by typing another character starts the viewport back at
    // the top — the rows the user is now being offered — rather than at whatever offset the longer list held.
    val scrollState = remember(rows.size) { ScrollState(0) }
    Column(
        modifier = Modifier
            .heightIn(max = EDIT_MENU_ROW_HEIGHT * EDIT_MENU_IDENTITY_VISIBLE_ROWS)
            .verticalScrollWithBar(scrollState),
        // The rows are one child of the caller's `Column` now, so its own spacing no longer falls between
        // them: the section reproduces it here.
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        rows.forEach { row -> EditMenuSectionRow(row, focusPreserving) }
    }
}

/** One [EditMenuItem] of an [EditMenuSection], drawn the one way every edit-mode menu row is. */
@Composable
private fun EditMenuSectionRow(row: EditMenuItem, focusPreserving: Boolean) {
    val taskRow = LocalTaskIdentityRow.current
    if (row.taskId != null && taskRow != null) {
        taskRow(row)
        return
    }
    EditMenuRow(
        label = row.label,
        selected = row.selected,
        focusPreserving = focusPreserving,
        color = row.color,
        taskColor = row.taskColor,
        onClick = row.onClick,
    )
}

/**
 * PRD §14: the reminder adapter over [EditModeMenuBlock] — used by the reminders manager
 * ([ChoresManagerWindow]), the "add reminder" window ([ReminderEditWindow]) and the "constrained in" picker
 * ([ReminderConstraintEditWindow]), the reminder counterpart of what a task cell's Edit Mode names a task with. It renders a
 * **Mode** selector ([ReminderEditMode]), then — in [ReminderEditMode.Change] only, and only when at least one
 * existing reminder matches — a **Reminders** id menu led by a "new" row, and finally a **Title suggestions**
 * menu shown in both modes. Selection/picking semantics are supplied by the caller.
 */
@Composable
private fun ReminderEditModeMenus(
    mode: ReminderEditMode,
    onSelectMode: (ReminderEditMode) -> Unit,
    idMenuEntries: List<SchedulerDomain.ReminderMenuEntry>,
    /**
     * The id-menu row that is currently selected — an entry's id, or **null** for the leading
     * [newReminderLabel] row. One value rather than a flag beside it, so "new" and "an existing reminder"
     * cannot both read as selected.
     */
    selectedEntryId: String?,
    onPickNewReminder: () -> Unit,
    onPickEntry: (SchedulerDomain.ReminderMenuEntry) -> Unit,
    titleSuggestions: List<String>,
    onPickSuggestion: (String) -> Unit,
    /**
     * PRD §14: whether to show the Change Reminder / Rename mode selector. The "add a checked reminder"
     * window passes false — it is always in Change Reminder mode, so the selector never appears there.
     */
    showModeSelector: Boolean = true,
    /**
     * PRD §14: label of the leading id-menu row that means "not an existing reminder". "New Reminder" for
     * the manager / check window; the "constrained in" window overrides it to "No constraint".
     */
    newReminderLabel: String = "New Reminder",
    /**
     * True only in the reminders manager, whose menus live inside a focus-gated row editor: there a pick must
     * not blur the title field. The two floating windows show their menus unconditionally, so they use
     * ordinary clickable rows (which keep the ripple and the click semantics).
     */
    focusPreserving: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EditModeMenuBlock(
            modeOptions =
                if (showModeSelector) {
                    listOf(
                        EditModeOption(
                            label = "Change Reminder",
                            selected = mode == ReminderEditMode.Change,
                            onSelect = { onSelectMode(ReminderEditMode.Change) },
                        ),
                        EditModeOption(
                            label = "Rename",
                            selected = mode == ReminderEditMode.Rename,
                            onSelect = { onSelectMode(ReminderEditMode.Rename) },
                        ),
                    )
                } else {
                    emptyList()
                },
            identityLabel = "Reminders",
            // Identity (id) menu — Change mode only, and (mirroring the task cell, which shows its Tasks
            // menu only beyond "New task") only when an existing reminder matches. Leads with a
            // "New Reminder" row.
            identityRows =
                if (mode == ReminderEditMode.Change && idMenuEntries.isNotEmpty()) {
                    buildList {
                        add(
                            EditMenuItem(
                                label = newReminderLabel,
                                selected = selectedEntryId == null,
                                onClick = onPickNewReminder,
                            ),
                        )
                        idMenuEntries.forEach { entry ->
                            add(
                                EditMenuItem(
                                    label = entry.title,
                                    selected = entry.id == selectedEntryId,
                                    onClick = { onPickEntry(entry) },
                                ),
                            )
                        }
                    }
                } else {
                    emptyList()
                },
            // Title suggestions — shown in both modes (in Rename mode, picking one renames to that title).
            suggestions = titleSuggestions.map { EditMenuItem(it) { onPickSuggestion(it) } },
            focusPreserving = focusPreserving,
        )
    }
}

